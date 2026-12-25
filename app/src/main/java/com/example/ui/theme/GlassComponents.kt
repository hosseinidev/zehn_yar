package com.example.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Compatibility bridge forwarding all legacy Liquid Glass APIs directly to the Claymorphism
 * Design System so every screen and existing regression test seamlessly adopts Clay UI.
 */
@Composable
fun LiquidAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) = ClayAmbientBackground(modifier = modifier, content = content)

@Composable
fun readableAccentColor(color: Color): Color = readableClayAccent(color)

@Composable
fun liquidGlassBorder(
    accentColor: Color? = null,
    width: Dp = 1.dp
): BorderStroke = clayBorder(accentColor = accentColor, width = width)

@Composable
fun liquidGlassContainerBrush(
    accentColor: Color? = null,
    elevated: Boolean = false
): Brush {
    val isDark = isClayDarkTheme()
    val base = when {
        isDark && elevated -> ClayDarkSurfaceHigh
        isDark -> ClayDarkSurface
        elevated -> ClayLightSurfacePure
        else -> ClayLightSurface
    }
    val top = accentColor?.copy(alpha = if (isDark) 0.14f else 0.08f) ?: base
    return Brush.verticalGradient(colors = listOf(if (accentColor != null) top else base, base))
}

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    accentColor: Color? = null,
    elevated: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) = ClayCard(
    modifier = modifier,
    shape = shape,
    accentColor = accentColor,
    elevated = elevated,
    onClick = onClick,
    content = content
)

@Composable
fun LiquidGlassPill(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) = ClayPill(
    modifier = modifier,
    color = color,
    selected = selected,
    onClick = onClick
) {
    Box(contentAlignment = Alignment.Center, content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun liquidGlassTopBarColors(): TopAppBarColors = ClayTopBarColors()

@Composable
fun liquidGlassSheetContainerColor(): Color = ClaySheetContainerColor()
