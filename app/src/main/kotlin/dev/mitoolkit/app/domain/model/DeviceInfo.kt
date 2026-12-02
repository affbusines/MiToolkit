package dev.mitoolkit.app.domain.model

/**
 * Aggregated read-only target device telemetry collected via ADB (or Fastboot in Step 1.4).
 * Sensitive identifiers like serial numbers are stored/displayed masked by default.
 */
data class DeviceInfo(
    val model: String,
    val codename: String,
    val brand: String,
    val androidVersion: String,
    val sdkVersion: String,
    val osVersion: String,
    val buildNumber: String,
    val securityPatch: String,
    val region: String,
    val maskedSerial: String,
    val bootloaderState: String,
    val activeSlot: String,
    val batterySummary: String,
    val storageSummary: String,
    val rootState: String,
    val connectionMode: String
) {
    fun toExportableReport(): String = buildString {
        appendLine("=== MiToolkit Device Report ===")
        appendLine("Connection Mode : $connectionMode")
        appendLine("Brand / Model   : $brand $model")
        appendLine("Codename        : $codename")
        appendLine("Region          : $region")
        appendLine("Android         : $androidVersion (API $sdkVersion)")
        appendLine("HyperOS / MIUI  : $osVersion")
        appendLine("Build Number    : $buildNumber")
        appendLine("Security Patch  : $securityPatch")
        appendLine("Serial (masked) : $maskedSerial")
        appendLine("Bootloader      : $bootloaderState")
        appendLine("Active Slot     : $activeSlot")
        appendLine("Battery         : $batterySummary")
        appendLine("Storage (/data) : $storageSummary")
        appendLine("Root State      : $rootState")
        appendLine("===============================")
    }
}
