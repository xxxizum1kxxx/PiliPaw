package com.gpo.pilipala.feature.reply

import com.gpo.pilipala.core.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplySortStateTest {
    @Test
    fun legacyNewestPreferenceIsIgnoredAndLeftUntouched() {
        val legacy = AppSettings.replySort
        val previous = legacy.value
        try {
            legacy.flow.value = 0
            val state = ReplySortState()
            assertEquals(ReplySortHot, state.sort)
            assertEquals(1, state.sort)
            assertEquals(3, state.apiMode)
            assertEquals(0, legacy.value)

            assertTrue(state.select(ReplySortNewest))
            assertTrue(state.select(ReplySortHot))
            assertEquals(0, legacy.value)
        } finally {
            legacy.flow.value = previous
        }
    }

    @Test
    fun onlyChangesAdvanceTheRequestedGeneration() {
        val state = ReplySortState()
        assertFalse(state.select(ReplySortHot))
        assertEquals(0, state.requestedGen)

        assertTrue(state.select(ReplySortNewest))
        assertEquals(0, state.sort)
        assertEquals(2, state.apiMode)
        assertEquals(1, state.requestedGen)
        assertFalse(state.select(ReplySortNewest))
        assertEquals(1, state.requestedGen)

        assertTrue(state.select(ReplySortHot))
        assertEquals(3, state.apiMode)
        assertEquals(2, state.requestedGen)
    }

    @Test
    fun newVideoStartsHotWithoutResettingThePreviousList() {
        val first = ReplySortState()
        first.select(ReplySortNewest)

        val second = ReplySortState()
        assertEquals(ReplySortHot, second.sort)
        assertEquals(3, second.apiMode)
        assertEquals(0, second.requestedGen)
        assertEquals(ReplySortNewest, first.sort)
        assertEquals(1, first.requestedGen)
    }
}
