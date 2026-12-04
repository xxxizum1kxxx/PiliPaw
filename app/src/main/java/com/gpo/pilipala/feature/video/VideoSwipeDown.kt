package com.gpo.pilipala.feature.video

import androidx.compose.runtime.Composable
import com.gpo.pilipala.feature.player.PiliPlayerController
import com.gpo.pilipala.feature.player.PictureSwipeDown
import com.gpo.pilipala.feature.player.rememberSurfaceSwipeDown
import com.gpo.pilipala.feature.sources.BiliKeeper
import com.gpo.pilipala.feature.sources.DockFlightEffect
import com.gpo.pilipala.feature.sources.PlayerHost
import com.gpo.pilipala.feature.sources.PlayerSlot

/**
 * The video page's swipe down on its picture: the page closes under the finger as a back gesture
 * does (it scales down over the page beneath), and on release goes or settles. With 继续播放
 * keeping the video, every back of the page flies the picture's last frame into the mini bar's
 * tile, where the bar takes over; otherwise it flies home to its card.
 */
@Composable
internal fun rememberVideoSwipeDown(): PictureSwipeDown? {
    // Any back of this page (gesture, button, the picture's swipe) whose video 继续播放 keeps: the
    // picture's last frame flies into the bar's tile, where the bar takes over in place.
    DockFlightEffect {
        val c = (PlayerHost.front as? PlayerSlot.Bili)?.player as? PiliPlayerController
        c != null && BiliKeeper.wouldKeep(c)
    }
    return rememberSurfaceSwipeDown()
}
