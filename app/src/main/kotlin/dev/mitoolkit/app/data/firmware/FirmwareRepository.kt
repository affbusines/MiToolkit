package dev.mitoolkit.app.data.firmware

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.domain.model.FirmwareEntry
import dev.mitoolkit.app.domain.model.FirmwareRegion
import dev.mitoolkit.app.domain.model.FirmwareType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Multi-source Firmware Finder repository with live XiaomiFirmwareUpdater tracker +
 * per-device historical ROM archives, local offline cache, and link resolution.
 */
@Singleton
class FirmwareRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private const val XFU_TRACKER_URL =
            "https://raw.githubusercontent.com/XiaomiFirmwareUpdater/miui-updates-tracker/master/data/latest.yml"
        private const val XFU_SITE_BASE = "https://xmfirmwareupdater.com"
        private const val CACHE_MAX_AGE_MS = 6 * 60 * 60 * 1000L // 6 hours
        private const val ARCHIVE_CONCURRENCY = 12
        private val PREFERRED_CDN_MIRRORS = listOf(
            "cdnorg.d.miui.com",
            "bn.d.miui.com",
            "bkt-sgp-miui-ota-update-alisgp.oss-ap-southeast-1.aliyuncs.com",
            "bigota.d.miui.com",
            "hugeota.d.miui.com"
        )
        private val REGION_SUFFIX_REGEX = Regex(
            "(_(eea|in|id|ru|tw|tr|jp|kr|sg|lm|cl|mx|pe|za|dc|cr|kd|kt|mt|at|en|ms|sf|tm|demo|global|ep_stdee))+$",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_REGION_LABEL_REGEX = Regex(
            "\\s+(China|Global|EEA|India|Indonesia|Russia|Taiwan|Turkey|Japan|South Korea|Singapore|Latin America|Chile|Mexico|Peru|South Africa)$",
            RegexOption.IGNORE_CASE
        )
    }

    private val cacheDir: File by lazy {
        File(context.filesDir, "cache").apply { mkdirs() }
    }

    private val cacheFile: File by lazy {
        File(cacheDir, "xfu_latest.yml")
    }

    private val noRedirectClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    @Volatile
    private var memoryCache: List<FirmwareEntry> = emptyList()

    @Volatile
    private var liveCatalogCache: List<XiaomiDeviceModel> = emptyList()

    private val archiveMemoryCache = ConcurrentHashMap<String, List<FirmwareEntry>>()

    /**
     * Searches autocomplete device suggestions across all devices loaded from XiaomiFirmwareUpdater
     * merged with offline model numbers from [XiaomiDeviceCatalog].
     */
    suspend fun searchDeviceSuggestions(query: String, limit: Int = 8): List<XiaomiDeviceModel> =
        withContext(Dispatchers.IO) {
            if (liveCatalogCache.isEmpty()) {
                loadTrackerEntries(forceRefresh = false)
            }
            val pool = liveCatalogCache.ifEmpty { XiaomiDeviceCatalog.devices }
            XiaomiDeviceCatalog.search(query, pool = pool, limit = limit)
        }

    /**
     * Searches firmware matching [query] (codename, marketing name, version, or model number)
     * using tokenized all-word matching so queries like "redmi note 15 global" match cleanly.
     */
    suspend fun searchFirmware(
        query: String,
        connectedCodename: String? = null,
        connectedRegion: String? = null,
        forceRefresh: Boolean = false
    ): Result<List<FirmwareEntry>> = withContext(Dispatchers.IO) {
        val allEntries = loadTrackerEntries(forceRefresh)
            .getOrElse { err ->
                if (memoryCache.isNotEmpty()) memoryCache
                else return@withContext Result.failure(err)
            }

        val q = query.trim().lowercase()
        val tokens = q.split(Regex("\\s+")).filter { it.isNotBlank() }
        val matchedModelNumbersCodenames = XiaomiDeviceCatalog.devices
            .filter { d ->
                tokens.isNotEmpty() && d.modelNumbers.any { m ->
                    val ml = m.lowercase()
                    tokens.all { ml.contains(it) }
                }
            }
            .map { it.codename.lowercase() }
            .toSet()

        val matchedCatalogBases = XiaomiDeviceCatalog.devices
            .filter { d ->
                tokens.isNotEmpty() && (
                    d.codename.equals(q, ignoreCase = true) ||
                        tokens.all { t ->
                            "${d.marketingName} ${d.codename}".lowercase().contains(t)
                        }
                    )
            }
            .map { baseCodenameOf(it.codename).lowercase() }
            .distinct()

        val trackerMatches = if (tokens.isEmpty()) {
            allEntries.take(80)
        } else {
            allEntries.filter { entry ->
                val baseCodename = baseCodenameOf(entry.codename).lowercase()
                val searchable = "${entry.deviceName} ${entry.codename} ${entry.version} ${entry.region.label}".lowercase()
                matchedModelNumbersCodenames.contains(baseCodename) ||
                    tokens.all { token -> searchable.contains(token) }
            }
        }

        // Load full historical builds whenever the query resolves to a specific device codename
        val archiveTargetBase: String? = if (tokens.isEmpty()) {
            null
        } else {
            val matchedBases = (
                trackerMatches.map { baseCodenameOf(it.codename).lowercase() } +
                    matchedModelNumbersCodenames +
                    matchedCatalogBases
                ).distinct()
            when {
                matchedBases.any { it.equals(q, ignoreCase = true) } -> q
                matchedBases.size == 1 -> matchedBases.first()
                tokens.size == 1 && tokens.first().length >= 3 && !tokens.first().startsWith("os") && !tokens.first().startsWith("v") ->
                    matchedBases.firstOrNull { it.equals(tokens.first(), ignoreCase = true) }
                else -> null
            }
        }

        val combinedPool: List<FirmwareEntry> = if (archiveTargetBase != null) {
            val archiveEntries = loadDeviceArchiveEntries(archiveTargetBase, forceRefresh)
            val merged = LinkedHashMap<String, FirmwareEntry>(trackerMatches.size + archiveEntries.size)
            for (entry in trackerMatches) {
                merged["${entry.codename.lowercase()}|${entry.version.uppercase()}|${entry.type.name}"] = entry
            }
            for (entry in archiveEntries) {
                val base = baseCodenameOf(entry.codename).lowercase()
                val searchable = "${entry.deviceName} ${entry.codename} ${entry.version} ${entry.region.label}".lowercase()
                val matchesTokens = base == archiveTargetBase ||
                    matchedModelNumbersCodenames.contains(base) ||
                    tokens.all { token -> searchable.contains(token) }
                if (matchesTokens) {
                    merged.putIfAbsent(
                        "${entry.codename.lowercase()}|${entry.version.uppercase()}|${entry.type.name}",
                        entry
                    )
                }
            }
            merged.values.toList()
        } else {
            trackerMatches
        }

        val filtered = combinedPool
            .distinctBy { it.id }
            .map { entry ->
                val base = baseCodenameOf(entry.codename)
                val isRec = !connectedCodename.isNullOrBlank() &&
                    base.equals(connectedCodename.trim(), ignoreCase = true) &&
                    (connectedRegion.isNullOrBlank() ||
                        entry.region.label.contains(connectedRegion, ignoreCase = true) ||
                        entry.region == FirmwareRegion.GLOBAL)
                entry.copy(isRecommended = isRec)
            }.sortedWith(
                compareByDescending<FirmwareEntry> { it.isRecommended }
                    .thenByDescending { baseCodenameOf(it.codename).equals(q, ignoreCase = true) }
                    .thenByDescending { it.releaseDate }
                    .thenByDescending { it.version }
                    .thenBy { it.type.ordinal }
            )

        Result.success(filtered)
    }

    /**
     * Checks if [url] responds with HTTP 2xx/3xx (HEAD, with 1-byte GET fallback).
     */
    suspend fun checkLinkValid(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val headReq = Request.Builder().url(url).head().build()
            okHttpClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) return@runCatching true
            }
            val rangeReq = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-0")
                .build()
            okHttpClient.newCall(rangeReq).execute().use { resp ->
                resp.isSuccessful || resp.code == 206
            }
        }.getOrDefault(false)
    }

    /**
     * Resolves any indirect XFU archive `/go/...` link (via xmfwdl.com base64 payload) or validates
     * direct CDN links, picking a live Xiaomi CDN mirror.
     */
    suspend fun resolveDirectDownloadUrl(entry: FirmwareEntry): Result<String> = withContext(Dispatchers.IO) {
        val rawUrl = entry.downloadUrl
        if (rawUrl.contains("/go/")) {
            val mirrors = resolveGoLinkMirrors(rawUrl).getOrElse { err ->
                return@withContext refreshDownloadUrl(entry.codename, entry.version, rawUrl)
                    .recoverCatching { throw err }
            }
            val ordered = orderMirrors(mirrors)
            for (candidate in ordered) {
                if (checkLinkValid(candidate)) {
                    return@withContext Result.success(candidate)
                }
            }
            // Fallback to first mirror if HEAD/Range probe blocked by network proxy
            ordered.firstOrNull()?.let { return@withContext Result.success(it) }
        }

        if (checkLinkValid(rawUrl)) {
            return@withContext Result.success(rawUrl)
        }
        refreshDownloadUrl(entry.codename, entry.version, rawUrl)
    }

    /**
     * Attempts to refresh an expired download URL by re-fetching the live tracker or swapping Xiaomi CDN mirrors.
     */
    suspend fun refreshDownloadUrl(codename: String, version: String, oldUrl: String): Result<String> =
        withContext(Dispatchers.IO) {
            val refreshed = loadTrackerEntries(forceRefresh = true).getOrNull()
                ?.firstOrNull {
                    it.codename.equals(codename, ignoreCase = true) &&
                        it.version.equals(version, ignoreCase = true)
                }?.downloadUrl

            if (!refreshed.isNullOrBlank() && checkLinkValid(refreshed)) {
                return@withContext Result.success(refreshed)
            }

            // Fallback: swap Xiaomi CDN mirrors
            val sourceHost = runCatching { java.net.URI(oldUrl).host.orEmpty() }.getOrDefault("")
            if (sourceHost.isNotBlank()) {
                for (mirror in PREFERRED_CDN_MIRRORS) {
                    if (mirror.equals(sourceHost, ignoreCase = true)) continue
                    val candidate = oldUrl.replaceFirst(sourceHost, mirror)
                    if (candidate != oldUrl && checkLinkValid(candidate)) {
                        return@withContext Result.success(candidate)
                    }
                }
            }

            Result.failure(IllegalStateException("Could not find a live mirror for $version"))
        }

    private fun loadTrackerEntries(forceRefresh: Boolean): Result<List<FirmwareEntry>> {
        val cacheFresh = cacheFile.exists() &&
            (System.currentTimeMillis() - cacheFile.lastModified()) < CACHE_MAX_AGE_MS

        if (!forceRefresh && memoryCache.isNotEmpty() && cacheFresh) {
            if (liveCatalogCache.isEmpty()) liveCatalogCache = buildLiveCatalog(memoryCache)
            return Result.success(memoryCache)
        }

        if (!forceRefresh && cacheFresh) {
            val cached = runCatching { parseYamlEntries(cacheFile.readText()) }.getOrNull()
            if (!cached.isNullOrEmpty()) {
                memoryCache = cached
                liveCatalogCache = buildLiveCatalog(cached)
                return Result.success(cached)
            }
        }

        return runCatching {
            Timber.i("Fetching firmware tracker from XFU...")
            val req = Request.Builder().url(XFU_TRACKER_URL).build()
            val body = okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                resp.body?.string() ?: error("Empty response")
            }
            cacheFile.writeText(body)
            val parsed = parseYamlEntries(body)
            memoryCache = parsed
            liveCatalogCache = buildLiveCatalog(parsed)
            Timber.i("Loaded %d firmware entries across %d devices", parsed.size, liveCatalogCache.size)
            parsed
        }.recoverCatching { err ->
            Timber.w(err, "Network fetch failed; falling back to local cache")
            if (cacheFile.exists()) {
                val cached = parseYamlEntries(cacheFile.readText())
                if (cached.isNotEmpty()) {
                    memoryCache = cached
                    liveCatalogCache = buildLiveCatalog(cached)
                    return@recoverCatching cached
                }
            }
            throw err
        }
    }

    private fun parseYamlEntries(yaml: String): List<FirmwareEntry> {
        val entries = mutableListOf<FirmwareEntry>()
        val current = mutableMapOf<String, String>()

        fun flush() {
            val link = current["link"].orEmpty()
            val version = current["version"].orEmpty()
            val codename = current["codename"].orEmpty()
            if (link.isNotBlank() && version.isNotBlank() && codename.isNotBlank()) {
                val method = current["method"].orEmpty()
                val type = if (method.equals("Fastboot", ignoreCase = true)) {
                    FirmwareType.FASTBOOT
                } else {
                    FirmwareType.RECOVERY
                }
                val region = detectRegion(codename, version)
                val sizeStr = current["size"].orEmpty().ifBlank { "Unknown" }
                entries.add(
                    FirmwareEntry(
                        id = "${codename}_${version}_${type.name}",
                        deviceName = current["name"] ?: current["device"] ?: codename,
                        codename = codename,
                        version = version,
                        androidVersion = current["android"].orEmpty().ifBlank { "?" },
                        type = type,
                        region = region,
                        sizeBytes = parseSizeToBytes(sizeStr),
                        sizeLabel = sizeStr,
                        hash = current["md5"]?.takeIf { it.isNotBlank() && it != "null" },
                        releaseDate = current["date"].orEmpty().ifBlank { "-" },
                        downloadUrl = link,
                        sourceName = "XiaomiFirmwareUpdater"
                    )
                )
            }
            current.clear()
        }

        yaml.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
            val line = if (trimmed.startsWith("- ")) {
                flush()
                trimmed.removePrefix("- ").trim()
            } else {
                trimmed
            }
            val colonIdx = line.indexOf(':')
            if (colonIdx > 0) {
                val key = line.substring(0, colonIdx).trim()
                val value = line.substring(colonIdx + 1).trim()
                    .removeSurrounding("'")
                    .removeSurrounding("\"")
                current[key] = value
            }
        }
        flush()
        return entries
    }

    private fun baseCodenameOf(codename: String): String {
        val trimmed = codename.trim()
        return trimmed.replace(REGION_SUFFIX_REGEX, "").ifBlank { trimmed.substringBefore("_") }
    }

    private fun buildLiveCatalog(entries: List<FirmwareEntry>): List<XiaomiDeviceModel> {
        val grouped = LinkedHashMap<String, MutableSet<String>>()
        for (entry in entries) {
            val base = baseCodenameOf(entry.codename)
            val cleanName = entry.deviceName
                .replace(TRAILING_REGION_LABEL_REGEX, "")
                .trim()
                .ifBlank { entry.deviceName }
            grouped.getOrPut(base.lowercase()) { LinkedHashSet() }.add(cleanName)
        }

        val staticByCode = XiaomiDeviceCatalog.devices.associateBy { it.codename.lowercase() }
        val result = ArrayList<XiaomiDeviceModel>(grouped.size + XiaomiDeviceCatalog.devices.size)

        for ((codeLower, names) in grouped) {
            val staticMatch = staticByCode[codeLower]
            val mergedName = names
                .flatMap { it.split(" / ") }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" / ")
                .ifBlank { staticMatch?.marketingName ?: codeLower }
            result.add(
                XiaomiDeviceModel(
                    codename = staticMatch?.codename ?: codeLower,
                    marketingName = mergedName,
                    modelNumbers = staticMatch?.modelNumbers ?: emptyList()
                )
            )
        }

        // Include any static devices not present in tracker
        for (d in XiaomiDeviceCatalog.devices) {
            if (!grouped.containsKey(d.codename.lowercase())) {
                result.add(d)
            }
        }
        return result
    }

    private suspend fun loadDeviceArchiveEntries(
        baseCodename: String,
        forceRefresh: Boolean
    ): List<FirmwareEntry> {
        val baseLower = baseCodename.trim().lowercase()
        val archiveCacheFile = File(cacheDir, "xfu_archive_${baseLower}.json")
        val cacheFresh = archiveCacheFile.exists() &&
            (System.currentTimeMillis() - archiveCacheFile.lastModified()) < CACHE_MAX_AGE_MS

        if (!forceRefresh && cacheFresh) {
            archiveMemoryCache[baseLower]?.let { return it }
            readArchiveCache(archiveCacheFile)?.let { cached ->
                archiveMemoryCache[baseLower] = cached
                return cached
            }
        }

        return try {
            coroutineScope {
                val branches = listOf("hyperos", "miui")
                val indexItems = branches.map { branch ->
                    async(Dispatchers.IO) { fetchArchiveIndex(baseLower, branch) }
                }.awaitAll().flatten()

                val uniqueHrefs = LinkedHashMap<String, ArchiveVersionStub>()
                for (stub in indexItems) {
                    uniqueHrefs.putIfAbsent(stub.href, stub)
                }

                val semaphore = Semaphore(ARCHIVE_CONCURRENCY)
                val fetched = uniqueHrefs.values.map { stub ->
                    async(Dispatchers.IO) {
                        semaphore.withPermit {
                            fetchArchiveVersionEntries(stub)
                        }
                    }
                }.awaitAll().flatten()

                val deduped = LinkedHashMap<String, FirmwareEntry>(fetched.size)
                for (entry in fetched) {
                    val existing = deduped[entry.id]
                    if (existing == null || (existing.hash == null && entry.hash != null)) {
                        deduped[entry.id] = entry
                    }
                }
                val finalArchive = deduped.values.toList()

                if (finalArchive.isNotEmpty()) {
                    archiveMemoryCache[baseLower] = finalArchive
                    writeArchiveCache(archiveCacheFile, finalArchive)
                    Timber.i("Loaded %d archive ROM files for %s", finalArchive.size, baseLower)
                    finalArchive
                } else {
                    archiveMemoryCache[baseLower]
                        ?: readArchiveCache(archiveCacheFile)
                        ?: emptyList()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            Timber.w(err, "Archive fetch failed for %s; falling back to cache", baseLower)
            archiveMemoryCache[baseLower]
                ?: readArchiveCache(archiveCacheFile)
                ?: emptyList()
        }
    }

    private data class ArchiveVersionStub(
        val name: String,
        val codename: String,
        val region: String,
        val version: String,
        val android: String,
        val date: String,
        val href: String
    )

    private fun fetchArchiveIndex(baseLower: String, branch: String): List<ArchiveVersionStub> {
        val url = "$XFU_SITE_BASE/archive/$branch/$baseLower/__data.json"
        val body = httpGetString(url) ?: return emptyList()
        val root = decodeSvelteNodeData(body) ?: return emptyList()
        val latest = root["latest"] as? List<*> ?: return emptyList()
        val result = ArrayList<ArchiveVersionStub>(latest.size)
        for (rawItem in latest) {
            val map = rawItem as? Map<*, *> ?: continue
            val href = (map["href"] as? String).orEmpty()
            val version = (map["version"] as? String).orEmpty()
            if (href.isBlank() || version.isBlank()) continue
            result.add(
                ArchiveVersionStub(
                    name = (map["name"] as? String).orEmpty().ifBlank { baseLower },
                    codename = (map["codename"] as? String).orEmpty().ifBlank { baseLower },
                    region = (map["region"] as? String).orEmpty(),
                    version = version,
                    android = (map["android"] as? String).orEmpty().ifBlank { "?" },
                    date = (map["date"] as? String).orEmpty().ifBlank { "-" },
                    href = href
                )
            )
        }
        return result
    }

    private fun fetchArchiveVersionEntries(stub: ArchiveVersionStub): List<FirmwareEntry> {
        val cleanHref = if (stub.href.endsWith("/")) stub.href else "${stub.href}/"
        val url = "$XFU_SITE_BASE${cleanHref}__data.json"
        val body = httpGetString(url) ?: return emptyList()
        val root = decodeSvelteNodeData(body) ?: return emptyList()
        val variants = root["variants"] as? List<*> ?: return emptyList()
        val out = ArrayList<FirmwareEntry>(2)

        for (rawVar in variants) {
            val v = rawVar as? Map<*, *> ?: continue
            val vCodename = (v["codename"] as? String).orEmpty().ifBlank { stub.codename }
            val vName = (v["name"] as? String).orEmpty().ifBlank { stub.name }
            val vRegion = (v["region"] as? String).orEmpty().ifBlank { stub.region }
            val vAndroid = (v["android"] as? String).orEmpty().ifBlank { stub.android }
            val vDate = (v["date"] as? String).orEmpty().ifBlank { stub.date }
            val files = v["files"] as? List<*> ?: continue

            for (rawFile in files) {
                val f = rawFile as? Map<*, *> ?: continue
                val kind = (f["kind"] as? String).orEmpty().lowercase()
                val type = when (kind) {
                    "fastboot" -> FirmwareType.FASTBOOT
                    "recovery" -> FirmwareType.RECOVERY
                    else -> continue // skip incremental / firmware-only deltas
                }
                val fileHref = (f["href"] as? String).orEmpty()
                if (fileHref.isBlank()) continue
                val sizeBytes = (f["size"] as? Number)?.toLong() ?: 0L
                val md5 = (f["md5"] as? String)?.takeIf { it.isNotBlank() && it != "null" }
                val fileDate = (f["date"] as? String).orEmpty().ifBlank { vDate }
                val downloadUrl = if (fileHref.startsWith("http")) fileHref else "$XFU_SITE_BASE$fileHref"
                val region = detectRegion(vCodename, stub.version, vRegion)

                out.add(
                    FirmwareEntry(
                        id = "${vCodename.lowercase()}_${stub.version.uppercase()}_${type.name}",
                        deviceName = vName,
                        codename = vCodename,
                        version = stub.version,
                        androidVersion = vAndroid,
                        type = type,
                        region = region,
                        sizeBytes = sizeBytes,
                        sizeLabel = if (sizeBytes > 0L) formatBytes(sizeBytes) else "Unknown",
                        hash = md5,
                        releaseDate = fileDate,
                        downloadUrl = downloadUrl,
                        sourceName = "XiaomiFirmwareUpdater",
                        regionLabel = vRegion.takeIf { it.isNotBlank() }
                    )
                )
            }
        }
        return out
    }

    private fun httpGetString(url: String): String? = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0")
            .build()
        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string()
        }
    }.getOrNull()

    private fun resolveGoLinkMirrors(goUrl: String): Result<List<String>> = runCatching {
        val req = Request.Builder()
            .url(goUrl)
            .header("User-Agent", "Mozilla/5.0")
            .build()
        val location = noRedirectClient.newCall(req).execute().use { resp ->
            resp.header("Location").orEmpty()
        }
        if (location.isBlank()) {
            error("Archive download link returned no redirect")
        }
        val fragment = location.substringAfter("#", "")
        val payloadB64 = fragment.substringBefore(".")
        if (payloadB64.isBlank()) {
            if (location.startsWith("http") && (location.endsWith(".zip") || location.endsWith(".tgz"))) {
                return@runCatching listOf(location)
            }
            error("Unexpected redirect format")
        }
        val decodedBytes = Base64.decode(
            payloadB64,
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP
        )
        val json = JSONObject(String(decodedBytes, Charsets.UTF_8))
        val urlsJson = json.optJSONArray("u") ?: error("No mirrors in payload")
        val mirrors = ArrayList<String>(urlsJson.length())
        for (i in 0 until urlsJson.length()) {
            val u = urlsJson.optString(i)
            if (u.startsWith("http")) mirrors.add(u)
        }
        if (mirrors.isEmpty()) error("Mirror list empty")
        mirrors
    }

    private fun orderMirrors(mirrors: List<String>): List<String> {
        return mirrors.sortedBy { url ->
            val host = runCatching { java.net.URI(url).host.orEmpty().lowercase() }.getOrDefault("")
            val idx = PREFERRED_CDN_MIRRORS.indexOfFirst { host.contains(it) }
            if (idx >= 0) idx else PREFERRED_CDN_MIRRORS.size
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeSvelteNodeData(jsonStr: String): Map<String, Any?>? = runCatching {
        val root = JSONObject(jsonStr)
        val nodes = root.optJSONArray("nodes") ?: return@runCatching null
        var dataArray: JSONArray? = null
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (node.optString("type") == "data") {
                val arr = node.optJSONArray("data")
                if (arr != null && arr.length() > 0) {
                    dataArray = arr
                    break
                }
            }
        }
        val arr = dataArray ?: return@runCatching null
        val memo = HashMap<Int, Any?>(arr.length())

        fun resolve(idx: Int): Any? {
            if (idx < 0 || idx >= arr.length()) return null
            if (memo.containsKey(idx)) return memo[idx]
            val raw = arr.get(idx)
            if (raw === JSONObject.NULL) return null
            return when (raw) {
                is JSONArray -> {
                    val list = ArrayList<Any?>(raw.length())
                    memo[idx] = list
                    for (j in 0 until raw.length()) {
                        val el = raw.get(j)
                        list.add(if (el is Int) resolve(el) else if (el === JSONObject.NULL) null else el)
                    }
                    list
                }
                is JSONObject -> {
                    val map = LinkedHashMap<String, Any?>(raw.length())
                    memo[idx] = map
                    val keys = raw.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = raw.get(k)
                        map[k] = if (v is Int) resolve(v) else if (v === JSONObject.NULL) null else v
                    }
                    map
                }
                else -> raw
            }
        }

        resolve(0) as? Map<String, Any?>
    }.getOrNull()

    private fun readArchiveCache(file: File): List<FirmwareEntry>? = runCatching {
        if (!file.exists()) return@runCatching null
        val arr = JSONArray(file.readText())
        val out = ArrayList<FirmwareEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val type = runCatching { FirmwareType.valueOf(o.optString("type")) }.getOrNull() ?: continue
            val region = runCatching { FirmwareRegion.valueOf(o.optString("region")) }.getOrNull() ?: continue
            out.add(
                FirmwareEntry(
                    id = o.optString("id"),
                    deviceName = o.optString("deviceName"),
                    codename = o.optString("codename"),
                    version = o.optString("version"),
                    androidVersion = o.optString("androidVersion"),
                    type = type,
                    region = region,
                    sizeBytes = o.optLong("sizeBytes"),
                    sizeLabel = o.optString("sizeLabel"),
                    hash = o.optString("hash").takeIf { it.isNotBlank() && it != "null" },
                    releaseDate = o.optString("releaseDate"),
                    downloadUrl = o.optString("downloadUrl"),
                    sourceName = o.optString("sourceName"),
                    regionLabel = o.optString("regionLabel").takeIf { it.isNotBlank() && it != "null" }
                )
            )
        }
        out.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun writeArchiveCache(file: File, entries: List<FirmwareEntry>) {
        runCatching {
            val arr = JSONArray()
            for (e in entries) {
                arr.put(
                    JSONObject().apply {
                        put("id", e.id)
                        put("deviceName", e.deviceName)
                        put("codename", e.codename)
                        put("version", e.version)
                        put("androidVersion", e.androidVersion)
                        put("type", e.type.name)
                        put("region", e.region.name)
                        put("sizeBytes", e.sizeBytes)
                        put("sizeLabel", e.sizeLabel)
                        put("hash", e.hash ?: JSONObject.NULL)
                        put("releaseDate", e.releaseDate)
                        put("downloadUrl", e.downloadUrl)
                        put("sourceName", e.sourceName)
                        put("regionLabel", e.regionLabel ?: JSONObject.NULL)
                    }
                )
            }
            file.writeText(arr.toString())
        }
    }

    private fun detectRegion(
        codename: String,
        version: String,
        explicitRegion: String? = null
    ): FirmwareRegion {
        val regionLabel = explicitRegion?.trim().orEmpty()
        if (regionLabel.isNotEmpty()) {
            return when (regionLabel.lowercase()) {
                "global" -> FirmwareRegion.GLOBAL
                "india" -> FirmwareRegion.INDIA
                "eea", "europe" -> FirmwareRegion.EEA
                "china" -> FirmwareRegion.CHINA
                "indonesia" -> FirmwareRegion.INDONESIA
                "russia" -> FirmwareRegion.RUSSIA
                "taiwan" -> FirmwareRegion.TAIWAN
                "turkey" -> FirmwareRegion.TURKEY
                else -> FirmwareRegion.ALL
            }
        }
        val lower = codename.lowercase()
        val upperVer = version.uppercase()
        return when {
            lower.endsWith("_in_global") || upperVer.contains("INXM") || upperVer.contains("INSF") -> FirmwareRegion.INDIA
            lower.endsWith("_eea_global") || upperVer.contains("EUXM") || upperVer.contains("EUSF") -> FirmwareRegion.EEA
            lower.endsWith("_id_global") || upperVer.contains("IDXM") -> FirmwareRegion.INDONESIA
            lower.endsWith("_ru_global") || upperVer.contains("RUXM") -> FirmwareRegion.RUSSIA
            lower.endsWith("_tw_global") || upperVer.contains("TWXM") -> FirmwareRegion.TAIWAN
            lower.endsWith("_tr_global") || upperVer.contains("TRXM") -> FirmwareRegion.TURKEY
            upperVer.contains("MIXM") || upperVer.contains("MIDC") ||
                Regex("^[a-z0-9]+(_dc)?_global$").matches(lower) -> FirmwareRegion.GLOBAL
            lower.endsWith("_global") -> FirmwareRegion.ALL
            else -> FirmwareRegion.CHINA
        }
    }

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1.0) return String.format(Locale.US, "%.0f MB", mb)
        return String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }

    private fun parseSizeToBytes(sizeStr: String): Long {
        val parts = sizeStr.trim().split(" ")
        val num = parts.getOrNull(0)?.toDoubleOrNull() ?: return 0L
        val unit = parts.getOrNull(1)?.uppercase() ?: return 0L
        return when {
            unit.startsWith("GB") -> (num * 1024 * 1024 * 1024).toLong()
            unit.startsWith("MB") -> (num * 1024 * 1024).toLong()
            unit.startsWith("KB") -> (num * 1024).toLong()
            else -> num.toLong()
        }
    }
}
