package com.gpo.pilipala.feature.library

import com.gpo.pilipala.core.net.BiliException
import com.gpo.pilipala.ui.components.Page
import com.gpo.pilipala.ui.components.Pager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavDeleteTest {
    private fun sampleFolders() = listOf(
        FavFolder(id = 1L, attr = 0, title = "默认收藏夹", cover = ""),
        FavFolder(id = 2L, attr = 2, title = "待删收藏夹", cover = ""),
        FavFolder(id = 3L, attr = 2, title = "保留收藏夹", cover = ""),
    )

    private suspend fun seedPager(vmScope: CoroutineScope): Pager<FavFolder> {
        val pager = Pager(vmScope, dedupKey = { it.id }) {
            Page(sampleFolders(), hasMore = false)
        }
        pager.refresh()
        withTimeout(5_000) {
            while (pager.initialLoading || pager.isRefreshing) {
                delay(10)
            }
        }
        return pager
    }

    @Test
    fun deleteRemovesFolderFromPagerAndDoesNotToastError() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pager = seedPager(vmScope)
            val toasts = mutableListOf<String>()

            runCatching {
                deleteFavFolder(vmScope, pager, folderId = 2L) {}
            }.onSuccess {
                toasts.add("已删除")
            }.toastFailure { toasts.add(it) }

            assertEquals(listOf(1L, 3L), pager.items.map { it.id })
            assertEquals(listOf("已删除"), toasts)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun callerCancellationStillUpdatesPagerAndRethrowsWithoutErrorToast() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pager = seedPager(vmScope)
            val requestStarted = CompletableDeferred<Unit>()
            val allowFinish = CompletableDeferred<Unit>()
            val toasts = mutableListOf<String>()
            var rethrownCancellation = false

            val callerJob = launch(Dispatchers.Default) {
                try {
                    runCatching {
                        deleteFavFolder(vmScope, pager, folderId = 2L) {
                            requestStarted.complete(Unit)
                            allowFinish.await()
                        }
                    }.onSuccess {
                        toasts.add("已删除")
                    }.toastFailure {
                        toasts.add(it)
                    }
                } catch (_: CancellationException) {
                    rethrownCancellation = true
                }
            }

            requestStarted.await()
            // Simulate ConfirmDialog / Tab leaving composition while request is in flight.
            callerJob.cancel()
            callerJob.join()

            allowFinish.complete(Unit)
            withTimeout(5_000) {
                while (pager.items.any { it.id == 2L }) {
                    delay(10)
                }
            }

            assertTrue(rethrownCancellation)
            assertTrue(toasts.isEmpty())
            assertEquals(listOf(1L, 3L), pager.items.map { it.id })
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun deleteFailureKeepsPagerItemsAndToastsError() = runBlocking {
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pager = seedPager(vmScope)
            val toasts = mutableListOf<String>()

            runCatching {
                deleteFavFolder(vmScope, pager, folderId = 2L) {
                    throw BiliException(-400, "删除失败")
                }
            }.onSuccess {
                toasts.add("已删除")
            }.toastFailure { toasts.add(it) }

            assertEquals(listOf(1L, 2L, 3L), pager.items.map { it.id })
            assertEquals(listOf("删除失败"), toasts)
        } finally {
            vmScope.cancel()
        }
    }
}
