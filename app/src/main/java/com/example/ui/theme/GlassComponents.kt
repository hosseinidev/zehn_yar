package com.example.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * High-performance Liquid Glass ambient backdrop rendered via drawWithCache so GPU shaders
 * never allocate or lag during LazyColumn scrolling or animations.
 */
@Composable
fun LiquidAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val baseBg = MaterialTheme.colorScheme.background
    val orbPrimary = MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.20f else 0.14f)
    val orbSecondary = MaterialTheme.colorScheme.secondary.copy(alpha = if (isDark) 0.16f else 0.12f)
    val orbTertiary = MaterialTheme.colorScheme.tertiary.copy(alpha = if (isDark) 0.15f else 0.10f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg)
            .drawWithCache {
                val r1 = size.minDimension * 0.72f
                val r2 = size.minDimension * 0.65f
                val r3 = size.minDimension * 0.58f
                val brush1 = Brush.radialGradient(
                    colors = listOf(orbPrimary, Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.12f),
                    radius = r1
                )
                val brush2 = Brush.radialGradient(
                    colors = listOf(orbSecondary, Color.Transparent),
                    center = Offset(size.width * 0.12f, size.height * 0.48f),
                    radius = r2
                )
                val brush3 = Brush.radialGradient(
                    colors = listOf(orbTertiary, Color.Transparent),
                    center = Offset(size.width * 0.75f, size.height * 0.88f),
                    radius = r3
                )
                onDrawBehind {
                    drawRect(brush = brush1)
                    drawRect(brush = brush2)
                    drawRect(brush = brush3)
                }
            },
        content = content
    )
}

@Composable
fun liquidGlassBorder(
    accentColor: Color? = null,
    width: Dp = 1.dp
): BorderStroke {
    val isDark = isSystemInDarkTheme()
    val highlight = if (isDark) Color.White.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.85f)
    val mid = accentColor?.copy(alpha = if (isDark) 0.34f else 0.25f)
        ?: MaterialTheme.colorScheme.outline.copy(alpha = if (isDark) 0.28f else 0.32f)
    val tail = if (isDark) Color.White.copy(alpha = 0.08f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)

    return BorderStroke(
        width = width,
        brush = Brush.linearGradient(colors = listOf(highlight, mid, tail))
    )
}

@Composable
fun liquidGlassContainerBrush(
    accentColor: Color? = null,
    elevated: Boolean = false
): Brush {
    val isDark = isSystemInDarkTheme()
    val surface = MaterialTheme.colorScheme.surface
    val topAlpha = when {
        isDark && elevated -> 0.78f
        isDark -> 0.66f
        elevated -> 0.88f
        else -> 0.76f
    }
    val bottomAlpha = when {
        isDark && elevated -> 0.62f
        isDark -> 0.50f
        elevated -> 0.74f
        else -> 0.62f
    }
    val topTint = if (accentColor != null) {
        accentColor.copy(alpha = if (isDark) 0.14f else 0.08f)
    } else {
        surface.copy(alpha = topAlpha)
    }
    return Brush.linearGradient(
        colors = listOf(
            if (accentColor != null) topTint else surface.copy(alpha = topAlpha),
            surface.copy(alpha = bottomAlpha)
        )
    )
}

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    accentColor: Color? = null,
    elevated: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val border = liquidGlassBorder(accentColor = accentColor)
    val bgBrush = liquidGlassContainerBrush(accentColor = accentColor, elevated = elevated)
    val interactionSource = remember { MutableInteractionSource() }

    Surface(
        shape = shape,
        color = Color.Transparent,
        border = border,
        tonalElevation = 0.dp,
        shadowElevation = if (elevated) 6.dp else 1.dp,
        modifier = modifier
            .clip(shape)
            .background(bgBrush, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(),
                        role = Role.Button,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
    ) {
        Column(content = content)
    }
}

@Composable
fun LiquidGlassPill(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val bg = when {
        selected -> color.copy(alpha = if (isDark) 0.34f else 0.18f)
        else -> MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.56f else 0.70f)
    }
    val border = if (selected) {
        BorderStroke(1.25.dp, color.copy(alpha = 0.72f))
    } else {
        liquidGlassBorder()
    }
    val shape = RoundedCornerShape(50)

    Surface(
        shape = shape,
        color = bg,
        border = border,
        modifier = modifier
            .clip(shape)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            content = content
        )
    }
}
