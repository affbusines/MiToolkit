package dev.mitoolkit.app.ui.screens.firmware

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.domain.model.FirmwareEntry
import dev.mitoolkit.app.domain.model.FirmwareRegion
import dev.mitoolkit.app.domain.model.FirmwareType
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixBadge
import dev.mitoolkit.app.ui.components.MiuixEmptyStateCard
import dev.mitoolkit.app.ui.components.MiuixFilterPill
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
fun FirmwareFinderScreen(
    onBack: () -> Unit,
    onOpenDownloads: () -> Unit,
    viewModel: FirmwareFinderViewModel = hiltViewModel()
) {
    val query by viewModel.query.collectAsState()
    val suggestions by viewModel.suggestions.collectAsState()
    val selectedType by viewModel.selectedType.collectAsState()
    val selectedRegion by viewModel.selectedRegion.collectAsState()
    val results by viewModel.results.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val connectedCodename by viewModel.connectedCodename.collectAsState()
    val focusManager = LocalFocusManager.current
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Firmware Finder",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(onClick = onOpenDownloads) {
                        Icon(
                            imageVector = Icons.Outlined.Download,
                            contentDescription = "Download Manager",
                            tint = scheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = { viewModel.search(forceRefresh = true) },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Refresh,
                            contentDescription = "Refresh tracker",
                            tint = scheme.onSurface
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Spacer(Modifier.height(2.dp))
            TextField(
                value = query,
                onValueChange = { viewModel.onQueryChange(it) },
                label = "Device name, model, or codename",
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        viewModel.search(forceRefresh = false, dismissSuggestions = true)
                    }
                ),
                trailingIcon = {
                    Row(
                        modifier = Modifier.padding(end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { viewModel.clearQuery() }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Clear", tint = scheme.onSurfaceVariantSummary)
                            }
                        }
                        IconButton(onClick = {
                            focusManager.clearFocus()
                            viewModel.search(forceRefresh = false, dismissSuggestions = true)
                        }) {
                            Icon(Icons.Outlined.Search, contentDescription = "Search", tint = scheme.primary)
                        }
                    }
                }
            )

            if (suggestions.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth()) {
                        suggestions.take(6).forEachIndexed { idx, device ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        focusManager.clearFocus()
                                        viewModel.selectSuggestion(device)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    device.marketingName,
                                    style = MiuixTheme.textStyles.body1,
                                    color = scheme.onSurfaceContainer,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )
                                Text(
                                    device.codename,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = scheme.primary
                                )
                            }
                            if (idx < suggestions.take(6).lastIndex) {
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 14.dp))
                            }
                        }
                    }
                }
            }

            connectedCodename?.let { code ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Outlined.PhoneAndroid,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = sc.success
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Connected: $code",
                            style = MiuixTheme.textStyles.footnote1,
                            color = sc.success
                        )
                    }
                    TextButton(
                        text = "Search this device",
                        onClick = {
                            viewModel.onQueryChange(code)
                            viewModel.search(false)
                        },
                        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MiuixFilterPill(
                    label = "All Types",
                    selected = selectedType == null,
                    onClick = { viewModel.setTypeFilter(null) }
                )
                FirmwareType.entries.forEach { t ->
                    MiuixFilterPill(
                        label = t.label,
                        selected = selectedType == t,
                        onClick = { viewModel.setTypeFilter(t) }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FirmwareRegion.entries.forEach { region ->
                    MiuixFilterPill(
                        label = region.label,
                        selected = selectedRegion == region,
                        onClick = { viewModel.setRegionFilter(region) }
                    )
                }
            }

            statusMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MiuixTheme.textStyles.footnote1,
                    color = scheme.primary
                )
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
            } else if (results.isEmpty()) {
                MiuixEmptyStateCard(
                    icon = Icons.Outlined.Search,
                    title = "No Firmware Listed",
                    subtitle = "Search by phone name (e.g. POCO F5), model, or codename above."
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .overScrollVertical(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(results, key = { it.id }) { entry ->
                        FirmwareResultCard(
                            entry = entry,
                            onDownload = { viewModel.checkAndDownload(entry) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FirmwareResultCard(
    entry: FirmwareEntry,
    onDownload: () -> Unit
) {
    val colors = statusColors
    val scheme = MiuixTheme.colorScheme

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
                Column(Modifier.weight(1f)) {
                    Text(
                        text = entry.deviceName,
                        style = MiuixTheme.textStyles.headline2,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceContainer
                    )
                    Text(
                        text = entry.version,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = scheme.primary
                    )
                }
                MiuixBadge(
                    text = entry.type.label,
                    containerColor = scheme.primary.copy(alpha = 0.14f),
                    contentColor = scheme.primary
                )
            }

            if (entry.isRecommended) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.Verified,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Recommended for your device",
                        style = MiuixTheme.textStyles.footnote2,
                        color = colors.success,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Text(
                text = "Region: ${entry.regionLabel ?: entry.region.label} • Android ${entry.androidVersion} • ${entry.sizeLabel} • ${entry.releaseDate}",
                style = MiuixTheme.textStyles.footnote1,
                color = scheme.onSurfaceVariantSummary
            )
            Text(
                text = "Source: ${entry.sourceName}" + (entry.hash?.let { " • MD5: ${it.take(10)}…" } ?: ""),
                style = MiuixTheme.textStyles.footnote2,
                color = scheme.onSurfaceVariantSummary
            )

            Spacer(Modifier.height(2.dp))
            Button(
                onClick = onDownload,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onPrimary)
                Spacer(Modifier.width(6.dp))
                Text("Download", color = scheme.onPrimary)
            }
        }
    }
}
