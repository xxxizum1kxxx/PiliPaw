package com.gpo.pilipala.feature.home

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
    fun selectHomogeneousBatchHandlesTitleFilteredPoolAndTabletColumns() {
        // Simulate 24-item Web pool after dropping title-matched items + odd single-line titles:
        val spec = RcmdTitleFilterSpec.of("预制菜\n/gta\\s*6/")
        val rawTitles24 = listOf(
            "S_日本预制菜评测", // dropped
            "T1",
            "S1",
            "T_《GTA 6》罪恶海滩演示", // dropped
            "S2", "S3", "T2", "S4", "T3", "T4", "S5", "T5",
            "T6", "S6", "T7", "T8", "S7", "T9", "S8", "S9",
            "T10", "T11", "S10", "T12",
        )
        val surviving = rawTitles24.filterNot { spec.matchesTitle(it) }
        val selected12 = selectHomogeneousBatch(surviving, targetCount = 12, columns = 2, isTall = { it.startsWith("T") })
        assertEquals(12, selected12.size)
        assertTrue(selected12.none { spec.matchesTitle(it) })
        selected12.chunked(2).forEach { row ->
            assertEquals(row[0].startsWith("T"), row[1].startsWith("T"))
        }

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
    fun rcmdTitleRulesAndSpecMatchGrepIAndRegexSafely() {
        val parsed = RcmdTitleRules.parse("  #Shorts \n gta \n GTA \n /震惊.*竟然/ \n /[invalid/ \n\n // ")
        assertEquals(listOf("#Shorts", "gta", "/震惊.*竟然/", "/[invalid/"), parsed)
        assertEquals("#Shorts", RcmdTitleRules.display("#Shorts"))
        assertEquals("震惊.*竟然", RcmdTitleRules.display("/震惊.*竟然/"))
        assertFalse(RcmdTitleRules.validRegex("[invalid"))
        assertTrue(RcmdTitleRules.validRegex("gta\\s*6"))

        // Batch plain input splitting on ASCII & Chinese commas preserves # and deduplicates case-insensitively.
        assertEquals(
            listOf("#Shorts", "预制菜", "gta"),
            RcmdTitleRules.splitPlainInput(" #Shorts，预制菜, gta , GTA, /regex/ "),
        )

        val spec = RcmdTitleFilterSpec.of(RcmdTitleRules.join(parsed) + "\n/gta\\s*6/\n预制菜")
        // grep -i case-insensitive substring matching
        assertTrue(spec.matchesTitle("《GTA 6》罪恶海滩预告片"))
        assertTrue(spec.matchesTitle("今日份 #shorts 合集"))
        assertTrue(spec.matchesTitle("日本预制菜评测"))

        // regex case-insensitive matching
        assertTrue(spec.matchesTitle("震惊！他竟然在深夜写代码"))
        assertTrue(spec.matchesTitle("GTA6 实机泄露"))

        // unrelated titles are kept
        assertFalse(spec.matchesTitle("Kotlin Compose 性能优化指南"))
        assertFalse(spec.matchesTitle(""))
    }
}
