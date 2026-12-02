package dev.mitoolkit.app.ui.screens.extract

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.data.extract.PartitionExtractStatus
import dev.mitoolkit.app.data.extract.PayloadPartitionProgress
import dev.mitoolkit.app.data.local.db.DownloadStatus
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixFilterPill
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.io.File

@Composable
fun ExtractToolsScreen(
    onBack: () -> Unit,
    viewModel: ExtractToolsViewModel = hiltViewModel()
) {
    val downloads by viewModel.downloadedFiles.collectAsState()
    val saveDest by viewModel.saveDestination.collectAsState()
    val appExtractBytes by viewModel.appExtractBytes.collectAsState()
    val pendingSource by viewModel.pendingSource.collectAsState()
    val selectedIds by viewModel.selectedEntryIds.collectAsState()
    val entryFilter by viewModel.entryFilter.collectAsState()

    val isRunning by viewModel.isRunning.collectAsState()
    val progressText by viewModel.progressText.collectAsState()
    val progressFraction by viewModel.progressFraction.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val freeSpaceWarning by viewModel.freeSpaceWarning.collectAsState()
    val extractedFiles by viewModel.extractedFiles.collectAsState()
    val currentDir by viewModel.currentOutputDir.collectAsState()
    val partitionProgress by viewModel.partitionProgress.collectAsState()

    val scheme = MiuixTheme.colorScheme
    val sc = statusColors

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.inspectUri(it) }
    }

    val saveFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        uri?.let { viewModel.setCustomSaveFolder(it) }
    }

    val completedDownloads = downloads.filter { it.statusEnum == DownloadStatus.COMPLETED }
    val saveDestLabel = when (val d = saveDest) {
        is SaveDestination.DirectFolder -> d.displayLabel
        is SaveDestination.SafFolder -> d.displayLabel
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Extract Tools",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshStorageAndFiles() },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(MiuixIcons.Useful.Refresh, contentDescription = "Refresh", tint = scheme.onSurface)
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
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Supported Formats (Zero-Copy)",
                            style = MiuixTheme.textStyles.headline2,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurfaceContainer
                        )
                        Text(
                            text = "Pick any .zip, .tgz, payload.bin, or .img — select only the exact .img files you want (e.g. boot.img, recovery.img, init_boot.img) and save directly to your chosen folder.",
                            style = MiuixTheme.textStyles.body2,
                            color = scheme.onSurfaceVariantSummary
                        )

                        Button(
                            onClick = { filePicker.launch(arrayOf("*/*")) },
                            enabled = !isRunning,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                            Text("Pick File from Storage", color = scheme.onPrimary)
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = scheme.surface,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "Save To Folder",
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = scheme.primary
                                    )
                                    Text(
                                        text = saveDestLabel,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = scheme.onSurface
                                    )
                                }
                                Button(
                                    onClick = { saveFolderPicker.launch(null) },
                                    enabled = !isRunning,
                                    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Outlined.CreateNewFolder, null, modifier = Modifier.size(15.dp), tint = scheme.onSecondaryVariant)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Change", color = scheme.onSecondaryVariant, style = MiuixTheme.textStyles.footnote1)
                                }
                            }
                        }

                        if (appExtractBytes > 0L) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "App Extract/Cache: ${formatSize(appExtractBytes)}",
                                    style = MiuixTheme.textStyles.footnote1,
                                    color = sc.warning
                                )
                                TextButton(
                                    text = "Free Up Space",
                                    onClick = { viewModel.clearAppExtractData() },
                                    enabled = !isRunning,
                                    colors = ButtonDefaults.textButtonColors(
                                        color = scheme.errorContainer,
                                        textColor = sc.danger
                                    ),
                                    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }

            statusMessage?.let { msg ->
                item {
                    val isErr = msg.startsWith("Error:")
                    val isDone = msg.startsWith("Completed") || msg.startsWith("Saved") || msg.startsWith("Cleared")
                    val msgColor = when {
                        isErr -> sc.danger
                        isDone -> sc.success
                        else -> scheme.primary
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = msgColor.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg,
                            style = MiuixTheme.textStyles.body2,
                            color = msgColor,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            freeSpaceWarning?.let { warn ->
                item {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = sc.warning.copy(alpha = 0.15f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Warning, contentDescription = null, tint = sc.warning)
                            Spacer(Modifier.width(8.dp))
                            Text(warn, style = MiuixTheme.textStyles.body2, color = sc.warning)
                        }
                    }
                }
            }

            if (isRunning) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(progressText ?: "Working...", style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceContainer)
                            LinearProgressIndicator(
                                progress = progressFraction,
                                modifier = Modifier.fillMaxWidth()
                            )
                            TextButton(
                                text = "Cancel",
                                onClick = { viewModel.cancelExtraction() },
                                modifier = Modifier.align(Alignment.End),
                                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
            }

            if (partitionProgress.isNotEmpty()) {
                val doneCount = partitionProgress.count { it.status == PartitionExtractStatus.COMPLETED }
                val orderedPartitions = partitionProgress.sortedWith(
                    compareBy<PayloadPartitionProgress> {
                        when (it.status) {
                            PartitionExtractStatus.EXTRACTING -> 0
                            PartitionExtractStatus.FAILED -> 1
                            PartitionExtractStatus.PENDING -> 2
                            PartitionExtractStatus.COMPLETED -> 3
                        }
                    }.thenBy { it.index }
                )

                item {
                    SmallTitle(text = "Payload Images ($doneCount/${partitionProgress.size} Done)")
                }

                items(orderedPartitions, key = { "part_${it.index}_${it.name}" }) { part ->
                    val partFraction = when {
                        part.status == PartitionExtractStatus.COMPLETED -> 1f
                        part.totalBytes <= 0L -> 0f
                        else -> (part.writtenBytes.toFloat() / part.totalBytes).coerceIn(0f, 1f)
                    }
                    val statusColor = when (part.status) {
                        PartitionExtractStatus.COMPLETED -> sc.success
                        PartitionExtractStatus.FAILED -> sc.danger
                        PartitionExtractStatus.EXTRACTING -> scheme.primary
                        PartitionExtractStatus.PENDING -> scheme.onSurfaceVariantSummary
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${part.name}.img",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.onSurfaceContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${part.percent}%",
                                    style = MiuixTheme.textStyles.footnote1,
                                    fontWeight = FontWeight.Bold,
                                    color = statusColor
                                )
                            }
                            LinearProgressIndicator(
                                progress = partFraction,
                                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                                    foregroundColor = statusColor
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = when (part.status) {
                                        PartitionExtractStatus.EXTRACTING -> "Extracting..."
                                        PartitionExtractStatus.COMPLETED -> "Done"
                                        PartitionExtractStatus.FAILED -> "Failed"
                                        PartitionExtractStatus.PENDING -> "Waiting"
                                    },
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = statusColor
                                )
                                Text(
                                    text = "${formatSize(part.writtenBytes)} / ${formatSize(part.totalBytes)}",
                                    style = MiuixTheme.textStyles.footnote2,
                                    color = scheme.onSurfaceVariantSummary
                                )
                            }
                        }
                    }
                }
            }

            pendingSource?.let { src ->
                if (!isRunning) {
                    val isSingleRadio = src is PendingExtractSource.TgzSource
                    val filteredEntries = src.entries.filter {
                        entryFilter.isBlank() || it.displayName.contains(entryFilter.trim(), ignoreCase = true)
                    }
                    val totalSelBytes = if (isSingleRadio) src.sizeBytes else {
                        src.entries.filter { selectedIds.contains(it.id) }.sumOf { it.sizeBytes }
                    }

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
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = "Select Images / Files to Extract",
                                            style = MiuixTheme.textStyles.headline2,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.primary
                                        )
                                        Text(
                                            text = "${src.title} (${src.entries.size} items)",
                                            style = MiuixTheme.textStyles.footnote1,
                                            color = scheme.onSurfaceVariantSummary
                                        )
                                    }
                                    IconButton(onClick = { viewModel.dismissPendingSource() }) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Close picker", tint = scheme.onSurfaceVariantSummary)
                                    }
                                }

                                if (!isSingleRadio) {
                                    TextField(
                                        value = entryFilter,
                                        onValueChange = { viewModel.onEntryFilterChange(it) },
                                        label = "Filter (e.g. boot, recovery, init_boot)",
                                        singleLine = true,
                                        leadingIcon = {
                                            Icon(
                                                Icons.Outlined.Search,
                                                null,
                                                modifier = Modifier.padding(start = 12.dp).size(18.dp),
                                                tint = scheme.onSurfaceVariantSummary
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    )

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        MiuixFilterPill(
                                            label = if (src.isPayload) "Essential (boot/recovery/...)" else "Images Only",
                                            selected = false,
                                            onClick = { viewModel.selectEssentialPreset() }
                                        )
                                        MiuixFilterPill(
                                            label = "Select All (${src.entries.size})",
                                            selected = selectedIds.size == src.entries.size,
                                            onClick = { viewModel.selectAllEntries() }
                                        )
                                        MiuixFilterPill(
                                            label = "Clear",
                                            selected = false,
                                            onClick = { viewModel.clearSelectedEntries() }
                                        )
                                    }
                                }

                                Button(
                                    onClick = { viewModel.startSelectedExtraction() },
                                    enabled = selectedIds.isNotEmpty(),
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = if (isSingleRadio) "Extract to $saveDestLabel"
                                        else "Extract ${selectedIds.size} Selected (${formatSize(totalSelBytes)})",
                                        color = scheme.onPrimary
                                    )
                                }
                            }
                        }
                    }

                    items(filteredEntries, key = { "pick_${it.id}" }) { entry ->
                        val checked = selectedIds.contains(entry.id)
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.toggleEntrySelection(entry.id) },
                            colors = if (checked) {
                                CardDefaults.defaultColors(color = scheme.tertiaryContainer)
                            } else {
                                CardDefaults.defaultColors()
                            },
                            insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { viewModel.toggleEntrySelection(entry.id) }
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = entry.displayName,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = scheme.onSurfaceContainer
                                    )
                                    Text(
                                        text = formatSize(entry.sizeBytes),
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = scheme.onSurfaceVariantSummary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (completedDownloads.isNotEmpty() && pendingSource == null) {
                item {
                    SmallTitle(text = "From Download Manager")
                }
                items(completedDownloads, key = { it.id }) { dl ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        insideMargin = PaddingValues(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.FolderZip, contentDescription = null, tint = scheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = dl.fileName,
                                style = MiuixTheme.textStyles.body1,
                                color = scheme.onSurfaceContainer,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { viewModel.inspectLocalFile(File(dl.localPath)) },
                                enabled = !isRunning
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = "Inspect & Extract", tint = scheme.primary)
                            }
                        }
                    }
                }
            }

            if (pendingSource == null) {
                item {
                    SmallTitle(text = "Extracted Files (${currentDir?.name ?: "MiToolkit_Extracted"})")
                }

                if (extractedFiles.isEmpty()) {
                    item {
                        Text(
                            text = "No extracted files yet.",
                            style = MiuixTheme.textStyles.body2,
                            color = scheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }
                } else {
                    items(extractedFiles, key = { it.file.absolutePath }) { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            insideMargin = PaddingValues(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = scheme.onSurfaceContainer
                                    )
                                    Text(
                                        text = "${item.detectedType} • ${formatSize(item.sizeBytes)}",
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = scheme.onSurfaceVariantSummary
                                    )
                                }
                                Row {
                                    if (item.detectedType == "OTA Payload" || item.detectedType == "Sparse IMG" ||
                                        item.name.lowercase().contains("super")
                                    ) {
                                        IconButton(
                                            onClick = { viewModel.inspectLocalFile(item.file) },
                                            enabled = !isRunning
                                        ) {
                                            Icon(Icons.Outlined.PlayArrow, contentDescription = "Inspect / Extract", tint = scheme.primary)
                                        }
                                    }
                                    IconButton(
                                        onClick = { viewModel.exportFileToSaveFolder(item) },
                                        enabled = !isRunning
                                    ) {
                                        Icon(Icons.Outlined.DriveFileMove, contentDescription = "Save to chosen folder", tint = scheme.onSurfaceContainer)
                                    }
                                    IconButton(
                                        onClick = { viewModel.deleteExtractedFile(item) },
                                        enabled = !isRunning
                                    ) {
                                        Icon(MiuixIcons.Useful.Delete, contentDescription = "Delete", tint = sc.danger)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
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
