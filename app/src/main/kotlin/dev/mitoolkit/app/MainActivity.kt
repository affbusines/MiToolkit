package dev.mitoolkit.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import dagger.hilt.android.AndroidEntryPoint
import dev.mitoolkit.app.data.adb.AdbSessionManager
import dev.mitoolkit.app.data.local.preferences.AppPreferences
import dev.mitoolkit.app.data.usb.UsbDeviceMonitor
import dev.mitoolkit.app.ui.MiToolkitRoot
import dev.mitoolkit.app.ui.theme.AppTheme
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var appPreferences: AppPreferences

    @Inject
    lateinit var usbDeviceMonitor: UsbDeviceMonitor

    @Inject
    lateinit var adbSessionManager: AdbSessionManager

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        usbDeviceMonitor.refreshDevices()
    }

    override fun onResume() {
        super.onResume()
        usbDeviceMonitor.refreshDevices()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val themeMode by appPreferences.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            val isMonet by appPreferences.isMonetEnabled.collectAsState(initial = false)

            AppTheme(themeMode = themeMode, isMonetEnabled = isMonet) {
                MiToolkitRoot()
            }
        }
    }
}
