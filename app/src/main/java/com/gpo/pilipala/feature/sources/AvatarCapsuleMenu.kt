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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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

internal fun themeModeShortLabel(mode: Int): String = when (mode) {
    1 -> "浅色"
    2 -> "深色"
    else -> "自动"
}

/** The avatar menu's height, and its width when folded down to the avatar alone. */
internal val AvatarMenuHeight = 56.dp

/**
 * Leading collapse button room (dp): the avatar + actions track shifts this far as the menu
 * opens so the collapse button sits at the leading edge (`2..44dp`) without overlapping the
 * shifted avatar (`44..92dp`).
 */
internal const val AvatarMenuCollapseLeadDp = 40f

/**
 * Max capsule open width (dp) that falls back to an icon-only theme button, matching Android's
 * baseline compact phone width of `360dp` (`innerWidth = 344dp`, `openWidth = 220dp`, plus
 * `0.5dp` sub-dp pixel-rounding tolerance).
 */
internal const val AvatarMenuIconThemeMaxOpenWidthDp = 220.5f

/**
 * Home header: the open menu's width in a row of [innerWidthDp] (the header minus its 8dp sides),
 * leaving a 56dp round search button, the 56dp messages slot and their gaps (8 + 4): W − 140 on
 * a phone of width W, never narrower than the avatar alone.
 */
internal fun avatarMenuOpenWidth(innerWidthDp: Float): Float = maxOf(56f, innerWidthDp - 124f)

/**
 * Shift (dp) applied to the avatar + actions track along the spring [progress] so the leading
 * collapse button occupies the anchor slot.
 */
internal fun avatarMenuContentShift(progress: Float, leadDp: Float = AvatarMenuCollapseLeadDp): Float =
    leadDp * progress.coerceIn(0f, 1f)

/** True when [openWidthDp] is narrow enough (<= 360dp phone) that the theme button drops its text label. */
internal fun avatarMenuUsesIconTheme(openWidthDp: Float): Boolean =
    openWidthDp <= AvatarMenuIconThemeMaxOpenWidthDp

/** Opacity of a menu action that fades in over [span] of the spring's progress from [start]. */
internal fun avatarMenuActionAlpha(progress: Float, start: Float, span: Float): Float =
    ((progress - start) / span).coerceIn(0f, 1f)

/**
 * The avatar menu: a 56dp pill grown out of the avatar to [width] (settled full width [openWidth]),
 * placing the collapse chevron at the leading anchor while shifting the avatar, theme cycle button,
 * and 设置 button rightward on the one [progress] of the global spatial spring (with an 8dp
 * concentric far-end cap). On narrow <= 360dp phones the theme button becomes icon-only.
 * [mirror] grows it leftward with the collapse chevron at the trailing anchor.
 */
@Composable
internal fun AvatarMenuCapsule(
    progress: Float,
    width: Dp,
    openWidth: Dp,
    onSettings: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    mirror: Boolean = false,
    containerAlpha: Float = (progress * 1.6f).coerceIn(0f, 1f),
    shadowElevation: Dp = 0.dp,
    avatar: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val themeMode by AppSettings.themeMode.state.collectAsState()
    val actionAlpha = avatarMenuActionAlpha(progress, start = 0.2f, span = 0.5f)
    val collapseAlpha = avatarMenuActionAlpha(progress, start = 0.2f, span = 0.45f)
    val interactive = progress > 0.5f
    val collapseInteractive = progress > 0.25f

    val iconOnlyTheme = avatarMenuUsesIconTheme(openWidth.value)
    val tight = !iconOnlyTheme && openWidth < 248.dp
    val buttonPadH = if (tight) 6.dp else 10.dp
    val iconSize = if (tight) 16.dp else 18.dp
    val iconGap = if (tight) 3.dp else 4.dp
    val labelStyle = if (tight) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
    val buttonColors = ButtonDefaults.filledTonalButtonColors(
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        disabledContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )
    val iconButtonColors = IconButtonDefaults.filledTonalIconButtonColors(
        containerColor = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        disabledContainerColor = MaterialTheme.colorScheme.secondaryContainer,
        disabledContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    )

    Surface(
        modifier = modifier.width(width.coerceAtLeast(AvatarMenuHeight)).height(AvatarMenuHeight),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = containerAlpha),
        shadowElevation = shadowElevation,
    ) {
        Box(Modifier.fillMaxSize()) {
            val themeGlyph: @Composable (Int, Dp) -> Unit = { mode, glyphSize ->
                Icon(
                    when (mode) {
                        1 -> YoinSymbols.LightMode
                        2 -> YoinSymbols.DarkMode
                        else -> YoinSymbols.Brightness
                    },
                    contentDescription = themeModeLabel(mode),
                    modifier = Modifier.size(glyphSize),
                )
            }
            val onCycleTheme = {
                val next = nextThemeMode(themeMode)
                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                AppSettings.set(AppSettings.themeMode, next)
            }
            val theme: @Composable () -> Unit = {
                val enterFade = YoinMotion.defaultEffectsSpec<Float>()
                val exitFade = YoinMotion.fastEffectsSpec<Float>()
                val enterScale = YoinMotion.fastSpatialSpec<Float>()
                if (iconOnlyTheme) {
                    FilledTonalIconButton(
                        onClick = onCycleTheme,
                        enabled = interactive,
                        shapes = IconButtonDefaults.shapes(),
                        colors = iconButtonColors,
                        modifier = Modifier.size(40.dp).graphicsLayer { alpha = actionAlpha },
                    ) {
                        AnimatedContent(
                            targetState = themeMode,
                            transitionSpec = {
                                (fadeIn(enterFade) + scaleIn(enterScale, initialScale = 0.72f)) togetherWith
                                    (fadeOut(exitFade) + scaleOut(enterScale, targetScale = 0.72f))
                            },
                            label = "avatarMenuThemeIcon",
                        ) { mode ->
                            themeGlyph(mode, 20.dp)
                        }
                    }
                } else {
                    FilledTonalButton(
                        onClick = onCycleTheme,
                        enabled = interactive,
                        shapes = ButtonDefaults.shapes(),
                        colors = buttonColors,
                        contentPadding = PaddingValues(horizontal = buttonPadH, vertical = 0.dp),
                        modifier = Modifier.height(40.dp).graphicsLayer { alpha = actionAlpha },
                    ) {
                        AnimatedContent(
                            targetState = themeMode,
                            transitionSpec = {
                                (fadeIn(enterFade) + scaleIn(enterScale, initialScale = 0.72f)) togetherWith
                                    (fadeOut(exitFade) + scaleOut(enterScale, targetScale = 0.72f))
                            },
                            label = "avatarMenuTheme",
                        ) { mode ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(iconGap),
                            ) {
                                themeGlyph(mode, iconSize)
                                Text(
                                    themeModeShortLabel(mode),
                                    style = labelStyle,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
            val settings: @Composable () -> Unit = {
                FilledTonalButton(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onSettings()
                    },
                    enabled = interactive,
                    shapes = ButtonDefaults.shapes(),
                    colors = buttonColors,
                    contentPadding = PaddingValues(horizontal = buttonPadH, vertical = 0.dp),
                    modifier = Modifier.height(40.dp).graphicsLayer { alpha = actionAlpha },
                ) {
                    Icon(YoinSymbols.Settings, contentDescription = null, modifier = Modifier.size(iconSize))
                    Spacer(Modifier.width(iconGap))
                    Text("设置", style = labelStyle, maxLines = 1, softWrap = false)
                }
            }

            // Fixed track (never squeezed): shifts away from the anchor edge as the collapse button blooms.
            Row(
                modifier = Modifier
                    .align(if (mirror) Alignment.CenterEnd else Alignment.CenterStart)
                    .offset {
                        val shiftPx = avatarMenuContentShift(progress).dp.roundToPx()
                        IntOffset(if (mirror) -shiftPx else shiftPx, 0)
                    }
                    .wrapContentWidth(align = if (mirror) Alignment.End else Alignment.Start, unbounded = true)
                    .width((openWidth - AvatarMenuCollapseLeadDp.dp).coerceAtLeast(AvatarMenuHeight))
                    .fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val avatarSlot: @Composable () -> Unit = {
                    Box(
                        Modifier
                            .padding(start = if (mirror) 0.dp else 4.dp, end = if (mirror) 4.dp else 0.dp)
                            .size(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        avatar()
                    }
                }
                val actionsRow: @Composable () -> Unit = {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (mirror) {
                            settings()
                            theme()
                        } else {
                            theme()
                            settings()
                        }
                    }
                }
                val endCapPad: @Composable () -> Unit = { Spacer(Modifier.width(8.dp)) }
                if (mirror) {
                    endCapPad()
                    actionsRow()
                    avatarSlot()
                } else {
                    avatarSlot()
                    actionsRow()
                    endCapPad()
                }
            }

            // Only composed once it starts to show: folded, it would sit over the avatar and take its taps.
            if (collapseAlpha > 0f) IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                    onCollapse()
                },
                enabled = collapseInteractive,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier
                    .align(if (mirror) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 2.dp)
                    .size(42.dp)
                    .graphicsLayer {
                        alpha = collapseAlpha
                        val s = 0.68f + 0.32f * collapseAlpha
                        scaleX = s
                        scaleY = s
                    },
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
                openWidth = RailMenuWidth,
                onSettings = onSettings,
                onCollapse = onDismiss,
                mirror = end,
                containerAlpha = 1f,
                shadowElevation = (3f * progress.coerceIn(0f, 1f)).dp,
            ) {
                IconButton(
                    onClick = onAvatar,
                    enabled = progress > 0.5f,
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(slotSize),
                ) {
                    BilibiliAvatar(size)
                }
            }
        }
    }
}
