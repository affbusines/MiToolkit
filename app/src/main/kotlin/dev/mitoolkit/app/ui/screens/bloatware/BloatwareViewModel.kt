package dev.mitoolkit.app.ui.screens.bloatware

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.AppMode
import dev.mitoolkit.app.data.bloatware.BloatwareRepository
import dev.mitoolkit.app.data.bloatware.PackageChangeRecord
import dev.mitoolkit.app.data.bloatware.PackageEntry
import dev.mitoolkit.app.data.bloatware.PackageSafetyClass
import dev.mitoolkit.app.data.local.preferences.AppPreferences
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class PackageFilter(val label: String) {
    ALL("All"),
    SYSTEM("System"),
    USER("User"),
    DISABLED("Disabled"),
    SAFE("Safe Only")
}

@HiltViewModel
class BloatwareViewModel @Inject constructor(
    private val repo: BloatwareRepository,
    private val usbMonitor: UsbDeviceMonitor,
    prefs: AppPreferences
) : ViewModel() {

    val connectionState = usbMonitor.connectionState
    val appMode = prefs.appMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppMode.ADVANCED)

    private val _allPackages = MutableStateFlow<List<PackageEntry>>(emptyList())
    private val _filteredPackages = MutableStateFlow<List<PackageEntry>>(emptyList())
    val packages = _filteredPackages.asStateFlow()

    private val _history = MutableStateFlow<List<PackageChangeRecord>>(repo.getChangeHistory())
    val history = _history.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    private val _filter = MutableStateFlow(PackageFilter.ALL)
    val filter = _filter.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading = _isLoading.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage = _statusMessage.asStateFlow()

    fun scan() {
        viewModelScope.launch {
            _isLoading.value = true
            _statusMessage.value = null
            repo.scanPackages()
                .onSuccess { list ->
                    _allPackages.value = list
                    applyFilter()
                    _statusMessage.value = "Found ${list.size} packages"
                }
                .onFailure { err ->
                    _statusMessage.value = "Scan failed: ${err.message}"
                }
            _isLoading.value = false
        }
    }

    fun onSearchChange(q: String) {
        _searchQuery.value = q
        applyFilter()
    }

    fun setFilter(f: PackageFilter) {
        _filter.value = f
        applyFilter()
    }

    fun disablePackage(pkg: PackageEntry) {
        if (appMode.value == AppMode.BEGINNER && pkg.safetyClass == PackageSafetyClass.UNSAFE) {
            _statusMessage.value = "Blocked in Beginner mode: ${pkg.packageName} is marked UNSAFE."
            return
        }
        viewModelScope.launch {
            repo.disablePackage(pkg.packageName)
                .onSuccess {
                    _statusMessage.value = "Disabled ${pkg.packageName}"
                    _history.value = repo.getChangeHistory()
                    scan()
                }
                .onFailure { _statusMessage.value = "Error: ${it.message}" }
        }
    }

    fun enablePackage(packageName: String) {
        viewModelScope.launch {
            repo.enablePackage(packageName)
                .onSuccess {
                    _statusMessage.value = "Enabled $packageName"
                    _history.value = repo.getChangeHistory()
                    scan()
                }
                .onFailure { _statusMessage.value = "Error: ${it.message}" }
        }
    }

    fun uninstallPackage(pkg: PackageEntry) {
        if (appMode.value == AppMode.BEGINNER && pkg.safetyClass == PackageSafetyClass.UNSAFE) {
            _statusMessage.value = "Blocked in Beginner mode: ${pkg.packageName} is marked UNSAFE."
            return
        }
        viewModelScope.launch {
            repo.uninstallForUser(pkg.packageName)
                .onSuccess {
                    _statusMessage.value = "Removed ${pkg.packageName} for user 0"
                    _history.value = repo.getChangeHistory()
                    scan()
                }
                .onFailure { _statusMessage.value = "Error: ${it.message}" }
        }
    }

    fun restorePackage(packageName: String) {
        viewModelScope.launch {
            repo.restoreForUser(packageName)
                .onSuccess {
                    _statusMessage.value = "Restored $packageName"
                    _history.value = repo.getChangeHistory()
                    scan()
                }
                .onFailure { _statusMessage.value = "Error: ${it.message}" }
        }
    }

    fun exportProfile(): String = repo.exportProfileJson(_history.value)

    fun importAndApplyProfile(json: String) {
        viewModelScope.launch {
            runCatching { repo.parseProfileJson(json) }
                .onSuccess { records ->
                    var count = 0
                    for (rec in records) {
                        val res = if (rec.action == "UNINSTALL") {
                            repo.uninstallForUser(rec.packageName)
                        } else {
                            repo.disablePackage(rec.packageName)
                        }
                        if (res.isSuccess) count++
                    }
                    _history.value = repo.getChangeHistory()
                    _statusMessage.value = "Applied profile ($count/${records.size} packages)"
                    scan()
                }
                .onFailure { _statusMessage.value = "Invalid profile JSON: ${it.message}" }
        }
    }

    private fun applyFilter() {
        val q = _searchQuery.value.trim().lowercase()
        val f = _filter.value
        _filteredPackages.value = _allPackages.value.filter { pkg ->
            val matchesQuery = q.isEmpty() ||
                pkg.packageName.lowercase().contains(q) ||
                pkg.description.lowercase().contains(q)
            val matchesFilter = when (f) {
                PackageFilter.ALL -> true
                PackageFilter.SYSTEM -> pkg.isSystem
                PackageFilter.USER -> !pkg.isSystem
                PackageFilter.DISABLED -> !pkg.isEnabled
                PackageFilter.SAFE -> pkg.safetyClass == PackageSafetyClass.SAFE
            }
            matchesQuery && matchesFilter
        }
    }
}
