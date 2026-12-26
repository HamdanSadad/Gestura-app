package com.airscroll.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Royal Violet & Soft Blue — Light Theme
private val GesturaLightColorScheme = lightColorScheme(
    primary = Color(0xFF6D28D9),           // Royal Violet
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEDE9FE),  // Soft Lavender
    onPrimaryContainer = Color(0xFF2E1065),
    secondary = Color(0xFF2563EB),         // Soft Vivid Blue
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDBEAFE),
    onSecondaryContainer = Color(0xFF1E3A8A),
    tertiary = Color(0xFF0D9488),          // Active Tracking Mint
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCCFBF1),
    onTertiaryContainer = Color(0xFF134E4A),
    background = Color(0xFFF6F7FC),        // Clean Cool Alabaster
    onBackground = Color(0xFF141322),
    surface = Color(0xFFF6F7FC),
    onSurface = Color(0xFF141322),
    surfaceVariant = Color(0xFFE7E8F3),
    onSurfaceVariant = Color(0xFF4C4E69),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF0F1FA),
    surfaceContainerHigh = Color(0xFFE6E8F7),
    outline = Color(0xFF7B7D9A),
    outlineVariant = Color(0xFFDCE0F2),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF)
)

// Royal Violet & Soft Blue — Dark Theme
private val GesturaDarkColorScheme = darkColorScheme(
    primary = Color(0xFFA78BFA),           // Luminous Violet
    onPrimary = Color(0xFF1E0B4B),
    primaryContainer = Color(0xFF3B1D8C),
    onPrimaryContainer = Color(0xFFEDE9FE),
    secondary = Color(0xFF93C5FD),         // Soft Sky Blue
    onSecondary = Color(0xFF0B2559),
    secondaryContainer = Color(0xFF1E3A6D),
    onSecondaryContainer = Color(0xFFDBEAFE),
    tertiary = Color(0xFF34D399),          // Active Emerald
    onTertiary = Color(0xFF022C22),
    tertiaryContainer = Color(0xFF065F46),
    onTertiaryContainer = Color(0xFFD1FAE5),
    background = Color(0xFF0C0D18),        // Deep Midnight Violet-Slate
    onBackground = Color(0xFFF1F2FA),
    surface = Color(0xFF0C0D18),
    onSurface = Color(0xFFF1F2FA),
    surfaceVariant = Color(0xFF23253D),
    onSurfaceVariant = Color(0xFFB3B6D4),
    surfaceContainerLow = Color(0xFF141628),
    surfaceContainer = Color(0xFF1B1E36),
    surfaceContainerHigh = Color(0xFF242847),
    outline = Color(0xFF6B7099),
    outlineVariant = Color(0xFF2B2F52),
    error = Color(0xFFF87171),
    onError = Color(0xFF450A0A)
)

@Composable
fun AirScrollTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) GesturaDarkColorScheme else GesturaLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = GesturaTypography,
        content = content
    )
}
