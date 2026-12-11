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
    primary = AuroraCobalt,
    onPrimary = Color.White,
    primaryContainer = AuroraCobaltContainer,
    onPrimaryContainer = OnAuroraCobaltContainer,
    secondary = AuroraTeal,
    onSecondary = Color.White,
    secondaryContainer = AuroraTealContainer,
    onSecondaryContainer = OnAuroraTealContainer,
    tertiary = AuroraViolet,
    onTertiary = Color.White,
    tertiaryContainer = AuroraVioletContainer,
    onTertiaryContainer = OnAuroraVioletContainer,
    background = AuroraPearlCanvas,
    onBackground = AuroraInkPrimary,
    surface = AuroraPureSurface,
    onSurface = AuroraInkPrimary,
    surfaceVariant = AuroraSkyMist,
    onSurfaceVariant = AuroraInkMuted,
    surfaceContainerLowest = AuroraPureSurface,
    surfaceContainerLow = AuroraSkySurfaceHigh,
    surfaceContainer = AuroraSkyMist,
    surfaceContainerHigh = Color(0xFFD8E5F7),
    surfaceContainerHighest = Color(0xFFCFDEF3),
    error = AuroraError,
    onError = Color.White,
    errorContainer = AuroraErrorContainer,
    onErrorContainer = OnAuroraErrorContainer,
    outline = AuroraOutline,
    outlineVariant = AuroraOutlineVariant
)

private val DarkColors = darkColorScheme(
    primary = MidnightCobalt,
    onPrimary = OnMidnightCobalt,
    primaryContainer = MidnightCobaltContainer,
    onPrimaryContainer = OnMidnightCobaltContainer,
    secondary = MidnightTeal,
    onSecondary = OnMidnightTeal,
    secondaryContainer = MidnightTealContainer,
    onSecondaryContainer = OnMidnightTealContainer,
    tertiary = MidnightViolet,
    onTertiary = OnMidnightViolet,
    tertiaryContainer = MidnightVioletContainer,
    onTertiaryContainer = OnMidnightVioletContainer,
    background = MidnightCanvas,
    onBackground = MidnightInk,
    surface = MidnightSurface,
    onSurface = MidnightInk,
    surfaceVariant = MidnightSurfaceHigh,
    onSurfaceVariant = MidnightInkMuted,
    surfaceContainerLowest = MidnightCanvas,
    surfaceContainerLow = MidnightSurface,
    surfaceContainer = MidnightSurfaceHigh,
    surfaceContainerHigh = MidnightSurfaceBright,
    surfaceContainerHighest = Color(0xFF2B416B),
    error = MidnightError,
    onError = OnMidnightError,
    errorContainer = MidnightErrorContainer,
    onErrorContainer = OnMidnightErrorContainer,
    outline = MidnightOutline,
    outlineVariant = MidnightOutlineVariant
)

private val ZehnYarShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun auroraCardBorder(): BorderStroke = liquidGlassBorder()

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
