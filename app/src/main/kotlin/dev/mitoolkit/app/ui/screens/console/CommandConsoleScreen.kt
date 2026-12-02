package dev.mitoolkit.app.ui.screens.console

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixFilterPill
import dev.mitoolkit.app.ui.components.MiuixSegmentedControl
import dev.mitoolkit.app.ui.components.MiuixTerminalBox
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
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
import top.yukonga.miuix.kmp.icon.icons.useful.Copy
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun CommandConsoleScreen(
    onBack: () -> Unit,
    viewModel: CommandConsoleViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val protocol by viewModel.protocol.collectAsState()
    val history by viewModel.history.collectAsState()
    val favorites by viewModel.favorites.collectAsState()
    val outputLog by viewModel.outputLog.collectAsState()
    val isRunning by viewModel.isRunning.collectAsState()
    val pendingDangerous by viewModel.pendingDangerousCommand.collectAsState()

    val clipboard = LocalClipboardManager.current
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors
    var commandText by remember { mutableStateOf("") }

    val showDangerousDialog = remember { mutableStateOf(false) }
    LaunchedEffect(pendingDangerous) {
        showDangerousDialog.value = pendingDangerous != null
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Command Console",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(
                        onClick = { clipboard.setText(AnnotatedString(outputLog)) },
                        enabled = outputLog.isNotBlank()
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Copy,
                            contentDescription = "Copy output",
                            tint = scheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = { viewModel.clearOutput() },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Delete,
                            contentDescription = "Clear output",
                            tint = scheme.onSurface
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        SuperDialog(
            show = showDangerousDialog,
            title = "Confirm Dangerous Command",
            summary = "This command can erase partitions, wipe data, or change bootloader lock state:\n\n${pendingDangerous ?: ""}\n\nAre you sure you want to execute it?",
            onDismissRequest = {
                showDangerousDialog.value = false
                viewModel.dismissDangerousCommand()
            }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TextButton(
                    text = "Cancel",
                    onClick = {
                        showDangerousDialog.value = false
                        viewModel.dismissDangerousCommand()
                    },
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    text = "Execute",
                    onClick = {
                        showDangerousDialog.value = false
                        viewModel.confirmDangerousCommand()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        color = sc.danger,
                        textColor = Color.White
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ConnectionStatusChip(state = connectionState)

            val protocols = ConsoleProtocol.entries
            MiuixSegmentedControl(
                options = protocols.map { it.label },
                selectedIndex = protocols.indexOf(protocol).coerceAtLeast(0),
                onSelected = { idx ->
                    protocols.getOrNull(idx)?.let { viewModel.setProtocol(it) }
                }
            )

            Text(
                text = "Favorites & Quick Commands",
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
                favorites.forEach { fav ->
                    MiuixFilterPill(
                        label = fav,
                        selected = commandText == fav,
                        onClick = {
                            commandText = fav
                            viewModel.submitCommand(fav)
                        }
                    )
                }
            }

            if (history.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Recent:",
                        style = MiuixTheme.textStyles.footnote2,
                        color = scheme.onSurfaceVariantSummary
                    )
                    history.take(6).forEach { item ->
                        MiuixFilterPill(
                            label = item,
                            selected = false,
                            onClick = { commandText = item }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextField(
                    value = commandText,
                    onValueChange = { commandText = it },
                    label = if (protocol == ConsoleProtocol.ADB) "ADB shell command" else "Fastboot command",
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = { viewModel.toggleFavorite(commandText) },
                    enabled = commandText.isNotBlank()
                ) {
                    val isFav = favorites.contains(commandText.trim())
                    Icon(
                        imageVector = if (isFav) Icons.Outlined.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = "Toggle favorite",
                        tint = if (isFav) scheme.primary else scheme.onSurfaceVariantSummary
                    )
                }
                Button(
                    onClick = { viewModel.submitCommand(commandText) },
                    enabled = !isRunning && commandText.isNotBlank(),
                    colors = ButtonDefaults.buttonColorsPrimary(),
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 14.dp)
                ) {
                    if (isRunning) {
                        InfiniteProgressIndicator(size = 16.dp, color = scheme.onPrimary)
                    } else {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = "Run", tint = scheme.onPrimary)
                    }
                }
            }

            Spacer(Modifier.height(2.dp))

            MiuixTerminalBox(
                lines = outputLog.lines(),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                minHeight = 140.dp,
                maxHeight = 900.dp,
                emptyPlaceholder = "Run an ADB or Fastboot command above..."
            )
        }
    }
}
