package com.gpo.pilipala.ui.theme

import android.view.Window
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.areNavigationBarsVisible
import androidx.compose.foundation.layout.areStatusBarsVisible
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.mandatorySystemGestures
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

/**
 * The one owner of the system bar icon colour. Pages never write the window appearance
 * themselves: they declare a wish ([LightBarIcons]) while they are composed, and
 * [ApplySystemBars] applies the newest wish, or the app's own light/dark when there is none.
 * The old "save the previous value, restore it on dispose" pattern broke whenever two pages
 * overlapped in a transition, or the launch handoff let go late: the last writer won.
 */
object SystemBars {
    internal class Wish(val status: Boolean, val navigation: Boolean)

    internal val wishes = mutableStateListOf<Wish>()

    /** The launch handoff paints over this bar and owns its colour until it lets go. */
    var heldStatus by mutableStateOf(false)
    var heldNavigation by mutableStateOf(false)
}

/**
 * Light (white) icons on the status and/or navigation bar while this is composed and
 * [enabled], for content that puts something dark behind the bar (a black player strip,
 * the picture itself). The newest composed wish wins.
 */
@Composable
fun LightBarIcons(enabled: Boolean = true, status: Boolean = true, navigation: Boolean = false) {
    DisposableEffect(enabled, status, navigation) {
        if (!enabled) return@DisposableEffect onDispose { }
        val wish = SystemBars.Wish(status, navigation)
        SystemBars.wishes.add(wish)
        onDispose { SystemBars.wishes.remove(wish) }
    }
}

/** Placed once at the root: keeps the window's bar icons in step with the wishes. */
@Composable
fun ApplySystemBars(window: Window, appDark: Boolean) {
    val dark by rememberUpdatedState(appDark)
    LaunchedEffect(window) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        snapshotFlow {
            val status = SystemBars.wishes.lastOrNull { it.status } != null || dark
            val navigation = SystemBars.wishes.lastOrNull { it.navigation } != null || dark
            listOf(status, navigation, SystemBars.heldStatus, SystemBars.heldNavigation)
        }.collect { (lightStatus, lightNav, holdStatus, holdNav) ->
            if (!holdStatus) controller.isAppearanceLightStatusBars = !lightStatus
            if (!holdNav) controller.isAppearanceLightNavigationBars = !lightNav
        }
    }
}

/**
 * Pure pixel height of the bottom navigation / mandatory-gesture hot zone (导航小白条).
 *
 * - Returns `0` while immersive fullscreen hides system bars, or when 3-button navigation sits on
 *   a horizontal edge (phone landscape).
 * - Returns [navBottomPx] for a tappable bottom 3-button bar or expanded tablet taskbar.
 * - For gesture navigation (including ROMs with a thin pill or hidden gesture hint), returns
 *   `maxOf(navBottomPx, mandatoryGestureBottomPx)` so both the visual handle and AOSP's
 *   `navigation_bar_gesture_height` (Swipe-up / Circle to Search LPNH region) are covered, while
 *   split-screen top panes / freeform windows (both `0`) naturally return `0`.
 */
internal fun bottomGestureGuardHeightPx(
    systemBarsVisible: Boolean,
    navBottomPx: Int,
    mandatoryGestureBottomPx: Int,
    tappableLeftPx: Int,
    tappableBottomPx: Int,
    tappableRightPx: Int,
): Int {
    if (!systemBarsVisible) return 0
    if (navBottomPx == 0 && (tappableLeftPx > 0 || tappableRightPx > 0)) return 0
    if (tappableBottomPx > 0) return navBottomPx.coerceAtLeast(0)
    return maxOf(navBottomPx, mandatoryGestureBottomPx, 0)
}

/**
 * Height of the active bottom navigation / mandatory-gesture bar (导航小白条 + Circle to Search
 * hot zone). Lists and bottom chrome clear this height so content can always scroll above it.
 */
@Composable
fun bottomGestureBarInset(): Dp {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val guardPx = bottomGestureGuardHeightPx(
        systemBarsVisible = WindowInsets.areNavigationBarsVisible || WindowInsets.areStatusBarsVisible,
        navBottomPx = WindowInsets.navigationBars.getBottom(density),
        mandatoryGestureBottomPx = WindowInsets.mandatorySystemGestures.getBottom(density),
        tappableLeftPx = WindowInsets.tappableElement.getLeft(density, layoutDirection),
        tappableBottomPx = WindowInsets.tappableElement.getBottom(density),
        tappableRightPx = WindowInsets.tappableElement.getRight(density, layoutDirection),
    )
    return with(density) { guardPx.toDp() }
}

/**
 * Transparent bottom touch shield aligned over the visible navigation handle / mandatory gesture
 * strip. Consumes touches whose initial down lands inside the strip so edge-to-edge scrolling
 * cards underneath never show press states or fire 400ms long-press menus before SystemUI's
 * Circle to Search (~450–500ms) or swipe-home gestures take over. Drags started above the strip
 * remain locked to their original scroll container and pass through untouched.
 */
@Composable
fun NavigationBarTouchGuard(modifier: Modifier = Modifier) {
    val guardHeight = bottomGestureBarInset()
    if (guardHeight <= 0.dp) return
    Box(
        modifier
            .fillMaxWidth()
            .height(guardHeight)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    }
                }
            },
    )
}
