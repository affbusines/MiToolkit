package dev.mitoolkit.app.ui.screens.console

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.data.adb.AdbSessionManager
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ConsoleProtocol(val label: String) {
    ADB("ADB"),
    FASTBOOT("Fastboot")
}

@HiltViewModel
class CommandConsoleViewModel @Inject constructor(
    private val usbMonitor: UsbDeviceMonitor,
    private val adbManager: AdbSessionManager,
    private val fastbootManager: FastbootSessionManager
) : ViewModel() {

    val connectionState = usbMonitor.connectionState

    private val _protocol = MutableStateFlow(ConsoleProtocol.ADB)
    val protocol = _protocol.asStateFlow()

    private val _history = MutableStateFlow<List<String>>(emptyList())
    val history = _history.asStateFlow()

    private val _favorites = MutableStateFlow(
        listOf(
            "getprop ro.product.device",
            "getvar product",
            "getvar anti",
            "getvar unlocked"
        )
    )
    val favorites = _favorites.asStateFlow()

    private val _outputLog = MutableStateFlow("Ready. Select ADB or Fastboot and run a command.")
    val outputLog = _outputLog.asStateFlow()

    private val _isRunning = MutableStateFlow(false)
    val isRunning = _isRunning.asStateFlow()

    private val _pendingDangerousCommand = MutableStateFlow<String?>(null)
    val pendingDangerousCommand = _pendingDangerousCommand.asStateFlow()

    init {
        viewModelScope.launch {
            connectionState.collect { state ->
                when (state) {
                    DeviceConnectionState.FASTBOOT -> _protocol.value = ConsoleProtocol.FASTBOOT
                    DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> _protocol.value = ConsoleProtocol.ADB
                    else -> Unit
                }
            }
        }
    }

    fun setProtocol(proto: ConsoleProtocol) {
        _protocol.value = proto
    }

    fun submitCommand(raw: String) {
        val cmd = raw.trim()
        if (cmd.isEmpty()) return

        if (isDangerousCommand(cmd)) {
            _pendingDangerousCommand.value = cmd
            return
        }
        executeConfirmed(cmd)
    }

    fun confirmDangerousCommand() {
        val cmd = _pendingDangerousCommand.value ?: return
        _pendingDangerousCommand.value = null
        executeConfirmed(cmd)
    }

    fun dismissDangerousCommand() {
        _pendingDangerousCommand.value = null
    }

    fun toggleFavorite(cmd: String) {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty()) return
        val current = _favorites.value
        _favorites.value = if (current.contains(trimmed)) {
            current - trimmed
        } else {
            listOf(trimmed) + current
        }
    }

    fun clearOutput() {
        _outputLog.value = ""
    }

    private fun executeConfirmed(cmd: String) {
        val proto = _protocol.value
        _history.value = (listOf(cmd) + _history.value.filterNot { it == cmd }).take(25)

        viewModelScope.launch {
            _isRunning.value = true
            appendLine("> [${proto.label}] $cmd")

            val result = when (proto) {
                ConsoleProtocol.ADB -> {
                    val trimmed = cmd.trim()
                    if (trimmed.equals("adb devices", ignoreCase = true) ||
                        trimmed.equals("devices", ignoreCase = true)
                    ) {
                        Result.success(adbManager.formatAdbDevicesStatus())
                    } else {
                        val clean = trimmed.removePrefix("adb ").removePrefix("shell ").trim()
                        adbManager.runShell(clean)
                    }
                }
                ConsoleProtocol.FASTBOOT -> {
                    fastbootManager.runCommand(cmd)
                }
            }

            result.fold(
                onSuccess = { out ->
                    appendLine(if (out.isBlank()) "(ok, no output)" else out)
                },
                onFailure = { err ->
                    appendLine("ERROR: ${err.message ?: "Command failed"}")
                }
            )
            appendLine("")
            _isRunning.value = false
        }
    }

    private fun appendLine(text: String) {
        val current = _outputLog.value
        _outputLog.value = if (current.isBlank()) text else "$current\n$text"
    }

    private fun isDangerousCommand(cmd: String): Boolean {
        val lower = cmd.lowercase()
        val dangerousKeywords = listOf(
            "erase",
            "format",
            "flashing lock",
            "flashing unlock",
            "oem lock",
            "oem unlock",
            "rm -rf",
            "dd ",
            "flash ",
            "wipe"
        )
        return dangerousKeywords.any { lower.contains(it) }
    }
}
