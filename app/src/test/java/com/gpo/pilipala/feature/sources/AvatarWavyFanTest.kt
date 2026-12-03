package com.gpo.pilipala.feature.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class AvatarWavyFanTest {
    @Test
    fun themeModeCyclesAutoLightDarkAuto() {
        assertEquals(1, nextThemeMode(0))
        assertEquals(2, nextThemeMode(1))
        assertEquals(0, nextThemeMode(2))
        // Out-of-range values recover cleanly to Auto (0).
        assertEquals(0, nextThemeMode(-1))
        assertEquals(0, nextThemeMode(99))
    }

    @Test
    fun themeModeLabelsMatchModes() {
        assertEquals("跟随系统", themeModeLabel(0))
        assertEquals("浅色模式", themeModeLabel(1))
        assertEquals("深色模式", themeModeLabel(2))
        assertEquals("跟随系统", themeModeLabel(42))
    }

    @Test
    fun wavyQuarterFanOuterArcStartsAndEndsSmoothlyAtOuterRadius() {
        val cx = 27f
        val cy = 27f
        val cornerR = 27f
        val outerR = 112f
        val waveAmp = 5.5f
        val pts = buildWavyQuarterFanPoints(cx, cy, cornerR, outerR, waveAmp, waveCount = 3, mirror = false)
        assertTrue(pts.size > 80)

        // Check outer wave segment endpoints: starts at (cx + outerR, cy) and ends at (cx, cy + outerR).
        val arcStartIndex = 17 + 15 - 1 // cornerSteps+1 + tipSteps+1 - 1 = index of (cx + outerR, cy)
        val arcEndIndex = arcStartIndex + 72
        assertEquals(cx + outerR, pts[arcStartIndex].first, 0.05f)
        assertEquals(cy, pts[arcStartIndex].second, 0.05f)
        assertEquals(cx, pts[arcEndIndex].first, 0.05f)
        assertEquals(cy + outerR, pts[arcEndIndex].second, 0.05f)

        // Check radii along the scalloped outer arc stay within [outerR - waveAmp, outerR]
        // and reach both crest (outerR) and trough (outerR - waveAmp).
        val arcRadii = (arcStartIndex..arcEndIndex).map { i ->
            hypot(pts[i].first - cx, pts[i].second - cy)
        }
        assertEquals(outerR, arcRadii.max(), 0.05f)
        assertEquals(outerR - waveAmp, arcRadii.min(), 0.05f)
    }

    @Test
    fun mirroredFanIsExactHorizontalReflectionAcrossPivot() {
        val cx = 50f
        val cy = 27f
        val left = buildWavyQuarterFanPoints(cx, cy, 27f, 112f, 5.5f, waveCount = 3, mirror = false)
        val right = buildWavyQuarterFanPoints(cx, cy, 27f, 112f, 5.5f, waveCount = 3, mirror = true)
        assertEquals(left.size, right.size)
        for (i in left.indices) {
            assertEquals(cx - (left[i].first - cx), right[i].first, 0.01f)
            assertEquals(left[i].second, right[i].second, 0.01f)
        }
    }
}
