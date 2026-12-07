package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val RocketDarkColorScheme = darkColorScheme(
    primary = RoyalBlue,
    onPrimary = PureWhite,
    primaryContainer = DarkSurfaceElevated,
    onPrimaryContainer = SoftBlueTint,
    secondary = ElectricBlue,
    onSecondary = PureWhite,
    secondaryContainer = DarkSurface,
    onSecondaryContainer = CyanAccent,
    tertiary = CyanAccent,
    onTertiary = DeepNavy,
    background = DarkBackground,
    onBackground = PureWhite,
    surface = DarkSurface,
    onSurface = PureWhite,
    surfaceVariant = DarkSurfaceElevated,
    onSurfaceVariant = DarkTextSecondary,
    error = StatusError,
    onError = PureWhite,
    errorContainer = StatusErrorContainer,
    onErrorContainer = PureWhite,
    outline = DarkBorderBlue,
    outlineVariant = DarkSurfaceElevated
)

private val RocketLightColorScheme = lightColorScheme(
    primary = RoyalBlue,
    onPrimary = PureWhite,
    primaryContainer = SoftBlueTint,
    onPrimaryContainer = DeepNavy,
    secondary = ElectricBlue,
    onSecondary = PureWhite,
    secondaryContainer = SoftCyanTint,
    onSecondaryContainer = DeepNavy,
    tertiary = CyanAccent,
    onTertiary = DeepNavy,
    background = LightBackground,
    onBackground = InkPrimary,
    surface = PureWhite,
    onSurface = InkPrimary,
    surfaceVariant = SoftBlueTint,
    onSurfaceVariant = InkSecondary,
    error = StatusError,
    onError = PureWhite,
    errorContainer = StatusErrorSoft,
    onErrorContainer = StatusError,
    outline = CardBorderBlue,
    outlineVariant = SoftBlueTint
)

val RocketShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(26.dp)
)

@Composable
fun RocketIspTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) RocketDarkColorScheme else RocketLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = RocketTypography,
        shapes = RocketShapes,
        content = content
    )
}
