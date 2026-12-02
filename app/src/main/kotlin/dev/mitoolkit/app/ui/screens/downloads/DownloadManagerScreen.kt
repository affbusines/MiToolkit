package dev.mitoolkit.app.ui.screens.downloads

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.data.local.db.DownloadEntity
import dev.mitoolkit.app.data.local.db.DownloadStatus
import dev.mitoolkit.app.data.local.db.HashCheckResult
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Copy
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.icon.icons.useful.Edit
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun DownloadManagerScreen(
    onBack: () -> Unit,
    onOpenBrowser: () -> Unit,
    viewModel: DownloadManagerViewModel = hiltViewModel()
) {
    val downloads by viewModel.downloads.collectAsState()
    val speeds by viewModel.speeds.collectAsState()
    val toastMessage by viewModel.toastMessage.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val scheme = MiuixTheme.colorScheme

    val showAddDialog = remember { mutableStateOf(false) }
    var swapLinkTarget by remember { mutableStateOf<DownloadEntity?>(null) }
    val showSwapDialog = remember { mutableStateOf(false) }
    LaunchedEffect(swapLinkTarget) { showSwapDialog.value = swapLinkTarget != null }

    var renameTarget by remember { mutableStateOf<DownloadEntity?>(null) }
    val showRenameDialog = remember { mutableStateOf(false) }
    LaunchedEffect(renameTarget) { showRenameDialog.value = renameTarget != null }

    LaunchedEffect(toastMessage) {
        toastMessage?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            SmallTopAppBar(
                title = "Download Manager",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(onClick = onOpenBrowser) {
                        Icon(Icons.Outlined.Language, contentDescription = "In-app download browser", tint = scheme.onSurface)
                    }
                    IconButton(
                        onClick = { showAddDialog.value = true },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = "Add URL", tint = scheme.onSurface)
                    }
                }
            )
        }
    ) { innerPadding ->
        var addUrlInput by remember { mutableStateOf("") }
        var addNameInput by remember { mutableStateOf("") }
        SuperDialog(
            show = showAddDialog,
            title = "Add Direct Download",
            onDismissRequest = { showAddDialog.value = false }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                TextField(
                    value = addUrlInput,
                    onValueChange = { addUrlInput = it },
                    label = "Download URL (https://...)",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextField(
                    value = addNameInput,
                    onValueChange = { addNameInput = it },
                    label = "File name (optional)",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TextButton(
                        text = "Cancel",
                        onClick = { showAddDialog.value = false },
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        text = "Start",
                        onClick = {
                            viewModel.addUrlDownload(addUrlInput, addNameInput)
                            addUrlInput = ""
                            addNameInput = ""
                            showAddDialog.value = false
                        },
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        swapLinkTarget?.let { target ->
            var newUrl by remember(target.id) { mutableStateOf(target.url) }
            SuperDialog(
                show = showSwapDialog,
                title = "Update Expired Link",
                summary = "Partial file (${formatBytes(target.downloadedBytes)}) will be kept and resumed from the new URL.",
                onDismissRequest = {
                    showSwapDialog.value = false
                    swapLinkTarget = null
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextField(
                        value = newUrl,
                        onValueChange = { newUrl = it },
                        label = "New URL",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = "Cancel",
                            onClick = {
                                showSwapDialog.value = false
                                swapLinkTarget = null
                            },
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            text = "Update & Resume",
                            onClick = {
                                viewModel.updateExpiredLink(target.id, newUrl)
                                showSwapDialog.value = false
                                swapLinkTarget = null
                            },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        renameTarget?.let { target ->
            var newName by remember(target.id) { mutableStateOf(target.fileName) }
            SuperDialog(
                show = showRenameDialog,
                title = "Rename File",
                onDismissRequest = {
                    showRenameDialog.value = false
                    renameTarget = null
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = "New file name",
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        TextButton(
                            text = "Cancel",
                            onClick = {
                                showRenameDialog.value = false
                                renameTarget = null
                            },
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            text = "Rename",
                            onClick = {
                                viewModel.rename(target.id, newName)
                                showRenameDialog.value = false
                                renameTarget = null
                            },
                            colors = ButtonDefaults.textButtonColorsPrimary(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        if (downloads.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    "No downloads yet",
                    style = MiuixTheme.textStyles.title4,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Search a ROM in Firmware Finder, paste a direct URL, or open the in-app download browser.",
                    style = MiuixTheme.textStyles.body2,
                    color = scheme.onSurfaceVariantSummary
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showAddDialog.value = true }) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onSecondaryVariant)
                        Spacer(Modifier.width(4.dp))
                        Text("Paste URL", color = scheme.onSecondaryVariant)
                    }
                    Button(
                        onClick = onOpenBrowser,
                        colors = ButtonDefaults.buttonColorsPrimary()
                    ) {
                        Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onPrimary)
                        Spacer(Modifier.width(4.dp))
                        Text("Open Browser", color = scheme.onPrimary)
                    }
                }
            }
        } else {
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
                items(downloads, key = { it.id }) { item ->
                    DownloadItemCard(
                        entity = item,
                        speedBps = speeds[item.id] ?: 0L,
                        onPause = { viewModel.pause(item.id) },
                        onResume = { viewModel.resume(item.id) },
                        onCancel = { viewModel.cancel(item.id) },
                        onVerify = { viewModel.verifyHash(item) },
                        onCopyLink = { clipboard.setText(AnnotatedString(item.url)) },
                        onSwapLink = { swapLinkTarget = item },
                        onRename = { renameTarget = item },
                        onDelete = { viewModel.delete(item.id, deleteFile = true) }
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadItemCard(
    entity: DownloadEntity,
    speedBps: Long,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onVerify: () -> Unit,
    onCopyLink: () -> Unit,
    onSwapLink: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val st = entity.statusEnum

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = entity.fileName,
                style = MiuixTheme.textStyles.headline2,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurfaceContainer
            )

            val pct = (entity.progressFraction * 100).toInt()
            val speedStr = if (st == DownloadStatus.DOWNLOADING && speedBps > 0) {
                val etaSec = if (entity.totalBytes > entity.downloadedBytes) {
                    (entity.totalBytes - entity.downloadedBytes) / speedBps
                } else 0L
                " • ${formatBytes(speedBps)}/s • ETA ${formatDuration(etaSec)}"
            } else ""

            Text(
                text = "${st.name} • ${formatBytes(entity.downloadedBytes)} / ${formatBytes(entity.totalBytes)} ($pct%)$speedStr",
                style = MiuixTheme.textStyles.footnote1,
                color = scheme.onSurfaceVariantSummary
            )

            if (st == DownloadStatus.DOWNLOADING || st == DownloadStatus.PAUSED || st == DownloadStatus.QUEUED) {
                LinearProgressIndicator(
                    progress = entity.progressFraction,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            entity.errorMessage?.let { err ->
                Text(err, style = MiuixTheme.textStyles.footnote1, color = colors.danger)
            }

            if (st == DownloadStatus.COMPLETED) {
                val hColor = when (entity.hashResultEnum) {
                    HashCheckResult.VERIFIED, HashCheckResult.SIZE_ONLY -> colors.success
                    HashCheckResult.MISMATCH, HashCheckResult.FAILED -> colors.danger
                    HashCheckResult.PENDING -> scheme.onSurfaceVariantSummary
                }
                Text(
                    text = "Integrity: ${entity.hashResultEnum.label}",
                    style = MiuixTheme.textStyles.footnote2,
                    color = hColor
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row {
                    if (st == DownloadStatus.QUEUED) {
                        IconButton(onClick = onResume) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = "Start now", tint = scheme.primary)
                        }
                        IconButton(onClick = onPause) {
                            Icon(Icons.Outlined.Pause, contentDescription = "Pause", tint = scheme.onSurfaceContainer)
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel", tint = scheme.onSurfaceVariantSummary)
                        }
                    } else if (st == DownloadStatus.DOWNLOADING) {
                        IconButton(onClick = onPause) {
                            Icon(Icons.Outlined.Pause, contentDescription = "Pause", tint = scheme.primary)
                        }
                        IconButton(onClick = onCancel) {
                            Icon(Icons.Outlined.Close, contentDescription = "Cancel", tint = scheme.onSurfaceVariantSummary)
                        }
                    } else if (st == DownloadStatus.PAUSED || st == DownloadStatus.FAILED || st == DownloadStatus.CANCELLED) {
                        IconButton(onClick = onResume) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = "Resume", tint = scheme.primary)
                        }
                        IconButton(onClick = onSwapLink) {
                            Icon(Icons.Outlined.Link, contentDescription = "Update link", tint = scheme.onSurfaceContainer)
                        }
                    } else if (st == DownloadStatus.COMPLETED) {
                        TextButton(
                            text = "Verify",
                            onClick = onVerify,
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }

                Row {
                    IconButton(onClick = onCopyLink) {
                        Icon(MiuixIcons.Useful.Copy, contentDescription = "Copy link", tint = scheme.onSurfaceVariantSummary)
                    }
                    IconButton(onClick = onRename) {
                        Icon(MiuixIcons.Useful.Edit, contentDescription = "Rename", tint = scheme.onSurfaceVariantSummary)
                    }
                    IconButton(onClick = onDelete) {
                        Icon(MiuixIcons.Useful.Delete, contentDescription = "Delete", tint = colors.danger)
                    }
                }
            }
        }
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> "%.2f GB".format(gb)
        mb >= 1.0 -> "%.1f MB".format(mb)
        kb >= 1.0 -> "%.0f KB".format(kb)
        else -> "$bytes B"
    }
}

private fun formatDuration(sec: Long): String {
    if (sec <= 0) return "-"
    val m = sec / 60
    val s = sec % 60
    val h = m / 60
    return when {
        h > 0 -> "${h}h ${m % 60}m"
        m > 0 -> "${m}m ${s}s"
        else -> "${s}s"
    }
}
