package dev.mitoolkit.app.ui.screens.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.data.download.DownloadRepository
import dev.mitoolkit.app.data.local.db.DownloadEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DownloadManagerViewModel @Inject constructor(
    private val downloadRepo: DownloadRepository
) : ViewModel() {

    val downloads = downloadRepo.downloads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val speeds = downloadRepo.speeds

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage = _toastMessage.asStateFlow()

    init {
        viewModelScope.launch {
            downloadRepo.resumeStuckQueued()
        }
    }

    fun addUrlDownload(url: String, customName: String?) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            _toastMessage.value = "URL must start with http:// or https://"
            return
        }
        val inferredName = customName?.takeIf { it.isNotBlank() }
            ?: trimmed.substringAfterLast('/').substringBefore('?').ifBlank { "rom_package.zip" }

        viewModelScope.launch {
            downloadRepo.enqueue(url = trimmed, fileName = inferredName)
            _toastMessage.value = "Download queued: $inferredName"
        }
    }

    fun pause(id: String) = viewModelScope.launch { downloadRepo.pause(id) }
    fun resume(id: String) = viewModelScope.launch { downloadRepo.resume(id) }
    fun cancel(id: String) = viewModelScope.launch { downloadRepo.cancel(id) }

    fun updateExpiredLink(id: String, newUrl: String) {
        if (!newUrl.trim().startsWith("http")) {
            _toastMessage.value = "Invalid URL"
            return
        }
        viewModelScope.launch {
            downloadRepo.updateExpiredLinkAndResume(id, newUrl)
            _toastMessage.value = "Updated link & resumed"
        }
    }

    fun verifyHash(entity: DownloadEntity) {
        viewModelScope.launch {
            _toastMessage.value = "Verifying ${entity.fileName}..."
            val res = downloadRepo.verifyIntegrity(entity.id)
            _toastMessage.value = "${entity.fileName}: ${res.label}"
        }
    }

    fun rename(id: String, newName: String) {
        viewModelScope.launch {
            val ok = downloadRepo.renameFile(id, newName)
            _toastMessage.value = if (ok) "Renamed successfully" else "Rename failed"
        }
    }

    fun delete(id: String, deleteFile: Boolean = true) {
        viewModelScope.launch {
            downloadRepo.delete(id, deleteFile)
        }
    }

    fun clearMessage() {
        _toastMessage.value = null
    }
}
