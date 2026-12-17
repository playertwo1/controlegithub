package com.playertwo.controlegithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubPaginationStateTest {
    private val testDispatchers =
        PagedListDispatchers(
            io = Dispatchers.Unconfined,
            state = Dispatchers.Unconfined,
        )

    private class FakePager(
        private val onLoad: () -> PagedFetchResult<String>,
    ) {
        var cancelled: Boolean = false
        var summary: String? = null

        fun loadNext(): PagedFetchResult<String> = onLoad()

        fun cancel() {
            cancelled = true
        }
    }

    @Test
    fun transitionsThroughLoadedRateLimitedAndFailed() =
        runBlocking {
            val responses =
                ArrayDeque(
                    listOf(
                        PagedFetchResult.Loaded(
                            items = listOf("a", "b"),
                            hasNext = true,
                            isOfflineCache = true,
                            cachedAtMillis = 1234L,
                            limited = true,
                            incomplete = true,
                        ),
                        PagedFetchResult.RateLimited(
                            items = listOf("a", "b"),
                            retryAtEpochMillis = 9999L,
                        ),
                        PagedFetchResult.Failed(
                            items = listOf("a", "b"),
                            message = "Falha de rede",
                            error = GitHubHttpError.NETWORK,
                        ),
                    ),
                )
            var loadedHookSummary: String? = null
            val pager =
                FakePager {
                    responses.removeFirst()
                }.apply { summary = "success" }
            val state =
                PagedListState(
                    loadPage = FakePager::loadNext,
                    cancelPager = FakePager::cancel,
                    config = PagedListConfig(hooks = PagedListHooks(onLoaded = { loadedHookSummary = it.summary })),
                    dispatchers = testDispatchers,
                )
            state.attachPager(pager)

            state.loadNext()
            assertEquals(listOf("a", "b"), state.items)
            assertTrue(state.hasNext)
            assertTrue(state.loaded)
            assertFalse(state.loading)
            assertTrue(state.isOfflineCache)
            assertEquals(1234L, state.cachedAtMillis)
            assertTrue(state.limited)
            assertTrue(state.incomplete)
            assertFalse(state.retryPending)
            assertNull(state.errorMessage)
            assertEquals("success", loadedHookSummary)

            state.loadNext()
            assertEquals(9999L, state.retryAt)
            assertEquals(GitHubHttpError.RATE_LIMITED.userMessage, state.errorMessage)
            assertTrue(state.retryPending)
            assertFalse(state.loading)

            state.loadNext()
            assertNull(state.retryAt)
            assertEquals("Falha de rede", state.errorMessage)
            assertTrue(state.retryPending)
            assertFalse(state.loading)
        }

    @Test
    fun preservesNonEmptyItemsOnRateLimitedAndFailedWhenEnabled() =
        runBlocking {
            val responses =
                ArrayDeque(
                    listOf(
                        PagedFetchResult.Loaded(items = listOf("existing"), hasNext = true),
                        PagedFetchResult.RateLimited(items = emptyList(), retryAtEpochMillis = 5000L),
                        PagedFetchResult.Failed(
                            items = emptyList(),
                            message = "Erro",
                            error = GitHubHttpError.SERVER,
                        ),
                    ),
                )
            val pager = FakePager { responses.removeFirst() }
            val state =
                PagedListState(
                    loadPage = FakePager::loadNext,
                    cancelPager = FakePager::cancel,
                    config = PagedListConfig(preserveItemsOnError = true),
                    dispatchers = testDispatchers,
                )
            state.attachPager(pager)

            state.loadNext()
            assertEquals(listOf("existing"), state.items)

            state.loadNext()
            assertEquals(listOf("existing"), state.items)
            assertEquals(5000L, state.retryAt)

            state.loadNext()
            assertEquals(listOf("existing"), state.items)
            assertEquals("Erro", state.errorMessage)
        }

    @Test
    fun reportsUnauthorizedOnlyOncePerKeyAndMapsCustomErrors() =
        runBlocking {
            var unauthorizedCount = 0
            val pager =
                FakePager {
                    PagedFetchResult.Failed(
                        items = emptyList(),
                        message = "raw unauthorized",
                        error = GitHubHttpError.UNAUTHORIZED,
                    )
                }
            val state =
                PagedListState(
                    loadPage = FakePager::loadNext,
                    cancelPager = FakePager::cancel,
                    config =
                        PagedListConfig(
                            unauthorizedOnceKey = "token-1",
                            hooks =
                                PagedListHooks(
                                    mapErrorMessage = { error, message ->
                                        if (error == GitHubHttpError.UNAUTHORIZED) null else message
                                    },
                                    onUnauthorized = { unauthorizedCount++ },
                                ),
                        ),
                    dispatchers = testDispatchers,
                )
            state.attachPager(pager)

            state.loadNext()
            state.loadNext()
            assertEquals(1, unauthorizedCount)
            assertNull(state.errorMessage)
            assertFalse(state.retryPending)

            state.updateConfiguration(
                loadPage = FakePager::loadNext,
                cancelPager = FakePager::cancel,
                config =
                    PagedListConfig(
                        unauthorizedOnceKey = "token-2",
                        hooks = PagedListHooks(onUnauthorized = { unauthorizedCount++ }),
                    ),
            )
            state.loadNext()
            assertEquals(2, unauthorizedCount)
        }

    @Test
    fun ignoresStalePagerResponseAndCancelsSupersededPager() =
        runBlocking {
            val firstStarted = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val firstPager =
                FakePager {
                    firstStarted.complete(Unit)
                    runBlocking { releaseFirst.await() }
                    PagedFetchResult.Loaded(items = listOf("stale"), hasNext = false)
                }
            val secondPager =
                FakePager {
                    PagedFetchResult.Loaded(items = listOf("fresh"), hasNext = false)
                }
            val state =
                PagedListState(
                    loadPage = FakePager::loadNext,
                    cancelPager = FakePager::cancel,
                    dispatchers =
                        PagedListDispatchers(
                            io = Dispatchers.Default,
                            state = Dispatchers.Unconfined,
                        ),
                )
            state.attachPager(firstPager)

            val staleJob = async { state.loadNext() }
            firstStarted.await()

            state.reset(secondPager)
            assertTrue(firstPager.cancelled)
            state.loadNext()
            assertEquals(listOf("fresh"), state.items)

            releaseFirst.complete(Unit)
            staleJob.await()
            assertEquals(listOf("fresh"), state.items)
            assertFalse(state.loading)
        }

    @Test
    fun adaptsAllFourDomainPageResultTypes() {
        val standard =
            GitHubPageResult
                .Loaded(listOf("x"), hasNext = true, isOfflineCache = true, cachedAtMillis = 42L)
                .toPagedFetchResult() as PagedFetchResult.Loaded
        assertEquals(listOf("x"), standard.items)
        assertTrue(standard.hasNext)
        assertTrue(standard.isOfflineCache)
        assertEquals(42L, standard.cachedAtMillis)

        val pr =
            GitHubPullRequestPageResult
                .Loaded(
                    GitHubPullRequestPage(
                        items = emptyList(),
                        hasNext = false,
                        totalCount = 1_000,
                        incomplete = false,
                    ),
                ).toPagedFetchResult() as PagedFetchResult.Loaded
        assertTrue(pr.incomplete)

        val files =
            GitHubPullRequestFilesPageResult
                .Loaded(GitHubPullRequestFilesPage(emptyList(), hasNext = false, limited = true))
                .toPagedFetchResult() as PagedFetchResult.Loaded
        assertTrue(files.limited)

        val limited =
            GitHubLimitedPageResult
                .Loaded(GitHubLimitedPage(listOf("check"), hasNext = true, limited = true))
                .toPagedFetchResult() as PagedFetchResult.Loaded
        assertEquals(listOf("check"), limited.items)
        assertTrue(limited.limited)
    }

    @Test
    fun loadInitialIfNeededLoadsOncePerPagerAndSkipsAfterLoadOrError() =
        runBlocking {
            var firstPagerCalls = 0
            val firstPager =
                FakePager {
                    firstPagerCalls++
                    PagedFetchResult.Loaded(items = listOf("page-$firstPagerCalls"), hasNext = true)
                }
            var errorPagerCalls = 0
            val errorPager =
                FakePager {
                    errorPagerCalls++
                    PagedFetchResult.Failed(
                        items = emptyList(),
                        message = "Erro de rede",
                        error = GitHubHttpError.NETWORK,
                    )
                }
            val state =
                PagedListState(
                    loadPage = FakePager::loadNext,
                    cancelPager = FakePager::cancel,
                    dispatchers = testDispatchers,
                )
            state.attachPager(firstPager)

            state.loadInitialIfNeeded()
            state.loadInitialIfNeeded()
            assertEquals(1, firstPagerCalls)
            assertEquals(listOf("page-1"), state.items)
            assertTrue(state.hasNext)

            state.loadNext()
            assertEquals(2, firstPagerCalls)
            assertEquals(listOf("page-2"), state.items)

            state.reset(errorPager)
            state.loadInitialIfNeeded()
            state.loadInitialIfNeeded()
            assertEquals(1, errorPagerCalls)
            assertEquals("Erro de rede", state.errorMessage)
        }
}
