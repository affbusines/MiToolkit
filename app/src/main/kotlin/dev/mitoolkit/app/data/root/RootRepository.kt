package dev.mitoolkit.app.data.root

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.adb.AdbSessionManager
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

data class RootAnalysis(
    val targetPartition: String, // "init_boot" or "boot"
    val activeSlot: String,
    val kernelVersion: String,
    val androidVersion: String,
    val recommendedMethod: String,
    val currentRootState: String,
    val bootloaderUnlocked: Boolean?
)

data class OfficialRootRelease(
    val name: String,
    val tag: String,
    val apkUrl: String,
    val fileName: String,
    val releasePageUrl: String
)

@Singleton
class RootRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usbMonitor: UsbDeviceMonitor,
    private val adbManager: AdbSessionManager,
    private val fastbootManager: FastbootSessionManager,
    private val okHttpClient: OkHttpClient
) {
    val backupDir: File by lazy {
        File(context.filesDir, "backups").apply { mkdirs() }
    }

    suspend fun analyzeDevice(): Result<RootAnalysis> = withContext(Dispatchers.IO) {
        when (usbMonitor.connectionState.value) {
            DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> {
                val out = adbManager.runShell(
                    "echo SDK=$(getprop ro.build.version.sdk); " +
                        "echo AND=$(getprop ro.build.version.release); " +
                        "echo SLOT=$(getprop ro.boot.slot_suffix); " +
                        "echo KERNEL=$(uname -r); " +
                        "echo INIT_BOOT=$(ls /dev/block/by-name/init_boot* 2>/dev/null | head -n 1); " +
                        "echo SU=$(which su 2>/dev/null); " +
                        "echo LOCKED=$(getprop ro.boot.flash.locked)"
                ).getOrElse { return@withContext Result.failure(it) }

                val map = out.lineSequence().mapNotNull { line ->
                    val i = line.indexOf('=')
                    if (i > 0) line.substring(0, i).trim() to line.substring(i + 1).trim() else null
                }.toMap()

                val sdk = map["SDK"]?.toIntOrNull() ?: 0
                val hasInitBoot = !map["INIT_BOOT"].isNullOrBlank() || sdk >= 33
                val partition = if (hasInitBoot) "init_boot" else "boot"
                val kernel = map["KERNEL"].orEmpty().ifBlank { "Unknown" }
                val method = recommendMethod(kernel, sdk)

                Result.success(
                    RootAnalysis(
                        targetPartition = partition,
                        activeSlot = map["SLOT"].orEmpty().ifBlank { "none" },
                        kernelVersion = kernel,
                        androidVersion = map["AND"].orEmpty().ifBlank { "Unknown" },
                        recommendedMethod = method,
                        currentRootState = if (!map["SU"].isNullOrBlank()) "Rooted" else "Not Rooted",
                        bootloaderUnlocked = when (map["LOCKED"]) {
                            "0" -> true
                            "1" -> false
                            else -> null
                        }
                    )
                )
            }
            DeviceConnectionState.FASTBOOT -> {
                val fb = fastbootManager.readDeviceInfo().getOrElse { return@withContext Result.failure(it) }
                val hasInitBoot = fastbootManager.runCommand("getvar:partition-size:init_boot_${fb.currentSlot.removePrefix("_")}")
                    .getOrNull()?.contains("0x0") == false
                Result.success(
                    RootAnalysis(
                        targetPartition = if (hasInitBoot) "init_boot" else "boot",
                        activeSlot = fb.currentSlot,
                        kernelVersion = "Unavailable in Fastboot",
                        androidVersion = "Unavailable in Fastboot",
                        recommendedMethod = "Magisk / KernelSU (check kernel in ADB)",
                        currentRootState = "Check in ADB",
                        bootloaderUnlocked = fb.unlocked.contains("Unlocked", ignoreCase = true)
                    )
                )
            }
            else -> Result.failure(IllegalStateException("Connect device in ADB or Fastboot mode"))
        }
    }

    suspend fun fetchOfficialReleases(): Result<List<OfficialRootRelease>> = withContext(Dispatchers.IO) {
        val repos = listOf(
            "Magisk" to "topjohnwu/Magisk",
            "KernelSU" to "tiann/KernelSU",
            "APatch" to "bmax121/APatch"
        )
        runCatching {
            repos.mapNotNull { (title, repo) ->
                runCatching {
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/$repo/releases/latest")
                        .header("Accept", "application/vnd.github+json")
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) return@use null
                        val json = JSONObject(resp.body?.string().orEmpty())
                        val tag = json.optString("tag_name", "latest")
                        val htmlUrl = json.optString("html_url", "https://github.com/$repo/releases")
                        val assets = json.optJSONArray("assets")
                        var apkUrl = ""
                        var apkName = "${title}_$tag.apk"
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val asset = assets.getJSONObject(i)
                                val name = asset.optString("name")
                                if (name.endsWith(".apk", ignoreCase = true)) {
                                    apkUrl = asset.optString("browser_download_url")
                                    apkName = name
                                    break
                                }
                            }
                        }
                        if (apkUrl.isBlank()) return@use null
                        OfficialRootRelease(title, tag, apkUrl, apkName, htmlUrl)
                    }
                }.onFailure { Timber.w(it, "Failed to fetch $title release") }.getOrNull()
            }
        }
    }

    /**
     * Verifies that [imgFile] has a valid Android Boot Image ("ANDROID!") header (Step 8.3).
     */
    fun verifyBootImageHeader(imgFile: File): Result<String> {
        if (!imgFile.exists() || imgFile.length() < 4096) {
            return Result.failure(IllegalArgumentException("File is too small to be a valid boot/init_boot image"))
        }
        val magic = ByteArray(8)
        FileInputStream(imgFile).use { it.read(magic) }
        val magicStr = String(magic, Charsets.US_ASCII)
        return if (magicStr == "ANDROID!") {
            Result.success("Valid Android Boot Image (${imgFile.length() / (1024 * 1024)} MB)")
        } else {
            Result.failure(IllegalArgumentException("Invalid boot image header (expected 'ANDROID!', got '$magicStr')"))
        }
    }

    fun saveStockBackup(sourceFile: File, partition: String): File {
        val dest = File(backupDir, "stock_${partition}.img")
        FileInputStream(sourceFile).use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output, 64 * 1024) }
        }
        return dest
    }

    fun getStockBackup(partition: String): File? =
        File(backupDir, "stock_${partition}.img").takeIf { it.exists() }

    suspend fun flashBootPartition(partition: String, imgFile: File, slot: String?): Result<String> {
        val target = if (!slot.isNullOrBlank() && slot != "none" && !slot.contains("A-only")) {
            val cleanSlot = slot.removePrefix("Slot ").removePrefix("_").trim().take(1).lowercase()
            if (cleanSlot == "a" || cleanSlot == "b") "${partition}_$cleanSlot" else partition
        } else {
            partition
        }
        return fastbootManager.flashPartition(target, imgFile)
    }

    private fun recommendMethod(kernel: String, sdk: Int): String {
        val major = kernel.substringBefore('.').toIntOrNull() ?: 0
        val minor = kernel.substringAfter('.').substringBefore('.').toIntOrNull() ?: 0
        val isGki = major > 5 || (major == 5 && minor >= 10)
        return when {
            isGki && sdk >= 31 -> "KernelSU (GKI $major.$minor) or Magisk / APatch"
            else -> "Magisk (patched boot/init_boot) or APatch"
        }
    }
}
