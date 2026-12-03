package com.gpo.pilipala.feature.sources

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols

/**
 * True when the avatar sits at the window's right edge (the side rail docked on the right):
 * the avatar capsule expands leftward instead of rightward.
 */
internal val LocalAvatarMenuEnd = compositionLocalOf { false }

/** Cycles 跟随系统 (0) → 浅色 (1) → 深色 (2) → 跟随系统 (0). */
internal fun nextThemeMode(current: Int): Int = when (current) {
    0 -> 1
    1 -> 2
    else -> 0
}

internal fun themeModeLabel(mode: Int): String = when (mode) {
    1 -> "浅色模式"
    2 -> "深色模式"
    else -> "跟随系统"
}

internal fun themeModeShortLabel(mode: Int): String = when (mode) {
    1 -> "浅色"
    2 -> "深色"
    else -> "自动"
}

/**
 * Velocity-driven horizontal stretch/squash factor applied to the leading semicircle cap
 * during spring motion: stretching past 1 when opening fast and squashing below 1 on
 * collapse/rebound, resting cleanly at 1.
 */
internal fun liquidCapScale(edgeVelocityDpPerS: Float): Float =
    (1f + edgeVelocityDpPerS / 1700f).coerceIn(0.68f, 1.60f)

internal data class LiquidCapsuleMetrics(
    val totalWidthDp: Float,
    val capRadiusXDp: Float,
    val capCenterOffsetFromAnchorDp: Float,
)

internal fun computeLiquidCapsuleMetrics(
    progress: Float,
    edgeVelocityDpPerS: Float,
    minWidthDp: Float = 56f,
    maxWidthDp: Float = 317f,
): LiquidCapsuleMetrics {
    val r = minWidthDp / 2f
    val p = progress.coerceAtLeast(0f)
    val baseW = minWidthDp + (maxWidthDp - minWidthDp) * p
    val cx = (baseW - r).coerceAtLeast(r)
    val capRx = (r * liquidCapScale(edgeVelocityDpPerS)).coerceAtLeast(minWidthDp - cx)
    return LiquidCapsuleMetrics(
        totalWidthDp = cx + capRx,
        capRadiusXDp = capRx,
        capCenterOffsetFromAnchorDp = cx,
    )
}

/**
 * Convex C1 capsule whose anchor end is a fixed circle of radius `height / 2` and whose leading
 * end is a semi-ellipse with horizontal radius [capRadiusXDp] (vertically `height / 2`).
 * When [mirror] is true, the anchor sits on the right and the liquid leading cap sits on the left.
 */
private class LiquidCapsuleShape(
    private val capRadiusXDp: Float,
    private val mirror: Boolean,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = size.height / 2f
        val w = size.width
        val capRx = with(density) { capRadiusXDp.dp.toPx() }
            .coerceIn(0.01f, (w - r).coerceAtLeast(0.01f))
        val path = Path().apply {
            if (!mirror) {
                val rightCx = (w - capRx).coerceAtLeast(r)
                arcTo(
                    rect = Rect(0f, 0f, 2f * r, 2f * r),
                    startAngleDegrees = 90f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = true,
                )
                lineTo(rightCx, 0f)
                arcTo(
                    rect = Rect(rightCx - capRx, 0f, rightCx + capRx, 2f * r),
                    startAngleDegrees = -90f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false,
                )
            } else {
                val leftCx = capRx.coerceAtMost((w - r).coerceAtLeast(0f))
                val rightCx = (w - r).coerceAtLeast(leftCx)
                arcTo(
                    rect = Rect(leftCx - capRx, 0f, leftCx + capRx, 2f * r),
                    startAngleDegrees = 90f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = true,
                )
                lineTo(rightCx, 0f)
                arcTo(
                    rect = Rect(rightCx - r, 0f, rightCx + r, 2f * r),
                    startAngleDegrees = -90f,
                    sweepAngleDegrees = 180f,
                    forceMoveTo = false,
                )
            }
            close()
        }
        return Outline.Generic(path)
    }
}

private val CapsuleHeight = 56.dp
private val DefaultMenuWidth = 296.dp
private val ShadowPad = 12.dp
private val MaxStretchPad = 18.dp
private val ActionHeight = 40.dp
private val ActionIconSize = 20.dp

@Composable
internal fun AvatarCapsuleMenu(
    expanded: Boolean,
    dismissInstant: Boolean,
    size: Dp,
    slotSize: Dp,
    menuWidth: Dp?,
    onAvatar: () -> Unit,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val anim = remember { Animatable(0f) }
    val spatialSpec = if (expanded) {
        YoinMotion.defaultSpatialSpec<Float>()
    } else {
        YoinMotion.fastSpatialSpec<Float>()
    }
    LaunchedEffect(expanded, dismissInstant) {
        if (dismissInstant && !expanded) {
            anim.snapTo(0f)
        } else {
            anim.animateTo(
                targetValue = if (expanded) 1f else 0f,
                animationSpec = spatialSpec,
            )
        }
    }
    if (dismissInstant || (!expanded && anim.value <= 0.005f)) return

    val end = LocalAvatarMenuEnd.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val themeMode by AppSettings.themeMode.state.collectAsState()

    val targetW = (menuWidth ?: DefaultMenuWidth).coerceIn(248.dp, 460.dp)
    val progress = anim.value
    val travelDp = (targetW - CapsuleHeight).value
    val edgeVelocity = anim.velocity * travelDp
    val metrics = computeLiquidCapsuleMetrics(
        progress = progress,
        edgeVelocityDpPerS = edgeVelocity,
        minWidthDp = CapsuleHeight.value,
        maxWidthDp = targetW.value,
    )

    val anchorInset = (CapsuleHeight - slotSize) / 2
    val offsetPx = with(density) { (ShadowPad + anchorInset).roundToPx() }
    val capsuleShape = LiquidCapsuleShape(capRadiusXDp = metrics.capRadiusXDp, mirror = end)

    val themeReveal = ((progress - 0.10f) / 0.45f).coerceIn(0f, 1f)
    val settingsReveal = ((progress - 0.28f) / 0.45f).coerceIn(0f, 1f)
    val collapseReveal = ((progress - 0.35f) / 0.40f).coerceIn(0f, 1f)
    val capInset = (metrics.capRadiusXDp.dp - slotSize / 2).coerceAtLeast(anchorInset)

    val outerInteraction = remember { MutableInteractionSource() }
    val capsuleInteraction = remember { MutableInteractionSource() }

    Popup(
        alignment = if (end) Alignment.TopEnd else Alignment.TopStart,
        offset = IntOffset(if (end) offsetPx else -offsetPx, -offsetPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, clippingEnabled = false),
    ) {
        Box(
            Modifier
                .size(targetW + MaxStretchPad + ShadowPad * 2, CapsuleHeight + ShadowPad * 2)
                .clickable(interactionSource = outerInteraction, indication = null, onClick = onDismiss),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(ShadowPad),
                contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Surface(
                    modifier = Modifier
                        .width(metrics.totalWidthDp.dp)
                        .height(CapsuleHeight)
                        .clickable(interactionSource = capsuleInteraction, indication = null) {},
                    shape = capsuleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shadowElevation = (3f * progress.coerceIn(0f, 1f)).dp,
                ) {
                    Box(Modifier.fillMaxSize().clip(capsuleShape)) {
                        // Fixed-layout middle actions revealed cleanly as the leading cap sweeps past.
                        Row(
                            modifier = Modifier
                                .wrapContentWidth(align = if (end) Alignment.End else Alignment.Start, unbounded = true)
                                .width(targetW)
                                .fillMaxHeight()
                                .padding(horizontal = slotSize + anchorInset),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!end) {
                                ThemeCycleButton(
                                    themeMode = themeMode,
                                    reveal = themeReveal,
                                    onClick = {
                                        val next = nextThemeMode(themeMode)
                                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                        AppSettings.set(AppSettings.themeMode, next)
                                    },
                                )
                                SettingsCapsuleButton(reveal = settingsReveal, onClick = onSettings)
                            } else {
                                SettingsCapsuleButton(reveal = settingsReveal, onClick = onSettings)
                                ThemeCycleButton(
                                    themeMode = themeMode,
                                    reveal = themeReveal,
                                    onClick = {
                                        val next = nextThemeMode(themeMode)
                                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                        AppSettings.set(AppSettings.themeMode, next)
                                    },
                                )
                            }
                        }

                        // Collapse button rides concentric with the leading cap.
                        IconButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                onDismiss()
                            },
                            enabled = expanded && collapseReveal > 0.2f,
                            shapes = IconButtonDefaults.shapes(),
                            modifier = Modifier
                                .align(if (end) Alignment.CenterStart else Alignment.CenterEnd)
                                .padding(start = if (end) capInset else 0.dp, end = if (end) 0.dp else capInset)
                                .size(slotSize)
                                .graphicsLayer { alpha = collapseReveal },
                        ) {
                            Icon(
                                if (end) YoinSymbols.ChevronRight else YoinSymbols.ChevronLeft,
                                contentDescription = "收起",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        // Anchor avatar stays aligned with resting avatar, blossoms slightly on open, taps into 我的.
                        IconButton(
                            onClick = onAvatar,
                            shapes = IconButtonDefaults.shapes(),
                            modifier = Modifier
                                .align(if (end) Alignment.CenterEnd else Alignment.CenterStart)
                                .padding(horizontal = anchorInset)
                                .size(slotSize)
                                .graphicsLayer {
                                    val p = progress.coerceIn(0f, 1.12f)
                                    val sc = 1f + 0.04f * p
                                    scaleX = sc
                                    scaleY = sc
                                },
                        ) {
                            BilibiliAvatar(size)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemeCycleButton(
    themeMode: Int,
    reveal: Float,
    onClick: () -> Unit,
) {
    val enterFade = YoinMotion.defaultEffectsSpec<Float>()
    val exitFade = YoinMotion.fastEffectsSpec<Float>()
    val enterScale = YoinMotion.fastSpatialSpec<Float>()
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier
            .height(ActionHeight)
            .graphicsLayer {
                alpha = reveal
                val sc = 0.72f + 0.28f * reveal
                scaleX = sc
                scaleY = sc
            },
    ) {
        AnimatedContent(
            targetState = themeMode,
            transitionSpec = {
                (fadeIn(enterFade) + scaleIn(enterScale, initialScale = 0.72f)) togetherWith
                    (fadeOut(exitFade) + scaleOut(enterScale, targetScale = 0.72f))
            },
            label = "capsuleThemeMode",
        ) { mode ->
            val icon = when (mode) {
                1 -> YoinSymbols.LightMode
                2 -> YoinSymbols.DarkMode
                else -> YoinSymbols.Brightness
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    icon,
                    contentDescription = themeModeLabel(mode),
                    modifier = Modifier.size(ActionIconSize),
                )
                Text(
                    themeModeShortLabel(mode),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun SettingsCapsuleButton(
    reveal: Float,
    onClick: () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier
            .height(ActionHeight)
            .graphicsLayer {
                alpha = reveal
                val sc = 0.72f + 0.28f * reveal
                scaleX = sc
                scaleY = sc
            },
    ) {
        Icon(
            YoinSymbols.Settings,
            contentDescription = null,
            modifier = Modifier.size(ActionIconSize),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "设置",
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
        )
    }
}
