package dev.mitoolkit.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.BuildCircle
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.UsbOff
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mitoolkit.app.domain.model.DeviceConnectionState
import dev.mitoolkit.app.ui.theme.statusColors
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ConnectionStatusChip(
    state: DeviceConnectionState,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val sc = statusColors
    val scheme = MiuixTheme.colorScheme
    val (containerColor, contentColor, icon) = when (state) {
        DeviceConnectionState.DISCONNECTED -> Triple(
            scheme.secondaryContainer,
            scheme.onSurfaceVariantSummary,
            Icons.Outlined.UsbOff
        )
        DeviceConnectionState.PERMISSION_REQUIRED -> Triple(
            sc.info.copy(alpha = 0.16f),
            sc.info,
            Icons.Outlined.Lock
        )
        DeviceConnectionState.CONNECTED_ADB_AUTHORIZED -> Triple(
            sc.success.copy(alpha = 0.16f),
            sc.success,
            Icons.Outlined.PhoneAndroid
        )
        DeviceConnectionState.CONNECTED_ADB_UNAUTHORIZED -> Triple(
            sc.warning.copy(alpha = 0.18f),
            sc.warning,
            Icons.Outlined.LockOpen
        )
        DeviceConnectionState.FASTBOOT -> Triple(
            sc.warning.copy(alpha = 0.18f),
            sc.warning,
            Icons.Outlined.Bolt
        )
        DeviceConnectionState.RECOVERY -> Triple(
            scheme.tertiaryContainer,
            scheme.onTertiaryContainer,
            Icons.Outlined.BuildCircle
        )
        DeviceConnectionState.ADB_SIDELOAD -> Triple(
            sc.info.copy(alpha = 0.16f),
            sc.info,
            Icons.Outlined.SystemUpdate
        )
        DeviceConnectionState.UNKNOWN_USB -> Triple(
            scheme.secondaryContainer,
            scheme.onSurfaceSecondary,
            Icons.Outlined.HelpOutline
        )
    }

    val shape = RoundedCornerShape(50)
    Surface(
        modifier = modifier
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        shape = shape,
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(15.dp),
                tint = contentColor
            )
            Text(
                text = state.label,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                maxLines = 1
            )
        }
    }
}
