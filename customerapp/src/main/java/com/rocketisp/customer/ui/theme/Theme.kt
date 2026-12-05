package com.rocketisp.customer.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

private val RocketCareLightColorScheme = lightColorScheme(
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
fun RocketCareTheme(
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = false,
    appLanguage: AppLanguage = AppLanguage.ENGLISH,
    onLanguageChange: (AppLanguage) -> Unit = {},
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(
        LocalAppLanguage provides appLanguage,
        LocalAppStrings provides stringsForLanguage(appLanguage),
        LocalSetAppLanguage provides onLanguageChange
    ) {
        MaterialTheme(
            colorScheme = RocketCareLightColorScheme,
            typography = RocketTypography,
            shapes = RocketShapes,
            content = content
        )
    }
}
