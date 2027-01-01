package com.gpo.pilipala.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.core.account.UserInfo
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.feature.feeds.FeedManageSheet
import com.gpo.pilipala.feature.feeds.FeedStore
import com.gpo.pilipala.feature.feeds.MaxFeeds
import com.gpo.pilipala.feature.search.PiliSearchBar
import com.gpo.pilipala.feature.sources.AvatarMenuCapsule
import com.gpo.pilipala.feature.sources.AvatarMenuHeight
import com.gpo.pilipala.feature.sources.avatarMenuOpenWidth
import com.gpo.pilipala.feature.search.PiliSearchState
import com.gpo.pilipala.feature.search.SearchHint
import com.gpo.pilipala.feature.search.SearchRequest
import com.gpo.pilipala.feature.search.openSearch
import com.gpo.pilipala.feature.search.rememberPiliSearchState
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.pilipala.ui.launch.splashAvatarSlot
import com.gpo.pilipala.ui.launch.splashReveal
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import com.gpo.pilipala.ui.shell.LocalHomeSearchRequest
import com.gpo.pilipala.ui.shell.LocalTabReselect
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** One home tab: a built-in list or a user-built feed ([feedId]). [key] is stable across reorders. */
@Immutable
private data class HomeTab(val key: String, val label: String, val feedId: String? = null)

private val BuiltinTabs = listOf(
    HomeTab("live", "直播"),
    HomeTab("rcmd", "推荐"),
    HomeTab("hot", "热门"),
    HomeTab("bangumi", "番剧"),
)

@Composable
fun HomeScreen() {
    remember { com.gpo.pilipala.navigation.transition.BackLog.mark("home composes"); 0 }
    val nav = LocalNavigator.current
    val headerVm: HomeHeaderViewModel = viewModel(key = "home_header") { HomeHeaderViewModel() }
    val user by Account.user.collectAsState()
    val feeds by FeedStore.feeds.collectAsState()
    // Built-ins, then the user's feeds in their order.
    val tabs = remember(feeds) {
        BuiltinTabs + feeds.map { HomeTab(it.tabKey, it.name, it.id) }
    }
    val labels = remember(tabs) { tabs.map { it.label } }
    val latestTabs by rememberUpdatedState(tabs)
    // The selected tab is kept by key, so it stays put while feeds are added, moved or renamed.
    var selectedKey by rememberSaveable {
        val default = BuiltinTabs[AppSettings.homeDefaultTab.value.coerceIn(0, BuiltinTabs.lastIndex)].key
        mutableStateOf(if (tabs.any { it.key == default }) default else tabs.first().key)
    }
    val pagerState = rememberPagerState(initialPage = remember { tabs.indexOfFirst { it.key == selectedKey }.coerceAtLeast(0) }) { tabs.size }
    val scope = rememberCoroutineScope()
    val behavior = rememberHeaderScrollBehavior()
    val pageSpec = YoinMotion.defaultSpatialSpec<Float>()
    var managing by rememberSaveable { mutableStateOf<String?>(null) }
    val search = rememberPiliSearchState()

    // One scroll state per tab, hoisted so it survives the pager disposing pages.
    val liveState = rememberLazyGridState()
    val rcmdState = rememberLazyGridState()
    val hotState = rememberLazyGridState()
    val bangumiState = rememberLazyGridState()
    val feedStates = rememberSaveable(saver = FeedGridStatesSaver) { mutableMapOf() }

    // A settled page names the selected tab.
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.collect { page -> latestTabs.getOrNull(page)?.let { selectedKey = it.key } }
    }
    // The tab list changed: follow the selected tab to its new index, or step left when it is gone.
    LaunchedEffect(tabs) {
        val activeFeedKeys = tabs.mapNotNullTo(HashSet()) { if (it.feedId != null) it.key else null }
        feedStates.keys.retainAll(activeFeedKeys)
        val index = tabs.indexOfFirst { it.key == selectedKey }
        if (index >= 0) {
            if (index != pagerState.currentPage) pagerState.scrollToPage(index)
        } else {
            val fallback = (pagerState.currentPage - 1).coerceIn(0, tabs.lastIndex)
            selectedKey = tabs[fallback].key
            pagerState.animateScrollToPage(fallback, animationSpec = pageSpec)
        }
    }
    // A feed just created: switch to its tab once it is in the row.
    val focus by FeedStore.focusRequest.collectAsState()
    LaunchedEffect(focus, tabs) {
        val id = focus ?: return@LaunchedEffect
        val index = tabs.indexOfFirst { it.feedId == id }
        if (index < 0) return@LaunchedEffect
        selectedKey = tabs[index].key
        pagerState.animateScrollToPage(index, animationSpec = pageSpec)
        FeedStore.consumeFocus(id)
    }

    // The phone header's avatar menu (the pill that squeezes the search bar to a round button).
    var avatarMenuOpen by rememberSaveable { mutableStateOf(false) }
    var headerBounds by remember { mutableStateOf(Rect.Zero) }
    var columnOrigin by remember { mutableStateOf(Offset.Zero) }
    // Registered as it opens, so it outranks the shell's back; the open search page keeps its own.
    if (avatarMenuOpen && !search.isOpen) BackHandler { avatarMenuOpen = false }

    // Long press on the bar's 首页: the search opens, keyboard up.
    val searchRequests = LocalHomeSearchRequest.current
    LaunchedEffect(searchRequests) {
        searchRequests.collect { search.bar.animateToExpanded() }
    }

    // Reselects: the bottom-bar tab (acts on the visible page) or the visible segment.
    val shellReselect = LocalTabReselect.current
    val pageReselects = remember { MutableSharedFlow<String>(extraBufferCapacity = 1) }
    LaunchedEffect(shellReselect) {
        shellReselect.collect { latestTabs.getOrNull(pagerState.currentPage)?.let { pageReselects.tryEmit(it.key) } }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
            .nestedScroll(behavior.nestedScrollConnection)
            .onGloballyPositioned { columnOrigin = it.positionInWindow() }
            // A card freezes Home on click. Folding on DOWN would capture a half-closed
            // menu and crossfade it over a closed one on return. Observe after the child
            // handles the gesture, without consuming its tap or drag.
            .pointerInput(avatarMenuOpen) {
                if (!avatarMenuOpen) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                    if (headerBounds.contains(down.position + columnOrigin)) return@awaitEachGesture
                    while (true) {
                        val changes = awaitPointerEvent(PointerEventPass.Final).changes
                        if (nav.backStack.lastOrNull() != Route.Main) break
                        val dragging = changes.any { it.pressed && it.isConsumed && it.position != it.previousPosition }
                        if (dragging || changes.none { it.pressed }) {
                            avatarMenuOpen = false
                            break
                        }
                    }
                }
            },
    ) {
        // The side rail holds the avatar, the search and the messages: only the chips stay up here.
        val rail = com.gpo.pilipala.ui.components.useSideRail()
        if (!rail) CollapsingHeader(behavior) {
            HomeHeader(
                user = user,
                hint = headerVm.searchHint,
                search = search,
                onSearch = { nav.openSearch(it) },
                onMessages = { nav.push(if (user != null) Route.Messages else Route.Login) },
                menuOpen = avatarMenuOpen,
                onMenuOpenChange = { avatarMenuOpen = it },
                modifier = Modifier.onGloballyPositioned { headerBounds = it.boundsInWindow() },
            )
        }
        val segments: @Composable () -> Unit = { SegmentTabs(
            labels = labels,
            selected = pagerState.targetPage,
            onSelect = { i ->
                if (i == pagerState.currentPage && i == pagerState.targetPage) {
                    tabs.getOrNull(i)?.let { pageReselects.tryEmit(it.key) }
                } else {
                    scope.launch { pagerState.animateScrollToPage(i, animationSpec = pageSpec) }
                }
            },
            // combinedClickable already ticks the long-press haptic.
            onLongClick = { i -> tabs.getOrNull(i)?.feedId?.let { managing = it } },
            longClickable = { i -> tabs.getOrNull(i)?.feedId != null },
            trailing = if (feeds.size < MaxFeeds) {
                {
                    Box(Modifier.splashReveal()) {
                        SegmentIconChip(
                            YoinSymbols.Add,
                            contentDescription = "新建 Feed",
                            onClick = { nav.push(Route.FeedEditor()) },
                            // Spelled out until the first feed exists, then just the plus.
                            label = if (feeds.isEmpty()) "Feed" else null,
                        )
                    }
                }
            } else {
                null
            },
        ) }
        if (rail) {
            CollapsingHeader(behavior) { Box(Modifier.padding(top = 8.dp)) { segments() } }
        } else {
            segments()
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            key = { latestTabs.getOrNull(it)?.key ?: it },
        ) { page ->
            val tab = tabs.getOrNull(page) ?: return@HorizontalPager
            val reselect = remember(tab.key) { pageReselects.filter { it == tab.key }.map { } }
            val feedId = tab.feedId
            when {
                feedId != null -> CustomFeedTab(feedId, feedStates.getOrPut(tab.key) { LazyGridState() }, reselect, behavior)
                tab.key == "live" -> LiveTab(liveState, reselect, behavior)
                tab.key == "rcmd" -> RcmdTab(rcmdState, reselect, behavior, onUserRefresh = headerVm::onRcmdRefreshed)
                tab.key == "hot" -> HotTab(hotState, reselect, behavior)
                else -> BangumiTab(bangumiState, reselect, behavior)
            }
        }
    }

    managing?.let { id -> FeedManageSheet(id, onDismiss = { managing = null }) }
}

@Composable
private fun HomeHeader(
    user: UserInfo?,
    hint: SearchHint,
    search: PiliSearchState,
    onSearch: (SearchRequest) -> Unit,
    onMessages: (() -> Unit)?,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val nav = LocalNavigator.current
    val haptics = LocalHapticFeedback.current
    // The one global spatial spring, both ways: the avatar menu grows and squeezes the search bar
    // down to a 56dp round search button, which still opens the search page out of itself.
    val progress by animateFloatAsState(
        targetValue = if (menuOpen) 1f else 0f,
        animationSpec = YoinMotion.defaultSpatialSpec(),
        label = "avatarMenu",
    )
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
    ) {
        val openWidth = avatarMenuOpenWidth(maxWidth.value).dp
        val p = progress.coerceIn(0f, 1f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            AvatarMenuCapsule(
                progress = progress,
                width = lerp(AvatarMenuHeight, openWidth, p),
                openWidth = openWidth,
                onSettings = { nav.push(Route.Settings) },
                onCollapse = { onMenuOpenChange(false) },
            ) {
                HeaderAvatar(user) {
                    if (!menuOpen) {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        onMenuOpenChange(true)
                    } else if (progress > 0.5f) {
                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                        nav.push(Route.MyHome)
                    }
                }
            }
            Spacer(Modifier.width(lerp(4.dp, 8.dp, p)))
            Box(Modifier.weight(1f).splashReveal(), contentAlignment = Alignment.Center) {
                // The native search: it opens full screen over the shell, the bottom bar included.
                PiliSearchBar(
                    state = search,
                    hint = hint,
                    onSubmit = onSearch,
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                    // Back on the home page the bar shows the suggested word again.
                    clearOnSubmit = true,
                    compact = { progress },
                )
            }
            Spacer(Modifier.width(4.dp))
            // A 56dp slot keeps the 48dp messages button centred where it always was (W − 36dp).
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                if (onMessages != null) {
                    IconButton(
                        onClick = onMessages,
                        shapes = IconButtonDefaults.shapes(),
                        modifier = Modifier.size(48.dp).splashReveal(),
                    ) {
                        Icon(YoinSymbols.Mail, contentDescription = "消息")
                    }
                }
            }
        }
    }
}

/**
 * The account at the side rail's top on a large window: Bilibili's own avatar, which opens the
 * floating avatar menu. (Home's phone header hosts its avatar in [HomeHeader]'s menu pill.)
 */
@Composable
internal fun HomeAvatarButton(user: UserInfo? = Account.user.collectAsState().value) {
    com.gpo.pilipala.feature.sources.SourceDots(
        single = { open -> HeaderAvatar(user, open) },
    )
}

@Composable
private fun HeaderAvatar(user: UserInfo?, onClick: () -> Unit) {
    val cookie = MaterialShapes.Cookie9Sided.toShape()
    val enterSpec = YoinMotion.defaultEffectsSpec<Float>()
    val exitSpec = YoinMotion.fastEffectsSpec<Float>()
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.size(48.dp),
    ) {
        // The launch handoff lands the PiliPaw mark here, then this fades in over it.
        AnimatedContent(
            targetState = user?.face,
            modifier = Modifier.splashAvatarSlot(),
            transitionSpec = { fadeIn(enterSpec).togetherWith(fadeOut(exitSpec)) },
            label = "homeAvatar",
        ) { face ->
            if (face != null) {
                NetImage(face, Modifier.size(40.dp), contentDescription = "我的", shape = cookie, thumbWidth = 80.dp)
            } else {
                Box(
                    Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, cookie),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        YoinSymbols.Person,
                        contentDescription = "登录",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

private val FeedGridStatesSaver = listSaver<MutableMap<String, LazyGridState>, Any>(
    save = { map ->
        buildList(map.size * 3) {
            for ((key, state) in map) {
                add(key)
                add(state.firstVisibleItemIndex)
                add(state.firstVisibleItemScrollOffset)
            }
        }
    },
    restore = { flat ->
        mutableMapOf<String, LazyGridState>().apply {
            var i = 0
            while (i + 2 < flat.size) {
                val key = flat[i] as? String
                val index = flat[i + 1] as? Int
                val offset = flat[i + 2] as? Int
                if (key != null && index != null && offset != null) {
                    put(key, LazyGridState(index, offset))
                }
                i += 3
            }
        }
    },
)
