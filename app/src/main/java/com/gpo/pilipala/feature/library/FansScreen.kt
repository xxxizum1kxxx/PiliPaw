package com.gpo.pilipala.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.net.arr
import com.gpo.pilipala.core.net.asObj
import com.gpo.pilipala.core.net.int
import com.gpo.pilipala.core.net.objects
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.EmptyState
import com.gpo.pilipala.ui.components.ErrorState
import com.gpo.pilipala.ui.components.FameMode
import com.gpo.pilipala.ui.components.LoadingFooter
import com.gpo.pilipala.ui.components.LoadingState
import com.gpo.pilipala.ui.components.Page
import com.gpo.pilipala.ui.components.Pager
import com.gpo.pilipala.ui.components.readingWidth
import com.gpo.pilipala.ui.theme.YoinContainerShapes
import com.gpo.yoin.symbols.YoinSymbols

internal class FansViewModel(val mid: Long) : ViewModel() {
    val isOwner = mid > 0 && mid == BiliClient.mid
    var total by mutableStateOf(0)
        private set
    val relation = RelationState(viewModelScope, followsBack = isOwner)
    private val cache = FansPageCache(::fetchPage)

    private suspend fun fetchPage(pn: Int, ps: Int): FansPage {
        val data = BiliClient.getData(
            "/x/relation/fans",
            mapOf("vmid" to mid, "pn" to pn, "ps" to ps, "order" to "desc"),
        ).asObj
        return FansPage(data.arr("list").objects().map { it.toLibUser() }, data.int("total"))
    }

    val pager = Pager(viewModelScope, dedupKey = { it.mid }) { cursor ->
        val pn = cursor?.toIntOrNull() ?: 1
        val page = if (isOwner) cache.browse(pn) else fetchPage(pn, 20)
        total = page.total
        val more = if (isOwner) page.hasMore(pn) else page.users.size >= 20 && pn * 20 < total
        Page(page.users, hasMore = more, nextCursor = (pn + 1).toString())
    }

    fun search(keyword: String, more: Boolean) = cache.search(keyword, more)

    init {
        pager.refresh()
    }
}

@Composable
fun FansScreen(route: Route.Fans) {
    val mid = if (route.mid > 0) route.mid else BiliClient.mid
    val vm = viewModel { FansViewModel(mid) }
    val title = when {
        vm.isOwner -> "我的粉丝"
        route.name.isNotEmpty() -> "${route.name}的粉丝"
        else -> "粉丝"
    }
    // The page every hidden 粉丝 line leads to: its total is that same number.
    val showTotal = vm.total > 0 && !FameMode.hides(FameMode.isSelf(mid))
    RelationScaffold(
        mid = vm.mid,
        isOwner = vm.isOwner,
        title = title,
        subtitle = if (showTotal) "${vm.total}个粉丝" else null,
        placeholder = "搜索粉丝",
        results = { keyword, padding ->
            FanResults(vm, keyword, padding, vm.total.takeIf { showTotal })
        },
    ) { padding ->
        UserList(
            vm.pager,
            padding,
            vm.relation,
            userOf = { it },
            showMutual = true,
            showToggle = vm.isOwner,
            emptyLabel = "暂无粉丝",
            unfollowedLabel = "回关",
        )
    }
}

@Composable
private fun FanResults(vm: FansViewModel, keyword: String, padding: PaddingValues, visibleTotal: Int?) {
    var batch by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf(FanMatches()) }
    LaunchedEffect(keyword, batch) {
        vm.search(keyword, more = batch > 0).collect { state = it }
    }
    val next = {
        state = state.copy(loading = true, error = null)
        batch += 1
    }
    val result = state
    if (result.users.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            when {
                result.loading -> LoadingState()
                result.error != null -> ErrorState(result.error, onRetry = next)
                !result.hasMore -> EmptyState("无结果", icon = YoinSymbols.Search)
                else -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(YoinSymbols.Search, null, tint = MaterialTheme.colorScheme.outline)
                    Text("前 ${result.checked} 位无匹配", style = MaterialTheme.typography.labelLarge)
                    FilledTonalButton(onClick = next) { Text("继续查找") }
                }
            }
        }
        return
    }
    UserGrid(
        rows = result.users,
        gridState = rememberLazyGridState(),
        listPadding = PaddingValues(top = 4.dp, bottom = padding.calculateBottomPadding() + 24.dp),
        relation = vm.relation,
        userOf = { it },
        showToggle = true,
        unfollowedLabel = "回关",
    ) {
        if (result.hasMore) {
            item(key = "scan", span = { GridItemSpan(maxLineSpan) }) {
                if (result.loading) LoadingFooter() else FanSearchFooter(result, visibleTotal, next)
            }
        }
    }
}

@Composable
private fun FanSearchFooter(result: FanMatches, visibleTotal: Int?, next: () -> Unit) {
    Surface(
        modifier = Modifier.readingWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = YoinContainerShapes.Card,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("已查 ${result.checked} 位", style = MaterialTheme.typography.labelLarge)
                if (result.error != null || visibleTotal != null) {
                    Text(
                        result.error ?: "共 $visibleTotal 位",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FilledTonalButton(onClick = next) {
                Text(if (result.error != null) "重试" else "继续查找")
            }
        }
    }
}
