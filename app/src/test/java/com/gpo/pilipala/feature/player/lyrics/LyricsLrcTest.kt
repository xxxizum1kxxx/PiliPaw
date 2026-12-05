package com.gpo.pilipala.feature.player.lyrics

import com.gpo.pilipala.feature.player.SubtitleLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LyricsLrcTest {
    @Test
    fun parseHandlesVariableFractionalDigits() {
        val raw = """
            [00:12.3]tenths
            [00:15.34]centis
            [00:18.345]millis
            [00:21.3456]four digits
        """.trimIndent()

        val lines = Lrc.parse(raw)
        assertEquals(
            listOf(
                SubtitleLine(12_300L, 15_340L, "tenths"),
                SubtitleLine(15_340L, 18_345L, "centis"),
                SubtitleLine(18_345L, 21_345L, "millis"),
                SubtitleLine(21_345L, 29_345L, "four digits"),
            ),
            lines,
        )
    }

    @Test
    fun parseSortsMultiTimestampAndOutOfOrderLines() {
        val raw = """
            [00:10.00][01:00.00]Chorus
            [00:05.00]Intro
        """.trimIndent()

        val lines = Lrc.parse(raw)
        assertEquals(
            listOf(
                SubtitleLine(5_000L, 10_000L, "Intro"),
                SubtitleLine(10_000L, 60_000L, "Chorus"),
                SubtitleLine(60_000L, 68_000L, "Chorus"),
            ),
            lines,
        )
    }

    @Test
    fun normalizeNetEaseLyricHandlesHeaderBeforeJsonLines() {
        val raw = """
            [by:test]
            {"t":12345,"c":[{"tx":"hello"},{"tx":" world"}]}
            [00:20.00]next
        """.trimIndent()

        val normalized = LyricsSearch.normalizeNetEaseLyric(raw)
        assertNotNull(normalized)
        val parsed = Lrc.parse(normalized!!)
        assertEquals(
            listOf(
                SubtitleLine(12_340L, 20_000L, "hello world"),
                SubtitleLine(20_000L, 28_000L, "next"),
            ),
            parsed,
        )
    }

    @Test
    fun rankLyricCandidatesPinsFirstBatchMatchesAndInterleavesRest() {
        fun cand(source: LyricSource, id: String, durationMs: Long) = LyricCandidate(
            source = source,
            id = id,
            title = id,
            artist = "artist",
            album = "album",
            durationMs = durationMs,
        )

        val q1 = cand(LyricSource.QQ, "q1", 200_000L) // matches 201_000
        val q2 = cand(LyricSource.QQ, "q2", 180_000L)
        val q3 = cand(LyricSource.QQ, "q3", 190_000L)
        val n1 = cand(LyricSource.NetEase, "n1", 202_000L) // matches 201_000
        val n2 = cand(LyricSource.NetEase, "n2", 250_000L)

        // Both batches present, first batch already had q1 as Tier 0 match: q1 stays pinned at 0.
        assertEquals(
            listOf(q1, n1, q2, n2, q3),
            rankLyricCandidates(listOf(listOf(q1, q2, q3), listOf(n1, n2)), durationMs = 201_000L),
        )

        // First batch had no match, second batch brings n1 match: n1 promotes to 0, non-matches interleave.
        assertEquals(
            listOf(n1, q2, n2, q3),
            rankLyricCandidates(listOf(listOf(q2, q3), listOf(n1, n2)), durationMs = 201_000L),
        )

        // Deduplicates duplicate (source, id) entries.
        assertEquals(
            listOf(q1, q2),
            rankLyricCandidates(listOf(listOf(q1, q2), listOf(q1)), durationMs = 201_000L),
        )
    }
}
