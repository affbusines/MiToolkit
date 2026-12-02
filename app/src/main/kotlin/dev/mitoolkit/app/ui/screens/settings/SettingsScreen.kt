package dev.mitoolkit.app.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.AppMode
import dev.mitoolkit.app.BuildConfig
import dev.mitoolkit.app.ThemeMode
import dev.mitoolkit.app.ui.components.MiuixBackButton
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val themeMode by viewModel.themeMode.collectAsState()
    val appMode by viewModel.appMode.collectAsState()
    val isMonet by viewModel.isMonetEnabled.collectAsState()

    val themeEntries = ThemeMode.entries
    val themeLabels = themeEntries.map { it.label() }

    val appModes = AppMode.entries
    val appModeLabels = appModes.map {
        when (it) {
            AppMode.BEGINNER -> "Beginner (safe)"
            AppMode.ADVANCED -> "Advanced"
        }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Settings",
                navigationIcon = { MiuixBackButton(onClick = onBack) }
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
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                SmallTitle(text = "Appearance")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperDropdown(
                        items = themeLabels,
                        selectedIndex = themeEntries.indexOf(themeMode).coerceAtLeast(0),
                        title = "Theme",
                        summary = themeMode.label(),
                        onSelectedIndexChange = { idx ->
                            themeEntries.getOrNull(idx)?.let { viewModel.setThemeMode(it) }
                        }
                    )
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        SuperSwitch(
                            checked = isMonet,
                            onCheckedChange = { viewModel.setMonet(it) },
                            title = "Monet color",
                            summary = "Wallpaper-based HyperOS accent color"
                        )
                    }
                }
            }

            item {
                SmallTitle(text = "Mode")
                Card(modifier = Modifier.fillMaxWidth()) {
                    SuperDropdown(
                        items = appModeLabels,
                        selectedIndex = appModes.indexOf(appMode).coerceAtLeast(0),
                        title = "App Mode",
                        summary = if (appMode == AppMode.ADVANCED)
                            "Advanced — raw commands, manual partition control"
                        else
                            "Beginner — guided steps, safe defaults",
                        onSelectedIndexChange = { idx ->
                            appModes.getOrNull(idx)?.let { viewModel.setAppMode(it) }
                        }
                    )
                }
            }

            item {
                SmallTitle(text = "About")
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AboutRow("Version", BuildConfig.VERSION_NAME)
                        HorizontalDivider()
                        AboutRow("Package", "dev.mitoolkit.app")
                        HorizontalDivider()
                        AboutRow("Design System", "Miuix HyperOS")
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurfaceContainer
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
    }
}

private fun ThemeMode.label() = when (this) {
    ThemeMode.LIGHT -> "Light"
    ThemeMode.DARK -> "Dark"
    ThemeMode.AMOLED -> "AMOLED Dark"
    ThemeMode.SYSTEM -> "Follow System"
}
