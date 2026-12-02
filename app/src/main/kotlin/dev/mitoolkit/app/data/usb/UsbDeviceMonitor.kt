package dev.mitoolkit.app.data.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.UsbDeviceSnapshot
import dev.mitoolkit.app.domain.model.UsbInterfaceSnapshot
import dev.mitoolkit.app.domain.model.UsbModeGuess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monitors USB-OTG device attach/detach events and handles Android USB Host permissions.
 */
@Singleton
class UsbDeviceMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val ACTION_USB_PERMISSION = "dev.mitoolkit.app.USB_PERMISSION"

        // Standard Android ADB / Fastboot USB interface descriptors
        private const val USB_CLASS_VENDOR_SPEC = 0xFF
        private const val ADB_SUBCLASS = 0x42
        private const val ADB_PROTOCOL = 0x01
        private const val FASTBOOT_PROTOCOL = 0x03

        private val KNOWN_VENDORS = mapOf(
            0x2717 to "Xiaomi",
            0x18D1 to "Google / Android",
            0x05C6 to "Qualcomm",
            0x0E8D to "MediaTek",
            0x04E8 to "Samsung",
            0x22B8 to "Motorola",
            0x2A70 to "OnePlus",
            0x12D1 to "Huawei"
        )
    }

    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    private val _devices = MutableStateFlow<List<UsbDeviceSnapshot>>(emptyList())
    val devices: StateFlow<List<UsbDeviceSnapshot>> = _devices.asStateFlow()

    private val _connectionState = MutableStateFlow(DeviceConnectionState.DISCONNECTED)
    val connectionState: StateFlow<DeviceConnectionState> = _connectionState.asStateFlow()

    private val _lastEventMessage = MutableStateFlow<String?>(null)
    val lastEventMessage: StateFlow<String?> = _lastEventMessage.asStateFlow()

    @Volatile
    private var isAdbAuthorized: Boolean = false

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    val device = extractUsbDevice(intent)
                    Timber.i("USB attached: %s (%04x:%04x)", device?.deviceName, device?.vendorId ?: 0, device?.productId ?: 0)
                    _lastEventMessage.value = "USB device attached"
                    refreshDevices()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    val device = extractUsbDevice(intent)
                    Timber.i("USB detached: %s (%04x:%04x)", device?.deviceName, device?.vendorId ?: 0, device?.productId ?: 0)
                    isAdbAuthorized = false
                    _lastEventMessage.value = "USB device disconnected"
                    refreshDevices()
                }
                ACTION_USB_PERMISSION -> {
                    val device = extractUsbDevice(intent)
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    Timber.i("USB permission %s for %s", if (granted) "GRANTED" else "DENIED", device?.deviceName)
                    _lastEventMessage.value = if (granted) {
                        "USB permission granted"
                    } else {
                        "USB permission denied by user"
                    }
                    refreshDevices()
                }
            }
        }
    }

    init {
        registerReceiver()
        refreshDevices()
    }

    private fun registerReceiver() {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        ContextCompat.registerReceiver(
            context,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    /**
     * Scans all currently attached USB devices and updates flows.
     */
    fun refreshDevices() {
        val manager = usbManager ?: run {
            Timber.w("UsbManager not available on this host")
            _devices.value = emptyList()
            _connectionState.value = DeviceConnectionState.DISCONNECTED
            return
        }

        val rawDevices = manager.deviceList.values.toList()
        val snapshots = rawDevices.map { device ->
            val hasPerm = manager.hasPermission(device)
            mapToSnapshot(device, hasPerm)
        }

        _devices.value = snapshots
        _connectionState.value = computeConnectionState(snapshots)
    }

    /**
     * Requests Android USB Host permission for the given [deviceId].
     */
    fun requestPermission(deviceId: Int) {
        val manager = usbManager ?: return
        val device = manager.deviceList.values.firstOrNull { it.deviceId == deviceId } ?: run {
            _lastEventMessage.value = "Device no longer connected"
            refreshDevices()
            return
        }

        if (manager.hasPermission(device)) {
            refreshDevices()
            return
        }

        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getBroadcast(context, deviceId, intent, flags)
        Timber.i("Requesting USB permission for %04x:%04x", device.vendorId, device.productId)
        manager.requestPermission(device, pendingIntent)
    }

    /**
     * Returns the raw [UsbDevice] for a given [deviceId] when permission is granted.
     */
    fun getRawDevice(deviceId: Int): UsbDevice? =
        usbManager?.deviceList?.values?.firstOrNull { it.deviceId == deviceId }

    fun getUsbManager(): UsbManager? = usbManager

    fun setAdbAuthorized(authorized: Boolean) {
        isAdbAuthorized = authorized
        refreshDevices()
    }

    private fun mapToSnapshot(device: UsbDevice, hasPermission: Boolean): UsbDeviceSnapshot {
        val ifaceList = (0 until device.interfaceCount).map { idx ->
            val iface = device.getInterface(idx)
            UsbInterfaceSnapshot(
                id = iface.id,
                interfaceClass = iface.interfaceClass,
                interfaceSubclass = iface.interfaceSubclass,
                interfaceProtocol = iface.interfaceProtocol,
                endpointCount = iface.endpointCount,
                modeGuess = guessInterfaceMode(iface)
            )
        }

        val detectedMode = when {
            ifaceList.any { it.modeGuess == UsbModeGuess.FASTBOOT } -> UsbModeGuess.FASTBOOT
            ifaceList.any { it.modeGuess == UsbModeGuess.ADB } -> UsbModeGuess.ADB
            else -> UsbModeGuess.UNKNOWN
        }

        val serial = if (hasPermission) {
            runCatching { device.serialNumber }.getOrNull()
        } else {
            null
        }

        return UsbDeviceSnapshot(
            deviceId = device.deviceId,
            deviceName = device.deviceName,
            vendorId = device.vendorId,
            productId = device.productId,
            vendorName = KNOWN_VENDORS[device.vendorId] ?: "Unknown Vendor",
            manufacturerName = runCatching { device.manufacturerName }.getOrNull(),
            productName = runCatching { device.productName }.getOrNull(),
            serialNumber = serial,
            deviceClass = device.deviceClass,
            interfaces = ifaceList,
            hasPermission = hasPermission,
            detectedMode = detectedMode
        )
    }

    private fun guessInterfaceMode(iface: UsbInterface): UsbModeGuess {
        if (iface.interfaceClass == USB_CLASS_VENDOR_SPEC && iface.interfaceSubclass == ADB_SUBCLASS) {
            return when (iface.interfaceProtocol) {
                ADB_PROTOCOL -> UsbModeGuess.ADB
                FASTBOOT_PROTOCOL -> UsbModeGuess.FASTBOOT
                else -> UsbModeGuess.UNKNOWN
            }
        }
        return UsbModeGuess.UNKNOWN
    }

    private fun computeConnectionState(snapshots: List<UsbDeviceSnapshot>): DeviceConnectionState {
        if (snapshots.isEmpty()) return DeviceConnectionState.DISCONNECTED
        val primary = snapshots.firstOrNull { it.detectedMode != UsbModeGuess.UNKNOWN }
            ?: snapshots.first()

        if (!primary.hasPermission) return DeviceConnectionState.PERMISSION_REQUIRED

        return when (primary.detectedMode) {
            UsbModeGuess.FASTBOOT -> DeviceConnectionState.FASTBOOT
            UsbModeGuess.ADB -> if (isAdbAuthorized) {
                DeviceConnectionState.CONNECTED_ADB_AUTHORIZED
            } else {
                DeviceConnectionState.CONNECTED_ADB_UNAUTHORIZED
            }
            UsbModeGuess.UNKNOWN -> DeviceConnectionState.UNKNOWN_USB
        }
    }

    @Suppress("DEPRECATION")
    private fun extractUsbDevice(intent: Intent): UsbDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        } else {
            intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
        }
    }
}
