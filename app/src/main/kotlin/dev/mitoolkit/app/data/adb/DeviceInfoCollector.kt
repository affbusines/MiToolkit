package dev.mitoolkit.app.data.adb

import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.DeviceInfo
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Collects read-only device specifications from an authorized ADB session.
 */
@Singleton
class DeviceInfoCollector @Inject constructor(
    private val adbManager: AdbSessionManager
) {
    suspend fun collectFromAdb(connectionState: DeviceConnectionState): Result<DeviceInfo> {
        val propsCmd = listOf(
            "echo MODEL=$(getprop ro.product.model)",
            "echo MARKET=$(getprop ro.product.marketname)",
            "echo CODENAME=$(getprop ro.product.device)",
            "echo PROD_NAME=$(getprop ro.product.name)",
            "echo BRAND=$(getprop ro.product.brand)",
            "echo ANDROID=$(getprop ro.build.version.release)",
            "echo SDK=$(getprop ro.build.version.sdk)",
            "echo MIUI_VER=$(getprop ro.miui.ui.version.name)",
            "echo OS_NAME=$(getprop ro.mi.os.version.name)",
            "echo INCREMENTAL=$(getprop ro.build.version.incremental)",
            "echo BUILD=$(getprop ro.build.display.id)",
            "echo SECURITY=$(getprop ro.build.version.security_patch)",
            "echo REGION=$(getprop ro.miui.region)",
            "echo SLOT=$(getprop ro.boot.slot_suffix)",
            "echo VB_STATE=$(getprop ro.boot.verifiedbootstate)",
            "echo FLASH_LOCKED=$(getprop ro.boot.flash.locked)",
            "echo SERIAL=$(getprop ro.serialno)",
            "echo SU_BIN=$(which su 2>/dev/null)",
            "echo MAGISK=$(getprop init.svc.magiskd)"
        ).joinToString("; ")

        val propsResult = adbManager.runShell(propsCmd)
        val rawProps = propsResult.getOrElse { return Result.failure(it) }
        val props = parseKeyValueLines(rawProps)

        val batteryRaw = adbManager.runShell("dumpsys battery").getOrDefault("")
        val storageRaw = adbManager.runShell("df -h /data").getOrDefault("")

        val model = buildModelDisplay(props["MARKET"], props["MODEL"])
        val codename = props["CODENAME"].orFallback("Unknown")
        val brand = props["BRAND"].orFallback("Xiaomi")
        val androidVer = props["ANDROID"].orFallback("Unknown")
        val sdkVer = props["SDK"].orFallback("?")
        val osVer = buildOsVersion(props["OS_NAME"], props["MIUI_VER"], props["INCREMENTAL"])
        val buildNum = props["BUILD"].orFallback("Unknown")
        val secPatch = props["SECURITY"].orFallback("Unknown")
        val region = detectRegion(props["REGION"], props["PROD_NAME"], props["INCREMENTAL"])
        val maskedSerial = maskSerial(props["SERIAL"].orEmpty())
        val bootloader = detectBootloaderState(props["FLASH_LOCKED"], props["VB_STATE"])
        val slot = detectSlot(props["SLOT"])
        val battery = parseBattery(batteryRaw)
        val storage = parseStorage(storageRaw)
        val root = detectRoot(props["SU_BIN"], props["MAGISK"])

        return Result.success(
            DeviceInfo(
                model = model,
                codename = codename,
                brand = brand,
                androidVersion = androidVer,
                sdkVersion = sdkVer,
                osVersion = osVer,
                buildNumber = buildNum,
                securityPatch = secPatch,
                region = region,
                maskedSerial = maskedSerial,
                bootloaderState = bootloader,
                activeSlot = slot,
                batterySummary = battery,
                storageSummary = storage,
                rootState = root,
                connectionMode = connectionState.label
            )
        )
    }

    private fun parseKeyValueLines(raw: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        raw.lineSequence().forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                val key = line.substring(0, idx).trim()
                val value = line.substring(idx + 1).trim()
                map[key] = value
            }
        }
        return map
    }

    private fun buildModelDisplay(market: String?, model: String?): String {
        val mkt = market?.takeIf { it.isNotBlank() }
        val mdl = model?.takeIf { it.isNotBlank() }
        return when {
            mkt != null && mdl != null && !mkt.equals(mdl, ignoreCase = true) -> "$mkt ($mdl)"
            mkt != null -> mkt
            mdl != null -> mdl
            else -> "Unknown Model"
        }
    }

    private fun buildOsVersion(osName: String?, miuiVer: String?, incremental: String?): String {
        val hyper = osName?.takeIf { it.isNotBlank() }
        val miui = miuiVer?.takeIf { it.isNotBlank() }
        val inc = incremental?.takeIf { it.isNotBlank() }
        return when {
            hyper != null && inc != null -> "$hyper ($inc)"
            hyper != null -> hyper
            inc != null && inc.startsWith("OS", ignoreCase = true) -> "HyperOS ($inc)"
            miui != null && inc != null -> "MIUI $miui ($inc)"
            miui != null -> "MIUI $miui"
            inc != null -> inc
            else -> "Unknown"
        }
    }

    private fun detectRegion(regionProp: String?, prodName: String?, incremental: String?): String {
        val r = regionProp?.takeIf { it.isNotBlank() }
        if (r != null) return r
        val name = prodName.orEmpty().lowercase()
        val inc = incremental.orEmpty().uppercase()
        return when {
            name.endsWith("_eea") || inc.contains("EU") -> "EEA (Europe)"
            name.endsWith("_in") || inc.contains("IN") -> "India"
            name.endsWith("_global") || inc.contains("MI") -> "Global"
            name.endsWith("_ru") || inc.contains("RU") -> "Russia"
            name.endsWith("_id") || inc.contains("ID") -> "Indonesia"
            name.endsWith("_tw") || inc.contains("TW") -> "Taiwan"
            else -> "China / Other"
        }
    }

    private fun detectBootloaderState(flashLocked: String?, vbState: String?): String {
        return when {
            flashLocked == "0" || vbState.equals("orange", ignoreCase = true) -> "Unlocked"
            flashLocked == "1" || vbState.equals("green", ignoreCase = true) -> "Locked"
            else -> "Unknown (verify in Fastboot)"
        }
    }

    private fun detectSlot(slotSuffix: String?): String {
        return when (slotSuffix?.trim()) {
            "_a", "a" -> "Slot A (_a)"
            "_b", "b" -> "Slot B (_b)"
            "" -> "A-only (non-A/B)"
            else -> slotSuffix ?: "Unknown"
        }
    }

    private fun parseBattery(raw: String): String {
        if (raw.isBlank()) return "Unknown"
        var level: Int? = null
        var ac = false
        var usb = false
        var wireless = false

        raw.lineSequence().forEach { line ->
            val trimmed = line.trim()
            when {
                trimmed.startsWith("level:") -> level = trimmed.substringAfter(":").trim().toIntOrNull()
                trimmed.startsWith("AC powered:") -> ac = trimmed.substringAfter(":").trim() == "true"
                trimmed.startsWith("USB powered:") -> usb = trimmed.substringAfter(":").trim() == "true"
                trimmed.startsWith("Wireless powered:") -> wireless = trimmed.substringAfter(":").trim() == "true"
            }
        }
        val pct = level?.let { "$it%" } ?: "Unknown"
        val source = when {
            ac -> "Charging (AC)"
            usb -> "Charging (USB)"
            wireless -> "Charging (Wireless)"
            else -> "Discharging"
        }
        return "$pct • $source"
    }

    private fun parseStorage(raw: String): String {
        val dataLine = raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("Filesystem") }
            .lastOrNull() ?: return "Unknown"

        val parts = dataLine.split(Regex("\\s+"))
        // Typical df -h columns: Filesystem Size Used Avail Use% Mounted
        return if (parts.size >= 5) {
            "${parts[2]} used / ${parts[1]} total (${parts[3]} free, ${parts[4]})"
        } else {
            dataLine
        }
    }

    private fun detectRoot(suBin: String?, magiskSvc: String?): String {
        val hasSu = !suBin.isNullOrBlank() && suBin.contains("su")
        val hasMagisk = !magiskSvc.isNullOrBlank()
        return when {
            hasMagisk -> "Rooted (Magisk)"
            hasSu -> "Rooted (su binary found)"
            else -> "Not detected"
        }
    }

    private fun maskSerial(serial: String): String {
        if (serial.isBlank()) return "Unavailable"
        if (serial.length <= 5) return "•••••"
        return "${serial.take(3)}••••${serial.takeLast(2)}"
    }

    private fun String?.orFallback(fallback: String): String =
        this?.takeIf { it.isNotBlank() } ?: fallback
}
