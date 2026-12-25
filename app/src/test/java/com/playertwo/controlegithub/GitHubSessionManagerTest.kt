package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubSessionManagerTest {
    @Test
    fun restoresValidSessionAfterProfileCheck() =
        runBlocking {
            AccountCacheWriteBarrier.closeAndRun("octocat") {}
            val store = FakeStore(SessionCredentials("access", "refresh", 200_000, 500_000))
            var refreshCalls = 0
            val manager =
                manager(store, now = 100_000, refresh = {
                    refreshCalls++
                    error("must not refresh")
                })

            val result = manager.restore()

            assertTrue(result is SessionRestoreResult.Restored)
            assertEquals("octocat", (result as SessionRestoreResult.Restored).session.user.login)
            assertEquals(0, refreshCalls)
            assertEquals("access", store.value?.accessToken)
            assertFalse(AccountCacheWriteBarrier.isClosed("octocat"))
        }

    @Test
    fun logoutDuringRestoreKeepsTheAccountClosed() =
        runBlocking {
            assertStaleRestoreIsDiscarded { AccountCacheWriteBarrier.closeAndRun("octocat") {} }
            assertTrue(AccountCacheWriteBarrier.isClosed("octocat"))
        }

    @Test
    fun staleRestoreDoesNotReplaceANewLoginToTheSameAccount() =
        runBlocking {
            assertStaleRestoreIsDiscarded {
                AccountCacheWriteBarrier.closeAndRun("octocat") {}
                AccountCacheWriteBarrier.reopen("octocat")
            }
            assertFalse(AccountCacheWriteBarrier.isClosed("octocat"))
        }

    private suspend fun assertStaleRestoreIsDiscarded(whileLoading: () -> Unit) {
        AccountCacheWriteBarrier.reopen("octocat")
        val cache = RecordingCacheStore()
        val store = FakeStore(SessionCredentials("access", "refresh", 200_000, 500_000))
        val manager =
            GitHubSessionManager(
                store = store,
                refreshToken = { error("sem renovação neste cenário") },
                loadUser = {
                    store.value = null
                    whileLoading()
                    success()
                },
                nowMillis = { 100_000 },
                cacheStore = cache,
                parseUser = { GitHubUser("octocat", "https://github.com/octocat") },
            )

        assertEquals(SessionRestoreResult.Retry, manager.restore())
        assertNull(cache.get("octocat", "/user"))
        assertNull(store.value)
    }

    @Test
    fun persistingNewLoginReopensItsCacheWrites() =
        runBlocking {
            AccountCacheWriteBarrier.closeAndRun("octocat") {}
            val credentials = SessionCredentials("access", "refresh")
            val session = GitHubSession(GitHubUser("octocat", "https://github.com/octocat"), credentials)
            val manager = manager(FakeStore(null))

            manager.persist(session)

            assertFalse(AccountCacheWriteBarrier.isClosed("octocat"))
        }

    @Test
    fun refreshesExpiringSessionAndPersistsRotatedPairBeforeLoadingProfile() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 150_000, 900_000))
            val rotated = SessionCredentials("new-access", "new-refresh", 500_000, 1_000_000)
            var profileToken = ""
            val manager =
                manager(store, now = 100_000, refresh = {
                    OAuthTokenResult.Success(rotated)
                }, load = { token ->
                    profileToken = token
                    success()
                })

            val result = manager.restore()

            assertTrue(result is SessionRestoreResult.Restored)
            assertEquals("new-access", profileToken)
            assertEquals(rotated.copy(userLogin = "octocat", userProfileUrl = "https://github.com/octocat"), store.value)
        }

    @Test
    fun unauthorizedProfileRefreshesOnceThenClearsAfterSecondUnauthorized() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "old-refresh", 800_000, 900_000))
            var profileCalls = 0
            var refreshCalls = 0
            val manager =
                manager(
                    store,
                    now = 100_000,
                    refresh = {
                        refreshCalls++
                        OAuthTokenResult.Success(SessionCredentials("new-access", "new-refresh", 800_000, 900_000))
                    },
                    load = {
                        profileCalls++
                        unauthorized()
                    },
                )

            val result = manager.restore()

            assertEquals(SessionRestoreResult.SignedOut, result)
            assertEquals(1, refreshCalls)
            assertEquals(2, profileCalls)
            assertNull(store.value)
            assertEquals(1, store.clearCalls)
        }

    @Test
    fun invalidRefreshRequiresNewSignInAndClearsStoredCredentials() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "expired-refresh", 800_000, 900_000))
            val manager =
                manager(
                    store,
                    now = 100_000,
                    refresh = { OAuthTokenResult.Failure(BAD_REFRESH_TOKEN) },
                    load = { unauthorized() },
                )

            assertEquals(SessionRestoreResult.SignedOut, manager.restore())
            assertNull(store.value)
            assertEquals(1, store.clearCalls)
        }

    @Test
    fun reportsStorageFailureWhenInvalidSessionCannotBeCleared() =
        runBlocking {
            val store = FakeStore(SessionCredentials("old-access", "expired-refresh", 800_000, 900_000), failClear = true)
            val manager = manager(store, now = 100_000, load = { unauthorized() })

            assertEquals(SessionRestoreResult.CleanupFailed, manager.restore())
            assertEquals("old-access", store.value?.accessToken)
        }

    @Test
    fun cancellationDuringRefreshPropagatesAndPreservesStoredCredentials() =
        runBlocking {
            val stored = SessionCredentials("access", "refresh", 120_000, 900_000)
            val store = FakeStore(stored)
            val manager = manager(store, now = 100_000, refresh = { throw CancellationException("cancelled") })

            var cancelled = false
            try {
                manager.restore()
            } catch (_: CancellationException) {
                cancelled = true
            }

            assertTrue(cancelled)
            assertEquals(stored, store.value)
            assertEquals(0, store.clearCalls)
        }

    @Test
    fun networkFailureKeepsEncryptedSessionForRetry() =
        runBlocking {
            val stored = SessionCredentials("access", "refresh", 800_000, 900_000)
            val store = FakeStore(stored)
            val manager = manager(store, now = 100_000, load = { GitHubHttpResult.Failure(GitHubHttpError.NETWORK) })

            assertEquals(SessionRestoreResult.Retry, manager.restore())
            assertEquals(stored, store.value)
            assertEquals(0, store.clearCalls)
        }

    @Test
    fun restoresOfflineSessionWhenNetworkFailsAndProfileIsCachedAndTokenValid() =
        runBlocking {
            val stored =
                SessionCredentials(
                    accessToken = "access",
                    refreshToken = "refresh",
                    accessExpiresAtMillis = 800_000,
                    refreshExpiresAtMillis = 900_000,
                    userLogin = "octocat",
                    userProfileUrl = "https://github.com/octocat",
                )
            val store = FakeStore(stored)
            val manager = manager(store, now = 100_000, load = { GitHubHttpResult.Failure(GitHubHttpError.NETWORK) })

            val result = manager.restore()
            assertTrue(result is SessionRestoreResult.Restored)
            val session = (result as SessionRestoreResult.Restored).session
            assertEquals("octocat", session.user.login)
            assertEquals("https://github.com/octocat", session.user.profileUrl)
            assertTrue(session.isOffline)
            assertEquals(stored, store.value)
        }

    @Test
    fun failsOfflineRestoreWhenTokenHasExpired() =
        runBlocking {
            val stored =
                SessionCredentials(
                    accessToken = "access",
                    refreshToken = "refresh",
                    accessExpiresAtMillis = 100_000,
                    refreshExpiresAtMillis = 900_000,
                    userLogin = "octocat",
                    userProfileUrl = "https://github.com/octocat",
                )
            val store = FakeStore(stored)
            val manager = manager(store, now = 200_000, load = { GitHubHttpResult.Failure(GitHubHttpError.NETWORK) })

            val result = manager.restore()
            assertEquals(SessionRestoreResult.SignedOut, result)
        }

    @Test
    fun logoutRemovesSavedCredentials() =
        runBlocking {
            val store = FakeStore(SessionCredentials("access", "refresh"))
            manager(store).logout()
            assertNull(store.value)
            assertEquals(1, store.clearCalls)
        }

    @Test
    fun restoresInitialProfileAndCachesUserResponseWithEtag() =
        runBlocking {
            val store = FakeStore(SessionCredentials("access", "refresh", 200_000, 500_000))
            val cache = RecordingCacheStore()
            val body = """{"login":"octocat","html_url":"https://github.com/octocat","name":"The Octocat","public_repos":8,"owned_private_repos":3,"followers":42}"""
            val manager =
                GitHubSessionManager(
                    store = store,
                    refreshToken = { OAuthTokenResult.Failure(BAD_REFRESH_TOKEN) },
                    loadUser = {
                        GitHubHttpResult.Success(
                            statusCode = 200,
                            body = body,
                            headers = GitHubResponseHeaders(etag = "\"user-etag-1\""),
                        )
                    },
                    nowMillis = { 100_000 },
                    parseUser = GitHubUser::parse,
                    cacheStore = cache,
                )

            val result = manager.restore()

            assertTrue(result is SessionRestoreResult.Restored)
            val session = (result as SessionRestoreResult.Restored).session
            assertEquals("The Octocat", session.initialProfile?.displayName)
            assertEquals(8L, session.initialProfile?.publicRepositories)
            assertEquals(3L, session.initialProfile?.ownedPrivateRepositories)
            assertEquals(42L, session.initialProfile?.followers)

            val cached = cache.get("octocat", "/user")
            assertEquals("\"user-etag-1\"", cached?.etag)
            assertEquals(body, cached?.payload)
        }

    @Test
    fun sessionRevalidatorPromotesOfflineSessionToOnlineWhenNetworkReturns() =
        runBlocking {
            val stored =
                SessionCredentials(
                    accessToken = "access",
                    refreshToken = "refresh",
                    accessExpiresAtMillis = 800_000,
                    refreshExpiresAtMillis = 900_000,
                    userLogin = "octocat",
                    userProfileUrl = "https://github.com/octocat",
                )
            val store = FakeStore(stored)
            var online = false
            val profileBody =
                """{"login":"octocat","html_url":"https://github.com/octocat","name":"The Octocat","public_repos":9}"""
            val manager =
                GitHubSessionManager(
                    store = store,
                    refreshToken = { OAuthTokenResult.Failure(BAD_REFRESH_TOKEN) },
                    loadUser = {
                        if (online) {
                            GitHubHttpResult.Success(200, profileBody)
                        } else {
                            GitHubHttpResult.Failure(GitHubHttpError.NETWORK)
                        }
                    },
                    nowMillis = { 100_000 },
                    parseUser = GitHubUser::parse,
                )
            val revalidator = SessionRevalidator(manager::restore)

            val initial = revalidator.restoreExclusive() as SessionRestoreResult.Restored
            assertTrue(initial.session.isOffline)
            assertNull(initial.session.initialProfile)

            online = true
            val promoted = revalidator.revalidateIfOffline(initial.session) as SessionRestoreResult.Restored
            assertFalse(promoted.session.isOffline)
            assertEquals("The Octocat", promoted.session.initialProfile?.displayName)
            assertEquals(9L, promoted.session.initialProfile?.publicRepositories)

            // Once online, revalidateIfOffline is a no-op
            assertNull(revalidator.revalidateIfOffline(promoted.session))
        }

    @Test
    fun sessionRevalidatorDeduplicatesConcurrentRestoreCalls() =
        runBlocking {
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            var calls = 0
            val revalidator =
                SessionRevalidator(
                    restoreSession = {
                        calls++
                        started.complete(Unit)
                        gate.await()
                        SessionRestoreResult.Retry
                    },
                )

            val first = async { revalidator.restoreExclusive() }
            started.await()
            val duplicate = revalidator.restoreExclusive()
            assertNull(duplicate)

            gate.complete(Unit)
            assertEquals(SessionRestoreResult.Retry, first.await())
            assertEquals(1, calls)
        }

    @Test
    fun sessionRevalidatorPropagatesUnauthorizedSignOut() =
        runBlocking {
            val stored =
                SessionCredentials(
                    accessToken = "revoked-access",
                    refreshToken = "revoked-refresh",
                    accessExpiresAtMillis = 800_000,
                    refreshExpiresAtMillis = 900_000,
                    userLogin = "octocat",
                    userProfileUrl = "https://github.com/octocat",
                )
            val store = FakeStore(stored)
            val manager =
                manager(
                    store = store,
                    now = 100_000,
                    refresh = { OAuthTokenResult.Failure(BAD_REFRESH_TOKEN) },
                    load = { unauthorized() },
                )
            val offlineSession =
                GitHubSession(
                    user = GitHubUser("octocat", "https://github.com/octocat"),
                    credentials = stored,
                    isOffline = true,
                )
            val revalidator = SessionRevalidator(manager::restore)

            val result = revalidator.revalidateIfOffline(offlineSession)
            assertNotNull(result)
            assertEquals(SessionRestoreResult.SignedOut, result)
            assertNull(store.value)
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
        var clearCalls = 0

        override suspend fun save(credentials: SessionCredentials) {
            value = credentials
        }

        override suspend fun load() = value

        override suspend fun clear() {
            clearCalls++
            if (failClear) error("storage unavailable")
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
