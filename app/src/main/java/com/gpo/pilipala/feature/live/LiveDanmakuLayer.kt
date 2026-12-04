package com.gpo.pilipala.feature.live

import android.content.Context
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.toBitmap
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.core.util.Images
import com.gpo.pilipala.feature.player.danmakuOutlineStroke
import com.gpo.pilipala.feature.player.drawDanmakuText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The global 弹幕 settings, as the overlay reads them. */
private data class LiveDanmakuConfig(
    val opacity: Float,
    val fontScale: Float,
    val area: Float,
    val speed: Float,
    val hideTop: Boolean,
    val hideBottom: Boolean,
    val hideScroll: Boolean,
    val big: Boolean,
)

private const val InlineEmoteThumbPx = 72
private const val StickerThumbPx = 160
private const val EmotePrefetchTimeoutMs = 1500L
private const val EmoteFailureCooldownMs = 30_000L
private const val MaxPendingEmoteLoads = 48

internal fun inlineEmoteThumbUrl(url: String): String = Images.thumb(url, InlineEmoteThumbPx)

internal fun stickerEmoteThumbUrl(url: String): String = Images.thumb(url, StickerThumbPx)

/**
 * Fits a whole-message sticker inside a box up to 1.75 lines tall (capped by [maxLanes]) and
 * 2.45 lines wide while preserving its aspect [ratio].
 */
internal fun fitStickerSize(ratio: Float, lineH: Float, maxLanes: Int): Pair<Float, Float> {
    val r = if (ratio.isFinite() && ratio > 0f) ratio.coerceIn(0.5f, 3f) else 1f
    val maxH = (lineH * 1.75f).coerceAtMost(maxLanes.coerceAtLeast(1) * lineH)
    val maxW = lineH * 2.45f
    val h = minOf(maxH, maxW / r).coerceAtLeast(1f)
    val w = (h * r).coerceAtLeast(1f)
    return w to h
}

/** How many adjacent danmaku lanes a sticker of height [stickerH] occupies to prevent overlap. */
internal fun stickerLaneSpan(stickerH: Float, lineH: Float, maxLanes: Int): Int {
    if (lineH <= 0f) return 1
    return ceil((stickerH - 0.5f) / lineH).toInt().coerceIn(1, maxLanes.coerceAtLeast(1))
}

/**
 * Decoded bitmap cache and concurrent-request deduplicator for live danmaku emotes.
 * Uses the shared [SingletonImageLoader] with the same thumb URLs as [LiveChatItems] so
 * inline emotes hit the Coil memory cache directly.
 */
private class LiveDanmakuEmotes(private val appContext: Context) {
    private val cache = LruCache<String, ImageBitmap>(128)
    private val failedAt = LruCache<String, Long>(64)
    private val inFlight = HashMap<String, Deferred<ImageBitmap?>>()

    fun get(thumbUrl: String): ImageBitmap? = if (thumbUrl.isEmpty()) null else cache.get(thumbUrl)

    fun isSettled(thumbUrl: String, nowMs: Long = SystemClock.uptimeMillis()): Boolean {
        if (thumbUrl.isEmpty()) return true
        if (cache.get(thumbUrl) != null) return true
        return isFailedRecently(thumbUrl, nowMs)
    }

    private fun isFailedRecently(thumbUrl: String, nowMs: Long): Boolean {
        val t = failedAt.get(thumbUrl) ?: return false
        if (nowMs - t < EmoteFailureCooldownMs) return true
        failedAt.remove(thumbUrl)
        return false
    }

    fun loadAsync(scope: CoroutineScope, thumbUrl: String): Deferred<ImageBitmap?> {
        if (thumbUrl.isEmpty()) return CompletableDeferred(null)
        cache.get(thumbUrl)?.let { return CompletableDeferred(it) }
        if (isFailedRecently(thumbUrl, SystemClock.uptimeMillis())) return CompletableDeferred(null)
        inFlight[thumbUrl]?.let { return it }
        val deferred = scope.async {
            try {
                val request = ImageRequest.Builder(appContext).data(thumbUrl).build()
                val result = SingletonImageLoader.get(appContext).execute(request) as? SuccessResult
                val bmp = result?.let { res ->
                    withContext(Dispatchers.Default) {
                        res.image.toBitmap().takeIf { it.width > 0 && it.height > 0 }?.asImageBitmap()
                    }
                }
                if (bmp != null) {
                    cache.put(thumbUrl, bmp)
                } else {
                    failedAt.put(thumbUrl, SystemClock.uptimeMillis())
                }
                bmp
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                failedAt.put(thumbUrl, SystemClock.uptimeMillis())
                null
            } finally {
                inFlight.remove(thumbUrl)
            }
        }
        if (!deferred.isCompleted) inFlight[thumbUrl] = deferred
        return deferred
    }
}

/**
 * Lane-allocating engine for live danmaku. Items queue as they arrive, spawn
 * on the next frame that has a free lane, and are dropped if they wait too
 * long (a busy room just shows fewer). Supports plain text, inline `[code]`
 * emotes, and whole-message stickers occupying 1 or 2 adjacent lanes.
 */
private class LiveDanmakuEngine {
    private class Active(
        val color: Int,
        val layout: TextLayoutResult?,
        val hasText: Boolean,
        val inlineBitmaps: List<ImageBitmap>,
        val sticker: ImageBitmap?,
        val width: Float,
        val height: Float,
        val spawnMs: Long,
        val lane: Int,
        val laneSpan: Int,
        val kind: Int, // 0 scroll, 1 top, 2 bottom
    )

    private class Pending(val chat: LiveChat, val atMs: Long)

    private val pending = ArrayDeque<Pending>()
    private val active = ArrayList<Active>(96)
    private var scrollLanes = arrayOfNulls<Active>(0)
    private var topLanes = arrayOfNulls<Active>(0)
    private var bottomLanes = arrayOfNulls<Active>(0)
    private var lastW = 0f
    private var lastH = 0f
    private var lastLineH = 0f
    private var lastArea = 0f

    val busy: Boolean get() = active.isNotEmpty() || pending.isNotEmpty()

    fun offer(list: List<LiveChat>, nowMs: Long) {
        list.forEach { pending.addLast(Pending(it, nowMs)) }
        while (pending.size > 60) pending.removeFirst()
    }

    fun clear() {
        pending.clear()
        active.clear()
        scrollLanes.fill(null)
        topLanes.fill(null)
        bottomLanes.fill(null)
    }

    private fun isLaneFree(
        last: Active?,
        kind: Int,
        now: Long,
        w: Float,
        itemWidth: Float,
        scrollDur: Long,
        fixedDur: Long,
        gap: Float,
    ): Boolean = when {
        last == null -> true
        kind != 0 -> now - last.spawnMs > fixedDur
        else -> {
            val elapsed = (now - last.spawnMs).toFloat()
            val entered = (w + last.width) * elapsed / scrollDur >= last.width + gap
            // The new item must not catch the old one before it leaves.
            val newHitsLeft = now + scrollDur * w / (w + itemWidth)
            entered && newHitsLeft >= last.spawnMs + scrollDur
        }
    }

    fun draw(
        scope: DrawScope,
        now: Long,
        cfg: LiveDanmakuConfig,
        measurer: TextMeasurer,
        base: TextStyle,
        emotes: LiveDanmakuEmotes,
        roomEmotes: Map<String, LiveEmote>,
    ) = with(scope) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@with
        val fontSp = (if (cfg.big) 21f else 16f) * cfg.fontScale
        val lineH = (fontSp * 1.45f).sp.toPx() + 2.dp.toPx()
        if (w != lastW || h != lastH || lineH != lastLineH || cfg.area != lastArea) {
            lastW = w
            lastH = h
            lastLineH = lineH
            lastArea = cfg.area
            scrollLanes = arrayOfNulls(((h * cfg.area) / lineH).toInt().coerceAtLeast(1))
            val fixed = ((h * 0.5f) / lineH).toInt().coerceAtLeast(1)
            topLanes = arrayOfNulls(fixed)
            bottomLanes = arrayOfNulls(fixed)
            active.clear()
        }
        val scrollDur = (8000f / cfg.speed.coerceIn(0.3f, 3f)).toLong()
        val fixedDur = 4000L
        val gap = 24.dp.toPx()

        // Spawn what fits; keep the rest queued for a moment.
        val style = base.copy(fontSize = fontSp.sp, lineHeight = (fontSp * 1.4f).sp)
        var tries = pending.size
        while (tries-- > 0) {
            val p = pending.removeFirst()
            if (now - p.atMs > 1500) continue
            val kind = when (p.chat.mode) {
                4 -> 2
                5 -> 1
                else -> 0
            }
            if ((kind == 0 && cfg.hideScroll) || (kind == 1 && cfg.hideTop) || (kind == 2 && cfg.hideBottom)) continue
            val lanes = when (kind) {
                0 -> scrollLanes
                1 -> topLanes
                else -> bottomLanes
            }
            if (lanes.isEmpty()) continue

            val stickerEmote = p.chat.sticker
            val stickerBmp = stickerEmote?.let { emotes.get(stickerEmoteThumbUrl(it.url)) }

            val itemWidth: Float
            val itemHeight: Float
            val span: Int
            var builtLayout: TextLayoutResult? = null
            var builtHasText = false
            var builtInlineBitmaps: List<ImageBitmap> = emptyList()

            if (stickerEmote != null && stickerBmp != null) {
                val ratio = if (stickerBmp.width > 0 && stickerBmp.height > 0) {
                    stickerBmp.width.toFloat() / stickerBmp.height
                } else {
                    stickerEmote.ratio
                }
                val (sw, sh) = fitStickerSize(ratio, lineH, lanes.size)
                itemWidth = sw
                itemHeight = sh
                span = stickerLaneSpan(sh, lineH, lanes.size)
            } else {
                if (p.chat.text.isEmpty()) continue
                val segs = LiveMessages.segments(p.chat.text, p.chat.emots, roomEmotes)
                val inlineBmps = ArrayList<ImageBitmap>()
                val placeholders = ArrayList<AnnotatedString.Range<Placeholder>>()
                val annotated = AnnotatedString.Builder().apply {
                    for ((segText, segEmote) in segs) {
                        val bmp = segEmote?.let { emotes.get(inlineEmoteThumbUrl(it.url)) }
                        if (segEmote != null && bmp != null) {
                            val ratio = if (bmp.width > 0 && bmp.height > 0) {
                                (bmp.width.toFloat() / bmp.height).coerceIn(0.5f, 3f)
                            } else {
                                segEmote.ratio.coerceIn(0.5f, 3f)
                            }
                            val start = length
                            append('\uFFFC')
                            placeholders += AnnotatedString.Range(
                                Placeholder((1.35f * ratio).em, 1.35f.em, PlaceholderVerticalAlign.TextCenter),
                                start,
                                start + 1,
                            )
                            inlineBmps += bmp
                        } else {
                            builtHasText = true
                            append(segText)
                        }
                    }
                }.toAnnotatedString()

                val layout = if (inlineBmps.isEmpty()) {
                    measurer.measure(p.chat.text, style = style, maxLines = 1, softWrap = false)
                } else {
                    measurer.measure(
                        text = annotated,
                        style = style,
                        maxLines = 1,
                        softWrap = false,
                        placeholders = placeholders,
                    )
                }
                builtLayout = layout
                builtInlineBitmaps = inlineBmps
                itemWidth = layout.size.width.toFloat()
                itemHeight = layout.size.height.toFloat()
                span = 1
            }

            var lane = -1
            for (i in 0..(lanes.size - span)) {
                var allFree = true
                for (j in i until (i + span)) {
                    if (!isLaneFree(lanes[j], kind, now, w, itemWidth, scrollDur, fixedDur, gap)) {
                        allFree = false
                        break
                    }
                }
                if (allFree) {
                    lane = i
                    break
                }
            }
            if (lane < 0) {
                pending.addLast(p)
                continue
            }
            val a = Active(
                color = p.chat.color,
                layout = builtLayout,
                hasText = builtHasText,
                inlineBitmaps = builtInlineBitmaps,
                sticker = stickerBmp,
                width = itemWidth,
                height = itemHeight,
                spawnMs = now,
                lane = lane,
                laneSpan = span,
                kind = kind,
            )
            for (j in lane until (lane + span)) lanes[j] = a
            active += a
        }

        val outline = danmakuOutlineStroke(this)
        // Scrolling lines first, fixed (top / bottom) ones over them so still lines stay readable.
        for (pass in 0..1) {
            val iter = active.iterator()
            while (iter.hasNext()) {
                val a = iter.next()
                if ((a.kind == 0) != (pass == 0)) continue
                val elapsed = now - a.spawnMs
                val dur = if (a.kind == 0) scrollDur else fixedDur
                if (elapsed > dur) {
                    iter.remove()
                    continue
                }
                val x = if (a.kind == 0) w - (w + a.width) * elapsed.toFloat() / dur else (w - a.width) / 2f
                val bandH = a.laneSpan * lineH
                val y = when (a.kind) {
                    2 -> h - (a.lane + a.laneSpan) * lineH + (bandH - a.height) / 2f - 8.dp.toPx()
                    else -> a.lane * lineH + (bandH - a.height) / 2f
                }
                if (x > w || x + a.width < 0f) continue
                val sticker = a.sticker
                if (sticker != null) {
                    drawImage(
                        image = sticker,
                        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                        dstSize = IntSize(a.width.roundToInt().coerceAtLeast(1), a.height.roundToInt().coerceAtLeast(1)),
                    )
                } else if (a.layout != null) {
                    if (a.hasText) {
                        drawDanmakuText(
                            layout = a.layout,
                            color = Color(a.color or 0xFF000000.toInt()),
                            topLeft = Offset(x, y),
                            outline = outline,
                        )
                    }
                    a.inlineBitmaps.forEachIndexed { idx, bmp ->
                        val rect = a.layout.placeholderRects.getOrNull(idx) ?: return@forEachIndexed
                        if (rect.width > 0f && rect.height > 0f) {
                            drawImage(
                                image = bmp,
                                dstOffset = IntOffset((x + rect.left).roundToInt(), (y + rect.top).roundToInt()),
                                dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1)),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun requiredEmoteUrls(chat: LiveChat, roomEmotes: Map<String, LiveEmote>): List<String> {
    val sticker = chat.sticker
    if (sticker != null) {
        val url = stickerEmoteThumbUrl(sticker.url)
        return if (url.isNotEmpty()) listOf(url) else emptyList()
    }
    if (chat.emots.isEmpty() && roomEmotes.isEmpty()) return emptyList()
    return LiveMessages.segments(chat.text, chat.emots, roomEmotes)
        .mapNotNull { (_, emote) -> emote?.let { inlineEmoteThumbUrl(it.url) }?.takeIf { it.isNotEmpty() } }
        .distinct()
}

/**
 * Right-to-left danmaku over the live video, styled by the global 弹幕
 * settings (opacity, font size, area, speed, hidden modes). Only the draw
 * phase runs per frame; frames are requested only while something is on
 * screen or queued.
 */
@Composable
internal fun LiveDanmakuLayer(
    incoming: SharedFlow<List<LiveChat>>,
    enabled: Boolean,
    big: Boolean,
    modifier: Modifier = Modifier,
    roomEmotes: Map<String, LiveEmote> = emptyMap(),
) {
    val opacity by AppSettings.danmakuOpacity.state.collectAsState()
    val fontScale by AppSettings.danmakuFontScale.state.collectAsState()
    val area by AppSettings.danmakuArea.state.collectAsState()
    val speed by AppSettings.danmakuSpeed.state.collectAsState()
    val hideTop by AppSettings.danmakuHideTop.state.collectAsState()
    val hideBottom by AppSettings.danmakuHideBottom.state.collectAsState()
    val hideScroll by AppSettings.danmakuHideScroll.state.collectAsState()
    val cfg by rememberUpdatedState(LiveDanmakuConfig(opacity, fontScale, area, speed, hideTop, hideBottom, hideScroll, big))
    val currentRoomEmotes by rememberUpdatedState(roomEmotes)

    val appContext = LocalContext.current.applicationContext
    val emotes = remember(appContext) { LiveDanmakuEmotes(appContext) }
    val engine = remember { LiveDanmakuEngine() }
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val base = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
    val frame = remember { mutableLongStateOf(0L) }

    val wake = remember { Channel<Unit>(Channel.CONFLATED) }

    LaunchedEffect(incoming, enabled) {
        engine.clear()
        if (!enabled) return@LaunchedEffect
        var pendingLoads = 0
        incoming.collect { batch ->
            val now = System.nanoTime() / 1_000_000
            val uptime = SystemClock.uptimeMillis()
            val readyNow = ArrayList<LiveChat>(batch.size)
            for (chat in batch) {
                val urls = requiredEmoteUrls(chat, currentRoomEmotes)
                val missing = urls.filter { !emotes.isSettled(it, uptime) }
                if (missing.isEmpty()) {
                    readyNow += chat
                } else if (pendingLoads < MaxPendingEmoteLoads) {
                    pendingLoads++
                    launch {
                        try {
                            withTimeoutOrNull(EmotePrefetchTimeoutMs) {
                                missing.map { emotes.loadAsync(this@LaunchedEffect, it) }.awaitAll()
                            }
                            engine.offer(listOf(chat), System.nanoTime() / 1_000_000)
                            wake.trySend(Unit)
                        } finally {
                            pendingLoads--
                        }
                    }
                }
            }
            if (readyNow.isNotEmpty()) {
                // Frame time and System.nanoTime share the Choreographer clock.
                engine.offer(readyNow, now)
                wake.trySend(Unit)
            }
        }
    }
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        while (isActive) {
            if (!engine.busy) wake.receive()
            withFrameNanos { frame.longValue = it / 1_000_000 }
        }
    }
    if (!enabled) return
    // Opacity goes on the whole layer, not on each draw, matching DanmakuLayer.
    Canvas(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer {
                alpha = cfg.opacity
                compositingStrategy = CompositingStrategy.Offscreen
            },
    ) {
        engine.draw(this, frame.longValue, cfg, measurer, base, emotes, currentRoomEmotes)
    }
}
