package com.playertwo.controlegithub

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class HomeStateAndCachingTest {
    @Test
    fun blocksOnlyAppearWhileNothingIsKnown() {
        val profile = GitHubAccountProfile("octocat", "https://github.com/octocat", null, 1, 1, 1)
        val state = GitHubHomeState(initialLogin = "octocat")
        assertTrue(state.isWaitingForProfile)
        assertTrue(state.isWaitingForSummary)

        state.profileError = "Falhou"
        assertFalse(state.isWaitingForProfile)
        state.profileError = null
        state.profile = profile
        assertFalse(state.isWaitingForProfile)
        state.summaryUnavailable = true
        assertFalse(state.isWaitingForSummary)

        state.reset()
        assertTrue(state.isWaitingForSummary)
        state.unauthorized = true
        assertFalse(state.isWaitingForProfile)
        assertFalse(state.isWaitingForSummary)
    }

    @Test
    fun homeStateReusesStartupProfileAndSkipsNetworkOnTabReturn() {
        val initialProfile =
            GitHubAccountProfile(
                login = "octocat",
                profileUrl = "https://github.com/octocat",
                displayName = "The Octocat",
                publicRepositories = 10,
                ownedPrivateRepositories = 2,
                followers = 99,
            )
        val session =
            GitHubSession(
                user = GitHubUser("octocat", "https://github.com/octocat"),
                credentials = SessionCredentials("token-a"),
                initialProfile = initialProfile,
            )

        val state =
            GitHubHomeState(
                initialLogin = session.user.login,
                initialAccessToken = session.accessToken,
                initialProfile = session.initialProfile,
            )

        // Cold start already has startup profile -> 0 GET /user requests needed
        assertEquals(initialProfile, state.profile)
        assertFalse(state.shouldLoadProfile())
        assertTrue(state.shouldLoadSummary())
        assertFalse(state.isForcedSummaryRefresh())

        // After summary and recent repos finish loading, returning to Home triggers 0 loads
        state.summaryLoaded = true
        state.recentRepositoriesLoaded = true
        assertFalse(state.shouldLoadProfile())
        assertFalse(state.shouldLoadSummary())
        assertFalse(state.shouldLoadRecentRepositories())

        // Manual refresh forces both profile and summary reload
        state.refreshVersion++
        assertTrue(state.shouldLoadProfile())
        assertTrue(state.isForcedProfileRefresh())
        assertTrue(state.shouldLoadSummary())
        assertTrue(state.isForcedSummaryRefresh())
        assertTrue(state.shouldLoadRecentRepositories())

        // Completing manual refresh returns to idle
        state.handledProfileRefreshVersion = state.refreshVersion
        state.handledSummaryRefreshVersion = state.refreshVersion
        state.handledRecentRefreshVersion = state.refreshVersion
        assertFalse(state.shouldLoadProfile())
        assertFalse(state.shouldLoadSummary())

        // Partial summary retry forces summary reload without reloading profile
        state.summaryRefreshVersion++
        assertFalse(state.shouldLoadProfile())
        assertTrue(state.shouldLoadSummary())
        assertTrue(state.isForcedSummaryRefresh())
    }

    @Test
    fun homeStateResetsOnAccountChangeTokenChangeAndLogout() {
        val profileA = GitHubAccountProfile("alice", "https://github.com/alice", "Alice", 1, 0, 5)
        val sessionA =
            GitHubSession(
                GitHubUser("alice", "https://github.com/alice"),
                SessionCredentials("token-a"),
                initialProfile = profileA,
            )
        val state =
            GitHubHomeState(
                initialLogin = sessionA.user.login,
                initialAccessToken = sessionA.accessToken,
                initialProfile = sessionA.initialProfile,
            )
        state.summaryLoaded = true
        state.recentRepositoriesLoaded = true
        assertTrue(state.markSessionExpiredOnce())
        assertFalse(state.markSessionExpiredOnce())

        // Token rotation resets state and re-arms sessionExpiryReported
        val sessionARotated =
            GitHubSession(
                GitHubUser("alice", "https://github.com/alice"),
                SessionCredentials("token-b"),
            )
        state.syncSession(sessionARotated)
        assertNull(state.profile)
        assertFalse(state.profileLoaded)
        assertFalse(state.summaryLoaded)
        assertFalse(state.unauthorized)
        assertTrue(state.markSessionExpiredOnce())

        // Logout (null session) clears all hoisted state
        state.syncSession(null)
        assertNull(state.sessionLogin)
        assertNull(state.sessionAccessToken)
        assertNull(state.profile)
        assertFalse(state.profileLoaded)
        assertFalse(state.summaryLoaded)
        assertFalse(state.unauthorized)
    }

    @Test
    fun profileLoaderCachesUserWithEtagAndReusesPayloadOn304() =
        runBlocking {
            val body = """{"login":"octocat","html_url":"https://github.com/octocat","name":"The Octocat","public_repos":12,"owned_private_repos":4,"followers":88}"""
            var clock = 1_000_000L
            val cache = ProfileTestCacheStore { clock }
            val session =
                GitHubSession(
                    GitHubUser("octocat", "https://github.com/octocat"),
                    SessionCredentials("token-1"),
                )

            ProfileStubServer { headers ->
                if (headers["if-none-match"] == "\"user-v1\"") {
                    ProfileStubResponse(304, "", etag = "\"user-v1\"")
                } else {
                    ProfileStubResponse(200, body, etag = "\"user-v1\"")
                }
            }.use { server ->
                val loader =
                    GitHubProfileLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cache,
                        nowMillis = { clock },
                    )

                // First fetch: 200 OK, caches payload + ETag
                val first = loader.load(session)
                assertTrue(first is GitHubProfileLoadResult.Loaded)
                assertEquals("The Octocat", (first as GitHubProfileLoadResult.Loaded).profile.displayName)
                assertEquals(12L, first.profile.publicRepositories)
                assertEquals("\"user-v1\"", cache.get("octocat", "/user")?.etag)

                // Explicit refresh: sends If-None-Match, gets 304, calls updateTimestamp, returns cached profile
                clock = 1_060_000L
                val second = loader.load(session)
                assertTrue(second is GitHubProfileLoadResult.Loaded)
                assertEquals("The Octocat", (second as GitHubProfileLoadResult.Loaded).profile.displayName)
                assertEquals(listOf("\"user-v1\""), server.ifNoneMatchHeaders)
                assertEquals(1, cache.updateTimestampCalls)
                assertEquals(1_060_000L, cache.get("octocat", "/user")?.createdAtMillis)
            }
        }

    @Test
    fun profileLoaderPropagatesUnauthorizedWithoutCacheFallback() =
        runBlocking {
            val body = """{"login":"octocat","html_url":"https://github.com/octocat","name":"The Octocat","public_repos":1,"owned_private_repos":0,"followers":2}"""
            val cache = ProfileTestCacheStore { 1_000L }
            cache.put("octocat", "/user", body, etag = "\"user-v1\"")
            val session =
                GitHubSession(
                    GitHubUser("octocat", "https://github.com/octocat"),
                    SessionCredentials("expired-token"),
                )

            ProfileStubServer { _ ->
                ProfileStubResponse(401, "{}")
            }.use { server ->
                val loader =
                    GitHubProfileLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cache,
                        nowMillis = { 2_000L },
                    )

                val result = loader.load(session)
                assertEquals(GitHubProfileLoadResult.Unauthorized, result)
                assertNotNull(cache.get("octocat", "/user"))
            }
        }

    @Test
    fun profileLoaderFallsBackToCachedUserOnNetworkFailure() =
        runBlocking {
            val body =
                """
                {"login":"octocat","html_url":"https://github.com/octocat","name":"The Octocat",
                "public_repos":7,"owned_private_repos":2,"followers":15}
                """.trimIndent().replace("\n", "")
            val cache = ProfileTestCacheStore { 50_000L }
            cache.put("octocat", "/user", body, etag = "\"user-v1\"")
            val session =
                GitHubSession(
                    GitHubUser("octocat", "https://github.com/octocat"),
                    SessionCredentials("token-1"),
                    isOffline = true,
                )

            val closedPort = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val loader =
                GitHubProfileLoader(
                    client = GitHubHttpClient(URI("http://127.0.0.1:$closedPort/")),
                    cacheStore = cache,
                    nowMillis = { 60_000L },
                )

            val result = loader.load(session)
            assertTrue(result is GitHubProfileLoadResult.Loaded)
            val loaded = result as GitHubProfileLoadResult.Loaded
            assertEquals("The Octocat", loaded.profile.displayName)
            assertEquals(7L, loaded.profile.publicRepositories)
            assertTrue(loaded.isOfflineCache)
            assertEquals(50_000L, loaded.cachedAtMillis)
        }

    @Test
    fun homeStateSyncSessionPromotesOfflineToOnlineAndReloads() {
        val offlineSession =
            GitHubSession(
                user = GitHubUser("octocat", "https://github.com/octocat"),
                credentials = SessionCredentials("token-a"),
                isOffline = true,
            )
        val state =
            GitHubHomeState(
                initialLogin = offlineSession.user.login,
                initialAccessToken = offlineSession.accessToken,
                initialProfile = null,
                initialIsOffline = true,
            )
        state.profileOfflineCache = true
        state.profileCachedAtMillis = 10_000L
        state.summaryLoaded = true
        state.recentRepositoriesLoaded = true

        val freshProfile = GitHubAccountProfile("octocat", "https://github.com/octocat", "The Octocat", 10, 2, 50)
        val onlineSession =
            GitHubSession(
                user = GitHubUser("octocat", "https://github.com/octocat"),
                credentials = SessionCredentials("token-a"),
                isOffline = false,
                initialProfile = freshProfile,
            )

        state.syncSession(onlineSession)

        assertEquals(freshProfile, state.profile)
        assertFalse(state.profileOfflineCache)
        assertNull(state.profileCachedAtMillis)
        assertTrue(state.shouldLoadSummary())
        assertTrue(state.shouldLoadRecentRepositories())
    }
}

private data class ProfileStubResponse(
    val statusCode: Int,
    val body: String,
    val etag: String? = null,
)

private class ProfileStubServer(
    private val handler: (Map<String, String>) -> ProfileStubResponse,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI("http://127.0.0.1:${server.localPort}/")
    val ifNoneMatchHeaders = CopyOnWriteArrayList<String>()

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        reader.readLine() ?: return@use
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                headers[line.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                                    line.substring(colon + 1).trim()
                            }
                        }
                        headers["if-none-match"]?.let { ifNoneMatchHeaders += it }
                        val response = handler(headers)
                        val bytes = response.body.toByteArray(StandardCharsets.UTF_8)
                        val reason =
                            when (response.statusCode) {
                                200 -> "OK"
                                304 -> "Not Modified"
                                401 -> "Unauthorized"
                                else -> "Error"
                            }
                        val etagHeader = response.etag?.let { "ETag: $it\r\n" } ?: ""
                        socket.getOutputStream().apply {
                            write(
                                (
                                    "HTTP/1.1 ${response.statusCode} $reason\r\n" +
                                        "Content-Type: application/json\r\n" +
                                        etagHeader +
                                        "Content-Length: ${bytes.size}\r\n" +
                                        "Connection: close\r\n\r\n"
                                ).toByteArray(StandardCharsets.US_ASCII),
                            )
                            if (response.statusCode != 304) write(bytes)
                            flush()
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

    override fun close() {
        server.close()
        worker.join(1_000)
    }
}

private class ProfileTestCacheStore(
    private val nowMillis: () -> Long,
) : GitHubCacheStore {
    private val map = ConcurrentHashMap<String, CachedResponse>()
    var updateTimestampCalls = 0

    private fun key(
        accountLogin: String,
        resourceKey: String,
    ) = "${accountLogin.trim().lowercase(Locale.ROOT)}|${resourceKey.trim()}"

    override fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse? = map[key(accountLogin, resourceKey)]

    override fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        val now = nowMillis()
        map[key(accountLogin, resourceKey)] =
            CachedResponse(
                accountLogin = accountLogin.trim().lowercase(Locale.ROOT),
                resourceKey = resourceKey.trim(),
                payload = payload,
                statusCode = statusCode,
                createdAtMillis = now,
                expiresAtMillis = now + ttlMillis,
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
    ): Boolean {
        val k = key(accountLogin, resourceKey)
        val existing = map[k] ?: return false
        updateTimestampCalls++
        map[k] =
            existing.copy(
                createdAtMillis = revalidatedAtMillis,
                expiresAtMillis = revalidatedAtMillis + ttlMillis,
                etag = etag ?: existing.etag,
            )
        return true
    }

    override fun clear(accountLogin: String): Boolean {
        map.clear()
        return true
    }

    override fun clearAll(): Boolean {
        map.clear()
        return true
    }
}
