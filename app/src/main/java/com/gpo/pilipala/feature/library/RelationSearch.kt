package com.gpo.pilipala.feature.library

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.gpo.pilipala.core.account.Account
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.ui.components.LoadingState
import com.gpo.pilipala.ui.components.readingWidth
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.delay

internal fun canSearchRelations(mid: Long, sessionMid: Long, loggedIn: Boolean) =
    loggedIn && mid > 0 && mid == sessionMid

@Composable
internal fun RelationScaffold(
    mid: Long,
    isOwner: Boolean,
    title: String,
    subtitle: String?,
    placeholder: String,
    results: @Composable (String, PaddingValues) -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    val account by Account.user.collectAsState()
    val enabled = isOwner && canSearchRelations(mid, BiliClient.mid, BiliClient.isLoggedIn) &&
        (account == null || account?.mid == mid)
    if (!enabled) {
        LibraryScaffold(title = title, subtitle = subtitle, content = content)
        return
    }
    var query by rememberSaveable(mid) { mutableStateOf<String?>(null) }
    val searching = query != null
    val keyword = query.orEmpty().trim()
    val holder = rememberSaveableStateHolder()
    val close = { query = null }
    val enter = YoinMotion.defaultEffectsSpec<Float>()
    val exit = YoinMotion.fastEffectsSpec<Float>()
    BackHandler(enabled = searching, onBack = close)
    LibraryScaffold(
        title = title,
        subtitle = subtitle,
        onBack = if (searching) close else null,
        actions = {
            IconButton(
                onClick = { query = if (searching) null else "" },
                shapes = IconButtonDefaults.shapes(),
            ) {
                AnimatedContent(
                    targetState = searching,
                    transitionSpec = { fadeIn(enter) togetherWith fadeOut(exit) },
                    label = "relationSearchAction",
                ) { active ->
                    if (active) Icon(YoinSymbols.Close, "关闭搜索")
                    else Icon(YoinSymbols.Search, placeholder)
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = searching,
                modifier = if (searching) Modifier.padding(top = padding.calculateTopPadding()) else Modifier,
                enter = expandVertically(YoinMotion.defaultSpatialSpec()) + fadeIn(YoinMotion.defaultEffectsSpec()),
                exit = shrinkVertically(YoinMotion.fastSpatialSpec()) + fadeOut(YoinMotion.fastEffectsSpec()),
            ) {
                Box(Modifier.readingWidth()) {
                    SearchField(query.orEmpty(), onChange = { query = it }, placeholder = placeholder)
                }
            }
            val inner = if (searching) PaddingValues(bottom = padding.calculateBottomPadding()) else padding
            if (keyword.isEmpty()) {
                // Keep the selected group and each grid's scroll position while showing results.
                holder.SaveableStateProvider("browse") { content(inner) }
            } else key(keyword) {
                var ready by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    delay(350)
                    ready = true
                }
                Box(Modifier.fillMaxSize().imePadding()) {
                    AnimatedContent(
                        targetState = ready,
                        transitionSpec = { fadeIn(enter) togetherWith fadeOut(exit) },
                        label = "relationSearchResults",
                    ) { showResults ->
                        if (showResults) results(keyword, inner) else LoadingState()
                    }
                }
            }
        }
    }
}
