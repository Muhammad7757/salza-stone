package com.example.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.data.preferences.AppThemeMode

private val SalzaDarkColorScheme = darkColorScheme(
    primary = DarkSalzaColors.goldPrimary,
    onPrimary = Color(0xFF1E1700),
    primaryContainer = DarkSalzaColors.goldDark,
    onPrimaryContainer = DarkSalzaColors.goldLight,
    secondary = DarkSalzaColors.skyBlue,
    onSecondary = Color(0xFF003548),
    tertiary = DarkSalzaColors.amberPending,
    onTertiary = Color(0xFF452B00),
    background = DarkSalzaColors.obsidianBackground,
    onBackground = DarkSalzaColors.textPrimary,
    surface = DarkSalzaColors.surfaceDark,
    onSurface = DarkSalzaColors.textPrimary,
    surfaceVariant = DarkSalzaColors.surfaceElevated,
    onSurfaceVariant = DarkSalzaColors.textSecondary,
    outline = DarkSalzaColors.borderSubtle,
    outlineVariant = DarkSalzaColors.borderSubtle,
    error = DarkSalzaColors.lossRed,
    onError = Color.White
)

private val SalzaLightColorScheme = lightColorScheme(
    primary = LightSalzaColors.goldPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFEF3C7),
    onPrimaryContainer = Color(0xFF2E2000),
    secondary = LightSalzaColors.skyBlue,
    onSecondary = Color.White,
    tertiary = LightSalzaColors.amberPending,
    onTertiary = Color.White,
    background = LightSalzaColors.obsidianBackground,
    onBackground = LightSalzaColors.textPrimary,
    surface = LightSalzaColors.surfaceDark,
    onSurface = LightSalzaColors.textPrimary,
    surfaceVariant = LightSalzaColors.surfaceElevated,
    onSurfaceVariant = LightSalzaColors.textSecondary,
    outline = LightSalzaColors.borderSubtle,
    outlineVariant = Color(0xFFE2E8F0),
    error = LightSalzaColors.lossRed,
    onError = Color.White
)

fun resolveIsDarkTheme(
    themeMode: AppThemeMode,
    systemInDarkTheme: Boolean
): Boolean = when (themeMode) {
    AppThemeMode.DARK -> true
    AppThemeMode.LIGHT -> false
    AppThemeMode.SYSTEM -> systemInDarkTheme
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
fun SalzaTheme(
    themeMode: AppThemeMode,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = resolveIsDarkTheme(themeMode = themeMode, systemInDarkTheme = systemDark)
    SalzaTheme(darkTheme = useDark, content = content)
}

@Composable
fun SalzaTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) SalzaDarkColorScheme else SalzaLightColorScheme
    val salzaColors = if (darkTheme) DarkSalzaColors else LightSalzaColors

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window
            if (window != null) {
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
        }
    }

    CompositionLocalProvider(LocalSalzaColors provides salzaColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content
        )
    }
}
