package dev.mitoolkit.app.domain.model

/**
 * Device variables queried from Fastboot via `getvar`.
 */
data class FastbootDeviceInfo(
    val product: String,
    val unlocked: String,
    val currentSlot: String,
    val slotCount: String,
    val antiRollback: String,
    val maxDownloadSize: String,
    val maskedSerial: String
) {
    fun toExportableReport(): String = buildString {
        appendLine("=== MiToolkit Fastboot Report ===")
        appendLine("Product (codename) : $product")
        appendLine("Bootloader Unlocked: $unlocked")
        appendLine("Current Slot       : $currentSlot")
        appendLine("Slot Count         : $slotCount")
        appendLine("Anti-Rollback      : $antiRollback")
        appendLine("Max Download Size  : $maxDownloadSize")
        appendLine("Serial (masked)    : $maskedSerial")
        appendLine("=================================")
    }
}
