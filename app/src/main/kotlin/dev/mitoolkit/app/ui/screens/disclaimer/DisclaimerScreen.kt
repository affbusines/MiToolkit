package dev.mitoolkit.app.ui.screens.disclaimer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

@Composable
fun DisclaimerScreen(onAccept: () -> Unit) {
    val sc = statusColors
    val scheme = MiuixTheme.colorScheme

    Scaffold { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .overScrollVertical()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(36.dp))

            Icon(
                imageVector = Icons.Outlined.WarningAmber,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = sc.danger
            )
            Spacer(Modifier.height(14.dp))

            Text(
                text = "Important Warning",
                style = MiuixTheme.textStyles.title2,
                fontWeight = FontWeight.Bold,
                color = sc.danger
            )
            Spacer(Modifier.height(22.dp))

            Card(
                modifier = Modifier.fillMaxWidth(),
                insideMargin = PaddingValues(18.dp)
            ) {
                Text(
                    text = """
MiToolkit allows you to flash, root and modify Xiaomi, Redmi and POCO phones over USB.

This can:
• Permanently damage (brick) your device
• Void your device warranty
• Erase ALL data on the target device

You take full responsibility for every action performed with this app.
The developers are not liable for any damage, data loss or device failure.

This app does NOT bypass Mi Account lock, FRP or any anti-theft protection.

Only use this app on devices you own and have the right to modify.
                    """.trimIndent(),
                    style = MiuixTheme.textStyles.body2,
                    color = scheme.onSurfaceContainer
                )
            }

            Spacer(Modifier.height(28.dp))

            TextButton(
                text = "I understand, proceed",
                onClick = onAccept,
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            )

            Spacer(Modifier.height(14.dp))

            Text(
                text = "By proceeding you agree to take full responsibility.",
                style = MiuixTheme.textStyles.footnote1,
                color = scheme.onSurfaceVariantSummary
            )
        }
    }
}
