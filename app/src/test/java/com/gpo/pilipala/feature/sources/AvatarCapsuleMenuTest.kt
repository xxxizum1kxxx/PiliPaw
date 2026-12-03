package com.gpo.pilipala.feature.sources

import org.junit.Assert.assertEquals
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
}
