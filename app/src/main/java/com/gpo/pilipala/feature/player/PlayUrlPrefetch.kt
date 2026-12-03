package com.gpo.pilipala.feature.player

import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.core.util.IdUtils
import com.gpo.pilipala.core.util.ScopeErrors
import com.gpo.pilipala.feature.player.cdn.CdnHosts
import com.gpo.pilipala.feature.player.cdn.CdnRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import okhttp3.Request

/**
 * Starts a video's playurl the moment it is opened (Navigator.push), before its page,
 * view model and player exist, and opens the connection to the CDN line it will read
 * from as soon as the URLs are known. The player then takes the answer instead of asking
 * again ([take]), and its first media request reuses the warm connection (one shared
 * OkHttp pool), saving an API round trip and a TLS handshake.
 *
 * One entry per video, used once, dropped after [TTL_MS]: a later fetch (quality change,
 * retry) always asks Bilibili fresh.
 */
internal object PlayUrlPrefetch {
    private const val TTL_MS = 60_000L

    private class Entry(val key: String, val at: Long, val info: Deferred<PlayInfo>)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + ScopeErrors)
    private var entry: Entry? = null

    private fun keyOf(t: PlayTarget, qn: Int): String {
        val bv = t.bvid.ifEmpty { if (t.aid > 0) IdUtils.av2bv(t.aid) else "" }
        return "$bv|${t.cid}|${t.epId}|${t.isPgc}|$qn"
    }

    /** A plain video about to open; ignored without a cid (its page resolves the cid first). */
    fun start(bvid: String, aid: Long, cid: Long) {
        if (cid <= 0 || (bvid.isEmpty() && aid <= 0)) return
        val t = PlayTarget(bvid = bvid, aid = aid, cid = cid)
        val qn = AppSettings.defaultVideoQuality.value
        val key = keyOf(t, qn)
        val now = System.currentTimeMillis()
        val info = synchronized(this) {
            val cur = entry
            if (cur != null && cur.key == key && now - cur.at < TTL_MS && !cur.info.isCancelled) {
                return
            }
            scope.async { PlayUrlApi.fetch(t, qn) }.also { deferred ->
                entry = Entry(key, now, deferred)
                deferred.invokeOnCompletion { cause ->
                    if (cause != null) {
                        synchronized(this) {
                            if (entry?.info === deferred) entry = null
                        }
                    }
                }
            }
        }
        scope.launch { runCatching { preconnect(info.await(), qn) } }
    }

    /** The prefetched answer for [t] at [qn] (awaited if still in flight), or a fresh fetch. */
    suspend fun take(t: PlayTarget, qn: Int): PlayInfo {
        val key = keyOf(t, qn)
        val now = System.currentTimeMillis()
        val e = synchronized(this) {
            val cur = entry
            if (cur != null && cur.key == key && now - cur.at < TTL_MS) {
                entry = null
                cur
            } else null
        }
        if (e != null) {
            try {
                return e.info.await()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Fall through to a fresh fetch.
            }
        }
        return PlayUrlApi.fetch(t, qn)
    }

    /**
     * A one-byte read of the streams the player will pick, on the hosts it will route to:
     * DNS, TCP and TLS are done before the player asks. Bilibili's UPOS lines speak HTTP/2,
     * so one connection carries video and audio; Akamai is HTTP/1.1, so each host gets one.
     */
    private fun preconnect(pi: PlayInfo, wish: Int) {
        val urls = if (pi.isDash) {
            val qn = StreamPicker.videoQn(pi, wish)
            val codec = Qualities.codecIdForSetting(AppSettings.preferredCodec.value)
            listOfNotNull(
                StreamPicker.video(pi, qn, codec),
                StreamPicker.audio(pi, AppSettings.defaultAudioQuality.value),
            ).mapNotNull { CdnRouter.orderUrls(it.urls).firstOrNull() }
        } else {
            listOfNotNull(pi.durl.firstOrNull()?.urls?.let { CdnRouter.orderUrls(it).firstOrNull() })
        }
        val seen = HashSet<String>()
        for (url in urls.map(CdnRouter::route)) {
            val host = CdnHosts.hostOf(url)
            if (host.isEmpty() || !seen.add(host)) continue
            val req = Request.Builder().url(url)
                .apply { BiliClient.mediaHeaders().forEach { (k, v) -> header(k, v) } }
                .header("Range", "bytes=0-0")
                .build()
            runCatching {
                BiliClient.http.newCall(req).execute().use { resp ->
                    if (resp.code == 206 && resp.body.contentLength() in 0L..4096L) {
                        resp.body.bytes()
                    } else {
                        resp.body.byteStream().read()
                    }
                }
            }
        }
    }
}
