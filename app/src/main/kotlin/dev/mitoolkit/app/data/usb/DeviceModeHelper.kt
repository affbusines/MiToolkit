package dev.mitoolkit.app.data.usb

import dev.mitoolkit.app.data.adb.AdbSessionManager
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class RebootTarget(val label: String) {
    SYSTEM("System"),
    BOOTLOADER("Fastboot (Bootloader)"),
    RECOVERY("Recovery"),
    FASTBOOTD("Fastbootd (Userspace)")
}

/**
 * Handles mode switching (FR-1.7) across ADB and Fastboot states.
 */
@Singleton
class DeviceModeHelper @Inject constructor(
    private val usbMonitor: UsbDeviceMonitor,
    private val adbManager: AdbSessionManager,
    private val fastbootManager: FastbootSessionManager
) {
    suspend fun rebootTo(target: RebootTarget): Result<String> {
        val state = usbMonitor.connectionState.value
        Timber.i("Mode switch requested -> %s (current state: %s)", target.label, state.name)

        return when (state) {
            DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> {
                val cmd = when (target) {
                    RebootTarget.SYSTEM -> "reboot"
                    RebootTarget.BOOTLOADER -> "reboot bootloader"
                    RebootTarget.RECOVERY -> "reboot recovery"
                    RebootTarget.FASTBOOTD -> "reboot fastboot"
                }
                adbManager.runShell(cmd).map { "Rebooting to ${target.label} via ADB..." }
            }
            DeviceConnectionState.FASTBOOT -> {
                val cmd = when (target) {
                    RebootTarget.SYSTEM -> "reboot"
                    RebootTarget.BOOTLOADER -> "reboot-bootloader"
                    RebootTarget.RECOVERY -> "reboot-recovery"
                    RebootTarget.FASTBOOTD -> "reboot-fastboot"
                }
                fastbootManager.runCommand(cmd).map { "Rebooting to ${target.label} via Fastboot..." }
            }
            else -> Result.failure(
                IllegalStateException("Connect and authorize ADB or enter Fastboot mode first.")
            )
        }
    }
}
