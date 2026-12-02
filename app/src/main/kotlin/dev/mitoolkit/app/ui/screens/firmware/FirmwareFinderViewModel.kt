package dev.mitoolkit.app.ui.screens.firmware

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.data.adb.DeviceInfoCollector
import dev.mitoolkit.app.data.download.DownloadRepository
import dev.mitoolkit.app.data.fastboot.FastbootSessionManager
import dev.mitoolkit.app.data.firmware.FirmwareRepository
import dev.mitoolkit.app.data.firmware.XiaomiDeviceCatalog
import dev.mitoolkit.app.data.firmware.XiaomiDeviceModel
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.FirmwareEntry
import dev.mitoolkit.app.domain.model.FirmwareRegion
import dev.mitoolkit.app.domain.model.FirmwareType
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class FirmwareFinderViewModel @Inject constructor(
    private val firmwareRepo: FirmwareRepository,
    private val downloadRepo: DownloadRepository,
    private val usbMonitor: UsbDeviceMonitor,
    private val deviceInfoCollector: DeviceInfoCollector,
    private val fastbootManager: FastbootSessionManager
) : ViewModel() {

    val connectionState = usbMonitor.connectionState

    private val _query = MutableStateFlow("")
    val query = _query.asStateFlow()

    private val _suggestions = MutableStateFlow<List<XiaomiDeviceModel>>(emptyList())
    val suggestions = _suggestions.asStateFlow()

    private val _selectedType = MutableStateFlow<FirmwareType?>(null)
    val selectedType = _selectedType.asStateFlow()

    private val _selectedRegion = MutableStateFlow(FirmwareRegion.ALL)
    val selectedRegion = _selectedRegion.asStateFlow()

    private val _allResults = MutableStateFlow<List<FirmwareEntry>>(emptyList())
    private val _filteredResults = MutableStateFlow<List<FirmwareEntry>>(emptyList())
    val results = _filteredResults.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    private val _connectedCodename = MutableStateFlow<String?>(null)
    val connectedCodename = _connectedCodename.asStateFlow()

    private var connectedRegion: String? = null
    private var suggestionJob: Job? = null
    private var debounceSearchJob: Job? = null
    private var activeSearchJob: Job? = null

    init {
        autoDetectConnectedDevice()
        search(forceRefresh = false)
    }

    fun onQueryChange(newQuery: String) {
        _query.value = newQuery
        suggestionJob?.cancel()
        debounceSearchJob?.cancel()

        if (newQuery.isBlank()) {
            _suggestions.value = emptyList()
            search(forceRefresh = false, dismissSuggestions = true)
            return
        }

        suggestionJob = viewModelScope.launch {
            _suggestions.value = firmwareRepo.searchDeviceSuggestions(newQuery, limit = 8)
        }
        debounceSearchJob = viewModelScope.launch {
            delay(350L)
            search(forceRefresh = false, dismissSuggestions = false)
        }
    }

    fun clearQuery() {
        onQueryChange("")
    }

    fun selectSuggestion(device: XiaomiDeviceModel) {
        suggestionJob?.cancel()
        debounceSearchJob?.cancel()
        _query.value = device.codename
        _suggestions.value = emptyList()
        search(forceRefresh = false, dismissSuggestions = true)
    }

    fun setTypeFilter(type: FirmwareType?) {
        _selectedType.value = type
        applyFilters()
    }

    fun setRegionFilter(region: FirmwareRegion) {
        _selectedRegion.value = region
        applyFilters()
    }

    fun autoDetectConnectedDevice() {
        viewModelScope.launch {
            when (connectionState.value) {
                DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> {
                    deviceInfoCollector.collectFromAdb(connectionState.value).onSuccess { info ->
                        _connectedCodename.value = info.codename
                        connectedRegion = info.region
                        if (_query.value.isBlank()) {
                            _query.value = info.codename
                            search(forceRefresh = false)
                        }
                    }
                }
                DeviceConnectionState.FASTBOOT -> {
                    fastbootManager.readDeviceInfo().onSuccess { fb ->
                        _connectedCodename.value = fb.product
                        if (_query.value.isBlank()) {
                            _query.value = fb.product
                            search(forceRefresh = false)
                        }
                    }
                }
                else -> Unit
            }
        }
    }

    fun search(forceRefresh: Boolean = false, dismissSuggestions: Boolean = true) {
        if (dismissSuggestions) {
            _suggestions.value = emptyList()
        }
        debounceSearchJob?.cancel()
        activeSearchJob?.cancel()
        activeSearchJob = viewModelScope.launch {
            _isLoading.value = true
            _statusMessage.value = null
            firmwareRepo.searchFirmware(
                query = _query.value,
                connectedCodename = _connectedCodename.value,
                connectedRegion = connectedRegion,
                forceRefresh = forceRefresh
            ).onSuccess { list ->
                _allResults.value = list
                applyFilters()
                if (list.isEmpty()) {
                    _statusMessage.value = "No ROMs found for \"${_query.value}\" — try device codename or tap Refresh ↻"
                }
            }.onFailure { err ->
                _statusMessage.value = "Failed to fetch firmware list: ${err.message}"
            }
            _isLoading.value = false
        }
    }

    fun checkAndDownload(entry: FirmwareEntry) {
        viewModelScope.launch {
            _statusMessage.value = "Resolving download link for ${entry.version}..."
            val finalUrl = firmwareRepo.resolveDirectDownloadUrl(entry)
                .getOrElse {
                    _statusMessage.value = "Link unavailable: ${it.message}"
                    return@launch
                }

            val fallbackExt = if (entry.type == FirmwareType.FASTBOOT) "tgz" else "zip"
            val fileName = finalUrl.substringAfterLast('/').substringBefore('?').ifBlank {
                "${entry.codename}_${entry.version}.$fallbackExt"
            }
            downloadRepo.enqueue(
                url = finalUrl,
                fileName = fileName,
                codename = entry.codename,
                expectedHash = entry.hash,
                totalBytesHint = entry.sizeBytes
            )
            _statusMessage.value = "Queued in Download Manager: $fileName"
        }
    }

    private fun applyFilters() {
        val typeFilter = _selectedType.value
        val regionFilter = _selectedRegion.value
        _filteredResults.value = _allResults.value.filter { item ->
            (typeFilter == null || item.type == typeFilter) &&
                (regionFilter == FirmwareRegion.ALL || item.region == regionFilter)
        }
    }
}
