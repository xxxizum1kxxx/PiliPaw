package com.gpo.pilipala.feature.home

import com.gpo.pilipala.ui.components.Page
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedPagerPrependTest {
    @Test
    fun mergePrependsFreshItemsAndSetsAnchorToFirstRetainedOldItem() {
        val result = mergePrepended(
            fresh = listOf("n1", "n2"),
            existing = listOf("o1", "o2", "o3"),
            key = { it },
            maxItems = 200,
        )
        assertEquals(listOf("n1", "n2", "o1", "o2", "o3"), result.items)
        assertEquals("o1", result.anchorKey)
        assertEquals(2, result.prependedCount)
    }

    @Test
    fun mergeDeduplicatesAcrossFreshAndExistingAndAdvancesAnchorIfOldHeadDuplicated() {
        val result = mergePrepended(
            fresh = listOf("n1", "o1", "n1"),
            existing = listOf("o1", "o2", "o3"),
            key = { it },
            maxItems = 200,
        )
        assertEquals(listOf("n1", "o1", "o2", "o3"), result.items)
        assertEquals("o2", result.anchorKey)
        assertEquals(2, result.prependedCount)
    }

    @Test
    fun mergeCapsTotalListAtMaxItems() {
        val fresh = (1..4).map { "n$it" }
        val existing = (1..10).map { "o$it" }
        val result = mergePrepended(fresh, existing, key = { it }, maxItems = 6)
        assertEquals(listOf("n1", "n2", "n3", "n4", "o1", "o2"), result.items)
        assertEquals("o1", result.anchorKey)
    }

    @Test
    fun mergeWhenMaxItemsDropsAllOldClearsAnchor() {
        val result = mergePrepended(
            fresh = listOf("n1", "n2", "n3"),
            existing = listOf("o1", "o2"),
            key = { it },
            maxItems = 3,
        )
        assertEquals(listOf("n1", "n2", "n3"), result.items)
        assertNull(result.anchorKey)
    }

    @Test
    fun mergeEmptyFreshKeepsExistingUntouched() {
        val existing = listOf("o1", "o2")
        val result = mergePrepended(emptyList(), existing, key = { it }, maxItems = 200)
        assertEquals(existing, result.items)
        assertNull(result.anchorKey)
        assertEquals(0, result.prependedCount)
    }

    @Test
    fun advanceAnchorMovesToNextSurvivingOldItemOrClears() {
        val before = listOf("n1", "n2", "o1", "o2", "o3")
        // Removing anchored o1 advances anchor to o2.
        assertEquals(
            "o2",
            advanceAnchorAfterRemoval(before, listOf("n1", "n2", "o2", "o3"), anchorKey = "o1", key = { it }),
        )
        // Removing all fresh items clears anchor so banner is never at index 0.
        assertNull(
            advanceAnchorAfterRemoval(before, listOf("o1", "o2", "o3"), anchorKey = "o1", key = { it }),
        )
        // Removing all old items clears anchor.
        assertNull(
            advanceAnchorAfterRemoval(before, listOf("n1", "n2"), anchorKey = "o1", key = { it }),
        )
    }

    @Test
    fun pagerPrependRemoveAndResetLifecycle() = runBlocking {
        var batch = 0
        var lastRetained: Set<Any>? = null
        val pager = FeedPager<String>(
            scope = this,
            key = { it },
            prependLoader = {
                batch++
                when (batch) {
                    1 -> Page(listOf("n1", "n2"), hasMore = true, nextCursor = "ignored")
                    2 -> Page(emptyList(), hasMore = true, nextCursor = "ignored")
                    else -> Page(listOf("n3"), hasMore = true, nextCursor = "ignored")
                }
            },
            loader = { cursor ->
                if (cursor == null) Page(listOf("o1", "o2", "o3"), hasMore = true, nextCursor = "p2")
                else Page(listOf("o4"), hasMore = false, nextCursor = null)
            },
        )

        suspend fun settle() {
            withTimeout(5_000) {
                do {
                    delay(15)
                } while (pager.initialLoading || pager.refreshing || pager.loadingMore)
            }
        }

        // Initial load
        pager.refresh()
        settle()
        assertEquals(listOf("o1", "o2", "o3"), pager.items)
        assertNull(pager.lastSeenAnchorKey)

        // Prepend batch 1
        pager.refresh(prepend = true, maxItems = 200) { lastRetained = it }
        settle()
        assertEquals(listOf("n1", "n2", "o1", "o2", "o3"), pager.items)
        assertEquals("o1", pager.lastSeenAnchorKey)
        assertEquals(1, pager.prependSeq)
        assertEquals(setOf("n1", "n2", "o1", "o2", "o3"), lastRetained)

        // Empty prepend preserves existing items and anchor
        pager.refresh(prepend = true, maxItems = 200)
        settle()
        assertEquals(listOf("n1", "n2", "o1", "o2", "o3"), pager.items)
        assertEquals("o1", pager.lastSeenAnchorKey)
        assertEquals(1, pager.prependSeq)

        // Removing anchored item advances anchor to o2
        pager.removeWhere { it == "o1" }
        assertEquals(listOf("n1", "n2", "o2", "o3"), pager.items)
        assertEquals("o2", pager.lastSeenAnchorKey)

        // Load more from bottom still uses original tail cursor ("p2")
        pager.loadMore()
        settle()
        assertEquals(listOf("n1", "n2", "o2", "o3", "o4"), pager.items)
        assertEquals("o2", pager.lastSeenAnchorKey)

        // Reset refresh clears list & anchor
        pager.refresh(prepend = false)
        settle()
        assertEquals(listOf("o1", "o2", "o3"), pager.items)
        assertNull(pager.lastSeenAnchorKey)
    }
}
