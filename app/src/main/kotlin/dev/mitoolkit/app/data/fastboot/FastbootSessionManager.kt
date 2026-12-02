package dev.mitoolkit.app.data.fastboot

import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.FastbootDeviceInfo
import dev.mitoolkit.app.domain.model.UsbModeGuess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Executes Fastboot commands and queries device variables over USB-OTG.
 */
@Singleton
class FastbootSessionManager @Inject constructor(
    private val usbMonitor: UsbDeviceMonitor
) {
    suspend fun readDeviceInfo(): Result<FastbootDeviceInfo> = withContext(Dispatchers.IO) {
        withConnection { conn ->
            val product = safeGetVar(conn, "product")
            val unlocked = safeGetVar(conn, "unlocked")
            val currentSlot = safeGetVar(conn, "current-slot").ifBlank { "none (A-only)" }
            val slotCount = safeGetVar(conn, "slot-count").ifBlank { "1" }
            val anti = safeGetVar(conn, "anti").ifBlank { "N/A" }
            val maxDl = safeGetVar(conn, "max-download-size").ifBlank { "Unknown" }
            val serial = maskSerial(safeGetVar(conn, "serialno"))

            FastbootDeviceInfo(
                product = product.ifBlank { "Unknown" },
                unlocked = when (unlocked.lowercase()) {
                    "yes", "true", "1" -> "Unlocked (yes)"
                    "no", "false", "0" -> "Locked (no)"
                    else -> unlocked.ifBlank { "Unknown" }
                },
                currentSlot = currentSlot,
                slotCount = slotCount,
                antiRollback = anti,
                maxDownloadSize = maxDl,
                maskedSerial = serial
            )
        }
    }

    suspend fun runCommand(rawCommand: String): Result<String> = withContext(Dispatchers.IO) {
        val cmd = rawCommand.trim().removePrefix("fastboot ").trim()
        if (cmd.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Empty fastboot command"))
        }

        Timber.i("Fastboot > %s", cmd)
        withConnection { conn ->
            val wireCmd = normalizeToWireCommand(cmd)
            val resp = conn.command(wireCmd)
            buildString {
                resp.infoLines.forEach { appendLine(it) }
                if (resp.message.isNotBlank()) {
                    appendLine(resp.message)
                }
                append("OKAY")
            }.trimEnd()
        }.onSuccess { out ->
            Timber.i("Fastboot < %s", out.take(200))
        }.onFailure { err ->
            Timber.e(err, "Fastboot command failed: %s", cmd)
        }
    }

    suspend fun flashPartition(
        partition: String,
        imageFile: java.io.File,
        maxDownloadSize: Long = 512L * 1024L * 1024L,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        Timber.i("Fastboot flash %s (%s)", partition, imageFile.name)
        withConnection { conn ->
            val resp = conn.flashImage(partition, imageFile, maxDownloadSize, onProgress)
            resp.message.ifBlank { "OKAY" }
        }
    }

    suspend fun bootRecoveryImage(
        imageFile: java.io.File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<String> = withContext(Dispatchers.IO) {
        Timber.i("Fastboot boot %s", imageFile.name)
        withConnection { conn ->
            val resp = conn.bootImage(imageFile, onProgress)
            resp.message.ifBlank { "OKAY" }
        }
    }

    /**
     * Queries the device unlock token via `getvar:token` or `oem get_token`.
     */
    suspend fun readDeviceToken(): Result<String> = withContext(Dispatchers.IO) {
        withConnection { conn ->
            fun cleanToken(raw: String): String {
                return raw
                    .replace(Regex("(?i)\\(bootloader\\)\\s*|token:\\s*|INFO\\s*|OKAY\\s*"), "")
                    .replace(Regex("\\s+"), "")
                    .trim()
            }

            val varToken = runCatching { conn.getVar("token") }.getOrDefault("")
            val cleanedVar = cleanToken(varToken)
            if (cleanedVar.isNotBlank() && !cleanedVar.contains("FAIL", ignoreCase = true)) {
                return@withConnection cleanedVar
            }

            val oemResp = conn.command("oem get_token")
            val combinedOem = (oemResp.infoLines + oemResp.message).joinToString("")
            val cleanedOem = cleanToken(combinedOem)
            if (cleanedOem.isNotBlank() && !cleanedOem.contains("FAIL", ignoreCase = true)) {
                return@withConnection cleanedOem
            }

            throw IllegalStateException("Device did not return an unlock token (var='$varToken', oem='$combinedOem')")
        }
    }

    /**
     * Stages Xiaomi signed `encryptData` bytes (`download:<size>`) and issues `oem unlock`
     * over the same Fastboot USB session.
     */
    suspend fun stageAndUnlock(encryptDataBytes: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        Timber.i("Fastboot stage (%d bytes) + oem unlock", encryptDataBytes.size)
        withConnection { conn ->
            val dlResp = conn.downloadData(encryptDataBytes)
            val unlockResp = conn.command("oem unlock", timeoutMs = 30_000)
            buildString {
                if (dlResp.message.isNotBlank()) appendLine("Stage: ${dlResp.message}")
                unlockResp.infoLines.forEach { appendLine(it) }
                if (unlockResp.message.isNotBlank()) appendLine(unlockResp.message)
                append("OKAY")
            }.trimEnd()
        }
    }

    private suspend fun <T> withConnection(block: (FastbootUsbConnection) -> T): Result<T> {
        val usbManager = usbMonitor.getUsbManager()
            ?: return Result.failure(IllegalStateException("USB Host API unavailable"))

        val fbSnapshot = usbMonitor.devices.value.firstOrNull {
            it.detectedMode == UsbModeGuess.FASTBOOT && it.hasPermission
        } ?: return Result.failure(
            IllegalStateException("No Fastboot device with USB permission connected")
        )

        val rawDevice = usbMonitor.getRawDevice(fbSnapshot.deviceId)
            ?: return Result.failure(IllegalStateException("Fastboot device disconnected"))

        return runCatching {
            val conn = FastbootUsbConnection.open(usbManager, rawDevice)
            try {
                block(conn)
            } finally {
                conn.close()
            }
        }
    }

    private fun safeGetVar(conn: FastbootUsbConnection, name: String): String =
        runCatching { conn.getVar(name) }.getOrDefault("")

    private fun normalizeToWireCommand(cmd: String): String {
        val trimmed = cmd.trim()
        val parts = trimmed.split(Regex("\\s+"))
        return when {
            trimmed.startsWith("getvar ") -> "getvar:" + trimmed.removePrefix("getvar ").trim()
            trimmed.startsWith("oem ") -> trimmed
            trimmed == "reboot bootloader" || trimmed == "reboot-bootloader" -> "reboot-bootloader"
            trimmed == "reboot recovery" || trimmed == "reboot-recovery" -> "reboot-recovery"
            trimmed == "reboot fastboot" || trimmed == "reboot-fastboot" -> "reboot-fastboot"
            trimmed.startsWith("erase ") -> "erase:" + trimmed.removePrefix("erase ").trim()
            trimmed.startsWith("set_active ") -> "set_active:" + trimmed.removePrefix("set_active ").trim()
            parts.firstOrNull() == "delete-logical-partition" && parts.size >= 2 ->
                "delete-logical-partition:${parts[1]}"
            parts.firstOrNull() == "create-logical-partition" && parts.size >= 3 ->
                "create-logical-partition:${parts[1]}:${parts[2]}"
            parts.firstOrNull() == "resize-logical-partition" && parts.size >= 3 ->
                "resize-logical-partition:${parts[1]}:${parts[2]}"
            parts.firstOrNull() == "update-super" && parts.size >= 2 ->
                "update-super:${parts[1]}"
            else -> trimmed
        }
    }

    private fun maskSerial(serial: String): String {
        if (serial.isBlank()) return "Unavailable"
        if (serial.length <= 5) return "•••••"
        return "${serial.take(3)}••••${serial.takeLast(2)}"
    }
}
