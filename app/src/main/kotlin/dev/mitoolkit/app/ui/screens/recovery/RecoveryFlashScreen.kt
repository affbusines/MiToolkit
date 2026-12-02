package dev.mitoolkit.app.ui.screens.recovery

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.mitoolkit.app.ui.components.ConnectionStatusChip
import dev.mitoolkit.app.ui.components.MiuixBackButton
import dev.mitoolkit.app.ui.components.MiuixTerminalBox
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun RecoveryFlashScreen(
    onBack: () -> Unit,
    viewModel: RecoveryFlashViewModel = hiltViewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val selectedRecoveryUri by viewModel.selectedRecoveryUri.collectAsState()
    val selectedRecoveryName by viewModel.selectedRecoveryName.collectAsState()
    val isBusy by viewModel.isBusy.collectAsState()
    val progress by viewModel.progress.collectAsState()
    val logs by viewModel.logs.collectAsState()
    val scheme = MiuixTheme.colorScheme

    val recoveryImgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.selectRecoveryImg(it) }
    }
    val sideloadZipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.sideloadZip(it) }
    }

    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Recovery & Sideload",
                navigationIcon = { MiuixBackButton(onClick = onBack) }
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
            ConnectionStatusChip(state = connectionState)

            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Custom Recovery IMG (Fastboot Mode)",
                        style = MiuixTheme.textStyles.headline2,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceContainer
                    )
                    Text(
                        text = "Select a custom recovery.img (TWRP / OrangeFox) and flash it directly to the recovery partition.",
                        style = MiuixTheme.textStyles.body2,
                        color = scheme.onSurfaceVariantSummary
                    )

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = scheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderOpen,
                                contentDescription = null,
                                tint = if (selectedRecoveryName != null) scheme.primary else scheme.onSurfaceVariantSummary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = selectedRecoveryName ?: "No recovery.img selected",
                                fontFamily = if (selectedRecoveryName != null) FontFamily.Monospace else FontFamily.Default,
                                fontSize = 12.sp,
                                color = if (selectedRecoveryName != null) scheme.onSurface else scheme.onSurfaceVariantSummary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { recoveryImgPicker.launch(arrayOf("*/*")) },
                            enabled = !isBusy,
                            modifier = Modifier.weight(1.3f)
                        ) {
                            Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.onSecondaryVariant)
                            Spacer(Modifier.width(6.dp))
                            Text("Select recovery.img", color = scheme.onSecondaryVariant, maxLines = 1)
                        }
                        Button(
                            onClick = { viewModel.flashSelectedRecoveryImg("recovery") },
                            enabled = !isBusy && selectedRecoveryUri != null,
                            colors = ButtonDefaults.buttonColorsPrimary(),
                            modifier = Modifier.weight(0.9f)
                        ) {
                            val tint = if (!isBusy && selectedRecoveryUri != null) scheme.onPrimary else scheme.disabledOnPrimaryButton
                            Icon(Icons.Outlined.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp), tint = tint)
                            Spacer(Modifier.width(6.dp))
                            Text("Flash", color = tint, maxLines = 1)
                        }
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "ADB Sideload ZIP (Recovery Mode)",
                        style = MiuixTheme.textStyles.headline2,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurfaceContainer
                    )
                    Text(
                        text = "On the target phone, enter Recovery -> Apply Update / ADB Sideload, then select a ROM or module ZIP.",
                        style = MiuixTheme.textStyles.body2,
                        color = scheme.onSurfaceVariantSummary
                    )
                    Button(
                        onClick = { sideloadZipPicker.launch(arrayOf("application/zip", "*/*")) },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColorsPrimary(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.onPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text("Select ZIP & Start Sideload", color = scheme.onPrimary)
                    }
                }
            }

            if (isBusy) {
                LinearProgressIndicator(
                    progress = progress,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            MiuixTerminalBox(
                lines = logs.lines(),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                minHeight = 140.dp,
                maxHeight = 900.dp,
                emptyPlaceholder = "Recovery flash & sideload output will appear here."
            )
        }
    }
}
