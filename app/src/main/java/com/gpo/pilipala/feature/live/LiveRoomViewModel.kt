package com.gpo.pilipala.feature.live

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.net.BiliHosts
import com.gpo.pilipala.core.net.arr
import com.gpo.pilipala.core.net.asObj
import com.gpo.pilipala.core.net.int
import com.gpo.pilipala.core.net.long
import com.gpo.pilipala.core.net.obj
import com.gpo.pilipala.core.net.objects
import com.gpo.pilipala.core.net.str
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.core.util.Fmt
import com.gpo.pilipala.feature.player.PiliPlayerController
import com.gpo.pilipala.feature.player.PlayTarget
import com.gpo.pilipala.feature.player.PlayerPhase
import com.gpo.pilipala.feature.sources.PlayerSlot
import com.gpo.pilipala.ui.components.friendlyMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * A live room: its info, stream, chat and relation. Held by the room's page ([LiveRoomEntry]),
 * or by the mini bar after the page went while it played (继续播放, LiveKeeper), so it is not a
 * ViewModel of its own: whoever holds it last [release]s it.
 */
internal class LiveRoomViewModel(
    val roomId: Long,
    appContext: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val playerState = PiliPlayerController(appContext, hostSlot = PlayerSlot.Live(this))

    // ── Room ──────────────────────────────────────────────────────────────
    var info by mutableStateOf<LiveRoomInfo?>(null)
        private set
    var infoError by mutableStateOf<String?>(null)
        private set
    var loadingInfo by mutableStateOf(true)
        private set
    var playTarget by mutableStateOf<PlayTarget?>(null)
        private set

    // ── Chat ──────────────────────────────────────────────────────────────
    val messages = mutableStateListOf<LiveChat>()
    private val _incoming = MutableSharedFlow<List<LiveChat>>(extraBufferCapacity = 64)
    /** New danmaku for the video overlay. */
    val incoming: SharedFlow<List<LiveChat>> = _incoming
    var tip by mutableStateOf("")
        private set
    var tipVisible by mutableStateOf(false)
        private set
    /** The room's `[code]` emotes (logged in only), for messages that don't carry their own. */
    var roomEmotes by mutableStateOf<Map<String, LiveEmote>>(emptyMap())
        private set
    private var socket: LiveDanmakuSocket? = null
    private var pollJob: Job? = null
    private var chatJob: Job? = null
    private var tipJob: Job? = null
    private var scTickerJob: Job? = null
    private var chatRoomId: Long = roomId
    private val seenHistory = HashSet<String>()

    // ── SuperChat (active only) ───────────────────────────────────────────
    val activeSuperChats = mutableStateListOf<SuperChatItem>()
    var nowEpochSec by mutableLongStateOf(System.currentTimeMillis() / 1000L)
        private set
    /** ID of the most recently arrived live WebSocket SC (not initial room load). */
    var latestRealtimeScId by mutableLongStateOf(0L)
        private set
    /** Monotonic counter incremented when a brand-new live WebSocket SC arrives. */
    var realtimeScSeq by mutableIntStateOf(0)
        private set

    // ── Relation ──────────────────────────────────────────────────────────
    var following by mutableStateOf(false)

    /** The anchor follows back (attribute 6): the button reads 互相关注. */
    var mutual by mutableStateOf(false)
        private set
    var followBusy by mutableStateOf(false)
        private set

    var sending by mutableStateOf(false)
        private set

    init {
        loadInfo()
        startChat(chatRoomId)
        loadRoomEmotes(chatRoomId)
    }

    private fun loadRoomEmotes(targetRoomId: Long = chatRoomId) {
        if (!BiliClient.isLoggedIn) return
        scope.launch {
            runCatching {
                BiliClient.getData(
                    "${BiliHosts.LIVE}/xlive/web-ucenter/v2/emoticon/GetEmoticons",
                    mapOf("platform" to "pc", "room_id" to targetRoomId),
                ).asObj
            }.onSuccess { roomEmotes = LiveMessages.roomEmotes(it) }
                .onFailure { Log.w(TAG, "emoticons", it) }
        }
    }

    fun loadInfo() {
        scope.launch {
            loadingInfo = true
            infoError = null
            runCatching { fetchInfo() }
                .onSuccess { room ->
                    info = room
                    playerState.artist = room.anchorName
                    val realRoomId = room.roomId.takeIf { it > 0L } ?: roomId
                    val t = PlayTarget(
                        roomId = realRoomId,
                        cid = 0,
                        title = room.title,
                        cover = room.cover.ifEmpty { room.background },
                        liveOffline = room.liveStatus == 0,
                    )
                    playTarget = t
                    playerState.load(t)
                    if (realRoomId != chatRoomId) {
                        chatRoomId = realRoomId
                        startChat(realRoomId)
                        loadRoomEmotes(realRoomId)
                    }
                    loadSuperChats(realRoomId)
                    if (BiliClient.isLoggedIn && room.uid > 0) {
                        loadRelation(room.uid)
                        roomEntry(realRoomId)
                    }
                }
                .onFailure { infoError = it.friendlyMessage() }
            loadingInfo = false
        }
    }

    private suspend fun fetchInfo(): LiveRoomInfo = coroutineScope {
        val extra = async { runCatching { fetchExtra() }.getOrNull() }
        val base = fetchBase()
        val e = extra.await() ?: return@coroutineScope base
        base.copy(
            description = e.description.ifEmpty { base.description },
            tags = e.tags,
            areaName = base.areaName.ifEmpty { e.areaName },
            parentAreaName = base.parentAreaName.ifEmpty { e.parentAreaName },
        )
    }

    /** Room/get_info: the only public endpoint that still has tags. */
    private suspend fun fetchExtra(): LiveRoomInfo {
        val d = BiliClient.getData("${BiliHosts.LIVE}/room/v1/Room/get_info", mapOf("room_id" to roomId)).asObj
        return LiveRoomInfo(
            description = Fmt.stripTags(d.str("description")).trim(),
            tags = d.str("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() },
            areaName = d.str("area_name"),
            parentAreaName = d.str("parent_area_name"),
        )
    }

    private suspend fun fetchBase(): LiveRoomInfo {
        val h5 = runCatching {
            BiliClient.getData(
                "${BiliHosts.LIVE}/xlive/web-room/v1/index/getH5InfoByRoom",
                mapOf("room_id" to roomId),
            ).asObj
        }.getOrNull()
        if (h5 != null) {
            val room = h5.obj("room_info")
            val anchor = h5.obj("anchor_info")
            return LiveRoomInfo(
                roomId = room.long("room_id", roomId),
                uid = room.long("uid"),
                title = room.str("title"),
                cover = room.str("cover"),
                background = room.str("app_background").ifEmpty { room.str("background") },
                liveStatus = room.int("live_status"),
                liveStartTime = room.long("live_start_time"),
                online = room.long("online"),
                watchedText = h5.obj("watched_show").str("text_large"),
                areaName = room.str("area_name"),
                parentAreaName = room.str("parent_area_name"),
                anchorName = anchor.obj("base_info").str("uname"),
                anchorFace = anchor.obj("base_info").str("face"),
                attention = anchor.obj("relation_info").long("attention"),
                description = Fmt.stripTags(room.str("description")).trim(),
                news = h5.obj("news_info").str("content").trim(),
            )
        }
        val d = BiliClient.getData(
            "${BiliHosts.LIVE}/xlive/web-room/v1/index/getInfoByRoom",
            mapOf("room_id" to roomId),
            wbi = true,
        ).asObj
        val room = d.obj("room_info")
        val anchor = d.obj("anchor_info")
        return LiveRoomInfo(
            roomId = room.long("room_id", roomId),
            uid = room.long("uid"),
            title = room.str("title"),
            cover = room.str("cover"),
            background = room.str("background"),
            liveStatus = room.int("live_status"),
            liveStartTime = room.long("live_start_time"),
            online = room.long("online"),
            watchedText = d.obj("watched_show").str("text_large"),
            areaName = room.str("area_name"),
            parentAreaName = room.str("parent_area_name"),
            anchorName = anchor.obj("base_info").str("uname"),
            anchorFace = anchor.obj("base_info").str("face"),
            attention = anchor.obj("relation_info").long("attention"),
            description = Fmt.stripTags(room.str("description")).trim(),
            news = d.obj("news_info").str("content").trim(),
        )
    }

    /** The page is covered by another one: stop, and let go of the notification. */
    fun pauseForBackground() {
        playerState.pauseForLifecycle()
        playerState.detachBackgroundHost()
    }

    /** The app went to the background: keep the audio going when background play is on. */
    fun onAppStopped() {
        if (AppSettings.backgroundPlay.value || playerState.screenOffListen) {
            playerState.setBackground(true)
        } else {
            playerState.pauseForLifecycle()
        }
    }

    fun resumeFromBackground() {
        playerState.setBackground(false)
        if (playTarget != null && !playerState.userPaused && info?.liveStatus != 0 &&
            playerState.phase !is PlayerPhase.Offline &&
            playerState.phase !is PlayerPhase.Error &&
            !playerState.isPlaying
        ) {
            playerState.play()
        }
    }

    fun refresh() {
        loadInfo()
    }

    // ── Chat ──────────────────────────────────────────────────────────────

    private fun startChat(targetRoomId: Long = chatRoomId) {
        chatJob?.cancel()
        pollJob?.cancel()
        socket?.close()
        socket = null
        chatJob = scope.launch {
            loadHistory(targetRoomId)
            val conf = runCatching {
                BiliClient.getData(
                    "${BiliHosts.LIVE}/xlive/web-room/v1/index/getDanmuInfo",
                    mapOf("id" to targetRoomId, "type" to 0),
                    wbi = true,
                ).asObj
            }.getOrNull()
            val host = conf?.arr("host_list")?.objects()?.firstOrNull()?.str("host").orEmpty()
            val token = conf?.str("token").orEmpty()
            if (token.isEmpty()) {
                startPolling(targetRoomId)
                return@launch
            }
            socket = LiveDanmakuSocket(
                scope = scope,
                roomId = targetRoomId,
                onChat = { list -> scope.launch { appendChats(list) } },
                onTip = { t -> scope.launch { showTip(t) } },
                onWatched = { w -> scope.launch { info = info?.copy(watchedText = w) } },
                onState = { connected ->
                    scope.launch {
                        if (connected) pollJob?.cancel() else startPolling(targetRoomId)
                    }
                },
                onSuperChat = { sc -> scope.launch { handleSuperChat(sc) } },
                onSuperChatDelete = { ids -> scope.launch { handleSuperChatDelete(ids) } },
            ).also { it.connect(host.ifEmpty { "broadcastlv.chat.bilibili.com" }, token) }
        }
    }

    private fun startPolling(targetRoomId: Long = chatRoomId) {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                delay(4_000)
                loadHistory(targetRoomId)
            }
        }
    }

    private suspend fun loadHistory(targetRoomId: Long = chatRoomId) {
        val data = runCatching {
            BiliClient.getData(
                "${BiliHosts.LIVE}/xlive/web-room/v1/dM/gethistory",
                mapOf("roomid" to targetRoomId, "room_id" to targetRoomId),
            ).asObj
        }.getOrNull() ?: return
        val fresh = data.arr("room").objects().mapNotNull { o ->
            val key = "h${o.long("uid")}-${o.str("timeline")}-${o.str("text").hashCode()}"
            if (!seenHistory.add(key)) return@mapNotNull null
            LiveMessages.history(o, key)
        }
        if (fresh.isNotEmpty()) appendChats(fresh)
    }

    private fun loadSuperChats(targetRoomId: Long) {
        scope.launch {
            val now = System.currentTimeMillis() / 1000L
            nowEpochSec = now
            val primary = runCatching {
                BiliClient.getData(
                    "${BiliHosts.LIVE}/av/v1/SuperChat/getMessageList",
                    mapOf("room_id" to targetRoomId),
                ).asObj?.arr("list")?.objects().orEmpty()
            }.getOrElse {
                Log.w(TAG, "superChat getMessageList", it)
                emptyList()
            }
            val raw = if (primary.isNotEmpty()) {
                primary
            } else {
                runCatching {
                    BiliClient.getData(
                        "${BiliHosts.LIVE}/xlive/web-room/v1/index/getInfoByRoom",
                        mapOf("room_id" to targetRoomId),
                        wbi = true,
                    ).asObj?.obj("super_chat_info")?.arr("message_list")?.objects().orEmpty()
                }.getOrElse {
                    Log.w(TAG, "superChat getInfoByRoom", it)
                    emptyList()
                }
            }
            val items = raw.mapNotNull { LiveMessages.superChatItem(it, now) }
                .filter { it.endTimeSec > now }
                .sortedWith(compareByDescending<SuperChatItem> { it.startTimeSec }.thenByDescending { it.id })
            if (items.isEmpty()) return@launch
            val chatsToAppend = ArrayList<LiveChat>(items.size)
            for (sc in items) {
                if (upsertActiveSuperChat(activeSuperChats, sc, now)) {
                    chatsToAppend += sc.toLiveChat()
                }
            }
            if (chatsToAppend.isNotEmpty()) appendChats(chatsToAppend.asReversed())
            ensureScTicker()
        }
    }

    private fun handleSuperChat(sc: SuperChatItem) {
        val now = System.currentTimeMillis() / 1000L
        nowEpochSec = now
        val isNew = activeSuperChats.none { it.id == sc.id }
        val inserted = upsertActiveSuperChat(activeSuperChats, sc, now)
        if (isNew && inserted) {
            latestRealtimeScId = sc.id
            realtimeScSeq++
        }
        ensureScTicker()
    }

    private fun handleSuperChatDelete(ids: List<Long>) {
        val set = ids.toHashSet()
        activeSuperChats.removeAll { it.id in set }
        messages.removeAll { it.kind == LiveChatKind.SuperChat && it.scId in set }
        if (activeSuperChats.isEmpty()) {
            scTickerJob?.cancel()
            scTickerJob = null
        }
    }

    private fun ensureScTicker() {
        if (activeSuperChats.isEmpty()) {
            scTickerJob?.cancel()
            scTickerJob = null
            return
        }
        if (scTickerJob?.isActive == true) return
        scTickerJob = scope.launch {
            while (isActive && activeSuperChats.isNotEmpty()) {
                delay(1_000)
                val now = System.currentTimeMillis() / 1000L
                nowEpochSec = now
                pruneExpiredSuperChats(activeSuperChats, now)
            }
            scTickerJob = null
        }
    }

    private fun appendChats(list: List<LiveChat>) {
        val keys = messages.mapTo(HashSet()) { it.key }
        val fresh = ArrayList<LiveChat>(list.size)
        for (c in list) {
            if (!keys.add(c.key)) {
                if (c.kind == LiveChatKind.SuperChat && c.messageTrans.isNotEmpty()) {
                    val existing = messages.indexOfFirst { it.key == c.key }
                    if (existing >= 0) messages[existing] = messages[existing].copy(messageTrans = c.messageTrans)
                }
                continue
            }
            if (c.kind == LiveChatKind.Gift && mergeGift(c, fresh)) continue
            fresh += c
        }
        messages.addAll(fresh)
        if (messages.size > 400) messages.removeRange(0, messages.size - 300)
        val danmaku = fresh.filter { it.kind == LiveChatKind.Chat }
        if (danmaku.isNotEmpty()) _incoming.tryEmit(danmaku)
    }

    /** Folds a gift into a recent row of the same combo (same sender + gift), bumping its count. */
    private fun mergeGift(g: LiveChat, pending: MutableList<LiveChat>): Boolean {
        fun same(o: LiveChat) = o.kind == LiveChatKind.Gift && o.comboKey == g.comboKey && o.giftName == g.giftName
        val p = pending.indexOfLast(::same)
        if (p >= 0) {
            pending[p] = pending[p].copy(giftNum = pending[p].giftNum + g.giftNum)
            return true
        }
        val from = (messages.size - 20).coerceAtLeast(0)
        for (i in messages.lastIndex downTo from) {
            if (same(messages[i])) {
                messages[i] = messages[i].copy(giftNum = messages[i].giftNum + g.giftNum)
                return true
            }
        }
        return false
    }

    private fun showTip(t: String) {
        tip = t
        tipVisible = true
        tipJob?.cancel()
        tipJob = scope.launch {
            delay(3_000)
            tipVisible = false
        }
    }

    suspend fun send(text: String): String? {
        if (text.isBlank()) return null
        sending = true
        return try {
            val res = BiliClient.postForm(
                "${BiliHosts.LIVE}/msg/send",
                mapOf(
                    "bubble" to 0,
                    "msg" to text,
                    "color" to 16777215,
                    "mode" to 1,
                    "room_type" to 0,
                    "jumpfrom" to 71001,
                    "reply_mid" to 0,
                    "reply_attr" to 0,
                    "replay_dmid" to "",
                    "statistics" to """{"appId":100,"platform":5}""",
                    "fontsize" to 25,
                    "rnd" to System.currentTimeMillis() / 1000,
                    "roomid" to chatRoomId,
                ),
            )
            val code = res.int("code")
            if (code != 0) {
                res.str("message").ifEmpty { res.str("msg") }.ifEmpty { "发送失败" }
            } else {
                if (socket == null || pollJob?.isActive == true) {
                    val me = Account.user.value
                    appendChats(
                        listOf(
                            LiveChat(
                                key = "me${System.nanoTime()}",
                                uid = BiliClient.mid,
                                name = me?.name ?: "我",
                                text = text,
                                face = me?.face.orEmpty(),
                            ),
                        ),
                    )
                }
                null
            }
        } catch (e: Exception) {
            e.friendlyMessage()
        } finally {
            sending = false
        }
    }

    // ── Relation ──────────────────────────────────────────────────────────

    /** [mutualOnly]: the read-only check after a follow only learns 互相关注, never undoes the follow. */
    private fun loadRelation(uid: Long, mutualOnly: Boolean = false) {
        scope.launch {
            runCatching { BiliClient.getData("/x/relation", mapOf("fid" to uid)).asObj }
                .onSuccess {
                    val attribute = it.int("attribute")
                    if (mutualOnly) {
                        if (attribute == 6 && following) mutual = true
                    } else {
                        following = attribute in setOf(1, 2, 6)
                        mutual = attribute == 6
                    }
                }
        }
    }

    suspend fun toggleFollow(): String? {
        val uid = info?.uid ?: return null
        followBusy = true
        val target = !following
        return try {
            BiliClient.postData(
                "/x/relation/modify",
                mapOf("fid" to uid, "act" to if (target) 1 else 2, "re_src" to 11),
            )
            following = target
            if (target) loadRelation(uid, mutualOnly = true) else mutual = false
            null
        } catch (e: Exception) {
            e.friendlyMessage()
        } finally {
            followBusy = false
        }
    }

    private fun roomEntry(targetRoomId: Long = chatRoomId) {
        scope.launch {
            runCatching {
                BiliClient.postForm(
                    "${BiliHosts.LIVE}/xlive/web-room/v1/index/roomEntryAction",
                    mapOf("room_id" to targetRoomId, "platform" to "pc", "visit_id" to ""),
                )
            }
        }
    }

    /**
     * Playing (or about to) a stream that is on air: worth keeping in the mini bar when its page
     * goes (继续播放).
     */
    val keepable: Boolean get() = playerState.keepable

    /** Docked in the mini bar: still on screen (the notification stays), and still playing. */
    fun dock() {
        playerState.setBackground(false)
        if (!playerState.userPaused && !playerState.playWhenReady) {
            playerState.play()
        }
    }

    fun release() {
        socket?.close()
        chatJob?.cancel()
        pollJob?.cancel()
        scTickerJob?.cancel()
        playerState.dispose()
        scope.cancel()
    }

    companion object {
        private const val TAG = "LiveRoomVM"
    }
}
