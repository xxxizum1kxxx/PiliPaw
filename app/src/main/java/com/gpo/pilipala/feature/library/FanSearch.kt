package com.gpo.pilipala.feature.library

import com.gpo.pilipala.ui.components.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val FANS_PAGE_SIZE = 50
private const val MAX_SCAN_PAGES = 5
private const val MIN_MATCHES = 10

internal data class FansPage(val users: List<LibUser>, val total: Int) {
    fun hasMore(pn: Int) = when {
        users.isEmpty() -> false
        total > 0 -> pn * FANS_PAGE_SIZE < total
        else -> users.size >= FANS_PAGE_SIZE
    }
}

internal data class FanMatches(
    val users: List<LibUser> = emptyList(),
    val checked: Int = 0,
    val hasMore: Boolean = true,
    val loading: Boolean = true,
    val error: String? = null,
)

/** One cache per screen. Browsing and searching share page boundaries and in-flight reads. */
internal class FansPageCache(
    private val fetch: suspend (pn: Int, size: Int) -> FansPage,
) {
    private val mutex = Mutex()
    private val pages = mutableMapOf<Int, FansPage>()

    private suspend fun page(pn: Int, refresh: Boolean = false): FansPage = mutex.withLock {
        if (!refresh) pages[pn]?.let { return it }
        val page = fetch(pn, FANS_PAGE_SIZE)
        currentCoroutineContext().ensureActive()
        // A failed refresh leaves the previous list and its continuation intact.
        if (refresh) pages.clear()
        pages[pn] = page
        page
    }

    suspend fun browse(pn: Int) = page(pn, refresh = pn == 1)

    // An empty *match* batch is not an empty API page. Only the latter ends pagination.
    fun search(keyword: String, more: Boolean): Flow<FanMatches> = flow {
        val seen = mutableSetOf<Long>()
        val matches = mutableListOf<LibUser>()
        var hasMore = true
        var total = 0
        var pn = 1
        fun add(page: FansPage) {
            for (user in page.users) {
                if (!seen.add(user.mid)) continue
                if (user.name.contains(keyword, ignoreCase = true) || user.mid.toString() == keyword) {
                    matches += user
                }
            }
            total = page.total
            hasMore = page.hasMore(pn)
            pn++
        }
        fun result(loading: Boolean) = FanMatches(matches.toList(), seen.size, hasMore, loading)

        mutex.withLock {
            while (hasMore) add(pages[pn] ?: break)
        }
        val smallList = total in 1..(FANS_PAGE_SIZE * MAX_SCAN_PAGES)
        val shouldScan = hasMore && (more || smallList || matches.size < MIN_MATCHES)
        emit(result(loading = shouldScan))
        if (!shouldScan) return@flow
        for (i in 1..MAX_SCAN_PAGES) {
            currentCoroutineContext().ensureActive()
            val next = try {
                page(pn)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(result(loading = false).copy(error = e.friendlyMessage()))
                return@flow
            }
            add(next)
            emit(result(loading = hasMore && i < MAX_SCAN_PAGES))
            if (!hasMore) break
        }
    }.flowOn(Dispatchers.Default)
}
