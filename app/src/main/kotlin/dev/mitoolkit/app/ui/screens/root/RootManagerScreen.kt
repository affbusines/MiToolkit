package dev.mitoolkit.app.ui.screens.root

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixTerminalBox
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun RootManagerScreen(
    onBack: () -> Unit,
    viewModel: RootManagerViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val analysis by viewModel.analysis.collectAsState()
    val releases by viewModel.releases.collectAsState()
    val hasBackup by viewModel.hasStockBackup.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors

    val stockPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.saveStockImageUri(it) }
    }
    val patchedPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.flashPatchedUri(it) }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Root / Unroot",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(
                        onClick = { viewModel.analyze() },
                        enabled = !isBusy,
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Refresh,
                            contentDescription = "Analyze device",
                            tint = scheme.onSurface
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
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionStatusChip(state = connectionState)
                    TextButton(
                        text = "Analyze Device",
                        onClick = { viewModel.analyze() },
                        enabled = !isBusy,
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            analysis?.let { a ->
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.AdminPanelSettings, contentDescription = null, tint = scheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Root Analysis",
                                    style = MiuixTheme.textStyles.headline2,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurfaceContainer
                                )
                            }
                            Text("Target Partition: ${a.targetPartition} (Slot: ${a.activeSlot})", style = MiuixTheme.textStyles.body2)
                            Text("Kernel: ${a.kernelVersion} • Android ${a.androidVersion}", style = MiuixTheme.textStyles.body2)
                            Text("Recommended: ${a.recommendedMethod}", style = MiuixTheme.textStyles.body2, color = sc.info)
                            Text("Root State: ${a.currentRootState}", style = MiuixTheme.textStyles.body2)
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Patched Boot / Init_Boot Flashing (Fastboot)",
                            style = MiuixTheme.textStyles.headline2,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurfaceContainer
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { stockPicker.launch(arrayOf("*/*")) },
                                enabled = !isBusy,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.Backup, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                                Spacer(Modifier.width(4.dp))
                                Text("Save Stock IMG", color = scheme.onSecondaryVariant)
                            }
                            Button(
                                onClick = { patchedPicker.launch(arrayOf("*/*")) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColorsPrimary(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Outlined.FlashOn, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onPrimary)
                                Spacer(Modifier.width(4.dp))
                                Text("Flash Patched", color = scheme.onPrimary)
                            }
                        }
                        if (hasBackup) {
                            Button(
                                onClick = { viewModel.unrootFromBackup() },
                                enabled = !isBusy,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                                Spacer(Modifier.width(6.dp))
                                Text("Unroot (Restore Stock Backup)", color = scheme.onSecondaryVariant)
                            }
                        }
                    }
                }
            }

            if (releases.isNotEmpty()) {
                item {
                    SmallTitle(text = "Official Root Managers (GitHub Releases)")
                }
                items(releases, key = { it.name }) { rel ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${rel.name} (${rel.tag})",
                                    style = MiuixTheme.textStyles.headline2,
                                    color = scheme.onSurfaceContainer
                                )
                                Text(
                                    rel.fileName,
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = scheme.onSurfaceVariantSummary
                                )
                            }
                            Button(
                                onClick = { viewModel.downloadRelease(rel) },
                                colors = ButtonDefaults.buttonColorsPrimary(),
                                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(15.dp), tint = scheme.onPrimary)
                                Spacer(Modifier.width(4.dp))
                                Text("Download", color = scheme.onPrimary, style = MiuixTheme.textStyles.footnote1)
                            }
                        }
                    }
                }
            }

            item {
                MiuixTerminalBox(
                    lines = logs.lines(),
                    minHeight = 110.dp,
                    maxHeight = 280.dp,
                    emptyPlaceholder = "Root analysis & flashing output appears here."
                )
            }
        }
    }
}
