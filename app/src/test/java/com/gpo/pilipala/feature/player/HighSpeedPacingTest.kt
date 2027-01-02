package com.gpo.pilipala.feature.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HighSpeedPacingTest {
    @Test
    fun parsesDashDecimalAndFractionalFrameRates() {
        assertEquals(59.94f, parseStreamFrameRate("59.940"), 0.0001f)
        assertEquals(59.94006f, parseStreamFrameRate("60000/1001"), 0.0001f)
        assertEquals(29.97003f, parseStreamFrameRate(" 30000 / 1001 "), 0.0001f)
        assertEquals(1000f, parseStreamFrameRate("1000"), 0f)
    }

    @Test
    fun rejectsMissingInvalidAndOutOfRangeRates() {
        val invalid = listOf(
            "", " ", "fps", "1/", "/2", "30/1/2", "1/0", "0/0", "0", "-1",
            "30/-1", "-30/-1", "NaN", "Infinity", "1e40", "1001", "3001/3",
        )
        for (raw in invalid) {
            assertEquals(raw, -1f, parseStreamFrameRate(raw), 0f)
        }
    }

    @Test
    fun fragmentedMp4UsesDashRateThroughBoostAndRelease() {
        for (fps in listOf(30f, parseStreamFrameRate("60000/1001"), 60f)) {
            for (speed in listOf(1f, 2f, 3f, 4f, 1f)) {
                assertEquals(fps * speed, resolveVideoOperatingRate(speed, -1f, -1f, fps), 0f)
            }
        }
    }

    @Test
    fun prefersAdaptiveMaximumThenFormatThenDashThenFallback() {
        assertEquals(240f, resolveVideoOperatingRate(4f, 30f, 60f, 24f), 0f)
        assertEquals(120f, resolveVideoOperatingRate(4f, 30f, -1f, 24f), 0f)
        assertEquals(96f, resolveVideoOperatingRate(4f, 0f, -1f, 24f), 0f)
        assertEquals(180f, resolveVideoOperatingRate(3f, -1f, -1f, -1f), 0f)
        assertEquals(60f, resolveVideoOperatingRate(1f, Float.NaN, Float.POSITIVE_INFINITY, 0f), 0f)
        assertEquals(6f, resolveVideoOperatingRate(0f, -1f, -1f, -1f), 0f)
    }

    @Test
    fun releasesDueAndLateFramesAndBoundsEarlyWakeups() {
        for (earlyUs in listOf(-50_000L, 0L, 1L, 4_999L, 5_000L)) {
            assertEquals(0L, computeTextureHoldWakeupUs(earlyUs))
        }
        assertEquals(1_000L, computeTextureHoldWakeupUs(5_001L))
        assertEquals(3_833L, computeTextureHoldWakeupUs(8_333L))
        assertEquals(10_000L, computeTextureHoldWakeupUs(15_000L))
        assertEquals(10_000L, computeTextureHoldWakeupUs(Long.MAX_VALUE))
        assertEquals(0L, computeTextureHoldWakeupUs(7_000L, windowUs = 7_000L))
    }

    @Test
    fun dynamicSchedulingCapsFastPlaybackWithoutDelayingEarlierWakeups() {
        assertEquals(10_000L, textureProgressDelayUs(10_000L, C.TIME_UNSET, 1f, 30f))
        assertEquals(6_000L, textureProgressDelayUs(10_000L, 6_000L, 1f, 30f))
        assertEquals(4_000L, textureProgressDelayUs(10_000L, C.TIME_UNSET, 1f, 50f))
        assertEquals(4_000L, textureProgressDelayUs(10_000L, 8_000L, 3f, 30f))
        assertEquals(1_000L, textureProgressDelayUs(10_000L, 1_000L, 4f, 60f))
        assertEquals(0L, textureProgressDelayUs(0L, 3_000L, 4f, 60f))
    }

    @Test
    fun adjacent90And120FpsFramesCannotBothBeInsideTheEarlyWindow() {
        for (intervalUs in listOf(11_111L, 8_333L)) {
            for (earlyUs in 0L..TextureReleaseWindowUs) {
                assertEquals(0L, computeTextureHoldWakeupUs(earlyUs))
                assertTrue(computeTextureHoldWakeupUs(earlyUs + intervalUs) in 1_000L..10_000L)
            }
        }
    }
}
