package com.gpo.pilipala.feature.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class FollowingsLoaderTest {
    private fun user(mid: Int, attribute: Int = 0) =
        LibUser(mid.toLong(), "user$mid", "", "", attribute)

    private fun page(range: IntRange, total: Int = -1) = FollowingPage(range.map { user(it) }, total)
    private val List<FollowingRow>.mids get() = map { it.user.mid.toInt() }

    @Test
    fun commonPagesReuseRegularFirstPageAndSkipFullyPinnedPages() = runBlocking {
        val calls = mutableListOf<String>()
        val loader = FollowingsLoader { pn, common ->
            calls.add(if (common) "same:$pn" else "all:$pn")
            when (calls.last()) {
                "all:1" -> page(1..20, total = 41)
                "same:1" -> page(1..20, total = 22)
                "same:2" -> page(20..21, total = 22)
                "all:2" -> page(21..40, total = 41)
                "all:3" -> page(41..41, total = 41)
                else -> error("Unexpected request")
            }
        }
        val first = loader.load(null, emptyList(), true, 99)
        assertEquals("same:2", first.nextCursor)
        assertEquals(41, first.items.last().total)
        assertTrue(first.items.all { it.user.isCommon })

        val second = loader.load(first.nextCursor, first.items, true, 99)
        assertEquals("all:3", second.nextCursor)
        assertEquals(listOf(21), second.items.filter { it.user.isCommon }.mids)
        assertNull(second.items.last().firstPage)
        val third = loader.load(second.nextCursor, first.items + second.items, true, 99)
        assertEquals((1..41).toList(), (first.items + second.items + third.items).mids)
        assertFalse(third.hasMore)
        assertEquals(listOf("all:1", "same:1", "same:2", "all:2", "all:3"), calls)
    }

    @Test
    fun selfAppearsOnlyInRegularOrderWithoutBadgeAndRepeatedMidsKeepFirstRow() = runBlocking {
        val loader = FollowingsLoader { _, common ->
            if (common) FollowingPage(listOf(user(1), user(3), user(3)), 3)
            else FollowingPage(listOf(user(2), user(1, 6), user(3), user(4, 2), user(5, 6)), 5)
        }
        val result = loader.load(null, emptyList(), true, 1)
        assertEquals(listOf(3, 2, 1, 4, 5), result.items.mids)
        assertEquals(listOf(3, 4, 5), result.items.filter { it.user.isCommon }.mids)
        assertFalse(result.hasMore)
    }

    @Test
    fun ownerOrGuestSkipsCommonEndpointAndBadges() = runBlocking {
        val loader = FollowingsLoader { _, common ->
            assertFalse(common)
            FollowingPage(listOf(user(1, 2), user(2, 6)), 2)
        }
        val result = loader.load(null, emptyList(), false, 0)
        assertEquals(listOf(1, 2), result.items.mids)
        assertTrue(result.items.none { it.user.isCommon })
    }

    @Test
    fun commonFailureFallsBackToRegularAttributesAndUnknownTotal() = runBlocking {
        val loader = FollowingsLoader { _, common ->
            if (common) throw IOException()
            FollowingPage(listOf(user(1, 2), user(2, 1), user(3, 6)), -1)
        }
        val result = loader.load(null, emptyList(), true, 99)
        assertEquals(listOf(1, 3), result.items.filter { it.user.isCommon }.mids)
        assertEquals(0, result.items.last().total)
        assertFalse(result.hasMore)
    }

    @Test
    fun laterCommonFailureAndRegularRetryPreserveCachedPage() = runBlocking {
        var firstRequests = 0
        var attempts = 0
        val loader = FollowingsLoader { pn, common ->
            when {
                common && pn == 1 -> page(1..20)
                common -> throw IOException("Optional page unavailable")
                pn == 1 -> {
                    firstRequests++
                    page(1..20, 21)
                }
                else -> {
                    attempts++
                    if (attempts == 1) throw IOException("Retry regular page")
                    page(21..21, 21)
                }
            }
        }
        val first = loader.load(null, emptyList(), true, 99)
        val failure = runCatching { loader.load(first.nextCursor, first.items, true, 99) }
        assertTrue(failure.exceptionOrNull() is IOException)
        val retry = loader.load(first.nextCursor, first.items, true, 99)
        assertEquals(listOf(21), retry.items.mids)
        assertEquals(1, firstRequests)
        assertFalse(retry.hasMore)
    }

    @Test
    fun repeatedFullCommonPageImmediatelySwitchesToRegularList() = runBlocking {
        val loader = FollowingsLoader { pn, common ->
            if (common) {
                assertTrue(pn <= 2)
                page(1..20)
            } else page(20..22)
        }
        val first = loader.load(null, emptyList(), true, 99)
        val second = loader.load(first.nextCursor, first.items, true, 99)
        assertEquals(listOf(21, 22), second.items.mids)
        assertFalse(second.hasMore)
    }

    @Test
    fun longPinnedSectionDoesNotHideTheFirstUnpinnedUser() = runBlocking {
        val pinned = (1..180).map { FollowingRow(user(it).copy(isCommon = true), total = 181) }
        val loader = FollowingsLoader { pn, common ->
            if (common) page(IntRange.EMPTY)
            else if (pn <= 9) page((pn * 20 - 19)..(pn * 20), total = 181)
            else page(181..181, total = 181)
        }
        val result = loader.load("same:10", pinned, true, 999)
        assertEquals(listOf(181), result.items.mids)
        assertFalse(result.hasMore)
    }

    @Test
    fun repeatedFullRegularPagesStopForMissingOrInflatedTotal() = runBlocking {
        for (total in listOf(-1, 10000)) {
            var requests = 0
            val loader = FollowingsLoader { _, _ ->
                requests++
                assertTrue(requests <= 4)
                page(1..20, total)
            }
            val first = loader.load(null, emptyList(), false, 0)
            assertEquals("all:2", first.nextCursor)
            val second = loader.load(first.nextCursor, first.items, false, 0)
            assertTrue(second.items.isEmpty())
            assertFalse(second.hasMore)
            assertNull(second.nextCursor)
        }
    }

    @Test
    fun discardedRefreshCannotReplaceCommittedCountBadgesOrCachedPage() = runBlocking {
        var refresh = 0
        val loader = FollowingsLoader { pn, common ->
            if (!common) refresh++
            when {
                !common && refresh == 1 -> page(21..21, 21)
                !common -> page(1..1, 1)
                pn == 1 && refresh == 1 -> page(1..20)
                else -> page(IntRange.EMPTY)
            }
        }
        val first = loader.load(null, emptyList(), true, 99)
        // Simulate a refresh cancelled between loader return and Pager's merge.
        val discarded = loader.load(null, first.items, true, 99)
        assertEquals(1, discarded.items.single().total)
        assertFalse(discarded.items.single().user.isCommon)
        val next = loader.load(first.nextCursor, first.items, true, 99)
        assertEquals(listOf(21), next.items.mids)
        assertEquals(21, next.items.single().total)
        assertTrue(first.items.all { it.user.isCommon })
        assertEquals(2, refresh)
    }

    @Test
    fun cancellationIsNeverConvertedToCommonFallback() = runBlocking {
        val loader = FollowingsLoader { _, common ->
            if (common) throw CancellationException()
            page(1..2)
        }
        val result = runCatching { loader.load(null, emptyList(), true, 99) }
        assertTrue(result.exceptionOrNull() is CancellationException)
    }
}
