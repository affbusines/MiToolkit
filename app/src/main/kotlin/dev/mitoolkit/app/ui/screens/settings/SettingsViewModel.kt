package dev.mitoolkit.app.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.AppMode
import dev.mitoolkit.app.ThemeMode
import dev.mitoolkit.app.data.local.preferences.AppPreferences
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: AppPreferences
) : ViewModel() {

    val themeMode = prefs.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeMode.SYSTEM)

    val appMode = prefs.appMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppMode.ADVANCED)

    val isMonetEnabled = prefs.isMonetEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { prefs.setThemeMode(mode) }
    fun setAppMode(mode: AppMode)     = viewModelScope.launch { prefs.setAppMode(mode) }
    fun setMonet(enabled: Boolean)    = viewModelScope.launch { prefs.setMonetEnabled(enabled) }
}
