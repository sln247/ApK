package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val SlnDarkColorScheme = darkColorScheme(
    primary = RoyalBlue,
    onPrimary = PureWhite,
    primaryContainer = Color(0xFF173B83),
    onPrimaryContainer = PureWhite,
    secondary = CyanAccent,
    onSecondary = DeepNavy,
    secondaryContainer = DarkSurfaceElevated,
    onSecondaryContainer = CyanAccent,
    tertiary = BrandOrange,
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

private val SlnLightColorScheme = lightColorScheme(
    primary = RoyalBlue,
    onPrimary = PureWhite,
    primaryContainer = SoftBlueTint,
    onPrimaryContainer = DeepNavy,
    secondary = ElectricBlue,
    onSecondary = PureWhite,
    secondaryContainer = SoftCyanTint,
    onSecondaryContainer = DeepNavy,
    tertiary = BrandOrange,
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
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun RocketIspTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) SlnDarkColorScheme else SlnLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = RocketTypography,
        shapes = RocketShapes,
        content = content
    )
}
