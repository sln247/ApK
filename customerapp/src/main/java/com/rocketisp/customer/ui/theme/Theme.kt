package com.rocketisp.customer.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val RocketDarkColorScheme = darkColorScheme(
    primary = RocketBlue,
    onPrimary = PureWhite,
    primaryContainer = RocketNavyElevated,
    onPrimaryContainer = RocketBlueSoft,
    secondary = RocketCyan,
    onSecondary = RocketNavyDeep,
    secondaryContainer = RocketNavySurface,
    onSecondaryContainer = PureWhite,
    background = RocketNavy,
    onBackground = PureWhite,
    surface = RocketNavySurface,
    onSurface = PureWhite,
    surfaceVariant = RocketNavyElevated,
    onSurfaceVariant = LightTextSecondary,
    error = StatusError,
    onError = PureWhite,
    errorContainer = StatusErrorContainer,
    onErrorContainer = PureWhite,
    outline = RocketNavyElevated
)

private val RocketLightColorScheme = lightColorScheme(
    primary = RocketBlue,
    onPrimary = PureWhite,
    primaryContainer = RocketBlueSoft,
    onPrimaryContainer = RocketNavy,
    secondary = RocketCyan,
    onSecondary = RocketNavyDeep,
    secondaryContainer = RocketNavySurface,
    onSecondaryContainer = PureWhite,
    background = SlateBackground,
    onBackground = SlateTextPrimary,
    surface = PureWhite,
    onSurface = SlateTextPrimary,
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = SlateTextSecondary,
    error = StatusError,
    onError = PureWhite,
    outline = SlateSurfaceVariant
)

val RocketShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp)
)

@Composable
fun RocketCareTheme(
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
