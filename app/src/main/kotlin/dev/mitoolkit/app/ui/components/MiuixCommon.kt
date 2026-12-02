package dev.mitoolkit.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.icons.useful.Back
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun MiuixBackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(
        onClick = onClick,
        modifier = modifier.padding(start = 12.dp)
    ) {
        Icon(
            imageVector = MiuixIcons.Useful.Back,
            contentDescription = "Back",
            tint = MiuixTheme.colorScheme.onSurface
        )
    }
}

/**
 * HyperOS Privacy/Security-style 2-option (or compact N-option) segmented pill switcher.
 */
@Composable
fun MiuixSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val scheme = MiuixTheme.colorScheme
    val outerShape = RoundedCornerShape(50)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(scheme.surfaceContainer)
            .border(BorderStroke(1.dp, scheme.outline.copy(alpha = 0.35f)), outerShape)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEachIndexed { idx, label ->
            val isSelected = idx == selectedIndex
            val pillColor by animateColorAsState(
                targetValue = if (isSelected) scheme.surfaceContainerHighest else Color.Transparent,
                animationSpec = tween(180),
                label = "seg_bg"
            )
            val textColor by animateColorAsState(
                targetValue = if (isSelected) scheme.onSurface else scheme.onSurfaceVariantSummary,
                animationSpec = tween(180),
                label = "seg_fg"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(outerShape)
                    .background(pillColor)
                    .clickable(
                        enabled = enabled,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelected(idx) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * HyperOS Themes-style capsule filter pill for multi-option (3+) filter bars.
 */
@Composable
fun MiuixFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    accentColor: Color = MiuixTheme.colorScheme.onSurface
) {
    val scheme = MiuixTheme.colorScheme
    val bgColor by animateColorAsState(
        targetValue = if (selected) accentColor else scheme.surfaceContainerHighest,
        animationSpec = tween(160),
        label = "pill_bg"
    )
    val fgColor by animateColorAsState(
        targetValue = if (selected) scheme.surface else scheme.onSurfaceSecondary,
        animationSpec = tween(160),
        label = "pill_fg"
    )

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = bgColor,
        contentColor = fgColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = fgColor
                )
            }
            Text(
                text = label,
                style = MiuixTheme.textStyles.body2,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fgColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun MiuixBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        contentColor = contentColor
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1
        )
    }
}

@Composable
fun MiuixTerminalBox(
    lines: List<String>,
    modifier: Modifier = Modifier,
    minHeight: Dp = 110.dp,
    maxHeight: Dp = 240.dp,
    emptyPlaceholder: String = "No logs yet."
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = minHeight, max = maxHeight)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0E1116))
            .padding(12.dp)
            .verticalScroll(rememberScrollState())
    ) {
        if (lines.isEmpty()) {
            Text(
                text = emptyPlaceholder,
                color = Color(0xFF7D8590),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                lines.forEach { line ->
                    val lineColor = when {
                        line.contains("[ERR]", ignoreCase = true) || line.contains("FAIL", ignoreCase = true) -> Color(0xFFFF7B72)
                        line.contains("[OK]", ignoreCase = true) || line.contains("SUCCESS", ignoreCase = true) -> Color(0xFF7EE787)
                        line.contains("[WARN]", ignoreCase = true) -> Color(0xFFFFD369)
                        line.contains("[DRY]", ignoreCase = true) -> Color(0xFF79C0FF)
                        else -> Color(0xFFC9D1D9)
                    }
                    Text(
                        text = line,
                        color = lineColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
        }
    }
}

@Composable
fun MiuixEmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = title,
                style = MiuixTheme.textStyles.headline2,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurfaceContainer
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
    }
}
