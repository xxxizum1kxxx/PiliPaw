package com.gpo.pilipala.feature.player

import android.app.Activity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import com.gpo.pilipala.navigation.transition.LocalPageTransitions
import com.gpo.pilipala.navigation.transition.SwipeBack
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.pilipala.ui.theme.YoinMotionRole
import com.gpo.pilipala.ui.theme.YoinShapeTokens
import com.gpo.pilipala.ui.theme.rememberRichHaptics
import com.gpo.pilipala.ui.theme.withTabularFigures
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sign
import kotlin.math.tanh

/** How far a fullscreen swipe down from the middle travels before lifting it exits fullscreen. */
internal val SwipeExitDistance = 72.dp

/** An inline swipe up shorter than [SwipeExitDistance] still enters fullscreen past this, if quick. */
private val SwipeFlickDistance = 24.dp

/** How fast that short swipe up has to leave the finger. */
private val SwipeFlickSpeed = 800.dp

/** The share of the picture's height a swipe travels for the back ride's full progress. */
private const val SwipeRideFraction = 0.45f

private val FullscreenBarEdge = 40.dp
private val FullscreenSideEdge = 24.dp
private val MinLevelSpan = 220.dp
private val MaxLevelSpan = 320.dp
private val LockCornerPlate = Color.Black.copy(alpha = 0.5f)

internal const val SeekBaseMsPerDp = 220f
internal const val SeekMinMsPerDp = 35f
internal const val SeekOriginDeadzoneDp = 5f
internal const val SeekCaptureDp = 6f
internal const val SeekMaxCaptureDp = 18f
internal const val SeekBreakawayDp = 10f
internal const val SeekHysteresisDp = 4f
internal const val SeekCaptureMs = 3_000L

/** State rendered by [PlayerLevelHud]. */
@Immutable
internal data class LevelHudState(
    val icon: ImageVector,
    val value: Float,
    val overscroll: Float = 0f,
)

internal enum class DragAxis {
    None,
    Seek,
    Volume,
    Brightness,
    SwipeExitFullscreen,
    SwipeDownPage,
    SwipeEnterFullscreen,
}

internal data class LevelStepResult(
    val level: Float,
    val overscrollPx: Float,
    val overscrollFraction: Float,
)

/**
 * True when [x],[y] sits inside a system-gesture guard strip in fullscreen (status/nav bars
 * and system back edges; swapped when the picture itself is software-turned on a large screen).
 */
internal fun isPlayerGestureEdge(
    x: Float,
    y: Float,
    width: Int,
    height: Int,
    barEdgePx: Float,
    sideEdgePx: Float,
    fullscreen: Boolean,
    turned: Boolean,
): Boolean {
    if (!fullscreen || width <= 0 || height <= 0) return false
    return if (turned) {
        x < barEdgePx || x > width - barEdgePx || y < sideEdgePx || y > height - sideEdgePx
    } else {
        y < barEdgePx || y > height - barEdgePx || x < sideEdgePx || x > width - sideEdgePx
    }
}

internal fun isVolumeSide(x: Float, width: Int): Boolean = x > width / 2f

internal fun verticalLevelSpanPx(heightPx: Int, minSpanPx: Float, maxSpanPx: Float): Float =
    (heightPx * 0.8f).coerceIn(minSpanPx, maxSpanPx)

/**
 * Steps a continuous 0..1 level by [dragY] over [spanPx], computing clamped level plus
 * damped rubber-band overscroll (`> 0` past 0%, `< 0` past 100%). Reversing direction
 * away from an edge immediately clears overscroll so there is zero sticky reverse lag.
 */
internal fun stepDraggedLevel(
    currentLevel: Float,
    currentOverscrollPx: Float,
    dragY: Float,
    spanPx: Float,
): LevelStepResult {
    val clamped = currentLevel.coerceIn(0f, 1f)
    if (spanPx <= 0f) return LevelStepResult(clamped, 0f, 0f)
    val maxOverPx = spanPx * 0.25f
    val reversingFromBottom = currentOverscrollPx > 0f && dragY < 0f
    val reversingFromTop = currentOverscrollPx < 0f && dragY > 0f
    val overBase = if (reversingFromBottom || reversingFromTop) 0f else currentOverscrollPx
    val raw = clamped - dragY / spanPx
    val level: Float
    val newOver: Float
    when {
        raw < 0f -> {
            level = 0f
            newOver = (overBase + (-raw * spanPx)).coerceIn(0f, maxOverPx)
        }
        raw > 1f -> {
            level = 1f
            newOver = (overBase - ((raw - 1f) * spanPx)).coerceIn(-maxOverPx, 0f)
        }
        else -> {
            level = raw
            newOver = 0f
        }
    }
    val fraction = tanh((newOver / (spanPx * 0.16f)).toDouble()).toFloat()
    return LevelStepResult(level, newOver, fraction)
}

internal fun seekSensitivityMsPerPx(widthPx: Int, density: Float, durationMs: Long): Float {
    if (durationMs <= 0L || widthPx <= 0 || density <= 0f) return 0f
    val widthDp = (widthPx / density).coerceAtLeast(1f)
    val msPerDp = minOf(SeekBaseMsPerDp, (durationMs * 0.65f) / widthDp).coerceAtLeast(SeekMinMsPerDp)
    return msPerDp / density
}

/**
 * Dynamic magnetic capture radius in px for horizontal picture drag:
 * matches ±3s (`SeekCaptureMs`) on normal videos at 220 ms/dp (~13.6dp) while scaling
 * smoothly and capping at 18dp on short clips.
 */
internal fun seekCapturePx(durationMs: Long, msPerPx: Float, density: Float): Float {
    val minPx = SeekCaptureDp * density
    val maxPx = SeekMaxCaptureDp * density
    if (durationMs <= 0L || msPerPx <= 0f || density <= 0f) return minPx
    val captureMs = minOf(SeekCaptureMs, (durationMs * 0.10f).toLong())
    return (captureMs / msPerPx).coerceIn(minPx, maxPx)
}

internal fun seekBreakawayPx(capturePx: Float, density: Float): Float =
    maxOf(SeekBreakawayDp * density, capturePx + SeekHysteresisDp * density)

/** Direct progress-bar scrub magnetic capture radius in px (~±3s clamped to 5..14dp). */
internal fun trackScrubCapturePx(durationMs: Long, widthPx: Float, density: Float): Float {
    val minPx = 5f * density
    val maxPx = 14f * density
    if (durationMs <= 0L || widthPx <= 0f || density <= 0f) return minPx
    return ((SeekCaptureMs.toFloat() / durationMs) * widthPx).coerceIn(minPx, maxPx)
}

internal data class MagneticSeekStep(
    val snapped: Boolean,
    val wellPx: Float,
    val freeTargetMs: Long,
    val transition: Int = 0,
)

/**
 * Steps horizontal drag seeking with a dynamic magnetic well anchored on the advancing
 * [liveMs] playhead: stays locked within ±[breakawayPx], pops out past [breakawayPx],
 * and re-captures when approaching or crossing [liveMs] within [capturePx].
 */
internal fun stepMagneticSeek(
    snapped: Boolean,
    wellPx: Float,
    freeTargetMs: Long,
    dragX: Float,
    liveMs: Long,
    durationMs: Long,
    msPerPx: Float,
    capturePx: Float,
    breakawayPx: Float,
): MagneticSeekStep {
    if (durationMs <= 0L || msPerPx <= 0f) return MagneticSeekStep(true, 0f, 0L)
    val clampedLive = liveMs.coerceIn(0L, durationMs)
    if (snapped) {
        val nextWell = wellPx + dragX
        return if (abs(nextWell) > breakawayPx) {
            val target = (clampedLive + (nextWell * msPerPx).roundToLong()).coerceIn(0L, durationMs)
            MagneticSeekStep(snapped = false, wellPx = 0f, freeTargetMs = target, transition = 1)
        } else {
            MagneticSeekStep(snapped = true, wellPx = nextWell, freeTargetMs = clampedLive)
        }
    } else {
        val prevDistPx = (freeTargetMs - clampedLive) / msPerPx
        val nextTarget = (freeTargetMs + (dragX * msPerPx).roundToLong()).coerceIn(0L, durationMs)
        val nextDistPx = (nextTarget - clampedLive) / msPerPx
        val crossed = prevDistPx * nextDistPx <= 0f && abs(prevDistPx) > 0.01f
        val approaching = crossed || abs(nextDistPx) < abs(prevDistPx) - 0.01f
        return if (approaching && (crossed || abs(nextDistPx) <= capturePx)) {
            val initWell = nextDistPx.coerceIn(-capturePx * 0.5f, capturePx * 0.5f)
            MagneticSeekStep(snapped = true, wellPx = initWell, freeTargetMs = clampedLive, transition = -1)
        } else {
            MagneticSeekStep(snapped = false, wellPx = 0f, freeTargetMs = nextTarget)
        }
    }
}

internal data class TrackScrubStep(
    val snapped: Boolean,
    val fraction: Float,
    val wellFraction: Float,
    val transition: Int = 0,
)

/**
 * Shared direct-track scrubbing magnetic helper: locks onto [liveFraction] within
 * [breakawayPx], breaks free past it, and re-captures when dragged back within [capturePx].
 */
internal fun stepTrackMagneticScrub(
    snapped: Boolean,
    prevRawFraction: Float,
    rawFraction: Float,
    liveFraction: Float,
    widthPx: Float,
    capturePx: Float,
    breakawayPx: Float,
): TrackScrubStep {
    val raw = rawFraction.coerceIn(0f, 1f)
    val live = liveFraction.coerceIn(0f, 1f)
    if (widthPx <= 0f || breakawayPx <= 0f) {
        return TrackScrubStep(snapped = false, fraction = raw, wellFraction = 0f)
    }
    return if (snapped) {
        val distPx = (raw - live) * widthPx
        if (abs(distPx) > breakawayPx) {
            TrackScrubStep(snapped = false, fraction = raw, wellFraction = 0f, transition = 1)
        } else {
            TrackScrubStep(
                snapped = true,
                fraction = live,
                wellFraction = (distPx / breakawayPx).coerceIn(-1f, 1f),
            )
        }
    } else {
        val prevDistPx = (prevRawFraction.coerceIn(0f, 1f) - live) * widthPx
        val newDistPx = (raw - live) * widthPx
        val crossed = prevDistPx * newDistPx <= 0f && abs(prevDistPx) > 0.01f
        val approaching = crossed || abs(newDistPx) < abs(prevDistPx) - 0.01f
        if (approaching && (crossed || abs(newDistPx) <= capturePx)) {
            TrackScrubStep(
                snapped = true,
                fraction = live,
                wellFraction = (newDistPx / breakawayPx).coerceIn(-0.5f, 0.5f),
                transition = -1,
            )
        } else {
            TrackScrubStep(snapped = false, fraction = raw, wellFraction = 0f)
        }
    }
}

internal fun formatSeekDelta(deltaMs: Long): String {
    if (deltaMs == 0L) return "当前进度"
    val sign = if (deltaMs > 0L) "+" else "-"
    val absMs = abs(deltaMs)
    return if (absMs < 60_000L) {
        val sec = ((absMs + 500L) / 1000L).coerceAtLeast(1L)
        "$sign$sec 秒"
    } else {
        "$sign${clock(absMs)}"
    }
}

/**
 * Maps cumulative horizontal drag distance [totalDragX] to seek delta in milliseconds.
 * Distances within `±deadzonePx` snap cleanly to `0L` so the user can cancel near origin,
 * and distances past it advance smoothly without a step jump.
 */
internal fun computeSeekDeltaMs(
    totalDragX: Float,
    widthPx: Int,
    density: Float,
    durationMs: Long,
    deadzonePx: Float = SeekOriginDeadzoneDp * density,
): Long {
    if (durationMs <= 0L || widthPx <= 0 || density <= 0f) return 0L
    val mag = abs(totalDragX)
    if (mag <= deadzonePx) return 0L
    val effectiveDp = (mag - deadzonePx) / density
    val widthDp = (widthPx / density).coerceAtLeast(1f)
    val msPerDp = minOf(SeekBaseMsPerDp, (durationMs * 0.65f) / widthDp).coerceAtLeast(SeekMinMsPerDp)
    return (sign(totalDragX) * effectiveDp * msPerDp).toLong()
}

internal fun classifyDragAxis(
    dx: Float,
    dy: Float,
    startX: Float,
    width: Int,
    fullscreen: Boolean,
    canSeek: Boolean,
    canSwipeExit: Boolean,
    canSwipeDownPage: Boolean,
    canSwipeEnter: Boolean,
): DragAxis {
    val ax = abs(dx)
    val ay = abs(dy)
    val middle = tapThird(startX, width) == 0
    return when {
        canSeek && ax > ay * 1.2f -> DragAxis.Seek
        dy > 0f && fullscreen && canSwipeExit && middle && ay > ax * 1.4f -> DragAxis.SwipeExitFullscreen
        dy > 0f && !fullscreen && canSwipeDownPage && middle && ay > ax * 1.4f -> DragAxis.SwipeDownPage
        dy < 0f && !fullscreen && canSwipeEnter && middle && ay > ax * 1.4f -> DragAxis.SwipeEnterFullscreen
        ay >= ax -> if (isVolumeSide(startX, width)) DragAxis.Volume else DragAxis.Brightness
        canSeek -> DragAxis.Seek
        else -> DragAxis.None
    }
}

private fun levelEdge(level: Float): Int = when {
    level <= 0.001f -> -1
    level >= 0.999f -> 1
    else -> 0
}

/**
 * A swipe down on the inline picture leaves the page, YouTube style (the host provides it):
 * the page follows the finger and either goes (into the mini bar when 继续播放 keeps the host)
 * or settles back.
 */
internal interface PictureSwipeDown {
    /** The swipe began; false: nothing to leave to, the drag is ignored. */
    fun start(ctrl: PiliPlayerController? = null): Boolean
    fun drag(dy: Float)
    /** Released after [dy] px at [vy] px/s (0, 0: cancelled). */
    fun end(dy: Float, vy: Float)
}

internal val LocalPictureSwipeDown = staticCompositionLocalOf<PictureSwipeDown?> { null }

/** Shared page-dismiss swipe-down handler usable by any inline player host (video, live). */
@Composable
internal fun rememberSurfaceSwipeDown(): PictureSwipeDown? {
    val transitions = LocalPageTransitions.current ?: return null
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val navBottom = WindowInsets.navigationBars.getBottom(density)
    val maxHeight by rememberUpdatedState((window.height.toFloat() - navBottom).coerceAtLeast(1f))
    return remember(transitions, density) {
        object : PictureSwipeDown {
            private var back: SwipeBack? = null

            override fun start(ctrl: PiliPlayerController?): Boolean {
                back = transitions.startSwipeBack() ?: return false
                return true
            }

            override fun drag(dy: Float) {
                val down = dy.coerceAtLeast(0f)
                back?.drag(down / (maxHeight * 0.5f), down)
            }

            override fun end(dy: Float, vy: Float) {
                val b = back ?: return
                back = null
                val goes = with(density) { dy > 96.dp.toPx() || (dy > 24.dp.toPx() && vy > 800.dp.toPx()) }
                if (goes) b.commit() else b.cancel()
            }
        }
    }
}

/** Optional VOD seek / chapter / double-tap-skip hooks for [playerSurfaceGestures]. */
@Stable
internal class PlayerSeekCallbacks(
    val durationMs: () -> Long,
    val exactPositionMs: () -> Long,
    val chapterAt: (Long) -> Chapter?,
    val onPreview: (targetMs: Long, snappedToLive: Boolean, wellFraction: Float, transition: Int) -> Unit,
    val onClear: () -> Unit,
    val onCommit: (targetMs: Long) -> Unit,
    val doubleTapActive: () -> Boolean,
    val onDoubleTapStep: (dir: Int, at: Offset) -> Unit,
)

/** Optional VOD long-press speed-boost hooks for [playerSurfaceGestures]. */
@Stable
internal class PlayerHoldCallbacks(
    val canHold: () -> Boolean,
    val runHold: suspend AwaitPointerEventScope.(PointerId, Float) -> Unit,
)

/**
 * Unified surface gesture modifier shared by video and live players:
 * - Single tap toggles controls (or play/pause in [minimal]); double tap skips 10s on side thirds
 *   when [seek] is provided, or toggles play/pause otherwise (or delegates to [onDoubleTapOverride]).
 * - Vertical drag adjusts perceptual Gamma 2.2 window brightness (left half) or media volume
 *   (right half) with rate-limited ratchet haptics, boundary bump, and overscroll feedback.
 * - Middle-third vertical swipes enter fullscreen (inline up), exit fullscreen (fullscreen down,
 *   driving [startExitRide] when supported), or close the page via [swipeDownPage] (inline down).
 * - Horizontal drag seeks when [seek] is available; long press speeds up when [hold] is available.
 */
@Composable
internal fun Modifier.playerSurfaceGestures(
    locked: Boolean,
    fullscreen: Boolean,
    turned: Boolean,
    activity: Activity?,
    onTap: () -> Unit,
    onTogglePlay: () -> Unit,
    onLevelChange: (LevelHudState?) -> Unit,
    minimal: Boolean = false,
    onDoubleTapOverride: ((Offset) -> Unit)? = null,
    onSwipeExitFullscreen: (() -> Unit)? = null,
    onSwipeEnterFullscreen: (() -> Unit)? = null,
    startExitRide: ((Channel<Float>) -> Boolean)? = null,
    startEnterRide: ((Channel<SwipeEnterSample>) -> Boolean)? = null,
    swipeDownPage: PictureSwipeDown? = LocalPictureSwipeDown.current,
    seek: PlayerSeekCallbacks? = null,
    hold: PlayerHoldCallbacks? = null,
): Modifier {
    val haptics = LocalHapticFeedback.current
    val rich = rememberRichHaptics()
    val context = LocalContext.current
    val density = LocalDensity.current
    val volume = remember(context) { VolumeControl(context) }

    val latestFullscreen by rememberUpdatedState(fullscreen)
    val latestTurned by rememberUpdatedState(turned)
    val latestActivity by rememberUpdatedState(activity)
    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnTogglePlay by rememberUpdatedState(onTogglePlay)
    val latestOnLevelChange by rememberUpdatedState(onLevelChange)
    val latestDoubleTapOverride by rememberUpdatedState(onDoubleTapOverride)
    val latestSwipeExit by rememberUpdatedState(onSwipeExitFullscreen)
    val latestSwipeEnter by rememberUpdatedState(onSwipeEnterFullscreen)
    val latestStartExitRide by rememberUpdatedState(startExitRide)
    val latestStartEnterRide by rememberUpdatedState(startEnterRide)
    val latestSwipeDown by rememberUpdatedState(swipeDownPage)
    val latestSeek by rememberUpdatedState(seek)
    val latestHold by rememberUpdatedState(hold)

    val hasDoubleTapOverride = onDoubleTapOverride != null
    val hasSeek = seek != null
    val hasHold = hold != null

    return this
        .pointerInput(locked, minimal, hasDoubleTapOverride, hasSeek) {
            if (minimal) {
                detectTapGestures(
                    onTap = { latestOnTap() },
                    onDoubleTap = if (hasDoubleTapOverride) {
                        { offset -> latestDoubleTapOverride?.invoke(offset) }
                    } else {
                        null
                    },
                )
            } else {
                fun skip(s: PlayerSeekCallbacks, dir: Int, at: Offset) {
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    s.onDoubleTapStep(dir, at)
                }
                detectPlayerTaps(
                    continues = { at ->
                        val s = latestSeek
                        val dir = tapThird(at.x, size.width)
                        if (!locked && s != null && dir != 0 && s.durationMs() > 0 && s.doubleTapActive()) {
                            skip(s, dir, at)
                            true
                        } else {
                            false
                        }
                    },
                    onTap = { latestOnTap() },
                    onDoubleTap = { at ->
                        if (!locked) {
                            val s = latestSeek
                            val dir = tapThird(at.x, size.width)
                            if (s != null && dir != 0 && s.durationMs() > 0) {
                                skip(s, dir, at)
                            } else {
                                latestOnTogglePlay()
                            }
                        }
                    },
                )
            }
        }
        .pointerInput(locked, minimal, hasSeek, hasHold) {
            val slop = viewConfiguration.touchSlop
            val holdTimeout = viewConfiguration.longPressTimeoutMillis
            val step = HoldSpeedStep.toPx()
            val barEdgePx = FullscreenBarEdge.toPx()
            val sideEdgePx = FullscreenSideEdge.toPx()
            val minSpanPx = MinLevelSpan.toPx()
            val maxSpanPx = MaxLevelSpan.toPx()
            val exitDistance = SwipeExitDistance.toPx()
            val minEnterSpanPx = MinSwipeEnterSpan.toPx()
            val maxEnterSpanPx = MaxSwipeEnterSpan.toPx()
            val flick = SwipeFlickDistance.toPx()
            val flickSpeed = SwipeFlickSpeed.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.isConsumed) return@awaitEachGesture
                if (!minimal && isPlayerGestureEdge(
                        x = down.position.x,
                        y = down.position.y,
                        width = size.width,
                        height = size.height,
                        barEdgePx = barEdgePx,
                        sideEdgePx = sideEdgePx,
                        fullscreen = latestFullscreen,
                        turned = latestTurned,
                    )
                ) {
                    return@awaitEachGesture
                }
                val s0 = latestSeek
                val canH = !locked && (minimal || (s0 != null && s0.durationMs() > 0L))
                val canV = !locked && !minimal
                val early = withTimeoutOrNull(holdTimeout) {
                    awaitPress(down.id, slop, allowHorizontal = canH, allowVertical = canV)
                }
                val h0 = latestHold
                val press: Press = when {
                    early != null -> early
                    !locked && h0 != null && h0.canHold() -> {
                        h0.runHold(this, down.id, step)
                        return@awaitEachGesture
                    }
                    locked -> {
                        consumeUntilRelease(down.id)
                        return@awaitEachGesture
                    }
                    else -> awaitPress(down.id, slop, allowHorizontal = canH, allowVertical = canV).also {
                        // A long press that did nothing does not end as a tap.
                        if (it == Press.Released) currentEvent.changes.fastForEach { c -> c.consume() }
                    }
                }
                if (press is Press.IgnoredSwipe) {
                    swallowRelease(down.id)
                    return@awaitEachGesture
                }
                if (press !is Press.Moved) return@awaitEachGesture

                val s = latestSeek
                val canSeekNow = s != null && s.durationMs() > 0L
                val startX = down.position.x
                var axis = if (minimal) DragAxis.Seek else DragAxis.None
                var seekDuration = 0L
                var seekTargetMs = 0L
                var seekSnapped = true
                var seekWellPx = 0f
                var lastChapter: Chapter? = null
                var lastSeekEdge = 0

                var level = 0f
                var overscrollPx = 0f
                var lastStep = 0
                var lastLevelEdge = 0
                val levelSpanPx = verticalLevelSpanPx(size.height, minSpanPx, maxSpanPx)

                var travel = 0f
                var ride: Channel<Float>? = null
                var enterRide: Channel<SwipeEnterSample>? = null
                val enterSpanPx = swipeEnterSpanPx(size.height, minEnterSpanPx, maxEnterSpanPx)
                val downVelocity = VelocityTracker()

                fun initSeek() {
                    if (s == null) {
                        axis = DragAxis.None
                        return
                    }
                    seekDuration = s.durationMs()
                    if (seekDuration <= 0L) {
                        axis = DragAxis.None
                        return
                    }
                    val seekBase = s.exactPositionMs().coerceIn(0L, seekDuration)
                    seekTargetMs = seekBase
                    seekSnapped = true
                    seekWellPx = 0f
                    lastChapter = s.chapterAt(seekBase)
                    lastSeekEdge = when {
                        seekBase <= 0L -> -1
                        seekBase >= seekDuration -> 1
                        else -> 0
                    }
                }

                if (axis == DragAxis.Seek) initSeek()

                val onDrag: (PointerInputChange, Offset) -> Unit = onDrag@{ change, drag ->
                    if (axis == DragAxis.None && !minimal) {
                        axis = classifyDragAxis(
                            dx = drag.x,
                            dy = drag.y,
                            startX = startX,
                            width = size.width,
                            fullscreen = latestFullscreen,
                            canSeek = canSeekNow,
                            canSwipeExit = latestSwipeExit != null,
                            canSwipeDownPage = latestSwipeDown != null,
                            canSwipeEnter = latestSwipeEnter != null,
                        )
                        when (axis) {
                            DragAxis.Seek -> initSeek()
                            DragAxis.SwipeDownPage -> if (latestSwipeDown?.start(null) != true) axis = DragAxis.None
                            DragAxis.SwipeExitFullscreen -> {
                                val ch = Channel<Float>(Channel.CONFLATED)
                                if (latestStartExitRide?.invoke(ch) == true) ride = ch
                            }
                            DragAxis.Volume -> {
                                level = volume.fraction()
                                overscrollPx = 0f
                                lastStep = volume.index
                                lastLevelEdge = levelEdge(level)
                            }
                            DragAxis.Brightness -> {
                                level = BrightnessControl.currentPerceptual(latestActivity)
                                overscrollPx = 0f
                                lastStep = (level * 20f).roundToInt()
                                lastLevelEdge = levelEdge(level)
                            }
                            DragAxis.SwipeEnterFullscreen -> {
                                val ch = Channel<SwipeEnterSample>(Channel.CONFLATED)
                                if (latestStartEnterRide?.invoke(ch) == true) enterRide = ch
                            }
                            DragAxis.None -> Unit
                        }
                    }
                    if (axis == DragAxis.None) return@onDrag
                    change.consume()
                    when (axis) {
                        DragAxis.Seek -> if (s != null && seekDuration > 0L) {
                            val liveMs = s.exactPositionMs().coerceIn(0L, seekDuration)
                            val msPerPx = seekSensitivityMsPerPx(size.width, density.density, seekDuration)
                            val capturePx = seekCapturePx(seekDuration, msPerPx, density.density)
                            val breakawayPx = seekBreakawayPx(capturePx, density.density)
                            val step = stepMagneticSeek(
                                snapped = seekSnapped,
                                wellPx = seekWellPx,
                                freeTargetMs = seekTargetMs,
                                dragX = drag.x,
                                liveMs = liveMs,
                                durationMs = seekDuration,
                                msPerPx = msPerPx,
                                capturePx = capturePx,
                                breakawayPx = breakawayPx,
                            )
                            seekSnapped = step.snapped
                            seekWellPx = step.wellPx
                            seekTargetMs = step.freeTargetMs
                            if (step.transition > 0) {
                                rich.scrubTick()
                            } else if (step.transition < 0) {
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                            }
                            val wellFrac = if (breakawayPx > 0f) (seekWellPx / breakawayPx).coerceIn(-1f, 1f) else 0f
                            s.onPreview(seekTargetMs, seekSnapped, wellFrac, step.transition)
                            if (!seekSnapped) {
                                val ch = s.chapterAt(seekTargetMs)
                                if (ch != lastChapter) {
                                    lastChapter = ch
                                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                                val edge = when {
                                    seekTargetMs <= 0L -> -1
                                    seekTargetMs >= seekDuration -> 1
                                    else -> 0
                                }
                                if (edge != lastSeekEdge) {
                                    lastSeekEdge = edge
                                    if (edge != 0) rich.boundaryBump()
                                }
                            } else {
                                lastChapter = s.chapterAt(liveMs)
                                lastSeekEdge = 0
                            }
                        }
                        DragAxis.Volume -> {
                            val res = stepDraggedLevel(level, overscrollPx, drag.y, levelSpanPx)
                            level = res.level
                            overscrollPx = res.overscrollPx
                            val applied = volume.set(level)
                            if (applied != lastStep) {
                                lastStep = applied
                                rich.scrubTick()
                            }
                            val edge = levelEdge(level)
                            if (edge != lastLevelEdge) {
                                lastLevelEdge = edge
                                if (edge != 0) rich.boundaryBump()
                            }
                            val icon = if (level <= 0.001f) YoinSymbols.VolumeMute else YoinSymbols.VolumeUp
                            latestOnLevelChange(LevelHudState(icon, level, res.overscrollFraction))
                        }
                        DragAxis.Brightness -> {
                            val res = stepDraggedLevel(level, overscrollPx, drag.y, levelSpanPx)
                            level = res.level
                            overscrollPx = res.overscrollPx
                            BrightnessControl.setPerceptual(latestActivity, level)
                            val newStep = (level * 20f).roundToInt()
                            if (newStep != lastStep) {
                                lastStep = newStep
                                rich.scrubTick()
                            }
                            val edge = levelEdge(level)
                            if (edge != lastLevelEdge) {
                                lastLevelEdge = edge
                                if (edge != 0) rich.boundaryBump()
                            }
                            latestOnLevelChange(LevelHudState(YoinSymbols.Brightness, level, res.overscrollFraction))
                        }
                        DragAxis.SwipeDownPage -> {
                            travel += drag.y
                            downVelocity.addPosition(change.uptimeMillis, Offset(0f, travel))
                            latestSwipeDown?.drag(travel)
                        }
                        DragAxis.SwipeEnterFullscreen -> {
                            val was = -travel >= exitDistance
                            travel += drag.y
                            downVelocity.addPosition(change.uptimeMillis, Offset(0f, travel))
                            val up = (-travel).coerceAtLeast(0f)
                            val committed = up >= exitDistance
                            enterRide?.trySend(
                                SwipeEnterSample(
                                    progress = (up / enterSpanPx).coerceIn(0f, 1f),
                                    committed = committed,
                                ),
                            )
                            if (was != committed) {
                                if (committed) rich.boundaryBump() else rich.scrubTick()
                            }
                        }
                        DragAxis.SwipeExitFullscreen -> {
                            val was = travel >= exitDistance
                            travel += drag.y
                            ride?.trySend(travel.coerceAtLeast(0f) / (size.height * SwipeRideFraction))
                            if (was != (travel >= exitDistance)) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            }
                        }
                        DragAxis.None -> Unit
                    }
                }

                var ended = false
                try {
                    onDrag(press.change, press.overSlop)
                    ended = drag(press.change.id) { c ->
                        onDrag(c, if (minimal) Offset(c.positionChange().x, 0f) else c.positionChange())
                    }
                } finally {
                    if (ended && axis == DragAxis.Seek && s != null && seekDuration > 0L && !seekSnapped) {
                        s.onCommit(seekTargetMs)
                        haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                    }
                    s?.onClear()

                    val exits = ended && axis == DragAxis.SwipeExitFullscreen && travel >= exitDistance && latestFullscreen
                    if (exits) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    val r = ride
                    when {
                        r != null && exits -> r.close()
                        r != null -> r.close(CancellationException("swipe back cancelled"))
                        exits -> latestSwipeExit?.invoke()
                    }
                    val enters = axis == DragAxis.SwipeEnterFullscreen && ended && !latestFullscreen && run {
                        val up = -travel
                        up >= exitDistance || (up >= flick && downVelocity.calculateVelocity().y < -flickSpeed)
                    }
                    val er = enterRide
                    when {
                        er != null && enters -> er.close()
                        er != null -> er.close(CancellationException("swipe enter cancelled"))
                    }
                    if (enters) latestSwipeEnter?.invoke()
                    if (axis == DragAxis.SwipeDownPage) {
                        if (ended) latestSwipeDown?.end(travel, downVelocity.calculateVelocity().y)
                        else latestSwipeDown?.end(0f, 0f)
                    }
                    latestOnLevelChange(null)
                }
            }
        }
}

/** Shared top-center capsule HUD for volume & brightness drags (with overscroll spring & mute icon morph). */
@Composable
internal fun PlayerLevelHud(
    level: LevelHudState?,
    visible: Boolean,
    insets: Boolean,
    modifier: Modifier = Modifier,
) {
    var last by remember { mutableStateOf(LevelHudState(YoinSymbols.VolumeUp, 0f)) }
    if (level != null) last = level
    val targetOverscroll = if (visible && level != null) level.overscroll else 0f
    val bounce by animateFloatAsState(
        targetValue = targetOverscroll,
        animationSpec = YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive),
        label = "levelOverscroll",
    )
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(YoinMotion.fastEffectsSpec()) + slideInVertically(YoinMotion.fastSpatialSpec()) { -it / 2 },
        exit = fadeOut(YoinMotion.fastEffectsSpec()) + slideOutVertically(YoinMotion.fastSpatialSpec()) { -it / 2 },
        modifier = modifier
            .then(if (insets) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
            .padding(top = 24.dp)
            .graphicsLayer { translationY = bounce * 4.dp.toPx() },
    ) {
        val motion = MaterialTheme.motionScheme
        Surface(
            shape = YoinShapeTokens.Full,
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.92f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    targetState = last.icon,
                    transitionSpec = {
                        (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec(), initialScale = 0.7f)) togetherWith
                            fadeOut(motion.fastEffectsSpec())
                    },
                    label = "levelIcon",
                ) { ic ->
                    Icon(ic, contentDescription = null, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                LinearWavyProgressIndicator(
                    progress = { last.value },
                    modifier = Modifier.width(120.dp),
                    amplitude = { 0f },
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    "${(last.value * 100).roundToInt()}",
                    style = MaterialTheme.typography.labelLarge.withTabularFigures(),
                    modifier = Modifier.widthIn(min = 28.dp),
                )
            }
        }
    }
}

/** Shared fullscreen lock toggle at the start edge. */
@Composable
internal fun PlayerLockButton(
    locked: Boolean,
    visible: Boolean,
    turned: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(YoinMotion.defaultEffectsSpec()) + scaleIn(YoinMotion.fastSpatialSpec(), initialScale = 0.7f),
        exit = fadeOut(YoinMotion.defaultEffectsSpec()) + scaleOut(YoinMotion.fastSpatialSpec(), targetScale = 0.7f),
        modifier = modifier
            .then(if (turned) Modifier else Modifier.windowInsetsPadding(WindowInsets.displayCutout))
            .padding(start = 16.dp),
    ) {
        val lockContainer by animateColorAsState(
            if (locked) MaterialTheme.colorScheme.primary else LockCornerPlate,
            YoinMotion.defaultEffectsSpec(),
            label = "lockContainer",
        )
        val lockContent by animateColorAsState(
            if (locked) MaterialTheme.colorScheme.onPrimary else OnVideo,
            YoinMotion.defaultEffectsSpec(),
            label = "lockContent",
        )
        FilledIconButton(
            onClick = {
                haptics.performHapticFeedback(if (!locked) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                onToggle()
            },
            shapes = IconButtonDefaults.shapes(),
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = lockContainer, contentColor = lockContent),
        ) {
            Icon(YoinSymbols.Lock, contentDescription = if (locked) "解锁" else "锁定")
        }
    }
}
