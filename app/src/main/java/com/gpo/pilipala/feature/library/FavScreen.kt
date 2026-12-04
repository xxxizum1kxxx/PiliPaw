package com.gpo.pilipala.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.net.arr
import com.gpo.pilipala.core.net.asObj
import com.gpo.pilipala.core.net.bool
import com.gpo.pilipala.core.net.int
import com.gpo.pilipala.core.net.objects
import com.gpo.pilipala.feature.sources.BilibiliAvatar
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.ui.components.EmptyState
import com.gpo.pilipala.ui.components.ErrorState
import com.gpo.pilipala.ui.components.LoadMoreEffect
import com.gpo.pilipala.ui.components.LoadingState
import com.gpo.pilipala.ui.components.LocalBottomBarInset
import com.gpo.pilipala.ui.components.MainTabHeader
import com.gpo.pilipala.ui.components.Page
import com.gpo.pilipala.ui.components.Pager
import com.gpo.pilipala.ui.components.RefreshBox
import com.gpo.pilipala.ui.components.SheetInsets
import com.gpo.pilipala.ui.components.bleedHorizontal
import com.gpo.pilipala.ui.components.friendlyMessage
import com.gpo.pilipala.ui.components.mainTabHorizontalMargin
import com.gpo.pilipala.ui.components.rememberSheetProperties
import com.gpo.pilipala.ui.components.rememberToast
import com.gpo.pilipala.ui.components.seam.seamText
import com.gpo.pilipala.ui.components.seam.seamViewport
import com.gpo.pilipala.ui.components.useSideRail
import com.gpo.pilipala.ui.shell.LocalTabReselect
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

internal class FavViewModel(val mid: Long) : ViewModel() {
    val isOwner = mid == BiliClient.mid
    val created = Pager(viewModelScope, dedupKey = { it.id }) { cursor ->
        val pn = cursor?.toIntOrNull() ?: 1
        val data = BiliClient.getData(
            "/x/v3/fav/folder/created/list",
            mapOf("up_mid" to mid, "pn" to pn, "ps" to 20),
        ).asObj
        val list = data.arr("list").objects().map { it.toFavFolder() }
        val more = data.bool("has_more")
        Page(list, more, (pn + 1).toString())
    }
    var collected by mutableStateOf<List<FavFolder>>(emptyList())
        private set
    var collectedCount by mutableStateOf(0)
        private set

    init {
        refresh()
    }

    fun refresh() {
        created.refresh()
        viewModelScope.launch {
            runCatching {
                BiliClient.getData(
                    "/x/v3/fav/folder/collected/list",
                    mapOf("up_mid" to mid, "pn" to 1, "ps" to 20, "platform" to "web"),
                ).asObj
            }.onSuccess { d ->
                collected = d.arr("list").objects().map { it.toFavFolder() }
                collectedCount = d.int("count")
            }
        }
    }

    suspend fun save(editing: FavFolder?, title: String, intro: String, private: Boolean) {
        viewModelScope.async {
            val form = mutableMapOf<String, Any?>(
                "title" to title,
                "intro" to intro,
                "privacy" to if (private) 1 else 0,
                "cover" to (editing?.cover ?: ""),
            )
            if (editing != null) {
                form["media_id"] = editing.id
                BiliClient.postData("/x/v3/fav/folder/edit", form)
            } else {
                BiliClient.postData("/x/v3/fav/folder/add", form)
            }
            created.refresh()
        }.await()
    }

    suspend fun delete(folder: FavFolder) =
        deleteFavFolder(viewModelScope, created, folder.id) { id ->
            BiliClient.postData("/x/v3/fav/folder/del", mapOf("media_ids" to id, "platform" to "web"))
        }
}

internal suspend fun deleteFavFolder(
    vmScope: CoroutineScope,
    created: Pager<FavFolder>,
    folderId: Long,
    requestDelete: suspend (Long) -> Unit,
) {
    vmScope.async {
        requestDelete(folderId)
        created.update { list -> list.filterNot { it.id == folderId } }
    }.await()
}

internal inline fun <T> Result<T>.toastFailure(toast: (String) -> Unit): Result<T> =
    onFailure { if (it is CancellationException) throw it else toast(it.friendlyMessage()) }

/** [asTab]: the bottom bar's 收藏 section (no back, clear of the floating bar, reselect scrolls up/refreshes). */
@Composable
fun FavScreen(route: Route.Fav, asTab: Boolean = false) {
    val user by Account.user.collectAsState()
    val mid = if (route.mid > 0) route.mid else (user?.mid?.takeIf { it > 0 } ?: BiliClient.mid)
    val vm = viewModel(key = "fav:$mid") { FavViewModel(mid) }
    val nav = LocalNavigator.current
    val toast = rememberToast()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var sheetFolder by remember { mutableStateOf<FavFolder?>(null) }
    var editor by remember { mutableStateOf<FolderEditorState?>(null) }
    var confirmDelete by remember { mutableStateOf<FavFolder?>(null) }

    if (asTab) {
        FavTabBody(
            vm = vm,
            mid = mid,
            onCreateFolder = { editor = FolderEditorState(null) },
            onLongClickFolder = { sheetFolder = it },
        )
    } else {
        val gridState = rememberLazyGridState()
        LoadMoreEffect(gridState) { vm.created.loadMore() }
        LibraryScaffold(
            title = if (vm.isOwner) "我的收藏" else "收藏",
            floatingActionButton = {
                if (vm.isOwner && BiliClient.isLoggedIn) {
                    ExtendedFloatingActionButton(
                        onClick = { editor = FolderEditorState(null) },
                        expanded = !gridState.isScrollInProgress,
                        icon = { Icon(YoinSymbols.Add, null) },
                        text = { Text("新建") },
                    )
                }
            },
        ) { padding ->
            PagerBody(vm.created, padding, emptyLabel = "暂无收藏夹", emptyIcon = YoinSymbols.Folder) { listPadding ->
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(168.dp),
                    state = gridState,
                    modifier = Modifier.librarySeam(gridState, listPadding),
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = listPadding.calculateTopPadding(),
                        bottom = listPadding.calculateBottomPadding() + 72.dp,
                    ),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    sectionHeader("h_created", if (vm.isOwner) "我创建的" else "创建的收藏夹")
                    items(vm.created.items, key = { "c${it.id}" }) { folder ->
                        val folderRoute = Route.FavDetail(folder.id, folder.title, folder.cover)
                        FolderCard(
                            folder,
                            modifier = Modifier.animateItem(),
                            route = folderRoute,
                            onLongClick = if (vm.isOwner) {
                                {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    sheetFolder = folder
                                }
                            } else null,
                            onClick = { nav.push(folderRoute) },
                        )
                    }
                    pagerFooter(vm.created)
                    if (vm.collected.isNotEmpty()) {
                        sectionHeader("h_collected", if (vm.isOwner) "我收藏的" else "收藏的合集") {
                            TextButton(onClick = { nav.push(Route.Subscription(mid)) }) { Text("全部") }
                        }
                        items(vm.collected, key = { "s${it.id}" }) { folder ->
                            FolderCard(
                                folder,
                                modifier = Modifier.animateItem(),
                                onClick = { nav.push(Route.SubDetail(folder.id, folder.type, folder.title, folder.cover)) },
                            )
                        }
                    }
                }
            }
        }
    }

    sheetFolder?.let { folder ->
        ItemActionSheet(
            title = folder.title,
            cover = folder.cover,
            actions = buildList {
                add(SheetAction("编辑", YoinSymbols.Edit) { editor = FolderEditorState(folder) })
                if (!folder.isDefault) {
                    add(SheetAction("删除", YoinSymbols.Delete, destructive = true) { confirmDelete = folder })
                }
            },
            onDismiss = { sheetFolder = null },
        )
    }
    confirmDelete?.let { folder ->
        ConfirmDialog(
            title = "删除收藏夹",
            text = folder.title,
            confirmLabel = "删除",
            onConfirm = {
                scope.launch {
                    runCatching { vm.delete(folder) }
                        .onSuccess { toast("已删除") }
                        .toastFailure(toast)
                }
            },
            onDismiss = { confirmDelete = null },
        )
    }
    editor?.let { st ->
        FolderEditorSheet(
            editing = st.folder,
            onDismiss = { editor = null },
            onSave = { title, intro, private ->
                runCatching { vm.save(st.folder, title, intro, private) }
                    .onSuccess { toast(if (st.folder == null) "已创建" else "已保存") }
                    .toastFailure(toast)
                    .isSuccess
            },
        )
    }
}

internal data class FolderEditorState(val folder: FavFolder?)

/** Create / edit a folder: title, intro, privacy. */
@Composable
internal fun FolderEditorSheet(
    editing: FavFolder?,
    onDismiss: () -> Unit,
    onSave: suspend (title: String, intro: String, private: Boolean) -> Boolean,
) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf(editing?.title.orEmpty()) }
    var intro by rememberSaveable { mutableStateOf(editing?.intro.orEmpty()) }
    var private by rememberSaveable { mutableStateOf(editing?.isPrivate ?: false) }
    var saving by remember { mutableStateOf(false) }
    val fieldColors = TextFieldDefaults.colors(
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        contentWindowInsets = SheetInsets,
        properties = rememberSheetProperties(),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (editing == null) "新建收藏夹" else "编辑收藏夹",
                style = MaterialTheme.typography.headlineSmall,
            )
            Spacer(Modifier.height(4.dp))
            TextField(
                value = title,
                onValueChange = { title = it.take(20) },
                label = { Text("名称") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            TextField(
                value = intro,
                onValueChange = { intro = it.take(200) },
                label = { Text("简介") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(YoinSymbols.Lock, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("私密", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(start = 16.dp))
                Switch(checked = private, onCheckedChange = { private = it })
            }
            Button(
                onClick = {
                    saving = true
                    scope.launch {
                        val ok = onSave(title.trim(), intro.trim(), private)
                        saving = false
                        if (ok) {
                            state.hide()
                            onDismiss()
                        }
                    }
                },
                enabled = title.isNotBlank() && !saving,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(if (editing == null) "创建" else "保存") }
        }
    }
}

@Composable
private fun FavTabBody(
    vm: FavViewModel,
    mid: Long,
    onCreateFolder: () -> Unit,
    onLongClickFolder: (FavFolder) -> Unit,
) {
    val user by Account.user.collectAsState()
    val loggedIn = user != null || BiliClient.isLoggedIn
    LaunchedEffect(loggedIn) {
        if (loggedIn && vm.created.error != null && vm.created.items.isEmpty()) vm.refresh()
    }
    val nav = LocalNavigator.current
    val haptics = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    LoadMoreEffect(gridState) { vm.created.loadMore() }
    val reselect = LocalTabReselect.current
    val refresh by rememberUpdatedState(vm::refresh)
    LaunchedEffect(reselect, gridState) {
        reselect.collect {
            if (gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0) {
                refresh()
            } else {
                if (gridState.firstVisibleItemIndex > 12) gridState.scrollToItem(12)
                gridState.animateScrollToItem(0)
            }
        }
    }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface),
    ) {
        val margin = mainTabHorizontalMargin(maxWidth)
        val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val bottom = LocalBottomBarInset.current + navBottom
        val showMineShortcut = !useSideRail()

        RefreshBox(
            isRefreshing = loggedIn && vm.created.isRefreshing && vm.created.items.isNotEmpty(),
            onRefresh = vm::refresh,
            modifier = Modifier.fillMaxSize(),
            indicatorPadding = PaddingValues(top = statusTop),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(156.dp),
                state = gridState,
                modifier = Modifier.fillMaxSize().seamViewport(gridState, underStatusBar = true),
                contentPadding = PaddingValues(start = margin, end = margin, top = statusTop, bottom = bottom + 88.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "title", span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
                    MainTabHeader(
                        title = if (vm.isOwner) "我的收藏" else "收藏",
                        horizontalPadding = margin,
                        trailingOpticalInset = 8.dp,
                        modifier = Modifier.bleedHorizontal(margin),
                        trailing = if (showMineShortcut) {
                            {
                                IconButton(
                                    onClick = {
                                        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                                        nav.push(Route.MyHome)
                                    },
                                    shapes = IconButtonDefaults.shapes(),
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    BilibiliAvatar(32.dp)
                                }
                            }
                        } else {
                            null
                        },
                    )
                }

                when {
                    !loggedIn -> item(key = "login", span = { GridItemSpan(maxLineSpan) }) {
                        LoginNeeded(Modifier.height(360.dp))
                    }
                    vm.created.items.isEmpty() && vm.collected.isEmpty() && (vm.created.initialLoading || vm.created.isRefreshing) ->
                        item(key = "loading", span = { GridItemSpan(maxLineSpan) }) {
                            LoadingState(Modifier.height(360.dp))
                        }
                    vm.created.items.isEmpty() && vm.collected.isEmpty() && vm.created.error != null ->
                        item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                            ErrorState(vm.created.error.orEmpty(), Modifier.height(360.dp), onRetry = vm::refresh)
                        }
                    vm.created.items.isEmpty() && vm.collected.isEmpty() ->
                        item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                            EmptyState("暂无收藏夹", Modifier.height(360.dp), icon = YoinSymbols.Folder)
                        }
                    else -> {
                        if (vm.created.items.isNotEmpty()) {
                            favTabSectionHeader("h_created", if (vm.isOwner) "我创建的" else "创建的收藏夹")
                            items(vm.created.items, key = { "c${it.id}" }) { folder ->
                                val folderRoute = Route.FavDetail(folder.id, folder.title, folder.cover)
                                FolderCard(
                                    folder,
                                    modifier = Modifier.animateItem(),
                                    route = folderRoute,
                                    onLongClick = if (vm.isOwner) {
                                        {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                            onLongClickFolder(folder)
                                        }
                                    } else null,
                                    onClick = { nav.push(folderRoute) },
                                )
                            }
                            pagerFooter(vm.created)
                        }
                        if (vm.collected.isNotEmpty()) {
                            favTabSectionHeader(
                                key = "h_collected",
                                title = if (vm.isOwner) "我收藏的" else "收藏的合集",
                                topPadding = if (vm.created.items.isNotEmpty()) 8.dp else 0.dp,
                            ) {
                                TextButton(onClick = { nav.push(Route.Subscription(mid)) }) { Text("全部") }
                            }
                            items(vm.collected, key = { "s${it.id}" }) { folder ->
                                FolderCard(
                                    folder,
                                    modifier = Modifier.animateItem(),
                                    onClick = { nav.push(Route.SubDetail(folder.id, folder.type, folder.title, folder.cover)) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (vm.isOwner && loggedIn) {
            ExtendedFloatingActionButton(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = margin, bottom = bottom + 12.dp),
                onClick = onCreateFolder,
                expanded = !gridState.isScrollInProgress,
                icon = { Icon(YoinSymbols.Add, null) },
                text = { Text("新建") },
            )
        }
    }
}

private fun LazyGridScope.favTabSectionHeader(
    key: String,
    title: String,
    topPadding: Dp = 0.dp,
    trailing: (@Composable () -> Unit)? = null,
) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
        Row(
            Modifier.fillMaxWidth().padding(top = topPadding).seamText(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
    }
}
