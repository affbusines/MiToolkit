package dev.mitoolkit.app.data.adb

import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.UsbModeGuess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.IOException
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
    private val connectMutex = Mutex()

    @Volatile
    private var activeConnection: AdbUsbConnection? = null

    @Volatile
    private var lastAutoAttemptKey: String? = null

    private val _isConnecting = MutableStateFlow(false)
    val isConnecting: StateFlow<Boolean> = _isConnecting.asStateFlow()

    private val _targetBanner = MutableStateFlow<String?>(null)
    val targetBanner: StateFlow<String?> = _targetBanner.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    init {
        // Automatically close on disconnect/fastboot and auto-initiate handshake when ADB USB attaches
        scope.launch {
            usbMonitor.connectionState.collect { state ->
                when (state) {
                    DeviceConnectionState.DISCONNECTED,
                    DeviceConnectionState.PERMISSION_REQUIRED,
                    DeviceConnectionState.FASTBOOT -> {
                        lastAutoAttemptKey = null
                        disconnectInternal()
                    }
                    DeviceConnectionState.CONNECTED_ADB_UNAUTHORIZED -> {
                        val snap = usbMonitor.devices.value.firstOrNull {
                            it.detectedMode == UsbModeGuess.ADB && it.hasPermission
                        }
                        if (snap != null) {
                            val key = "${snap.deviceId}:${snap.vendorId}:${snap.productId}:${snap.serialNumber.orEmpty()}"
                            if (lastAutoAttemptKey != key) {
                                lastAutoAttemptKey = key
                                scope.launch { connect() }
                            }
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /**
     * Opens an ADB session and runs the RSA key handshake with the connected target phone.
     */
    suspend fun connect(): Result<String> = withContext(Dispatchers.IO) {
        connectMutex.withLock {
            if (activeConnection?.isConnected == true) {
                return@withLock Result.success(_targetBanner.value ?: "connected")
            }

            usbMonitor.refreshDevices()

            val usbManager = usbMonitor.getUsbManager()
                ?: return@withLock Result.failure(IllegalStateException("USB Host API unavailable"))

            val adbDevices = usbMonitor.devices.value.filter { it.detectedMode == UsbModeGuess.ADB }
            val adbSnapshot = adbDevices.firstOrNull { it.hasPermission }
                ?: if (adbDevices.isNotEmpty()) {
                    usbMonitor.requestPermission(adbDevices.first().deviceId)
                    return@withLock Result.failure(
                        IllegalStateException("USB Host permission required — allow the USB prompt and try again")
                    )
                } else {
                    return@withLock Result.failure(
                        IllegalStateException("No ADB device connected (enable USB Debugging & check OTG cable)")
                    )
                }

            val rawDevice = usbMonitor.getRawDevice(adbSnapshot.deviceId)
                ?: return@withLock Result.failure(IllegalStateException("USB device disappeared"))

            _isConnecting.value = true
            _authError.value = null

            try {
                disconnectInternal()
                val conn = AdbUsbConnection.open(usbManager, rawDevice, keyManager)
                val banner = conn.connect()
                activeConnection = conn
                _targetBanner.value = banner
                usbMonitor.setAdbAuthorized(true)
                Result.success(banner)
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Exception) {
                Timber.e(err, "ADB connect failed")
                _authError.value = err.message ?: "ADB authorization failed"
                usbMonitor.setAdbAuthorized(false)
                disconnectInternal()
                Result.failure(
                    IllegalStateException(
                        "ADB unauthorized (${err.message ?: "check target phone for USB Debugging dialog"})",
                        err
                    )
                )
            } finally {
                _isConnecting.value = false
            }
        }
    }

    private suspend fun ensureConnected(): Result<AdbUsbConnection> {
        val current = activeConnection
        if (current != null && current.isConnected) {
            return Result.success(current)
        }
        val connectResult = connect()
        if (connectResult.isFailure) {
            return Result.failure(
                connectResult.exceptionOrNull()
                    ?: IllegalStateException("ADB is not connected")
            )
        }
        val conn = activeConnection
        return if (conn != null && conn.isConnected) {
            Result.success(conn)
        } else {
            Result.failure(IllegalStateException("ADB is not connected"))
        }
    }

    /**
     * Returns an `adb devices`-style status report for attached USB ADB devices.
     */
    suspend fun formatAdbDevicesStatus(): String = withContext(Dispatchers.IO) {
        if (activeConnection?.isConnected != true) {
            connect()
        }
        val adbSnapshots = usbMonitor.devices.value.filter { it.detectedMode == UsbModeGuess.ADB }
        if (adbSnapshots.isEmpty()) {
            return@withContext "List of devices attached\n(no USB ADB devices found)"
        }
        val lines = adbSnapshots.map { dev ->
            val id = dev.serialNumber?.takeIf { it.isNotBlank() } ?: dev.deviceName
            val status = when {
                !dev.hasPermission -> "no permissions (grant USB access)"
                activeConnection?.isConnected == true -> "device\t${_targetBanner.value.orEmpty()}"
                else -> "unauthorized"
            }
            "$id\t$status".trimEnd()
        }
        "List of devices attached\n" + lines.joinToString("\n")
    }

    /**
     * Runs a shell command over the active ADB session (auto-connecting if needed).
     */
    suspend fun runShell(command: String): Result<String> = withContext(Dispatchers.IO) {
        val conn = ensureConnected().getOrElse { return@withContext Result.failure(it) }
        Timber.i("ADB shell > %s", command)
        return@withContext try {
            val out = conn.shell(command).trimEnd()
            Timber.i("ADB shell < %s", out.take(200))
            Result.success(out)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            Timber.e(err, "ADB shell command failed: %s", command)
            if (err is IOException) {
                disconnectInternal()
                usbMonitor.setAdbAuthorized(false)
            }
            Result.failure(err)
        }
    }

    suspend fun pushFile(
        localFile: java.io.File,
        remotePath: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val conn = ensureConnected().getOrElse { return@withContext Result.failure(it) }
        Timber.i("ADB push > %s -> %s", localFile.name, remotePath)
        return@withContext try {
            conn.pushFile(localFile, remotePath, onProgress)
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            Timber.e(err, "ADB push failed")
            if (err is IOException) {
                disconnectInternal()
                usbMonitor.setAdbAuthorized(false)
            }
            Result.failure(err)
        }
    }

    suspend fun sideloadZip(
        zipFile: java.io.File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val conn = ensureConnected().getOrElse { return@withContext Result.failure(it) }
        Timber.i("ADB sideload > %s", zipFile.name)
        return@withContext try {
            conn.sideloadZip(zipFile, onProgress)
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (err: Exception) {
            Timber.e(err, "ADB sideload failed")
            Result.failure(err)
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
