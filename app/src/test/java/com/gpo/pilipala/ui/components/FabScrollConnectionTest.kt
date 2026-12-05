package com.gpo.pilipala.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FabScrollConnectionTest {
    @Test
    fun hidesAfterDownwardScrollReachesThreshold() {
        val events = mutableListOf<Boolean>()
        val connection = FabScrollConnection(threshold = 24f) { events.add(it) }

        connection.onPreScroll(Offset(0f, -10f), NestedScrollSource.UserInput)
        assertTrue(events.isEmpty())

        connection.onPreScroll(Offset(0f, -14f), NestedScrollSource.UserInput)
        assertEquals(listOf(false), events)
    }

    @Test
    fun directionReversalResetsAccumulatedTravel() {
        val events = mutableListOf<Boolean>()
        val connection = FabScrollConnection(threshold = 24f) { events.add(it) }

        connection.onPreScroll(Offset(0f, -18f), NestedScrollSource.UserInput)
        // Small upward scroll resets travel instead of summing across directions.
        connection.onPreScroll(Offset(0f, 10f), NestedScrollSource.UserInput)
        assertTrue(events.isEmpty())

        // Downward scroll must now travel full 24f from zero to hide.
        connection.onPreScroll(Offset(0f, -20f), NestedScrollSource.UserInput)
        assertTrue(events.isEmpty())

        connection.onPreScroll(Offset(0f, -4f), NestedScrollSource.UserInput)
        assertEquals(listOf(false), events)
    }

    @Test
    fun showsAfterUpwardScrollReachesThreshold() {
        val events = mutableListOf<Boolean>()
        val connection = FabScrollConnection(threshold = 24f) { events.add(it) }

        connection.onPreScroll(Offset(0f, -24f), NestedScrollSource.UserInput)
        connection.onPreScroll(Offset(0f, 12f), NestedScrollSource.UserInput)
        assertEquals(listOf(false), events)

        connection.onPreScroll(Offset(0f, 12f), NestedScrollSource.UserInput)
        assertEquals(listOf(false, true), events)
    }

    @Test
    fun zeroDeltaDoesNotResetTravelOrEmit() {
        val events = mutableListOf<Boolean>()
        val connection = FabScrollConnection(threshold = 24f) { events.add(it) }

        connection.onPreScroll(Offset(0f, -12f), NestedScrollSource.UserInput)
        connection.onPreScroll(Offset(5f, 0f), NestedScrollSource.UserInput)
        assertTrue(events.isEmpty())

        connection.onPreScroll(Offset(0f, -12f), NestedScrollSource.UserInput)
        assertEquals(listOf(false), events)
    }

    @Test
    fun fabScrollVisibilityShowRestoresHiddenState() {
        val state = FabScrollVisibility(thresholdPx = 24f)
        assertTrue(state.visible)

        state.connection.onPreScroll(Offset(0f, -30f), NestedScrollSource.UserInput)
        assertFalse(state.visible)

        state.show()
        assertTrue(state.visible)
    }
}
