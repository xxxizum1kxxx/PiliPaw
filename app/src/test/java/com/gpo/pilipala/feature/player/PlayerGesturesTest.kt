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

    private fun dragSnap(liveMs: Long = 100_000L) =
        SeekSnap(carry = true).apply { begin(liveMs, liveMs, captureMs = 2_000L, breakawayMs = 2_800L, durationMs = 600_000L) }

    @Test
    fun seekSnapFirstExcursionIsFreeEvenWithinTwoSeconds() {
        val snap = dragSnap()
        // Not armed yet: a +1.5 s nudge (inside the 2 s capture) stays a real seek target.
        assertEquals(SnapNone, snap.move(101_500L, liveMs = 100_000L))
        assertFalse(snap.snapped)
        assertFalse(snap.armed)
        // Easing back to +0.5 s inside the first excursion: still free.
        assertEquals(SnapNone, snap.move(100_500L, liveMs = 100_000L))
        assertFalse(snap.snapped)
        assertEquals(100_500L, snap.targetMs)
        // Reaching 2 s away arms it.
        snap.move(102_000L, liveMs = 100_000L)
        assertTrue(snap.armed)
        assertFalse(snap.snapped)
    }

    @Test
    fun seekSnapCatchesLiveUnderTwoSecondsOnTheWayBackAndLetsGoPastHysteresis() {
        val snap = dragSnap()
        snap.move(105_000L, liveMs = 100_000L)
        // Exactly 2 s back is not yet "under 2 s".
        assertEquals(SnapNone, snap.move(102_000L, liveMs = 100_000L))
        // +1.9 s: the playing position snaps onto the target, which stays where the finger put it.
        assertEquals(SnapCaught, snap.move(101_900L, liveMs = 100_000L))
        assertTrue(snap.snapped)
        assertEquals(1_900L, snap.offsetMs)
        assertEquals(101_900L, snap.targetAt(100_000L))
        // Finger travel up to the breakaway keeps it snapped.
        assertEquals(SnapNone, snap.move(102_700L, liveMs = 100_000L))
        assertTrue(snap.snapped)
        // Past it, it lets go and the target is a seek again.
        assertEquals(SnapReleased, snap.move(102_900L, liveMs = 100_000L))
        assertFalse(snap.snapped)
        assertEquals(102_900L, snap.targetMs)

        // A fast flick straight across the playing position snaps too.
        val flick = dragSnap()
        flick.move(104_000L, liveMs = 100_000L)
        assertEquals(SnapCaught, flick.move(97_500L, liveMs = 100_000L))
    }

    @Test
    fun seekSnapCatchesPlaybackRunningUpToAHeldTargetAndCarriesIt() {
        // Dragged to +5 s, then held still while the video plays on.
        val snap = dragSnap()
        snap.move(105_000L, liveMs = 100_000L)
        var live = 100_000L
        var caughtAt = -1L
        while (live < 106_000L) {
            live += 16L
            if (snap.tick(live) == SnapCaught) {
                caughtAt = live
                break
            }
        }
        // Caught as playback comes within 2 s, never reaching "+1 s then -1 s".
        assertTrue(caughtAt in 103_000L..103_100L)
        assertTrue(snap.snapped)
        // While snapped the target travels with playback: it can never fall behind into a rewind.
        repeat(400) { live += 16L; assertEquals(SnapNone, snap.tick(live)) }
        assertTrue(snap.snapped)
        assertEquals(live + snap.offsetMs, snap.targetAt(live))
        assertTrue(snap.targetAt(live) > live)
    }

    @Test
    fun seekSnapCatchesPlaybackPassingAnUnarmedNudge() {
        // A +1 s nudge held still: not armed, but playback running into it still snaps.
        val snap = dragSnap()
        snap.move(101_000L, liveMs = 100_000L)
        var live = 100_000L
        var step = SnapNone
        while (step == SnapNone && live < 102_000L) {
            live += 16L
            step = snap.tick(live)
        }
        assertEquals(SnapCaught, step)
        assertTrue(live in 101_000L..101_016L)
    }

    @Test
    fun barSnapKeepsTheTargetUnderTheFinger() {
        val bar = SeekSnap(carry = false).apply { begin(100_000L, 105_000L, 2_000L, 2_800L, 600_000L) }
        assertTrue(bar.armed)
        assertEquals(SnapCaught, bar.move(101_500L, liveMs = 100_000L))
        // Playback moves on while snapped: the target stays where the finger is.
        bar.tick(103_000L)
        assertEquals(101_500L, bar.targetAt(103_000L))
    }

    @Test
    fun seekSnapTickAfterEndNeverResurrectsPreview() {
        val snap = dragSnap()
        snap.move(105_000L, liveMs = 100_000L)
        assertFalse(snap.snapped)
        // Simulate release commit: end() runs before seekTo(105_000L).
        snap.end()
        assertFalse(snap.active)
        assertEquals(SnapNone, snap.tick(105_000L))
        assertFalse(snap.snapped)
    }

    @Test
    fun seekCaptureIsTwoSecondsOnNormalVideosAndShrinksOnShortClips() {
        val density = 3f
        val widthPx = 1200 // 400dp
        val msPerPx = seekSensitivityMsPerPx(widthPx, density, 460_000L) // 220 ms/dp
        val capture = seekCaptureMs(460_000L, msPerPx, density)
        assertEquals(2_000L, capture)
        assertTrue(seekBreakawayMs(capture, msPerPx, density) > capture)

        // A 15 s clip: a tenth of it (1.5 s), never more than 18dp of travel.
        val shortMsPerPx = seekSensitivityMsPerPx(widthPx, density, 15_000L)
        val shortCapture = seekCaptureMs(15_000L, shortMsPerPx, density)
        assertTrue(shortCapture <= 1_500L)
        assertTrue(shortCapture <= (SeekMaxCaptureDp * density * shortMsPerPx).toLong())

        // On the bar of a long video the snap is at least 3dp wide.
        val track = trackSeekCaptureMs(1_200_000L, 1000f, density)
        assertTrue(track >= (SeekTrackMinCaptureDp * density * 1_200_000L / 1000f).toLong())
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
}
