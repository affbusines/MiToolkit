package dev.mitoolkit.app.data.adb

import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.UsbModeGuess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates the active [AdbUsbConnection] lifecycle and exposes shell execution.
 */
@Singleton
class AdbSessionManager @Inject constructor(
    private val usbMonitor: UsbDeviceMonitor,
    private val keyManager: AdbKeyManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeConnection: AdbUsbConnection? = null

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    private val _targetBanner = MutableStateFlow<String?>(null)
    val targetBanner: StateFlow<String?> = _targetBanner.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    init {
        // Automatically close ADB session when USB disconnects
        scope.launch {
            usbMonitor.connectionState.collect { state ->
                if (state == DeviceConnectionState.DISCONNECTED ||
                    state == DeviceConnectionState.FASTBOOT
                ) {
                    disconnectInternal()
                }
            }
        }
    }

    /**
     * Opens an ADB session and runs the RSA key handshake with the connected target phone.
     */
    suspend fun connect(): Result<String> = withContext(Dispatchers.IO) {
        if (activeConnection?.isConnected == true) {
            return@withContext Result.success(_targetBanner.value ?: "connected")
        }

        val usbManager = usbMonitor.getUsbManager()
            ?: return@withContext Result.failure(IllegalStateException("USB Host API unavailable"))

        val adbSnapshot = usbMonitor.devices.value.firstOrNull {
            it.detectedMode == UsbModeGuess.ADB && it.hasPermission
        } ?: return@withContext Result.failure(
            IllegalStateException("No ADB device with USB permission connected")
        )

        val rawDevice = usbMonitor.getRawDevice(adbSnapshot.deviceId)
            ?: return@withContext Result.failure(IllegalStateException("USB device disappeared"))

        _isConnecting.value = true
        _authError.value = null

        return@withContext runCatching {
            disconnectInternal()
            val conn = AdbUsbConnection.open(usbManager, rawDevice, keyManager)
            val banner = conn.connect()
            activeConnection = conn
            _targetBanner.value = banner
            usbMonitor.setAdbAuthorized(true)
            banner
        }.onFailure { err ->
            Timber.e(err, "ADB connect failed")
            _authError.value = err.message ?: "ADB authorization failed"
            usbMonitor.setAdbAuthorized(false)
            disconnectInternal()
        }.also {
            _isConnecting.value = false
        }
    }

    /**
     * Runs a shell command over the active ADB session.
     */
    suspend fun runShell(command: String): Result<String> = withContext(Dispatchers.IO) {
        val conn = activeConnection
        if (conn == null || !conn.isConnected) {
            return@withContext Result.failure(IllegalStateException("ADB is not connected"))
        }
        Timber.i("ADB shell > %s", command)
        return@withContext runCatching {
            conn.shell(command).trimEnd()
        }.onSuccess { out ->
            Timber.i("ADB shell < %s", out.take(200))
        }.onFailure { err ->
            Timber.e(err, "ADB shell command failed: %s", command)
        }
    }

    suspend fun pushFile(
        localFile: java.io.File,
        remotePath: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val conn = activeConnection
        if (conn == null || !conn.isConnected) {
            return@withContext Result.failure(IllegalStateException("ADB is not connected"))
        }
        Timber.i("ADB push > %s -> %s", localFile.name, remotePath)
        return@withContext runCatching {
            conn.pushFile(localFile, remotePath, onProgress)
        }.onFailure { err ->
            Timber.e(err, "ADB push failed")
        }
    }

    suspend fun sideloadZip(
        zipFile: java.io.File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val conn = activeConnection
        if (conn == null || !conn.isConnected) {
            return@withContext Result.failure(IllegalStateException("ADB/Sideload is not connected"))
        }
        Timber.i("ADB sideload > %s", zipFile.name)
        return@withContext runCatching {
            conn.sideloadZip(zipFile, onProgress)
        }.onFailure { err ->
            Timber.e(err, "ADB sideload failed")
        }
    }

    fun disconnect() {
        disconnectInternal()
        usbMonitor.setAdbAuthorized(false)
    }

    private fun disconnectInternal() {
        activeConnection?.close()
        activeConnection = null
        _targetBanner.value = null
    }
}
