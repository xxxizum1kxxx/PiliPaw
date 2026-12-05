package com.gpo.pilipala.feature.home

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.net.BiliException
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.ui.components.HomeSingleColumn
import com.gpo.pilipala.ui.components.Page
import com.gpo.pilipala.ui.components.VideoItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "HomeFeed"
private const val RcmdMaxRetained = 200

internal fun VideoItem.feedKey(): Any = when {
    bvid.isNotEmpty() -> bvid
    target != null -> target
    else -> "$title|$cover"
}

/** Header: default search word. */
internal class HomeHeaderViewModel : ViewModel() {
    var searchHint by mutableStateOf("")
        private set

    init {
        viewModelScope.launch {
            BiliClient.ensureBuvid()
            searchHint = runCatching { HomeApi.searchDefault() }.getOrDefault("")
        }
    }
}

/** 推荐: web feed by default, the app feed when the setting asks for it. */
internal class RcmdViewModel : ViewModel() {
    private var freshIdx = 0
    private var tailAppIdx = 0L

    @Volatile
    private var layoutColumns = 2

    @Volatile
    private var layoutSingle = false

    @Volatile
    private var layoutIsTall: ((VideoItem) -> Boolean)? = null

    private var initialWebPool: List<VideoItem>? = null
    private val followedKeys = ConcurrentHashMap.newKeySet<Any>()

    /** App-feed cards keep what "不感兴趣" needs; web cards are only hidden locally. */
    private val appRefs = ConcurrentHashMap<Any, AppFeedRef>() // filled off the main thread

    val feed = FeedPager(
        viewModelScope,
        key = { it.feedKey() },
        prependLoader = { loadBili(reset = false, pull = true) },
    ) { cursor ->
        val reset = cursor == null
        loadBili(reset = reset, pull = reset)
    }

    init {
        feed.refresh()
        viewModelScope.launch { AppSettings.rcmdSource.state.drop(1).collect { feed.refresh() } }
        viewModelScope.launch {
            RcmdWebDisplayCount.state.drop(1).collect {
                if (AppSettings.rcmdSource.value == "web") feed.refresh()
            }
        }
        viewModelScope.launch {
            RcmdBlockedTags.state.drop(1).collect { raw -> onBlockedTagsChanged(raw) }
        }
        // 单列 shows UP avatars, which the app feed only gets with a request of its own.
        viewModelScope.launch {
            HomeSingleColumn.state.drop(1).collect { if (it && AppSettings.rcmdSource.value == "app") feed.refresh() }
        }
        viewModelScope.launch {
            combine(RcmdMinDuration.state, RcmdMinLikeRatio.state, RcmdExemptFollowed.state) { a, b, c -> Triple(a, b, c) }
                .drop(1)
                .collect { feed.refresh() }
        }
        viewModelScope.launch {
            Account.user.map { it?.mid }.distinctUntilChanged().drop(1).collect {
                Blacklist.ensureLoaded()
                feed.refresh()
            }
        }
        viewModelScope.launch {
            Blacklist.ensureLoaded()
            Blacklist.mids.collect { blocked -> feed.removeWhere { it.ownerMid > 0 && it.ownerMid in blocked } }
        }
    }

    fun updateLayoutMetrics(columns: Int, single: Boolean, isTall: ((VideoItem) -> Boolean)?) {
        val safeCols = columns.coerceAtLeast(1)
        layoutColumns = safeCols
        layoutSingle = single
        layoutIsTall = isTall
        val pool = initialWebPool
        if (pool != null && (single || (safeCols > 1 && isTall != null))) {
            initialWebPool = null
            if (AppSettings.rcmdSource.value == "web" && feed.lastSeenAnchorKey == null && feed.items.isNotEmpty()) {
                val cols = if (single) 1 else safeCols
                val effectiveIsTall = if (single || cols <= 1) null else isTall
                val spec = RcmdTagFilterSpec.of(RcmdBlockedTags.value)
                val exempt = RcmdExemptFollowed.value
                val usablePool = if (spec.isEmpty) {
                    pool
                } else {
                    pool.filterNot { item ->
                        item.bvid.isNotBlank() &&
                            !(exempt && item.feedKey() in followedKeys) &&
                            (WebTagCache.getCached(item.bvid)?.let { spec.matches(it) } == true)
                    }
                }
                val reselected = selectHomogeneousBatch(usablePool, RcmdWebDisplayCount.value, cols, effectiveIsTall)
                if (reselected.isNotEmpty() && reselected != feed.items) {
                    feed.replaceItems(reselected)
                }
            }
        }
    }

    fun refreshUser(columns: Int = 1) {
        val align = if (AppSettings.rcmdSource.value == "web") 1 else columns
        feed.refresh(
            prepend = RcmdKeepOnRefresh.value,
            maxItems = RcmdMaxRetained,
            alignMultipleOf = align,
            onRetainedKeys = { kept ->
                appRefs.keys.retainAll(kept)
                followedKeys.retainAll(kept)
            },
        )
    }

    fun appRef(item: VideoItem): AppFeedRef? = appRefs[item.feedKey()]

    fun remove(item: VideoItem) {
        val key = item.feedKey()
        feed.removeWhere { it.feedKey() == key }
    }

    private suspend fun onBlockedTagsChanged(raw: String) {
        if (AppSettings.rcmdSource.value != "web") return
        val spec = RcmdTagFilterSpec.of(raw)
        if (spec.isEmpty) {
            if (feed.items.isEmpty()) feed.refresh()
            return
        }
        val exemptFollowed = RcmdExemptFollowed.value
        fun matchesCached(item: VideoItem, currentSpec: RcmdTagFilterSpec): Boolean {
            if (item.bvid.isBlank()) return false
            if (exemptFollowed && item.feedKey() in followedKeys) return false
            val cached = WebTagCache.getCached(item.bvid) ?: return false
            return currentSpec.matches(cached)
        }
        feed.removeWhere { matchesCached(it, spec) }

        val uncached = feed.items.filter { item ->
            item.bvid.isNotBlank() &&
                !(exemptFollowed && item.feedKey() in followedKeys) &&
                WebTagCache.getCached(item.bvid) == null
        }
        if (uncached.isEmpty()) return
        withContext(Dispatchers.Default) {
            coroutineScope {
                val sem = Semaphore(6)
                uncached.map { item -> async { sem.withPermit { WebTagCache.getOrFetch(item.bvid) } } }.awaitAll()
            }
        }
        val latestSpec = RcmdTagFilterSpec.of(RcmdBlockedTags.value)
        if (!latestSpec.isEmpty) {
            feed.removeWhere { matchesCached(it, latestSpec) }
        }
    }

    private suspend fun loadWebPage(reset: Boolean): List<VideoItem> {
        val existingKeys: Set<Any> = if (reset) {
            emptySet()
        } else {
            withContext(Dispatchers.Main.immediate) {
                feed.items.mapTo(HashSet(feed.items.size)) { it.feedKey() }
            }
        }
        val rawCandidates = HomeApi.rcmdWebCandidates(freshIdx, ps = WebRcmdFetchSize)
        val seen = HashSet<Any>(rawCandidates.size)
        val deduped = rawCandidates.filter { candidate ->
            val k = candidate.item.feedKey()
            k !in existingKeys && seen.add(k)
        }
        deduped.forEach { if (it.followed) followedKeys.add(it.item.feedKey()) }

        val single = layoutSingle
        val cols = if (single) 1 else layoutColumns.coerceAtLeast(1)
        val tallClassifier = if (single || cols <= 1) null else layoutIsTall
        val target = RcmdWebDisplayCount.value

        // Pre-classify <= 24 candidates on Main.immediate so Compose TextMeasurer is never touched off-main.
        val tallKeys: Set<Any>? = if (tallClassifier != null && deduped.isNotEmpty()) {
            withContext(Dispatchers.Main.immediate) {
                val activeClassifier = layoutIsTall ?: tallClassifier
                deduped.mapNotNullTo(HashSet(deduped.size)) { c ->
                    if (activeClassifier(c.item)) c.item.feedKey() else null
                }
            }
        } else {
            null
        }
        val isTallFromSet: ((VideoItem) -> Boolean)? = tallKeys?.let { keys -> { item -> item.feedKey() in keys } }

        val spec = RcmdTagFilterSpec.of(RcmdBlockedTags.value)
        val waveOneSize = if (cols <= 1) target + 2 else webTargetRows(target, cols) * cols + cols * 2
        val filtered = WebTagCache.filterCandidatesByTags(
            candidates = deduped,
            spec = spec,
            exemptFollowed = RcmdExemptFollowed.value,
            waveOneSize = waveOneSize,
            hasEnough = { kept -> hasEnoughHomogeneousRows(kept, target, cols, isTallFromSet) },
        )

        val selected = selectHomogeneousBatch(filtered, target, cols, isTallFromSet)
        val enriched = HomeApi.enrichWebRcmd(selected)
        withContext(Dispatchers.Main.immediate) {
            initialWebPool = if (reset && !layoutSingle && layoutIsTall == null) filtered else null
        }
        return enriched
    }

    private suspend fun loadBili(reset: Boolean, pull: Boolean): Page<VideoItem> {
        BiliClient.ensureBuvid()
        if (reset) {
            freshIdx = 0
            tailAppIdx = 0
            appRefs.clear()
            followedKeys.clear()
            withContext(Dispatchers.Main.immediate) { initialWebPool = null }
        }
        val wantApp = AppSettings.rcmdSource.value == "app"
        // Signed in: the app feed is only personal with an access_key, so get
        // one first; without it the cookie-personalised web feed is better.
        val accessKey = if (wantApp) AppAuth.ensure() else ""
        val useApp = wantApp && (accessKey.isNotEmpty() || !BiliClient.isLoggedIn)
        val reqAppIdx = if (pull) 0L else tailAppIdx
        val list = if (useApp) {
            try {
                val page = HomeApi.rcmdApp(reqAppIdx, pull = pull, accessKey = accessKey)
                if (reset || !pull) tailAppIdx = page.nextIdx
                page.items.zip(page.refs).forEach { (item, ref) -> appRefs[item.feedKey()] = ref }
                Log.i(TAG, "rcmd app page: ${page.items.size} items, key=${accessKey.isNotEmpty()}")
                page.items
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // -101 / -663: the token no longer works; drop it so the next refresh asks again.
                if (e is BiliException && (e.code == -101 || e.code == -663 || e.code == -2)) AppAuth.clear()
                Log.w(TAG, "rcmd app failed, web fallback", e)
                loadWebPage(reset)
            }
        } else {
            loadWebPage(reset)
        }
        freshIdx++
        return Page(list, hasMore = true, nextCursor = freshIdx.toString())
    }
}

/** 热门 */
internal class HotViewModel : ViewModel() {
    val feed = FeedPager(viewModelScope, key = { it.feedKey() }) { cursor ->
        BiliClient.ensureBuvid()
        val pn = cursor?.toIntOrNull() ?: 1
        val (list, more) = HomeApi.hot(pn)
        Page(list, hasMore = more, nextCursor = (pn + 1).toString())
    }

    init {
        feed.refresh()
        viewModelScope.launch {
            Blacklist.ensureLoaded()
            Blacklist.mids.collect { blocked -> feed.removeWhere { it.ownerMid > 0 && it.ownerMid in blocked } }
        }
    }

    fun remove(item: VideoItem) {
        val key = item.feedKey()
        feed.removeWhere { it.feedKey() == key }
    }
}

/** 直播: followed rooms that are live (signed in) + the recommend list. */
internal class LiveViewModel : ViewModel() {
    var following by mutableStateOf<List<LiveFollowItem>>(emptyList())
        private set

    val feed = FeedPager(viewModelScope, key = { it.roomId }) { cursor ->
        BiliClient.ensureBuvid()
        val page = cursor?.toIntOrNull() ?: 1
        if (page == 1) loadFollowing()
        val (list, more) = HomeApi.liveRecommend(page)
        Page(list, hasMore = more, nextCursor = (page + 1).toString())
    }

    init {
        feed.refresh()
        viewModelScope.launch {
            Account.user.map { it?.mid }.distinctUntilChanged().drop(1).collect { feed.refresh() }
        }
    }

    private fun loadFollowing() {
        if (!BiliClient.isLoggedIn) {
            following = emptyList()
            return
        }
        viewModelScope.launch {
            following = runCatching { HomeApi.liveFollowing() }.getOrDefault(following)
        }
    }
}

/** 番剧: my followed bangumi (signed in) + the index list. */
internal class BangumiTabViewModel : ViewModel() {
    /** null = not loaded / guest. */
    var follows by mutableStateOf<List<BangumiItem>?>(null)
        private set
    var followsLoading by mutableStateOf(false)
        private set

    val feed = FeedPager(viewModelScope, key = { it.seasonId }) { cursor ->
        val page = cursor?.toIntOrNull() ?: 1
        if (page == 1) loadFollows()
        val (list, more) = HomeApi.bangumiIndex(page)
        Page(list, hasMore = more, nextCursor = (page + 1).toString())
    }

    init {
        feed.refresh()
        viewModelScope.launch {
            Account.user.map { it?.mid }.distinctUntilChanged().drop(1).collect { feed.refresh() }
        }
    }

    private fun loadFollows() {
        val mid = Account.user.value?.mid?.takeIf { it > 0 } ?: BiliClient.mid.takeIf { BiliClient.isLoggedIn && it > 0 }
        if (mid == null) {
            follows = null
            return
        }
        viewModelScope.launch {
            followsLoading = true
            follows = runCatching { HomeApi.bangumiFollow(mid) }.getOrElse { follows ?: emptyList() }
            followsLoading = false
        }
    }
}
