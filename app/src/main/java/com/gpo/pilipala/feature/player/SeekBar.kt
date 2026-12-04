package com.gpo.pilipala.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.gpo.pilipala.ui.theme.ContinuousRoundedCornerShape
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.pilipala.ui.theme.YoinMotionRole
import com.gpo.pilipala.ui.theme.YoinShapeTokens
import com.gpo.pilipala.ui.theme.rememberRichHaptics
import com.gpo.pilipala.ui.theme.withTabularFigures
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private const val ShortVideoMs = 6 * 60_000L

/**
 * Where the seek bar sits inside the player frame and what it is scrubbing to, so the
 * floating time bubble (drawn in the frame's top layer, over the picture) can ride above
 * the thumb whichever strip the bar lives in.
 */
@Stable
internal class SeekScrub {
    /** Scrub position 0..1 while the bar is pressed, else null. */
    var fraction by mutableStateOf<Float?>(null)
    var snappedToLive by mutableStateOf(false)
    var wellFraction by mutableFloatStateOf(0f)
    var transitionSeq by mutableIntStateOf(0)
    var transitionDir by mutableIntStateOf(0)
    var trackLeft by mutableFloatStateOf(0f)
    var trackWidth by mutableFloatStateOf(0f)
    var trackTop by mutableFloatStateOf(0f)
}

@Immutable
internal data class DualTrackColors(
    val previewForward: Color,
    val previewRewind: Color,
    val liveStem: Color,
    val thumbActive: Color,
    val thumbSnapped: Color,
)

@Composable
internal fun rememberDualTrackColors(ink: PlayerInk): DualTrackColors {
    val cs = MaterialTheme.colorScheme
    return if (ink == VideoInk) {
        DualTrackColors(
            previewForward = cs.primary.copy(alpha = 0.78f),
            previewRewind = ink.trackPlayed.copy(alpha = 0.28f),
            liveStem = OnVideo.copy(alpha = 0.96f),
            thumbActive = cs.primary,
            thumbSnapped = OnVideo,
        )
    } else {
        DualTrackColors(
            previewForward = cs.primary.copy(alpha = 0.36f),
            previewRewind = ink.trackPlayed.copy(alpha = 0.28f),
            liveStem = cs.onSurface.copy(alpha = 0.85f),
            thumbActive = cs.primary,
            thumbSnapped = cs.primary,
        )
    }
}

internal data class DualSeekGeometry(
    val solidEndX: Float,
    val bridgeStartX: Float,
    val bridgeEndX: Float,
    val isRewind: Boolean,
    val showLiveStem: Boolean,
)

/**
 * Splits a progress track of [widthPx] into a solid played bar ([0..solidEndX]),
 * a forward/rewind delta bridge ([bridgeStartX..bridgeEndX]), and a visibility flag
 * for the live playhead stem (tucked neatly into the target handle's cutout gap when close).
 */
internal fun computeDualSeekGeometry(
    widthPx: Float,
    liveFrac: Float,
    targetFrac: Float,
    handleHalfPx: Float,
    handleGapPx: Float,
    liveStemHalfPx: Float,
    liveGapPx: Float,
    tuckPaddingPx: Float,
): DualSeekGeometry {
    if (widthPx <= 0f) return DualSeekGeometry(0f, 0f, 0f, isRewind = false, showLiveStem = false)
    val liveX = widthPx * liveFrac.coerceIn(0f, 1f)
    val targetX = widthPx * targetFrac.coerceIn(0f, 1f)
    val isRewind = targetX < liveX - 0.5f
    val dist = abs(targetX - liveX)
    val showLiveStem = dist > (handleHalfPx + handleGapPx + liveStemHalfPx + tuckPaddingPx)
    val solidEndX = (
        if (showLiveStem) {
            if (isRewind) targetX - handleHalfPx - handleGapPx else liveX - liveStemHalfPx - liveGapPx
        } else {
            targetX - handleHalfPx - handleGapPx
        }
        ).coerceIn(0f, widthPx)
    val hasBridge = dist > handleHalfPx + handleGapPx + 1f
    val bridgeStartX: Float
    val bridgeEndX: Float
    if (hasBridge) {
        if (isRewind) {
            bridgeStartX = (targetX + handleHalfPx + handleGapPx).coerceIn(0f, widthPx)
            bridgeEndX = (if (showLiveStem) liveX - liveStemHalfPx - liveGapPx else liveX).coerceIn(0f, widthPx)
        } else {
            bridgeStartX = (if (showLiveStem) liveX + liveStemHalfPx + liveGapPx else liveX).coerceIn(0f, widthPx)
            bridgeEndX = (targetX - handleHalfPx - handleGapPx).coerceIn(0f, widthPx)
        }
    } else {
        bridgeStartX = 0f
        bridgeEndX = 0f
    }
    return DualSeekGeometry(
        solidEndX = solidEndX,
        bridgeStartX = bridgeStartX,
        bridgeEndX = bridgeEndX,
        isRewind = isRewind,
        showLiveStem = showLiveStem,
    )
}

@Stable
internal class SpringSeekVisual {
    val residual = Animatable(0f)
    val detachKick = Animatable(0f)
    var lastVisualFrac = 0f
}

/**
 * Adds C0-continuous Expressive spring pop-out / magnetic snap-back residuals over a
 * zero-lag logical seek fraction, keeping normal dragging 1:1 responsive.
 */
@Composable
internal fun rememberSpringSeekVisual(
    active: Boolean,
    snapped: Boolean,
    logicalFrac: () -> Float,
    transitionSeq: Int,
    transitionDir: Int,
): SpringSeekVisual {
    val visual = remember { SpringSeekVisual() }
    val latestLogical by rememberUpdatedState(logicalFrac)
    val latestSnapped by rememberUpdatedState(snapped)
    val latestActive by rememberUpdatedState(active)
    val springSpec = YoinMotion.fastSpatialSpec<Float>(YoinMotionRole.Expressive)

    LaunchedEffect(transitionSeq) {
        if (!latestActive || transitionSeq <= 0) return@LaunchedEffect
        val newLogical = latestLogical().coerceIn(0f, 1f)
        val delta = (visual.lastVisualFrac - newLogical).coerceIn(-0.35f, 0.35f)
        launch {
            visual.residual.snapTo(delta)
            visual.residual.animateTo(0f, springSpec)
        }
        launch {
            visual.detachKick.snapTo(if (transitionDir > 0) 0.24f else if (!latestSnapped) 0f else -0.12f)
            visual.detachKick.animateTo(0f, springSpec)
        }
    }

    LaunchedEffect(active) {
        if (!active) {
            visual.residual.snapTo(0f)
            visual.detachKick.snapTo(0f)
        }
    }

    return visual
}

/**
 * The playhead, read every frame while playing (ExoPlayer interpolates between the
 * controller's 4 Hz ticks), so the played edge glides instead of stepping. Read it only
 * in draw lambdas: it changes every frame.
 */
@Composable
internal fun rememberLivePosition(ctrl: PiliPlayerController, running: Boolean): State<Long> {
    val live: MutableLongState = remember { mutableLongStateOf(ctrl.positionMs) }
    val playing = ctrl.isPlaying
    val seekGen = ctrl.seekGeneration
    LaunchedEffect(playing, running, seekGen) {
        live.longValue = ctrl.exactPositionMs()
        if (playing && running) {
            while (isActive) withFrameMillis { live.longValue = ctrl.exactPositionMs() }
        } else {
            snapshotFlow { ctrl.positionMs }.collect { live.longValue = it }
        }
    }
    return live
}

/**
 * The seek bar: a thin rounded track over the picture (played white, buffered and rest
 * white at lower strengths). Pressing it or dragging horizontally on the picture thickens
 * the track, grows a pill thumb on a spring, and splits real-time playback from target preview.
 */
@Composable
internal fun PlayerSeekBar(
    ctrl: PiliPlayerController,
    scrub: SeekScrub,
    onPoke: () -> Unit,
    frame: () -> androidx.compose.ui.layout.LayoutCoordinates?,
    modifier: Modifier = Modifier,
    running: Boolean = true,
    feedback: GestureFeedback? = null,
) {
    val haptics = LocalHapticFeedback.current
    val rich = rememberRichHaptics()
    var pressed by remember { mutableStateOf(false) }
    val gestureSeeking = feedback?.seekActive == true
    val activePreview = pressed || gestureSeeking
    val grow = animateFloatAsState(
        targetValue = if (activePreview) 1f else 0f,
        animationSpec = YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive),
        label = "seekGrow",
    )
    val live = rememberLivePosition(ctrl, running || activePreview)
    val duration = ctrl.durationMs
    val chapters = ctrl.chapters
    val latestChapters by rememberUpdatedState(chapters)
    val latestPoke by rememberUpdatedState(onPoke)
    // 跳过片段 as blocks in the tertiary colour; one just skipped closes up about its middle,
    // then opens again so the bar still shows where it was.
    val skips = ctrl.skips
    val skipColor = MaterialTheme.colorScheme.tertiary
    val closing = remember { Animatable(1f) }
    val lastSkip = ctrl.lastSkip
    val closeSpec = YoinMotion.slowSpatialSpec<Float>(YoinMotionRole.Standard)
    LaunchedEffect(lastSkip) {
        closing.snapTo(1f)
        if (lastSkip != null) {
            closing.animateTo(0f, closeSpec)
            closing.animateTo(1f, closeSpec)
        }
    }

    val directScrubbing = scrub.fraction != null
    val snapped = when {
        directScrubbing -> scrub.snappedToLive
        gestureSeeking -> feedback?.seekSnapped == true
        else -> false
    }
    val seq = if (directScrubbing) scrub.transitionSeq else (feedback?.seekTransitionSeq ?: 0)
    val dir = if (directScrubbing) scrub.transitionDir else (feedback?.seekTransitionDir ?: 0)
    val springVisual = rememberSpringSeekVisual(
        active = activePreview && duration > 0L,
        snapped = snapped,
        logicalFrac = {
            // What springs is the live position: onto the target while snapped, back home when it lets go.
            val d = duration.coerceAtLeast(1L)
            val l = (live.value.toFloat() / d).coerceIn(0f, 1f)
            val target = when {
                scrub.fraction != null -> scrub.fraction ?: l
                feedback?.seekActive == true -> ((feedback.seekTargetAt(live.value) ?: live.value).toFloat() / d).coerceIn(0f, 1f)
                else -> l
            }
            if (snapped) target else l
        },
        transitionSeq = seq,
        transitionDir = dir,
    )
    val lastTargetFrac = remember { floatArrayOf(0f) }
    val lastSnapped = remember { booleanArrayOf(false) }

    // Pressing the bar: the target stays under the finger; playback running up to it snaps too.
    val barSnap = remember { SeekSnap(carry = false) }
    LaunchedEffect(pressed) {
        if (!pressed) return@LaunchedEffect
        while (pressed && barSnap.active) {
            withFrameMillis { }
            if (!pressed || !barSnap.active) break
            val step = barSnap.tick(ctrl.exactPositionMs())
            if (step == SnapNone || !pressed || !barSnap.active) continue
            if (step == SnapCaught) haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            scrub.snappedToLive = barSnap.snapped
            scrub.transitionDir = step
            scrub.transitionSeq++
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .onGloballyPositioned { c ->
                val f = frame()
                val origin = if (f != null && f.isAttached && c.isAttached) f.localPositionOf(c, Offset.Zero) else Offset.Zero
                scrub.trackLeft = origin.x
                scrub.trackWidth = c.size.width.toFloat()
                scrub.trackTop = origin.y + c.size.height / 2f
            }
            .pointerInput(duration) {
                val hysteresisPx = SeekHysteresisDp.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (duration <= 0L) return@awaitEachGesture
                    down.consume()
                    fun at(x: Float) = (x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    val wPx = size.width.toFloat().coerceAtLeast(1f)
                    val captureMs = trackSeekCaptureMs(duration, wPx, density)
                    val breakawayMs = captureMs + (hysteresisPx * duration / wPx).toLong()
                    var f = at(down.position.x)
                    // Pressed away from the playhead: coming back to it snaps; pressed on it: the first nudge is free.
                    barSnap.begin(
                        liveMs = ctrl.exactPositionMs(),
                        targetMs = (f * duration).toLong(),
                        captureMs = captureMs,
                        breakawayMs = breakawayMs,
                        durationMs = duration,
                    )
                    pressed = true
                    scrub.fraction = f
                    scrub.snappedToLive = false
                    scrub.wellFraction = 0f
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    latestPoke()
                    var lastChapter = latestChapters.at((f * duration).toLong())
                    var committed = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                committed = true
                                break
                            }
                            f = at(change.position.x)
                            change.consume()
                            val step = barSnap.move((f * duration).toLong(), ctrl.exactPositionMs())
                            if (step == SnapReleased) {
                                rich.scrubTick()
                                scrub.transitionDir = step
                                scrub.transitionSeq++
                            } else if (step == SnapCaught) {
                                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                scrub.transitionDir = step
                                scrub.transitionSeq++
                            }
                            scrub.fraction = f
                            scrub.snappedToLive = barSnap.snapped
                            val chapter = latestChapters.at((f * duration).toLong())
                            if (chapter != lastChapter) {
                                lastChapter = chapter
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
                            }
                            latestPoke()
                        }
                    } finally {
                        val commitBar = committed && !barSnap.snapped
                        barSnap.end()
                        pressed = false
                        if (commitBar) {
                            ctrl.seekTo((f * duration).toLong())
                            haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                        }
                        scrub.fraction = null
                        scrub.snappedToLive = false
                        scrub.wellFraction = 0f
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val ink = LocalPlayerInk.current
        val dualColors = rememberDualTrackColors(ink)
        // 高能进度条: the audience's heat as a soft hill standing on the track.
        val heat = ctrl.heat
        val heatColor = (if (ink == VideoInk) MaterialTheme.colorScheme.primary else ink.trackPlayed).copy(alpha = 0.42f)
        val heatModifier = remember(heat, duration, heatColor) {
            Modifier.fillMaxSize().heatArea(
                heat = heat,
                durationMs = duration,
                color = heatColor,
                height = 9.dp,
                baseline = { size -> size / 2f - (3.dp + 5.dp * grow.value).toPx() / 2f - 1.dp.toPx() },
                alpha = { 0.6f + 0.4f * grow.value.coerceIn(0f, 1f) },
            )
        }
        Spacer(heatModifier)
        Canvas(
            Modifier
                .fillMaxSize()
                // Offscreen, so the chapter and thumb gaps can be cut out of the track.
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val d = duration
            val g = grow.value
            val liveFrac = if (d > 0) (live.value.toFloat() / d).coerceIn(0f, 1f) else 0f
            val buffered = if (d > 0) (ctrl.bufferedMs.toFloat() / d).coerceIn(0f, 1f) else 0f
            val activeNow = (scrub.fraction != null || feedback?.seekActive == true) && d > 0L
            var liveDrawn = liveFrac
            val visualFrac: Float? = if (activeNow) {
                // The target follows the finger; while snapped the live position rides onto it.
                val target = when {
                    scrub.fraction != null -> scrub.fraction ?: liveFrac
                    feedback?.seekActive == true -> ((feedback.seekTargetAt(live.value) ?: live.value).toFloat() / d).coerceIn(0f, 1f)
                    else -> liveFrac
                }
                liveDrawn = ((if (snapped) target else liveFrac) + springVisual.residual.value).coerceIn(0f, 1f)
                springVisual.lastVisualFrac = liveDrawn
                lastTargetFrac[0] = target
                lastSnapped[0] = snapped
                target
            } else if (g > 0.01f) {
                // Let go while snapped: the handle folds away where playback carries on.
                if (lastSnapped[0]) liveFrac else lastTargetFrac[0]
            } else {
                springVisual.lastVisualFrac = liveFrac
                null
            }
            val handleTintSnapped = snapped && abs(springVisual.residual.value) < 0.002f
            drawSeekTrack(
                ink = ink,
                dualColors = dualColors,
                live = liveDrawn,
                preview = visualFrac,
                buffered = buffered,
                thickness = (3.dp + 5.dp * g).toPx(),
                grow = g,
                snappedToLive = handleTintSnapped,
                wellFraction = 0f,
                detachKick = springVisual.detachKick.value,
                chapterStarts = if (d > 0) chapters.mapNotNull { c -> (c.fromMs.toFloat() / d).takeIf { it > 0.002f && it < 0.998f } } else emptyList(),
                segments = if (d > 0) {
                    skips.map { sk ->
                        var a = (sk.startMs.toFloat() / d).coerceIn(0f, 1f)
                        var b = (sk.endMs.toFloat() / d).coerceIn(0f, 1f)
                        if (sk.id == lastSkip?.id) {
                            val mid = (a + b) / 2f
                            val half = (b - a) / 2f * closing.value
                            a = mid - half
                            b = mid + half
                        }
                        a to b
                    }
                } else {
                    emptyList()
                },
                segmentColor = skipColor,
            )
        }
    }
}

private fun DrawScope.drawSplitBar(
    color: Color,
    from: Float,
    to: Float,
    top: Float,
    th: Float,
    leftRadius: Float,
    rightRadius: Float,
) {
    val len = to - from
    if (len <= 0.5f || th <= 0.5f) return
    val maxR = minOf(len / 2f, th / 2f)
    val rl = CornerRadius(minOf(leftRadius, maxR))
    val rr = CornerRadius(minOf(rightRadius, maxR))
    if (rl == rr) {
        drawRoundRect(color, Offset(from, top), Size(len, th), rl)
    } else {
        val path = Path().apply {
            addRoundRect(
                RoundRect(
                    left = from,
                    top = top,
                    right = to,
                    bottom = top + th,
                    topLeftCornerRadius = rl,
                    topRightCornerRadius = rr,
                    bottomRightCornerRadius = rr,
                    bottomLeftCornerRadius = rl,
                ),
            )
        }
        drawPath(path, color)
    }
}

/** MD3 Expressive split-bridge track + live stem + vertical pill handle with clear cutouts. */
internal fun DrawScope.drawSeekTrack(
    ink: PlayerInk,
    dualColors: DualTrackColors,
    live: Float,
    preview: Float?,
    buffered: Float,
    thickness: Float,
    grow: Float,
    snappedToLive: Boolean,
    wellFraction: Float,
    detachKick: Float,
    chapterStarts: List<Float>,
    segments: List<Pair<Float, Float>> = emptyList(),
    segmentColor: Color = Color.Unspecified,
    horizontalInsetPx: Float = 0f,
    centerY: Float = size.height / 2f,
    outerCornerScale: Float = 1f,
) {
    val x0 = horizontalInsetPx
    val w = (size.width - horizontalInsetPx * 2f).coerceAtLeast(1f)
    val cy = centerY
    val th = thickness.coerceAtLeast(1f)
    val top = cy - th / 2f
    val rOuter = (th / 2f) * outerCornerScale.coerceIn(0f, 1f)
    val rInner = minOf(2.dp.toPx(), th / 2f) * outerCornerScale.coerceIn(0f, 1f)

    drawSplitBar(ink.trackRest, x0, x0 + w, top, th, rOuter, rOuter)
    drawSplitBar(ink.trackBuffered, x0, x0 + w * buffered.coerceIn(0f, 1f), top, th, rOuter, rInner)

    val gl = grow.coerceIn(0f, 1.2f)
    if (gl <= 0.01f || preview == null) {
        drawSplitBar(ink.trackPlayed, x0, x0 + w * live.coerceIn(0f, 1f), top, th, rOuter, rOuter)
        for ((a, b) in segments) {
            if (w * (b - a) > 0.5f) drawRect(segmentColor, Offset(x0 + w * a, top), Size(w * (b - a), th))
        }
        return
    }

    val gClamped = gl.coerceAtMost(1f)
    val handleW = 4.dp.toPx()
    val handleGap = 3.dp.toPx() * gClamped
    val liveStemW = 2.5.dp.toPx()
    val liveGap = 2.dp.toPx() * gClamped
    val tugPx = if (snappedToLive) wellFraction.coerceIn(-1f, 1f) * 1.5.dp.toPx() else 0f
    val rawTargetX = x0 + w * preview.coerceIn(0f, 1f) + tugPx
    val targetX = rawTargetX.coerceIn(x0, x0 + w)
    val effectivePreview = ((targetX - x0) / w).coerceIn(0f, 1f)

    val geom = computeDualSeekGeometry(
        widthPx = w,
        liveFrac = live,
        targetFrac = effectivePreview,
        handleHalfPx = handleW / 2f,
        handleGapPx = handleGap,
        liveStemHalfPx = liveStemW / 2f,
        liveGapPx = liveGap,
        tuckPaddingPx = 2.dp.toPx(),
    )

    // 1. Solid played up to earlier of live / target cutout
    if (geom.solidEndX > 0.5f) {
        drawSplitBar(ink.trackPlayed, x0, x0 + geom.solidEndX, top, th, rOuter, rInner)
    }

    // 2. Forward gain / rewind ghost bridge
    if (geom.bridgeEndX - geom.bridgeStartX > 0.8f) {
        val bridgeColor = if (geom.isRewind) dualColors.previewRewind else dualColors.previewForward
        drawSplitBar(bridgeColor, x0 + geom.bridgeStartX, x0 + geom.bridgeEndX, top, th, rInner, rInner)
    }

    // 3. Skip segments
    for ((a, b) in segments) {
        if (w * (b - a) > 0.5f) drawRect(segmentColor, Offset(x0 + w * a, top), Size(w * (b - a), th))
    }

    // 4. Chapter starts: 2dp gaps through the track (kept clear of the handle)
    val gap = 2.dp.toPx()
    for (c in chapterStarts) {
        val cx = x0 + w * c
        if (abs(cx - targetX) > handleW / 2f + handleGap + 1f) {
            drawRect(Color.Black, Offset(cx - gap / 2f, top - 1f), Size(gap, th + 2f), blendMode = BlendMode.Clear)
        }
    }

    // 5. Real-time playback anchor stem
    val liveX = x0 + w * live.coerceIn(0f, 1f)
    if (geom.showLiveStem) {
        val stemH = th + 5.dp.toPx() * gClamped
        drawRect(
            Color.Black,
            Offset(liveX - liveStemW / 2f - liveGap, top - 1f),
            Size(liveStemW + liveGap * 2f, th + 2f),
            blendMode = BlendMode.Clear,
        )
        drawRoundRect(
            dualColors.liveStem,
            Offset(liveX - liveStemW / 2f, cy - stemH / 2f),
            Size(liveStemW, stemH),
            CornerRadius(liveStemW / 2f, liveStemW / 2f),
        )
    }

    // 6. Target MD3E vertical pill handle with clear cutout on both sides
    val baseHandleH = (th + 11.dp.toPx()) * gClamped + (gl - gClamped) * 6.dp.toPx()
    val handleH = (baseHandleH * (1f + detachKick)).coerceAtLeast(th)
    drawRect(
        Color.Black,
        Offset(targetX - handleW / 2f - handleGap, top - 1f),
        Size(handleW + handleGap * 2f, th + 2f),
        blendMode = BlendMode.Clear,
    )
    drawRoundRect(
        if (snappedToLive) dualColors.thumbSnapped else dualColors.thumbActive,
        Offset(targetX - handleW / 2f, cy - handleH / 2f),
        Size(handleW, handleH),
        CornerRadius(handleW / 2f, handleW / 2f),
    )
}

/**
 * The 2dp progress line along the bottom edge of the picture while the controls are hidden.
 * Morphs in place into an elevated, inset 8dp MD3E dual-progress bar with heat curve &
 * chapter notches during horizontal picture seek drags. Zero extra layout height or touch
 * interception.
 */
@Composable
internal fun ProgressHairline(
    ctrl: PiliPlayerController,
    feedback: GestureFeedback,
    fullscreen: Boolean,
    alpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val shownNow by remember { derivedStateOf { alpha() > 0.01f } }
    val duration = ctrl.durationMs
    val seeking = feedback.seekActive && duration > 0L
    val grow by animateFloatAsState(
        targetValue = if (seeking) 1f else 0f,
        animationSpec = YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive),
        label = "hairlineGrow",
    )
    val effects by animateFloatAsState(
        targetValue = if (seeking) 1f else 0f,
        animationSpec = YoinMotion.fastEffectsSpec(),
        label = "hairlineEffects",
    )
    val live = rememberLivePosition(ctrl, seeking || (shownNow && duration in 1..ShortVideoMs))
    val springVisual = rememberSpringSeekVisual(
        active = seeking,
        snapped = feedback.seekSnapped,
        logicalFrac = {
            // The live position springs: onto the target while snapped, back home when it lets go.
            val d = duration.coerceAtLeast(1L)
            val l = (live.value.toFloat() / d).coerceIn(0f, 1f)
            if (feedback.seekSnapped) ((feedback.seekTargetAt(live.value) ?: live.value).toFloat() / d).coerceIn(0f, 1f) else l
        },
        transitionSeq = feedback.seekTransitionSeq,
        transitionDir = feedback.seekTransitionDir,
    )
    val lastTargetFrac = remember { floatArrayOf(0f) }
    val lastSnapped = remember { booleanArrayOf(false) }
    val dualColors = rememberDualTrackColors(VideoInk)
    val chapters = ctrl.chapters
    val skips = ctrl.skips
    val skipColor = MaterialTheme.colorScheme.tertiary
    val insetDp = if (fullscreen) 20.dp else 14.dp
    val liftDp = if (fullscreen) 18.dp else 13.dp

    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .graphicsLayer { this.alpha = alpha().coerceIn(0f, 1f) },
    ) {
        // Soft bottom readability scrim behind the Offscreen track canvas
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    val a = effects.coerceIn(0f, 1f)
                    if (a > 0.01f) {
                        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.48f * a))))
                    }
                },
        )
        // Audience heat curve aligned with the expanded track's horizontal inset
        val heat = ctrl.heat
        if (heat != null && duration > 0L) {
            val heatColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.44f)
            val heatModifier = remember(heat, duration, heatColor, liftDp) {
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = insetDp)
                    .heatArea(
                        heat = heat,
                        durationMs = duration,
                        color = heatColor,
                        height = 10.dp,
                        baseline = { h ->
                            val g = grow.coerceAtLeast(0f)
                            val th = (2.dp + 6.dp * g).toPx()
                            val cy = h - 1.dp.toPx() - (liftDp * g).toPx()
                            cy - th / 2f - 1.dp.toPx()
                        },
                        alpha = { effects.coerceIn(0f, 1f) },
                    )
            }
            Spacer(heatModifier)
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen },
        ) {
            val d = duration
            if (d <= 0L) return@Canvas
            val g = grow
            val liveFrac = (live.value.toFloat() / d).coerceIn(0f, 1f)
            val buffered = (ctrl.bufferedMs.toFloat() / d).coerceIn(0f, 1f)
            val activeNow = feedback.seekActive
            var liveDrawn = liveFrac
            val visualFrac: Float? = if (activeNow) {
                val target = ((feedback.seekTargetAt(live.value) ?: live.value).toFloat() / d).coerceIn(0f, 1f)
                liveDrawn = ((if (feedback.seekSnapped) target else liveFrac) + springVisual.residual.value).coerceIn(0f, 1f)
                springVisual.lastVisualFrac = liveDrawn
                lastTargetFrac[0] = target
                lastSnapped[0] = feedback.seekSnapped
                target
            } else if (g > 0.01f) {
                if (lastSnapped[0]) liveFrac else lastTargetFrac[0]
            } else {
                springVisual.lastVisualFrac = liveFrac
                null
            }
            val gClamped = g.coerceIn(0f, 1f)
            val insetPx = (insetDp * gClamped).toPx()
            val thPx = (2.dp + 6.dp * g.coerceAtLeast(0f)).toPx()
            val cyPx = size.height - 1.dp.toPx() - (liftDp * g.coerceAtLeast(0f)).toPx()
            if (g <= 0.01f) {
                // Keep faint contrast base under the resting 2dp edge hairline.
                drawRect(Color.Black.copy(alpha = 0.28f), topLeft = Offset(0f, size.height - 2.dp.toPx()), size = Size(size.width, 2.dp.toPx()))
            }
            val handleTintSnapped = feedback.seekSnapped && abs(springVisual.residual.value) < 0.002f
            drawSeekTrack(
                ink = VideoInk,
                dualColors = dualColors,
                live = liveDrawn,
                preview = visualFrac,
                buffered = buffered,
                thickness = thPx,
                grow = g,
                snappedToLive = handleTintSnapped,
                wellFraction = 0f,
                detachKick = springVisual.detachKick.value,
                chapterStarts = chapters.mapNotNull { c -> (c.fromMs.toFloat() / d).takeIf { it > 0.002f && it < 0.998f } },
                segments = skips.map { sk ->
                    (sk.startMs.toFloat() / d).coerceIn(0f, 1f) to (sk.endMs.toFloat() / d).coerceIn(0f, 1f)
                },
                segmentColor = skipColor,
                horizontalInsetPx = insetPx,
                centerY = cyPx,
                outerCornerScale = (gClamped * 1.2f).coerceIn(0f, 1f),
            )
        }
    }
}

/**
 * Shared MD3E Minimal fused-to-split seek readout pill:
 * - While magnetically snapped onto live playback: `▶ 02:27  [当前进度]`
 * - While detached seeking: `▶ 02:27  03:52  [+01:25]`
 */
@Composable
internal fun MinimalSeekPillCard(
    liveDisplayMs: Long,
    targetMs: Long,
    snapped: Boolean,
    big: Boolean,
    modifier: Modifier = Modifier,
) {
    val deltaMs = if (snapped) 0L else (targetMs - liveDisplayMs)
    val liveColor by animateColorAsState(
        if (snapped) OnVideo else OnVideoVariant,
        YoinMotion.fastEffectsSpec(),
        label = "seekLiveInk",
    )
    val pillBg by animateColorAsState(
        if (snapped) OnVideo.copy(alpha = 0.16f) else MaterialTheme.colorScheme.primary,
        YoinMotion.fastEffectsSpec(),
        label = "seekPillBg",
    )
    val pillFg by animateColorAsState(
        if (snapped) OnVideo.copy(alpha = 0.90f) else MaterialTheme.colorScheme.onPrimary,
        YoinMotion.fastEffectsSpec(),
        label = "seekPillFg",
    )
    Row(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.72f), ContinuousRoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            YoinSymbols.PlayArrow,
            contentDescription = null,
            tint = liveColor,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            clock(liveDisplayMs),
            style = MaterialTheme.typography.labelLarge.withTabularFigures(),
            color = liveColor,
            maxLines = 1,
        )
        AnimatedVisibility(
            visible = !snapped,
            enter = expandHorizontally(YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive), expandFrom = Alignment.Start) + fadeIn(YoinMotion.fastEffectsSpec()),
            exit = shrinkHorizontally(YoinMotion.fastSpatialSpec(), shrinkTowards = Alignment.Start) + fadeOut(YoinMotion.fastEffectsSpec()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(10.dp))
                Text(
                    clock(targetMs),
                    style = (if (big) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium).withTabularFigures(),
                    fontWeight = FontWeight.SemiBold,
                    color = OnVideo,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            shape = YoinShapeTokens.Full,
            color = pillBg,
            contentColor = pillFg,
        ) {
            Text(
                if (snapped) "当前进度" else formatSeekDelta(deltaMs),
                style = MaterialTheme.typography.labelMedium.withTabularFigures(),
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            )
        }
    }
}

/**
 * The bubble above the seek thumb while scrubbing directly on [PlayerSeekBar]: preview
 * frame (when the video has sprites), chapter title, minimal fused/split time pill.
 */
@Composable
internal fun SeekBubbleLayer(
    ctrl: PiliPlayerController,
    scrub: SeekScrub,
    big: Boolean,
    modifier: Modifier = Modifier,
) {
    val fraction = scrub.fraction
    val shots = ctrl.shots
    val duration = ctrl.durationMs
    val scrubbing = fraction != null && duration > 0L
    val liveMs = rememberLivePosition(ctrl, scrubbing)
    val liveSec by remember(liveMs) { derivedStateOf { liveMs.value / 1000L } }
    val liveDisplayMs = liveSec * 1000L

    // The last value stays drawn while the bubble scales out. It rides over the target (the
    // finger), which never jumps; while snapped it reads the playing position.
    val last = remember { floatArrayOf(0f) }
    val lastSnapped = remember { booleanArrayOf(false) }
    if (fraction != null) {
        last[0] = fraction
        lastSnapped[0] = scrub.snappedToLive
    }
    val f = fraction ?: last[0]
    val snapped = if (fraction != null) scrub.snappedToLive else lastSnapped[0]
    val timeMs = if (snapped) liveDisplayMs else (f * duration).toLong()
    val chapter = ctrl.chapters.at(timeMs)
    val thumbWidth: Dp = if (big) 192.dp else 152.dp
    Layout(
        content = {
            AnimatedVisibility(
                visible = scrubbing,
                enter = fadeIn(YoinMotion.fastEffectsSpec()) +
                    scaleIn(YoinMotion.fastSpatialSpec(YoinMotionRole.Expressive), initialScale = 0.6f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)),
                exit = fadeOut(YoinMotion.fastEffectsSpec()) +
                    scaleOut(YoinMotion.fastSpatialSpec(), targetScale = 0.8f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (chapter != null && chapter.title.isNotEmpty()) {
                        Text(
                            chapter.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = OnVideoVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(max = thumbWidth).padding(bottom = 4.dp),
                        )
                    }
                    if (shots != null) {
                        SeekThumbnail(shots = shots, timeMs = timeMs, width = thumbWidth)
                        Spacer(Modifier.height(6.dp))
                    }
                    MinimalSeekPillCard(
                        liveDisplayMs = liveDisplayMs,
                        targetMs = timeMs,
                        snapped = snapped,
                        big = false,
                    )
                }
            }
        },
        modifier = modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val p = measurables.firstOrNull()?.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight))
        layout(constraints.maxWidth, constraints.maxHeight) {
            if (p != null) {
                val cx = scrub.trackLeft + scrub.trackWidth * f
                val x = (cx - p.width / 2f).roundToInt().coerceIn(0, (constraints.maxWidth - p.width).coerceAtLeast(0))
                val y = (scrub.trackTop - 18.dp.toPx() - p.height).roundToInt().coerceAtLeast(0)
                p.place(x, y)
            }
        }
    }
}
