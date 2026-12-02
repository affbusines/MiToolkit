package dev.mitoolkit.app.ui.theme

import android.os.Build
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollConfiguration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme as m3DarkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme as m3LightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import dev.mitoolkit.app.ThemeMode
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

// ── Semantic status colours ─────────────────────────────────────────────────

data class StatusColors(
    val success: Color,
    val warning: Color,
    val danger: Color,
    val info: Color
)

val LightStatusColors = StatusColors(
    success = Color(0xFF2E7D32),
    warning = Color(0xFFF57F17),
    danger  = Color(0xFFC62828),
    info    = Color(0xFF0D84FF)
)

val DarkStatusColors = StatusColors(
    success = Color(0xFF66BB6A),
    warning = Color(0xFFFFCA28),
    danger  = Color(0xFFFF6B6B),
    info    = Color(0xFF4EA8FF)
)

val LocalStatusColors = staticCompositionLocalOf { LightStatusColors }
val LocalIsAmoled = staticCompositionLocalOf { false }

private fun resolveMiuixSchemeMode(themeMode: ThemeMode, isMonetEnabled: Boolean): ColorSchemeMode {
    val useMonet = isMonetEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    return when (themeMode) {
        ThemeMode.LIGHT -> if (useMonet) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
        ThemeMode.DARK, ThemeMode.AMOLED -> if (useMonet) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
        ThemeMode.SYSTEM -> if (useMonet) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
    }
}

// ── Root theme composable ────────────────────────────────────────────────────

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AppTheme(
    themeMode: ThemeMode,
    isMonetEnabled: Boolean = false,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        ThemeMode.DARK, ThemeMode.AMOLED -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark
    }
    val isAmoled = themeMode == ThemeMode.AMOLED

    val schemeMode = resolveMiuixSchemeMode(themeMode, isMonetEnabled)
    val themeController = remember { ThemeController(schemeMode) }
    LaunchedEffect(schemeMode) {
        if (themeController.colorScheme != schemeMode) {
            themeController.colorScheme = schemeMode
        }
    }

    val context = LocalContext.current
    val m3Colors = when {
        isMonetEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val dynamic = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            if (isAmoled) dynamic.copy(background = Color.Black, surface = Color.Black) else dynamic
        }
        isDark -> m3DarkColorScheme(
            primary = Color(0xFF277AF7),
            onPrimary = Color.White,
            background = Color.Black,
            surface = Color(0xFF242424),
            onSurface = Color(0xFFF2F2F2),
            surfaceVariant = Color(0xFF2D2D2D),
            outline = Color(0xFF404040)
        )
        else -> m3LightColorScheme(
            primary = Color(0xFF3482FF),
            onPrimary = Color.White,
            background = Color(0xFFF7F7F7),
            surface = Color.White,
            onSurface = Color.Black,
            surfaceVariant = Color(0xFFEAEAEA),
            outline = Color(0xFFD0D0D0)
        )
    }

    val statusColors = if (isDark) DarkStatusColors else LightStatusColors

    MiuixTheme(controller = themeController) {
        CompositionLocalProvider(
            LocalOverscrollConfiguration provides null,
            LocalStatusColors provides statusColors,
            LocalIsAmoled provides isAmoled
        ) {
            // Keep MaterialTheme bridged for SnackbarHost & M3 system compatibility
            MaterialTheme(
                colorScheme = m3Colors,
                content = content
            )
        }
    }
}

val statusColors: StatusColors
    @Composable get() = LocalStatusColors.current
