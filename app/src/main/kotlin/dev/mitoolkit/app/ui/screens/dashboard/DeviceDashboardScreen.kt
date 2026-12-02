package dev.mitoolkit.app.ui.screens.dashboard

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.UsbOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.data.usb.RebootTarget
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.domain.model.DeviceInfo
import dev.mitoolkit.app.domain.model.FastbootDeviceInfo
import dev.mitoolkit.app.domain.model.UsbDeviceSnapshot
import dev.mitoolkit.app.domain.model.UsbModeGuess
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixBadge
import dev.mitoolkit.app.ui.components.MiuixFilterPill
import dev.mitoolkit.app.ui.components.MiuixTerminalBox
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun DeviceDashboardScreen(
    onBack: () -> Unit,
    viewModel: DeviceDashboardViewModel = hiltViewModel()
) {
    val devices by viewModel.devices.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    val lastEvent by viewModel.lastEventMessage.collectAsState()
    val isAdbConnecting by viewModel.isAdbConnecting.collectAsState()
    val targetBanner by viewModel.targetBanner.collectAsState()
    val authError by viewModel.authError.collectAsState()
    val deviceInfo by viewModel.deviceInfo.collectAsState()
    val isLoadingInfo by viewModel.isLoadingInfo.collectAsState()
    val infoError by viewModel.infoError.collectAsState()
    val fastbootInfo by viewModel.fastbootInfo.collectAsState()
    val isLoadingFastboot by viewModel.isLoadingFastboot.collectAsState()
    val fastbootError by viewModel.fastbootError.collectAsState()
    val modeSwitchStatus by viewModel.modeSwitchStatus.collectAsState()
    val shellOutput by viewModel.shellOutput.collectAsState()
    val isRunningCommand by viewModel.isRunningCommand.collectAsState()

    val isFastbootConnected = connectionState == DeviceConnectionState.FASTBOOT
    val isAdbConnected = connectionState == DeviceConnectionState.CONNECTED_ADB_AUTHORIZED
    val hasAdbWithPermission = devices.any {
        it.detectedMode == UsbModeGuess.ADB && it.hasPermission
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Device Dashboard",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(
                        onClick = { viewModel.refresh() },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Refresh,
                            contentDescription = "Refresh USB devices",
                            tint = MiuixTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical(),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 24.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // ── 1. Hero Connection Banner Card ────────────────────────────
            item {
                ConnectionHeroCard(
                    connectionState = connectionState,
                    deviceCount = devices.size,
                    lastEvent = lastEvent,
                    onScan = { viewModel.refresh() }
                )
            }

            // ── 2. USB Interface Cards (if attached) ──────────────────────
            if (devices.isNotEmpty()) {
                items(devices, key = { it.deviceId }) { device ->
                    UsbDeviceCard(
                        device = device,
                        onGrantPermission = { viewModel.requestPermission(device.deviceId) }
                    )
                }
            }

            // ── 3. Always-visible Fastboot Details Card ───────────────────
            item {
                FastbootSpecsCard(
                    isConnected = isFastbootConnected,
                    info = fastbootInfo,
                    isLoading = isLoadingFastboot,
                    error = fastbootError,
                    onRefresh = { viewModel.loadFastbootInfo() }
                )
            }

            // ── 4. Always-visible Target Device Specifications Card (ADB) ─
            item {
                DeviceSpecsCard(
                    isConnected = isAdbConnected,
                    info = deviceInfo,
                    isLoading = isLoadingInfo,
                    error = infoError,
                    onRefresh = { viewModel.loadDeviceInfo() }
                )
            }

            // ── 5. Mode Helper (Reboot) ───────────────────────────────────
            item {
                ModeSwitcherCard(
                    enabled = isAdbConnected || isFastbootConnected,
                    status = modeSwitchStatus,
                    onReboot = { viewModel.rebootTo(it) }
                )
            }

            // ── 6. Interactive ADB Session (when ADB USB authorized) ──────
            if (hasAdbWithPermission) {
                item {
                    AdbConnectionCard(
                        connectionState = connectionState,
                        isConnecting = isAdbConnecting,
                        targetBanner = targetBanner,
                        authError = authError,
                        shellOutput = shellOutput,
                        isRunningCommand = isRunningCommand,
                        onConnect = { viewModel.connectAdb() },
                        onDisconnect = { viewModel.disconnectAdb() },
                        onRunCommand = { viewModel.runAdbCommand(it) }
                    )
                }
            }
        }
    }
}

@Composable
private fun CardSectionHeader(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String? = null,
    badgeText: String? = null,
    badgeBg: Color? = null,
    badgeFg: Color? = null,
    trailingAction: @Composable (() -> Unit)? = null
) {
    val scheme = MiuixTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(19.dp)
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MiuixTheme.textStyles.headline2,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurfaceContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MiuixTheme.textStyles.footnote2,
                        color = scheme.onSurfaceVariantSummary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (badgeText != null && badgeBg != null && badgeFg != null) {
                MiuixBadge(text = badgeText, containerColor = badgeBg, contentColor = badgeFg)
            }
            trailingAction?.invoke()
        }
    }
}

@Composable
private fun ConnectionHeroCard(
    connectionState: DeviceConnectionState,
    deviceCount: Int,
    lastEvent: String?,
    onScan: () -> Unit
) {
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors
    val heroTint = when (connectionState) {
        DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> sc.success
        DeviceConnectionState.FASTBOOT -> sc.warning
        DeviceConnectionState.DISCONNECTED -> scheme.onSurfaceVariantSummary
        else -> scheme.primary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(heroTint.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (deviceCount > 0) Icons.Outlined.Usb else Icons.Outlined.UsbOff,
                            contentDescription = null,
                            tint = heroTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = if (deviceCount > 0) "$deviceCount USB Device(s) Attached" else "No USB Device Connected",
                            style = MiuixTheme.textStyles.headline2,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurfaceContainer
                        )
                        Text(
                            text = lastEvent ?: if (deviceCount > 0) "USB host session ready" else "Connect Xiaomi/Redmi/POCO via USB-OTG",
                            style = MiuixTheme.textStyles.footnote1,
                            color = scheme.onSurfaceVariantSummary,
                            maxLines = 2
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConnectionStatusChip(state = connectionState)
                Button(
                    onClick = onScan,
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Icon(MiuixIcons.Useful.Refresh, contentDescription = null, modifier = Modifier.size(15.dp), tint = scheme.onSecondaryVariant)
                    Spacer(Modifier.width(6.dp))
                    Text("Scan USB", color = scheme.onSecondaryVariant, style = MiuixTheme.textStyles.footnote1)
                }
            }
        }
    }
}

@Composable
private fun UsbDeviceCard(
    device: UsbDeviceSnapshot,
    onGrantPermission: () -> Unit
) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CardSectionHeader(
                icon = Icons.Outlined.Usb,
                iconTint = scheme.primary,
                title = device.displayTitle,
                subtitle = "Vendor: ${device.vendorName}",
                badgeText = if (device.hasPermission) "Granted" else "Locked",
                badgeBg = (if (device.hasPermission) colors.success else colors.warning).copy(alpha = 0.16f),
                badgeFg = if (device.hasPermission) colors.success else colors.warning
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            InfoRow("USB IDs (VID:PID)", "${device.usbIdPair} (${device.vendorIdHex} / ${device.productIdHex})", monospace = true)
            InfoRow("Detected Mode", device.detectedMode.label)
            device.manufacturerName?.let { InfoRow("Manufacturer", it) }
            device.productName?.let { InfoRow("Product", it) }
            device.serialNumber?.let { InfoRow("Serial (masked)", maskSerial(it), monospace = true) }
            InfoRow("Device Path", device.deviceName, monospace = true)
            InfoRow("Interfaces", "${device.interfaces.size}")

            if (device.interfaces.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "USB Interfaces",
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Bold,
                    color = scheme.primary
                )
                device.interfaces.forEach { iface ->
                    val modeTag = if (iface.modeGuess != UsbModeGuess.UNKNOWN) " • ${iface.modeGuess.label}" else ""
                    Text(
                        text = "#${iface.id}  class=${iface.interfaceClass} sub=${iface.interfaceSubclass} proto=${iface.interfaceProtocol} ep=${iface.endpointCount}$modeTag",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = if (iface.modeGuess != UsbModeGuess.UNKNOWN) colors.info else scheme.onSurfaceVariantSummary
                    )
                }
            }

            if (!device.hasPermission) {
                Spacer(Modifier.height(6.dp))
                Button(
                    onClick = onGrantPermission,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Grant USB Permission", color = scheme.onPrimary)
                }
            }
        }
    }
}

@Composable
private fun FastbootSpecsCard(
    isConnected: Boolean,
    info: FastbootDeviceInfo?,
    isLoading: Boolean,
    error: String?,
    onRefresh: () -> Unit
) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val badgeTint = when {
        isConnected && info != null -> colors.success
        isConnected -> colors.warning
        else -> scheme.onSurfaceVariantSummary
    }
    val badgeBg = if (isConnected) badgeTint.copy(alpha = 0.16f) else scheme.secondaryContainer
    val badgeLabel = when {
        isLoading -> "Reading..."
        isConnected -> "Connected"
        else -> "Not Connected"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CardSectionHeader(
                icon = Icons.Outlined.Bolt,
                iconTint = if (isConnected) colors.warning else scheme.primary,
                title = "Fastboot Details",
                subtitle = if (isConnected) "Live fastboot getvar variables" else "Connect phone in Fastboot mode to populate",
                badgeText = badgeLabel,
                badgeBg = badgeBg,
                badgeFg = badgeTint,
                trailingAction = {
                    if (isLoading) {
                        InfiniteProgressIndicator(size = 18.dp, color = scheme.primary)
                    } else if (isConnected) {
                        IconButton(onClick = onRefresh) {
                            Icon(MiuixIcons.Useful.Refresh, contentDescription = "Refresh fastboot vars", tint = scheme.onSurfaceContainer)
                        }
                    }
                }
            )

            error?.let { err ->
                Spacer(Modifier.height(6.dp))
                Text(text = err, style = MiuixTheme.textStyles.footnote1, color = colors.danger)
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()

            val unlockedText = info?.unlocked ?: "Unknown"
            val unlockedTint = when {
                info == null -> scheme.onSurfaceVariantSummary
                unlockedText.contains("Unlocked", ignoreCase = true) -> colors.success
                unlockedText.contains("Locked", ignoreCase = true) -> colors.warning
                else -> scheme.onSurfaceContainer
            }

            InfoRow("Product", info?.product ?: "Unknown", monospace = true)
            InfoRow("Bootloader", unlockedText, valueColor = unlockedTint)
            InfoRow("Current Slot", info?.currentSlot ?: "Unknown", monospace = true)
            InfoRow("Slot Count", info?.slotCount ?: "Unknown")
            InfoRow("Anti-Rollback", info?.antiRollback ?: "Unknown", monospace = true)
            InfoRow("Max Download", info?.maxDownloadSize ?: "Unknown", monospace = true)
            InfoRow("Serial (masked)", info?.maskedSerial ?: "Unknown", monospace = true, showDivider = false)

            if (info != null) {
                HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        text = "Copy",
                        onClick = { clipboard.setText(AnnotatedString(info.toExportableReport())) },
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        text = "Export",
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "MiToolkit Fastboot Report - ${info.product}")
                                putExtra(Intent.EXTRA_TEXT, info.toExportableReport())
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Export Fastboot Report"))
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceSpecsCard(
    isConnected: Boolean,
    info: DeviceInfo?,
    isLoading: Boolean,
    error: String?,
    onRefresh: () -> Unit
) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val badgeTint = if (isConnected) colors.success else scheme.onSurfaceVariantSummary
    val badgeBg = if (isConnected) colors.success.copy(alpha = 0.16f) else scheme.secondaryContainer
    val badgeLabel = when {
        isLoading -> "Reading..."
        isConnected -> "ADB Ready"
        else -> "Not Connected"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            CardSectionHeader(
                icon = Icons.Outlined.PhoneAndroid,
                iconTint = if (isConnected) colors.success else scheme.primary,
                title = "System Details (ADB)",
                subtitle = if (isConnected) "Device properties & hardware info" else "Enable USB Debugging to read ADB details",
                badgeText = badgeLabel,
                badgeBg = badgeBg,
                badgeFg = badgeTint,
                trailingAction = {
                    if (isLoading) {
                        InfiniteProgressIndicator(size = 18.dp, color = scheme.primary)
                    } else if (isConnected) {
                        IconButton(onClick = onRefresh) {
                            Icon(MiuixIcons.Useful.Refresh, contentDescription = "Refresh specs", tint = scheme.onSurfaceContainer)
                        }
                    }
                }
            )

            error?.let { err ->
                Spacer(Modifier.height(6.dp))
                Text(text = err, style = MiuixTheme.textStyles.footnote1, color = colors.danger)
            }

            Spacer(Modifier.height(8.dp))
            HorizontalDivider()

            InfoRow("Brand", info?.brand ?: "Unknown")
            InfoRow("Model", info?.model ?: "Unknown")
            InfoRow("Codename", info?.codename ?: "Unknown", monospace = true)
            InfoRow("Region", info?.region ?: "Unknown")
            InfoRow("OS Version", info?.osVersion ?: "Unknown")
            InfoRow("Android", if (info != null) "${info.androidVersion} (API ${info.sdkVersion})" else "Unknown")
            InfoRow("Security Patch", info?.securityPatch ?: "Unknown")
            InfoRow("Build Number", info?.buildNumber ?: "Unknown", monospace = true)
            InfoRow("Serial (masked)", info?.maskedSerial ?: "Unknown", monospace = true)
            InfoRow("Bootloader", info?.bootloaderState ?: "Unknown")
            InfoRow("Active Slot", info?.activeSlot ?: "Unknown", monospace = true)
            InfoRow("Battery", info?.batterySummary ?: "Unknown")
            InfoRow("Storage (/data)", info?.storageSummary ?: "Unknown")
            InfoRow("Root State", info?.rootState ?: "Unknown")
            InfoRow("Connection Mode", info?.connectionMode ?: "Unknown", showDivider = false)

            if (info != null) {
                HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        text = "Copy Report",
                        onClick = { clipboard.setText(AnnotatedString(info.toExportableReport())) },
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        text = "Export Report",
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "MiToolkit Device Report - ${info.codename}")
                                putExtra(Intent.EXTRA_TEXT, info.toExportableReport())
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Export Device Report"))
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    monospace: Boolean = false,
    valueColor: Color? = null,
    showDivider: Boolean = true
) {
    val scheme = MiuixTheme.colorScheme
    val isUnknown = value.equals("Unknown", ignoreCase = true)
    val resolvedColor = valueColor ?: if (isUnknown) scheme.onSurfaceVariantSummary else scheme.onSurfaceContainer

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MiuixTheme.textStyles.body2,
                color = scheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(end = 12.dp)
            )
            Text(
                text = value,
                fontFamily = if (monospace && !isUnknown) FontFamily.Monospace else FontFamily.Default,
                fontSize = 13.sp,
                fontWeight = if (isUnknown) FontWeight.Normal else FontWeight.Medium,
                color = resolvedColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showDivider) {
            HorizontalDivider()
        }
    }
}

private fun maskSerial(serial: String): String {
    if (serial.length <= 5) return "•••••"
    return "${serial.take(3)}••••${serial.takeLast(2)}"
}

@Composable
private fun ModeSwitcherCard(
    enabled: Boolean,
    status: String?,
    onReboot: (RebootTarget) -> Unit
) {
    val scheme = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardSectionHeader(
                icon = Icons.Outlined.RestartAlt,
                iconTint = scheme.primary,
                title = "Mode Helper (Reboot)",
                subtitle = if (enabled) "Switch target boot mode over USB" else "Connect ADB or Fastboot device to reboot"
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    text = "System",
                    enabled = enabled,
                    onClick = { onReboot(RebootTarget.SYSTEM) },
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    text = "Fastboot",
                    enabled = enabled,
                    onClick = { onReboot(RebootTarget.BOOTLOADER) },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    text = "Recovery",
                    enabled = enabled,
                    onClick = { onReboot(RebootTarget.RECOVERY) },
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    text = "Fastbootd",
                    enabled = enabled,
                    onClick = { onReboot(RebootTarget.FASTBOOTD) },
                    modifier = Modifier.weight(1f)
                )
            }

            status?.let { msg ->
                Text(
                    text = msg,
                    style = MiuixTheme.textStyles.footnote1,
                    color = scheme.primary
                )
            }
        }
    }
}

@Composable
private fun AdbConnectionCard(
    connectionState: DeviceConnectionState,
    isConnecting: Boolean,
    targetBanner: String?,
    authError: String?,
    shellOutput: String?,
    isRunningCommand: Boolean,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onRunCommand: (String) -> Unit
) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val isAuthorized = connectionState == DeviceConnectionState.CONNECTED_ADB_AUTHORIZED
    var customCmd by remember { mutableStateOf("getprop ro.product.model") }

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CardSectionHeader(
                icon = Icons.Outlined.Terminal,
                iconTint = scheme.primary,
                title = "ADB Session",
                subtitle = if (isAuthorized) "Interactive RSA-authorized shell" else "Authorize host key on target phone",
                trailingAction = {
                    if (isAuthorized) {
                        TextButton(
                            text = "Disconnect",
                            onClick = onDisconnect,
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            )

            if (!isAuthorized) {
                Text(
                    text = if (isConnecting) {
                        "Authorizing... Check the target phone screen and tap \"Allow USB debugging\"."
                    } else {
                        "Connect ADB to authorize this host's RSA key and run commands on the target phone."
                    },
                    style = MiuixTheme.textStyles.body2,
                    color = scheme.onSurfaceVariantSummary
                )

                authError?.let { err ->
                    Text(
                        text = err,
                        style = MiuixTheme.textStyles.body2,
                        color = colors.danger
                    )
                }

                Button(
                    onClick = onConnect,
                    enabled = !isConnecting,
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isConnecting) {
                        InfiniteProgressIndicator(size = 18.dp, color = scheme.onPrimary)
                        Spacer(Modifier.width(8.dp))
                        Text("Waiting for Target Authorization...", color = scheme.onPrimary)
                    } else {
                        Text("Connect & Authorize ADB", color = scheme.onPrimary)
                    }
                }
            } else {
                targetBanner?.let { banner ->
                    Text(
                        text = "Banner: $banner",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = colors.success
                    )
                }

                HorizontalDivider()

                Text(
                    text = "Quick ADB Test",
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Bold,
                    color = scheme.primary
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "getprop ro.product.model",
                        "getprop ro.product.device",
                        "uname -a",
                        "id"
                    ).forEach { cmd ->
                        MiuixFilterPill(
                            label = cmd,
                            selected = customCmd == cmd,
                            onClick = {
                                customCmd = cmd
                                onRunCommand(cmd)
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = customCmd,
                        onValueChange = { customCmd = it },
                        label = "ADB shell command",
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onRunCommand(customCmd) },
                        enabled = !isRunningCommand && customCmd.isNotBlank(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
                    ) {
                        if (isRunningCommand) {
                            InfiniteProgressIndicator(size = 16.dp, color = scheme.onPrimary)
                        } else {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = "Run", tint = scheme.onPrimary)
                        }
                    }
                }

                shellOutput?.let { out ->
                    MiuixTerminalBox(
                        lines = out.lines(),
                        minHeight = 60.dp,
                        maxHeight = 200.dp
                    )
                }
            }
        }
    }
}
