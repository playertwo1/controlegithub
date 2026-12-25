package com.playertwo.controlegithub

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GitHubSessionManagerConcurrencyTest {
    @Test
    fun logoutDuringRefreshDoesNotSaveRotatedCredentialsAndReturnsSignedOut() =
        runBlocking {
            val cache = RecordingCacheStore()
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 120_000, 900_000))
            val refreshStarted = CompletableDeferred<Unit>()
            val allowRefreshFinish = CompletableDeferred<Unit>()
            var loadCalls = 0
            val manager =
                GitHubSessionManager(
                    store = store,
                    refreshToken = {
                        refreshStarted.complete(Unit)
                        allowRefreshFinish.await()
                        OAuthTokenResult.Success(
                            SessionCredentials("rotated-access", "rotated-refresh", 500_000, 1_000_000),
                        )
                    },
                    loadUser = {
                        loadCalls++
                        success()
                    },
                    nowMillis = { 100_000 },
                    cacheStore = cache,
                    parseUser = { GitHubUser("octocat", "https://github.com/octocat") },
                )

            val restoreJob = async { manager.restore() }
            refreshStarted.await()
            manager.logout()
            allowRefreshFinish.complete(Unit)

            assertEquals(SessionRestoreResult.SignedOut, restoreJob.await())
            assertEquals(0, store.saveCalls)
            assertEquals(0, loadCalls)
            assertNull(store.value)
            assertNull(cache.get("octocat", "/user"))
        }

    @Test
    fun logoutDuringLoadUserDoesNotPersistProfileOrCacheUserAndReturnsSignedOut() =
        runBlocking {
            val cache = RecordingCacheStore()
            val store = FakeStore(SessionCredentials("access", "refresh", 200_000, 900_000))
            val loadStarted = CompletableDeferred<Unit>()
            val allowLoadFinish = CompletableDeferred<Unit>()
            val manager =
                GitHubSessionManager(
                    store = store,
                    refreshToken = { error("must not refresh") },
                    loadUser = {
                        loadStarted.complete(Unit)
                        allowLoadFinish.await()
                        success()
                    },
                    nowMillis = { 100_000 },
                    cacheStore = cache,
                    parseUser = { GitHubUser("octocat", "https://github.com/octocat") },
                )

            val restoreJob = async { manager.restore() }
            loadStarted.await()
            manager.logout()
            allowLoadFinish.complete(Unit)

            assertEquals(SessionRestoreResult.SignedOut, restoreJob.await())
            assertEquals(0, store.saveCalls)
            assertNull(store.value)
            assertNull(cache.get("octocat", "/user"))
        }

    @Test
    fun persistDuringRefreshDoesNotOverwriteNewSessionAndReturnsRetry() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 120_000, 900_000))
            val refreshStarted = CompletableDeferred<Unit>()
            val allowRefreshFinish = CompletableDeferred<Unit>()
            val manager =
                manager(
                    store = store,
                    now = 100_000,
                    refresh = {
                        refreshStarted.complete(Unit)
                        allowRefreshFinish.await()
                        OAuthTokenResult.Success(
                            SessionCredentials("stale-rotated", "stale-refresh", 500_000, 1_000_000),
                        )
                    },
                )
            val newSession =
                GitHubSession(
                    GitHubUser("new-user", "https://github.com/new-user"),
                    SessionCredentials("new-access", "new-refresh", 600_000, 1_200_000),
                )

            val restoreJob = async { manager.restore() }
            refreshStarted.await()
            manager.persist(newSession)
            allowRefreshFinish.complete(Unit)

            assertEquals(SessionRestoreResult.Retry, restoreJob.await())
            assertEquals(1, store.saveCalls)
            assertEquals(
                newSession.credentials.copy(userLogin = "new-user", userProfileUrl = "https://github.com/new-user"),
                store.value,
            )
        }

    @Test
    fun persistDuringReauthenticateDoesNotClearNewSessionAndReturnsRetry() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 120_000, 900_000))
            val refreshStarted = CompletableDeferred<Unit>()
            val allowRefreshFinish = CompletableDeferred<Unit>()
            val manager =
                manager(
                    store = store,
                    now = 100_000,
                    refresh = {
                        refreshStarted.complete(Unit)
                        allowRefreshFinish.await()
                        OAuthTokenResult.Failure(BAD_REFRESH_TOKEN)
                    },
                )
            val newSession =
                GitHubSession(
                    GitHubUser("new-user", "https://github.com/new-user"),
                    SessionCredentials("new-access", "new-refresh", 600_000, 1_200_000),
                )

            val restoreJob = async { manager.restore() }
            refreshStarted.await()
            manager.persist(newSession)
            allowRefreshFinish.complete(Unit)

            assertEquals(SessionRestoreResult.Retry, restoreJob.await())
            assertEquals(0, store.clearCalls)
            assertEquals(
                newSession.credentials.copy(userLogin = "new-user", userProfileUrl = "https://github.com/new-user"),
                store.value,
            )
        }

    @Test
    fun persistDuringUnauthorizedProfileLoadDoesNotRefreshOrClearNewSessionAndReturnsRetry() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 800_000, 900_000))
            val loadStarted = CompletableDeferred<Unit>()
            val allowLoadFinish = CompletableDeferred<Unit>()
            var refreshCalls = 0
            val manager =
                manager(
                    store = store,
                    now = 100_000,
                    refresh = {
                        refreshCalls++
                        OAuthTokenResult.Failure(BAD_REFRESH_TOKEN)
                    },
                    load = {
                        loadStarted.complete(Unit)
                        allowLoadFinish.await()
                        unauthorized()
                    },
                )
            val newSession =
                GitHubSession(
                    GitHubUser("new-user", "https://github.com/new-user"),
                    SessionCredentials("new-access", "new-refresh", 600_000, 1_200_000),
                )

            val restoreJob = async { manager.restore() }
            loadStarted.await()
            manager.persist(newSession)
            allowLoadFinish.complete(Unit)

            assertEquals(SessionRestoreResult.Retry, restoreJob.await())
            assertEquals(0, refreshCalls)
            assertEquals(0, store.clearCalls)
            assertEquals(
                newSession.credentials.copy(userLogin = "new-user", userProfileUrl = "https://github.com/new-user"),
                store.value,
            )
        }

    @Test
    fun persistDuringUnauthorizedProfileLoadAfterRefreshDoesNotClearNewSessionAndReturnsRetry() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 120_000, 900_000))
            val loadStarted = CompletableDeferred<Unit>()
            val allowLoadFinish = CompletableDeferred<Unit>()
            val manager =
                manager(
                    store = store,
                    now = 100_000,
                    refresh = {
                        OAuthTokenResult.Success(
                            SessionCredentials("rotated-access", "rotated-refresh", 500_000, 1_000_000),
                        )
                    },
                    load = {
                        loadStarted.complete(Unit)
                        allowLoadFinish.await()
                        unauthorized()
                    },
                )
            val newSession =
                GitHubSession(
                    GitHubUser("new-user", "https://github.com/new-user"),
                    SessionCredentials("new-access", "new-refresh", 600_000, 1_200_000),
                )

            val restoreJob = async { manager.restore() }
            loadStarted.await()
            manager.persist(newSession)
            allowLoadFinish.complete(Unit)

            assertEquals(SessionRestoreResult.Retry, restoreJob.await())
            assertEquals(0, store.clearCalls)
            assertEquals(
                newSession.credentials.copy(userLogin = "new-user", userProfileUrl = "https://github.com/new-user"),
                store.value,
            )
        }

    @Test
    fun failedLogoutDoesNotAdvanceSessionGeneration() =
        runBlocking {
            val stored = SessionCredentials("access", "refresh", 800_000, 900_000)
            val store = FakeStore(stored, failClear = true)
            val cache = RecordingCacheStore()
            val loadStarted = CompletableDeferred<Unit>()
            val allowLoadFinish = CompletableDeferred<Unit>()
            val manager =
                GitHubSessionManager(
                    store = store,
                    refreshToken = { error("must not refresh") },
                    loadUser = {
                        loadStarted.complete(Unit)
                        allowLoadFinish.await()
                        success()
                    },
                    nowMillis = { 100_000 },
                    cacheStore = cache,
                    parseUser = { GitHubUser("octocat", "https://github.com/octocat") },
                )

            val restoreJob = async { manager.restore() }
            loadStarted.await()
            var logoutError: IOException? = null
            try {
                manager.logout()
            } catch (error: IOException) {
                logoutError = error
            }
            allowLoadFinish.complete(Unit)

            val result = restoreJob.await()
            assertNotNull(logoutError)
            assertTrue(result is SessionRestoreResult.Restored)
            assertEquals("octocat", (result as SessionRestoreResult.Restored).session.user.login)
            assertNotNull(cache.get("octocat", "/user"))
            assertEquals("access", store.value?.accessToken)
        }

    @Test
    fun persistThenLogoutDuringRestoreReturnsSignedOutAndLeavesStoreEmpty() =
        runBlocking {
            val cache = RecordingCacheStore()
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 200_000, 900_000))
            val loadStarted = CompletableDeferred<Unit>()
            val allowLoadFinish = CompletableDeferred<Unit>()
            val manager =
                GitHubSessionManager(
                    store = store,
                    refreshToken = { error("must not refresh") },
                    loadUser = {
                        loadStarted.complete(Unit)
                        allowLoadFinish.await()
                        success()
                    },
                    nowMillis = { 100_000 },
                    cacheStore = cache,
                    parseUser = { GitHubUser("octocat", "https://github.com/octocat") },
                )
            val newSession =
                GitHubSession(
                    GitHubUser("new-user", "https://github.com/new-user"),
                    SessionCredentials("new-access", "new-refresh", 600_000, 1_200_000),
                )

            val restoreJob = async { manager.restore() }
            loadStarted.await()
            manager.persist(newSession)
            manager.logout()
            allowLoadFinish.complete(Unit)

            assertEquals(SessionRestoreResult.SignedOut, restoreJob.await())
            assertNull(store.value)
            assertNull(cache.get("octocat", "/user"))
        }

    private class RecordingCacheStore : GitHubCacheStore {
        private val entries = mutableMapOf<Pair<String, String>, CachedResponse>()

        override fun get(
            accountLogin: String,
            resourceKey: String,
        ): CachedResponse? = entries[accountLogin.lowercase() to resourceKey]

        override fun put(
            accountLogin: String,
            resourceKey: String,
            payload: String,
            statusCode: Int,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            entries[accountLogin.lowercase() to resourceKey] =
                CachedResponse(
                    accountLogin = accountLogin.lowercase(),
                    resourceKey = resourceKey,
                    payload = payload,
                    statusCode = statusCode,
                    createdAtMillis = 100_000L,
                    expiresAtMillis = 100_000L + ttlMillis,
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
        ): Boolean = false

        override fun clear(accountLogin: String): Boolean = true

        override fun clearAll(): Boolean = true
    }

    private fun manager(
        store: FakeStore,
        now: Long = 100_000,
        refresh: suspend (String) -> OAuthTokenResult = { OAuthTokenResult.Failure(BAD_REFRESH_TOKEN) },
        load: suspend (String) -> GitHubHttpResult = { success() },
    ) = GitHubSessionManager(store, refresh, load, { now }) { GitHubUser("octocat", "https://github.com/octocat") }

    private class FakeStore(
        var value: SessionCredentials?,
        private val failClear: Boolean = false,
    ) : SessionCredentialStore {
        var saveCalls = 0
        var clearCalls = 0

        override suspend fun save(credentials: SessionCredentials) {
            saveCalls++
            value = credentials
        }

        override suspend fun load() = value

        override suspend fun clear() {
            clearCalls++
            if (failClear) throw IOException("storage unavailable")
            value = null
        }
    }

    private fun success() =
        GitHubHttpResult.Success(
            200,
            """{"login":"octocat","html_url":"https://github.com/octocat"}""",
        )

    private fun unauthorized() = GitHubHttpResult.Failure(GitHubHttpError.UNAUTHORIZED, 401)
}
