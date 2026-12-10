package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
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
    error = AuroraError,
    onError = Color.White,
    errorContainer = AuroraErrorContainer,
    onErrorContainer = OnAuroraErrorContainer,
    outline = AuroraOutline
)

private val DarkColors = darkColorScheme(
    primary = MidnightCobalt,
    onPrimary = MidnightCanvas,
    primaryContainer = MidnightCobaltContainer,
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = MidnightTeal,
    onSecondary = MidnightCanvas,
    secondaryContainer = MidnightTealContainer,
    onSecondaryContainer = Color(0xFFCCFBF1),
    tertiary = MidnightViolet,
    onTertiary = MidnightCanvas,
    tertiaryContainer = MidnightVioletContainer,
    onTertiaryContainer = Color(0xFFEDE9FE),
    background = MidnightCanvas,
    onBackground = MidnightInk,
    surface = MidnightSurface,
    onSurface = MidnightInk,
    surfaceVariant = MidnightSurfaceHigh,
    onSurfaceVariant = MidnightInkMuted,
    error = Color(0xFFF87171),
    onError = MidnightCanvas,
    errorContainer = Color(0xFF7F1D1D),
    onErrorContainer = Color(0xFFFEE2E2),
    outline = MidnightOutline
)

private val ZehnYarShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun auroraCardBorder(): BorderStroke =
    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))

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
        LocalDensity provides scaledDensity
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ZehnYarTypography,
            shapes = ZehnYarShapes,
            content = content
        )
    }
}
