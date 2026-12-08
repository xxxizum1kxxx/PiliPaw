package com.gpo.pilipala.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemBarsGuardTest {
    @Test fun gestureNavigationCoversMandatorySystemGestureHeight() {
        // Stock Pixel gesture nav: visual handle bar 24dp (72px @ 3x), mandatory gesture / Circle to Search 32dp (96px).
        assertEquals(
            96,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 72,
                mandatoryGestureBottomPx = 96,
                tappableLeftPx = 0,
                tappableBottomPx = 0,
                tappableRightPx = 0,
            ),
        )
    }

    @Test fun thinPillAndHiddenGestureHintStillGuardMandatoryZone() {
        // OEM thin pill (15dp = 45px) or hidden gesture hint (0px) with mandatory gesture zone active (32dp = 96px).
        assertEquals(
            96,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 45,
                mandatoryGestureBottomPx = 96,
                tappableLeftPx = 0,
                tappableBottomPx = 0,
                tappableRightPx = 0,
            ),
        )
        assertEquals(
            96,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 0,
                mandatoryGestureBottomPx = 96,
                tappableLeftPx = 0,
                tappableBottomPx = 0,
                tappableRightPx = 0,
            ),
        )
    }

    @Test fun splitScreenTopPaneHasZeroBottomGuard() {
        // Window does not touch the bottom display edge: both navBottom and mandatoryGestureBottom are 0.
        assertEquals(
            0,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 0,
                mandatoryGestureBottomPx = 0,
                tappableLeftPx = 0,
                tappableBottomPx = 0,
                tappableRightPx = 0,
            ),
        )
    }

    @Test fun threeButtonBottomAndExpandedTaskbarUseNavHeight() {
        // 3-button bottom bar (48dp = 144px) or expanded tablet taskbar (80dp = 160px @ 2x).
        assertEquals(
            144,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 144,
                mandatoryGestureBottomPx = 144,
                tappableLeftPx = 0,
                tappableBottomPx = 144,
                tappableRightPx = 0,
            ),
        )
        assertEquals(
            160,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 160,
                mandatoryGestureBottomPx = 160,
                tappableLeftPx = 0,
                tappableBottomPx = 160,
                tappableRightPx = 0,
            ),
        )
    }

    @Test fun threeButtonPhoneLandscapeSideBarHasZeroBottomGuard() {
        // 3-button nav docked to right or left edge in landscape.
        assertEquals(
            0,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 0,
                mandatoryGestureBottomPx = 0,
                tappableLeftPx = 0,
                tappableBottomPx = 0,
                tappableRightPx = 144,
            ),
        )
        assertEquals(
            0,
            bottomGestureGuardHeightPx(
                systemBarsVisible = true,
                navBottomPx = 0,
                mandatoryGestureBottomPx = 0,
                tappableLeftPx = 144,
                tappableBottomPx = 0,
                tappableRightPx = 0,
            ),
        )
    }

    @Test fun immersiveFullscreenDisablesBottomGuard() {
        // Video player fullscreen hides system bars, even while Android still reports mandatorySystemGestures.
        assertEquals(
            0,
            bottomGestureGuardHeightPx(
                systemBarsVisible = false,
                navBottomPx = 0,
                mandatoryGestureBottomPx = 96,
                tappableLeftPx = 0,
                tappableBottomPx = 0,
                tappableRightPx = 0,
            ),
        )
    }
}
