package com.example.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
private fun isGlassDarkTheme(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

/**
 * High-performance Liquid Glass ambient backdrop rendered via drawWithCache so GPU shaders
 * stay responsive while giving translucent frosted glass cards colorful light to refract.
 */
@Composable
fun LiquidAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = isGlassDarkTheme()
    val baseBg = MaterialTheme.colorScheme.background
    val deepTop = if (isDark) Color(0xFF0A142D) else Color(0xFFE7EFFD)
    val deepMid = if (isDark) Color(0xFF070E20) else Color(0xFFF3F7FE)
    val deepBottom = if (isDark) Color(0xFF0C1830) else Color(0xFFE4F2F4)

    val orbPrimary = if (isDark) Color(0xFF3B82F6).copy(alpha = 0.28f) else Color(0xFF60A5FA).copy(alpha = 0.24f)
    val orbSecondary = if (isDark) Color(0xFF14B8A6).copy(alpha = 0.22f) else Color(0xFF2DD4BF).copy(alpha = 0.20f)
    val orbTertiary = if (isDark) Color(0xFF8B5CF6).copy(alpha = 0.22f) else Color(0xFFA78BFA).copy(alpha = 0.18f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBg)
            .drawWithCache {
                val backdrop = Brush.verticalGradient(colors = listOf(deepTop, deepMid, deepBottom))
                val r1 = size.minDimension * 0.78f
                val r2 = size.minDimension * 0.70f
                val r3 = size.minDimension * 0.64f
                val brush1 = Brush.radialGradient(
                    colors = listOf(orbPrimary, Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.10f),
                    radius = r1
                )
                val brush2 = Brush.radialGradient(
                    colors = listOf(orbSecondary, Color.Transparent),
                    center = Offset(size.width * 0.10f, size.height * 0.45f),
                    radius = r2
                )
                val brush3 = Brush.radialGradient(
                    colors = listOf(orbTertiary, Color.Transparent),
                    center = Offset(size.width * 0.78f, size.height * 0.86f),
                    radius = r3
                )
                onDrawBehind {
                    drawRect(brush = backdrop)
                    drawRect(brush = brush1)
                    drawRect(brush = brush2)
                    drawRect(brush = brush3)
                }
            }
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            content()
        }
    }
}

/**
 * Ensures any accent/category color remains clearly readable when rendered as text on dark glass.
 */
@Composable
fun readableAccentColor(color: Color): Color {
    val isDark = isGlassDarkTheme()
    return if (isDark && color.luminance() < 0.35f) {
        lerp(color, Color.White, 0.48f)
    } else if (!isDark && color.luminance() > 0.65f) {
        lerp(color, Color.Black, 0.38f)
    } else {
        color
    }
}

/**
 * Specular glass bevel border catching light along the upper-leading rim and refracting softly below.
 */
@Composable
fun liquidGlassBorder(
    accentColor: Color? = null,
    width: Dp = 1.dp
): BorderStroke {
    val isDark = isGlassDarkTheme()
    val specularTop = if (isDark) Color.White.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.96f)
    val mid = accentColor?.copy(alpha = if (isDark) 0.42f else 0.34f)
        ?: if (isDark) Color(0xFF93C5FD).copy(alpha = 0.24f) else Color(0xFF94A3B8).copy(alpha = 0.32f)
    val tail = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.55f)

    return BorderStroke(
        width = width,
        brush = Brush.linearGradient(colors = listOf(specularTop, mid, tail))
    )
}

@Composable
fun liquidGlassContainerBrush(
    accentColor: Color? = null,
    elevated: Boolean = false
): Brush {
    val isDark = isGlassDarkTheme()
    val baseSurface = MaterialTheme.colorScheme.surface
    val topAlpha = when {
        isDark && elevated -> 0.84f
        isDark -> 0.72f
        elevated -> 0.90f
        else -> 0.78f
    }
    val bottomAlpha = when {
        isDark && elevated -> 0.68f
        isDark -> 0.56f
        elevated -> 0.76f
        else -> 0.64f
    }
    val specularSheen = if (isDark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.42f)
    val topBase = if (accentColor != null) {
        accentColor.copy(alpha = if (isDark) 0.16f else 0.10f)
            .compositeOver(baseSurface)
            .copy(alpha = topAlpha)
    } else {
        specularSheen.compositeOver(baseSurface).copy(alpha = topAlpha)
    }
    val midBase = baseSurface.copy(alpha = (topAlpha + bottomAlpha) / 2f)
    val bottomBase = if (accentColor != null) {
        accentColor.copy(alpha = if (isDark) 0.06f else 0.04f)
            .compositeOver(baseSurface)
            .copy(alpha = bottomAlpha)
    } else {
        baseSurface.copy(alpha = bottomAlpha)
    }

    return Brush.linearGradient(colors = listOf(topBase, midBase, bottomBase))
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
    val isDark = isGlassDarkTheme()
    val border = liquidGlassBorder(accentColor = accentColor, width = if (elevated) 1.25.dp else 1.dp)
    val bgBrush = liquidGlassContainerBrush(accentColor = accentColor, elevated = elevated)
    val interactionSource = remember { MutableInteractionSource() }
    val innerGloss = if (isDark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.55f)
    val cardContentColor = MaterialTheme.colorScheme.onSurface

    Surface(
        shape = shape,
        color = Color.Transparent,
        contentColor = cardContentColor,
        border = border,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .clip(shape)
            .background(bgBrush, shape)
            .drawWithCache {
                val glossBrush = Brush.verticalGradient(
                    colors = listOf(innerGloss, Color.Transparent),
                    startY = 0f,
                    endY = (size.height * 0.32f).coerceAtLeast(24f)
                )
                onDrawBehind {
                    drawRoundRect(
                        brush = glossBrush,
                        topLeft = Offset.Zero,
                        size = Size(size.width, (size.height * 0.34f).coerceAtLeast(28f)),
                        cornerRadius = CornerRadius(22.dp.toPx(), 22.dp.toPx())
                    )
                }
            }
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
        CompositionLocalProvider(LocalContentColor provides cardContentColor) {
            Column(content = content)
        }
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
    val isDark = isGlassDarkTheme()
    val pillAccent = readableAccentColor(color)
    val bg = when {
        selected -> color.copy(alpha = if (isDark) 0.32f else 0.16f)
            .compositeOver(MaterialTheme.colorScheme.surface)
            .copy(alpha = if (isDark) 0.88f else 0.92f)
        else -> MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.68f else 0.78f)
    }
    val pillContentColor = if (selected) {
        if (isDark) Color.White else pillAccent
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val border = if (selected) {
        BorderStroke(1.3.dp, pillAccent.copy(alpha = if (isDark) 0.85f else 0.65f))
    } else {
        liquidGlassBorder()
    }
    val shape = RoundedCornerShape(50)

    Surface(
        shape = shape,
        color = bg,
        contentColor = pillContentColor,
        border = border,
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides pillContentColor) {
            Box(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                content = content
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun liquidGlassTopBarColors(): TopAppBarColors {
    val isDark = isGlassDarkTheme()
    return TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.72f else 0.80f),
        scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.88f else 0.92f),
        titleContentColor = MaterialTheme.colorScheme.onSurface,
        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
        actionIconContentColor = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
fun liquidGlassSheetContainerColor(): Color {
    val isDark = isGlassDarkTheme()
    return MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.95f else 0.97f)
}
