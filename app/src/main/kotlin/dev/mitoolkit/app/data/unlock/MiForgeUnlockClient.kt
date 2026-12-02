package dev.mitoolkit.app.data.unlock

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

data class MiForgeAuthSession(
    val userId: String,
    val deviceId: String,
    val regionCode: String,
    val zone: String,
    val host: String,
    val ssecurity: String,
    val serviceTokenCookie: String
)

data class MiForgeClearCheckResult(
    val cleanOrNot: Int,
    val notice: String
)

/**
 * Kotlin port of MiForge/MiTools & MiForge/MiUnlockTool's bootloader unlock protocol:
 *   1. Exchange WebView cookies (`passToken`, `deviceId`, `userId`) for region, unlock host,
 *      `ssecurity`, and `serviceToken` (`serviceLogin?sid=unlockApi`).
 *   2. Acquire single-use nonce from `/api/v2/nonce`.
 *   3. Check `/api/v2/unlock/device/clear` (`product` + `nonce`).
 *   4. Acquire fresh nonce and send device token to `/api/v3/ahaUnlock` -> `encryptData`.
 */
@Singleton
class MiForgeUnlockClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    companion object {
        private val HMAC_KEY =
            "2tBeoEyJTunmWUGq7bQH2Abn0k2NhhurOaqBfyxCuLVgn4AVj7swcawe53uDUno".toByteArray(Charsets.UTF_8)
        private val AES_IV = "0102030405060708".toByteArray(Charsets.UTF_8)
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz"

        val DOMAIN_MAP = mapOf(
            "Singapore" to "https://unlock.update.intl.miui.com",
            "China" to "https://unlock.update.miui.com",
            "India" to "https://in-unlock.update.intl.miui.com",
            "Russia" to "https://ru-unlock.update.intl.miui.com",
            "Europe" to "https://eu-unlock.update.intl.miui.com"
        )

        private val EUROPE_REGIONS = setOf(
            "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR", "DE", "EL",
            "HU", "IS", "IE", "IT", "LV", "LI", "LT", "LU", "MT", "NL", "NO", "PL",
            "PT", "RO", "SK", "SI", "ES", "SE", "UK", "GB"
        )
    }

    private val random = SecureRandom()

    // ─── Auth Exchange (MiUnlockHSTActivity protocol) ─────────────────────────

    suspend fun authorizeSession(
        passToken: String,
        deviceId: String,
        userId: String
    ): Result<MiForgeAuthSession> = withContext(Dispatchers.IO) {
        runCatching {
            val initialCookies = mapOf(
                "passToken" to passToken,
                "deviceId" to deviceId,
                "userId" to userId
            )
            val cookieStore = mutableMapOf<String, List<Cookie>>()
            val authClient = OkHttpClient.Builder()
                .cookieJar(object : CookieJar {
                    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                        cookieStore[url.host] = cookies
                    }

                    override fun loadForRequest(url: HttpUrl): List<Cookie> {
                        val base = initialCookies.map { (k, v) ->
                            Cookie.Builder().name(k).value(v).domain(url.host).build()
                        }
                        return base + (cookieStore[url.host] ?: emptyList())
                    }
                })
                .connectTimeout(25, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .build()

            val regionCode = fetchAccountRegion(authClient)
            val zone = resolveZone(authClient, regionCode)
            val host = DOMAIN_MAP[zone] ?: DOMAIN_MAP["Singapore"]!!

            val (ssecurity, serviceTokenCookie) = fetchSsecurityAndServiceToken(authClient)
            MiForgeAuthSession(
                userId = userId,
                deviceId = deviceId,
                regionCode = regionCode,
                zone = zone,
                host = host,
                ssecurity = ssecurity,
                serviceTokenCookie = serviceTokenCookie
            )
        }
    }

    private fun fetchAccountRegion(client: OkHttpClient): String {
        val req = Request.Builder()
            .url("https://account.xiaomi.com/pass/user/login/region")
            .header("User-Agent", "XiaomiPCSuite")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Region lookup failed: HTTP ${resp.code}")
            val raw = resp.body?.string().orEmpty()
            val cleaned = if (raw.startsWith("&&&START&&&")) raw.removePrefix("&&&START&&&") else raw
            return JSONObject(cleaned).getJSONObject("data").getString("region")
        }
    }

    private fun resolveZone(client: OkHttpClient, regionCode: String): String {
        val configZone = runCatching {
            val req = Request.Builder()
                .url("https://account.xiaomi.com/pass2/config?key=regionConfig")
                .header("User-Agent", "XiaomiPCSuite")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val cleaned = if (raw.startsWith("&&&START&&&")) raw.removePrefix("&&&START&&&") else raw
                val configs = JSONObject(cleaned).getJSONObject("regionConfig")
                for (key in configs.keys()) {
                    val cfg = configs.getJSONObject(key)
                    if (cfg.has("region.codes")) {
                        val arr = cfg.getJSONArray("region.codes")
                        for (i in 0 until arr.length()) {
                            if (arr.getString(i).equals(regionCode, ignoreCase = true)) {
                                return@use key
                            }
                        }
                    }
                }
                null
            }
        }.getOrNull()

        if (!configZone.isNullOrBlank() && DOMAIN_MAP.containsKey(configZone)) {
            return configZone
        }
        val up = regionCode.trim().uppercase()
        return when {
            up == "CN" -> "China"
            up == "IN" -> "India"
            up == "RU" -> "Russia"
            EUROPE_REGIONS.contains(up) -> "Europe"
            else -> "Singapore"
        }
    }

    private fun fetchSsecurityAndServiceToken(client: OkHttpClient): Pair<String, String> {
        val req = Request.Builder()
            .url("https://account.xiaomi.com/pass/serviceLogin?sid=unlockApi")
            .header("User-Agent", "XiaomiPCSuite")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("serviceLogin failed: HTTP ${resp.code}")
            val ssecurity = (resp.priorResponse ?: resp).header("extension-pragma")?.let {
                JSONObject(it).getString("ssecurity")
            } ?: throw IOException("ssecurity header missing (re-login to Mi Account)")

            val serviceToken = resp.headers("Set-Cookie")
                .map { it.substringBefore(";") }
                .filter { it.isNotBlank() && !it.endsWith("=null") }
                .joinToString("; ")
            if (serviceToken.isBlank()) {
                throw IOException("serviceToken cookie missing from Xiaomi response")
            }
            return ssecurity to serviceToken
        }
    }

    // ─── Unlock API calls (MiUnlockTool / MiTools protocol) ──────────────────

    suspend fun fetchNonce(
        domain: String,
        ssecurity: String,
        cookieHeader: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val r = randomAlpha(16)
            val resp = sendSignedPost(domain, "/api/v2/nonce", mapOf("r" to r), ssecurity, cookieHeader)
            if (resp.optInt("code", -1) != 0) {
                error(resp.optString("descEN", resp.optString("description", resp.toString())))
            }
            resp.getString("nonce")
        }
    }

    suspend fun deviceClear(
        domain: String,
        ssecurity: String,
        cookieHeader: String,
        product: String,
        nonce: String
    ): Result<MiForgeClearCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val dataJson = JSONObject().put("product", product).toString()
            val params = mapOf("appId" to "1", "data" to dataJson, "nonce" to nonce)
            val resp = sendSignedPost(domain, "/api/v2/unlock/device/clear", params, ssecurity, cookieHeader)
            if (resp.optInt("code", -1) != 0) {
                error(resp.optString("descEN", resp.optString("description", resp.toString())))
            }
            MiForgeClearCheckResult(
                cleanOrNot = resp.optInt("cleanOrNot", 1),
                notice = resp.optString("notice", "Pre-flight check passed")
            )
        }
    }

    suspend fun fetchEncryptData(
        domain: String,
        ssecurity: String,
        cookieHeader: String,
        product: String,
        deviceToken: String,
        deviceId: String,
        userId: String,
        nonce: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val deviceInfo = JSONObject().apply {
                put("boardVersion", "")
                put("deviceName", "")
                put("product", product)
                put("socId", "")
            }
            val dataJson = JSONObject().apply {
                put("clientId", "2")
                put("clientVersion", "7.6.727.43")
                put("deviceInfo", deviceInfo)
                put("deviceToken", deviceToken)
                put("language", "en")
                put("operate", "unlock")
                put("pcId", md5(deviceId))
                put("region", "")
                put("uid", userId)
            }.toString()

            val params = mapOf("appId" to "1", "data" to dataJson, "nonce" to nonce)
            val resp = sendSignedPost(domain, "/api/v3/ahaUnlock", params, ssecurity, cookieHeader)
            val code = resp.optInt("code", -1)
            if (code != 0) {
                val desc = resp.optString("descEN", resp.optString("description", resp.toString()))
                error("Server rejected unlock (code $code): $desc")
            }
            resp.getString("encryptData")
        }
    }

    // ─── Crypto & Signed Transport ────────────────────────────────────────────

    private fun sendSignedPost(
        domain: String,
        path: String,
        paramsRaw: Map<String, String>,
        ssecurityB64: String,
        cookieHeader: String
    ): JSONObject {
        val ssecurityKey = Base64.decode(ssecurityB64, Base64.DEFAULT)
        val secretKey = SecretKeySpec(ssecurityKey, "AES")
        val ivSpec = IvParameterSpec(AES_IV)

        val params = paramsRaw.toMutableMap()
        params["sid"] = "miui_unlocktool_client"
        params["data"]?.let { dataJson ->
            params["data"] = Base64.encodeToString(dataJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }

        val sortedKeys = params.keys.sorted()
        val signParams = sortedKeys.joinToString("&") { k -> "$k=${params[k]}" }
        val signStr = "POST\n$path\n$signParams"

        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(HMAC_KEY, "HmacSHA1"))
        val hmacHex = mac.doFinal(signStr.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        val currentSign = encryptString(hmacHex, secretKey, ivSpec)

        val encodedParams = sortedKeys.map { k -> "$k=${encryptString(params[k]!!, secretKey, ivSpec)}" }
        val sha1Input = "POST&$path&${encodedParams.joinToString("&")}&sign=$currentSign&$ssecurityB64"
        val signature = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1").digest(sha1Input.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )

        val formBuilder = FormBody.Builder()
        sortedKeys.forEach { k ->
            formBuilder.add(k, encryptString(params[k]!!, secretKey, ivSpec))
        }
        formBuilder.add("sign", currentSign)
        formBuilder.add("signature", signature)

        val req = Request.Builder()
            .url("$domain$path")
            .post(formBuilder.build())
            .header("User-Agent", "XiaomiPCSuite")
            .header("Cookie", cookieHeader)
            .build()

        okHttpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code}: ${resp.message}")
            }
            val rawBody = resp.body?.string() ?: throw IOException("Empty response from Xiaomi server")
            Timber.d("MiForge %s -> %d chars", path, rawBody.length)
            return decryptResponse(rawBody, secretKey, ivSpec)
        }
    }

    private fun encryptString(input: String, secretKey: SecretKeySpec, ivSpec: IvParameterSpec): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, ivSpec)
        return Base64.encodeToString(cipher.doFinal(input.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
    }

    private fun decryptResponse(b64Body: String, secretKey: SecretKeySpec, ivSpec: IvParameterSpec): JSONObject {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, secretKey, ivSpec)
        val decrypted = cipher.doFinal(Base64.decode(b64Body, Base64.DEFAULT))
        val innerJsonBytes = Base64.decode(decrypted, Base64.DEFAULT)
        return JSONObject(String(innerJsonBytes, Charsets.UTF_8))
    }

    private fun randomAlpha(len: Int): String =
        (1..len).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("")

    private fun md5(input: String): String =
        MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
