package com.gpo.pilipala.feature.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerGesturesTest {

    @Test
    fun perceptualGammaBrightnessIsBijectiveMonotonicAndGentleAtLowEnd() {
        val samples = listOf(0f, 0.05f, 0.1f, 0.2f, 0.25f, 0.5f, 0.8f, 1f)
        var prevLinear = -1f
        for (u in samples) {
            val linear = perceptualToLinear(u)
            assertTrue("Linear output should be monotonic at $u", linear > prevLinear)
            prevLinear = linear
            val roundTrip = linearToPerceptual(linear)
            assertEquals("Round-trip mismatch at $u", u, roundTrip, 1e-4f)
        }
        assertEquals(MinLinearBrightness, perceptualToLinear(0f), 1e-6f)
        assertEquals(1f, perceptualToLinear(1f), 1e-6f)
        // Low perceptual levels remain gentle in linear luminance (< 4%).
        assertTrue(perceptualToLinear(0.2f) < 0.04f)
    }

    @Test
    fun systemBrightnessIntNormalizesStandardAndHighPrecisionOemRanges() {
        assertEquals(0f, normalizeSystemBrightnessInt(0), 1e-5f)
        assertEquals(128f / 255f, normalizeSystemBrightnessInt(128), 1e-4f)
        assertEquals(1f, normalizeSystemBrightnessInt(255), 1e-5f)
        // OEM 2047 / 4095 scales without overflowing 1f.
        assertEquals(1200f / 2047f, normalizeSystemBrightnessInt(1200), 1e-4f)
        assertEquals(3000f / 4095f, normalizeSystemBrightnessInt(3000), 1e-4f)
        // Explicit framework maxSetting takes precedence.
        assertEquals(0.5f, normalizeSystemBrightnessInt(1024, maxSetting = 2048), 1e-4f)
        assertTrue(normalizeSystemBrightnessInt(4095) in 0f..1f)
    }

    @Test
    fun verticalLevelSpanClampsBetweenPhoneInlineAndTabletFullscreen() {
        val minSpan = 660f // ~220dp @ 3x
        val maxSpan = 960f // ~320dp @ 3x
        assertEquals(minSpan, verticalLevelSpanPx(heightPx = 540, minSpanPx = minSpan, maxSpanPx = maxSpan), 0.1f)
        assertEquals(800f, verticalLevelSpanPx(heightPx = 1000, minSpanPx = minSpan, maxSpanPx = maxSpan), 0.1f)
        assertEquals(maxSpan, verticalLevelSpanPx(heightPx = 2200, minSpanPx = minSpan, maxSpanPx = maxSpan), 0.1f)
    }

    @Test
    fun stepDraggedLevelComputesRubberBandAndZeroLagReversal() {
        // Pull down past 0%: level clamps to 0f, overscroll is positive (downward).
        val pastBottom = stepDraggedLevel(currentLevel = 0.05f, currentOverscrollPx = 0f, dragY = 150f, spanPx = 500f)
        assertEquals(0f, pastBottom.level, 1e-5f)
        assertTrue(pastBottom.overscrollPx > 0f)
        assertTrue(pastBottom.overscrollFraction in 0.01f..1f)

        // Reverse upward from bottom overscroll: immediately lifts off 0f without sticky dead travel.
        val reversedFromBottom = stepDraggedLevel(
            currentLevel = pastBottom.level,
            currentOverscrollPx = pastBottom.overscrollPx,
            dragY = -25f,
            spanPx = 500f,
        )
        assertEquals(0.05f, reversedFromBottom.level, 1e-4f)
        assertEquals(0f, reversedFromBottom.overscrollPx, 1e-5f)
        assertEquals(0f, reversedFromBottom.overscrollFraction, 1e-5f)

        // Push up past 100%: level clamps to 1f, overscroll is negative (upward).
        val pastTop = stepDraggedLevel(currentLevel = 0.95f, currentOverscrollPx = 0f, dragY = -150f, spanPx = 500f)
        assertEquals(1f, pastTop.level, 1e-5f)
        assertTrue(pastTop.overscrollPx < 0f)
        assertTrue(pastTop.overscrollFraction in -1f..-0.01f)

        // Reverse downward from top overscroll: immediately drops below 1f.
        val reversedFromTop = stepDraggedLevel(
            currentLevel = pastTop.level,
            currentOverscrollPx = pastTop.overscrollPx,
            dragY = 25f,
            spanPx = 500f,
        )
        assertEquals(0.95f, reversedFromTop.level, 1e-4f)
        assertEquals(0f, reversedFromTop.overscrollPx, 1e-5f)
    }

    @Test
    fun seekDeltaUsesOriginDeadzoneSmoothRampAndShortVideoAttenuation() {
        val density = 3f
        val widthPx = 1200 // 400dp
        val longDuration = 600_000L // 10 min

        // Within ±5dp deadzone -> 0ms.
        assertEquals(0L, computeSeekDeltaMs(12f, widthPx, density, longDuration))
        assertEquals(0L, computeSeekDeltaMs(-15f, widthPx, density, longDuration))

        // Continuous across deadzone: 5.1dp advances ~11ms, not 561ms.
        val justPast = computeSeekDeltaMs(5.1f * density, widthPx, density, longDuration)
        assertTrue("Expected smooth transition past deadzone, got $justPast", justPast in 1L..30L)

        // 100dp past deadzone (105dp total) on long video -> 100 * 110ms = 11_000ms.
        assertEquals(11_000L, computeSeekDeltaMs(105f * density, widthPx, density, longDuration))
        assertEquals(-11_000L, computeSeekDeltaMs(-105f * density, widthPx, density, longDuration))

        // Short video (30s) on 400dp width: (30_000 * 0.65) / 400 = 48.75 ms/dp (< 110).
        val shortDelta = computeSeekDeltaMs(105f * density, widthPx, density, durationMs = 30_000L)
        assertEquals(4875L, shortDelta)

        // Very short video (5s) floors at SeekMinMsPerDp (35 ms/dp).
        val ultraShortDelta = computeSeekDeltaMs(105f * density, widthPx, density, durationMs = 5_000L)
        assertEquals(3500L, ultraShortDelta)
    }

    @Test
    fun gestureEdgeAndAxisConeGuardAgainstDiagonalMistouches() {
        // Middle third diagonal-ish downward drag (dx = 40, dy = 45 -> ay/ax = 1.125 < 1.4) should NOT exit fullscreen,
        // instead stays in level control (or seek if horizontal dominates).
        val shallowMiddle = classifyDragAxis(
            dx = 40f,
            dy = 45f,
            startX = 500f,
            width = 1000,
            fullscreen = true,
            canSeek = true,
            canSwipeExit = true,
            canSwipeDownPage = false,
            canSwipeEnter = false,
        )
        assertEquals(DragAxis.Brightness, shallowMiddle)

        // Steep middle third downward drag (dx = 20, dy = 60 -> ay/ax = 3.0 > 1.4) exits fullscreen.
        val steepMiddle = classifyDragAxis(
            dx = 20f,
            dy = 60f,
            startX = 500f,
            width = 1000,
            fullscreen = true,
            canSeek = true,
            canSwipeExit = true,
            canSwipeDownPage = false,
            canSwipeEnter = false,
        )
        assertEquals(DragAxis.SwipeExitFullscreen, steepMiddle)

        // Right-half vertical drag adjusts volume.
        val rightVertical = classifyDragAxis(
            dx = 10f,
            dy = 60f,
            startX = 800f,
            width = 1000,
            fullscreen = true,
            canSeek = true,
            canSwipeExit = true,
            canSwipeDownPage = false,
            canSwipeEnter = false,
        )
        assertEquals(DragAxis.Volume, rightVertical)

        // Horizontal drag seeks when seekable; returns None when not seekable (live).
        assertEquals(
            DragAxis.Seek,
            classifyDragAxis(60f, 20f, 500f, 1000, fullscreen = true, canSeek = true, canSwipeExit = true, canSwipeDownPage = false, canSwipeEnter = false),
        )
        assertEquals(
            DragAxis.None,
            classifyDragAxis(60f, 20f, 500f, 1000, fullscreen = true, canSeek = false, canSwipeExit = true, canSwipeDownPage = false, canSwipeEnter = false),
        )

        // Side back edge in fullscreen is guarded; unturned vs turned swaps axes.
        assertTrue(isPlayerGestureEdge(15f, 300f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = false))
        assertFalse(isPlayerGestureEdge(500f, 15f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = false, turned = false))
        assertTrue(isPlayerGestureEdge(500f, 15f, 1000, 600, barEdgePx = 40f, sideEdgePx = 24f, fullscreen = true, turned = true))
    }

    @Test
    fun swipeEnterSpanClampsBetweenPhoneAndTabletHeights() {
        val minSpan = 396f // 132dp @ 3x
        val maxSpan = 588f // 196dp @ 3x
        assertEquals(minSpan, swipeEnterSpanPx(heightPx = 450, minSpanPx = minSpan, maxSpanPx = maxSpan), 0.1f)
        assertEquals(544f, swipeEnterSpanPx(heightPx = 800, minSpanPx = minSpan, maxSpanPx = maxSpan), 0.1f)
        assertEquals(maxSpan, swipeEnterSpanPx(heightPx = 1200, minSpanPx = minSpan, maxSpanPx = maxSpan), 0.1f)
    }

    @Test
    fun swipeEnterScaleMapsZoomAndClampsBounceFloor() {
        assertEquals(1f, swipeEnterScale(0f), 1e-6f)
        assertEquals(1.09f, swipeEnterScale(0.5f), 1e-5f)
        assertEquals(1f + MaxSwipeEnterZoom, swipeEnterScale(1f), 1e-5f)
        assertEquals(MinSwipeEnterScale, swipeEnterScale(-0.25f), 1e-6f)
    }

    @Test
    fun swipeEnterChromeAlphaFadesOutByOneThirdProgress() {
        assertEquals(1f, swipeEnterChromeAlpha(0f), 1e-6f)
        assertEquals(0.5f, swipeEnterChromeAlpha(1f / 6f), 1e-4f)
        assertEquals(0f, swipeEnterChromeAlpha(1f / 3f), 1e-4f)
        assertEquals(0f, swipeEnterChromeAlpha(1f), 1e-6f)
        assertEquals(1f, swipeEnterChromeAlpha(-0.2f), 1e-6f)
    }
}
