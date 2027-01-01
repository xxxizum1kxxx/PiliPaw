package com.gpo.pilipala.feature.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.net.arr
import com.gpo.pilipala.core.net.asArr
import com.gpo.pilipala.core.net.asObj
import com.gpo.pilipala.core.net.int
import com.gpo.pilipala.core.net.long
import com.gpo.pilipala.core.net.objects
import com.gpo.pilipala.core.net.str
import com.gpo.pilipala.core.util.Fmt
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.LoadMoreEffect
import com.gpo.pilipala.ui.components.Page
import com.gpo.pilipala.ui.components.Pager
import com.gpo.pilipala.ui.components.friendlyMessage
import com.gpo.pilipala.ui.components.rememberToast
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal data class FollowTag(val id: Long?, val name: String, val count: Int)

/**
 * Follow state the user changed on this page (mid → following), shared by follow/fans lists.
 * [followsBack]: everyone listed follows the user (their own 粉丝 list), so following one
 * back is 互相关注.
 */
internal class RelationState(
    private val scope: CoroutineScope,
    private val followsBack: Boolean = false,
) {
    val overrides = mutableStateMapOf<Long, Boolean>()
    fun isFollowing(u: LibUser): Boolean = overrides[u.mid] ?: (u.attribute == 2 || u.attribute == 6)

    /** Following each other: the toggle reads 互相关注 instead of 已关注. */
    fun isMutual(u: LibUser): Boolean = isFollowing(u) && (u.attribute == 6 || followsBack)

    // Keep a pending toggle alive when the search grid is replaced by the regular list.
    fun toggle(u: LibUser, follow: Boolean, toast: (String) -> Unit) {
        scope.launch {
            try {
                relationModify(u.mid, if (follow) 1 else 2)
                overrides[u.mid] = follow
                toast(if (follow) "已关注" else "已取消关注")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toast(e.friendlyMessage())
            }
        }
    }
}

private const val FOLLOW_PAGE_SIZE = 20

internal data class FollowingPage(val users: List<LibUser>, val total: Int) {
    fun hasMore(pn: Int) = users.size >= FOLLOW_PAGE_SIZE && (total < 0 || pn * FOLLOW_PAGE_SIZE < total)
}

// Read continuation state from the last committed row. A cancelled refresh cannot
// replace the count or consume page one before Pager commits its items and cursor.
internal data class FollowingRow(
    val user: LibUser,
    val total: Int = 0,
    val firstPage: FollowingPage? = null,
)

internal class FollowingsLoader(
    private val fetchPage: suspend (pn: Int, common: Boolean) -> FollowingPage,
) {
    suspend fun load(
        cursor: String?,
        items: List<FollowingRow>,
        showCommon: Boolean,
        selfMid: Long,
    ): Page<FollowingRow> {
        val previous = if (cursor == null) emptyList() else items
        val first = if (cursor == null) fetchPage(1, false) else previous.lastOrNull()?.firstPage
        val seen = previous.mapTo(mutableSetOf()) { it.user.mid }
        val users = mutableListOf<LibUser>()
        var total = first?.total ?: previous.lastOrNull()?.total ?: 0

        fun result(next: String? = null): Page<FollowingRow> {
            val cached = first.takeIf { next?.startsWith("same:") == true }
            val rows = users.map { FollowingRow(it, total.coerceAtLeast(0), cached) }
            return Page(rows, hasMore = next != null, nextCursor = next)
        }

        if (showCommon && (cursor == null || cursor.startsWith("same:"))) {
            val pn = cursor?.substringAfter(':')?.toInt() ?: 1
            val common = try {
                fetchPage(pn, true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                null // Common followings are optional, including on later pages.
            }
            if (common != null) {
                for (user in common.users) {
                    if (user.mid != selfMid && seen.add(user.mid)) users.add(user.copy(isCommon = true))
                }
                // A full page with no new common users falls through to the regular list.
                if (users.isNotEmpty() && common.hasMore(pn)) return result("same:${pn + 1}")
            }
        }

        // Pager stops on empty batches. Allow enough duplicate pages to cover all
        // pinned users, plus a small margin for changes in the regular list.
        var pn = cursor?.removePrefix("all:")?.toIntOrNull() ?: 1
        val maxSkipped = (previous.count { it.user.isCommon } + users.size) / FOLLOW_PAGE_SIZE + 2
        for (skipped in 0..maxSkipped) {
            currentCoroutineContext().ensureActive()
            val page = if (pn == 1 && first != null) first else fetchPage(pn, false)
            if (page.total >= 0) total = page.total
            val before = users.size
            for (user in page.users) {
                if (!seen.add(user.mid)) continue
                val common = showCommon && user.mid != selfMid && (user.attribute == 2 || user.attribute == 6)
                users.add(if (common) user.copy(isCommon = true) else user)
            }
            if (!page.hasMore(pn)) return result()
            if (users.size > before) return result("all:${pn + 1}")
            pn++
        }
        return result()
    }
}

internal fun followingSearchPage(data: JsonObject?, pn: Int): Page<LibUser> {
    val users = data.arr("list").objects().map {
        val user = it.toLibUser()
        user.copy(name = Fmt.stripTags(user.name))
    }
    val more = FollowingPage(users, data.int("total", -1)).hasMore(pn)
    return Page(users, hasMore = more, nextCursor = if (more) (pn + 1).toString() else null)
}

internal class FollowViewModel(val mid: Long) : ViewModel() {
    val isOwner = mid > 0 && mid == BiliClient.mid
    var tags by mutableStateOf(listOf(FollowTag(null, "全部", 0)))
        private set
    val showCommon: Boolean get() = !isOwner && BiliClient.isLoggedIn
    val total: Int get() = all.items.lastOrNull()?.total ?: 0
    val relation = RelationState(viewModelScope)
    private val pagers = mutableMapOf<Long?, Pager<FollowingRow>>()

    init {
        if (isOwner) {
            viewModelScope.launch {
                runCatching { BiliClient.getData("/x/relation/tags").asArr }
                    .onSuccess { arr ->
                        val list = arr?.objects().orEmpty()
                            .map { FollowTag(it.long("tagid"), it.str("name"), it.int("count")) }
                            .filter { it.count > 0 }
                        tags = listOf(FollowTag(null, "全部", 0)) + list
                    }
            }
        }
    }

    private val loader = FollowingsLoader(::fetchPage)
    private val all = Pager<FollowingRow>(viewModelScope, dedupKey = { it.user.mid }, loader = ::loadFollowings)

    private suspend fun fetchPage(pn: Int, common: Boolean): FollowingPage {
        val params = mapOf("vmid" to mid, "pn" to pn, "ps" to FOLLOW_PAGE_SIZE)
        val data = if (common) {
            BiliClient.getData("/x/relation/same/followings", params)
        } else {
            BiliClient.getData(
                "/x/relation/followings",
                params + mapOf("order" to "desc", "order_type" to "attention"),
            )
        }.asObj
        return FollowingPage(data.arr("list").objects().map { it.toLibUser() }, data.int("total", -1))
    }

    suspend fun search(keyword: String, cursor: String?): Page<LibUser> {
        if (!canSearchRelations(mid, BiliClient.mid, BiliClient.isLoggedIn) || keyword.isBlank()) {
            return Page(emptyList(), hasMore = false)
        }
        val pn = cursor?.toIntOrNull() ?: 1
        val data = BiliClient.getData(
            "/x/relation/followings/search",
            mapOf("vmid" to mid, "name" to keyword, "pn" to pn, "ps" to FOLLOW_PAGE_SIZE),
        ).asObj
        return followingSearchPage(data, pn)
    }

    private suspend fun loadFollowings(cursor: String?): Page<FollowingRow> =
        loader.load(cursor, all.items, showCommon, BiliClient.mid)

    fun pager(tag: Long?): Pager<FollowingRow> = pagers.getOrPut(tag) {
        if (tag == null) return@getOrPut all.also { it.refresh() }
        Pager(viewModelScope, dedupKey = { it.user.mid }) { cursor ->
            val pn = cursor?.toIntOrNull() ?: 1
            val arr = BiliClient.getData(
                "/x/relation/tag",
                mapOf("mid" to mid, "tagid" to tag, "pn" to pn, "ps" to FOLLOW_PAGE_SIZE),
            ).asArr
            val list = arr?.objects().orEmpty().map { FollowingRow(it.toLibUser()) }
            Page(list, hasMore = list.size >= FOLLOW_PAGE_SIZE, nextCursor = (pn + 1).toString())
        }.also { it.refresh() }
    }
}

@Composable
fun FollowScreen(route: Route.Follow) {
    val mid = if (route.mid > 0) route.mid else BiliClient.mid
    val vm = viewModel { FollowViewModel(mid) }
    val title = when {
        vm.isOwner -> "我的关注"
        route.name.isNotEmpty() -> "${route.name}的关注"
        else -> "关注"
    }
    RelationScaffold(
        mid = vm.mid,
        isOwner = vm.isOwner,
        title = title,
        subtitle = if (vm.total > 0) "${vm.total}个关注" else null,
        placeholder = if (vm.tags.size > 1) "搜索全部关注" else "搜索关注",
        results = { keyword, padding ->
            val scope = rememberCoroutineScope()
            // Each keyword owns its scope, so an old response cannot replace newer results.
            val pager = remember {
                Pager<LibUser>(scope, dedupKey = { it.mid }) { cursor -> vm.search(keyword, cursor) }
            }
            LaunchedEffect(pager) { pager.refresh() }
            UserList(
                pager, padding, vm.relation,
                userOf = { it },
                showToggle = true,
                emptyLabel = "无结果",
                searchResults = true,
            )
        },
    ) { padding ->
        val tags = vm.tags
        val enterFade = YoinMotion.defaultEffectsSpec<Float>()
        val exitFade = YoinMotion.fastEffectsSpec<Float>()
        AnimatedContent(
            targetState = tags.size > 1,
            transitionSpec = { fadeIn(enterFade) togetherWith fadeOut(exitFade) },
            label = "followTabs",
        ) { tabbed ->
        if (!tabbed) {
            UserList(
                vm.pager(null), padding, vm.relation,
                showToggle = vm.isOwner,
                emptyLabel = "暂无关注",
                userOf = { it.user },
                showCommon = vm.showCommon,
            )
        } else {
            val pagerState = rememberPagerState { tags.size }
            val scope = rememberCoroutineScope()
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                PrimaryScrollableTabRow(
                    selectedTabIndex = pagerState.currentPage.coerceAtMost(tags.lastIndex),
                    edgePadding = 16.dp,
                    containerColor = MaterialTheme.colorScheme.surface,
                    divider = {},
                ) {
                    tags.forEachIndexed { i, t ->
                        Tab(
                            selected = pagerState.currentPage == i,
                            onClick = { scope.launch { pagerState.animateScrollToPage(i) } },
                            text = { Text(t.name, maxLines = 1) },
                        )
                    }
                }
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                    val tag = tags.getOrNull(page) ?: return@HorizontalPager
                    UserList(
                        vm.pager(tag.id),
                        PaddingValues(bottom = padding.calculateBottomPadding()),
                        vm.relation,
                        userOf = { it.user },
                        showToggle = true,
                        emptyLabel = "暂无关注",
                    )
                }
            }
        }
        }
    }
}

/** Paged grid of [UserRow]s with an optional follow toggle. */
@Composable
internal fun <T> UserList(
    pager: Pager<T>,
    padding: PaddingValues,
    relation: RelationState,
    userOf: (T) -> LibUser,
    showToggle: Boolean,
    emptyLabel: String,
    unfollowedLabel: String = "关注",
    requireLogin: Boolean = false,
    showCommon: Boolean = false,
    showMutual: Boolean = false,
    searchResults: Boolean = false,
) {
    val gridState = rememberLazyGridState()
    // A short batch may leave the grid within the load threshold.
    key(if (showCommon || searchResults) pager.items.size else 0) {
        LoadMoreEffect(gridState) { pager.loadMore() }
    }
    val emptyIcon = if (searchResults) YoinSymbols.Search else YoinSymbols.Person
    PagerBody(pager, padding, emptyLabel = emptyLabel, emptyIcon = emptyIcon, requireLogin = requireLogin) { listPadding ->
        UserGrid(
            pager.items, gridState, listPadding, relation, userOf, showToggle,
            unfollowedLabel, showCommon, showMutual,
        ) { pagerFooter(pager) }
    }
}

@Composable
internal fun <T> UserGrid(
    rows: List<T>,
    gridState: LazyGridState,
    listPadding: PaddingValues,
    relation: RelationState,
    userOf: (T) -> LibUser,
    showToggle: Boolean,
    unfollowedLabel: String,
    showCommon: Boolean = false,
    showMutual: Boolean = false,
    footer: LazyGridScope.() -> Unit,
) {
    val toast = rememberToast()
    val haptics = LocalHapticFeedback.current
    LazyVerticalGrid(
        columns = GridCells.Adaptive(RowGridMinCell),
        state = gridState,
        modifier = Modifier.librarySeam(gridState, listPadding),
        contentPadding = listPadding,
    ) {
        items(rows, key = { userOf(it).mid }) { item ->
            val u = userOf(item)
            val toggle = showToggle && BiliClient.isLoggedIn && u.mid != BiliClient.mid
            UserRow(
                u,
                modifier = Modifier.animateItem(),
                badge = when {
                    toggle || relation.overrides[u.mid] == false -> null
                    showCommon && u.isCommon -> "共同关注"
                    showMutual && u.attribute == 6 -> "互关"
                    else -> null
                },
                trailing = if (toggle) {
                    {
                        val following = relation.isFollowing(u)
                        val label = when {
                            following && relation.isMutual(u) -> "互相关注"
                            following -> "已关注"
                            else -> unfollowedLabel
                        }
                        ToggleButton(
                            checked = following,
                            onCheckedChange = { follow ->
                                haptics.performHapticFeedback(if (follow) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
                                relation.toggle(u, follow, toast)
                            },
                            shapes = ToggleButtonDefaults.shapes(),
                            colors = ToggleButtonDefaults.toggleButtonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                checkedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                checkedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        ) {
                            val fx = YoinMotion.defaultEffectsSpec<Float>()
                            AnimatedContent(
                                targetState = label,
                                transitionSpec = { fadeIn(fx) togetherWith fadeOut(fx) },
                                label = "relationToggle",
                            ) { text ->
                                Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            }
                        }
                    }
                } else null,
            )
        }
        footer()
    }
}
