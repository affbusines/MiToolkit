package dev.mitoolkit.app.ui.screens.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.data.adb.AdbSessionManager
import dev.mitoolkit.app.data.adb.DeviceInfoCollector
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.data.usb.DeviceModeHelper
import dev.mitoolkit.app.data.usb.RebootTarget
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.DeviceInfo
import dev.mitoolkit.app.domain.model.FastbootDeviceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DeviceDashboardViewModel @Inject constructor(
    private val usbMonitor: UsbDeviceMonitor,
    private val adbManager: AdbSessionManager,
    private val fastbootManager: FastbootSessionManager,
    private val deviceInfoCollector: DeviceInfoCollector,
    private val modeHelper: DeviceModeHelper
) : ViewModel() {

    val devices = usbMonitor.devices
    val connectionState = usbMonitor.connectionState
    val lastEventMessage = usbMonitor.lastEventMessage

    val isAdbConnecting = adbManager.isConnecting
    val targetBanner = adbManager.targetBanner
    val authError = adbManager.authError

    private val _deviceInfo = MutableStateFlow<DeviceInfo?>(null)
    val deviceInfo = _deviceInfo.asStateFlow()

    private val _isLoadingInfo = MutableStateFlow(false)
    val isLoadingInfo = _isLoadingInfo.asStateFlow()

    private val _infoError = MutableStateFlow<String?>(null)
    val infoError = _infoError.asStateFlow()

    private val _fastbootInfo = MutableStateFlow<FastbootDeviceInfo?>(null)
    val fastbootInfo = _fastbootInfo.asStateFlow()

    private val _isLoadingFastboot = MutableStateFlow(false)
    val isLoadingFastboot = _isLoadingFastboot.asStateFlow()

    private val _fastbootError = MutableStateFlow<String?>(null)
    val fastbootError = _fastbootError.asStateFlow()

    private val _modeSwitchStatus = MutableStateFlow<String?>(null)
    val modeSwitchStatus = _modeSwitchStatus.asStateFlow()

    private val _shellOutput = MutableStateFlow<String?>(null)
    val shellOutput = _shellOutput.asStateFlow()

    private val _isRunningCommand = MutableStateFlow(false)
    val isRunningCommand = _isRunningCommand.asStateFlow()

    init {
        viewModelScope.launch {
            connectionState.collect { state ->
                when (state) {
                    DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> {
                        _fastbootInfo.value = null
                        _fastbootError.value = null
                        loadDeviceInfo()
                    }
                    DeviceConnectionState.FASTBOOT -> {
                        _deviceInfo.value = null
                        _infoError.value = null
                        loadFastbootInfo()
                    }
                    else -> {
                        _deviceInfo.value = null
                        _infoError.value = null
                        _fastbootInfo.value = null
                        _fastbootError.value = null
                    }
                }
            }
        }
    }

    fun refresh() {
        usbMonitor.refreshDevices()
        when (connectionState.value) {
            DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> loadDeviceInfo()
            DeviceConnectionState.CONNECTED_ADB_UNAUTHORIZED -> connectAdb()
            DeviceConnectionState.FASTBOOT -> loadFastbootInfo()
            else -> Unit
        }
    }

    fun loadFastbootInfo() {
        viewModelScope.launch {
            _isLoadingFastboot.value = true
            _fastbootError.value = null
            fastbootManager.readDeviceInfo()
                .onSuccess { _fastbootInfo.value = it }
                .onFailure { _fastbootError.value = it.message ?: "Failed to read Fastboot variables" }
            _isLoadingFastboot.value = false
        }
    }

    fun rebootTo(target: RebootTarget) {
        viewModelScope.launch {
            _modeSwitchStatus.value = "Sending reboot to ${target.label}..."
            modeHelper.rebootTo(target)
                .onSuccess { _modeSwitchStatus.value = it }
                .onFailure { _modeSwitchStatus.value = "Error: ${it.message}" }
        }
    }

    fun loadDeviceInfo() {
        viewModelScope.launch {
            _isLoadingInfo.value = true
            _infoError.value = null
            deviceInfoCollector.collectFromAdb(connectionState.value)
                .onSuccess { _deviceInfo.value = it }
                .onFailure { _infoError.value = it.message ?: "Failed to read device info" }
            _isLoadingInfo.value = false
        }
    }

    fun requestPermission(deviceId: Int) {
        usbMonitor.requestPermission(deviceId)
    }

    fun connectAdb() {
        viewModelScope.launch {
            adbManager.connect()
        }
    }

    fun disconnectAdb() {
        adbManager.disconnect()
        _deviceInfo.value = null
        _shellOutput.value = null
    }

    fun runAdbCommand(command: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            _isRunningCommand.value = true
            val result = adbManager.runShell(trimmed)
            _shellOutput.value = result.fold(
                onSuccess = { out -> if (out.isEmpty()) "(no output)" else out },
                onFailure = { err -> "Error: ${err.message}" }
            )
            _isRunningCommand.value = false
        }
    }
}
