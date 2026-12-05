package com.gpo.pilipala.feature.player

import androidx.compose.runtime.Immutable
import androidx.media3.common.MediaItem
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.net.BiliHosts
import com.gpo.pilipala.core.net.arr
import com.gpo.pilipala.core.net.asObj
import com.gpo.pilipala.core.net.bool
import com.gpo.pilipala.core.net.int
import com.gpo.pilipala.core.net.objects
import com.gpo.pilipala.core.net.path
import com.gpo.pilipala.core.net.str
import com.gpo.pilipala.core.settings.AppSettings
import kotlinx.serialization.json.JsonObject

internal val LiveDefaultQn = AppSettings.register("live_default_qn", 10000)

@Immutable
internal data class LiveQn(val qn: Int, val desc: String)

internal val LiveQnNames = mapOf(
    30000 to "杜比",
    20000 to "4K",
    15000 to "2K",
    10000 to "原画",
    400 to "蓝光",
    250 to "超清",
    150 to "高清",
    80 to "流畅",
)

/** 直播默认画质 choices, best first (pilipala's LiveQuality list). */
internal val LiveQnChoices: List<Pair<Int, String>> =
    listOf(30000, 20000, 10000, 400, 250, 150, 80).map { it to LiveQnNames.getValue(it) }

internal data class LivePlayInfo(
    val isPortrait: Boolean,
    val liveOffline: Boolean,
    val currentQn: Int,
    val qualities: List<LiveQn>,
    val candidates: List<String>,
)

internal object LiveStreamApi {
    suspend fun fetch(roomId: Long, qn: Int): LivePlayInfo {
        val data = BiliClient.getData(
            "${BiliHosts.LIVE}/xlive/web-room/v2/index/getRoomPlayInfo",
            mapOf(
                "room_id" to roomId,
                "protocol" to "0,1",
                "format" to "0,1,2",
                "codec" to "0,1",
                "qn" to qn,
                "platform" to "web",
                "ptype" to 8,
                "dolby" to 5,
                "panorama" to 1,
            ),
        ).asObj
        val isPortrait = data.bool("is_portrait")
        val playurl = data.path("playurl_info.playurl").asObj
            ?: return LivePlayInfo(
                isPortrait = isPortrait,
                liveOffline = true,
                currentQn = 0,
                qualities = emptyList(),
                candidates = emptyList(),
            )
        val names = playurl.arr("g_qn_desc").objects().associate { it.int("qn") to it.str("desc") }
        val streams = playurl.arr("stream").objects()
        val candidates = pickUrls(streams)
        val codec = firstCodec(streams)
        val currentQn = codec.int("current_qn")
        val qualities = codec.arr("accept_qn")
            .mapNotNull { it.toString().toIntOrNull() }
            .filter { it > 0 }
            .map { LiveQn(it, names[it] ?: LiveQnNames[it] ?: it.toString()) }
        return LivePlayInfo(
            isPortrait = isPortrait,
            liveOffline = false,
            currentQn = currentQn,
            qualities = qualities,
            candidates = candidates,
        )
    }

    private fun firstCodec(streams: List<JsonObject>): JsonObject? =
        streams.firstOrNull()?.arr("format")?.objects()?.firstOrNull()?.arr("codec")?.objects()?.firstOrNull()

    /** HLS fmp4 → HLS ts → FLV, AVC before HEVC; every host of each as a fallback. */
    private fun pickUrls(streams: List<JsonObject>): List<String> {
        data class Cand(val score: Int, val urls: List<String>)
        val list = mutableListOf<Cand>()
        streams.forEach { s ->
            val proto = s.str("protocol_name")
            s.arr("format").objects().forEach { f ->
                val format = f.str("format_name")
                f.arr("codec").objects().forEach { c ->
                    val codecName = c.str("codec_name")
                    val base = c.str("base_url")
                    val urls = c.arr("url_info").objects().map { it.str("host") + base + it.str("extra") }
                    val score = when {
                        proto == "http_hls" && format == "fmp4" -> 0
                        proto == "http_hls" && format == "ts" -> 10
                        proto == "http_stream" -> 20
                        else -> 30
                    } + if (codecName == "avc") 0 else 5
                    if (urls.isNotEmpty()) list += Cand(score, urls)
                }
            }
        }
        return list.sortedBy { it.score }.flatMap { it.urls }
    }
}

/** Live streams use direct OkHttpDataSource (never ParallelRangeDataSource, which is for seekable VOD byte-ranges). */
internal fun buildLiveMediaSource(
    dataSourceFactory: OkHttpDataSource.Factory,
    item: MediaItem,
    url: String,
): MediaSource = if (url.contains(".m3u8")) {
    HlsMediaSource.Factory(dataSourceFactory).createMediaSource(item)
} else {
    ProgressiveMediaSource.Factory(dataSourceFactory).createMediaSource(item)
}
