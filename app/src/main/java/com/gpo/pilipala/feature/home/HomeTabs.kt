package com.gpo.pilipala.feature.home

import com.gpo.pilipala.feature.videomenu.DeclineReason
import com.gpo.pilipala.ui.components.ReservedTitleColumn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.ui.components.VideoItem
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gpo.pilipala.core.util.Fmt
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.navigation.transition.pageSharedSource
import com.gpo.pilipala.ui.components.Avatar
import com.gpo.pilipala.ui.components.CoverBadge
import com.gpo.pilipala.ui.components.FameMode
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.pilipala.ui.components.Stat
import com.gpo.pilipala.ui.components.VideoCardH
import com.gpo.pilipala.feature.player.FeedPreviewEffect
import com.gpo.pilipala.feature.player.LocalFeedPreview
import com.gpo.pilipala.feature.player.rememberFeedPreview
import com.gpo.pilipala.ui.components.VideoCardL
import com.gpo.pilipala.ui.components.VideoCardV
import com.gpo.pilipala.ui.components.homeSingleColumn
import com.gpo.pilipala.ui.components.homeVideoColumns
import com.gpo.pilipala.ui.components.WidthClass
import com.gpo.pilipala.ui.components.videoGridColumns
import com.gpo.pilipala.ui.components.widthClass
import com.gpo.pilipala.ui.theme.ContinuousRoundedCornerShape
import com.gpo.pilipala.ui.theme.YoinContainerShapes
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import com.gpo.pilipala.ui.components.centered
import com.gpo.pilipala.ui.components.inlineIconSize
import com.gpo.pilipala.ui.components.seam.SeamFlow
import com.gpo.pilipala.ui.components.seam.seamText
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private val CoverShape = ContinuousRoundedCornerShape(12.dp)
private val PageMargin = 16.dp

// ── 推荐 ────────────────────────────────────────────────────────────────────

@Composable
internal fun RcmdTab(state: LazyGridState, reselect: Flow<Unit>, headerBehavior: TopAppBarScrollBehavior) {
    val vm: RcmdViewModel = viewModel(key = "home_rcmd") { RcmdViewModel() }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val headerSpring = YoinMotion.defaultSpatialSpec<Float>()
    var menu by remember { mutableStateOf<VideoItem?>(null) }
    val rcmdSource by AppSettings.rcmdSource.state.collectAsState()
    val single = homeSingleColumn()
    val columns = homeVideoColumns()
    val hSpacing = if (single) 16.dp else 12.dp
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val titleStyle = MaterialTheme.typography.titleSmall
    val key: (VideoItem) -> Any = { it.feedKey() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val cardTextWidthPx = with(density) {
            val gridWidth = maxWidth - PageMargin * 2 - hSpacing * (columns - 1)
            ((gridWidth / columns) - 8.dp).roundToPx().coerceAtLeast(0)
        }
        val titleIsTall = remember(measurer, titleStyle, cardTextWidthPx) {
            { item: VideoItem ->
                measurer.measure(
                    item.title,
                    titleStyle,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 2,
                    constraints = Constraints(maxWidth = cardTextWidthPx),
                ).lineCount >= 2
            }
        }
        SideEffect {
            vm.updateLayoutMetrics(
                columns = columns,
                single = single,
                isTall = if (!single && columns > 1 && cardTextWidthPx > 0) titleIsTall else null,
            )
        }
        val arranged = remember(vm.feed.items, vm.feed.lastSeenAnchorKey, columns, single, cardTextWidthPx, titleStyle, rcmdSource) {
            val raw = vm.feed.items
            val ak = vm.feed.lastSeenAnchorKey
            val split = if (!single && columns > 1 && cardTextWidthPx > 0 && ak != null) {
                raw.indexOfFirst { key(it) == ak }
            } else {
                -1
            }
            if (rcmdSource == "web") {
                val compact = if (!single && columns > 1 && cardTextWidthPx > 0) {
                    compactRowIndices(raw, columns, split, titleIsTall)
                } else {
                    emptySet()
                }
                ArrangedSlice(raw, compact)
            } else if (split > 0) {
                val freshArranged = arrangeSliceByRowHeight(raw.subList(0, split), columns) { item ->
                    (item.reason.isNotEmpty() && item.ownerName.isNotEmpty()) || titleIsTall(item)
                }
                ArrangedSlice(freshArranged.items + raw.subList(split, raw.size), freshArranged.compactIndices)
            } else {
                ArrangedSlice(raw, emptySet())
            }
        }
        PreviewHost(single, state, arranged.items, key) { previewModifier ->
            PagedGrid(
                pager = vm.feed,
                state = state,
                columns = columns,
                key = key,
                modifier = previewModifier,
                horizontalSpacing = hSpacing,
                onRefresh = { vm.refreshUser(columns) },
                reselect = reselect,
                headerBehavior = headerBehavior,
                anchorKey = vm.feed.lastSeenAnchorKey,
                displayItems = arranged.items,
                anchorBanner = { seamFlow ->
                    LastSeenBanner(
                        seamFlow = seamFlow,
                        refreshing = vm.feed.refreshing,
                        singleColumn = single,
                    ) {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        scope.launch {
                            launch {
                                animate(
                                    headerBehavior.state.heightOffset,
                                    0f,
                                    animationSpec = headerSpring,
                                ) { v, _ -> headerBehavior.state.heightOffset = v }
                            }
                            if (state.firstVisibleItemIndex > 12) state.scrollToItem(12)
                            state.animateScrollToItem(0)
                        }
                        vm.refreshUser(columns)
                    }
                },
            ) { index, item ->
                val onLong = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu = item
                }
                if (single) {
                    VideoCardL(item, feedItemMotion(), onLongClick = onLong)
                } else {
                    VideoCardV(
                        item = item,
                        modifier = feedItemMotion(),
                        reserveTwoLines = index !in arranged.compactIndices,
                        onLongClick = onLong,
                    )
                }
            }
        }
    }
    menu?.let { item ->
        val ref = vm.appRef(item)
        val reasons = if (ref != null) {
            ref.reasons.map { reason -> DeclineReason(reason.name, feedback = reason.feedback) { FeedActions.dislikeApp(ref, reason) } }
        } else if (rcmdSource == "web" && item.bvid.isNotEmpty()) {
            var itemTags by remember(item.bvid) { mutableStateOf(WebTagCache.getCached(item.bvid).orEmpty()) }
            LaunchedEffect(item.bvid) {
                if (itemTags.isEmpty()) itemTags = WebTagCache.getOrFetch(item.bvid)
            }
            listOf(DeclineReason("隐藏此视频") {}) +
                itemTags.map { tag -> DeclineReason("不想看标签：$tag") { RcmdTagRules.add(tag) } }
        } else {
            emptyList()
        }
        FeedCardSheet(
            item = item,
            onDismiss = { menu = null },
            onRemove = { vm.remove(item) },
            dislike = ref?.let { r -> suspend { FeedActions.dislikeApp(r) } },
            declineReasons = reasons,
        )
    }
}

internal data class ArrangedSlice<T>(
    val items: List<T>,
    val compactIndices: Set<Int>,
)

/**
 * Reorders a prepended fresh recommendation slice into height-matched rows (full tall rows
 * and full compact 1-line rows) so neighbouring cards align cleanly and the row sitting right
 * above [LastSeenBanner] is always a matched full row. Any single leftover mixed row goes in
 * the middle of the slice where the next row's 16:10 covers absorb the height step.
 */
internal fun <T> arrangeSliceByRowHeight(
    slice: List<T>,
    columns: Int,
    isTall: (T) -> Boolean,
): ArrangedSlice<T> {
    if (columns <= 1 || slice.size < columns) return ArrangedSlice(slice, emptySet())
    val tall = mutableListOf<T>()
    val short = mutableListOf<T>()
    for (item in slice) {
        if (isTall(item)) tall.add(item) else short.add(item)
    }
    val tallRowCount = tall.size / columns
    val tallFullRows = (0 until tallRowCount).map { r -> tall.subList(r * columns, (r + 1) * columns) }
    val tallRem = tall.subList(tallRowCount * columns, tall.size)

    val shortRowCount = short.size / columns
    val shortFullRows = (0 until shortRowCount).map { r -> short.subList(r * columns, (r + 1) * columns) }
    val shortRem = short.subList(shortRowCount * columns, short.size)

    val mixedPool = tallRem + shortRem
    val mixedRowCount = mixedPool.size / columns
    val mixedFullRows = (0 until mixedRowCount).map { r -> mixedPool.subList(r * columns, (r + 1) * columns) }
    val trailingPartial = mixedPool.subList(mixedRowCount * columns, mixedPool.size)

    val bottomRow: List<T>?
    val bottomIsCompact: Boolean
    val upperTall: List<List<T>>
    val upperShort: List<List<T>>
    when {
        tallFullRows.isNotEmpty() -> {
            bottomRow = tallFullRows.last()
            bottomIsCompact = false
            upperTall = tallFullRows.dropLast(1)
            upperShort = shortFullRows
        }
        shortFullRows.isNotEmpty() -> {
            bottomRow = shortFullRows.last()
            bottomIsCompact = true
            upperTall = emptyList()
            upperShort = shortFullRows.dropLast(1)
        }
        else -> {
            bottomRow = null
            bottomIsCompact = false
            upperTall = emptyList()
            upperShort = emptyList()
        }
    }

    val out = ArrayList<T>(slice.size)
    val compactIndices = HashSet<Int>()
    for (row in upperTall) out.addAll(row)
    for (row in mixedFullRows) out.addAll(row)
    for (row in upperShort) {
        val start = out.size
        out.addAll(row)
        for (i in start until out.size) compactIndices.add(i)
    }
    if (bottomRow != null) {
        val start = out.size
        out.addAll(bottomRow)
        if (bottomIsCompact) {
            for (i in start until out.size) compactIndices.add(i)
        }
    }
    if (trailingPartial.isNotEmpty()) {
        val start = out.size
        out.addAll(trailingPartial)
        if (trailingPartial.none(isTall)) {
            for (i in start until out.size) compactIndices.add(i)
        }
    }
    return ArrangedSlice(out, compactIndices)
}

private val LastSeenWaveLength = 24.dp
private val LastSeenWaveStroke = 2.2.dp
private val LastSeenWaveAmplitudeRest = 2.4.dp
private val LastSeenWaveAmplitudeStretch = 4.2.dp
private val LastSeenWavePhaseTravel = 88.dp
private val LastSeenWaveClearGap = 6.dp
private val LastSeenWaveFadeSpan = 48.dp
private val LastSeenWaveOuterFade = 18.dp
private val LastSeenWaveStep = 1.5.dp
private const val LastSeenWavePeakAlpha = 0.56f
private const val LastSeenWaveTau = (PI * 2.0).toFloat()
private const val LastSeenRefreshPeriodMs = 720f

/**
 * Accumulates monotonic inward phase (in `[0, 1)` cycles) from [SeamFlow]'s trailing
 * position (`travelPx - lagPx`). Scrolling either way advances both wave wings toward
 * the center label and coasts smoothly to rest on the viewport's 0.5s afterglow, with
 * zero frame wakeups once still.
 */
internal class InwardWaveTracker {
    private var lastFollowerPx: Float = Float.NaN
    var phaseCycles: Float = 0f
        private set

    fun advance(followerPx: Float, phaseTravelPx: Float): Float {
        if (phaseTravelPx <= 0f) return phaseCycles
        if (lastFollowerPx.isNaN()) {
            lastFollowerPx = followerPx
        } else {
            val step = abs(followerPx - lastFollowerPx).coerceAtMost(phaseTravelPx * 8f)
            lastFollowerPx = followerPx
            if (step > 0f) {
                phaseCycles = (phaseCycles + step / phaseTravelPx) % 1f
            }
        }
        return phaseCycles
    }
}

internal fun smoothstep01(edge0: Float, edge1: Float, x: Float): Float {
    val span = edge1 - edge0
    if (span <= 1e-4f) return if (x >= edge1) 1f else 0f
    val t = ((x - edge0) / span).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Amplitude envelope for the symmetric wave wings: 0 inside [innerClear] around [cx],
 * rising over [fadeSpan], and tapering to 0 over [outerFade] at both outer edges.
 */
internal fun inwardWaveEnvelope(
    x: Float,
    width: Float,
    cx: Float,
    innerClear: Float,
    fadeSpan: Float,
    outerFade: Float,
): Float {
    val centerEnv = smoothstep01(innerClear, innerClear + fadeSpan, abs(x - cx))
    val outerEnv = smoothstep01(0f, outerFade, minOf(x, width - x))
    return centerEnv * outerEnv
}

/**
 * MD3 Expressive wavy divider marking the boundary between newly prepended
 * recommendations and retained ones: two symmetric sine wings flow inward with
 * scroll speed ([SeamFlow]) and flatten + fade out around a bare center label.
 * Only the center label is clickable so thumb scrolling on either side never
 * misfires.
 */
@Composable
private fun LazyGridItemScope.LastSeenBanner(
    seamFlow: SeamFlow,
    refreshing: Boolean,
    singleColumn: Boolean,
    onClick: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    val labelStyle = MaterialTheme.typography.labelLarge.centered()
    val iconSize = labelStyle.inlineIconSize()

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.95f else 1f,
        animationSpec = YoinMotion.fastSpatialSpec(),
        label = "lastSeenScale",
    )
    val pressCorner by animateDpAsState(
        targetValue = if (pressed) 10.dp else 20.dp,
        animationSpec = YoinMotion.fastSpatialSpec(),
        label = "lastSeenCorner",
    )
    val refreshBoost by animateFloatAsState(
        targetValue = if (refreshing) 0.75f else 0f,
        animationSpec = YoinMotion.defaultEffectsSpec(),
        label = "lastSeenBoost",
    )
    var refreshCycles by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(refreshing) {
        if (!refreshing) return@LaunchedEffect
        if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { now ->
                if (lastNanos != 0L) {
                    val dtMs = ((now - lastNanos) / 1_000_000f).coerceIn(0f, 50f)
                    refreshCycles = (refreshCycles + dtMs / LastSeenRefreshPeriodMs) % 1f
                }
                lastNanos = now
            }
        }
    }

    var centerWidthPx by remember { mutableIntStateOf(0) }
    val tracker = remember { InwardWaveTracker() }
    val wavePath = remember { Path() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 0.dp, bottom = if (singleColumn) 16.dp else 10.dp)
            .animateItem(
                fadeInSpec = YoinMotion.defaultEffectsSpec(),
                placementSpec = YoinMotion.defaultSpatialSpec(),
                fadeOutSpec = YoinMotion.fastEffectsSpec(),
            )
            .seamText()
            .drawWithCache {
                val w = size.width
                val cx = w * 0.5f
                val halfLabel = centerWidthPx * 0.5f
                val innerClear = halfLabel + LastSeenWaveClearGap.toPx()
                val outerFade = LastSeenWaveOuterFade.toPx()
                val availWing = cx - innerClear - outerFade
                val fadeSpan = minOf(LastSeenWaveFadeSpan.toPx(), (availWing * 0.75f).coerceAtLeast(0f))
                val wavelengthPx = LastSeenWaveLength.toPx()
                val ampRestPx = LastSeenWaveAmplitudeRest.toPx()
                val ampStretchPx = LastSeenWaveAmplitudeStretch.toPx()
                val phaseTravelPx = LastSeenWavePhaseTravel.toPx()
                val stepPx = LastSeenWaveStep.toPx().coerceAtLeast(1f)
                val stroke = Stroke(
                    width = LastSeenWaveStroke.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                )
                // Interpolate against primary.copy(alpha = 0f) rather than Color.Transparent
                // so non-premultiplied gradient stops never darken through black on light mode.
                val clearInk = primary.copy(alpha = 0f)
                val brush = if (w > 0f && halfLabel > 0f && availWing > 4.dp.toPx()) {
                    val s1 = (outerFade / w).coerceIn(0.001f, 0.46f)
                    val s2 = ((cx - innerClear - fadeSpan) / w).coerceIn(s1 + 0.001f, 0.48f)
                    val s3 = ((cx - innerClear) / w).coerceIn(s2 + 0.001f, 0.495f)
                    val s4 = ((cx + innerClear) / w).coerceIn(0.505f, 0.99f)
                    val s5 = ((cx + innerClear + fadeSpan) / w).coerceIn(s4 + 0.001f, 0.995f)
                    val s6 = ((w - outerFade) / w).coerceIn(s5 + 0.001f, 0.999f)
                    Brush.horizontalGradient(
                        0f to clearInk,
                        s1 to primary,
                        s2 to primary,
                        s3 to clearInk,
                        s4 to clearInk,
                        s5 to primary,
                        s6 to primary,
                        1f to clearInk,
                        startX = 0f,
                        endX = w,
                    )
                } else {
                    null
                }

                onDrawBehind {
                    val activeBrush = brush ?: return@onDrawBehind
                    val scrollCycles = tracker.advance(seamFlow.travelPx - seamFlow.lagPx, phaseTravelPx)
                    val phaseRad = ((scrollCycles + refreshCycles) % 1f) * LastSeenWaveTau
                    val stretch = maxOf(seamFlow.stretch, refreshBoost).coerceIn(0f, 1f)
                    val amplitude = ampRestPx + (ampStretchPx - ampRestPx) * stretch
                    val cy = size.height * 0.5f

                    wavePath.rewind()

                    val leftEnd = cx - innerClear
                    if (leftEnd > 1f) {
                        var x = 0f
                        var first = true
                        while (true) {
                            val clampedX = minOf(x, leftEnd)
                            val env = inwardWaveEnvelope(clampedX, w, cx, innerClear, fadeSpan, outerFade)
                            val y = cy + amplitude * env * sin(((cx - clampedX) / wavelengthPx) * LastSeenWaveTau + phaseRad)
                            if (first) {
                                wavePath.moveTo(clampedX, y)
                                first = false
                            } else {
                                wavePath.lineTo(clampedX, y)
                            }
                            if (clampedX >= leftEnd) break
                            x += stepPx
                        }
                    }

                    val rightStart = cx + innerClear
                    if (w - rightStart > 1f) {
                        var x = rightStart
                        var first = true
                        while (true) {
                            val clampedX = minOf(x, w)
                            val env = inwardWaveEnvelope(clampedX, w, cx, innerClear, fadeSpan, outerFade)
                            val y = cy + amplitude * env * sin(((clampedX - cx) / wavelengthPx) * LastSeenWaveTau + phaseRad)
                            if (first) {
                                wavePath.moveTo(clampedX, y)
                                first = false
                            } else {
                                wavePath.lineTo(clampedX, y)
                            }
                            if (clampedX >= w) break
                            x += stepPx
                        }
                    }

                    val waveAlpha = (LastSeenWavePeakAlpha + refreshBoost * 0.2f).coerceIn(0f, 1f)
                    drawPath(wavePath, activeBrush, alpha = waveAlpha, style = stroke)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val enterIcon = YoinMotion.defaultEffectsSpec<Float>()
        val popIcon = YoinMotion.fastSpatialSpec<Float>()
        val exitIcon = YoinMotion.fastEffectsSpec<Float>()
        Row(
            modifier = Modifier
                .onSizeChanged { centerWidthPx = it.width }
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                }
                .heightIn(min = 40.dp)
                .clip(RoundedCornerShape(pressCorner))
                .clickable(
                    interactionSource = interaction,
                    indication = ripple(color = primary),
                    role = Role.Button,
                    onClickLabel = "刷新推荐",
                    onClick = onClick,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(iconSize), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = refreshing,
                    transitionSpec = { (fadeIn(enterIcon) + scaleIn(popIcon, initialScale = 0.4f)) togetherWith fadeOut(exitIcon) },
                    label = "lastSeenIcon",
                ) { loading ->
                    if (loading) {
                        LoadingIndicator(modifier = Modifier.size(iconSize), color = primary)
                    } else {
                        Icon(
                            YoinSymbols.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(iconSize),
                            tint = primary,
                        )
                    }
                }
            }
            Text(
                "上次看到这里",
                style = labelStyle,
                color = textColor,
                maxLines = 1,
            )
        }
    }
}

/**
 * 单列 feeds preview the card in view (FeedPreview.kt): [content] gets the grid modifier
 * that drives it, and the cards find the preview through [LocalFeedPreview]. 双列 feeds
 * have none.
 */
@Composable
internal fun PreviewHost(
    single: Boolean,
    state: LazyGridState,
    items: List<VideoItem>,
    key: (VideoItem) -> Any,
    content: @Composable (Modifier) -> Unit,
) {
    if (!single) {
        content(Modifier)
        return
    }
    val preview = rememberFeedPreview()
    val byKey = remember(items) { items.associateBy(key) }
    val previewModifier = FeedPreviewEffect(preview, state) { byKey[it] }
    CompositionLocalProvider(LocalFeedPreview provides preview) { content(previewModifier) }
}

// ── 热门 ────────────────────────────────────────────────────────────────────

@Composable
internal fun HotTab(state: LazyGridState, reselect: Flow<Unit>, headerBehavior: TopAppBarScrollBehavior) {
    val vm: HotViewModel = viewModel(key = "home_hot") { HotViewModel() }
    // 单列 takes over from the phone's row cards; without it a phone shows rows, wider windows the grid.
    val single = homeSingleColumn()
    val compact = widthClass() == WidthClass.Compact && !single
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf<VideoItem?>(null) }
    PreviewHost(single, state, vm.feed.items, { it.bvid }) { previewModifier ->
        PagedGrid(
            pager = vm.feed,
            state = state,
            columns = if (compact) 1 else homeVideoColumns(),
            key = { it.bvid },
            modifier = previewModifier,
            // VideoCardH carries its own 16dp row padding.
            horizontalPadding = if (compact) 0.dp else PageMargin,
            topPadding = if (compact) 0.dp else 8.dp,
            verticalSpacing = if (compact) 0.dp else 4.dp,
            reselect = reselect,
            headerBehavior = headerBehavior,
        ) { _, item ->
            val onLong = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                menu = item
            }
            when {
                compact -> VideoCardH(item, feedItemMotion(), onLongClick = onLong)
                single -> VideoCardL(item, feedItemMotion(), onLongClick = onLong)
                else -> VideoCardV(item, feedItemMotion(), onLongClick = onLong)
            }
        }
    }
    menu?.let { item ->
        FeedCardSheet(item = item, onDismiss = { menu = null }, onRemove = { vm.remove(item) })
    }
}

// ── 直播 ────────────────────────────────────────────────────────────────────

@Composable
internal fun LiveTab(state: LazyGridState, reselect: Flow<Unit>, headerBehavior: TopAppBarScrollBehavior) {
    val vm: LiveViewModel = viewModel(key = "home_live") { LiveViewModel() }
    val following = vm.following
    PagedGrid(
        pager = vm.feed,
        state = state,
        columns = videoGridColumns(),
        key = { it.roomId },
        reselect = reselect,
        headerBehavior = headerBehavior,
        header = if (following.isEmpty()) {
            null
        } else {
            {
                item(span = { GridItemSpan(maxLineSpan) }, key = "followTitle", contentType = "title") {
                    SectionTitle("关注", Modifier.animateItem(), trailing = following.size.toString())
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "followRow", contentType = "row") {
                    LiveFollowRow(following, Modifier.animateItem().bleedHorizontally(PageMargin))
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "rcmdTitle", contentType = "title") {
                    SectionTitle("推荐", Modifier.animateItem())
                }
            }
        },
    ) { _, room ->
        LiveCard(room)
    }
}

@Composable
private fun LiveFollowRow(list: List<LiveFollowItem>, modifier: Modifier = Modifier) {
    val nav = LocalNavigator.current
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = PageMargin),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(list, key = { it.roomId }) { up ->
            Column(
                Modifier
                    .width(76.dp)
                    .clip(YoinContainerShapes.Card)
                    .clickable { nav.push(Route.LiveRoom(up.roomId, up.cover, up.title)) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    Avatar(up.face, 56.dp)
                    Text(
                        "直播",
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .clip(ContinuousRoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    up.uname,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun LiveCard(room: LiveRoomItem) {
    val nav = LocalNavigator.current
    Column(
        Modifier
            .pageSharedSource(Route.LiveRoom(room.roomId, room.cover, room.title))
            .clip(YoinContainerShapes.Card)
            .clickable { nav.push(Route.LiveRoom(room.roomId, room.cover, room.title)) },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f)) {
            NetImage(room.cover, Modifier.matchParentSize(), shape = CoverShape, thumbWidth = 360.dp)
            CoverLabelScrim()
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val watched = room.watched.ifEmpty { if (room.online > 0) Fmt.count(room.online) else "" }
                if (watched.isNotEmpty()) Stat(YoinSymbols.Views, watched, tint = Color.White, self = FameMode.isSelf(room.uid))
                Spacer(Modifier.weight(1f))
                if (room.area.isNotEmpty()) {
                    Text(
                        room.area,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        ReservedTitleColumn(Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 10.dp)) { reserve ->
            Text(
                room.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 2,
                minLines = if (reserve) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Avatar(room.face, 18.dp)
                Text(
                    room.uname,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ── 番剧 ────────────────────────────────────────────────────────────────────

@Composable
private fun bangumiColumns(): Int = (LocalConfiguration.current.screenWidthDp / 150).coerceIn(3, 8)

@Composable
internal fun BangumiTab(state: LazyGridState, reselect: Flow<Unit>, headerBehavior: TopAppBarScrollBehavior) {
    val vm: BangumiTabViewModel = viewModel(key = "home_bangumi") { BangumiTabViewModel() }
    val follows = vm.follows
    val compact = widthClass() == WidthClass.Compact
    val followWidth = if (compact) 116.dp else 140.dp
    PagedGrid(
        pager = vm.feed,
        state = state,
        columns = bangumiColumns(),
        key = { it.seasonId },
        horizontalSpacing = 10.dp,
        reselect = reselect,
        headerBehavior = headerBehavior,
        header = {
            if (follows != null || vm.followsLoading) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "followTitle", contentType = "title") {
                    SectionTitle("最近追番", Modifier.animateItem(), trailing = follows?.size?.takeIf { it > 0 }?.toString())
                }
                item(span = { GridItemSpan(maxLineSpan) }, key = "followRow", contentType = "row") {
                    Box(Modifier.animateItem()) { when {
                        follows.isNullOrEmpty() && vm.followsLoading -> Box(
                            Modifier.fillMaxWidth().height(followWidth * 4 / 3),
                            contentAlignment = Alignment.Center,
                        ) { LoadingIndicator() }
                        follows.isNullOrEmpty() -> Box(
                            Modifier
                                .fillMaxWidth()
                                .clip(YoinContainerShapes.Card)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                "还没有追番",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> LazyRow(
                            modifier = Modifier.fillMaxWidth().bleedHorizontally(PageMargin),
                            contentPadding = PaddingValues(horizontal = PageMargin),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(follows, key = { it.seasonId }) { BangumiCard(it, Modifier.width(followWidth), showProgress = true) }
                        }
                    } }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }, key = "indexTitle", contentType = "title") {
                SectionTitle("推荐", Modifier.animateItem())
            }
        },
    ) { _, item ->
        BangumiCard(item)
    }
}

@Composable
private fun BangumiCard(item: BangumiItem, modifier: Modifier = Modifier, showProgress: Boolean = false) {
    val nav = LocalNavigator.current
    val route = Route.Bangumi(seasonId = item.seasonId, cover = item.cover)
    Column(
        modifier
            .pageSharedSource(route)
            .clip(YoinContainerShapes.Card)
            .clickable { nav.push(route) },
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
            NetImage(item.cover, Modifier.matchParentSize(), shape = CoverShape, thumbWidth = 240.dp)
            if (item.badge.isNotEmpty()) CoverBadge(item.badge, Modifier.align(Alignment.TopEnd).padding(6.dp))
            if (item.order.isNotEmpty() || item.score.isNotEmpty()) {
                CoverLabelScrim()
                Row(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.order.isNotEmpty()) {
                        Text(
                            item.order,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (item.score.isNotEmpty()) {
                        Text(
                            item.score,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }
            }
        }
        Column(Modifier.padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 8.dp)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val second = if (showProgress) item.progress.ifEmpty { item.indexShow } else item.indexShow
            if (second.isNotEmpty()) {
                Text(
                    second,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (showProgress && item.progress.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Scrim under the white labels at a cover's bottom edge: a fixed 48dp ramp, so the
 * labels stay legible on bright covers whatever the label row's own height.
 */
@Composable
private fun BoxScope.CoverLabelScrim() {
    Box(
        Modifier
            .matchParentSize()
            .clip(CoverShape)
            .drawWithCache {
                val h = minOf(48.dp.toPx(), size.height)
                val top = size.height - h
                val brush = Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.4f to Color.Black.copy(alpha = 0.35f),
                    1f to Color.Black.copy(alpha = 0.7f),
                    startY = top,
                    endY = size.height,
                )
                onDrawBehind { drawRect(brush, topLeft = Offset(0f, top), size = Size(size.width, h)) }
            },
    )
}
