package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = ClayViolet,
    onPrimary = Color.White,
    primaryContainer = ClayVioletContainer,
    onPrimaryContainer = OnClayVioletContainer,
    secondary = ClayMint,
    onSecondary = ClayInkPrimary,
    secondaryContainer = ClayMintContainer,
    onSecondaryContainer = OnClayMintContainer,
    tertiary = ClayPeach,
    onTertiary = ClayInkPrimary,
    tertiaryContainer = ClayPeachContainer,
    onTertiaryContainer = OnClayPeachContainer,
    background = ClayLightCanvas,
    onBackground = ClayInkPrimary,
    surface = ClayLightSurface,
    onSurface = ClayInkPrimary,
    surfaceVariant = ClayLightInsetWell,
    onSurfaceVariant = ClayInkMuted,
    surfaceContainerLowest = ClayLightSurfacePure,
    surfaceContainerLow = ClayLightSurface,
    surfaceContainer = ClayLightInsetWell,
    surfaceContainerHigh = Color(0xFFE3DCF4),
    surfaceContainerHighest = Color(0xFFDCD3F0),
    error = ClayCoral,
    onError = Color.White,
    errorContainer = ClayCoralContainer,
    onErrorContainer = OnClayCoralContainer,
    outline = ClayLightOutline,
    outlineVariant = ClayLightOutlineVariant
)

private val DarkColors = darkColorScheme(
    primary = ClayVioletDark,
    onPrimary = OnClayVioletDark,
    primaryContainer = ClayVioletDarkContainer,
    onPrimaryContainer = OnClayVioletDarkContainer,
    secondary = ClayMintDark,
    onSecondary = OnClayMintDark,
    secondaryContainer = ClayMintDarkContainer,
    onSecondaryContainer = OnClayMintDarkContainer,
    tertiary = ClayPeachDark,
    onTertiary = OnClayPeachDark,
    tertiaryContainer = ClayPeachDarkContainer,
    onTertiaryContainer = OnClayPeachDarkContainer,
    background = ClayDarkCanvas,
    onBackground = ClayDarkInk,
    surface = ClayDarkSurface,
    onSurface = ClayDarkInk,
    surfaceVariant = ClayDarkSurfaceHigh,
    onSurfaceVariant = ClayDarkInkMuted,
    surfaceContainerLowest = ClayDarkCanvas,
    surfaceContainerLow = ClayDarkSurface,
    surfaceContainer = ClayDarkSurfaceHigh,
    surfaceContainerHigh = ClayDarkSurfaceBright,
    surfaceContainerHighest = Color(0xFF3E375D),
    error = ClayCoralDark,
    onError = OnClayCoralDark,
    errorContainer = ClayCoralDarkContainer,
    onErrorContainer = OnClayCoralDarkContainer,
    outline = ClayDarkOutline,
    outlineVariant = ClayDarkOutlineVariant
)

private val ZehnYarShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp),
    small = RoundedCornerShape(18.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun auroraCardBorder(): BorderStroke = clayBorder()

@Composable
fun ZehnYarTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    isRtl: Boolean = true,
    fontScale: Float = 1.0f,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }

    val layoutDirection = if (isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val currentDensity = LocalDensity.current
    val scaledDensity = Density(
        density = currentDensity.density,
        fontScale = (currentDensity.fontScale * fontScale.coerceIn(0.85f, 1.45f))
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalDensity provides scaledDensity,
        LocalContentColor provides colorScheme.onBackground
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ZehnYarTypography,
            shapes = ZehnYarShapes,
            content = content
        )
    }
}
