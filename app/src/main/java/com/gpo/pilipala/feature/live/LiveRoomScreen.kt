package com.gpo.pilipala.feature.live

import com.gpo.pilipala.ui.theme.LightBarIcons
import com.gpo.pilipala.ui.theme.LocalPiliDark
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gpo.pilipala.core.net.BiliClient
import com.gpo.pilipala.core.settings.AppSettings
import com.gpo.pilipala.core.util.Fmt
import com.gpo.pilipala.feature.player.BiliLivePlayer
import com.gpo.pilipala.feature.player.LocalPlayerPictureShape
import com.gpo.pilipala.feature.sources.DockFlightEffect
import com.gpo.pilipala.feature.sources.LiveKeeper
import com.gpo.pilipala.feature.sources.PlayerHost
import com.gpo.pilipala.feature.sources.PlayerSlot
import com.gpo.pilipala.navigation.LocalNavigator
import com.gpo.pilipala.navigation.Route
import com.gpo.pilipala.navigation.transition.LocalPageTransitions
import com.gpo.pilipala.navigation.transition.PageHeroEffect
import com.gpo.pilipala.ui.components.Avatar
import com.gpo.pilipala.ui.components.ErrorState
import com.gpo.pilipala.ui.components.ExpressivePageBackground
import com.gpo.pilipala.ui.components.FameMode
import com.gpo.pilipala.ui.components.PiliTopBar
import com.gpo.pilipala.ui.components.Stat
import com.gpo.pilipala.ui.components.Tag
import com.gpo.pilipala.ui.components.WidthClass
import com.gpo.pilipala.ui.components.centered
import com.gpo.pilipala.ui.components.rememberToast
import com.gpo.pilipala.ui.components.widthClass
import com.gpo.pilipala.ui.theme.ContinuousRoundedCornerShape
import com.gpo.pilipala.ui.theme.CoverTheme
import com.gpo.pilipala.ui.theme.YoinContainerShapes
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.launch

@Composable
fun LiveRoomScreen(route: Route.LiveRoom) {
    val context = LocalContext.current
    val vm = viewModel { LiveRoomEntry(route.roomId, context.applicationContext) }.room
    val cover = route.cover.ifEmpty { vm.info?.cover.orEmpty() }
    CoverTheme(cover) {
        LiveRoomContent(route, vm)
    }
}

/**
 * The room's place on the back stack. It holds the room while the page is there; when the page
 * goes for good, 继续播放 keeps a playing room in the mini bar (LiveKeeper), else it is released.
 * Opened again from the bar, the page carries on with the kept room.
 */
internal class LiveRoomEntry(roomId: Long, app: android.content.Context) : ViewModel() {
    val room: LiveRoomViewModel = LiveKeeper.take(roomId) ?: LiveRoomViewModel(roomId, app)

    override fun onCleared() {
        if (!LiveKeeper.offer(room)) room.release()
    }
}

@Composable
private fun LiveRoomContent(route: Route.LiveRoom, vm: LiveRoomViewModel) {
    val nav = LocalNavigator.current
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val wc = widthClass()
    val dark = LocalPiliDark.current
    BackHandler(enabled = fullscreen) { fullscreen = false }
    LightBarIcons(enabled = fullscreen || wc != WidthClass.Expanded || dark, status = true)

    // Covered by another page (the entry leaves composition) → pause; back on top → resume.
    // The room takes over playback: whatever plays in the mini bar stops (PlayerHost.kt). Leaving
    // for good while 继续播放 keeps it, it plays on into the bar (LiveRoomEntry).
    DisposableEffect(Unit) {
        PlayerHost.opened(PlayerSlot.Live(vm))
        vm.resumeFromBackground()
        onDispose {
            val popped = nav.backStack.none { it == route }
            if (LiveKeeper.held !== vm && !(popped && LiveKeeper.wouldKeep(vm))) vm.pauseForBackground()
        }
    }
    // Back (or home) with 继续播放 keeping it: the picture's last frame flies into the mini bar.
    val transitions = LocalPageTransitions.current
    val heroRect = remember { arrayOfNulls<Rect>(1) }
    val heroView = LocalView.current
    PageHeroEffect(Route.LiveRoom(route.roomId)) {
        if (fullscreen || !LiveKeeper.wouldKeep(vm)) return@PageHeroEffect null
        val rect = heroRect[0] ?: return@PageHeroEffect null
        val p = vm.playerState.player ?: return@PageHeroEffect null
        val view = com.gpo.pilipala.feature.player.findVideoView(heroView.rootView, rect, p) ?: return@PageHeroEffect null
        val frame = com.gpo.pilipala.feature.player.captureVideoFrame(view, view.width, view.height) ?: return@PageHeroEffect null
        // The view sits fitted, centred, in the frame: its rect as laid out at rest (the flight
        // poses it the way the closing page is posed).
        val bounds = Rect(
            rect.center.x - view.width / 2f,
            rect.center.y - view.height / 2f,
            rect.center.x + view.width / 2f,
            rect.center.y + view.height / 2f,
        )
        p.videoSize.takeIf { it.width > 0 && it.height > 0 }?.let {
            com.gpo.pilipala.feature.sources.KeepPlaying.knownAspect = (it.width * it.pixelWidthHeightRatio / it.height).coerceIn(0.4f, 2.5f)
        }
        frame.asImageBitmap() to bounds
    }
    DockFlightEffect(live = true) { LiveKeeper.wouldKeep(vm) }
    // The picture's frame at rest (a back gesture moves the page; the flight poses the rect itself).
    val heroSlot = Modifier.onGloballyPositioned {
        if (transitions?.backIdle != false) {
            val r = it.boundsInWindow()
            heroRect[0] = if (fullscreen) null else Rect(r.topLeft, Size(r.width, r.width * 9f / 16f))
        }
    }

    val player = remember(vm) {
        movableContentOf { m: Modifier ->
            BiliLivePlayer(
                target = vm.playTarget,
                state = vm.playerState,
                fullscreen = fullscreen,
                onFullscreenChange = { fullscreen = it },
                onBack = { if (fullscreen) fullscreen = false else nav.pop() },
                danmakuOverlay = { big ->
                    val danmakuOn by AppSettings.danmakuEnabled.state.collectAsState()
                    LiveDanmakuLayer(
                        incoming = vm.incoming,
                        roomEmotes = vm.roomEmotes,
                        enabled = danmakuOn,
                        big = big,
                        modifier = Modifier.fillMaxSize(),
                    )
                },
                liveOverlay = { scope ->
                    FullscreenSuperChatOverlay(vm = vm, scope = scope)
                },
                modifier = m,
            )
        }
    }

    CompositionLocalProvider(
        com.gpo.pilipala.feature.player.LocalPictureSwipeDown provides com.gpo.pilipala.feature.player.rememberSurfaceSwipeDown(),
    ) {
        ExpressivePageBackground(
            Modifier.fillMaxSize(),
            belowPlayer = wc != WidthClass.Expanded && !fullscreen,
            animated = !fullscreen,
        ) {
            if (vm.info == null && vm.infoError != null) {
                Column(Modifier.fillMaxSize()) {
                    PiliTopBar(route.title.ifEmpty { "直播间" })
                    ErrorState(vm.infoError!!, onRetry = vm::refresh)
                }
                return@ExpressivePageBackground
            }
            when {
                fullscreen -> player(Modifier.fillMaxSize())
                wc == WidthClass.Expanded -> Row(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.systemBars)
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        CompositionLocalProvider(LocalPlayerPictureShape provides YoinContainerShapes.Card) {
                            player(Modifier.fillMaxWidth().then(heroSlot))
                        }
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            AnchorBlock(vm, route, Modifier.padding(top = 8.dp))
                            RoomInfoPanel(vm.info)
                        }
                    }
                    Column(
                        Modifier
                            .width(380.dp)
                            .fillMaxHeight()
                            .clip(YoinContainerShapes.Panel)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        PinnedSuperChatSection(vm)
                        ChatList(vm, Modifier.weight(1f))
                        InputBar(vm, Modifier.windowInsetsPadding(WindowInsets.ime))
                    }
                }
                else -> Column(Modifier.fillMaxSize()) {
                    val tint = MaterialTheme.colorScheme.primary
                    val barBrush = remember(tint) {
                        Brush.verticalGradient(listOf(lerp(Color.Black, tint, 0.32f), Color.Black))
                    }
                    Spacer(Modifier.fillMaxWidth().background(barBrush).windowInsetsTopHeight(WindowInsets.statusBars))
                    player(Modifier.fillMaxWidth().then(heroSlot))
                    AnchorBlock(vm, route)
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .clip(YoinContainerShapes.Panel)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                    ) {
                        PinnedSuperChatSection(vm)
                        ChatList(vm, Modifier.weight(1f).fillMaxWidth())
                    }
                    InputBar(vm, Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)))
                }
            }
        }
    }
}

// ── Anchor ─────────────────────────────────────────────────────────────────

@Composable
private fun AnchorBlock(vm: LiveRoomViewModel, route: Route.LiveRoom, modifier: Modifier = Modifier) {
    val nav = LocalNavigator.current
    val info = vm.info
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val haptic = LocalHapticFeedback.current
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            info?.title?.ifEmpty { null } ?: route.title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(info?.anchorFace, 44.dp) {
                info?.let { nav.push(Route.Member(it.uid, it.anchorFace, it.anchorName)) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    info?.anchorName.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val watched = info?.watchedText.orEmpty()
                    // 名声模式: the user's own room counts as their own.
                    val self = FameMode.isSelf(info?.uid)
                    if (watched.isNotEmpty()) Stat(YoinSymbols.Views, watched, self = self)
                    if ((info?.attention ?: 0) > 0) Stat(YoinSymbols.PersonFilled, Fmt.count(info!!.attention), self = self)
                    val area = info?.areaName.orEmpty()
                    if (area.isNotEmpty()) Tag(area)
                }
            }
            if (info != null && info.uid > 0 && info.uid != BiliClient.mid) {
                Spacer(Modifier.width(8.dp))
                ToggleButton(
                    checked = vm.following,
                    enabled = !vm.followBusy,
                    onCheckedChange = {
                        if (!BiliClient.isLoggedIn) {
                            nav.push(Route.Login)
                            return@ToggleButton
                        }
                        haptic.performHapticFeedback(if (vm.following) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                        scope.launch { vm.toggleFollow()?.let(toast) }
                    },
                ) {
                    Icon(
                        if (vm.following) YoinSymbols.PersonCheck else YoinSymbols.PersonAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(if (vm.following) (if (vm.mutual) "互相关注" else "已关注") else "关注")
                }
            }
        }
    }
}

/** 简介, 分区, 标签 and 公告 — fills the Expanded left column under the anchor. */
@Composable
private fun RoomInfoPanel(info: LiveRoomInfo?) {
    if (info == null) return
    val areas = listOf(info.parentAreaName, info.areaName).filter { it.isNotEmpty() }.distinct()
    val hasAny = info.description.isNotEmpty() || info.news.isNotEmpty() || areas.isNotEmpty() || info.tags.isNotEmpty()
    AnimatedVisibility(
        visible = hasAny,
        enter = fadeIn(YoinMotion.defaultEffectsSpec()) + expandVertically(YoinMotion.defaultSpatialSpec()),
        exit = fadeOut(YoinMotion.defaultEffectsSpec()) + shrinkVertically(YoinMotion.defaultSpatialSpec()),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
                .clip(YoinContainerShapes.Card)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (info.description.isNotEmpty()) {
                InfoSection("简介") {
                    Text(info.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (info.news.isNotEmpty()) {
                InfoSection("公告") {
                    Text(info.news, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (areas.isNotEmpty()) {
                InfoSection("分区") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        areas.forEach { InfoChip(it, primary = true) }
                    }
                }
            }
            if (info.tags.isNotEmpty()) {
                InfoSection("标签") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        info.tags.forEach { InfoChip(it, primary = false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoSection(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

@Composable
private fun InfoChip(text: String, primary: Boolean) {
    val cs = MaterialTheme.colorScheme
    Text(
        text,
        modifier = Modifier
            .clip(ContinuousRoundedCornerShape(10.dp))
            .background(if (primary) cs.secondaryContainer else cs.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        style = MaterialTheme.typography.labelLarge.centered(),
        color = if (primary) cs.onSecondaryContainer else cs.onSurfaceVariant,
    )
}

// ── Chat ───────────────────────────────────────────────────────────────────

@Composable
private fun ChatList(vm: LiveRoomViewModel, modifier: Modifier = Modifier) {
    val listState = rememberLazyListState()
    var stick by remember { mutableStateOf(true) }
    var seenCount by remember { mutableIntStateOf(0) }
    val count = vm.messages.size

    // Only the user's own drag (and its fling) decides whether we follow new messages;
    // our own auto-scroll ending short of the bottom must not unstick the list.
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var userScrolled by remember { mutableStateOf(false) }
    LaunchedEffect(dragged) { if (dragged) userScrolled = true }
    LaunchedEffect(listState.isScrollInProgress, dragged) {
        if (!listState.isScrollInProgress && !dragged && userScrolled) {
            userScrolled = false
            stick = !listState.canScrollForward
            if (stick) seenCount = vm.messages.size
        }
    }
    // Quiet rooms glide to the newest row; when batches arrive faster than the glide
    // (busy rooms) the list snaps instead of living in an endless restarted scroll
    // animation; the new rows still fade in.
    val lastFollowAt = remember { longArrayOf(0L) }
    LaunchedEffect(count, stick) {
        if (stick && count > 0) {
            val now = android.os.SystemClock.uptimeMillis()
            val busy = now - lastFollowAt[0] < 800
            lastFollowAt[0] = now
            if (busy) listState.scrollToItem(count - 1) else listState.animateScrollToItem(count - 1)
            seenCount = count
        }
    }
    val rowFade = YoinMotion.defaultEffectsSpec<Float>()

    Box(modifier) {
        if (count == 0) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(YoinSymbols.Danmaku, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.outline)
                Text("暂无弹幕", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(vm.messages, key = { it.key }) { chat ->
                // No placement animation: trimming the buffer's head must not move every visible row.
                LiveChatItem(chat, vm.roomEmotes, Modifier.animateItem(fadeInSpec = rowFade, placementSpec = null, fadeOutSpec = null))
            }
        }
        // Join / follow tip: over the oldest rows, never over the newest.
        AnimatedVisibility(
            visible = vm.tipVisible,
            enter = fadeIn(YoinMotion.defaultEffectsSpec()) + slideInVertically(YoinMotion.defaultSpatialSpec()) { -it },
            exit = fadeOut(YoinMotion.defaultEffectsSpec()) + slideOutVertically(YoinMotion.defaultSpatialSpec()) { -it },
            modifier = Modifier.align(Alignment.TopCenter).padding(10.dp),
        ) {
            Text(
                vm.tip,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.inverseSurface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val unseen = count - seenCount
        AnimatedVisibility(
            visible = !stick && unseen > 0,
            enter = fadeIn(YoinMotion.defaultEffectsSpec()) + scaleIn(YoinMotion.defaultSpatialSpec()),
            exit = fadeOut(YoinMotion.defaultEffectsSpec()) + scaleOut(YoinMotion.defaultSpatialSpec()),
            modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp),
        ) {
            val scope = rememberCoroutineScope()
            FilledTonalButton(
                onClick = {
                    stick = true
                    scope.launch { listState.animateScrollToItem((vm.messages.size - 1).coerceAtLeast(0)) }
                },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Icon(YoinSymbols.ChevronDown, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("新消息 ${unseen.coerceAtMost(99)}")
            }
        }
    }
}

// ── Input ──────────────────────────────────────────────────────────────────

@Composable
private fun InputBar(vm: LiveRoomViewModel, modifier: Modifier = Modifier) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val toast = rememberToast()
    val haptic = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    var text by rememberSaveable { mutableStateOf("") }

    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        if (!BiliClient.isLoggedIn) {
            FilledTonalButton(onClick = { nav.push(Route.Login) }, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text("登录")
            }
            return@Box
        }
        val send: () -> Unit = {
            val msg = text.trim()
            if (msg.isNotEmpty() && !vm.sending) {
                scope.launch {
                    val err = vm.send(msg)
                    if (err == null) {
                        haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                        text = ""
                        keyboard?.hide()
                    } else {
                        toast(err)
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(
                value = text,
                onValueChange = { text = it.take(40) },
                modifier = Modifier.weight(1f),
                placeholder = { Text("发个弹幕") },
                singleLine = true,
                shape = CircleShape,
                textStyle = MaterialTheme.typography.bodyLarge,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
            )
            FilledIconButton(
                onClick = send,
                enabled = text.isNotBlank() && !vm.sending,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.size(52.dp),
            ) {
                Icon(YoinSymbols.Send, contentDescription = "发送")
            }
        }
    }
}
