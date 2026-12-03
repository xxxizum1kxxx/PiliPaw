package com.gpo.pilipala.feature.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarCapsuleMenuTest {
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
    fun themeModeShortLabelsMatchModes() {
        assertEquals("自动", themeModeShortLabel(0))
        assertEquals("浅色", themeModeShortLabel(1))
        assertEquals("深色", themeModeShortLabel(2))
        assertEquals("自动", themeModeShortLabel(-5))
    }

    @Test
    fun liquidCapScaleIsOneAtRestAndClampsBothDirections() {
        assertEquals(1f, liquidCapScale(0f), 1e-4f)
        assertTrue(liquidCapScale(850f) > 1f)
        assertTrue(liquidCapScale(-850f) < 1f)
        assertEquals(1.60f, liquidCapScale(10_000f), 1e-4f)
        assertEquals(0.68f, liquidCapScale(-10_000f), 1e-4f)
    }

    @Test
    fun computeLiquidCapsuleMetricsAtRestClosedAndOpen() {
        val closed = computeLiquidCapsuleMetrics(progress = 0f, edgeVelocityDpPerS = 0f)
        assertEquals(56f, closed.totalWidthDp, 1e-4f)
        assertEquals(28f, closed.capRadiusXDp, 1e-4f)
        assertEquals(28f, closed.capCenterOffsetFromAnchorDp, 1e-4f)

        val open = computeLiquidCapsuleMetrics(progress = 1f, edgeVelocityDpPerS = 0f, maxWidthDp = 317f)
        assertEquals(317f, open.totalWidthDp, 1e-4f)
        assertEquals(28f, open.capRadiusXDp, 1e-4f)
        assertEquals(289f, open.capCenterOffsetFromAnchorDp, 1e-4f)
    }

    @Test
    fun computeLiquidCapsuleMetricsStretchesOnFastOpenAndNeverShrinksBelowAnchor() {
        val fastOpen = computeLiquidCapsuleMetrics(progress = 0.4f, edgeVelocityDpPerS = 1700f, maxWidthDp = 317f)
        val restMid = computeLiquidCapsuleMetrics(progress = 0.4f, edgeVelocityDpPerS = 0f, maxWidthDp = 317f)
        assertTrue(fastOpen.capRadiusXDp > restMid.capRadiusXDp)
        assertTrue(fastOpen.totalWidthDp > restMid.totalWidthDp)

        // Even with maximum negative velocity near progress = 0, total width stays >= minWidthDp (56dp).
        val collapsedSquash = computeLiquidCapsuleMetrics(progress = -0.1f, edgeVelocityDpPerS = -5000f)
        assertEquals(56f, collapsedSquash.totalWidthDp, 1e-4f)
        assertEquals(28f, collapsedSquash.capCenterOffsetFromAnchorDp, 1e-4f)
    }
}
