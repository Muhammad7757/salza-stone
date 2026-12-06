package com.example.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class SalzaColors(
    val obsidianBackground: Color,
    val surfaceDark: Color,
    val surfaceElevated: Color,
    val surfaceCard: Color,
    val borderSubtle: Color,
    val goldPrimary: Color,
    val goldLight: Color,
    val goldDark: Color,
    val goldMuted: Color,
    val onGoldAccent: Color,
    val profitGreen: Color,
    val profitGreenSubtle: Color,
    val lossRed: Color,
    val lossRedSubtle: Color,
    val skyBlue: Color,
    val amberPending: Color,
    val purpleAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color
)

// Existing SalZa Stone Luxury Dark & Subtle Gold Theme — Preserved Byte-for-Byte
val DarkSalzaColors = SalzaColors(
    obsidianBackground = Color(0xFF0D0F14),
    surfaceDark = Color(0xFF141820),
    surfaceElevated = Color(0xFF1C222D),
    surfaceCard = Color(0xFF222836),
    borderSubtle = Color(0xFF2E3648),
    goldPrimary = Color(0xFFD4AF37),
    goldLight = Color(0xFFF3E5AB),
    goldDark = Color(0xFFA67C1E),
    goldMuted = Color(0xFF8C7335),
    onGoldAccent = Color(0xFF0D0F14),
    profitGreen = Color(0xFF10B981),
    profitGreenSubtle = Color(0xFF064E3B),
    lossRed = Color(0xFFEF4444),
    lossRedSubtle = Color(0xFF450A0A),
    skyBlue = Color(0xFF38BDF8),
    amberPending = Color(0xFFF59E0B),
    purpleAccent = Color(0xFFA855F7),
    textPrimary = Color(0xFFF8FAFC),
    textSecondary = Color(0xFF94A3B8),
    textMuted = Color(0xFF64748B)
)

// Professional Business Light Mode — Crisp White Surfaces, Cool Slate Grey Backdrop & High Contrast
val LightSalzaColors = SalzaColors(
    obsidianBackground = Color(0xFFF3F5F9),
    surfaceDark = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFE9EEF5),
    surfaceCard = Color(0xFFFFFFFF),
    borderSubtle = Color(0xFFD0D8E4),
    goldPrimary = Color(0xFF926204),
    goldLight = Color(0xFF734B02),
    goldDark = Color(0xFF6B4502),
    goldMuted = Color(0xFF856422),
    onGoldAccent = Color.White,
    profitGreen = Color(0xFF047857),
    profitGreenSubtle = Color(0xFFD1FAE5),
    lossRed = Color(0xFFC62828),
    lossRedSubtle = Color(0xFFFEE2E2),
    skyBlue = Color(0xFF0369A1),
    amberPending = Color(0xFFB45309),
    purpleAccent = Color(0xFF7E22CE),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF475569),
    textMuted = Color(0xFF64748B)
)

val LocalSalzaColors = staticCompositionLocalOf { DarkSalzaColors }

// Reactive Compose-backed Color Tokens
val ObsidianBackground: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.obsidianBackground

val SurfaceDark: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.surfaceDark

val SurfaceElevated: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.surfaceElevated

val SurfaceCard: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.surfaceCard

val BorderSubtle: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.borderSubtle

val GoldPrimary: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.goldPrimary

val GoldLight: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.goldLight

val GoldDark: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.goldDark

val GoldMuted: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.goldMuted

val OnGoldAccent: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.onGoldAccent

val ProfitGreen: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.profitGreen

val ProfitGreenSubtle: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.profitGreenSubtle

val LossRed: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.lossRed

val LossRedSubtle: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.lossRedSubtle

val SkyBlue: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.skyBlue

val AmberPending: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.amberPending

val PurpleAccent: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.purpleAccent

val TextPrimary: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.textPrimary

val TextSecondary: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.textSecondary

val TextMuted: Color
    @Composable @ReadOnlyComposable get() = LocalSalzaColors.current.textMuted
