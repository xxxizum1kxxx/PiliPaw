package com.gpo.pilipala.feature.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals("自动", themeModeShortLabel(-1))
    }

    @Test
    fun openWidthLeavesRoomForRoundSearchAndMessages() {
        // Header inner width = screen width − 16dp (8dp sides): menu = W − 140dp.
        assertEquals(253f, avatarMenuOpenWidth(393f - 16f), 1e-4f)
        assertEquals(220f, avatarMenuOpenWidth(360f - 16f), 1e-4f)
        // Search ends exactly at 56dp: inner − menu − 8 gap − 4 gap − 56 messages slot.
        val inner = 393f - 16f
        assertEquals(56f, inner - avatarMenuOpenWidth(inner) - 8f - 4f - 56f, 1e-4f)
    }

    @Test
    fun openWidthNeverNarrowerThanTheAvatarAlone() {
        assertEquals(56f, avatarMenuOpenWidth(100f), 1e-4f)
        assertEquals(56f, avatarMenuOpenWidth(0f), 1e-4f)
    }

    @Test
    fun actionAlphaFollowsSpringProgressAndClamps() {
        assertEquals(0f, avatarMenuActionAlpha(0f, start = 0.2f, span = 0.5f), 1e-4f)
        assertEquals(0f, avatarMenuActionAlpha(0.2f, start = 0.2f, span = 0.5f), 1e-4f)
        assertEquals(0.5f, avatarMenuActionAlpha(0.45f, start = 0.2f, span = 0.5f), 1e-4f)
        assertEquals(1f, avatarMenuActionAlpha(1f, start = 0.2f, span = 0.5f), 1e-4f)
        // A spring overshoot past 1 or a rebound below 0 stays clamped.
        assertEquals(1f, avatarMenuActionAlpha(1.02f, start = 0.2f, span = 0.5f), 1e-4f)
        assertEquals(0f, avatarMenuActionAlpha(-0.02f, start = 0.2f, span = 0.5f), 1e-4f)
    }

    @Test
    fun contentShiftPlacesLeadingCollapseAtZeroAndClamps() {
        assertEquals(0f, avatarMenuContentShift(0f), 1e-4f)
        assertEquals(20f, avatarMenuContentShift(0.5f), 1e-4f)
        assertEquals(AvatarMenuCollapseLeadDp, avatarMenuContentShift(1f), 1e-4f)
        assertEquals(0f, avatarMenuContentShift(-0.05f), 1e-4f)
        assertEquals(AvatarMenuCollapseLeadDp, avatarMenuContentShift(1.08f), 1e-4f)
    }

    @Test
    fun iconThemeActivatesOnlyAtOrBelowBaseline360dpPhone() {
        // 360dp phone (inner = 344dp -> openWidth = 220dp) and smaller phones use icon-only theme.
        assertTrue(avatarMenuUsesIconTheme(avatarMenuOpenWidth(360f - 16f)))
        assertTrue(avatarMenuUsesIconTheme(220.4f))
        assertTrue(avatarMenuUsesIconTheme(avatarMenuOpenWidth(320f - 16f)))
        // Larger phones (375dp, 393dp) and SideRail popup (296dp) keep the labeled theme button.
        assertFalse(avatarMenuUsesIconTheme(avatarMenuOpenWidth(375f - 16f)))
        assertFalse(avatarMenuUsesIconTheme(avatarMenuOpenWidth(393f - 16f)))
        assertFalse(avatarMenuUsesIconTheme(296f))
    }

    @Test
    fun narrow360dpActionsAreaFitsIconThemeAndLabeledSettings() {
        val openWidth = avatarMenuOpenWidth(360f - 16f)
        // Track width = openWidth - 40dp lead; inside track: 4dp + 48dp avatar + actions + 8dp cap = 60dp fixed.
        val actionsAreaDp = openWidth - AvatarMenuCollapseLeadDp - 60f
        assertEquals(120f, actionsAreaDp, 1e-4f)
        // 40dp icon theme button + 6dp spacing + ~70dp labeled 设置 button = 116dp <= 120dp.
        assertTrue(40f + 6f + 70f <= actionsAreaDp)
    }
}
