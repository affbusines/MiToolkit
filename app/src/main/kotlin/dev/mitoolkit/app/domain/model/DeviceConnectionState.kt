package dev.mitoolkit.app.domain.model

/**
 * Target device connection state machine (PRD Section 3).
 */
enum class DeviceConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    PERMISSION_REQUIRED("USB Permission Required"),
    CONNECTED_ADB_AUTHORIZED("ADB Authorized"),
    CONNECTED_ADB_UNAUTHORIZED("ADB Unauthorized"),
    FASTBOOT("Fastboot"),
    RECOVERY("Recovery"),
    ADB_SIDELOAD("ADB Sideload"),
    UNKNOWN_USB("Unknown USB Device")
}
