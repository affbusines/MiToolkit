package dev.mitoolkit.app.ui.navigation

/**
 * All top-level navigation routes in MiToolkit.
 */
sealed class Screen(val route: String) {

    // ── Home ────────────────────────────────────────
    object Home : Screen("home")

    // ── Phase 1: Device connection ──────────────────
    object DeviceDashboard : Screen("device_dashboard")
    object CommandConsole  : Screen("command_console")

    // ── Phase 2: Firmware Finder ────────────────────
    object FirmwareFinder : Screen("firmware_finder")

    // ── Phase 3: Download Manager ───────────────────
    object DownloadManager : Screen("download_manager")
    object DownloadBrowser : Screen("download_browser")

    // ── Phase 4: Extract Tools ──────────────────────
    object ExtractTools : Screen("extract_tools")

    // ── Phase 5: Bloatware / Dialer ─────────────────
    object BloatwareRemover : Screen("bloatware_remover")
    object DialerInstaller  : Screen("dialer_installer")

    // ── Phase 6: Fastboot Flash ─────────────────────
    object FastbootFlash : Screen("fastboot_flash")

    // ── Phase 7: Recovery Flash ─────────────────────
    object RecoveryFlash : Screen("recovery_flash")

    // ── Phase 8: Root ───────────────────────────────
    object RootManager : Screen("root_manager")

    // ── Phase 9: Bootloader ─────────────────────────
    object BootloaderUnlock : Screen("bootloader_unlock")

    // ── App settings ────────────────────────────────
    object Settings : Screen("settings")

    // ── Log viewer ──────────────────────────────────
    object LogViewer : Screen("log_viewer")

    // ── Storage manager ─────────────────────────────
    object StorageManager : Screen("storage_manager")
}
