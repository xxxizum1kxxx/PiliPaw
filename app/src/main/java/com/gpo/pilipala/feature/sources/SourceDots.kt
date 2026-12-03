package com.gpo.pilipala.feature.sources

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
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
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.pilipala.ui.components.rememberToast
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * True when the avatar sits at the window's right edge (the side rail docked on the right):
 * the wavy quarter-fan mirrors horizontally into the bottom-left quadrant.
 */
internal val LocalAvatarFanEnd = compositionLocalOf { false }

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

/**
 * Generates closed polygon vertices for a 90° MD3E scalloped quarter-fan centered at ([cx], [cy]).
 *
 * The inner corner wraps the pivot with [cornerR]; the top and side edges curve via [cornerR]
 * tip arcs seamlessly (C1 tangent continuous) into an outer 90° arc modulated by [waveCount]
 * soft cosine lobes of depth [waveAmp]. When [mirror] is true, the fan mirrors horizontally
 * across `x = cx` for right-edge placement.
 */
internal fun buildWavyQuarterFanPoints(
    cx: Float,
    cy: Float,
    cornerR: Float,
    outerR: Float,
    waveAmp: Float,
    waveCount: Int = 3,
    mirror: Boolean = false,
): List<Pair<Float, Float>> {
    val s = if (mirror) -1f else 1f
    val pts = ArrayList<Pair<Float, Float>>(128)
    fun add(x: Float, y: Float) {
        pts += x to y
    }

    // 1. Inner 90° corner wrapping the avatar pivot (180° → 270°)
    val cornerSteps = 16
    for (i in 0..cornerSteps) {
        val a = PI + (i.toDouble() / cornerSteps) * (PI / 2.0)
        add(cx + s * cornerR * cos(a).toFloat(), cy + cornerR * sin(a).toFloat())
    }

    // 2. Top edge out to top-outer tip arc (-90° → 0°, ends cleanly at (cx + s*outerR, cy))
    val tipSteps = 14
    val topArcCx = cx + s * (outerR - cornerR)
    for (i in 0..tipSteps) {
        val a = -PI / 2.0 + (i.toDouble() / tipSteps) * (PI / 2.0)
        add(topArcCx + s * cornerR * cos(a).toFloat(), cy + cornerR * sin(a).toFloat())
    }

    // 3. Outer scalloped wave arc: theta in [0, pi/2], r'(0) = r'(pi/2) = 0
    val arcSteps = 72
    for (i in 1..arcSteps) {
        val theta = (i.toDouble() / arcSteps) * (PI / 2.0)
        val wave = waveAmp * (1.0 - cos(4.0 * waveCount * theta)) * 0.5
        val r = outerR - wave.toFloat()
        add(cx + s * r * cos(theta).toFloat(), cy + r * sin(theta).toFloat())
    }

    // 4. Bottom-inner tip arc (90° → 180°, from (cx, cy + outerR) to side edge)
    val bottomArcCy = cy + outerR - cornerR
    for (i in 1..tipSteps) {
        val a = PI / 2.0 + (i.toDouble() / tipSteps) * (PI / 2.0)
        add(cx + s * cornerR * cos(a).toFloat(), bottomArcCy + cornerR * sin(a).toFloat())
    }

    return pts
}

private fun List<Pair<Float, Float>>.toComposePath(): Path = Path().apply {
    if (isEmpty()) return@apply
    moveTo(first().first, first().second)
    for (i in 1 until size) {
        lineTo(this@toComposePath[i].first, this@toComposePath[i].second)
    }
    close()
}

private class WavyQuarterFanShape(
    private val cornerR: Dp,
    private val outerR: Dp,
    private val waveAmp: Dp,
    private val waveCount: Int,
    private val mirror: Boolean,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val cPx = with(density) { cornerR.toPx() }
        val rPx = with(density) { outerR.toPx() }
        val aPx = with(density) { waveAmp.toPx() }
        val cx = if (mirror) size.width - cPx else cPx
        val cy = cPx
        val path = buildWavyQuarterFanPoints(cx, cy, cPx, rPx, aPx, waveCount, mirror).toComposePath()
        return Outline.Generic(path)
    }
}

/**
 * The avatar button at Home's top left (and at the top of the side rail): tapping once
 * springs open an MD3E scalloped 90° quarter-fan centered on the avatar, revealing two
 * smaller circular actions (theme mode cycle + settings). Tapping the avatar enters 我的,
 * tapping theme cycles 自动 / 浅色 / 深色 in place, tapping 设置 opens 设置, and tapping
 * anywhere else (or Back) collapses the fan.
 */
@Composable
fun SourceDots(
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    single: (@Composable (onClick: () -> Unit) -> Unit)? = null,
) {
    val nav = LocalNavigator.current
    val haptics = LocalHapticFeedback.current
    val openHome = { nav.push(Route.MyHome) }
    val openSettings = { nav.push(Route.Settings) }
    var expanded by remember { mutableStateOf(false) }
    var dismissInstant by remember { mutableStateOf(false) }
    val expand = {
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
        dismissInstant = false
        expanded = true
    }
    val slotSize = size + 8.dp
    Box(modifier) {
        if (single != null) {
            single(expand)
        } else {
            IconButton(
                onClick = expand,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(slotSize),
            ) {
                BilibiliAvatar(size)
            }
        }
        AvatarWavyFan(
            expanded = expanded,
            dismissInstant = dismissInstant,
            size = size,
            slotSize = slotSize,
            onAvatar = {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                dismissInstant = true
                expanded = false
                openHome()
            },
            onSettings = {
                haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                dismissInstant = true
                expanded = false
                openSettings()
            },
            onDismiss = {
                dismissInstant = false
                expanded = false
            },
        )
    }
}

private val FanCornerR = 27.dp
private val FanOuterR = 112.dp
private val FanWaveAmp = 5.5.dp
private val FanInnerCornerR = 23.dp
private val FanInnerOuterR = 86.dp
private val FanInnerWaveAmp = 3.2.dp
private val FanShadowPad = 12.dp
private val FanActionVisualSize = 38.dp
private val FanActionTouchSize = 44.dp

@Composable
private fun AvatarWavyFan(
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
        animationSpec = if (expanded) YoinMotion.defaultSpatialSpec() else YoinMotion.fastSpatialSpec(),
        label = "avatarWavyFan",
    )
    if (dismissInstant || (!expanded && progress <= 0.01f)) return

    val end = LocalAvatarFanEnd.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val toast = rememberToast()
    val themeMode by AppSettings.themeMode.state.collectAsState()

    val fanSize = FanCornerR + FanOuterR // 139.dp
    val shiftDp = FanShadowPad + FanCornerR - slotSize / 2
    val shiftPx = with(density) { shiftDp.roundToPx() }
    val fanPx = with(density) { fanSize.toPx() }
    val pivotPx = with(density) { FanCornerR.toPx() }
    val pivotFracX = if (end) (fanPx - pivotPx) / fanPx else pivotPx / fanPx
    val pivotFracY = pivotPx / fanPx
    val sign = if (end) -1f else 1f

    val alphaFan = (progress * 1.8f).coerceIn(0f, 1f)
    val scaleFan = (0.28f + 0.72f * progress).coerceAtLeast(0.28f)
    // Staggered radial reveal for the two outer actions (preserving spring overshoot).
    val themeT = ((progress - 0.08f) / 0.92f).coerceIn(0f, 1.15f)
    val settingsT = ((progress - 0.16f) / 0.84f).coerceIn(0f, 1.15f)

    val outerShape = remember(end) {
        WavyQuarterFanShape(FanCornerR, FanOuterR, FanWaveAmp, waveCount = 3, mirror = end)
    }
    val innerWaveColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.62f)
    val hubRingColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)

    val pivotCenterX = if (end) fanSize - FanCornerR else FanCornerR
    val pivotCenterY = FanCornerR

    Popup(
        alignment = if (end) Alignment.TopEnd else Alignment.TopStart,
        offset = IntOffset(if (end) shiftPx else -shiftPx, -shiftPx),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, clippingEnabled = false),
    ) {
        Box(
            Modifier
                .padding(FanShadowPad)
                .size(fanSize),
        ) {
            // Dual-layer MD3E wavy quarter-fan backdrop scaled around the avatar pivot.
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(pivotFracX, pivotFracY)
                        scaleX = scaleFan
                        scaleY = scaleFan
                        alpha = alphaFan
                    },
                shape = outerShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                shadowElevation = (6f * progress.coerceIn(0f, 1f)).dp,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val cx = if (end) this.size.width - FanCornerR.toPx() else FanCornerR.toPx()
                            val cy = FanCornerR.toPx()
                            val innerPath = buildWavyQuarterFanPoints(
                                cx = cx,
                                cy = cy,
                                cornerR = FanInnerCornerR.toPx(),
                                outerR = FanInnerOuterR.toPx(),
                                waveAmp = FanInnerWaveAmp.toPx(),
                                waveCount = 3,
                                mirror = end,
                            ).toComposePath()
                            val hubRadius = 24.dp.toPx()
                            val hubCenter = Offset(cx, cy)
                            onDrawBehind {
                                drawPath(innerPath, color = innerWaveColor)
                                drawCircle(hubRingColor, radius = hubRadius, center = hubCenter)
                            }
                        },
                )
            }

            // Action 1 (upper arc): Auto / Light / Dark theme mode cycle — stays open on tap.
            val themeX = pivotCenterX + (73.dp * sign * themeT) - FanActionTouchSize / 2
            val themeY = pivotCenterY + (14.dp * themeT) - FanActionTouchSize / 2
            Box(
                Modifier
                    .offset { IntOffset(themeX.roundToPx(), themeY.roundToPx()) }
                    .size(FanActionTouchSize)
                    .graphicsLayer {
                        val a = themeT.coerceIn(0f, 1f)
                        alpha = a
                        val sc = 0.45f + 0.55f * themeT
                        scaleX = sc
                        scaleY = sc
                    },
                contentAlignment = Alignment.Center,
            ) {
                FilledTonalIconButton(
                    onClick = {
                        val next = nextThemeMode(themeMode)
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        AppSettings.set(AppSettings.themeMode, next)
                        toast(themeModeLabel(next))
                    },
                    shapes = IconButtonDefaults.shapes(shape = CircleShape),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    ),
                    modifier = Modifier.size(FanActionVisualSize),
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
                        label = "fanThemeMode",
                    ) { mode ->
                        val icon = when (mode) {
                            1 -> YoinSymbols.LightMode
                            2 -> YoinSymbols.DarkMode
                            else -> YoinSymbols.Brightness
                        }
                        Icon(
                            icon,
                            contentDescription = themeModeLabel(mode),
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }

            // Action 2 (lower arc): Settings
            val settingsX = pivotCenterX + (18.dp * sign * settingsT) - FanActionTouchSize / 2
            val settingsY = pivotCenterY + (73.dp * settingsT) - FanActionTouchSize / 2
            Box(
                Modifier
                    .offset { IntOffset(settingsX.roundToPx(), settingsY.roundToPx()) }
                    .size(FanActionTouchSize)
                    .graphicsLayer {
                        val a = settingsT.coerceIn(0f, 1f)
                        alpha = a
                        val sc = 0.45f + 0.55f * settingsT
                        scaleX = sc
                        scaleY = sc
                    },
                contentAlignment = Alignment.Center,
            ) {
                FilledTonalIconButton(
                    onClick = onSettings,
                    shapes = IconButtonDefaults.shapes(shape = CircleShape),
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                    modifier = Modifier.size(FanActionVisualSize),
                ) {
                    Icon(
                        YoinSymbols.Settings,
                        contentDescription = "设置",
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            // Pivot Avatar: stays aligned with resting avatar, blossoms slightly on open, taps into 我的.
            val avatarX = pivotCenterX - slotSize / 2
            val avatarY = pivotCenterY - slotSize / 2
            IconButton(
                onClick = onAvatar,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier
                    .offset { IntOffset(avatarX.roundToPx(), avatarY.roundToPx()) }
                    .size(slotSize)
                    .graphicsLayer {
                        val p = progress.coerceIn(0f, 1.15f)
                        val sc = 1f + 0.04f * p
                        scaleX = sc
                        scaleY = sc
                        rotationZ = sign * 8f * p
                    },
            ) {
                BilibiliAvatar(size)
            }
        }
    }
}

@Composable
internal fun BilibiliAvatar(size: Dp, modifier: Modifier = Modifier) {
    val user by Account.user.collectAsState()
    val shape = MaterialShapes.Cookie9Sided.toShape()
    val avatar = user?.face?.ifEmpty { null }
    if (avatar != null) {
        NetImage(
            avatar,
            modifier.size(size),
            contentDescription = "我的",
            shape = shape,
            thumbWidth = size * 2,
        )
    } else {
        Box(
            modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                YoinSymbols.Person,
                contentDescription = "登录",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(size * 0.55f),
            )
        }
    }
}
