package dev.mitoolkit.app.ui.screens.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.RestoreFromTrash
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBadge
import dev.mitoolkit.app.ui.navigation.Screen
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Settings
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical

data class FeatureCard(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val route: String,
    val available: Boolean = false
)

@Composable
fun HomeScreen(
    navController: NavController,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()

    val features = remember {
        listOf(
        FeatureCard(
            title = "Device Dashboard",
            description = "View device info, specs and connection status",
            icon = Icons.Outlined.PhoneAndroid,
            route = Screen.DeviceDashboard.route,
            available = true
        ),
        FeatureCard(
            title = "Command Console",
            description = "Run ADB and Fastboot commands directly",
            icon = Icons.Outlined.Terminal,
            route = Screen.CommandConsole.route,
            available = true
        ),
        FeatureCard(
            title = "Firmware Finder",
            description = "Find the right ROM for your device",
            icon = Icons.Outlined.Search,
            route = Screen.FirmwareFinder.route,
            available = true
        ),
        FeatureCard(
            title = "Download Manager",
            description = "Manage ROM downloads with pause & resume",
            icon = Icons.Outlined.Download,
            route = Screen.DownloadManager.route,
            available = true
        ),
        FeatureCard(
            title = "Extract Tools",
            description = "Extract ZIP, payload.bin and sparse images",
            icon = Icons.Outlined.FolderZip,
            route = Screen.ExtractTools.route,
            available = true
        ),
        FeatureCard(
            title = "Bloatware Remover",
            description = "Remove or disable pre-installed apps safely",
            icon = Icons.Outlined.CleaningServices,
            route = Screen.BloatwareRemover.route,
            available = true
        ),
        FeatureCard(
            title = "HyperOS Dialer",
            description = "Install HyperOS dialer on compatible devices",
            icon = Icons.Outlined.Phone,
            route = Screen.DialerInstaller.route,
            available = true
        ),
        FeatureCard(
            title = "ROM Flasher",
            description = "Flash Stock & Hybrid Xiaomi ROMs via Fastboot",
            icon = Icons.Outlined.FlashOn,
            route = Screen.FastbootFlash.route,
            available = true
        ),
        FeatureCard(
            title = "Recovery Flash",
            description = "Sideload or flash via custom recovery",
            icon = Icons.Outlined.RestoreFromTrash,
            route = Screen.RecoveryFlash.route,
            available = true
        ),
        FeatureCard(
            title = "Root / Unroot",
            description = "Guided Magisk / KernelSU rooting and unrooting",
            icon = Icons.Outlined.AdminPanelSettings,
            route = Screen.RootManager.route,
            available = true
        ),
            FeatureCard(
                title = "Bootloader Unlock",
                description = "Walk through the Xiaomi unlock process",
                icon = Icons.Outlined.LockOpen,
                route = Screen.BootloaderUnlock.route,
                available = true
            )
        )
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "MiToolkit",
                actions = {
                    IconButton(onClick = { navController.navigate(Screen.LogViewer.route) }) {
                        Icon(
                            imageVector = Icons.Outlined.Article,
                            contentDescription = "Logs",
                            tint = MiuixTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = { navController.navigate(Screen.Settings.route) },
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Settings,
                            contentDescription = "Settings",
                            tint = MiuixTheme.colorScheme.onSurface
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .overScrollVertical(),
            contentPadding = PaddingValues(
                start = 12.dp,
                end = 12.dp,
                top = innerPadding.calculateTopPadding() + 8.dp,
                bottom = innerPadding.calculateBottomPadding() + 16.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "header", span = { GridItemSpan(2) }) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Xiaomi Service Station",
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                    )
                    ConnectionStatusChip(
                        state = connectionState,
                        onClick = { navController.navigate(Screen.DeviceDashboard.route) }
                    )
                }
            }
            items(features, key = { it.route }) { feature ->
                FeatureCardItem(
                    feature = feature,
                    onClick = { navController.navigate(feature.route) }
                )
            }
        }
    }
}

@Composable
private fun FeatureCardItem(
    feature: FeatureCard,
    onClick: () -> Unit
) {
    val scheme = MiuixTheme.colorScheme
    Card(
        onClick = onClick,
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        insideMargin = PaddingValues(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 126.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(scheme.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = feature.icon,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            Column {
                Text(
                    text = feature.title,
                    style = MiuixTheme.textStyles.headline2,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurfaceContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = feature.description,
                    style = MiuixTheme.textStyles.footnote1,
                    color = scheme.onSurfaceVariantSummary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!feature.available) {
                    Spacer(Modifier.height(6.dp))
                    MiuixBadge(
                        text = "Coming Soon",
                        containerColor = scheme.secondary.copy(alpha = 0.16f),
                        contentColor = scheme.onSurfaceSecondary
                    )
                }
            }
        }
    }
}
