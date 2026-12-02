package dev.mitoolkit.app.ui.screens.recovery

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.adb.AdbSessionManager
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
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
class RecoveryFlashViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val usbMonitor: UsbDeviceMonitor,
    private val fastbootManager: FastbootSessionManager,
    private val adbManager: AdbSessionManager
) : ViewModel() {

    val connectionState = usbMonitor.connectionState

    private val _selectedRecoveryUri = MutableStateFlow<Uri?>(null)
    val selectedRecoveryUri = _selectedRecoveryUri.asStateFlow()

    private val _selectedRecoveryName = MutableStateFlow<String?>(null)
    val selectedRecoveryName = _selectedRecoveryName.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy = _isBusy.asStateFlow()

    private val _progress = MutableStateFlow(0f)
    val progress = _progress.asStateFlow()

    private val _logs = MutableStateFlow("Ready. Select a custom recovery.img to Flash, or choose a ZIP for ADB Sideload.")
    val logs = _logs.asStateFlow()

    fun selectRecoveryImg(uri: Uri) {
        val name = queryFileName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "recovery.img"
        _selectedRecoveryUri.value = uri
        _selectedRecoveryName.value = name
        appendLog("Selected recovery image: $name")
    }

    fun flashSelectedRecoveryImg(partition: String = "recovery") {
        val uri = _selectedRecoveryUri.value ?: run {
            appendLog("Please select a custom recovery.img file first.")
            return
        }
        val fallbackName = _selectedRecoveryName.value ?: "recovery.img"
        runWithCopiedUri(uri, fallbackName) { file ->
            appendLog("Flashing $partition with ${file.name}...")
            fastbootManager.flashPartition(partition, file) { done, total ->
                _progress.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
            }.onSuccess {
                appendLog("Success: $it")
            }.onFailure {
                appendLog("ERROR: ${it.message}")
            }
        }
    }

    fun sideloadZip(uri: Uri) = runWithCopiedUri(uri, "update.zip") { file ->
        appendLog("Connecting ADB Sideload for ${file.name}...")
        adbManager.connect().onFailure {
            appendLog("ADB connect error: ${it.message}")
            return@runWithCopiedUri
        }
        appendLog("Sideloading ${file.name} (${file.length() / (1024 * 1024)} MB)...")
        adbManager.sideloadZip(file) { done, total ->
            _progress.value = (done.toFloat() / total.coerceAtLeast(1L)).coerceIn(0f, 1f)
        }.onSuccess {
            appendLog("Sideload transfer complete! Check recovery screen on target phone.")
        }.onFailure {
            appendLog("ERROR: ${it.message}")
        }
    }

    private fun runWithCopiedUri(uri: Uri, fallbackName: String, action: suspend (File) -> Unit) {
        viewModelScope.launch {
            _isBusy.value = true
            _progress.value = 0f
            val tmpFile = withContext(Dispatchers.IO) {
                val name = queryFileName(uri) ?: fallbackName
                File(context.cacheDir, name).also { out ->
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(out).use { fos -> input.copyTo(fos, 128 * 1024) }
                    }
                }
            }
            try {
                action(tmpFile)
            } finally {
                tmpFile.delete()
                _isBusy.value = false
            }
        }
    }

    private fun appendLog(line: String) {
        _logs.value = "${_logs.value}\n$line"
    }

    private fun queryFileName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst() && !cursor.isNull(idx)) cursor.getString(idx) else null
        }
    }.getOrNull()
}
