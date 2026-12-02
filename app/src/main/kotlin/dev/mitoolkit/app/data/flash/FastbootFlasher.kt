package dev.mitoolkit.app.data.flash

import android.content.Context
import android.os.BatteryManager
import com.github.luben.zstd.ZstdInputStream
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.CheckStatus
import dev.mitoolkit.app.domain.model.DetectedFlashOption
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.FastbootDeviceInfo
import dev.mitoolkit.app.domain.model.FlashStep
import dev.mitoolkit.app.domain.model.FlashStepAction
import dev.mitoolkit.app.domain.model.ParsedRomPlan
import dev.mitoolkit.app.domain.model.PreflightCheckItem
import kotlinx.coroutines.delay
import timber.log.Timber
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FastbootFlasher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usbMonitor: UsbDeviceMonitor,
    private val fastbootManager: FastbootSessionManager
) {
    fun runPreflightChecks(
        plan: ParsedRomPlan,
        fbInfo: FastbootDeviceInfo?,
        option: DetectedFlashOption?
    ): List<PreflightCheckItem> {
        val checks = mutableListOf<PreflightCheckItem>()

        // 1. Fastboot connection
        val isFastboot = usbMonitor.connectionState.value == DeviceConnectionState.FASTBOOT
        checks.add(
            PreflightCheckItem(
                title = "Fastboot Connection",
                status = if (isFastboot) CheckStatus.PASS else CheckStatus.FAIL,
                detail = if (isFastboot) "Target connected in Fastboot mode" else "Connect target phone in Fastboot mode"
            )
        )

        // 2. Codename verification
        val romCode = plan.detectedCodename
        val targetCode = fbInfo?.product
        val codenameCheck = when {
            targetCode == null || targetCode == "Unknown" -> CheckStatus.WARN to "Target codename unknown (query Fastboot)"
            romCode == null -> CheckStatus.WARN to "ROM codename not detected in script; verify manually"
            targetCode.equals(romCode, ignoreCase = true) ||
                romCode.startsWith(targetCode, ignoreCase = true) ||
                targetCode.startsWith(romCode, ignoreCase = true) -> CheckStatus.PASS to "Matched: $targetCode"
            else -> CheckStatus.FAIL to "MISMATCH! Target is '$targetCode', ROM is '$romCode'"
        }
        checks.add(PreflightCheckItem("Codename Match", codenameCheck.first, codenameCheck.second))

        // 3. Bootloader unlocked
        val unlocked = fbInfo?.unlocked?.contains("Unlocked", ignoreCase = true) == true
        checks.add(
            PreflightCheckItem(
                title = "Bootloader State",
                status = if (unlocked) CheckStatus.PASS else CheckStatus.FAIL,
                detail = fbInfo?.unlocked ?: "Unknown (must be unlocked to flash)"
            )
        )

        // 4. Anti-rollback check
        checks.add(
            PreflightCheckItem(
                title = "Anti-Rollback (getvar anti)",
                status = if (fbInfo != null && fbInfo.antiRollback != "N/A") CheckStatus.PASS else CheckStatus.WARN,
                detail = "Device anti=${fbInfo?.antiRollback ?: "Unknown"} — never flash an older ARB version"
            )
        )

        // 5. Missing image files check
        val missing = plan.steps.filter { it.action == FlashStepAction.FLASH && (it.imageFile == null || !it.imageFile.exists()) }
        checks.add(
            PreflightCheckItem(
                title = "Image Files",
                status = if (missing.isEmpty() && plan.steps.isNotEmpty()) CheckStatus.PASS else CheckStatus.FAIL,
                detail = if (missing.isEmpty()) "${plan.steps.size} steps ready" else "Missing ${missing.size} image(s)"
            )
        )

        // 6. Host battery
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        checks.add(
            PreflightCheckItem(
                title = "Host Battery",
                status = if (pct >= 50 || pct < 0) CheckStatus.PASS else CheckStatus.WARN,
                detail = if (pct >= 0) "$pct% (recommended >= 50%)" else "Unknown"
            )
        )

        // 7. Lock warning
        if (option?.isLockBootloader == true) {
            checks.add(
                PreflightCheckItem(
                    title = "Bootloader Lock Warning",
                    status = CheckStatus.WARN,
                    detail = "Clean all & lock will RELOCK bootloader (only safe on matching stock region ROM)"
                )
            )
        }

        return checks
    }

    suspend fun executeStep(
        step: FlashStep,
        maxDownloadSize: Long,
        dryRun: Boolean,
        onProgress: (Long, Long) -> Unit
    ): Result<String> {
        if (dryRun) {
            return Result.success("[DRY-RUN] ${step.rawCommand}")
        }

        val result = when (step.action) {
            FlashStepAction.FLASH -> {
                val part = step.partition ?: return Result.failure(IllegalArgumentException("Missing partition"))
                val file = step.imageFile ?: return Result.failure(IllegalArgumentException("Missing image file for $part"))
                if (file.name.endsWith(".zst", ignoreCase = true)) {
                    flashZstdImage(part, file, maxDownloadSize, onProgress)
                } else {
                    fastbootManager.flashPartition(part, file, maxDownloadSize, onProgress)
                }
            }
            FlashStepAction.ERASE -> fastbootManager.runCommand("erase ${step.partition}")
            FlashStepAction.SET_ACTIVE -> fastbootManager.runCommand("set_active ${step.partition}")
            FlashStepAction.OEM -> fastbootManager.runCommand("oem ${step.partition}")
            FlashStepAction.REBOOT -> fastbootManager.runCommand("reboot")
            FlashStepAction.RAW_FASTBOOT -> {
                val raw = step.partition ?: step.rawCommand.removePrefix("fastboot ").trim()
                fastbootManager.runCommand(raw)
            }
        }

        if (result.isSuccess && step.waitReconnect) {
            waitForFastbootReconnect()
        }
        return result
    }

    private suspend fun flashZstdImage(
        partition: String,
        zstFile: File,
        maxDownloadSize: Long,
        onProgress: (Long, Long) -> Unit
    ): Result<String> {
        val tempImg = File(context.cacheDir, "flash_${System.currentTimeMillis()}_$partition.img")
        return try {
            Timber.i("Decompressing %s before flashing...", zstFile.name)
            ZstdInputStream(BufferedInputStream(FileInputStream(zstFile), 128 * 1024)).use { zis ->
                FileOutputStream(tempImg).use { fos ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val n = zis.read(buf)
                        if (n == -1) break
                        fos.write(buf, 0, n)
                    }
                }
            }
            fastbootManager.flashPartition(partition, tempImg, maxDownloadSize, onProgress)
        } finally {
            tempImg.delete()
        }
    }

    private suspend fun waitForFastbootReconnect() {
        Timber.i("Waiting for device to re-enumerate in Fastboot / Fastbootd...")
        delay(2500L)
        repeat(40) {
            if (usbMonitor.connectionState.value == DeviceConnectionState.FASTBOOT) {
                delay(1000L)
                return
            }
            delay(500L)
        }
    }

    fun saveFlashReport(romDir: File, modeLabel: String, steps: List<FlashStep>): File {
        val reportsDir = File(context.filesDir, "logs").apply { mkdirs() }
        val reportFile = File(reportsDir, "flash_report_${System.currentTimeMillis()}.txt")
        val content = buildString {
            appendLine("=== MiToolkit ROM Flash Report ===")
            appendLine("ROM Directory : ${romDir.name}")
            appendLine("Flash Mode    : $modeLabel")
            appendLine("Steps (${steps.size}):")
            steps.forEach { s ->
                appendLine("  [${s.status.name}] ${s.rawCommand} -> ${s.message ?: ""}")
            }
        }
        reportFile.writeText(content)
        return reportFile
    }
}
