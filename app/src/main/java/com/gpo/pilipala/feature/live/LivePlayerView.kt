package com.gpo.pilipala.feature.live

import com.gpo.pilipala.feature.player.KeepScreenOnEffect
import com.gpo.pilipala.feature.player.LevelHudState
import com.gpo.pilipala.feature.player.PictureFit
import com.gpo.pilipala.feature.player.PictureZoom
import com.gpo.pilipala.feature.player.PlayerLevelHud
import com.gpo.pilipala.feature.player.PlayerLockButton
import com.gpo.pilipala.feature.player.SwipeEnterEdgeScrim
import com.gpo.pilipala.feature.player.SwipeEnterFullscreenEffect
import com.gpo.pilipala.feature.player.SwipeEnterState
import com.gpo.pilipala.feature.player.detectPicturePinch
import com.gpo.pilipala.feature.player.pinchRest
import com.gpo.pilipala.feature.player.playerSurfaceGestures
import com.gpo.pilipala.feature.player.swipeEnterProgressiveBlur
import com.gpo.pilipala.feature.player.swipeEnterVideoScale
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.ui.compose.ContentFrame
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import com.gpo.pilipala.feature.player.PipSignals
import com.gpo.pilipala.feature.player.rememberLandscapeTurn
import com.gpo.pilipala.feature.player.turnedContent
import com.gpo.pilipala.ui.components.NetImage
import com.gpo.pilipala.ui.theme.ContinuousRoundedCornerShape
import com.gpo.pilipala.ui.theme.YoinMotion
import com.gpo.yoin.symbols.YoinSymbols
import kotlinx.coroutines.delay

private val Scrim = Color.Black.copy(alpha = 0.55f)

/**
 * The live video with a light overlay: back + title on top; play/pause,
 * refresh, danmaku, quality and fullscreen at the bottom. Tap toggles the
 * chrome, which hides itself after a few seconds of playback.
 */
@Composable
internal fun LivePlayerView(
    vm: LiveRoomViewModel,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    pip: Boolean = false,
    onPip: (() -> Unit)? = null,
    /** Where the picture's frame sits in the window, asked for by the PiP hint at the moment of the tap. */
    pictureBounds: PictureBounds? = null,
    /** Fullscreen predictive back (LiveFullscreenBack.kt): fades the controls, learns whether the picture is turned. */
    back: LiveBackState? = null,
) {
    val info = vm.info
    // On its way into PiP (or there): only the clean picture, no chrome or danmaku.
    val pipClean = pip || PipSignals.entering
    val haptic = LocalHapticFeedback.current
    var chromeVisible by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var tapCount by remember { mutableStateOf(0) }
    var levelFeedback by remember { mutableStateOf<LevelHudState?>(null) }
    val live = info != null && info.liveStatus != 0 && vm.streamError != "未开播"
    val fadeInSpec = fadeIn(YoinMotion.defaultEffectsSpec())
    val fadeOutSpec = fadeOut(YoinMotion.defaultEffectsSpec())

    // A live stream is watched without touching the screen: keep it awake while it plays.
    KeepScreenOnEffect(vm.isPlaying && !vm.screenOffListen)
    LaunchedEffect(fullscreen) { if (!fullscreen) locked = false }
    LaunchedEffect(chromeVisible, locked, vm.isPlaying, tapCount) {
        if (chromeVisible && vm.isPlaying) {
            delay(if (locked) 1_800 else 4_000)
            chromeVisible = false
        }
    }

    // Large screens ignore (or letterbox) orientation requests, so a landscape stream in a
    // portrait window turns in software, like the video player: the picture springs from
    // the inline size into the whole window and follows the device's turn direction.
    val configuration = LocalConfiguration.current
    val activity = LocalActivity.current
    val phone = configuration.smallestScreenWidthDp < 600
    val windowPortrait = configuration.screenHeightDp > configuration.screenWidthDp
    val multiWindow = remember(configuration) { activity?.isInMultiWindowMode == true }
    val large = com.gpo.pilipala.feature.player.rememberLargeScreenFullscreen(
        activity = activity,
        want = fullscreen && !pip && !phone && !vm.isPortraitStream && !multiWindow,
    )
    val turned = large == com.gpo.pilipala.feature.player.LargeFullscreen.Turn && windowPortrait
    val turn = rememberLandscapeTurn(turned)
    val turnAngle = remember { Animatable(0f) }
    val turnTarget = if (turned) turn else 0f
    val turnSpec = YoinMotion.defaultSpatialSpec<Float>()
    LaunchedEffect(turnTarget) { turnAngle.animateTo(turnTarget, turnSpec) }
    val zoom = remember { PictureZoom() }
    val zoomScope = rememberCoroutineScope()
    val zoomSpec = YoinMotion.defaultSpatialSpec<Float>()
    val zoomAllowed = fullscreen && !pip && !pipClean && live
    LaunchedEffect(zoomAllowed) { if (!zoomAllowed) zoom.snapHome() }
    LaunchedEffect(back) {
        if (back != null) {
            snapshotFlow { back.busy }.collect { busy -> if (busy) zoom.springHome(zoomScope, zoomSpec) }
        }
    }
    val swipeEnter = remember { SwipeEnterState() }
    SwipeEnterFullscreenEffect(
        state = swipeEnter,
        enabled = !fullscreen && !pip && !pipClean,
    )
    val pinchAllowed by rememberUpdatedState(zoomAllowed && !locked && back?.busy != true)
    // A SurfaceView cannot be rotated or zoomed; the turned picture (and its spring back) draws through a TextureView.
    val turning by remember { derivedStateOf { turnAngle.value != 0f } }
    // Keep TextureView whenever not in PiP so inline swipe-up can zoom + apply AGSL edge blur immediately without recreating the view.
    val surfaceType = if (!pip || turned || turning || zoom.scale != 1f) SURFACE_TYPE_TEXTURE_VIEW else SURFACE_TYPE_SURFACE_VIEW
    val view = LocalView.current
    val windowSize = remember(view) { { IntSize(view.rootView.width, view.rootView.height) } }
    if (back != null) SideEffect { back.turned = turned || turning }
    // Window insets describe the unturned window; the turned frame has no bars to avoid.
    val chromeInsets = fullscreen && !turned
    // The PiP hint reads the frame when 小窗 is tapped, not on layout: the spring back from a
    // turn moves only the draw layer, so no layout pass reports the frame once it settles.
    val turnedNow by rememberUpdatedState(turned)
    val isTurned = remember { { turnedNow || turnAngle.value != 0f } }
    if (pictureBounds != null) {
        DisposableEffect(pictureBounds) { onDispose { pictureBounds.unbind(isTurned) } }
    }

    Box(modifier.background(Color.Black)) {
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (pictureBounds != null && !pip) {
                        Modifier.onGloballyPositioned { c -> pictureBounds.bind(c, isTurned) }
                    } else {
                        Modifier
                    },
                )
                .turnedContent(turned) { turnAngle.value },
        ) {
            Box(Modifier.fillMaxSize().clipToBounds().swipeEnterProgressiveBlur(swipeEnter)) {
                if (live) {
                    // The video view is rebuilt whenever its frame changes size (inline ⇄ fullscreen,
                    // window resize). On some devices a resized SurfaceView keeps its old size and the
                    // picture sits small in a corner of the fullscreen frame; a new view is laid out
                    // at the right size from its first frame. Costs at most a black frame at the switch
                    // (after a back gesture the let-go picture covers it: LiveBackState.bridge).
                    key(surfaceType, fullscreen, configuration.screenWidthDp, configuration.screenHeightDp) {
                        ContentFrame(
                            player = vm.player,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(
                                    if (surfaceType == SURFACE_TYPE_TEXTURE_VIEW) {
                                        Modifier.graphicsLayer {
                                            val s = zoom.scale * swipeEnter.currentScale
                                            scaleX = s
                                            scaleY = s
                                            translationX = zoom.offset.x
                                            translationY = zoom.offset.y
                                        }
                                    } else {
                                        Modifier
                                    },
                                ),
                            surfaceType = surfaceType,
                            contentScale = ContentScale.Fit,
                        )
                    }
                } else {
                    val cover = info?.cover?.ifEmpty { info.background }.orEmpty()
                    NetImage(
                        cover,
                        Modifier.fillMaxSize().swipeEnterVideoScale(swipeEnter),
                        shape = androidx.compose.ui.graphics.RectangleShape,
                        thumbWidth = 720.dp,
                    )
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
                }
            }
            SwipeEnterEdgeScrim(swipeEnter, Modifier.fillMaxSize())
            if (live) {
                LiveDanmakuLayer(
                    incoming = vm.incoming,
                    roomEmotes = vm.roomEmotes,
                    enabled = vm.danmakuOn && !pipClean,
                    big = fullscreen,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            if (!pip) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .pointerInput(zoom) {
                            detectPicturePinch(
                                zoom = zoom,
                                enabled = { pinchAllowed },
                                onStart = { chromeVisible = false },
                                onRelease = onRelease@{ box ->
                                    if (!pinchAllowed) {
                                        zoom.snapHome()
                                        return@onRelease
                                    }
                                    val aspect = runCatching { vm.player.videoSize }
                                        .getOrNull()
                                        ?.takeIf { it.width > 0 && it.height > 0 }
                                        ?.let { it.width * it.pixelWidthHeightRatio / it.height }
                                        ?: if (vm.isPortraitStream) 9f / 16f else 16f / 9f
                                    val (s, o) = pinchRest(zoom.scale, zoom.offset, box, aspect, PictureFit.Fit)
                                    if (s != zoom.scale) haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                    zoom.springTo(zoomScope, zoomSpec, s, o)
                                },
                            )
                        }
                        .playerSurfaceGestures(
                            locked = locked,
                            fullscreen = fullscreen,
                            turned = turned,
                            activity = activity,
                            onTap = {
                                chromeVisible = !chromeVisible
                                tapCount++
                            },
                            onTogglePlay = {
                                if (live) {
                                    haptic.performHapticFeedback(if (vm.isPlaying) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                                    vm.togglePlay()
                                    tapCount++
                                }
                            },
                            onLevelChange = { levelFeedback = it },
                            onSwipeEnterFullscreen = if (!fullscreen) {
                                {
                                    val releaseScale = swipeEnter.consumeReleaseScale()
                                    if (!windowPortrait || vm.isPortraitStream) {
                                        back?.beginEnter(windowSize(), releaseScale)
                                    }
                                    onToggleFullscreen()
                                }
                            } else {
                                null
                            },
                            onSwipeExitFullscreen = if (fullscreen) onToggleFullscreen else null,
                            startExitRide = back?.let { b -> { ch -> b.startSwipe?.invoke(ch) == true } },
                            startEnterRide = { ch -> swipeEnter.startSwipe?.invoke(ch) == true },
                        ),
                )
            }

            // Center: buffering / offline / error.
            AnimatedContent(
                targetState = when {
                    vm.loadingInfo -> CenterState.Loading
                    info != null && (info.liveStatus == 0 || vm.streamError == "未开播") -> CenterState.Offline
                    vm.streamError != null -> CenterState.Error
                    vm.loadingStream || vm.isBuffering -> CenterState.Loading
                    else -> CenterState.None
                },
                transitionSpec = { fadeInSpec togetherWith fadeOutSpec },
                modifier = Modifier.align(Alignment.Center),
                label = "center",
            ) { state ->
                when (state) {
                    CenterState.Loading -> LoadingIndicator(color = Color.White)
                    CenterState.Offline -> CenterPill("未开播")
                    CenterState.Error -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CenterPill(vm.streamError ?: "播放失败")
                        TextButton(onClick = { vm.loadStream() }) { Text("重试", color = Color.White) }
                    }
                    CenterState.None -> Spacer(Modifier.size(1.dp))
                }
            }

            AnimatedVisibility(
                visible = chromeVisible && !locked && !pipClean,
                enter = fadeIn(YoinMotion.defaultEffectsSpec()),
                // Into PiP the chrome leaves at once, so the flight carries only the picture.
                exit = if (pipClean) ExitTransition.None else fadeOut(YoinMotion.defaultEffectsSpec()),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val backAlpha = if (fullscreen && back != null) back.chromeAlpha() else 1f
                            alpha = backAlpha * swipeEnter.chromeAlpha()
                        },
                ) {
                    // Top bar
                    Row(
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .background(Brush.verticalGradient(listOf(Scrim, Color.Transparent)))
                            .then(if (chromeInsets) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OverlayIcon(YoinSymbols.Back, "返回", onBack)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            info?.title.orEmpty(),
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ScreenOffToggle(vm)
                    }
                    // Bottom bar
                    if (live) {
                        Row(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Scrim)))
                                .then(if (chromeInsets) Modifier.windowInsetsPadding(WindowInsets.safeDrawing) else Modifier)
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            OverlayIcon(
                                if (vm.isPlaying) YoinSymbols.PauseFilled else YoinSymbols.PlayFilled,
                                if (vm.isPlaying) "暂停" else "播放",
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                vm.togglePlay()
                                tapCount++
                            }
                            OverlayIcon(YoinSymbols.Refresh, "刷新") {
                                vm.loadStream()
                                tapCount++
                            }
                            Spacer(Modifier.weight(1f))
                            OverlayIcon(
                                if (vm.danmakuOn) YoinSymbols.Danmaku else YoinSymbols.DanmakuOff,
                                "弹幕",
                            ) {
                                vm.danmakuOn = !vm.danmakuOn
                                haptic.performHapticFeedback(
                                    if (vm.danmakuOn) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
                                )
                                tapCount++
                            }
                            QualityButton(vm) { tapCount++ }
                            if (onPip != null) OverlayIcon(YoinSymbols.Pip, "小窗", onPip)
                            OverlayIcon(
                                if (fullscreen) YoinSymbols.FullscreenExit else YoinSymbols.Fullscreen,
                                if (fullscreen) "退出全屏" else "全屏",
                                onToggleFullscreen,
                            )
                        }
                    }
                }
            }

            if (fullscreen && !pipClean) {
                PlayerLockButton(
                    locked = locked,
                    visible = chromeVisible,
                    turned = turned,
                    onToggle = {
                        locked = !locked
                        tapCount++
                    },
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }

            PlayerLevelHud(
                level = levelFeedback,
                visible = levelFeedback != null && !pipClean,
                insets = chromeInsets,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }
}

/**
 * Where the live picture's frame sits in the window, read at the moment 小窗 is tapped for
 * the PiP hint. Bound by whichever [LivePlayerView] (inline, side by side, fullscreen) is shown.
 */
internal class PictureBounds {
    private var coords: LayoutCoordinates? = null
    private var turned: () -> Boolean = NotTurned

    /** The frame in window coordinates; null while it is turned by hand (or springing back) or not laid out. */
    fun current(): Rect? = coords?.takeIf { it.isAttached && !turned() }?.boundsInWindow()

    internal fun bind(coords: LayoutCoordinates, turned: () -> Boolean) {
        this.coords = coords
        this.turned = turned
    }

    /** Only the view that bound it lets go (the next one may already have taken over). */
    internal fun unbind(turned: () -> Boolean) {
        if (this.turned === turned) {
            coords = null
            this.turned = NotTurned
        }
    }

    private companion object {
        val NotTurned: () -> Boolean = { false }
    }
}

private enum class CenterState { Loading, Offline, Error, None }

@Composable
private fun CenterPill(text: String) {
    Text(
        text,
        modifier = Modifier
            .clip(ContinuousRoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = 0.55f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = Color.White,
    )
}

/** 熄屏播放: let the screen sleep and keep the audio going; lit while on. */
@Composable
private fun ScreenOffToggle(vm: LiveRoomViewModel) {
    val toast = com.gpo.pilipala.ui.components.rememberToast()
    val on = vm.screenOffListen
    val block by androidx.compose.animation.animateColorAsState(
        if (on) Color.White.copy(alpha = 0.22f) else Color.Transparent,
        YoinMotion.defaultEffectsSpec(),
        label = "screenOffBlock",
    )
    IconButton(
        onClick = {
            vm.toggleScreenOffListen()
            toast(if (vm.screenOffListen) "熄屏播放" else "屏幕常亮")
        },
        shapes = IconButtonDefaults.shapes(),
        colors = IconButtonDefaults.iconButtonColors(containerColor = block, contentColor = Color.White),
    ) {
        Icon(YoinSymbols.DarkMode, contentDescription = if (on) "屏幕常亮" else "熄屏播放")
    }
}

@Composable
private fun OverlayIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        colors = IconButtonDefaults.iconButtonColors(contentColor = Color.White),
    ) {
        Icon(icon, contentDescription = desc)
    }
}

@Composable
private fun QualityButton(vm: LiveRoomViewModel, onInteract: () -> Unit) {
    if (vm.qualities.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    val current = vm.qualities.firstOrNull { it.qn == vm.currentQn }?.desc ?: LiveQnNames[vm.currentQn] ?: "画质"
    Box {
        TextButton(onClick = { open = true; onInteract() }) {
            Text(current, color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = ContinuousRoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            vm.qualities.forEach { q ->
                val selected = q.qn == vm.currentQn
                DropdownMenuItem(
                    text = {
                        Text(
                            q.desc,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    },
                    trailingIcon = if (selected) {
                        { Icon(YoinSymbols.Check, null, tint = MaterialTheme.colorScheme.primary) }
                    } else null,
                    onClick = {
                        open = false
                        vm.changeQn(q.qn)
                    },
                )
            }
        }
    }
}
