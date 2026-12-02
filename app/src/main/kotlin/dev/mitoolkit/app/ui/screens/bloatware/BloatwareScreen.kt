package dev.mitoolkit.app.ui.screens.bloatware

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.data.bloatware.PackageEntry
import dev.mitoolkit.app.data.bloatware.PackageSafetyClass
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixBadge
import dev.mitoolkit.app.ui.components.MiuixFilterPill
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun BloatwareScreen(
    onBack: () -> Unit,
    viewModel: BloatwareViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val packages by viewModel.packages.collectAsState()
    val history by viewModel.history.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val filter by viewModel.filter.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()

    val clipboard = LocalClipboardManager.current
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors

    val showHistoryDialog = remember { mutableStateOf(false) }
    val showImportDialog = remember { mutableStateOf(false) }
    var confirmAction by remember { mutableStateOf<Pair<PackageEntry, Boolean>?>(null) }
    val showConfirmDialog = remember { mutableStateOf(false) }
    LaunchedEffect(confirmAction) {
        showConfirmDialog.value = confirmAction != null
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Bloatware Remover",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(onClick = { showHistoryDialog.value = true }) {
                        Icon(Icons.Outlined.History, contentDescription = "History & Export", tint = scheme.onSurface)
                    }
                    IconButton(onClick = { showImportDialog.value = true }) {
                        Icon(Icons.Outlined.FileUpload, contentDescription = "Import profile", tint = scheme.onSurface)
                    }
                    IconButton(
                        onClick = { viewModel.scan() },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(MiuixIcons.Useful.Refresh, contentDescription = "Scan packages", tint = scheme.onSurface)
                    }
                }
            )
        }
    ) { innerPadding ->
        SuperDialog(
            show = showHistoryDialog,
            title = "Change History (${history.size})",
            onDismissRequest = { showHistoryDialog.value = false }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (history.isEmpty()) {
                    Text(
                        "No packages disabled or removed by MiToolkit yet.",
                        style = MiuixTheme.textStyles.body2,
                        color = scheme.onSurfaceVariantSummary
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        history.take(12).forEach { rec ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${rec.action}: ${rec.packageName}",
                                    style = MiuixTheme.textStyles.footnote1,
                                    modifier = Modifier.weight(1f).padding(end = 6.dp)
                                )
                                TextButton(
                                    text = "Restore",
                                    onClick = {
                                        if (rec.action == "UNINSTALL") viewModel.restorePackage(rec.packageName)
                                        else viewModel.enablePackage(rec.packageName)
                                    },
                                    insideMargin = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = "Close",
                        onClick = { showHistoryDialog.value = false },
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        text = "Copy Profile",
                        onClick = {
                            clipboard.setText(AnnotatedString(viewModel.exportProfile()))
                            showHistoryDialog.value = false
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        var jsonInput by remember { mutableStateOf("") }
        SuperDialog(
            show = showImportDialog,
            title = "Import Removal Profile",
            onDismissRequest = { showImportDialog.value = false }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TextField(
                    value = jsonInput,
                    onValueChange = { jsonInput = it },
                    label = "Paste exported JSON profile",
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = "Cancel",
                        onClick = { showImportDialog.value = false },
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        text = "Apply",
                        onClick = {
                            viewModel.importAndApplyProfile(jsonInput)
                            showImportDialog.value = false
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        confirmAction?.let { (pkg, isUninstall) ->
            val isUnsafe = pkg.safetyClass == PackageSafetyClass.UNSAFE
            SuperDialog(
                show = showConfirmDialog,
                title = if (isUninstall) "Remove for User 0?" else "Disable Package?",
                summary = if (isUninstall) {
                    "Removes ${pkg.packageName} for the current user (recoverable via Restore / factory reset).\n\nSafety: ${pkg.safetyClass.label} — ${pkg.description}"
                } else {
                    "Disables ${pkg.packageName} cleanly without removing its APK.\n\nSafety: ${pkg.safetyClass.label} — ${pkg.description}"
                },
                onDismissRequest = {
                    showConfirmDialog.value = false
                    confirmAction = null
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = "Cancel",
                        onClick = {
                            showConfirmDialog.value = false
                            confirmAction = null
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        text = if (isUninstall) "Remove" else "Disable",
                        onClick = {
                            if (isUninstall) viewModel.uninstallPackage(pkg) else viewModel.disablePackage(pkg)
                            showConfirmDialog.value = false
                            confirmAction = null
                        },
                        colors = if (isUnsafe) {
                            ButtonDefaults.textButtonColors(color = sc.danger, textColor = Color.White)
                        } else {
                            ButtonDefaults.textButtonColorsPrimary()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConnectionStatusChip(state = connectionState)
                TextButton(
                    text = "Scan Target",
                    onClick = { viewModel.scan() },
                    enabled = !isLoading,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                )
            }

            TextField(
                value = searchQuery,
                onValueChange = { viewModel.onSearchChange(it) },
                label = "Search package name or description",
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PackageFilter.entries.forEach { f ->
                    MiuixFilterPill(
                        label = f.label,
                        selected = filter == f,
                        onClick = { viewModel.setFilter(f) }
                    )
                }
            }

            statusMessage?.let { msg ->
                Text(msg, style = MiuixTheme.textStyles.footnote1, color = scheme.primary)
            }

            if (isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(28.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    InfiniteProgressIndicator(size = 28.dp, color = scheme.primary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .overScrollVertical(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(packages, key = { it.packageName }) { pkg ->
                        PackageRowCard(
                            pkg = pkg,
                            onDisable = { confirmAction = pkg to false },
                            onEnable = { viewModel.enablePackage(pkg.packageName) },
                            onUninstall = { confirmAction = pkg to true }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PackageRowCard(
    pkg: PackageEntry,
    onDisable: () -> Unit,
    onEnable: () -> Unit,
    onUninstall: () -> Unit
) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val safetyTint = when (pkg.safetyClass) {
        PackageSafetyClass.SAFE -> colors.success
        PackageSafetyClass.CAUTION -> colors.warning
        PackageSafetyClass.UNSAFE -> colors.danger
        PackageSafetyClass.UNKNOWN -> scheme.onSurfaceVariantSummary
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = pkg.packageName,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurfaceContainer,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                MiuixBadge(
                    text = pkg.safetyClass.label,
                    containerColor = safetyTint.copy(alpha = 0.14f),
                    contentColor = safetyTint
                )
            }

            Text(
                text = "${if (pkg.isSystem) "System" else "User"} • ${if (pkg.isEnabled) "Enabled" else "Disabled"} — ${pkg.description}",
                style = MiuixTheme.textStyles.footnote1,
                color = scheme.onSurfaceVariantSummary
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                if (!pkg.isEnabled) {
                    TextButton(
                        text = "Enable",
                        onClick = onEnable,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                } else {
                    TextButton(
                        text = "Disable",
                        onClick = onDisable,
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
                TextButton(
                    text = "Remove",
                    onClick = onUninstall,
                    colors = ButtonDefaults.textButtonColors(
                        color = scheme.errorContainer,
                        textColor = colors.danger
                    ),
                    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}
