package dev.mitoolkit.app.ui.screens.flash

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import dev.mitoolkit.app.AppMode
import dev.mitoolkit.app.domain.model.CheckStatus
import dev.mitoolkit.app.domain.model.FlashStepStatus
import dev.mitoolkit.app.domain.model.RomFlasherCategory
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixBadge
import dev.mitoolkit.app.ui.components.MiuixFilterPill
import dev.mitoolkit.app.ui.components.MiuixSegmentedControl
import dev.mitoolkit.app.ui.components.MiuixTerminalBox
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun FastbootFlashScreen(
    onBack: () -> Unit,
    viewModel: FastbootFlashViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val appMode by viewModel.appMode.collectAsState()
    val category by viewModel.category.collectAsState()
    val romDirs by viewModel.availableRomDirs.collectAsState()
    val selectedDir by viewModel.selectedRomDir.collectAsState()
    val availableOptions by viewModel.availableOptions.collectAsState()
    val selectedOption by viewModel.selectedOption.collectAsState()
    val hasPayloadBin by viewModel.hasPayloadBin.collectAsState()
    val plan by viewModel.plan.collectAsState()
    val steps by viewModel.steps.collectAsState()
    val checks by viewModel.preflightChecks.collectAsState()
    val isPreparing by viewModel.isPreparing.collectAsState()
    val prepText by viewModel.prepText.collectAsState()
    val prepFraction by viewModel.prepFraction.collectAsState()
    val isFlashing by viewModel.isFlashing.collectAsState()
    val pausedIdx by viewModel.pausedOnErrorIdx.collectAsState()
    val needsAllFilesAccess by viewModel.needsAllFilesAccess.collectAsState()
    val pendingSafFolderHint by viewModel.pendingSafFolderHint.collectAsState()
    val logs by viewModel.logs.collectAsState()

    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val context = LocalContext.current
    val lifecycleOwner = context as? LifecycleOwner

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResumeRefreshPermission()
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose {
            lifecycleOwner?.lifecycle?.removeObserver(observer)
        }
    }

    val showConfirmFlashDialog = remember { mutableStateOf(false) }
    var typedConfirm by remember { mutableStateOf("") }

    val showPausedDialog = remember { mutableStateOf(false) }
    LaunchedEffect(pausedIdx) { showPausedDialog.value = pausedIdx != null }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let { runCatching { viewModel.importRomFolderFromTreeUri(it) } }
    }

    val archivePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.extractAndSelectRomArchive(it) }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "ROM Flasher",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshRomDirs() },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(MiuixIcons.Useful.Refresh, contentDescription = "Refresh ROM folders", tint = scheme.onSurface)
                    }
                }
            )
        }
    ) { innerPadding ->
        val currentOpt = selectedOption
        val requiresTyped = currentOpt?.isDataWipe == true || currentOpt?.isLockBootloader == true
        val requiredWord = if (currentOpt?.isLockBootloader == true) "LOCK" else "FLASH"

        SuperDialog(
            show = showConfirmFlashDialog,
            title = "Confirm ROM Flash",
            summary = "Type: ${category.label}\nMode: ${currentOpt?.label ?: "-"}\nSteps: ${steps.size}\n\nDo NOT unplug the USB cable during flashing.",
            onDismissRequest = {
                showConfirmFlashDialog.value = false
                typedConfirm = ""
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (requiresTyped) {
                    TextField(
                        value = typedConfirm,
                        onValueChange = { typedConfirm = it },
                        label = "Type $requiredWord to confirm",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = "Cancel",
                        onClick = {
                            showConfirmFlashDialog.value = false
                            typedConfirm = ""
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        text = "Start Flash",
                        onClick = {
                            showConfirmFlashDialog.value = false
                            typedConfirm = ""
                            viewModel.startFlashing()
                        },
                        enabled = !requiresTyped || typedConfirm.trim().equals(requiredWord, ignoreCase = true),
                        colors = ButtonDefaults.textButtonColors(color = colors.danger, textColor = Color.White),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        pausedIdx?.let { idx ->
            val failedStep = steps.getOrNull(idx)
            SuperDialog(
                show = showPausedDialog,
                title = "Flash Paused on Error",
                summary = "Step ${idx + 1} failed:\n${failedStep?.rawCommand}\n\nError: ${failedStep?.message ?: "Unknown"}\n\nCheck USB cable and choose an action:",
                onDismissRequest = {}
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        text = "Abort",
                        onClick = {
                            showPausedDialog.value = false
                            viewModel.abortFlashing()
                        },
                        colors = ButtonDefaults.textButtonColors(
                            color = scheme.errorContainer,
                            textColor = colors.danger
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    if (appMode == AppMode.ADVANCED) {
                        TextButton(
                            text = "Skip",
                            onClick = {
                                showPausedDialog.value = false
                                viewModel.skipFailedStep()
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    TextButton(
                        text = "Retry",
                        onClick = {
                            showPausedDialog.value = false
                            viewModel.retryFailedStep()
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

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
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionStatusChip(state = connectionState)
                }
            }

            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val categories = RomFlasherCategory.entries
                    MiuixSegmentedControl(
                        options = categories.map {
                            if (it == RomFlasherCategory.STOCK) "Stock ROM Flasher" else "Hybrid ROM Flasher"
                        },
                        selectedIndex = categories.indexOf(category).coerceAtLeast(0),
                        enabled = !isFlashing && !isPreparing,
                        onSelected = { idx ->
                            categories.getOrNull(idx)?.let { viewModel.setCategory(it) }
                        }
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = category.subtitle,
                        style = MiuixTheme.textStyles.footnote1,
                        color = scheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "1. Select ROM Folder or Archive",
                            style = MiuixTheme.textStyles.headline2,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.primary
                        )
                        Text(
                            text = "Choose an already unzipped ROM folder, or pick a .zip / .tgz file directly to auto-unzip and load its path.",
                            style = MiuixTheme.textStyles.body2,
                            color = scheme.onSurfaceVariantSummary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { folderPicker.launch(null) },
                                enabled = !isFlashing && !isPreparing,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                                Spacer(Modifier.width(6.dp))
                                Text("ROM Folder", color = scheme.onSecondaryVariant)
                            }
                            Button(
                                onClick = { archivePicker.launch(arrayOf("*/*")) },
                                enabled = !isFlashing && !isPreparing,
                                colors = ButtonDefaults.buttonColorsPrimary(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onPrimary)
                                Spacer(Modifier.width(6.dp))
                                Text("ZIP / TGZ", color = scheme.onPrimary)
                            }
                        }

                        if (romDirs.isNotEmpty()) {
                            Text(
                                text = "Saved ${if (category == RomFlasherCategory.STOCK) "Stock" else "Hybrid"} ROMs:",
                                style = MiuixTheme.textStyles.footnote2,
                                color = scheme.onSurfaceVariantSummary
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                romDirs.forEach { dir ->
                                    MiuixFilterPill(
                                        label = dir.name,
                                        selected = selectedDir?.absolutePath == dir.absolutePath,
                                        onClick = { viewModel.selectRomDir(dir) }
                                    )
                                }
                            }
                        }

                        selectedDir?.let { dir ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = scheme.surface,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Path: ${dir.absolutePath}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = scheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (pendingSafFolderHint != null && selectedDir == null && !isPreparing) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = if (needsAllFilesAccess) "All Files Access Required (Zero-Copy)" else "Folder Access Needed",
                                style = MiuixTheme.textStyles.headline2,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.warning
                            )
                            Text(
                                text = if (needsAllFilesAccess) {
                                    "To open \"$pendingSafFolderHint\" directly without copying 8–10 GB into app storage, enable All Files Access and return."
                                } else {
                                    "Direct path access unavailable for \"$pendingSafFolderHint\". You can copy the folder into app workspace instead."
                                },
                                style = MiuixTheme.textStyles.body2,
                                color = scheme.onSurfaceVariantSummary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (needsAllFilesAccess && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    Button(
                                        onClick = {
                                            val appIntent = Intent(
                                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                                Uri.parse("package:${context.packageName}")
                                            )
                                            val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                            runCatching { context.startActivity(appIntent) }
                                                .onFailure { runCatching { context.startActivity(fallback) } }
                                        },
                                        colors = ButtonDefaults.buttonColorsPrimary(),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Grant All Files Access", color = scheme.onPrimary)
                                    }
                                }
                                Button(
                                    onClick = { viewModel.copyPendingSafTreeToWorkspace() },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Copy to Workspace", color = scheme.onSecondaryVariant)
                                }
                            }
                        }
                    }
                }
            }

            if (isPreparing) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(prepText ?: "Preparing ROM...", style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceContainer)
                            LinearProgressIndicator(
                                progress = prepFraction,
                                modifier = Modifier.fillMaxWidth()
                            )
                            TextButton(
                                text = "Cancel",
                                onClick = { viewModel.cancelPreparation() },
                                modifier = Modifier.align(Alignment.End),
                                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            if (selectedDir != null && category == RomFlasherCategory.HYBRID && hasPayloadBin && availableOptions.isEmpty() && !isPreparing) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Payload-based Hybrid ROM detected",
                                style = MiuixTheme.textStyles.headline2,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurfaceContainer
                            )
                            Text(
                                "This Hybrid ROM contains payload.bin instead of pre-extracted images/. Unpack it into images/ to prepare Fastboot/Fastbootd flashing.",
                                style = MiuixTheme.textStyles.body2,
                                color = scheme.onSurfaceVariantSummary
                            )
                            Button(
                                onClick = { viewModel.unpackHybridPayloadInRomDir() },
                                colors = ButtonDefaults.buttonColorsPrimary(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Unpack payload.bin to images/", color = scheme.onPrimary)
                            }
                        }
                    }
                }
            }

            if (selectedDir != null && availableOptions.isNotEmpty()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        SmallTitle(text = "2. Flash Mode (Detected Scripts)")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            availableOptions.forEach { option ->
                                val blocked = option.isLockBootloader && appMode == AppMode.BEGINNER
                                MiuixFilterPill(
                                    label = if (blocked) "${option.label} (Advanced)" else option.label,
                                    selected = selectedOption?.id == option.id,
                                    onClick = {
                                        if (!blocked && !isFlashing) {
                                            viewModel.selectFlashOption(option)
                                        }
                                    }
                                )
                            }
                        }
                        selectedOption?.scriptFile?.let { script ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Script: ${script.name}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = scheme.onSurfaceVariantSummary,
                                modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    }
                }
            } else if (selectedDir != null && !isPreparing && !(category == RomFlasherCategory.HYBRID && hasPayloadBin)) {
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.warning.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No flash scripts found in this folder for ${category.label}.",
                            style = MiuixTheme.textStyles.body2,
                            color = colors.warning,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            if (plan != null && steps.isNotEmpty()) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "3. Pre-Flight Safety Checks",
                                    style = MiuixTheme.textStyles.headline2,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurfaceContainer
                                )
                                TextButton(
                                    text = "Run Checks",
                                    onClick = { viewModel.runPreflight() },
                                    enabled = !isFlashing,
                                    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                            checks.forEach { chk ->
                                val tint = when (chk.status) {
                                    CheckStatus.PASS -> colors.success
                                    CheckStatus.WARN -> colors.warning
                                    CheckStatus.FAIL -> colors.danger
                                }
                                val icon = when (chk.status) {
                                    CheckStatus.PASS -> Icons.Outlined.CheckCircle
                                    CheckStatus.WARN -> Icons.Outlined.Warning
                                    CheckStatus.FAIL -> Icons.Outlined.ErrorOutline
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Column {
                                        Text(chk.title, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.SemiBold, color = tint)
                                        Text(chk.detail, style = MiuixTheme.textStyles.footnote2, color = scheme.onSurfaceVariantSummary)
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Button(
                        onClick = { showConfirmFlashDialog.value = true },
                        enabled = !isFlashing && !isPreparing && checks.isNotEmpty(),
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.FlashOn, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Start ROM Flash (${steps.size} steps)",
                            color = scheme.onPrimary
                        )
                    }
                }

                items(steps, key = { it.index }) { step ->
                    val tint = when (step.status) {
                        FlashStepStatus.SUCCESS -> colors.success
                        FlashStepStatus.FAILED -> colors.danger
                        FlashStepStatus.RUNNING -> colors.info
                        FlashStepStatus.SKIPPED -> colors.warning
                        FlashStepStatus.PENDING -> scheme.onSurfaceVariantSummary
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${step.index + 1}. ${step.rawCommand}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = scheme.onSurface,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        MiuixBadge(
                            text = step.status.name,
                            containerColor = tint.copy(alpha = 0.14f),
                            contentColor = tint
                        )
                    }
                }
            }

            item {
                MiuixTerminalBox(
                    lines = logs.lines(),
                    minHeight = 110.dp,
                    maxHeight = 260.dp,
                    emptyPlaceholder = "Select a ROM folder or archive to prepare flash plan."
                )
            }
        }
    }
}
