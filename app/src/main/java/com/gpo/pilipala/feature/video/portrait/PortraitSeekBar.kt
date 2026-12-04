package com.gpo.pilipala.feature.video.portrait

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.feature.player.BiliPlayerState
import com.gpo.pilipala.feature.player.MinimalSeekPillCard
import com.gpo.pilipala.feature.player.PiliPlayerController
import com.gpo.pilipala.feature.player.SeekHysteresisDp
import com.gpo.pilipala.feature.player.SeekSnap
import com.gpo.pilipala.feature.player.SnapCaught
import com.gpo.pilipala.feature.player.SnapNone
import com.gpo.pilipala.feature.player.SnapReleased
import com.gpo.pilipala.feature.player.VideoInk
import com.gpo.pilipala.feature.player.drawSeekTrack
import com.gpo.pilipala.feature.player.rememberDualTrackColors
import com.gpo.pilipala.feature.player.rememberSpringSeekVisual
import com.gpo.pilipala.feature.player.trackSeekCaptureMs
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.pilipala.ui.theme.YoinMotionRole
import com.gpo.pilipala.ui.theme.rememberRichHaptics
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/** Touch zone of the seek bar (the bar itself is a 2dp line at its bottom). */
internal val SeekZone = 24.dp

/**
 * The thin progress line at the bottom of the picture. 2dp at rest; a touch swells it on a
 * spring, a horizontal drag scrubs with MD3E dual-progress + live magnetic snap (showing the
 * Minimal fused-to-split readout pill above it) and the release commits; a tap seeks
 * straight there. A vertical move hands the gesture back to the pager.
 */
@Composable
internal fun ImmersiveSeekBar(
    ctrl: PiliPlayerController?,
    state: BiliPlayerState,
    onScrubbingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 0.dp,
) {
    val haptic = LocalHapticFeedback.current
    val rich = rememberRichHaptics()
    var pressed by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var snappedToLive by remember { mutableStateOf(false) }
    var transitionSeq by remember { mutableIntStateOf(0) }
    var transitionDir by remember { mutableIntStateOf(0) }

    val grow by animateFloatAsState(
        targetValue = if (scrubbing) 1f else if (pressed) 0.5f else 0f,
        animationSpec = YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive),
        label = "immersiveSeekGrow",
    )
    val thickness by animateDpAsState(
        targetValue = if (scrubbing) 8.dp else if (pressed) 6.dp else 2.dp,
        animationSpec = YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive),
        label = "seekThickness",
    )
    val latestDuration by rememberUpdatedState(state.durationMs)
    val latestScrubbingChange by rememberUpdatedState(onScrubbingChange)

    // While playing, the line follows the player's exact clock every frame (drawn only, no recomposition).
    val clock = remember { mutableLongStateOf(state.positionMs) }
    LaunchedEffect(ctrl, state.isPlaying, scrubbing) {
        if (ctrl != null && state.isPlaying) {
            while (true) {
                withFrameMillis { }
                clock.longValue = ctrl.exactPositionMs()
            }
        } else {
            snapshotFlow { state.positionMs }.collect { clock.longValue = it }
        }
    }

    val liveSec by remember(clock) { derivedStateOf { clock.longValue / 1000L } }
    val liveDisplayMs = liveSec * 1000L

    val springVisual = rememberSpringSeekVisual(
        active = scrubbing && state.durationMs > 0L,
        snapped = snappedToLive,
        logicalFrac = {
            // The live position springs: onto the target while snapped, back home when it lets go.
            val d = state.durationMs.coerceAtLeast(1L)
            val l = (clock.longValue.toFloat() / d).coerceIn(0f, 1f)
            if (snappedToLive) scrubFraction else l
        },
        transitionSeq = transitionSeq,
        transitionDir = transitionDir,
    )
    val lastTargetFrac = remember { floatArrayOf(0f) }
    val lastSnapped = remember { booleanArrayOf(false) }
    val dualColors = rememberDualTrackColors(VideoInk)

    // The target stays under the finger; playback running up to it snaps too.
    val barSnap = remember { SeekSnap(carry = false) }
    LaunchedEffect(scrubbing) {
        if (!scrubbing) return@LaunchedEffect
        while (scrubbing && barSnap.active) {
            withFrameMillis { }
            if (!scrubbing || !barSnap.active) break
            val step = barSnap.tick(ctrl?.exactPositionMs() ?: state.positionMs)
            if (step == SnapNone || !scrubbing || !barSnap.active) continue
            if (step == SnapCaught) haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            snappedToLive = barSnap.snapped
            transitionDir = step
            transitionSeq++
        }
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        AnimatedVisibility(
            visible = scrubbing,
            enter = fadeIn(YoinMotion.defaultEffectsSpec()) + scaleIn(YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive), initialScale = 0.85f),
            exit = fadeOut(YoinMotion.fastEffectsSpec()) + scaleOut(YoinMotion.fastSpatialSpec(), targetScale = 0.9f),
        ) {
            val d = state.durationMs
            val targetMs = if (snappedToLive) liveDisplayMs else (scrubFraction * d).toLong()
            MinimalSeekPillCard(
                liveDisplayMs = liveDisplayMs,
                targetMs = targetMs,
                snapped = snappedToLive,
                big = false,
                modifier = Modifier.padding(bottom = 26.dp),
            )
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(SeekZone)
                .pointerInput(state) {
                    val hysteresisPx = SeekHysteresisDp.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val dur = latestDuration
                        if (dur <= 0) return@awaitEachGesture
                        val pad = horizontalPadding.toPx()
                        val w = (size.width - pad * 2).coerceAtLeast(1f)
                        val captureMs = trackSeekCaptureMs(dur, w, density)
                        val breakawayMs = captureMs + (hysteresisPx * dur / w).toLong()
                        fun fractionAt(x: Float) = ((x - pad) / w).coerceIn(0f, 1f)
                        fun liveMs() = ctrl?.exactPositionMs() ?: state.positionMs
                        val slop = viewConfiguration.touchSlop
                        pressed = true
                        var fraction = fractionAt(down.position.x)
                        var dragging = false
                        var cancelled = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = change.position.x - down.position.x
                            val dy = change.position.y - down.position.y
                            if (!dragging) {
                                if (abs(dy) > slop && abs(dy) > abs(dx)) {
                                    cancelled = true
                                    break
                                }
                                if (abs(dx) > slop) {
                                    dragging = true
                                    fraction = fractionAt(change.position.x)
                                    // Started away from the playhead: coming back to it snaps; on it: the first nudge is free.
                                    barSnap.begin(
                                        liveMs = liveMs(),
                                        targetMs = (fraction * dur).toLong(),
                                        captureMs = captureMs,
                                        breakawayMs = breakawayMs,
                                        durationMs = dur,
                                    )
                                    scrubFraction = fraction
                                    snappedToLive = false
                                    scrubbing = true
                                    latestScrubbingChange(true)
                                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                }
                            }
                            if (dragging) {
                                fraction = fractionAt(change.position.x)
                                val step = barSnap.move((fraction * dur).toLong(), liveMs())
                                if (step == SnapReleased) {
                                    rich.scrubTick()
                                    transitionDir = step
                                    transitionSeq++
                                } else if (step == SnapCaught) {
                                    haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                    transitionDir = step
                                    transitionSeq++
                                }
                                scrubFraction = fraction
                                snappedToLive = barSnap.snapped
                                change.consume()
                            }
                        }
                        val commitBar = !cancelled && (!dragging || !barSnap.snapped)
                        barSnap.end()
                        pressed = false
                        if (dragging) {
                            scrubbing = false
                            snappedToLive = false
                            latestScrubbingChange(false)
                        }
                        if (commitBar) {
                            val target = (fraction * latestDuration).toLong()
                            state.seekTo(target)
                            clock.longValue = target
                            if (dragging) haptic.performHapticFeedback(HapticFeedbackType.GestureEnd)
                        }
                    }
                }
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val d = state.durationMs
            val pad = horizontalPadding.toPx()
            val cy = size.height - 7.dp.toPx()
            val th = thickness.toPx()
            val livePos = if (state.isPlaying) clock.longValue else state.positionMs
            val liveFrac = if (d > 0L) (livePos.toFloat() / d).coerceIn(0f, 1f) else 0f
            val buffered = if (d > 0L) ((ctrl?.bufferedMs ?: 0L).toFloat() / d).coerceIn(0f, 1f) else 0f
            val g = grow
            var liveDrawn = liveFrac
            val previewFrac: Float? = if (scrubbing && d > 0L) {
                // The target follows the finger; while snapped the live position rides onto it.
                liveDrawn = ((if (snappedToLive) scrubFraction else liveFrac) + springVisual.residual.value).coerceIn(0f, 1f)
                springVisual.lastVisualFrac = liveDrawn
                lastTargetFrac[0] = scrubFraction
                lastSnapped[0] = snappedToLive
                scrubFraction
            } else if (g > 0.01f && !pressed) {
                if (lastSnapped[0]) liveFrac else lastTargetFrac[0]
            } else {
                springVisual.lastVisualFrac = liveFrac
                null
            }
            val handleTintSnapped = snappedToLive && abs(springVisual.residual.value) < 0.002f
            drawSeekTrack(
                ink = VideoInk,
                dualColors = dualColors,
                live = liveDrawn,
                preview = previewFrac,
                buffered = buffered,
                thickness = th,
                grow = if (previewFrac != null) g else 0f,
                snappedToLive = handleTintSnapped,
                wellFraction = 0f,
                detachKick = springVisual.detachKick.value,
                chapterStarts = emptyList(),
                horizontalInsetPx = pad,
                centerY = cy,
                outerCornerScale = 1f,
            )
        }
    }
}
