package dev.mitoolkit.app.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.mitoolkit.app.AppMode
import dev.mitoolkit.app.ThemeMode
import dev.mitoolkit.app.data.local.preferences.AppPreferences
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val prefs: AppPreferences,
    usbMonitor: UsbDeviceMonitor
) : ViewModel() {

    val connectionState = usbMonitor.connectionState

    val disclaimerAccepted = prefs.disclaimerAccepted
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val themeMode = prefs.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.SYSTEM)

    val appMode = prefs.appMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppMode.ADVANCED)

    fun acceptDisclaimer() = viewModelScope.launch {
        prefs.setDisclaimerAccepted()
    }
}
