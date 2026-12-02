package dev.mitoolkit.app.ui.screens.logs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Delete
import top.yukonga.miuix.kmp.icon.icons.useful.Share
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class LogLine(
    val time: String,
    val level: LogLevel,
    val tag: String,
    val message: String
)

enum class LogLevel { VERBOSE, INFO, WARN, ERROR }

@Composable
fun LogViewerScreen(onBack: () -> Unit) {
    val sampleLogs = remember {
        listOf(
            LogLine(time(), LogLevel.INFO, "MiToolkit", "App started — MiToolkit v0.0.1"),
            LogLine(time(), LogLevel.INFO, "Storage", "App folders initialised"),
            LogLine(time(), LogLevel.VERBOSE, "Theme", "Theme loaded: SYSTEM"),
            LogLine(time(), LogLevel.INFO, "Prefs", "Mode: ADVANCED"),
            LogLine(time(), LogLevel.WARN, "USB", "No USB device detected"),
        )
    }

    val listState = rememberLazyListState()

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Live Logs",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(onClick = { /* TODO: share log file */ }) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Share,
                            contentDescription = "Export",
                            tint = MiuixTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = { /* TODO: clear logs */ },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Delete,
                            contentDescription = "Clear",
                            tint = MiuixTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical(),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(sampleLogs) { line ->
                LogLineRow(line)
            }
        }
    }
}

@Composable
private fun LogLineRow(line: LogLine) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme
    val levelColor = when (line.level) {
        LogLevel.VERBOSE -> scheme.onSurfaceVariantSummary
        LogLevel.INFO -> scheme.onSurfaceContainer
        LogLevel.WARN -> colors.warning
        LogLevel.ERROR -> colors.danger
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "${line.time} ${line.level.name[0]}/${line.tag}: ${line.message}",
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = if (line.level == LogLevel.ERROR) FontWeight.Bold else FontWeight.Normal,
                color = levelColor
            )
        }
    }
}

private fun time(): String =
    LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
