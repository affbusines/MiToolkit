package dev.mitoolkit.app.ui.screens.root

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.mitoolkit.app.data.download.DownloadRepository
import dev.mitoolkit.app.data.root.OfficialRootRelease
import dev.mitoolkit.app.data.root.RootAnalysis
import dev.mitoolkit.app.data.root.RootRepository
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
class RootManagerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: RootRepository,
    private val downloadRepo: DownloadRepository,
    private val usbMonitor: UsbDeviceMonitor
) : ViewModel() {

    val connectionState = usbMonitor.connectionState

    private val _analysis = MutableStateFlow<RootAnalysis?>(null)
    val analysis = _analysis.asStateFlow()

    private val _releases = MutableStateFlow<List<OfficialRootRelease>>(emptyList())
    val releases = _releases.asStateFlow()

    private val _hasStockBackup = MutableStateFlow(false)
    val hasStockBackup = _hasStockBackup.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy = _isBusy.asStateFlow()

    private val _logs = MutableStateFlow("Analyze device in ADB or Fastboot to detect partition (boot vs init_boot).")
    val logs = _logs.asStateFlow()

    init {
        fetchReleases()
        refreshBackupState()
    }

    fun analyze() {
        viewModelScope.launch {
            _isBusy.value = true
            repo.analyzeDevice()
                .onSuccess { res ->
                    _analysis.value = res
                    _hasStockBackup.value = repo.getStockBackup(res.targetPartition) != null
                    appendLog("Target partition: ${res.targetPartition} | Slot: ${res.activeSlot} | Method: ${res.recommendedMethod}")
                }
                .onFailure { appendLog("Analyze failed: ${it.message}") }
            _isBusy.value = false
        }
    }

    fun fetchReleases() {
        viewModelScope.launch {
            repo.fetchOfficialReleases()
                .onSuccess { _releases.value = it }
                .onFailure { appendLog("Could not fetch official releases: ${it.message}") }
        }
    }

    fun downloadRelease(rel: OfficialRootRelease) {
        viewModelScope.launch {
            downloadRepo.enqueue(url = rel.apkUrl, fileName = rel.fileName)
            appendLog("Queued ${rel.name} (${rel.tag}) in Download Manager")
        }
    }

    fun saveStockImageUri(uri: Uri) {
        val partition = _analysis.value?.targetPartition ?: "init_boot"
        viewModelScope.launch {
            _isBusy.value = true
            val tmp = copyUriToTemp(uri, "stock.img")
            try {
                repo.verifyBootImageHeader(tmp)
                    .onSuccess { msg ->
                        repo.saveStockBackup(tmp, partition)
                        _hasStockBackup.value = true
                        appendLog("Stock backup saved for $partition: $msg")
                    }
                    .onFailure { appendLog("Rejected stock backup: ${it.message}") }
            } finally {
                tmp.delete()
                _isBusy.value = false
            }
        }
    }

    fun flashPatchedUri(uri: Uri) {
        val analysisVal = _analysis.value
        val partition = analysisVal?.targetPartition ?: "boot"
        viewModelScope.launch {
            _isBusy.value = true
            val tmp = copyUriToTemp(uri, "patched.img")
            try {
                val verify = repo.verifyBootImageHeader(tmp)
                if (verify.isFailure) {
                    appendLog("REJECTED: ${verify.exceptionOrNull()?.message}")
                    return@launch
                }
                appendLog("Verified: ${verify.getOrNull()}. Flashing $partition...")
                repo.flashBootPartition(partition, tmp, analysisVal?.activeSlot)
                    .onSuccess { appendLog("Flashed patched $partition! Reboot to system and open your root manager.") }
                    .onFailure { appendLog("Flash failed: ${it.message}") }
            } finally {
                tmp.delete()
                _isBusy.value = false
            }
        }
    }

    fun unrootFromBackup() {
        val analysisVal = _analysis.value
        val partition = analysisVal?.targetPartition ?: "boot"
        val backup = repo.getStockBackup(partition)
        if (backup == null) {
            appendLog("No stock backup found for $partition. Save a stock image first.")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            appendLog("Restoring stock $partition from backup...")
            repo.flashBootPartition(partition, backup, analysisVal?.activeSlot)
                .onSuccess { appendLog("Unroot complete! Stock $partition restored.") }
                .onFailure { appendLog("Restore failed: ${it.message}") }
            _isBusy.value = false
        }
    }

    private fun refreshBackupState() {
        _hasStockBackup.value = repo.getStockBackup("init_boot") != null || repo.getStockBackup("boot") != null
    }

    private suspend fun copyUriToTemp(uri: Uri, fallback: String): File = withContext(Dispatchers.IO) {
        val name = context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        } ?: fallback
        File(context.cacheDir, name).also { out ->
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(out).use { fos -> input.copyTo(fos, 64 * 1024) }
            }
        }
    }

    private fun appendLog(line: String) {
        _logs.value = "${_logs.value}\n$line"
    }
}
