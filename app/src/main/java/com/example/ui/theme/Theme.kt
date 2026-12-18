package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val StudioDarkColorScheme = darkColorScheme(
    primary = CobaltPrimary,
    onPrimary = TextPrimary,
    primaryContainer = CobaltContainer,
    onPrimaryContainer = CyanGlow,
    secondary = CyanGlow,
    onSecondary = StudioBg,
    secondaryContainer = StudioSurfaceHighlight,
    onSecondaryContainer = TextPrimary,
    tertiary = SculptAccent,
    background = StudioBg,
    onBackground = TextPrimary,
    surface = StudioPanel,
    onSurface = TextPrimary,
    surfaceVariant = StudioPanelElevated,
    onSurfaceVariant = TextSecondary,
    outline = StudioBorder,
    outlineVariant = StudioBorderBright,
    error = ErrorRed
)

val StudioShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp)
)

@Composable
fun Studio3DTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = StudioDarkColorScheme,
        typography = StudioTypography,
        shapes = StudioShapes,
        content = content
    )
}
