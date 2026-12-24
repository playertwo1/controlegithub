package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class SessionCleanupTest {
    @Test
    fun sessionExpiredClearsAllFivePerAccountStoresAndRespectsFavoriteLock() =
        runBlocking {
            val fixture = CleanupFixture.populated()
            val writeGate = CompletableDeferred<Unit>()
            val writeStarted = CompletableDeferred<Unit>()

            val lockHolder =
                launch {
                    fixture.favoriteOperations.withLock {
                        writeStarted.complete(Unit)
                        writeGate.await()
                        fixture.favoritesStore.setFavorite("octocat", 99L, true)
                    }
                }
            writeStarted.await()

            val cleanupJob =
                async {
                    fixture.cleanup.clearOnSessionExpired(
                        login = "octocat",
                        ioDispatcher = Dispatchers.Unconfined,
                        draftWriter = fixture.draftWriter,
                    )
                }
            assertFalse(cleanupJob.isCompleted)
            writeGate.complete(Unit)
            lockHolder.join()
            cleanupJob.await()

            assertTrue(AccountCacheWriteBarrier.isClosed("octocat"))

            assertNull(fixture.cacheStore.get("octocat", "/user"))
            assertNull(fixture.draftStore.load("octocat|issue|1"))
            assertTrue(fixture.recentStore.load("octocat").isEmpty())
            assertTrue(fixture.kanbanStore.load("octocat").isEmpty())
            assertTrue(fixture.favoritesStore.load("octocat").isEmpty())

            assertNotNull(fixture.cacheStore.get("other", "/user"))
            assertEquals("other draft", fixture.draftStore.load("other|issue|1"))
            assertEquals(1, fixture.recentStore.load("other").size)
            assertEquals(mapOf("other/repo#2" to KanbanColumn.IN_REVIEW), fixture.kanbanStore.load("other"))
            assertEquals(setOf(202L), fixture.favoritesStore.load("other"))
        }

    @Test
    fun sessionExpiredContinuesClearingRemainingStoresWhenOneFails() =
        runBlocking {
            val fixture = CleanupFixture.populated()
            fixture.cacheStore.clearFailure = IOException("cache disk error")
            fixture.draftStore.clearFailure = IOException("draft disk error")

            fixture.cleanup.clearOnSessionExpired(
                login = "octocat",
                ioDispatcher = Dispatchers.Unconfined,
                draftWriter = fixture.draftWriter,
            )

            assertTrue(AccountCacheWriteBarrier.isClosed("octocat"))
            assertTrue(fixture.cacheStore.wasClosedAtClear)

            assertTrue(fixture.recentStore.load("octocat").isEmpty())
            assertTrue(fixture.kanbanStore.load("octocat").isEmpty())
            assertTrue(fixture.favoritesStore.load("octocat").isEmpty())
        }

    @Test
    fun manualLogoutFailurePreservesLocalDraftsCachesAndBackgroundWork() =
        runBlocking {
            val fixture = CleanupFixture.populated()
            var backgroundCancelled = false

            val result =
                fixture.cleanup.logoutWithDeferredCleanup(
                    login = "octocat",
                    logout = { throw IOException("keystore clear failed") },
                    cancelBackgroundWork = { backgroundCancelled = true },
                    ioDispatcher = Dispatchers.Unconfined,
                    draftWriter = fixture.draftWriter,
                )

            assertEquals(FavoriteLogoutResult.SESSION_NOT_CLOSED, result)
            assertFalse(AccountCacheWriteBarrier.isClosed("octocat"))
            assertFalse(backgroundCancelled)
            assertNotNull(fixture.cacheStore.get("octocat", "/user"))
            assertEquals("unsaved draft", fixture.draftStore.load("octocat|issue|1"))
            assertEquals(1, fixture.recentStore.load("octocat").size)
            assertEquals(0, fixture.recentStore.clearCount)
            assertEquals(mapOf("octocat/repo#1" to KanbanColumn.IN_PROGRESS), fixture.kanbanStore.load("octocat"))
            assertEquals(setOf(101L), fixture.favoritesStore.load("octocat"))
        }

    @Test
    fun manualLogoutFavoritesFailurePreservesAllStoresAndBackgroundWork() =
        runBlocking {
            val fixture = CleanupFixture.populated()
            fixture.favoritesStore.clearFailure = IOException("favorites clear failed")
            var logoutCalled = false
            var backgroundCancelled = false

            val result =
                fixture.cleanup.logoutWithDeferredCleanup(
                    login = "octocat",
                    logout = { logoutCalled = true },
                    cancelBackgroundWork = { backgroundCancelled = true },
                    ioDispatcher = Dispatchers.Unconfined,
                    draftWriter = fixture.draftWriter,
                )

            assertEquals(FavoriteLogoutResult.FAVORITES_NOT_CLEARED, result)
            assertFalse(AccountCacheWriteBarrier.isClosed("octocat"))
            assertFalse(logoutCalled)
            assertFalse(backgroundCancelled)
            assertNotNull(fixture.cacheStore.get("octocat", "/user"))
            assertEquals("unsaved draft", fixture.draftStore.load("octocat|issue|1"))
            assertEquals(0, fixture.recentStore.clearCount)
            assertEquals(setOf(101L), fixture.favoritesStore.load("octocat"))
        }

    @Test
    fun manualLogoutSuccessClearsRecentRepositoriesOnceAndAllOtherStoresAfterLogout() =
        runBlocking {
            val fixture = CleanupFixture.populated()

            val result =
                fixture.cleanup.logoutWithDeferredCleanup(
                    login = "octocat",
                    logout = { fixture.events += "logout" },
                    cancelBackgroundWork = { fixture.events += "cancelBackgroundWork" },
                    ioDispatcher = Dispatchers.Unconfined,
                    draftWriter = fixture.draftWriter,
                )

            assertEquals(FavoriteLogoutResult.LOGGED_OUT, result)
            assertTrue(AccountCacheWriteBarrier.isClosed("octocat"))
            assertTrue(fixture.cacheStore.wasClosedAtClear)
            assertEquals(1, fixture.recentStore.clearCount)
            assertNull(fixture.cacheStore.get("octocat", "/user"))
            assertNull(fixture.draftStore.load("octocat|issue|1"))
            assertTrue(fixture.recentStore.load("octocat").isEmpty())
            assertTrue(fixture.kanbanStore.load("octocat").isEmpty())
            assertTrue(fixture.favoritesStore.load("octocat").isEmpty())

            val logoutIndex = fixture.events.indexOf("logout")
            assertTrue(logoutIndex >= 0)
            assertTrue(fixture.events.indexOf("favorites.clear") < logoutIndex)
            assertTrue(fixture.events.indexOf("cancelBackgroundWork") > logoutIndex)
            assertTrue(fixture.events.indexOf("cache.clear") > logoutIndex)
            assertTrue(fixture.events.indexOf("drafts.clear") > logoutIndex)
            assertTrue(fixture.events.indexOf("kanban.clear") > logoutIndex)
            assertTrue(fixture.events.indexOf("recents.clear") > logoutIndex)
        }

    @Test
    fun manualLogoutPostCleanupContinuesWhenOneStoreFails() =
        runBlocking {
            val fixture = CleanupFixture.populated()
            fixture.cacheStore.clearFailure = IOException("cache error")

            val result =
                fixture.cleanup.logoutWithDeferredCleanup(
                    login = "octocat",
                    logout = {},
                    cancelBackgroundWork = {},
                    ioDispatcher = Dispatchers.Unconfined,
                    draftWriter = fixture.draftWriter,
                )

            assertEquals(FavoriteLogoutResult.LOGGED_OUT, result)
            assertTrue(AccountCacheWriteBarrier.isClosed("octocat"))
            assertNull(fixture.draftStore.load("octocat|issue|1"))
            assertTrue(fixture.kanbanStore.load("octocat").isEmpty())
            assertTrue(fixture.recentStore.load("octocat").isEmpty())
            assertEquals(1, fixture.recentStore.clearCount)
            assertTrue(fixture.favoritesStore.load("octocat").isEmpty())
        }

    @Test
    fun sessionExpiredPropagatesCancellationException() =
        runBlocking {
            val fixture = CleanupFixture.populated()
            fixture.kanbanStore.clearFailure = CancellationException("activity destroyed")
            var cancelled = false

            try {
                fixture.cleanup.clearOnSessionExpired(
                    login = "octocat",
                    ioDispatcher = Dispatchers.Unconfined,
                    draftWriter = fixture.draftWriter,
                )
            } catch (_: CancellationException) {
                cancelled = true
            }

            assertTrue(cancelled)
        }

    @Test
    fun manualLogoutPropagatesCancellationFromLogoutAndPostCleanup() =
        runBlocking {
            val logoutCancelFixture = CleanupFixture.populated()
            var backgroundCancelled = false
            var logoutCancelled = false

            try {
                logoutCancelFixture.cleanup.logoutWithDeferredCleanup(
                    login = "octocat",
                    logout = { throw CancellationException("logout cancelled") },
                    cancelBackgroundWork = { backgroundCancelled = true },
                    ioDispatcher = Dispatchers.Unconfined,
                    draftWriter = logoutCancelFixture.draftWriter,
                )
            } catch (_: CancellationException) {
                logoutCancelled = true
            }

            assertTrue(logoutCancelled)
            assertFalse(backgroundCancelled)
            assertEquals(setOf(101L), logoutCancelFixture.favoritesStore.load("octocat"))
            assertEquals("unsaved draft", logoutCancelFixture.draftStore.load("octocat|issue|1"))

            val postCleanupCancelFixture = CleanupFixture.populated()
            postCleanupCancelFixture.recentStore.clearFailure = CancellationException("post cleanup cancelled")
            var postCleanupCancelled = false

            try {
                postCleanupCancelFixture.cleanup.logoutWithDeferredCleanup(
                    login = "octocat",
                    logout = {},
                    cancelBackgroundWork = {},
                    ioDispatcher = Dispatchers.Unconfined,
                    draftWriter = postCleanupCancelFixture.draftWriter,
                )
            } catch (_: CancellationException) {
                postCleanupCancelled = true
            }

            assertTrue(postCleanupCancelled)
        }

    @Test
    fun runCancellableIgnoringFailureSwallowsIoExceptionAndRethrowsCancellation() =
        runBlocking {
            runCancellableIgnoringFailure {
                throw IOException("non-fatal")
            }

            var cancelled = false
            try {
                runCancellableIgnoringFailure {
                    throw CancellationException("fatal cancellation")
                }
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
        }

    private class CleanupFixture {
        val events = mutableListOf<String>()
        val cacheStore = RecordingCacheStore(events)
        val draftStore = RecordingDraftStore(events)
        val recentStore = RecordingRecentRepositoriesStore(events)
        val kanbanStore = RecordingKanbanStore(events)
        val favoritesStore = RecordingFavoritesStore(events)
        val favoriteOperations = Mutex()
        val draftWriter = MarkdownDraftWriter()
        val cleanup =
            SessionCleanup(
                cacheStore = cacheStore,
                draftStore = draftStore,
                recentRepositoriesStore = recentStore,
                kanbanStore = kanbanStore,
                favoritesStore = favoritesStore,
                favoriteOperations = favoriteOperations,
            )

        companion object {
            suspend fun populated(): CleanupFixture {
                val fixture = CleanupFixture()
                AccountCacheWriteBarrier.reopen("octocat")
                AccountCacheWriteBarrier.reopen("other")
                fixture.cacheStore.put("octocat", "/user", """{"login":"octocat"}""")
                fixture.cacheStore.put("other", "/user", """{"login":"other"}""")
                fixture.draftStore.save("octocat|issue|1", "unsaved draft")
                fixture.draftStore.save("other|issue|1", "other draft")
                fixture.recentStore.recordVisit(
                    "octocat",
                    RecentRepositoryEntry(1L, "octocat", "repo", "octocat/repo"),
                )
                fixture.recentStore.recordVisit(
                    "other",
                    RecentRepositoryEntry(2L, "other", "repo", "other/repo"),
                )
                fixture.kanbanStore.setColumn("octocat", "octocat/repo#1", KanbanColumn.IN_PROGRESS)
                fixture.kanbanStore.setColumn("other", "other/repo#2", KanbanColumn.IN_REVIEW)
                fixture.favoritesStore.setFavorite("octocat", 101L, true)
                fixture.favoritesStore.setFavorite("other", 202L, true)
                return fixture
            }
        }
    }

    private class RecordingCacheStore(
        private val events: MutableList<String>,
    ) : GitHubCacheStore {
        private val entries = mutableMapOf<Pair<String, String>, CachedResponse>()
        var clearFailure: Throwable? = null
        var wasClosedAtClear = false

        override fun get(
            accountLogin: String,
            resourceKey: String,
        ): CachedResponse? = entries[accountLogin to resourceKey]

        override fun put(
            accountLogin: String,
            resourceKey: String,
            payload: String,
            statusCode: Int,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            entries[accountLogin to resourceKey] =
                CachedResponse(
                    accountLogin = accountLogin,
                    resourceKey = resourceKey,
                    payload = payload,
                    statusCode = statusCode,
                    createdAtMillis = 0L,
                    expiresAtMillis = ttlMillis,
                    etag = etag,
                )
            return true
        }

        override fun updateTimestamp(
            accountLogin: String,
            resourceKey: String,
            revalidatedAtMillis: Long,
            ttlMillis: Long,
            etag: String?,
        ): Boolean = true

        override fun clear(accountLogin: String): Boolean {
            events += "cache.clear"
            wasClosedAtClear = AccountCacheWriteBarrier.isClosed(accountLogin)
            clearFailure?.let { throw it }
            entries.keys
                .filter { it.first == accountLogin }
                .toList()
                .forEach(entries::remove)
            return true
        }

        override fun clearAll(): Boolean {
            entries.clear()
            return true
        }
    }

    private class RecordingDraftStore(
        private val events: MutableList<String>,
    ) : MarkdownDraftStore {
        private val values = mutableMapOf<String, String>()
        var clearFailure: Throwable? = null

        override suspend fun load(key: String): String? = values[key]

        override suspend fun save(
            key: String,
            text: String,
        ) {
            values[key] = text
        }

        override suspend fun delete(key: String) {
            values.remove(key)
        }

        override suspend fun clearAccount(account: String) {
            events += "drafts.clear"
            clearFailure?.let { throw it }
            val prefix = "${account.lowercase(java.util.Locale.ROOT)}|"
            values.keys
                .filter { it.startsWith(prefix) }
                .toList()
                .forEach(values::remove)
        }
    }

    private class RecordingRecentRepositoriesStore(
        private val events: MutableList<String>,
    ) : RecentRepositoriesStore {
        private val delegate = InMemoryRecentRepositoriesStore()
        var clearCount: Int = 0
        var clearFailure: Throwable? = null

        override suspend fun load(accountLogin: String): List<RecentRepositoryEntry> = delegate.load(accountLogin)

        override suspend fun recordVisit(
            accountLogin: String,
            entry: RecentRepositoryEntry,
        ): List<RecentRepositoryEntry> = delegate.recordVisit(accountLogin, entry)

        override suspend fun clear(accountLogin: String) {
            events += "recents.clear"
            clearCount++
            clearFailure?.let { throw it }
            delegate.clear(accountLogin)
        }
    }

    private class RecordingKanbanStore(
        private val events: MutableList<String>,
    ) : KanbanStore {
        private val columns = mutableMapOf<String, MutableMap<String, KanbanColumn>>()
        var clearFailure: Throwable? = null

        override suspend fun load(accountLogin: String): Map<String, KanbanColumn> {
            val current = columns[accountLogin].orEmpty()
            return current.toMap()
        }

        override suspend fun setColumn(
            accountLogin: String,
            issueIdentity: String,
            column: KanbanColumn,
        ): Map<String, KanbanColumn> {
            val map = columns.getOrPut(accountLogin) { mutableMapOf() }
            map[issueIdentity] = column
            return map.toMap()
        }

        override suspend fun clear(accountLogin: String) {
            events += "kanban.clear"
            clearFailure?.let { throw it }
            columns.remove(accountLogin)
        }
    }

    private class RecordingFavoritesStore(
        private val events: MutableList<String>,
    ) : RepositoryFavoritesStore {
        private val byAccount = mutableMapOf<String, MutableSet<Long>>()
        var clearFailure: Throwable? = null

        override suspend fun load(accountLogin: String): Set<Long> = byAccount[accountLogin].orEmpty().toSet()

        override suspend fun setFavorite(
            accountLogin: String,
            repositoryId: Long,
            favorite: Boolean,
        ): Set<Long> {
            val set = byAccount.getOrPut(accountLogin) { mutableSetOf() }
            if (favorite) set += repositoryId else set -= repositoryId
            return set.toSet()
        }

        override suspend fun clear(accountLogin: String) {
            events += "favorites.clear"
            clearFailure?.let { throw it }
            byAccount.remove(accountLogin)
        }
    }
}
