package dev.mitoolkit.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import dev.mitoolkit.app.ui.screens.bloatware.BloatwareScreen
import dev.mitoolkit.app.ui.screens.console.CommandConsoleScreen
import dev.mitoolkit.app.ui.screens.dashboard.DeviceDashboardScreen
import dev.mitoolkit.app.ui.screens.dialer.DialerInstallerScreen
import dev.mitoolkit.app.ui.screens.downloads.DownloadManagerScreen
import dev.mitoolkit.app.ui.screens.downloads.InAppBrowserScreen
import dev.mitoolkit.app.ui.screens.extract.ExtractToolsScreen
import dev.mitoolkit.app.ui.screens.firmware.FirmwareFinderScreen
import dev.mitoolkit.app.ui.screens.flash.FastbootFlashScreen
import dev.mitoolkit.app.ui.screens.recovery.RecoveryFlashScreen
import dev.mitoolkit.app.ui.screens.root.RootManagerScreen
import dev.mitoolkit.app.ui.screens.unlock.BootloaderUnlockScreen
import dev.mitoolkit.app.ui.screens.home.HomeScreen
import dev.mitoolkit.app.ui.screens.settings.SettingsScreen
import dev.mitoolkit.app.ui.screens.logs.LogViewerScreen
import dev.mitoolkit.app.ui.screens.storage.StorageManagerScreen
import dev.mitoolkit.app.ui.screens.placeholder.ComingSoonScreen

@Composable
fun MiToolkitNavHost(navController: NavHostController) {
    NavHost(
        navController = navController,
        startDestination = Screen.Home.route
    ) {
        composable(Screen.Home.route) {
            HomeScreen(navController = navController)
        }
        composable(Screen.Settings.route) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.LogViewer.route) {
            LogViewerScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.StorageManager.route) {
            StorageManagerScreen(onBack = { navController.popBackStack() })
        }

        // ── Phase 1: Device connection ──────────────────────────────────
        composable(Screen.DeviceDashboard.route) {
            DeviceDashboardScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.CommandConsole.route) {
            CommandConsoleScreen(onBack = { navController.popBackStack() })
        }

        // ── Phase 2 & 3: Firmware Finder & Download Manager ─────────────
        composable(Screen.FirmwareFinder.route) {
            FirmwareFinderScreen(
                onBack = { navController.popBackStack() },
                onOpenDownloads = { navController.navigate(Screen.DownloadManager.route) }
            )
        }
        composable(Screen.DownloadManager.route) {
            DownloadManagerScreen(
                onBack = { navController.popBackStack() },
                onOpenBrowser = { navController.navigate(Screen.DownloadBrowser.route) }
            )
        }
        composable(Screen.DownloadBrowser.route) {
            InAppBrowserScreen(onBack = { navController.popBackStack() })
        }

        // ── Phase 4 & 5: Extract Tools, Bloatware, HyperOS Dialer ───────
        composable(Screen.ExtractTools.route) {
            ExtractToolsScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.BloatwareRemover.route) {
            BloatwareScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.DialerInstaller.route) {
            DialerInstallerScreen(onBack = { navController.popBackStack() })
        }

        // ── Phase 6 & 7: Fastboot Flash & Recovery Flash ────────────────
        composable(Screen.FastbootFlash.route) {
            FastbootFlashScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.RecoveryFlash.route) {
            RecoveryFlashScreen(onBack = { navController.popBackStack() })
        }

        // ── Phase 8 & 9: Root Manager & Bootloader Unlock ─────────────
        composable(Screen.RootManager.route) {
            RootManagerScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.BootloaderUnlock.route) {
            BootloaderUnlockScreen(onBack = { navController.popBackStack() })
        }
    }
}
