package com.example.ui.theme

import android.os.Build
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = DeepTeal,
    onPrimary = Color.White,
    primaryContainer = DeepTealContainer,
    onPrimaryContainer = OnDeepTealContainer,
    secondary = SageGreen,
    onSecondary = Color.White,
    secondaryContainer = SageContainer,
    onSecondaryContainer = OnSageContainer,
    tertiary = WarmAmber,
    onTertiary = Color.White,
    tertiaryContainer = WarmAmberContainer,
    onTertiaryContainer = OnWarmAmberContainer,
    background = WarmCream,
    onBackground = InkPrimary,
    surface = SoftLinen,
    onSurface = InkPrimary,
    surfaceVariant = CardWarmWhite,
    onSurfaceVariant = InkSecondary,
    error = SoftCoral,
    onError = Color.White,
    errorContainer = SoftCoralContainer,
    onErrorContainer = OnSoftCoralContainer,
    outline = OutlineCalm
)

private val DarkColors = darkColorScheme(
    primary = MintTeal,
    onPrimary = NightCanvas,
    primaryContainer = MintTealContainer,
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFA3E635),
    onSecondary = NightCanvas,
    secondaryContainer = Color(0xFF284108),
    onSecondaryContainer = Color(0xFFECFCCB),
    tertiary = NightAmber,
    onTertiary = NightCanvas,
    tertiaryContainer = NightAmberContainer,
    onTertiaryContainer = Color(0xFFFEF3C7),
    background = NightCanvas,
    onBackground = NightInk,
    surface = NightSurface,
    onSurface = NightInk,
    surfaceVariant = NightSurfaceHigh,
    onSurfaceVariant = NightInkMuted,
    error = Color(0xFFFB923C),
    onError = NightCanvas,
    errorContainer = Color(0xFF7C2D12),
    onErrorContainer = Color(0xFFFFEDD5),
    outline = NightOutline
)

private val ZehnYarShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

@Composable
fun ZehnYarTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    isRtl: Boolean = true,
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

    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = ZehnYarTypography,
            shapes = ZehnYarShapes,
            content = content
        )
    }
}
