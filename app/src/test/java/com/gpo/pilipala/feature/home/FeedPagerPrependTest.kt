package com.gpo.pilipala.feature.home

import com.gpo.pilipala.ui.components.Page
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun inwardWaveTrackerAdvancesMonotonicallyForBothScrollDirectionsAndStaysStillAtRest() {
        val tracker = InwardWaveTracker()
        // Initial read anchors baseline without jumping phase
        assertEquals(0f, tracker.advance(followerPx = 120f, phaseTravelPx = 100f), 1e-4f)
        // Scrolling down (+25px) advances inward phase by 0.25 cycles
        assertEquals(0.25f, tracker.advance(followerPx = 145f, phaseTravelPx = 100f), 1e-4f)
        // Scrolling back up (-30px) still advances inward phase (+0.30 -> 0.55 cycles)
        assertEquals(0.55f, tracker.advance(followerPx = 115f, phaseTravelPx = 100f), 1e-4f)
        // Repeated draw at rest does not change phase
        assertEquals(0.55f, tracker.advance(followerPx = 115f, phaseTravelPx = 100f), 1e-4f)
        // Wraps cleanly within [0, 1)
        assertEquals(0.15f, tracker.advance(followerPx = 175f, phaseTravelPx = 100f), 1e-4f)
    }

    @Test
    fun inwardWaveEnvelopeVanishesAroundCenterAndOuterEdgesAndPeaksMidWing() {
        val w = 400f
        val cx = 200f
        val innerClear = 60f
        val fadeSpan = 40f
        val outerFade = 20f

        // Inside center label clear zone -> strictly 0
        assertEquals(0f, inwardWaveEnvelope(200f, w, cx, innerClear, fadeSpan, outerFade), 1e-5f)
        assertEquals(0f, inwardWaveEnvelope(145f, w, cx, innerClear, fadeSpan, outerFade), 1e-5f)
        assertEquals(0f, inwardWaveEnvelope(255f, w, cx, innerClear, fadeSpan, outerFade), 1e-5f)

        // At outer container edges -> strictly 0
        assertEquals(0f, inwardWaveEnvelope(0f, w, cx, innerClear, fadeSpan, outerFade), 1e-5f)
        assertEquals(0f, inwardWaveEnvelope(400f, w, cx, innerClear, fadeSpan, outerFade), 1e-5f)

        // Mid-wing plateau (x = 60 left, x = 340 right) -> 1 and symmetric
        val leftMid = inwardWaveEnvelope(60f, w, cx, innerClear, fadeSpan, outerFade)
        val rightMid = inwardWaveEnvelope(340f, w, cx, innerClear, fadeSpan, outerFade)
        assertEquals(1f, leftMid, 1e-5f)
        assertEquals(leftMid, rightMid, 1e-5f)

        // Mid-ramp (x = 120, halfway through [200 - 100, 200 - 60]) -> smooth 0.5
        val rampMid = inwardWaveEnvelope(120f, w, cx, innerClear, fadeSpan, outerFade)
        assertTrue(rampMid in 0.49f..0.51f)
    }

    @Test
    fun mergePrependedAlignsFreshCountToColumnMultipleWhenAboveOneRow() {
        val freshFive = listOf("n1", "n2", "n3", "n4", "n5")
        val existing = listOf("o1", "o2")

        val alignedTwo = mergePrepended(freshFive, existing, key = { it }, maxItems = 200, alignMultipleOf = 2)
        assertEquals(listOf("n1", "n2", "n3", "n4", "o1", "o2"), alignedTwo.items)
        assertEquals("o1", alignedTwo.anchorKey)
        assertEquals(4, alignedTwo.prependedCount)

        val alignedFour = mergePrepended(freshFive, existing, key = { it }, maxItems = 200, alignMultipleOf = 4)
        assertEquals(listOf("n1", "n2", "n3", "n4", "o1", "o2"), alignedFour.items)
        assertEquals("o1", alignedFour.anchorKey)
        assertEquals(4, alignedFour.prependedCount)

        // When fresh count is <= alignMultipleOf (e.g. 1 item), keep it without dropping.
        val singleItem = mergePrepended(listOf("n1"), existing, key = { it }, maxItems = 200, alignMultipleOf = 2)
        assertEquals(listOf("n1", "o1", "o2"), singleItem.items)
        assertEquals("o1", singleItem.anchorKey)
        assertEquals(1, singleItem.prependedCount)
    }

    @Test
    fun arrangeSliceByRowHeightPairsMatchingHeightsAndPinsFullTallRowAboveWave() {
        // 3 short + 5 tall items in a 2-column grid -> 8 items total:
        // upperTall: [t1, t2] (indices 0..1)
        // mixedFull: [t5, s3] (indices 2..3)
        // upperShort (compact): [s1, s2] (indices 4..5)
        // bottomRow (pinned right above wave): [t3, t4] (indices 6..7)
        val input = listOf("s1", "t1", "t2", "s2", "t3", "s3", "t4", "t5")
        val isTall: (String) -> Boolean = { it.startsWith("t") }
        val result = arrangeSliceByRowHeight(input, columns = 2, isTall = isTall)

        assertEquals(input.sorted(), result.items.sorted())
        assertEquals(listOf("t1", "t2", "t5", "s3", "s1", "s2", "t3", "t4"), result.items)
        assertEquals(setOf(4, 5), result.compactIndices)
        assertTrue(isTall(result.items[6]) && isTall(result.items[7]))
    }

    @Test
    fun arrangeSliceByRowHeightAllShortMakesAllRowsCompactIncludingBottom() {
        val input = listOf("s1", "s2", "s3", "s4")
        val result = arrangeSliceByRowHeight(input, columns = 2, isTall = { false })

        assertEquals(listOf("s1", "s2", "s3", "s4"), result.items)
        assertEquals(setOf(0, 1, 2, 3), result.compactIndices)
    }

    @Test
    fun prependScrollHandledSeqConsumesEachPrependOnceAndResetsCleanly() = runBlocking {
        var batch = 0
        val pager = FeedPager<String>(
            scope = this,
            key = { it },
            prependLoader = {
                batch++
                Page(listOf("n$batch"), hasMore = true, nextCursor = "p1")
            },
            loader = { Page(listOf("o1", "o2"), hasMore = true, nextCursor = "p2") },
        )

        suspend fun settle() {
            withTimeout(5_000) {
                do {
                    delay(15)
                } while (pager.initialLoading || pager.refreshing || pager.loadingMore)
            }
        }

        pager.refresh()
        settle()
        assertEquals(0, pager.prependSeq)
        assertEquals(0, pager.handledPrependSeq)

        // First prepend increments prependSeq to 1 (> handledPrependSeq 0)
        pager.refresh(prepend = true)
        settle()
        assertEquals(1, pager.prependSeq)
        assertEquals(0, pager.handledPrependSeq)
        assertTrue(pager.prependSeq > pager.handledPrependSeq)

        // After PagedGrid scrolls to top, marking seq=1 prevents re-entry replay
        pager.markPrependScrollHandled(pager.prependSeq)
        assertEquals(1, pager.handledPrependSeq)

        // Second prepend increments prependSeq to 2 (> handledPrependSeq 1)
        pager.refresh(prepend = true)
        settle()
        assertEquals(2, pager.prependSeq)
        assertEquals(1, pager.handledPrependSeq)

        // A stale/smaller seq does not regress handledPrependSeq
        pager.markPrependScrollHandled(2)
        pager.markPrependScrollHandled(1)
        assertEquals(2, pager.handledPrependSeq)

        // Third prepend leaves seq=3 unconsumed; a non-prepend reset catches handledPrependSeq up
        pager.refresh(prepend = true)
        settle()
        assertEquals(3, pager.prependSeq)
        assertEquals(2, pager.handledPrependSeq)

        pager.refresh(prepend = false)
        settle()
        assertEquals(3, pager.prependSeq)
        assertEquals(3, pager.handledPrependSeq)
    }
}
