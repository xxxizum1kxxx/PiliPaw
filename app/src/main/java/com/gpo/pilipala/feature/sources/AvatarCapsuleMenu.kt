package com.gpo.pilipala.feature.sources

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.ui.components.rememberToast
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols

/**
 * True when the avatar sits at the window's right edge (the side rail docked on the right):
 * the avatar menu grows leftward instead of rightward.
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

/** The avatar menu's height, and its width when folded down to the avatar alone. */
internal val AvatarMenuHeight = 56.dp

/**
 * Home header: the open menu's width in a row of [innerWidthDp] (the header minus its 8dp sides),
 * leaving a 56dp round search button, the 56dp messages slot and their gaps (8 + 4): W − 140 on
 * a phone of width W, never narrower than the avatar alone.
 */
internal fun avatarMenuOpenWidth(innerWidthDp: Float): Float = maxOf(56f, innerWidthDp - 124f)

/** Opacity of a menu action that fades in over [span] of the spring's progress from [start]. */
internal fun avatarMenuActionAlpha(progress: Float, start: Float, span: Float): Float =
    ((progress - start) / span).coerceIn(0f, 1f)

/**
 * The avatar menu: a 56dp pill grown out of the avatar to [width], holding the avatar (in its
 * 56dp slot), the theme cycle, 设置 and a collapse chevron. Everything is driven by the one
 * [progress] of the global spatial spring: the actions sit still and are uncovered by the pill's
 * clip as it grows. [mirror] grows it leftward (avatar on the right).
 */
@Composable
internal fun AvatarMenuCapsule(
    progress: Float,
    width: Dp,
    onSettings: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
    containerAlpha: Float = (progress * 1.6f).coerceIn(0f, 1f),
    shadowElevation: Dp = 0.dp,
    avatar: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val toast = rememberToast()
    val themeMode by AppSettings.themeMode.state.collectAsState()
    val actionAlpha = avatarMenuActionAlpha(progress, start = 0.2f, span = 0.5f)
    val collapseAlpha = avatarMenuActionAlpha(progress, start = 0.35f, span = 0.4f)
    val interactive = progress > 0.5f
    Surface(
        modifier = modifier.width(width.coerceAtLeast(AvatarMenuHeight)).height(AvatarMenuHeight),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = containerAlpha),
        shadowElevation = shadowElevation,
    ) {
        Box(Modifier.fillMaxSize()) {
            val theme: @Composable () -> Unit = {
                FilledTonalIconButton(
                    onClick = {
                        val next = nextThemeMode(themeMode)
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        AppSettings.set(AppSettings.themeMode, next)
                        toast(themeModeLabel(next))
                    },
                    enabled = interactive,
                    shapes = IconButtonDefaults.shapes(),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        disabledContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    modifier = Modifier.size(40.dp).graphicsLayer { alpha = actionAlpha },
                ) {
                    val enterFade = YoinMotion.defaultEffectsSpec<Float>()
                    val exitFade = YoinMotion.fastEffectsSpec<Float>()
                    val enterScale = YoinMotion.fastSpatialSpec<Float>()
                    AnimatedContent(
                        targetState = themeMode,
                        transitionSpec = {
                            (fadeIn(enterFade) + scaleIn(enterScale, initialScale = 0.72f)) togetherWith
                                (fadeOut(exitFade) + scaleOut(enterScale, targetScale = 0.72f))
                        },
                        label = "avatarMenuTheme",
                    ) { mode ->
                        Icon(
                            when (mode) {
                                1 -> YoinSymbols.LightMode
                                2 -> YoinSymbols.DarkMode
                                else -> YoinSymbols.Brightness
                            },
                            contentDescription = themeModeLabel(mode),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            val settings: @Composable () -> Unit = {
                FilledTonalIconButton(
                    onClick = onSettings,
                    enabled = interactive,
                    shapes = IconButtonDefaults.shapes(),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                        disabledContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    modifier = Modifier.size(40.dp).graphicsLayer { alpha = actionAlpha },
                ) {
                    Icon(YoinSymbols.Settings, contentDescription = "设置", modifier = Modifier.size(20.dp))
                }
            }
            // Fixed layout (never squeezed): the pill's clip uncovers it as it grows.
            Row(
                modifier = Modifier
                    .align(if (mirror) Alignment.CenterEnd else Alignment.CenterStart)
                    .wrapContentWidth(align = if (mirror) Alignment.End else Alignment.Start, unbounded = true),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val slot: @Composable () -> Unit = {
                    Box(Modifier.size(AvatarMenuHeight), contentAlignment = Alignment.Center) { avatar() }
                }
                if (mirror) {
                    settings()
                    theme()
                    slot()
                } else {
                    slot()
                    theme()
                    settings()
                }
            }
            // Only composed once it starts to show: folded, it would sit over the avatar and take its taps.
            if (collapseAlpha > 0f) IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onCollapse()
                },
                enabled = interactive,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier
                    .align(if (mirror) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 4.dp)
                    .size(48.dp)
                    .graphicsLayer { alpha = collapseAlpha },
            ) {
                Icon(
                    if (mirror) YoinSymbols.ChevronRight else YoinSymbols.ChevronLeft,
                    contentDescription = "收起",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val RailMenuWidth = 296.dp
private val RailShadowPad = 12.dp

/**
 * The side rail's avatar menu: no search bar to squeeze there, so the same pill floats over the
 * content from the rail's avatar, on the same global spatial spring both ways.
 */
@Composable
internal fun AvatarMenuPopup(
    expanded: Boolean,
    dismissInstant: Boolean,
    size: Dp,
    slotSize: Dp,
    onAvatar: () -> Unit,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val progress by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = YoinMotion.defaultSpatialSpec(),
        label = "avatarMenuPopup",
    )
    if (dismissInstant || (!expanded && progress <= 0.01f)) return

    val end = LocalAvatarMenuEnd.current
    val density = LocalDensity.current
    val anchorInset = (AvatarMenuHeight - slotSize) / 2
    val offsetPx = with(density) { (RailShadowPad + anchorInset).roundToPx() }
    val outerInteraction = remember { MutableInteractionSource() }

    Popup(
        alignment = if (end) Alignment.TopEnd else Alignment.TopStart,
        offset = IntOffset(if (end) offsetPx else -offsetPx, -offsetPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, clippingEnabled = false),
    ) {
        Box(
            Modifier
                .size(RailMenuWidth + RailShadowPad * 2, AvatarMenuHeight + RailShadowPad * 2)
                .clickable(interactionSource = outerInteraction, indication = null, onClick = onDismiss)
                .padding(RailShadowPad),
            contentAlignment = if (end) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            AvatarMenuCapsule(
                progress = progress,
                width = lerp(AvatarMenuHeight, RailMenuWidth, progress.coerceIn(0f, 1f)),
                onSettings = onSettings,
                onCollapse = onDismiss,
                mirror = end,
                containerAlpha = 1f,
                shadowElevation = (3f * progress.coerceIn(0f, 1f)).dp,
            ) {
                IconButton(onClick = onAvatar, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(slotSize)) {
                    BilibiliAvatar(size)
                }
            }
        }
    }
}
