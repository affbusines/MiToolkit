package dev.mitoolkit.app.ui.screens.unlock

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.navigation.compose.hiltViewModel
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.mitoolkit.app.data.unlock.MiForgeUnlockClient
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixSegmentedControl
import dev.mitoolkit.app.ui.components.MiuixTerminalBox
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Copy
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import kotlin.math.roundToLong

private enum class UnlockToolMode {
    HYPEROS_PERMISSION,
    MIFORGE_UNLOCK
}

private enum class ConfirmTarget {
    NONE,
    MIFORGE_UNLOCK,
    FASTBOOT_DIRECT_UNLOCK
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BootloaderUnlockScreen(
    onBack: () -> Unit,
    viewModel: BootloaderUnlockViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val eligibility by viewModel.eligibility.collectAsState()
    val bbsToken by viewModel.bbsToken.collectAsState()
    val permStatus by viewModel.permissionStatus.collectAsState()
    val isApproved by viewModel.isPermissionApproved.collectAsState()
    val isScheduled by viewModel.isScheduled.collectAsState()
    val qrState by viewModel.qrState.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val logs by viewModel.logs.collectAsState()

    val beijingClock by viewModel.beijingClock.collectAsState()
    val countdown by viewModel.countdown.collectAsState()
    val latencyLine by viewModel.latencyLine.collectAsState()
    val calculatedLine by viewModel.calculatedLine.collectAsState()
    val manualOffsetMs by viewModel.manualOffsetMs.collectAsState()

    val miForgeSession by viewModel.miForgeSession.collectAsState()
    val selectedRegion by viewModel.selectedRegion.collectAsState()
    val clearCheckResult by viewModel.clearCheckResult.collectAsState()
    val deviceTokenPreview by viewModel.deviceTokenPreview.collectAsState()

    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current

    var toolMode by remember { mutableStateOf(UnlockToolMode.HYPEROS_PERMISSION) }
    var selectedTab by remember { mutableIntStateOf(0) }

    val showQrLogin = remember { mutableStateOf(false) }
    val showCommunityWebLogin = remember { mutableStateOf(false) }
    val showMiForgeWebLogin = remember { mutableStateOf(false) }
    var confirmTarget by remember { mutableStateOf(ConfirmTarget.NONE) }
    val showConfirmUnlock = remember { mutableStateOf(false) }
    LaunchedEffect(confirmTarget) { showConfirmUnlock.value = confirmTarget != ConfirmTarget.NONE }
    var typedConfirm by remember { mutableStateOf("") }
    val showRegionPicker = remember { mutableStateOf(false) }

    val navItems = remember {
        listOf(
            NavigationItem("Apply", Icons.Outlined.Bolt),
            NavigationItem("Guide", Icons.Outlined.Book),
            NavigationItem("Settings", Icons.Outlined.Settings)
        )
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Xiaomi Unlock Tool",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    ConnectionStatusChip(
                        state = connectionState,
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            )
        },
        bottomBar = {
            if (toolMode == UnlockToolMode.HYPEROS_PERMISSION) {
                NavigationBar(
                    items = navItems,
                    selected = selectedTab,
                    onClick = { selectedTab = it }
                )
            }
        }
    ) { inner ->
        if (showQrLogin.value) {
            QrLoginDialog(
                show = showQrLogin,
                state = qrState,
                onStart = { viewModel.startQrLogin() },
                onRefresh = { viewModel.startQrLogin() },
                onOpenBrowser = { url ->
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    }
                },
                onFallbackWebView = {
                    viewModel.stopQrLogin()
                    showQrLogin.value = false
                    showCommunityWebLogin.value = true
                },
                onDismiss = {
                    viewModel.stopQrLogin()
                    showQrLogin.value = false
                }
            )
        }

        if (showCommunityWebLogin.value) {
            SuperDialog(
                show = showCommunityWebLogin,
                title = "Xiaomi Community Web Login",
                summary = "Sign in on c.mi.com/global to capture new_bbs_serviceToken automatically.",
                onDismissRequest = { showCommunityWebLogin.value = false }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp)
                            .clip(RoundedCornerShape(12.dp))
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx2 ->
                                WebView(ctx2).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            val cookies = CookieManager.getInstance().getCookie(url ?: "") ?: ""
                                            val token = extractCookieValue(cookies, "new_bbs_serviceToken")
                                            if (!token.isNullOrBlank()) {
                                                viewModel.setCommunityWebViewToken(token)
                                                showCommunityWebLogin.value = false
                                            }
                                        }
                                    }
                                    loadUrl("https://c.mi.com/global/")
                                }
                            }
                        )
                    }
                    TextButton(
                        text = "Close",
                        onClick = { showCommunityWebLogin.value = false },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (showMiForgeWebLogin.value) {
            var authTriggered by remember { mutableStateOf(false) }
            SuperDialog(
                show = showMiForgeWebLogin,
                title = "Mi Account Login (MiForge)",
                summary = "Sign in with your Xiaomi Account. Session tokens stay in memory only.",
                onDismissRequest = { showMiForgeWebLogin.value = false }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(400.dp)
                            .clip(RoundedCornerShape(12.dp))
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx2 ->
                                WebView(ctx2).apply {
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.userAgentString = "(Android) Mobile"

                                    fun checkAndCaptureCookies() {
                                        if (authTriggered) return
                                        val cookieStr = CookieManager.getInstance()
                                            .getCookie("https://account.xiaomi.com") ?: return
                                        val passToken = extractCookieValue(cookieStr, "passToken")
                                        val deviceId = extractCookieValue(cookieStr, "deviceId")
                                        val userId = extractCookieValue(cookieStr, "userId")
                                        if (!passToken.isNullOrBlank() && !deviceId.isNullOrBlank() && !userId.isNullOrBlank()) {
                                            authTriggered = true
                                            viewModel.authorizeMiForgeCredentials(passToken, deviceId, userId)
                                            showMiForgeWebLogin.value = false
                                        }
                                    }

                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                            checkAndCaptureCookies()
                                            return false
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            checkAndCaptureCookies()
                                        }
                                    }
                                    loadUrl("https://account.xiaomi.com/pass/serviceLogin?sid=unlockApi&checkSafeAddress=true")
                                }
                            }
                        )
                    }
                    TextButton(
                        text = "Close",
                        onClick = { showMiForgeWebLogin.value = false },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        if (confirmTarget != ConfirmTarget.NONE) {
            SuperDialog(
                show = showConfirmUnlock,
                title = "Confirm Bootloader Unlock",
                summary = "Unlocking the bootloader typically ERASES ALL USER DATA on the target phone. This cannot be undone.",
                onDismissRequest = {
                    showConfirmUnlock.value = false
                    confirmTarget = ConfirmTarget.NONE
                    typedConfirm = ""
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Type UNLOCK to proceed:",
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceContainer
                    )
                    TextField(
                        value = typedConfirm,
                        onValueChange = { typedConfirm = it },
                        singleLine = true,
                        label = "UNLOCK",
                        useLabelAsPlaceholder = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = "Cancel",
                            onClick = {
                                showConfirmUnlock.value = false
                                confirmTarget = ConfirmTarget.NONE
                                typedConfirm = ""
                            },
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            text = "Unlock",
                            onClick = {
                                val action = confirmTarget
                                showConfirmUnlock.value = false
                                confirmTarget = ConfirmTarget.NONE
                                typedConfirm = ""
                                when (action) {
                                    ConfirmTarget.MIFORGE_UNLOCK -> viewModel.runMiForgeUnlock()
                                    ConfirmTarget.FASTBOOT_DIRECT_UNLOCK -> viewModel.applyUnlock()
                                    ConfirmTarget.NONE -> Unit
                                }
                            },
                            enabled = typedConfirm == "UNLOCK",
                            colors = ButtonDefaults.textButtonColors(
                                color = colors.danger,
                                textColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        if (showRegionPicker.value) {
            SuperDialog(
                show = showRegionPicker,
                title = "Select Unlock Server Region",
                onDismissRequest = { showRegionPicker.value = false }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    UnlockRegion.entries.forEach { region ->
                        val isSel = region == selectedRegion
                        TextButton(
                            text = "${region.displayName} (${MiForgeUnlockClient.DOMAIN_MAP[region.displayName]?.removePrefix("https://")})",
                            onClick = {
                                viewModel.setRegion(region)
                                showRegionPicker.value = false
                            },
                            colors = if (isSel) {
                                ButtonDefaults.textButtonColorsPrimary()
                            } else {
                                ButtonDefaults.textButtonColors()
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = inner.calculateTopPadding(), bottom = inner.calculateBottomPadding())
        ) {
            MiuixSegmentedControl(
                options = listOf("HyperOS Permission", "MiForge Unlock"),
                selectedIndex = if (toolMode == UnlockToolMode.HYPEROS_PERMISSION) 0 else 1,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                onSelected = { idx ->
                    toolMode = if (idx == 0) UnlockToolMode.HYPEROS_PERMISSION else UnlockToolMode.MIFORGE_UNLOCK
                }
            )

            when (toolMode) {
                UnlockToolMode.HYPEROS_PERMISSION -> {
                    when (selectedTab) {
                        0 -> ApplyTab(
                            bbsToken = bbsToken,
                            permStatus = permStatus,
                            isApproved = isApproved,
                            isScheduled = isScheduled,
                            isBusy = isBusy,
                            logs = logs,
                            beijingClock = beijingClock,
                            countdown = countdown,
                            latencyLine = latencyLine,
                            calculatedLine = calculatedLine,
                            clipboard = clipboard,
                            ctx = ctx,
                            viewModel = viewModel,
                            onShowQrLogin = { showQrLogin.value = true }
                        )
                        1 -> GuideTab()
                        2 -> PermissionSettingsTab(
                            manualOffsetMs = manualOffsetMs,
                            isBusy = isBusy,
                            bbsToken = bbsToken,
                            eligibility = eligibility,
                            colors = colors,
                            viewModel = viewModel,
                            onOpenWebViewLogin = { showCommunityWebLogin.value = true },
                            onShowConfirmFastboot = { confirmTarget = ConfirmTarget.FASTBOOT_DIRECT_UNLOCK }
                        )
                    }
                }
                UnlockToolMode.MIFORGE_UNLOCK -> {
                    MiForgeUnlockTab(
                        session = miForgeSession,
                        selectedRegion = selectedRegion,
                        eligibility = eligibility,
                        clearCheckResult = clearCheckResult,
                        deviceTokenPreview = deviceTokenPreview,
                        isBusy = isBusy,
                        logs = logs,
                        colors = colors,
                        clipboard = clipboard,
                        viewModel = viewModel,
                        onOpenLogin = { showMiForgeWebLogin.value = true },
                        onOpenRegionPicker = { showRegionPicker.value = true },
                        onLogout = {
                            CookieManager.getInstance().removeAllCookies(null)
                            CookieManager.getInstance().flush()
                            viewModel.clearMiForgeSession()
                        },
                        onConfirmUnlock = { confirmTarget = ConfirmTarget.MIFORGE_UNLOCK }
                    )
                }
            }
        }
    }
}

@Composable
private fun ApplyTab(
    bbsToken: String,
    permStatus: String?,
    isApproved: Boolean,
    isScheduled: Boolean,
    isBusy: Boolean,
    logs: String,
    beijingClock: String,
    countdown: String,
    latencyLine: String,
    calculatedLine: String,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    ctx: Context,
    viewModel: BootloaderUnlockViewModel,
    onShowQrLogin: () -> Unit
) {
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors

    LazyColumn(
        modifier = Modifier.overScrollVertical(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(
                                "Xiaomi Service",
                                style = MiuixTheme.textStyles.headline2,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurfaceContainer
                            )
                            Text(
                                "Token",
                                style = MiuixTheme.textStyles.headline2,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurfaceContainer
                            )
                        }
                        Button(
                            onClick = onShowQrLogin,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Icon(Icons.Outlined.Security, null, modifier = Modifier.size(16.dp), tint = scheme.onPrimary)
                            Spacer(Modifier.width(6.dp))
                            Text("Log In to Account", fontSize = 13.sp, color = scheme.onPrimary)
                        }
                    }

                    TextField(
                        value = bbsToken,
                        onValueChange = { viewModel.setBbsToken(it) },
                        label = "new_bbs_serviceToken",
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3,
                        maxLines = 5,
                        textStyle = MiuixTheme.textStyles.body2.copy(fontFamily = FontFamily.Monospace)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val text = clipboard.getText()?.text ?: run {
                                    val clipMgr = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipMgr.primaryClip?.getItemAt(0)?.text?.toString()
                                }
                                if (!text.isNullOrBlank()) viewModel.setBbsToken(text)
                            },
                            colors = ButtonDefaults.buttonColors(color = scheme.tertiaryContainer),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.ContentPaste, null, modifier = Modifier.size(16.dp), tint = scheme.onTertiaryContainer)
                            Spacer(Modifier.width(4.dp))
                            Text("Paste", color = scheme.onTertiaryContainer)
                        }
                        Button(
                            onClick = { viewModel.setBbsToken("") },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(MiuixIcons.Useful.Delete, null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                            Spacer(Modifier.width(4.dp))
                            Text("Clear", color = scheme.onSecondaryVariant)
                        }
                    }

                    Button(
                        onClick = { viewModel.checkCommunityPermission() },
                        enabled = !isBusy && bbsToken.isNotBlank(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.CheckCircle, null, modifier = Modifier.size(16.dp), tint = scheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text("Check Status", color = scheme.onPrimary)
                    }

                    val statusText = permStatus ?: "Not checked yet"
                    val isErr = permStatus?.contains("Error", ignoreCase = true) == true ||
                        permStatus?.contains("Invalid", ignoreCase = true) == true ||
                        permStatus?.contains("blocked", ignoreCase = true) == true
                    val statusTint = when {
                        isApproved -> sc.success
                        isErr -> sc.danger
                        else -> scheme.primary
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = statusTint.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = statusText,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            style = MiuixTheme.textStyles.body2,
                            color = statusTint
                        )
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Schedule, null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Beijing Time (CST UTC+8)",
                                fontWeight = FontWeight.Medium,
                                color = scheme.onSurfaceContainer
                            )
                        }
                        Button(
                            onClick = { viewModel.syncNtpAndPing() },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(color = scheme.tertiaryContainer),
                            insideMargin = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            if (isBusy) {
                                InfiniteProgressIndicator(size = 14.dp, color = scheme.onTertiaryContainer)
                            } else {
                                Text("Sync NTP", fontSize = 12.sp, color = scheme.onTertiaryContainer, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    Text(
                        text = beijingClock,
                        fontWeight = FontWeight.Bold,
                        color = scheme.primary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 36.sp,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            "Countdown to 00:00:00",
                            style = MiuixTheme.textStyles.footnote1,
                            color = scheme.onSurfaceVariantSummary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            countdown,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.primary,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    if (latencyLine.isNotBlank()) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top
                        ) {
                            Icon(
                                Icons.Outlined.Public, null,
                                tint = scheme.primary,
                                modifier = Modifier
                                    .padding(top = 2.dp)
                                    .size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(latencyLine, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium)
                                if (calculatedLine.isNotBlank()) {
                                    Text(
                                        calculatedLine,
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = scheme.onSurfaceVariantSummary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Button(
                onClick = { viewModel.toggleScheduledApplication() },
                enabled = !isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                colors = if (isScheduled) {
                    ButtonDefaults.buttonColors(color = sc.danger)
                } else {
                    ButtonDefaults.buttonColorsPrimary()
                }
            ) {
                val contentTint = if (isScheduled) Color.White else scheme.onPrimary
                Icon(
                    if (isScheduled) Icons.Outlined.Stop else Icons.Outlined.FlashOn,
                    null,
                    modifier = Modifier.size(20.dp),
                    tint = contentTint
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isScheduled) "Stop Scheduled Application" else "Start Application",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = contentTint
                )
            }
        }

        item {
            ExecutionLogCard(
                logs = logs,
                onCopy = { clipboard.setText(AnnotatedString(logs)) },
                onClear = { viewModel.clearLog() }
            )
        }
    }
}

@Composable
private fun MiForgeUnlockTab(
    session: dev.mitoolkit.app.data.unlock.MiForgeAuthSession?,
    selectedRegion: UnlockRegion,
    eligibility: dev.mitoolkit.app.data.unlock.UnlockEligibility?,
    clearCheckResult: dev.mitoolkit.app.data.unlock.MiForgeClearCheckResult?,
    deviceTokenPreview: String?,
    isBusy: Boolean,
    logs: String,
    colors: dev.mitoolkit.app.ui.theme.StatusColors,
    clipboard: androidx.compose.ui.platform.ClipboardManager,
    viewModel: BootloaderUnlockViewModel,
    onOpenLogin: () -> Unit,
    onOpenRegionPicker: () -> Unit,
    onLogout: () -> Unit,
    onConfirmUnlock: () -> Unit
) {
    val scheme = MiuixTheme.colorScheme

    LazyColumn(
        modifier = Modifier.overScrollVertical(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                "1. Mi Account Server Session",
                                style = MiuixTheme.textStyles.headline2,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurfaceContainer
                            )
                            Text(
                                if (session != null)
                                    "Authorized: ID ${session.userId.take(4)}•••• (${session.regionCode})"
                                else "Sign in to fetch ssecurity & serviceToken from Xiaomi",
                                style = MiuixTheme.textStyles.footnote1,
                                color = if (session != null) colors.success else scheme.onSurfaceVariantSummary
                            )
                        }
                        if (session == null) {
                            Button(
                                onClick = onOpenLogin,
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColorsPrimary(),
                                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Outlined.AccountCircle, null, modifier = Modifier.size(16.dp), tint = scheme.onPrimary)
                                Spacer(Modifier.width(6.dp))
                                Text("Log In", color = scheme.onPrimary)
                            }
                        } else {
                            Button(
                                onClick = onLogout,
                                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Logout, null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                                Spacer(Modifier.width(4.dp))
                                Text("Logout", color = scheme.onSecondaryVariant)
                            }
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Unlock Server Region", style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
                            Text(
                                MiForgeUnlockClient.DOMAIN_MAP[selectedRegion.displayName] ?: "",
                                style = MiuixTheme.textStyles.footnote2,
                                color = scheme.onSurfaceVariantSummary
                            )
                        }
                        Button(
                            onClick = onOpenRegionPicker,
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Outlined.Language, null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                            Spacer(Modifier.width(4.dp))
                            Text(selectedRegion.displayName, color = scheme.onSecondaryVariant)
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "2. Read Device Token & Check Server",
                        style = MiuixTheme.textStyles.headline2,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceContainer
                    )
                    Text(
                        "Connect target Xiaomi phone in Fastboot mode (Vol Down + Power) via USB-OTG.",
                        style = MiuixTheme.textStyles.body2,
                        color = scheme.onSurfaceVariantSummary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { viewModel.checkStatus() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Fastboot Info", color = scheme.onSecondaryVariant)
                        }
                        Button(
                            onClick = { viewModel.checkMiForgeClearStatus() },
                            enabled = !isBusy && session != null,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Key, null, modifier = Modifier.size(16.dp), tint = scheme.onPrimary)
                            Spacer(Modifier.width(4.dp))
                            Text("Check Server", color = scheme.onPrimary)
                        }
                    }

                    eligibility?.let { elig ->
                        Text(
                            "Device: ${elig.fastbootInfo.product} • ${elig.fastbootInfo.unlocked}",
                            style = MiuixTheme.textStyles.footnote1,
                            color = if (elig.alreadyUnlocked) colors.success else colors.warning
                        )
                    }
                    deviceTokenPreview?.let { tok ->
                        Text(
                            "Token: ${tok.take(24)}... (${tok.length} chars)",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = scheme.onSurfaceVariantSummary
                        )
                    }
                    clearCheckResult?.let { cr ->
                        val tint = if (cr.cleanOrNot == 1) colors.warning else colors.success
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = tint.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "${cr.notice}\n${if (cr.cleanOrNot == 1) "⚠ Unlocking this device WILL clear all user data." else "✓ Unlocking will not erase user data."}",
                                modifier = Modifier.padding(10.dp),
                                style = MiuixTheme.textStyles.footnote1,
                                color = tint
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "3. Receive Signed Token & Unlock",
                        style = MiuixTheme.textStyles.headline2,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceContainer
                    )
                    Text(
                        "Sends deviceToken to Xiaomi's /api/v3/ahaUnlock server, receives signed encryptData, stages it over USB, and runs fastboot oem unlock.",
                        style = MiuixTheme.textStyles.body2,
                        color = scheme.onSurfaceVariantSummary
                    )
                    Button(
                        onClick = onConfirmUnlock,
                        enabled = !isBusy && session != null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                        colors = ButtonDefaults.buttonColors(color = colors.danger)
                    ) {
                        Icon(Icons.Outlined.VerifiedUser, null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Fetch Server Token & Unlock Device", fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }

        item {
            ExecutionLogCard(
                logs = logs,
                onCopy = { clipboard.setText(AnnotatedString(logs)) },
                onClear = { viewModel.clearLog() }
            )
        }
    }
}

@Composable
private fun GuideTab() {
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors

    LazyColumn(
        modifier = Modifier.overScrollVertical(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "HyperOS & Xiaomi Unlock Guide",
                        style = MiuixTheme.textStyles.headline1,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceContainer
                    )
                    GuideStep(
                        1,
                        "Get HyperOS Unlock Permission",
                        "In the Apply tab, tap 'Log In to Account' to capture new_bbs_serviceToken via QR scan. Run 'Sync NTP' and tap 'Start Application' so the request submits automatically right before 00:00:00 Beijing Time."
                    )
                    GuideStep(
                        2,
                        "Bind Mi Account on Device",
                        "On target phone: Settings -> Additional Settings -> Developer Options -> Mi Unlock status -> Add account and device (must use mobile data, not Wi-Fi)."
                    )
                    GuideStep(
                        3,
                        "Use Server Unlock (MiForge)",
                        "Switch to the 'Server Unlock (MiForge)' tab at the top, log in to your Xiaomi account, boot the target phone into Fastboot (Vol Down + Power), and connect via USB-OTG."
                    )
                    GuideStep(
                        4,
                        "Complete Unlock",
                        "Tap 'Check Server' to verify notice & waiting status, then tap 'Fetch Server Token & Unlock Device' to download encryptData and unlock via Fastboot."
                    )
                }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Warning, null, tint = sc.warning)
                        Spacer(Modifier.width(6.dp))
                        Text("Important Warnings", fontWeight = FontWeight.SemiBold, color = sc.warning)
                    }
                    Text("• Unlocking erases all user data on Xiaomi devices", style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceContainer)
                    Text("• Global Xiaomi Community accounts must be > 30 days old", style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceContainer)
                    Text("• Wait period (typically 72–168 hours) may still apply after binding", style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceContainer)
                }
            }
        }
    }
}

@Composable
private fun GuideStep(num: Int, title: String, body: String) {
    val scheme = MiuixTheme.colorScheme
    Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(scheme.tertiaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Text("$num", color = scheme.onTertiaryContainer, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontWeight = FontWeight.SemiBold, style = MiuixTheme.textStyles.body1, color = scheme.onSurfaceContainer)
            Text(body, style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun PermissionSettingsTab(
    manualOffsetMs: Long,
    isBusy: Boolean,
    bbsToken: String,
    eligibility: dev.mitoolkit.app.data.unlock.UnlockEligibility?,
    colors: dev.mitoolkit.app.ui.theme.StatusColors,
    viewModel: BootloaderUnlockViewModel,
    onOpenWebViewLogin: () -> Unit,
    onShowConfirmFastboot: () -> Unit
) {
    val scheme = MiuixTheme.colorScheme

    LazyColumn(
        modifier = Modifier.overScrollVertical(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Timing & Submission Controls", style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceContainer)
                    Text(
                        "Manual Lead Offset: $manualOffsetMs ms (added to RTT/2 before 00:00:00 CST)",
                        style = MiuixTheme.textStyles.footnote1,
                        color = scheme.onSurfaceVariantSummary
                    )
                    Slider(
                        value = manualOffsetMs.toFloat(),
                        onValueChange = { viewModel.setManualOffsetMs(it.roundToLong()) },
                        valueRange = -500f..500f
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onOpenWebViewLogin,
                            modifier = Modifier.weight(1f)
                        ) { Text("WebView Login", color = scheme.onSecondaryVariant) }
                        Button(
                            onClick = { viewModel.applyPermissionNow() },
                            enabled = !isBusy && bbsToken.isNotBlank(),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.weight(1f)
                        ) { Text("Apply Right Now", color = scheme.onPrimary) }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Direct Fastboot Fallback", style = MiuixTheme.textStyles.headline2, fontWeight = FontWeight.SemiBold, color = scheme.onSurfaceContainer)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.checkStatus() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Check Status", color = scheme.onSecondaryVariant) }
                        Button(
                            onClick = { viewModel.runDryRun() },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f)
                        ) { Text("Dry-Run Token", color = scheme.onSecondaryVariant) }
                    }
                    eligibility?.let { elig ->
                        Text(
                            "Product: ${elig.fastbootInfo.product} • ${elig.fastbootInfo.unlocked}",
                            style = MiuixTheme.textStyles.footnote1,
                            color = if (elig.alreadyUnlocked) colors.success else colors.warning
                        )
                    }
                    Button(
                        onClick = onShowConfirmFastboot,
                        enabled = !isBusy && eligibility?.alreadyUnlocked != true,
                        colors = ButtonDefaults.buttonColors(color = colors.danger),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.LockOpen, null, modifier = Modifier.size(16.dp), tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text("Apply Direct Fastboot Unlock", color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExecutionLogCard(
    logs: String,
    onCopy: () -> Unit,
    onClear: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF141416),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "Execution Log",
                    style = MiuixTheme.textStyles.headline2,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(onClick = onCopy)
                    ) {
                        Icon(MiuixIcons.Useful.Copy, "Copy", tint = Color(0xFFBDBDBD), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Copy", color = Color(0xFFBDBDBD), fontSize = 12.sp)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(onClick = onClear)
                    ) {
                        Icon(MiuixIcons.Useful.Delete, "Clear", tint = Color(0xFFBDBDBD), modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear", color = Color(0xFFBDBDBD), fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            MiuixTerminalBox(
                lines = logs.trimEnd().lines(),
                minHeight = 90.dp,
                maxHeight = 220.dp,
                emptyPlaceholder = "Waiting for actions..."
            )
        }
    }
}

@Composable
private fun QrLoginDialog(
    show: androidx.compose.runtime.MutableState<Boolean>,
    state: QrLoginUiState,
    onStart: () -> Unit,
    onRefresh: () -> Unit,
    onOpenBrowser: (String) -> Unit,
    onFallbackWebView: () -> Unit,
    onDismiss: () -> Unit
) {
    LaunchedEffect(Unit) {
        onStart()
    }
    LaunchedEffect(state.isCompleted) {
        if (state.isCompleted) {
            kotlinx.coroutines.delay(500L)
            onDismiss()
        }
    }

    val scheme = MiuixTheme.colorScheme
    val fallbackBitmap = remember(state.loginUrl) {
        state.loginUrl?.let { generateQrBitmap(it, 512) }
    }
    val displayBitmap = state.qrBitmap ?: fallbackBitmap

    SuperDialog(
        show = show,
        title = "Xiaomi Account Authorization",
        summary = "Automatic new_bbs_serviceToken extraction",
        onDismissRequest = onDismiss
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = scheme.tertiaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(14.dp)
                ) {
                    Text(
                        "Scan the QR code in the Mi Community app\nor with your Xiaomi phone camera",
                        textAlign = TextAlign.Center,
                        style = MiuixTheme.textStyles.footnote1,
                        color = scheme.onSurfaceContainer
                    )
                    Spacer(Modifier.height(12.dp))
                    Box(
                        modifier = Modifier
                            .size(200.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White),
                        contentAlignment = Alignment.Center
                    ) {
                        if (state.isLoading) {
                            InfiniteProgressIndicator(size = 32.dp, color = scheme.primary)
                        } else if (displayBitmap != null) {
                            Image(
                                bitmap = displayBitmap.asImageBitmap(),
                                contentDescription = "Xiaomi Account QR code",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(6.dp)
                            )
                        } else {
                            Text("Tap Refresh to load QR", style = MiuixTheme.textStyles.footnote1, color = Color.DarkGray)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { state.loginUrl?.let(onOpenBrowser) },
                    enabled = !state.loginUrl.isNullOrBlank(),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    modifier = Modifier.weight(1f),
                    insideMargin = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Outlined.Language, null, modifier = Modifier.size(15.dp), tint = scheme.onPrimary)
                    Spacer(Modifier.width(4.dp))
                    Text("Open Browser", fontSize = 12.sp, color = scheme.onPrimary)
                }
                Button(
                    onClick = onRefresh,
                    colors = ButtonDefaults.buttonColors(color = scheme.tertiaryContainer),
                    modifier = Modifier.weight(1f),
                    insideMargin = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
                ) {
                    Icon(MiuixIcons.Useful.Refresh, null, modifier = Modifier.size(15.dp), tint = scheme.onTertiaryContainer)
                    Spacer(Modifier.width(4.dp))
                    Text("Refresh QR", fontSize = 12.sp, color = scheme.onTertiaryContainer)
                }
            }

            Spacer(Modifier.height(10.dp))

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = scheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        state.statusMessage,
                        style = MiuixTheme.textStyles.footnote1,
                        color = scheme.onSurfaceContainer,
                        textAlign = TextAlign.Center
                    )
                    if (!state.isExpired && !state.isCompleted) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "Or sign in using in-app WebView",
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Medium,
                color = scheme.primary,
                modifier = Modifier
                    .clickable(onClick = onFallbackWebView)
                    .padding(vertical = 4.dp)
            )
            Spacer(Modifier.height(6.dp))
            TextButton(
                text = "Close",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun extractCookieValue(cookieHeader: String, key: String): String? =
    cookieHeader.split(";")
        .map { it.trim() }
        .firstOrNull { it.startsWith("$key=") }
        ?.substringAfter("$key=")
        ?.takeIf { it.isNotBlank() && it != "null" }

private fun generateQrBitmap(content: String, size: Int): Bitmap? {
    return try {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val bits = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) {
            for (y in 0 until size) {
                bmp.setPixel(x, y, if (bits[x, y]) Color.Black.toArgb() else Color.White.toArgb())
            }
        }
        bmp
    } catch (_: Exception) {
        null
    }
}
