package dev.mitoolkit.app.data.dialer

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.adb.AdbSessionManager
import dev.mitoolkit.app.data.adb.DeviceInfoCollector
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

data class DialerCompatibilityStatus(
    val isReady: Boolean,
    val summary: String,
    val hasGoogleDialer: Boolean,
    val isRooted: Boolean,
    val androidVersion: String,
    val region: String
)

@Singleton
class HyperOsDialerRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val adbManager: AdbSessionManager,
    private val deviceInfoCollector: DeviceInfoCollector
) {
    suspend fun checkCompatibility(state: DeviceConnectionState): Result<DialerCompatibilityStatus> =
        withContext(Dispatchers.IO) {
            val info = deviceInfoCollector.collectFromAdb(state).getOrElse {
                return@withContext Result.failure(it)
            }
            val pkgCheck = adbManager.runShell("pm list packages com.google.android.dialer").getOrDefault("")
            val hasGoogleDialer = pkgCheck.contains("com.google.android.dialer")
            val isRooted = info.rootState.contains("Rooted", ignoreCase = true)
            val sdk = info.sdkVersion.toIntOrNull() ?: 0
            val compatible = sdk >= 31 // Android 12+ (MIUI 13/14 / HyperOS)

            val summary = buildString {
                append(if (compatible) "Compatible (Android ${info.androidVersion}, ${info.region})" else "Android 12+ recommended")
                append(if (isRooted) " • Root detected (Magisk module or APK install supported)" else " • Non-root (ADB pm install only; system-signed APKs may require Magisk/Recovery)")
            }

            Result.success(
                DialerCompatibilityStatus(
                    isReady = compatible,
                    summary = summary,
                    hasGoogleDialer = hasGoogleDialer,
                    isRooted = isRooted,
                    androidVersion = info.androidVersion,
                    region = info.region
                )
            )
        }

    /**
     * Extracts APKs from a HyperOS Dialer package ZIP (e.g. HyperOS_Dialer_V3...zip) or installs a single APK over ADB.
     */
    suspend fun installFromPackageFile(
        packageFile: File,
        onLog: (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val apks = mutableListOf<File>()
            val workDir = File(context.cacheDir, "dialer_install").apply {
                deleteRecursively()
                mkdirs()
            }

            if (packageFile.name.lowercase().endsWith(".zip")) {
                onLog("Extracting APKs from ${packageFile.name}...")
                ZipInputStream(BufferedInputStream(FileInputStream(packageFile), 64 * 1024)).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val lower = entry.name.lowercase()
                        if (!entry.isDirectory && lower.endsWith(".apk") &&
                            !lower.contains("overlay")
                        ) {
                            val outApk = File(workDir, File(entry.name).name)
                            FileOutputStream(outApk).use { fos ->
                                zis.copyTo(fos, 64 * 1024)
                            }
                            onLog("Found APK: ${outApk.name} (${outApk.length() / 1024} KB)")
                            apks.add(outApk)
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            } else if (packageFile.name.lowercase().endsWith(".apk")) {
                apks.add(packageFile)
            } else {
                error("Please select a .zip or .apk HyperOS Dialer package")
            }

            if (apks.isEmpty()) {
                error("No installable APKs found inside ${packageFile.name}")
            }

            for (apk in apks) {
                val remotePath = "/data/local/tmp/${apk.name}"
                onLog("Pushing ${apk.name} to $remotePath...")
                adbManager.pushFile(apk, remotePath).getOrThrow()

                onLog("Installing ${apk.name} via pm install...")
                val out = adbManager.runShell("pm install -r -d $remotePath").getOrThrow()
                onLog("pm install output: $out")
                adbManager.runShell("rm -f $remotePath")
                if (out.contains("Failure", ignoreCase = true)) {
                    error("Install failed for ${apk.name}: $out\nNote: System-signed MIUI/HyperOS Dialer APKs require Magisk/Recovery flashing if non-root install is rejected.")
                }
            }
            onLog("HyperOS Dialer installation completed!")
        }
    }

    suspend fun uninstallGoogleDialer(): Result<String> =
        adbManager.runShell("pm uninstall -k --user 0 com.google.android.dialer")

    suspend fun rollbackGoogleDialer(): Result<String> =
        adbManager.runShell("cmd package install-existing com.google.android.dialer")
}
