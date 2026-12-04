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

        // 100dp past deadzone (105dp total) on long video -> 100 * 220ms = 22_000ms.
        assertEquals(22_000L, computeSeekDeltaMs(105f * density, widthPx, density, longDuration))
        assertEquals(-22_000L, computeSeekDeltaMs(-105f * density, widthPx, density, longDuration))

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

    @Test
    fun magneticSeekStaysLockedOnAdvancingLiveUntilBreakaway() {
        val density = 3f
        val widthPx = 1200 // 400dp
        val duration = 600_000L
        val msPerPx = seekSensitivityMsPerPx(widthPx, density, duration)
        val capturePx = SeekCaptureDp * density // 18px
        val breakawayPx = SeekBreakawayDp * density // 30px

        var snapped = true
        var wellPx = 0f
        var freeTargetMs = 100_000L

        // Drag +24px (< 30px breakaway) while live playback advances from 100s to 101s:
        // must stay locked on latest liveMs.
        val s1 = stepMagneticSeek(snapped, wellPx, freeTargetMs, dragX = 24f, liveMs = 101_000L, duration, msPerPx, capturePx, breakawayPx)
        assertTrue(s1.snapped)
        assertEquals(0, s1.transition)
        assertEquals(24f, s1.wellPx, 1e-4f)
        assertEquals(101_000L, s1.freeTargetMs)

        // Push another +8px (total 32px > 30px breakaway): pops out with transition == 1.
        snapped = s1.snapped
        wellPx = s1.wellPx
        freeTargetMs = s1.freeTargetMs
        val s2 = stepMagneticSeek(snapped, wellPx, freeTargetMs, dragX = 8f, liveMs = 101_200L, duration, msPerPx, capturePx, breakawayPx)
        assertFalse(s2.snapped)
        assertEquals(1, s2.transition)
        assertEquals(0f, s2.wellPx, 1e-4f)
        assertTrue(s2.freeTargetMs > 101_200L)
    }

    @Test
    fun magneticSeekCapturesWhenApproachingOrCrossingMovingLiveAndGuardsEndpoints() {
        val density = 3f
        val widthPx = 1200
        val duration = 600_000L
        val msPerPx = seekSensitivityMsPerPx(widthPx, density, duration) // 110 / 3
        val capturePx = SeekCaptureDp * density // 18px
        val breakawayPx = SeekBreakawayDp * density // 30px

        // 1. Detached at +25px ahead of live: dragging left into ±18px captures onto live.
        val captured = stepMagneticSeek(
            snapped = false,
            wellPx = 0f,
            freeTargetMs = 100_000L + (25f * msPerPx).toLong(),
            dragX = -15f,
            liveMs = 100_000L,
            durationMs = duration,
            msPerPx = msPerPx,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertTrue(captured.snapped)
        assertEquals(-1, captured.transition)
        assertEquals(100_000L, captured.freeTargetMs)

        // 2. Single fast step crossing right past moving live captures onto live.
        val crossed = stepMagneticSeek(
            snapped = false,
            wellPx = 0f,
            freeTargetMs = 100_000L + (40f * msPerPx).toLong(),
            dragX = -90f,
            liveMs = 100_500L,
            durationMs = duration,
            msPerPx = msPerPx,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertTrue(crossed.snapped)
        assertEquals(-1, crossed.transition)
        assertEquals(100_500L, crossed.freeTargetMs)

        // 3. Endpoint guard near 0:00 (liveMs = 100ms, already detached on the left edge 0ms or 50ms, pushing further left):
        // must NOT capture back to live when clamped at 0L!
        val edgePush = stepMagneticSeek(
            snapped = false,
            wellPx = 0f,
            freeTargetMs = 0L,
            dragX = -10f,
            liveMs = 100L,
            durationMs = duration,
            msPerPx = msPerPx,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertFalse(edgePush.snapped)
        assertEquals(0, edgePush.transition)
        assertEquals(0L, edgePush.freeTargetMs)
    }

    @Test
    fun trackMagneticScrubSnapsAndBreaksAwayWithHysteresis() {
        val w = 1000f
        val capturePx = 18f
        val breakawayPx = 30f
        val live = 0.4f // 400px

        // Within ±30px while snapped: stays snapped with wellTension
        val hold = stepTrackMagneticScrub(
            snapped = true,
            prevRawFraction = 0.40f,
            rawFraction = 0.42f, // +20px
            liveFraction = live,
            widthPx = w,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertTrue(hold.snapped)
        assertEquals(live, hold.fraction, 1e-6f)
        assertEquals(20f / 30f, hold.wellFraction, 1e-4f)

        // Pull past +30px: pops out
        val pop = stepTrackMagneticScrub(
            snapped = true,
            prevRawFraction = 0.42f,
            rawFraction = 0.435f, // +35px
            liveFraction = live,
            widthPx = w,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertFalse(pop.snapped)
        assertEquals(1, pop.transition)
        assertEquals(0.435f, pop.fraction, 1e-6f)

        // Approach back into +12px: captures onto live
        val cap = stepTrackMagneticScrub(
            snapped = false,
            prevRawFraction = 0.435f,
            rawFraction = 0.412f, // +12px <= 18px
            liveFraction = live,
            widthPx = w,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertTrue(cap.snapped)
        assertEquals(-1, cap.transition)
        assertEquals(live, cap.fraction, 1e-6f)
    }

    @Test
    fun dualSeekGeometrySplitsForwardRewindAndTucksOverlappingLiveStem() {
        // Forward seek: live 0.25 -> target 0.65 on 1000px track
        val fwd = computeDualSeekGeometry(
            widthPx = 1000f,
            liveFrac = 0.25f,
            targetFrac = 0.65f,
            handleHalfPx = 6f,
            handleGapPx = 9f,
            liveStemHalfPx = 3.75f,
            liveGapPx = 6f,
            tuckPaddingPx = 6f,
        )
        assertFalse(fwd.isRewind)
        assertTrue(fwd.showLiveStem)
        assertEquals(250f - 3.75f - 6f, fwd.solidEndX, 1e-3f)
        assertEquals(250f + 3.75f + 6f, fwd.bridgeStartX, 1e-3f)
        assertEquals(650f - 6f - 9f, fwd.bridgeEndX, 1e-3f)

        // Rewind seek: live 0.65 -> target 0.25 on 1000px track
        val rew = computeDualSeekGeometry(
            widthPx = 1000f,
            liveFrac = 0.65f,
            targetFrac = 0.25f,
            handleHalfPx = 6f,
            handleGapPx = 9f,
            liveStemHalfPx = 3.75f,
            liveGapPx = 6f,
            tuckPaddingPx = 6f,
        )
        assertTrue(rew.isRewind)
        assertTrue(rew.showLiveStem)
        assertEquals(250f - 6f - 9f, rew.solidEndX, 1e-3f)
        assertEquals(250f + 6f + 9f, rew.bridgeStartX, 1e-3f)
        assertEquals(650f - 3.75f - 6f, rew.bridgeEndX, 1e-3f)

        // Overlap/snapped within cutout radius: live stem tucks away
        val tucked = computeDualSeekGeometry(
            widthPx = 1000f,
            liveFrac = 0.50f,
            targetFrac = 0.505f,
            handleHalfPx = 6f,
            handleGapPx = 9f,
            liveStemHalfPx = 3.75f,
            liveGapPx = 6f,
            tuckPaddingPx = 6f,
        )
        assertFalse(tucked.showLiveStem)
    }

    @Test
    fun formatSeekDeltaFormatsCurrentSecondsAndMinutes() {
        assertEquals("当前进度", formatSeekDelta(0L))
        assertEquals("+1 秒", formatSeekDelta(200L))
        assertEquals("+12 秒", formatSeekDelta(12_100L))
        assertEquals("-8 秒", formatSeekDelta(-8_200L))
        assertEquals("+1:25", formatSeekDelta(85_000L))
        assertEquals("-2:05", formatSeekDelta(-125_000L))
    }

    @Test
    fun magneticSeekCapturesWithinThreeSecondsOfLiveAndBreaksAwayCleanly() {
        val density = 3f
        val widthPx = 1200 // 400dp
        val duration = 460_000L // 7:40
        val msPerPx = seekSensitivityMsPerPx(widthPx, density, duration) // 220 / 3
        val capturePx = seekCapturePx(duration, msPerPx, density)
        val breakawayPx = seekBreakawayPx(capturePx, density)

        // Capture radius maps to exact ±3s on standard videos; breakaway adds +4dp (~0.88s) hysteresis.
        assertEquals(3_000f, capturePx * msPerPx, 20f)
        assertTrue(breakawayPx * msPerPx > 3_500f)

        // Dragging back from +5s down to +2.9s (within ±3s of live): snaps immediately & syncs target to liveMs.
        val snappedIn = stepMagneticSeek(
            snapped = false,
            wellPx = 0f,
            freeTargetMs = 105_000L,
            dragX = -2_100f / msPerPx,
            liveMs = 100_000L,
            durationMs = duration,
            msPerPx = msPerPx,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertTrue(snappedIn.snapped)
        assertEquals(-1, snappedIn.transition)
        assertEquals(100_000L, snappedIn.freeTargetMs)

        // Pulling +3.2s from snapped state stays locked on advancing live (<= breakaway).
        val stayLocked = stepMagneticSeek(
            snapped = true,
            wellPx = 0f,
            freeTargetMs = 100_000L,
            dragX = 3_200f / msPerPx,
            liveMs = 100_400L,
            durationMs = duration,
            msPerPx = msPerPx,
            capturePx = capturePx,
            breakawayPx = breakawayPx,
        )
        assertTrue(stayLocked.snapped)
        assertEquals(100_400L, stayLocked.freeTargetMs)

        // Short 15s clip caps capture at 18dp so it stays nimble.
        val shortMsPerPx = seekSensitivityMsPerPx(widthPx, density, 15_000L)
        val shortCapturePx = seekCapturePx(15_000L, shortMsPerPx, density)
        assertTrue(shortCapturePx <= SeekMaxCaptureDp * density + 0.01f)
    }
}
