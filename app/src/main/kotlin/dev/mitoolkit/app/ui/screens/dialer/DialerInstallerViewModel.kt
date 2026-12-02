package dev.mitoolkit.app.ui.screens.dialer

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.dialer.DialerCompatibilityStatus
import dev.mitoolkit.app.data.dialer.HyperOsDialerRepository
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject

@HiltViewModel
class DialerInstallerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: HyperOsDialerRepository,
    private val usbMonitor: UsbDeviceMonitor
) : ViewModel() {

    val connectionState = usbMonitor.connectionState

    private val _compatStatus = MutableStateFlow<DialerCompatibilityStatus?>(null)
    val compatStatus = _compatStatus.asStateFlow()

    private val _logs = MutableStateFlow("Ready. Connect phone via ADB and check compatibility.")
    val logs = _logs.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy = _isBusy.asStateFlow()

    fun checkCompatibility() {
        viewModelScope.launch {
            _isBusy.value = true
            appendLog("Checking target compatibility...")
            repo.checkCompatibility(connectionState.value)
                .onSuccess { status ->
                    _compatStatus.value = status
                    appendLog(status.summary)
                }
                .onFailure { err ->
                    appendLog("Check failed: ${err.message}")
                }
            _isBusy.value = false
        }
    }

    fun installPackageUri(uri: Uri) {
        viewModelScope.launch {
            _isBusy.value = true
            val tmpFile = withContext(Dispatchers.IO) {
                val name = queryFileName(uri) ?: "dialer_package.zip"
                File(context.cacheDir, name).also { out ->
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(out).use { fos -> input.copyTo(fos, 64 * 1024) }
                    }
                }
            }
            try {
                repo.installFromPackageFile(tmpFile) { line -> appendLog(line) }
                    .onFailure { err -> appendLog("ERROR: ${err.message}") }
            } finally {
                tmpFile.delete()
            }
            _isBusy.value = false
        }
    }

    fun uninstallGoogleDialer() {
        viewModelScope.launch {
            _isBusy.value = true
            repo.uninstallGoogleDialer()
                .onSuccess { appendLog("Google Dialer removed for user 0: $it") }
                .onFailure { appendLog("Failed to remove Google Dialer: ${it.message}") }
            checkCompatibility()
        }
    }

    fun rollbackGoogleDialer() {
        viewModelScope.launch {
            _isBusy.value = true
            repo.rollbackGoogleDialer()
                .onSuccess { appendLog("Google Dialer restored: $it") }
                .onFailure { appendLog("Rollback failed: ${it.message}") }
            checkCompatibility()
        }
    }

    private fun appendLog(line: String) {
        _logs.value = "${_logs.value}\n$line"
    }

    private fun queryFileName(uri: Uri): String? {
        return context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }
}
