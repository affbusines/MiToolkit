package dev.mitoolkit.app.ui.screens.storage

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Article
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mitoolkit.app.ui.components.MiuixBackButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun StorageManagerScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            SmallTopAppBar(
                title = "Storage Manager",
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                StorageFolderCard(
                    name = "Firmware",
                    icon = Icons.Outlined.FolderOpen,
                    sizeText = "0 B",
                    onClean = {}
                )
            }
            item {
                StorageFolderCard(
                    name = "Extracted Images",
                    icon = Icons.Outlined.FolderZip,
                    sizeText = "0 B",
                    onClean = {}
                )
            }
            item {
                StorageFolderCard(
                    name = "Logs",
                    icon = Icons.Outlined.Article,
                    sizeText = "0 B",
                    onClean = {}
                )
            }
            item {
                StorageFolderCard(
                    name = "Backups",
                    icon = Icons.Outlined.Backup,
                    sizeText = "0 B",
                    onClean = {}
                )
            }
        }
    }
}

@Composable
private fun StorageFolderCard(
    name: String,
    icon: ImageVector,
    sizeText: String,
    onClean: () -> Unit
) {
    val scheme = MiuixTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = scheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    style = MiuixTheme.textStyles.headline2,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurfaceContainer
                )
                Text(
                    sizeText,
                    style = MiuixTheme.textStyles.footnote1,
                    color = scheme.onSurfaceVariantSummary
                )
            }
            TextButton(
                text = "Clean",
                onClick = onClean,
                colors = ButtonDefaults.textButtonColors(
                    color = scheme.errorContainer,
                    textColor = scheme.error
                ),
                insideMargin = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}
