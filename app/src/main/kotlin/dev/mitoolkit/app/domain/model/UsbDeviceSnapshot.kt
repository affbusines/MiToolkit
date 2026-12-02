package dev.mitoolkit.app.domain.model

/**
 * Guessed protocol mode based on USB interface descriptors.
 */
enum class UsbModeGuess(val label: String) {
    ADB("ADB Interface"),
    FASTBOOT("Fastboot Interface"),
    UNKNOWN("Unknown / Other")
}

/**
 * Metadata for a single USB interface on the connected device.
 */
data class UsbInterfaceSnapshot(
    val id: Int,
    val interfaceClass: Int,
    val interfaceSubclass: Int,
    val interfaceProtocol: Int,
    val endpointCount: Int,
    val modeGuess: UsbModeGuess
)

/**
 * Read-only snapshot of an attached Android USB device and its IDs.
 */
data class UsbDeviceSnapshot(
    val deviceId: Int,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val vendorName: String,
    val manufacturerName: String?,
    val productName: String?,
    val serialNumber: String?,
    val deviceClass: Int,
    val interfaces: List<UsbInterfaceSnapshot>,
    val hasPermission: Boolean,
    val detectedMode: UsbModeGuess
) {
    val vendorIdHex: String
        get() = "0x%04X".format(vendorId)

    val productIdHex: String
        get() = "0x%04X".format(productId)

    val usbIdPair: String
        get() = "%04x:%04x".format(vendorId, productId)

    val displayTitle: String
        get() = productName?.takeIf { it.isNotBlank() }
            ?: manufacturerName?.takeIf { it.isNotBlank() }
            ?: "$vendorName Device"
}
