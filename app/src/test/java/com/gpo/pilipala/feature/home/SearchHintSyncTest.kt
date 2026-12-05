package com.gpo.pilipala.feature.home

import com.gpo.pilipala.feature.search.placeholderFadeBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHintSyncTest {

    @Test
    fun counterSyncsEveryThirdRefreshAndResets() {
        val counter = SearchHintSyncCounter()
        assertEquals(0, counter.count)

        assertFalse(counter.onRcmdRefreshed())
        assertEquals(1, counter.count)
        assertFalse(counter.onRcmdRefreshed())
        assertEquals(2, counter.count)
        assertTrue(counter.onRcmdRefreshed())
        assertEquals(0, counter.count)

        assertFalse(counter.onRcmdRefreshed())
        assertFalse(counter.onRcmdRefreshed())
        assertTrue(counter.onRcmdRefreshed())
        assertEquals(0, counter.count)

        assertFalse(counter.onRcmdRefreshed())
        assertFalse(counter.onRcmdRefreshed())
        assertTrue(counter.onRcmdRefreshed())
        assertEquals(0, counter.count)
    }

    @Test
    fun blankHintTriggersImmediateRecoveryAndResetsCount() {
        val counter = SearchHintSyncCounter()
        assertTrue(counter.onRcmdRefreshed(currentHintBlank = true))
        assertEquals(0, counter.count)

        assertFalse(counter.onRcmdRefreshed())
        assertFalse(counter.onRcmdRefreshed())
        assertEquals(2, counter.count)

        assertTrue(counter.onRcmdRefreshed(currentHintBlank = true))
        assertEquals(0, counter.count)
    }

    @Test
    fun placeholderFadeBoundsComputesLtrAndRtlRanges() {
        val ltr = placeholderFadeBounds(widthPx = 200f, fadeWidthPx = 48f, rtl = false)
        assertEquals(152f to 200f, ltr)

        val rtl = placeholderFadeBounds(widthPx = 200f, fadeWidthPx = 48f, rtl = true)
        assertEquals(0f to 48f, rtl)
    }

    @Test
    fun placeholderFadeBoundsClampsNarrowWidthAndGuardsDegenerateInputs() {
        assertEquals(0f to 20f, placeholderFadeBounds(widthPx = 20f, fadeWidthPx = 48f, rtl = false))
        assertEquals(0f to 20f, placeholderFadeBounds(widthPx = 20f, fadeWidthPx = 48f, rtl = true))

        assertNull(placeholderFadeBounds(widthPx = 0f, fadeWidthPx = 48f, rtl = false))
        assertNull(placeholderFadeBounds(widthPx = 1f, fadeWidthPx = 48f, rtl = false))
        assertNull(placeholderFadeBounds(widthPx = 200f, fadeWidthPx = 0f, rtl = false))
        assertNull(placeholderFadeBounds(widthPx = 200f, fadeWidthPx = -10f, rtl = true))
    }
}
