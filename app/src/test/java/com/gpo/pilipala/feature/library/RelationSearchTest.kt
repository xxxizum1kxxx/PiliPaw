package com.gpo.pilipala.feature.library

import com.gpo.pilipala.core.net.BiliJson
import com.gpo.pilipala.core.net.asObj
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelationSearchTest {
    private fun user(id: Int, name: String = "user$id") = LibUser(id.toLong(), name, "", "signature")
    private fun page(pn: Int, total: Int): FansPage {
        val first = (pn - 1) * 50 + 1
        return FansPage((first..minOf(first + 49, total)).map { user(it) }, total)
    }

    @Test
    fun onlyTheSignedInOwnerCanSearch() {
        assertTrue(canSearchRelations(42, 42, true))
        assertFalse(canSearchRelations(42, 7, true))
        assertFalse(canSearchRelations(42, 42, false))
        assertFalse(canSearchRelations(0, 0, true))
        assertFalse(canSearchRelations(-1, -1, true))
    }

    @Test
    fun followingSearchStripsHighlightsAndPreservesMutualStatus() = runBlocking {
        val data = BiliJson.parseToJsonElement(
            """{"list":[{"mid":"42","uname":"小<em>Bili</em>","attribute":6}],"total":1}"""
        ).asObj
        val result = followingSearchPage(data, 1)
        val match = result.items.single()
        assertEquals("小Bili", match.name)
        assertEquals(42L, match.mid)
        assertTrue(RelationState(this).isMutual(match))
        assertFalse(result.hasMore)
        assertNull(result.nextCursor)
    }

    @Test
    fun followingSearchPaginatesUntilTotalOrShortPage() {
        val list = (1..20).joinToString { """{"mid":$it}""" }
        val data = BiliJson.parseToJsonElement("""{"list":[$list],"total":40}""").asObj
        assertEquals("2", followingSearchPage(data, 1).nextCursor)
        assertFalse(followingSearchPage(data, 2).hasMore)
        val unknown = BiliJson.parseToJsonElement("""{"list":[$list]}""").asObj
        assertTrue(followingSearchPage(unknown, 1).hasMore)
        assertFalse(followingSearchPage(null, 1).hasMore)
    }

    @Test
    fun matchNameIgnoringCaseOrExactUidButNotSignatureAndDeduplicate() = runBlocking {
        var requests = 0
        val cache = FansPageCache { _, _ ->
            requests++
            FansPage(listOf(user(12345, "小Bili"), user(12345, "重复")), 2)
        }
        assertEquals("小Bili", cache.search("小bi", false).last().users.single().name)
        assertEquals(12345L, cache.search("12345", false).last().users.single().mid)
        assertTrue(cache.search("1234", false).last().users.isEmpty())
        assertTrue(cache.search("signature", false).last().users.isEmpty())
        assertEquals(1, requests)
    }

    @Test
    fun browseAndSearchUseSamePageSizeAndReuseEachOthersPagesUntilRefresh() = runBlocking {
        val calls = mutableListOf<Int>()
        val cache = FansPageCache { pn, size ->
            assertEquals(50, size)
            calls += pn
            page(pn, 250)
        }
        cache.browse(1)
        cache.browse(2)
        val result = cache.search("user", false).last()
        assertFalse(result.hasMore)
        assertEquals((1L..250L).toList(), result.users.map { it.mid })
        assertEquals(101L, cache.browse(3).users.first().mid)
        assertEquals(250L, cache.search("250", false).last().users.single().mid)
        assertEquals(listOf(1, 2, 3, 4, 5), calls)
        cache.browse(1)
        cache.search("user250", false).last()
        assertEquals((1..5).toList() + (1..5).toList(), calls)
    }

    @Test
    fun sparseMatchesSurviveEmptyBatchesAndStopForExplicitContinuation() = runBlocking {
        val cache = FansPageCache { pn, _ -> page(pn, 751) }
        val first = cache.search("user751", false).last()
        assertTrue(first.users.isEmpty())
        assertTrue(first.hasMore)
        assertFalse(first.loading)
        assertEquals(250, first.checked)
        assertEquals(500, cache.search("user751", true).last().checked)
        assertEquals(750, cache.search("user751", true).last().checked)
        val last = cache.search("user751", true).last()
        assertFalse(last.hasMore)
        assertEquals(751L, last.users.single().mid)
    }

    @Test
    fun enoughCachedMatchesOnLargeAccountWaitForContinue() = runBlocking {
        val cache = FansPageCache { pn, _ -> page(pn, 1000) }
        cache.browse(1)
        assertEquals(50, cache.search("user", false).last().checked)
        assertEquals(300, cache.search("user", true).last().checked)
    }

    @Test
    fun shortPageWithKnownTotalDoesNotEndScanButEmptyPageDoes() = runBlocking {
        val cache = FansPageCache { pn, _ ->
            when (pn) {
                1 -> FansPage(listOf(user(1)), 2000)
                2 -> FansPage(listOf(user(51)), 2000)
                3 -> FansPage(emptyList(), 2000)
                else -> error("Unexpected page")
            }
        }
        val result = cache.search("user51", false).last()
        assertEquals(51L, result.users.single().mid)
        assertFalse(result.hasMore)
        assertNull(result.error)
        assertFalse(FansPage(listOf(user(1)), -1).hasMore(1))
        assertTrue(page(1, 50).copy(total = 0).hasMore(1))
    }

    @Test
    fun failedScanPreservesMatchesAndRetryBeginsAtFailedPage() = runBlocking {
        val calls = mutableListOf<Int>()
        val cache = FansPageCache { pn, _ ->
            calls += pn
            if (calls.size == 2) throw IOException("offline")
            page(pn, 80)
        }
        val failed = cache.search("user", false).last()
        assertEquals("offline", failed.error)
        assertEquals(50, failed.users.size)
        assertFalse(failed.loading)
        val retry = cache.search("user", true).last()
        assertEquals(80, retry.users.size)
        assertNull(retry.error)
        assertEquals(listOf(1, 2, 2), calls)
    }

    @Test
    fun simultaneousSearchWaitsForInFlightBrowse() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var requests = 0
        val cache = FansPageCache { _, _ ->
            requests++
            started.complete(Unit)
            release.await()
            page(1, 8)
        }
        val first = async { cache.browse(1) }
        started.await()
        val second = async { cache.search("user", false).last() }
        release.complete(Unit)
        assertEquals(first.await().users, second.await().users)
        assertEquals(1, requests)
    }

    @Test
    fun cancelledSearchDoesNotCacheTheFailedPage() = runBlocking {
        var requests = 0
        val cache = FansPageCache { pn, _ ->
            if (++requests == 1) throw CancellationException()
            page(pn, 1)
        }
        val result = runCatching { cache.search("user", false).last() }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(1, cache.search("user", false).last().checked)
        assertEquals(2, requests)
    }
}
