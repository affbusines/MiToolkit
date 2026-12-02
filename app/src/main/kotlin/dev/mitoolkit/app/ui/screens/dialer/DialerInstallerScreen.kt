package dev.mitoolkit.app.ui.screens.dialer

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Phone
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
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun DialerInstallerScreen(
    onBack: () -> Unit,
    viewModel: DialerInstallerViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val compatStatus by viewModel.compatStatus.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val scheme = MiuixTheme.colorScheme
    val sc = statusColors

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.installPackageUri(it) }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "HyperOS Dialer Installer",
                navigationIcon = { MiuixBackButton(onClick = onBack) },
                actions = {
                    IconButton(
                        onClick = { viewModel.checkCompatibility() },
                        enabled = !isBusy,
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Icon(
                            imageVector = MiuixIcons.Useful.Refresh,
                            contentDescription = "Check compatibility",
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
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                ConnectionStatusChip(state = connectionState)
                TextButton(
                    text = "Pre-Check",
                    onClick = { viewModel.checkCompatibility() },
                    enabled = !isBusy,
                    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                )
            }

            compatStatus?.let { st ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    insideMargin = PaddingValues(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Phone, contentDescription = null, tint = scheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Compatibility Status",
                                style = MiuixTheme.textStyles.headline2,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurfaceContainer
                            )
                        }
                        Text(st.summary, style = MiuixTheme.textStyles.body2, color = scheme.onSurfaceContainer)
                        Text(
                            text = "Google Dialer installed: ${if (st.hasGoogleDialer) "Yes" else "No"}",
                            style = MiuixTheme.textStyles.footnote1,
                            color = scheme.onSurfaceVariantSummary
                        )
                    }
                }
            }

            Button(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !isBusy,
                colors = ButtonDefaults.buttonColorsPrimary(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isBusy) {
                    InfiniteProgressIndicator(size = 18.dp, color = scheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Working...", color = scheme.onPrimary)
                } else {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Select HyperOS Dialer ZIP / APK", color = scheme.onPrimary)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    text = "Remove Google Dialer",
                    onClick = { viewModel.uninstallGoogleDialer() },
                    enabled = !isBusy,
                    colors = ButtonDefaults.textButtonColors(
                        color = sc.warning.copy(alpha = 0.16f),
                        textColor = sc.warning
                    ),
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { viewModel.rollbackGoogleDialer() },
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                    Spacer(Modifier.width(6.dp))
                    Text("Restore Google", color = scheme.onSecondaryVariant)
                }
            }

            MiuixTerminalBox(
                lines = logs.lines(),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                minHeight = 140.dp,
                maxHeight = 900.dp,
                emptyPlaceholder = "Dialer compatibility and install logs appear here."
            )
        }
    }
}
