package com.gpo.pilipala.feature.home

import com.gpo.pilipala.ui.components.VideoItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebRcmdFilterTest {
    private val isTallPrefix: (String) -> Boolean = { it.startsWith("T") }

    @Test
    fun selectHomogeneousBatchFillsExactTargetAndDropsOddSingletonsAcrossPool() {
        // First 12 items intentionally contain an odd mix (5 short + 7 tall -> only 10 paired);
        // the remaining 12 items of the 24-item pool allow 8, 10, 12, and 16 to all complete cleanly.
        val first12 = listOf(
            "S1", "T1", "S2", "T2", "S3", "T3",
            "T4", "S4", "T5", "T6", "S5", "T7",
        )
        val rest12 = listOf(
            "T8", "S6", "T9", "T10", "S7", "S8",
            "T11", "T12", "S9", "T13", "S10", "T14",
        )
        val pool24 = first12 + rest12

        for (target in listOf(8, 10, 12, 16)) {
            val selected = selectHomogeneousBatch(pool24, targetCount = target, columns = 2, isTall = isTallPrefix)
            assertEquals("Expected exact $target items", target, selected.size)
            selected.chunked(2).forEach { row ->
                assertEquals("Row $row must be homogeneous", isTallPrefix(row[0]), isTallPrefix(row[1]))
            }
        }
    }

    @Test
    fun selectHomogeneousBatchHandlesTabletColumnsAndHeavyFilterFallback() {
        // 3 columns with target 10 -> 3 rows = 9 items; all rows homogeneous.
        val pool = (1..24).map { i -> if (i % 2 == 0) "T$i" else "S$i" }
        val cols3 = selectHomogeneousBatch(pool, targetCount = 10, columns = 3, isTall = isTallPrefix)
        assertEquals(9, cols3.size)
        cols3.chunked(3).forEach { row ->
            assertTrue(row.all(isTallPrefix) || row.none(isTallPrefix))
        }

        // 4 columns with target 12 -> 3 rows = 12 items.
        val cols4 = selectHomogeneousBatch(pool, targetCount = 12, columns = 4, isTall = isTallPrefix)
        assertEquals(12, cols4.size)
        cols4.chunked(4).forEach { row ->
            assertTrue(row.all(isTallPrefix) || row.none(isTallPrefix))
        }

        // Single column takes target verbatim.
        val col1 = selectHomogeneousBatch(pool, targetCount = 10, columns = 1, isTall = isTallPrefix)
        assertEquals(pool.take(10), col1)

        // Heavy filter leaves 1 tall + 2 short in 2-col: returns the single complete short row (2 items).
        val sparse = selectHomogeneousBatch(listOf("T1", "S1", "S2"), targetCount = 12, columns = 2, isTall = isTallPrefix)
        assertEquals(listOf("S1", "S2"), sparse)

        // Extreme fallback when not even 1 homogeneous row exists: falls back to up to 1 row.
        val impossible = selectHomogeneousBatch(listOf("T1", "S1"), targetCount = 12, columns = 2, isTall = isTallPrefix)
        assertEquals(listOf("T1", "S1"), impossible)
    }

    @Test
    fun compactRowIndicesSplitsAroundLastSeenAnchorWithoutMisaligningRows() {
        // Upper fresh slice (4 items = 2 rows): row 0 all short (compact), row 1 all tall.
        // Anchor at index 4 splits before old slice: row 2 (indices 4..5) all short (compact).
        val items = listOf("S1", "S2", "T1", "T2", "S3", "S4", "T3", "S5")
        val compact = compactRowIndices(items, columns = 2, anchorIndex = 4, isTall = isTallPrefix)
        assertEquals(setOf(0, 1, 4, 5), compact)
    }

    @Test
    fun rcmdTagRulesAndSpecNormalizeExactAndRegexMatching() {
        val parsed = RcmdTagRules.parse("  #AI \n ai \n /考研/ \n /#保留/ \n\n // ")
        assertEquals(listOf("AI", "/考研/", "/#保留/"), parsed)
        assertEquals("AI", RcmdTagRules.display("AI"))
        assertEquals("考研", RcmdTagRules.display("/考研/"))

        val spec = RcmdTagFilterSpec.of(RcmdTagRules.join(parsed))
        // Exact match is case-insensitive and does not substring-match "AIMer".
        assertFalse(spec.matches(listOf("AIMer", "音乐")))
        assertTrue(spec.matches(listOf("ai")))
        assertTrue(spec.matches(listOf("Ai")))

        // Regex matches substring anywhere in tag name.
        assertTrue(spec.matches(listOf("27考研")))
        assertTrue(spec.matches(listOf("考研英语")))
        assertTrue(spec.matches(listOf("#保留标签")))
        assertFalse(spec.matches(listOf("编程", "Kotlin")))
    }

    @Test
    fun webTagCacheFilterStopsAfterWaveOneWhenSufficientAndSpillsToWaveTwoWhenNeeded() = runBlocking {
        fun cand(id: Int, followed: Boolean = false) = WebRcmdCandidate(
            item = VideoItem(bvid = "BV$id", title = "T$id"),
            followed = followed,
        )

        val all24 = (1..24).map { cand(it) }

        // Empty spec -> 0 network fetches.
        val fetchedEmpty = mutableListOf<String>()
        val noBlockKept = WebTagCache.filterCandidatesByTags(
            candidates = all24,
            spec = RcmdTagFilterSpec.of(""),
            exemptFollowed = true,
            waveOneSize = 16,
            hasEnough = { it.size >= 12 },
            fetchTags = { bvid ->
                fetchedEmpty += bvid
                emptyList()
            },
        )
        assertEquals(24, noBlockKept.size)
        assertTrue(fetchedEmpty.isEmpty())

        // Wave 1 drops only 2 items (14 survive >= target 12) -> never fetches wave 2 (BV17..BV24).
        val fetchedWave1 = mutableListOf<String>()
        val wave1Kept = WebTagCache.filterCandidatesByTags(
            candidates = all24,
            spec = RcmdTagFilterSpec.of("广告"),
            exemptFollowed = true,
            waveOneSize = 16,
            hasEnough = { it.size >= 12 },
            fetchTags = { bvid ->
                fetchedWave1 += bvid
                if (bvid == "BV1" || bvid == "BV2") listOf("广告") else listOf("日常")
            },
        )
        assertEquals(14, wave1Kept.size)
        assertEquals(16, fetchedWave1.size)
        assertTrue(fetchedWave1.none { it.removePrefix("BV").toInt() > 16 })

        // Wave 1 drops 10 items (only 6 survive < target 12) -> spills over to wave 2.
        val fetchedWave2 = mutableListOf<String>()
        val candidatesWithFollow = (1..24).map { cand(it, followed = (it == 1)) }
        val wave2Kept = WebTagCache.filterCandidatesByTags(
            candidates = candidatesWithFollow,
            spec = RcmdTagFilterSpec.of("广告"),
            exemptFollowed = true,
            waveOneSize = 16,
            hasEnough = { it.size >= 12 },
            fetchTags = { bvid ->
                fetchedWave2 += bvid
                val num = bvid.removePrefix("BV").toInt()
                if (num in 1..10) listOf("广告") else listOf("游戏")
            },
        )
        // BV1 has "广告" tag too, but is exempted because followed = true -> never even fetched!
        assertFalse("BV1" in fetchedWave2)
        assertEquals(23, fetchedWave2.size)
        assertTrue(wave2Kept.any { it.bvid == "BV1" })
        assertEquals(15, wave2Kept.size)
    }
}
