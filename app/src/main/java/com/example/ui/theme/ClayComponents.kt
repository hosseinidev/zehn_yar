package com.example.ui.theme

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun isClayDarkTheme(): Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f

/**
 * Ensures any accent/category color stays readable against light or dark clay surfaces.
 */
@Composable
fun readableClayAccent(color: Color): Color {
    val isDark = isClayDarkTheme()
    return if (isDark && color.luminance() < 0.35f) {
        lerp(color, Color.White, 0.50f)
    } else if (!isDark && color.luminance() > 0.65f) {
        lerp(color, Color.Black, 0.42f)
    } else {
        color
    }
}

/**
 * Picks high-contrast ink/icon color on any solid clay badge or container background.
 */
fun clayContentColorOn(background: Color): Color =
    if (background.luminance() > 0.42f) ClayInkPrimary else Color.White

/**
 * High-performance Claymorphism shadow + matte highlight modifier (60fps, zero heavy blur).
 */
@Composable
fun Modifier.clayElevation(
    shape: Shape,
    elevation: Dp = 10.dp,
    lightShadowColor: Color = if (isClayDarkTheme()) ClayDarkShadow else ClayLightShadow,
    spotAlpha: Float = if (isClayDarkTheme()) 0.52f else 0.42f,
    ambientAlpha: Float = if (isClayDarkTheme()) 0.42f else 0.28f
): Modifier = this.graphicsLayer {
    this.shape = shape
    this.clip = false
    this.shadowElevation = elevation.toPx()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        this.ambientShadowColor = lightShadowColor.copy(alpha = ambientAlpha)
        this.spotShadowColor = lightShadowColor.copy(alpha = spotAlpha)
    }
}

/**
 * Soft inner rim border giving clay cards their signature puffy tactile edge.
 */
@Composable
fun clayBorder(
    accentColor: Color? = null,
    width: Dp = 1.dp,
    isHero: Boolean = false
): BorderStroke {
    val isDark = isClayDarkTheme()
    val topRim = when {
        isHero -> Color.White.copy(alpha = 0.38f)
        isDark -> Color.White.copy(alpha = 0.22f)
        else -> Color.White.copy(alpha = 0.96f)
    }
    val midRim = when {
        isHero -> Color(0xFFB3A6F8).copy(alpha = 0.25f)
        accentColor != null -> accentColor.copy(alpha = if (isDark) 0.32f else 0.24f)
        isDark -> Color.White.copy(alpha = 0.06f)
        else -> ClayLightOutline.copy(alpha = 0.45f)
    }
    val bottomRim = when {
        isHero -> ClayVioletDeep.copy(alpha = 0.45f)
        isDark -> Color.Black.copy(alpha = 0.28f)
        else -> ClayLightShadow.copy(alpha = 0.22f)
    }
    return BorderStroke(
        width = width,
        brush = Brush.verticalGradient(listOf(topRim, midRim, bottomRim))
    )
}

/**
 * Calm matte cream-lavender canvas (Light) or deep midnight lavender canvas (Dark).
 * Zero neon gradients or icy blues.
 */
@Composable
fun ClayAmbientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val topColor = if (isDark) Color(0xFF1A172A) else ClayLightCanvasSoft
    val midColor = if (isDark) ClayDarkCanvas else ClayLightCanvas
    val bottomColor = if (isDark) Color(0xFF151321) else Color(0xFFEEE9F8)
    val warmGlow = if (isDark) ClayVioletDark.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.45f)
    val mintWhisper = if (isDark) ClayMintDark.copy(alpha = 0.05f) else ClayMintContainer.copy(alpha = 0.32f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(midColor)
            .drawWithCache {
                val baseGrad = Brush.verticalGradient(listOf(topColor, midColor, bottomColor))
                val topOrb = Brush.radialGradient(
                    colors = listOf(warmGlow, Color.Transparent),
                    center = Offset(size.width * 0.85f, size.height * 0.08f),
                    radius = size.minDimension * 0.85f
                )
                val bottomOrb = Brush.radialGradient(
                    colors = listOf(mintWhisper, Color.Transparent),
                    center = Offset(size.width * 0.14f, size.height * 0.90f),
                    radius = size.minDimension * 0.65f
                )
                onDrawBehind {
                    drawRect(brush = baseGrad)
                    drawRect(brush = topOrb)
                    drawRect(brush = bottomOrb)
                }
            }
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
            content()
        }
    }
}

/**
 * Signature 3D Soft Tactile Clay card with puffy rounded corners, tinted soft outer shadow,
 * subtle inner top rim highlight, and optional spring press physics.
 */
@Composable
fun ClayCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(26.dp),
    containerColor: Color? = null,
    accentColor: Color? = null,
    elevated: Boolean = false,
    shadowElevation: Dp = if (elevated) 12.dp else 8.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.968f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "clay_card_scale"
    )
    val animatedElevation by animateFloatAsState(
        targetValue = if (pressed && onClick != null) (shadowElevation.value * 0.45f) else shadowElevation.value,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "clay_card_elevation"
    )

    val baseSurface = containerColor ?: when {
        isDark && elevated -> ClayDarkSurfaceHigh
        isDark -> ClayDarkSurface
        elevated -> ClayLightSurfacePure
        else -> ClayLightSurface
    }
    val resolvedSurface = if (accentColor != null) {
        accentColor.copy(alpha = if (isDark) 0.14f else 0.08f).compositeOver(baseSurface)
    } else {
        baseSurface
    }
    val contentColor = if (resolvedSurface.luminance() < 0.4f) ClayDarkInk else ClayInkPrimary
    val topHighlight = if (isDark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.90f)
    val bottomTint = if (isDark) Color.Black.copy(alpha = 0.22f) else ClayLightShadow.copy(alpha = 0.14f)
    val border = clayBorder(accentColor = accentColor, width = if (elevated) 1.3.dp else 1.dp)
    val shadowColor = accentColor?.let {
        if (isDark) ClayDarkShadow else lerp(ClayLightShadow, it, 0.22f)
    } ?: if (isDark) ClayDarkShadow else ClayLightShadow

    Surface(
        shape = shape,
        color = resolvedSurface,
        contentColor = contentColor,
        border = border,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.shape = shape
                this.clip = false
                this.shadowElevation = animatedElevation.dp.toPx()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    this.ambientShadowColor = shadowColor.copy(alpha = if (isDark) 0.44f else 0.28f)
                    this.spotShadowColor = shadowColor.copy(alpha = if (isDark) 0.54f else 0.40f)
                }
            }
            .clip(shape)
            .drawWithCache {
                val topSheen = Brush.verticalGradient(
                    colors = listOf(topHighlight, Color.Transparent),
                    startY = 0f,
                    endY = (size.height * 0.28f).coerceAtLeast(22f)
                )
                val bottomShade = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, bottomTint),
                    startY = (size.height * 0.72f).coerceAtLeast(0f),
                    endY = size.height
                )
                onDrawBehind {
                    drawRect(brush = topSheen)
                    drawRect(brush = bottomShade)
                }
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(),
                        role = Role.Button,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClick()
                        }
                    )
                } else {
                    Modifier
                }
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Column(content = content)
        }
    }
}

/**
 * Signature matte Violet-Indigo hero clay card (matching the approved "اقدام بعدی" focal card).
 */
@Composable
fun ClayHeroCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val heroTop = if (isDark) Color(0xFF705FD8) else Color(0xFF8675EB)
    val heroBottom = if (isDark) ClayVioletDarkHero else ClayVioletPressed
    val heroShadow = if (isDark) Color(0xFF1A1242) else ClayViolet
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.972f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "clay_hero_scale"
    )
    val animatedElevation by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 6f else 14f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "clay_hero_elevation"
    )

    Surface(
        shape = shape,
        color = Color.Transparent,
        contentColor = Color.White,
        border = clayBorder(width = 1.2.dp, isHero = true),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.shape = shape
                this.clip = false
                this.shadowElevation = animatedElevation.dp.toPx()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    this.ambientShadowColor = heroShadow.copy(alpha = if (isDark) 0.48f else 0.34f)
                    this.spotShadowColor = heroShadow.copy(alpha = if (isDark) 0.62f else 0.48f)
                }
            }
            .clip(shape)
            .drawWithCache {
                val bodyGrad = Brush.verticalGradient(listOf(heroTop, heroBottom))
                val topRim = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.24f), Color.Transparent),
                    startY = 0f,
                    endY = (size.height * 0.34f).coerceAtLeast(32f)
                )
                val softHighlightOrb = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = 0.14f), Color.Transparent),
                    center = Offset(size.width * 0.18f, size.height * 0.15f),
                    radius = size.maxDimension * 0.65f
                )
                onDrawBehind {
                    drawRect(brush = bodyGrad)
                    drawRect(brush = softHighlightOrb)
                    drawRect(brush = topRim)
                }
            }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(color = Color.White.copy(alpha = 0.25f)),
                        role = Role.Button,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClick()
                        }
                    )
                } else {
                    Modifier
                }
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(content = content)
        }
    }
}

/**
 * Recessed clay inset well for search bars, assistant input field, progress tracks, and quick status trays.
 */
@Composable
fun ClayInsetWell(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    containerColor: Color? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val bg = containerColor ?: if (isDark) ClayDarkInsetWell else ClayLightInsetWell
    val innerTopShadow = if (isDark) Color.Black.copy(alpha = 0.42f) else ClayLightShadowStrong.copy(alpha = 0.30f)
    val innerBottomRim = if (isDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.85f)
    val wellContentColor = if (isDark) ClayDarkInk else ClayInkPrimary

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg, shape)
            .drawWithCache {
                val topInner = Brush.verticalGradient(
                    colors = listOf(innerTopShadow, Color.Transparent),
                    startY = 0f,
                    endY = 14.dp.toPx().coerceAtMost(size.height * 0.55f)
                )
                val bottomInner = Brush.verticalGradient(
                    colors = listOf(Color.Transparent, innerBottomRim),
                    startY = (size.height - 6.dp.toPx()).coerceAtLeast(0f),
                    endY = size.height
                )
                val rimStroke = Stroke(width = 1.dp.toPx())
                val outline = shape.createOutline(size, layoutDirection, this)
                val rimBrush = Brush.verticalGradient(listOf(innerTopShadow.copy(alpha = 0.45f), innerBottomRim))
                onDrawWithContent {
                    drawRect(brush = topInner)
                    drawRect(brush = bottomInner)
                    drawContent()
                    drawOutline(
                        outline = outline,
                        brush = rimBrush,
                        style = rimStroke
                    )
                }
            }
    ) {
        CompositionLocalProvider(LocalContentColor provides wellContentColor) {
            content()
        }
    }
}

/**
 * Tactile rounded clay pill/chip. Selected renders as raised Violet clay with crisp white text;
 * unselected renders as soft raised white/midnight clay.
 */
@Composable
fun ClayPill(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
    minHeight: Dp = 42.dp,
    content: @Composable RowScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled && onClick != null) 0.94f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "clay_pill_scale"
    )
    val baseElevation = if (!enabled) 0f else if (selected) 9f else 5f
    val animatedElevation by animateFloatAsState(
        targetValue = if (pressed && enabled && onClick != null) (baseElevation * 0.38f) else baseElevation,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "clay_pill_elevation"
    )

    val selectedBg = if (isDark && color == ClayVioletDark) Color(0xFF7563DC) else color
    val targetBg = when {
        !enabled -> if (isDark) ClayDarkSurfaceHigh.copy(alpha = 0.55f) else ClayLightInsetWell.copy(alpha = 0.85f)
        selected -> selectedBg
        isDark -> ClayDarkSurfaceHigh
        else -> ClayLightSurfacePure
    }
    val bg by animateColorAsState(targetValue = targetBg, label = "clay_pill_bg")

    val pillContentColor = when {
        !enabled -> if (isDark) ClayDarkInkMuted.copy(alpha = 0.55f) else ClayInkMuted.copy(alpha = 0.62f)
        selected -> clayContentColorOn(selectedBg)
        isDark -> ClayDarkInk
        else -> ClayInkPrimary
    }
    val border = if (selected && enabled) {
        clayBorder(width = 1.dp, isHero = true)
    } else {
        clayBorder(width = 1.dp)
    }
    val shadowCol = if (selected && enabled) selectedBg else if (isDark) ClayDarkShadow else ClayLightShadow
    val shape = RoundedCornerShape(50)

    Surface(
        shape = shape,
        color = bg,
        contentColor = pillContentColor,
        border = border,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .heightIn(min = minHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.shape = shape
                this.clip = false
                this.shadowElevation = animatedElevation.dp.toPx()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    this.ambientShadowColor = shadowCol.copy(alpha = if (isDark) 0.36f else 0.24f)
                    this.spotShadowColor = shadowCol.copy(alpha = if (isDark) 0.48f else 0.36f)
                }
            }
            .clip(shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        enabled = enabled,
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(
                            color = if (selected) Color.White.copy(alpha = 0.28f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        ),
                        role = Role.Button,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onClick()
                        }
                    )
                } else {
                    Modifier
                }
            )
            .semantics {
                this.selected = selected
                if (!enabled) {
                    disabled()
                }
            }
    ) {
        CompositionLocalProvider(LocalContentColor provides pillContentColor) {
            Row(
                modifier = Modifier.padding(contentPadding),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

/**
 * Core tactile Clay button supporting Violet primary, White pill (for hero cards), and Tonal soft styles.
 */
@Composable
fun ClayButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = ClayViolet,
    contentColor: Color = Color.White,
    shape: Shape = RoundedCornerShape(50),
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    shadowElevation: Dp = 8.dp,
    isLightPill: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.945f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "clay_button_scale"
    )
    val animatedElevation by animateFloatAsState(
        targetValue = if (!enabled) 0f else if (pressed) (shadowElevation.value * 0.35f) else shadowElevation.value,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "clay_button_elevation"
    )
    val effectiveBg = if (enabled) containerColor else (if (isDark) ClayDarkSurfaceBright else ClayLightInsetWell)
    val effectiveFg = if (enabled) contentColor else (if (isDark) ClayDarkInkMuted else ClayInkMuted)
    val shadowCol = if (isLightPill) Color(0xFF45369E) else if (isDark) ClayDarkShadow else effectiveBg

    Surface(
        shape = shape,
        color = effectiveBg,
        contentColor = effectiveFg,
        border = clayBorder(width = 1.dp, isHero = !isLightPill && effectiveBg.luminance() < 0.45f),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.shape = shape
                this.clip = false
                this.shadowElevation = animatedElevation.dp.toPx()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    this.ambientShadowColor = shadowCol.copy(alpha = if (isDark) 0.36f else 0.24f)
                    this.spotShadowColor = shadowCol.copy(alpha = if (isDark) 0.48f else 0.34f)
                }
            }
            .clip(shape)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(
                    color = if (isLightPill) ClayViolet.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.26f)
                ),
                role = Role.Button,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClick()
                }
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides effectiveFg) {
            Row(
                modifier = Modifier.padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

@Composable
fun ClayPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color = Color.White,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val effectiveContainer = containerColor ?: if (isDark) ClayVioletDarkHero else ClayViolet
    ClayButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        containerColor = effectiveContainer,
        contentColor = contentColor,
        contentPadding = contentPadding,
        content = content
    )
}

@Composable
fun ClayWhitePillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 11.dp),
    content: @Composable RowScope.() -> Unit
) {
    ClayButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        containerColor = Color.White,
        contentColor = ClayVioletDeep,
        shadowElevation = 7.dp,
        isLightPill = true,
        contentPadding = contentPadding,
        content = content
    )
}

@Composable
fun ClayTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color? = null,
    contentColor: Color? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val bg = containerColor ?: if (isDark) ClayDarkSurfaceHigh else ClayLightSurfacePure
    val fg = contentColor ?: if (isDark) ClayDarkInk else ClayInkPrimary
    ClayButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        containerColor = bg,
        contentColor = fg,
        shadowElevation = 5.dp,
        contentPadding = contentPadding,
        content = content
    )
}

/**
 * Signature raised puffy colored clay dot badge (Mint, Peach, Violet, Coral) shown beside task rows.
 */
@Composable
fun ClayDotBadge(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    icon: ImageVector? = null,
    contentDescription: String? = null
) {
    val isDark = isClayDarkTheme()
    val topLight = lerp(color, Color.White, 0.36f)
    val bottomShade = lerp(color, Color.Black, 0.14f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                this.shape = CircleShape
                this.clip = false
                this.shadowElevation = 5.dp.toPx()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    this.ambientShadowColor = color.copy(alpha = if (isDark) 0.45f else 0.35f)
                    this.spotShadowColor = color.copy(alpha = if (isDark) 0.60f else 0.46f)
                }
            }
            .clip(CircleShape)
            .drawWithCache {
                val sphere = Brush.radialGradient(
                    colors = listOf(topLight, color, bottomShade),
                    center = Offset(this.size.width * 0.34f, this.size.height * 0.28f),
                    radius = this.size.maxDimension * 0.85f
                )
                onDrawBehind {
                    drawCircle(brush = sphere)
                    drawCircle(
                        color = Color.White.copy(alpha = 0.55f),
                        radius = this.size.minDimension * 0.14f,
                        center = Offset(this.size.width * 0.34f, this.size.height * 0.28f)
                    )
                }
            }
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = clayContentColorOn(color),
                modifier = Modifier.size(size * 0.56f)
            )
        }
    }
}

/**
 * Raised puffy colored clay circle badge with arbitrary centered composable content.
 */
@Composable
fun ClayDotBadge(
    color: Color,
    size: Dp = 40.dp,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = isClayDarkTheme()
    val topLight = lerp(color, Color.White, 0.36f)
    val bottomShade = lerp(color, Color.Black, 0.14f)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                this.shape = CircleShape
                this.clip = false
                this.shadowElevation = 5.dp.toPx()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    this.ambientShadowColor = color.copy(alpha = if (isDark) 0.45f else 0.35f)
                    this.spotShadowColor = color.copy(alpha = if (isDark) 0.60f else 0.46f)
                }
            }
            .clip(CircleShape)
            .drawWithCache {
                val sphere = Brush.radialGradient(
                    colors = listOf(topLight, color, bottomShade),
                    center = Offset(this.size.width * 0.34f, this.size.height * 0.28f),
                    radius = this.size.maxDimension * 0.85f
                )
                onDrawBehind {
                    drawCircle(brush = sphere)
                    drawCircle(
                        color = Color.White.copy(alpha = 0.50f),
                        radius = this.size.minDimension * 0.14f,
                        center = Offset(this.size.width * 0.34f, this.size.height * 0.28f)
                    )
                }
            }
    ) {
        CompositionLocalProvider(LocalContentColor provides clayContentColorOn(color)) {
            content()
        }
    }
}

data class ClayDockItem(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val testTag: String,
    val onClick: () -> Unit
)

/**
 * Floating tactile Clay bottom capsule dock with an accompanying circular Violet clay '+' FAB.
 * In RTL, the dock occupies the leading/right space and '+' sits cleanly on the trailing/left side.
 */
@Composable
fun ClayBottomDock(
    items: List<ClayDockItem>,
    onFabClick: () -> Unit,
    fabContentDescription: String,
    fabTestTag: String = "main_fab_quick_add",
    showFab: Boolean = true,
    windowInsets: WindowInsets = WindowInsets.navigationBars,
    modifier: Modifier = Modifier
) {
    val isDark = isClayDarkTheme()
    val haptic = LocalHapticFeedback.current
    val dockBg = if (isDark) Color(0xFF26223A) else Color(0xFFFAF8FF)
    val activeViolet = if (isDark) ClayVioletDarkHero else ClayViolet
    val fontScale = LocalDensity.current.fontScale
    val fabInteraction = remember { MutableInteractionSource() }
    val fabPressed by fabInteraction.collectIsPressedAsState()
    val fabScale by animateFloatAsState(
        targetValue = if (fabPressed) 0.90f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "clay_fab_scale"
    )
    val fabElevation by animateFloatAsState(
        targetValue = if (fabPressed) 6f else 14f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "clay_fab_elevation"
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(windowInsets)
    ) {
        val isCompact = maxWidth < 360.dp || fontScale > 1.15f
        val isVeryTight = maxWidth < 340.dp && fontScale >= 1.25f
        val outerHorizontal = if (isCompact) 8.dp else 12.dp
        val dockFabGap = if (isCompact) 6.dp else 10.dp
        val fabSize = if (isCompact) 50.dp else 58.dp
        val fabIconSize = if (isCompact) 24.dp else 28.dp
        val dockShape = RoundedCornerShape(if (isCompact) 26.dp else 30.dp)
        val itemShape = RoundedCornerShape(if (isCompact) 20.dp else 24.dp)
        val dockInnerH = if (isCompact) 4.dp else 6.dp
        val dockInnerV = if (isCompact) 4.dp else 6.dp
        val itemGap = if (isCompact) 2.dp else 4.dp
        val itemPadH = if (isCompact) 2.dp else 4.dp
        val itemPadV = if (isCompact) 4.dp else 6.dp
        val iconSize = if (isCompact) 18.dp else 21.dp
        val iconTextGap = if (isCompact) 1.dp else 2.dp
        val labelFontSize = when {
            isVeryTight -> 9.sp
            isCompact -> 10.sp
            else -> 11.sp
        }
        val labelLineHeight = (labelFontSize.value + 3f).sp

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = outerHorizontal, end = outerHorizontal, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dockFabGap)
        ) {
            Surface(
                shape = dockShape,
                color = dockBg,
                contentColor = if (isDark) ClayDarkInk else ClayInkPrimary,
                border = clayBorder(width = 1.dp),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer {
                        this.shape = dockShape
                        this.clip = false
                        this.shadowElevation = 14.dp.toPx()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            val s = if (isDark) ClayDarkShadow else ClayLightShadow
                            this.ambientShadowColor = s.copy(alpha = if (isDark) 0.45f else 0.30f)
                            this.spotShadowColor = s.copy(alpha = if (isDark) 0.60f else 0.44f)
                        }
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = dockInnerH, vertical = dockInnerV),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(itemGap)
                ) {
                    items.forEach { item ->
                        val pillBg by animateColorAsState(
                            targetValue = if (item.selected) activeViolet else Color.Transparent,
                            label = "dock_item_bg"
                        )
                        val itemFg by animateColorAsState(
                            targetValue = if (item.selected) Color.White else if (isDark) ClayDarkInkMuted else ClayInkMuted,
                            label = "dock_item_fg"
                        )
                        val itemInteraction = remember { MutableInteractionSource() }
                        val itemPressed by itemInteraction.collectIsPressedAsState()
                        val itemScale by animateFloatAsState(
                            targetValue = when {
                                itemPressed -> 0.92f
                                item.selected -> 1.02f
                                else -> 1f
                            },
                            animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
                            label = "dock_item_scale"
                        )
                        val itemElevation by animateFloatAsState(
                            targetValue = if (item.selected && !itemPressed) 8f else if (item.selected) 3f else 0f,
                            animationSpec = spring(stiffness = Spring.StiffnessMedium),
                            label = "dock_item_elevation"
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .graphicsLayer {
                                    scaleX = itemScale
                                    scaleY = itemScale
                                    if (item.selected) {
                                        this.shape = itemShape
                                        this.clip = false
                                        this.shadowElevation = itemElevation.dp.toPx()
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                            this.spotShadowColor = activeViolet.copy(alpha = 0.42f)
                                            this.ambientShadowColor = activeViolet.copy(alpha = 0.28f)
                                        }
                                    }
                                }
                                .clip(itemShape)
                                .background(pillBg, itemShape)
                                .clickable(
                                    interactionSource = itemInteraction,
                                    indication = androidx.compose.material3.ripple(
                                        color = if (item.selected) Color.White.copy(alpha = 0.25f) else activeViolet.copy(alpha = 0.16f)
                                    ),
                                    role = Role.Tab,
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        item.onClick()
                                    }
                                )
                                .semantics {
                                    selected = item.selected
                                    contentDescription = item.label
                                }
                                .testTag(item.testTag)
                                .padding(horizontal = itemPadH, vertical = itemPadV)
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = item.icon,
                                    contentDescription = null,
                                    tint = itemFg,
                                    modifier = Modifier.size(iconSize)
                                )
                                Spacer(Modifier.height(iconTextGap))
                                Text(
                                    text = item.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = labelFontSize,
                                        lineHeight = labelLineHeight,
                                        letterSpacing = 0.sp
                                    ),
                                    fontWeight = if (item.selected) FontWeight.Bold else FontWeight.Medium,
                                    color = itemFg,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (showFab) {
                // Puffy circular Violet clay quick-add '+' FAB
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    contentColor = Color.White,
                    border = clayBorder(width = 1.2.dp, isHero = true),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .size(fabSize)
                        .graphicsLayer {
                            scaleX = fabScale
                            scaleY = fabScale
                            this.shape = CircleShape
                            this.clip = false
                            this.shadowElevation = fabElevation.dp.toPx()
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                this.ambientShadowColor = activeViolet.copy(alpha = 0.36f)
                                this.spotShadowColor = activeViolet.copy(alpha = 0.56f)
                            }
                        }
                        .clip(CircleShape)
                        .drawWithCache {
                            val sphere = Brush.radialGradient(
                                colors = listOf(Color(0xFF9686F4), activeViolet, ClayVioletDeep),
                                center = Offset(size.width * 0.34f, size.height * 0.28f),
                                radius = size.maxDimension * 0.85f
                            )
                            onDrawBehind { drawCircle(brush = sphere) }
                        }
                        .clickable(
                            interactionSource = fabInteraction,
                            indication = androidx.compose.material3.ripple(color = Color.White.copy(alpha = 0.30f)),
                            role = Role.Button,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onFabClick()
                            }
                        )
                        .testTag(fabTestTag)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = fabContentDescription,
                            tint = Color.White,
                            modifier = Modifier.size(fabIconSize)
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClayTopBarColors(): TopAppBarColors {
    val isDark = isClayDarkTheme()
    return TopAppBarDefaults.topAppBarColors(
        containerColor = if (isDark) ClayDarkCanvas else ClayLightCanvas,
        scrolledContainerColor = if (isDark) ClayDarkSurface else ClayLightSurface,
        titleContentColor = if (isDark) ClayDarkInk else ClayInkPrimary,
        navigationIconContentColor = if (isDark) ClayDarkInk else ClayInkPrimary,
        actionIconContentColor = if (isDark) ClayDarkInk else ClayInkPrimary
    )
}

@Composable
fun ClaySheetContainerColor(): Color =
    if (isClayDarkTheme()) ClayDarkSurface else ClayLightSurface
