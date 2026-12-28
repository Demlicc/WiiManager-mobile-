package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.model.AppThemeMode

private val WiiBlackColorScheme = darkColorScheme(
    primary = WiiBlackPrimary,
    onPrimary = WiiBlackOnPrimary,
    primaryContainer = WiiBlackPrimaryContainer,
    onPrimaryContainer = WiiBlackOnPrimaryContainer,
    secondary = WiiBlackSecondary,
    onSecondary = WiiBlackOnSecondary,
    secondaryContainer = WiiBlackSecondaryContainer,
    onSecondaryContainer = WiiBlackOnSecondaryContainer,
    tertiary = WiiBlackTertiary,
    onTertiary = WiiBlackOnTertiary,
    tertiaryContainer = WiiBlackTertiaryContainer,
    onTertiaryContainer = WiiBlackOnTertiaryContainer,
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark,
    background = WiiBlackBackground,
    onBackground = WiiBlackOnSurface,
    surface = WiiBlackSurface,
    onSurface = WiiBlackOnSurface,
    surfaceVariant = WiiBlackSurfaceVariant,
    onSurfaceVariant = WiiBlackOnSurfaceVariant,
    outline = WiiBlackOutline,
    outlineVariant = WiiBlackOutlineSubtle,
    surfaceContainerLowest = Color(0xFF080A0F),
    surfaceContainerLow = Color(0xFF0F131B),
    surfaceContainer = WiiBlackSurface,
    surfaceContainerHigh = Color(0xFF19212E),
    surfaceContainerHighest = Color(0xFF212B3B)
)

private val WiiWhiteColorScheme = lightColorScheme(
    primary = WiiWhitePrimary,
    onPrimary = WiiWhiteOnPrimary,
    primaryContainer = WiiWhitePrimaryContainer,
    onPrimaryContainer = WiiWhiteOnPrimaryContainer,
    secondary = WiiWhiteSecondary,
    onSecondary = WiiWhiteOnSecondary,
    secondaryContainer = WiiWhiteSecondaryContainer,
    onSecondaryContainer = WiiWhiteOnSecondaryContainer,
    tertiary = WiiWhiteTertiary,
    onTertiary = WiiWhiteOnTertiary,
    tertiaryContainer = WiiWhiteTertiaryContainer,
    onTertiaryContainer = WiiWhiteOnTertiaryContainer,
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight,
    background = WiiWhiteBackground,
    onBackground = WiiWhiteOnSurface,
    surface = WiiWhiteSurface,
    onSurface = WiiWhiteOnSurface,
    surfaceVariant = WiiWhiteSurfaceVariant,
    onSurfaceVariant = WiiWhiteOnSurfaceVariant,
    outline = WiiWhiteOutline,
    outlineVariant = WiiWhiteOutlineSubtle,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF5F8FB),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFE9EEF4),
    surfaceContainerHighest = Color(0xFFDFE6EE)
)

@Immutable
data class WiiExtendedColors(
    val isDark: Boolean,
    val themeMode: AppThemeMode,
    val accentCyan: Color,
    val tileSurface: Color,
    val tileSurfaceElevated: Color,
    val iconContainerBg: Color,
    val iconContainerBorder: Color,
    val cardGradientTop: Color,
    val cardGradientBottom: Color,
    val cardTopHighlight: Color,
    val searchBarFill: Color,
    val segmentedTrack: Color,
    val segmentedPill: Color,
    val tileBorder: Color,
    val tileBorderActive: Color,
    val cyanGlowSubtle: Color,
    val navBarContainer: Color,
    val navBarBorder: Color,
    val wiiBadgeAccent: Color,
    val gameCubeBadgeAccent: Color,
    val retroBadgeAccent: Color,
    val homebrewBadgeAccent: Color,
    val wiiBadgeContainer: Color,
    val gameCubeBadgeContainer: Color,
    val retroBadgeContainer: Color,
    val homebrewBadgeContainer: Color
)

private val WiiBlackExtendedColors = WiiExtendedColors(
    isDark = true,
    themeMode = AppThemeMode.WII_BLACK,
    accentCyan = WiiBlackPrimary,
    tileSurface = WiiBlackSurface,
    tileSurfaceElevated = WiiBlackSurfaceVariant,
    iconContainerBg = WiiBlackSurfaceVariant,
    iconContainerBorder = WiiBlackOutline,
    cardGradientTop = Color(0xFF19212E),
    cardGradientBottom = Color(0xFF121720),
    cardTopHighlight = Color.White.copy(alpha = 0.08f),
    searchBarFill = Color(0xFF151C27),
    segmentedTrack = Color(0xFF11161F),
    segmentedPill = Color(0xFF1E2838),
    tileBorder = WiiBlackOutline,
    tileBorderActive = WiiBlackPrimary,
    cyanGlowSubtle = WiiBlackPrimary.copy(alpha = 0.14f),
    navBarContainer = Color(0xFF0E1219),
    navBarBorder = Color.White.copy(alpha = 0.07f),
    wiiBadgeAccent = StatusWii,
    gameCubeBadgeAccent = Color(0xFF8B80FF),       // Crisp readable Indigo on anthracite
    retroBadgeAccent = StatusRetroAmber,
    homebrewBadgeAccent = StatusHomebrewEmerald,
    wiiBadgeContainer = StatusWii.copy(alpha = 0.16f),
    gameCubeBadgeContainer = StatusGameCube.copy(alpha = 0.22f),
    retroBadgeContainer = StatusRetroAmber.copy(alpha = 0.16f),
    homebrewBadgeContainer = StatusHomebrewEmerald.copy(alpha = 0.16f)
)

private val WiiWhiteExtendedColors = WiiExtendedColors(
    isDark = false,
    themeMode = AppThemeMode.WII_WHITE,
    accentCyan = WiiWhitePrimary,
    tileSurface = WiiWhiteSurface,
    tileSurfaceElevated = WiiWhiteSurfaceVariant,
    iconContainerBg = WiiWhiteIconContainer,
    iconContainerBorder = WiiWhiteIconContainerBorder,
    cardGradientTop = Color(0xF0FFFFFF),
    cardGradientBottom = Color(0xE8F6F9FC),
    cardTopHighlight = Color.White.copy(alpha = 0.90f),
    searchBarFill = Color(0xFFE5ECF3),
    segmentedTrack = Color(0xFFE1E8F0),
    segmentedPill = Color(0xFFFFFFFF),
    tileBorder = WiiWhiteOutline,
    tileBorderActive = WiiWhitePrimary,
    cyanGlowSubtle = WiiWhitePrimary.copy(alpha = 0.11f),
    navBarContainer = Color(0xFFFCFDFF),
    navBarBorder = Color(0xFFD5DDE7),
    wiiBadgeAccent = Color(0xFF0072A8),            // High-contrast Wii Blue on white card
    gameCubeBadgeAccent = StatusGameCube,
    retroBadgeAccent = Color(0xFFB45309),          // High-contrast Amber on white card
    homebrewBadgeAccent = Color(0xFF047857),       // High-contrast Emerald on white card
    wiiBadgeContainer = StatusWii.copy(alpha = 0.12f),
    gameCubeBadgeContainer = StatusGameCube.copy(alpha = 0.11f),
    retroBadgeContainer = StatusRetroAmber.copy(alpha = 0.14f),
    homebrewBadgeContainer = StatusHomebrewEmerald.copy(alpha = 0.12f)
)

val LocalWiiColors = staticCompositionLocalOf { WiiBlackExtendedColors }

val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp)
)

val WiiChannelShape = RoundedCornerShape(14.dp)
val WiiChipShape = RoundedCornerShape(12.dp)
val WiiBadgeShape = RoundedCornerShape(6.dp)

@Composable
fun TinyWiiTheme(
    themeMode: AppThemeMode = AppThemeMode.WII_BLACK,
    content: @Composable () -> Unit
) {
    val isDark = themeMode == AppThemeMode.WII_BLACK
    val colorScheme = if (isDark) WiiBlackColorScheme else WiiWhiteColorScheme
    val extendedColors = if (isDark) WiiBlackExtendedColors else WiiWhiteExtendedColors

    CompositionLocalProvider(LocalWiiColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content
        )
    }
}

@Composable
fun TinyWiiTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit
) {
    TinyWiiTheme(
        themeMode = if (darkTheme) AppThemeMode.WII_BLACK else AppThemeMode.WII_WHITE,
        content = content
    )
}

object WiiTheme {
    val colors: WiiExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalWiiColors.current
}
