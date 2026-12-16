package com.playertwo.controlegithub

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import java.util.Locale

class DetailLoaderCacheFallbackTest {
    @Test
    fun repositoryDetailLoaderCachesDetailAndReadmeAndFallsBackOffline() =
        runBlocking {
            val cache = InMemoryDetailCacheStore { 1_000_000L }
            val repo =
                GitHubRepository(
                    id = 42L,
                    name = "demo",
                    fullName = "octocat/demo",
                    owner = "octocat",
                    isPrivate = false,
                    description = "Passed-in description",
                    language = "Kotlin",
                    stars = 10,
                    pushedAt = Instant.parse("2026-01-01T00:00:00Z"),
                )
            val readmeBase64 = Base64.getEncoder().encodeToString("# Cached README".toByteArray(StandardCharsets.UTF_8))
            val detailJson =
                """{"id":42,"name":"demo","full_name":"octocat/demo","owner":{"login":"octocat"},""" +
                    """"description":"Server description","private":false,"visibility":"public",""" +
                    """"default_branch":"main","stargazers_count":99,"forks_count":12,""" +
                    """"open_issues_count":5,"pushed_at":"2026-01-02T00:00:00Z","archived":false}"""
            val readmeJson = """{"encoding":"base64","content":"$readmeBase64"}"""

            DetailStubServer { path ->
                if (path.contains("/readme")) {
                    DetailStubResponse(200, readmeJson, etag = "\"readme-1\"")
                } else {
                    DetailStubResponse(200, detailJson, etag = "\"repo-1\"")
                }
            }.use { server ->
                val loader =
                    GitHubRepositoryDetailLoader(
                        GitHubHttpClient(server.baseUri),
                        "token-1",
                        cache,
                        "octocat",
                        { 1_000_000L },
                    )
                val loaded = loader.load(repo) as GitHubRepositoryDetailResult.Loaded
                assertFalse(loaded.isOfflineCache)
                assertEquals("Server description", loaded.detail.description)
                assertEquals("# Cached README", (loaded.readme as GitHubReadmeResult.Found).text)
            }

            val closedPort = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val offlineLoader =
                GitHubRepositoryDetailLoader(
                    GitHubHttpClient(URI("http://127.0.0.1:$closedPort/")),
                    "token-1",
                    cache,
                    "octocat",
                    { 1_060_000L },
                )
            val cachedLoaded = offlineLoader.load(repo) as GitHubRepositoryDetailResult.Loaded
            assertTrue(cachedLoaded.isOfflineCache)
            assertEquals(1_000_000L, cachedLoaded.cachedAtMillis)
            assertEquals("Server description", cachedLoaded.detail.description)
            assertEquals("# Cached README", (cachedLoaded.readme as GitHubReadmeResult.Found).text)
        }

    @Test
    fun repositoryDetailLoaderDoesNotBypassUnauthorizedEvenWithCache() =
        runBlocking {
            val cache = InMemoryDetailCacheStore { 1_000_000L }
            val repo = GitHubRepository(1L, "demo", "octocat/demo", "octocat", false, null, "Kotlin", 5, null)
            cache.put(
                "octocat",
                "repos/octocat/demo",
                """{"id":1,"name":"demo","full_name":"octocat/demo","private":false}""",
            )

            DetailStubServer { _ -> DetailStubResponse(401, "{}") }.use { server ->
                val loader =
                    GitHubRepositoryDetailLoader(
                        client = GitHubHttpClient(server.baseUri),
                        accessToken = "expired-token",
                        cacheStore = cache,
                        accountLogin = "octocat",
                    )
                val result = loader.load(repo)
                assertTrue(result is GitHubRepositoryDetailResult.Failed)
                assertEquals(GitHubHttpError.UNAUTHORIZED, (result as GitHubRepositoryDetailResult.Failed).error)
            }
        }

    @Test
    fun issueDetailLoaderCachesAndFallsBackOnNetworkFailure() =
        runBlocking {
            val cache = InMemoryDetailCacheStore { 2_000_000L }
            val issue =
                GitHubIssue(
                    number = 7,
                    title = "Initial title",
                    state = GitHubIssueState.OPEN,
                    repository = "octocat/demo",
                    author = "octocat",
                    assignees = emptyList(),
                    labels = listOf("bug"),
                    updatedAt = Instant.parse("2026-01-01T00:00:00Z"),
                )
            val issueJson =
                """
                {
                  "id": 10,
                  "number": 7,
                  "title": "Updated cached issue",
                  "state": "open",
                  "html_url": "https://github.com/octocat/demo/issues/7",
                  "user": {"login": "octocat"},
                  "updated_at": "2026-01-02T00:00:00Z",
                  "labels": [{"name": "bug"}],
                  "body": "Cached body content"
                }
                """.trimIndent()

            DetailStubServer { _ -> DetailStubResponse(200, issueJson, etag = "\"issue-7\"") }.use { server ->
                val loader =
                    GitHubIssueDetailLoader(
                        client = GitHubHttpClient(server.baseUri),
                        accessToken = "token-1",
                        cacheStore = cache,
                        accountLogin = "octocat",
                        nowMillis = { 2_000_000L },
                    )
                val online = loader.load(issue) as GitHubIssueDetailResult.Loaded
                assertFalse(online.isOfflineCache)
                assertEquals("Updated cached issue", online.detail.issue.title)
                assertEquals("Cached body content", online.detail.body)
            }

            val closedPort = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val offlineLoader =
                GitHubIssueDetailLoader(
                    client = GitHubHttpClient(URI("http://127.0.0.1:$closedPort/")),
                    accessToken = "token-1",
                    cacheStore = cache,
                    accountLogin = "octocat",
                    nowMillis = { 2_050_000L },
                )
            val offline = offlineLoader.load(issue)
            assertTrue(offline is GitHubIssueDetailResult.Loaded)
            val cached = offline as GitHubIssueDetailResult.Loaded
            assertTrue(cached.isOfflineCache)
            assertEquals(2_000_000L, cached.cachedAtMillis)
            assertEquals("Cached body content", cached.detail.body)
        }

    @Test
    fun pullRequestLoaderCachesAndFallsBackOnNetworkFailure() =
        runBlocking {
            val cache = InMemoryDetailCacheStore { 3_000_000L }
            val pr =
                GitHubPullRequest(
                    number = 12,
                    title = "Add offline recovery",
                    state = GitHubPullRequestState.OPEN,
                    repository = "octocat/demo",
                    author = "octocat",
                    labels = listOf("enhancement"),
                    updatedAt = Instant.parse("2026-01-01T00:00:00Z"),
                )
            val prJson =
                """
                {
                  "id": 20,
                  "number": 12,
                  "title": "Add offline recovery (cached)",
                  "state": "open",
                  "html_url": "https://github.com/octocat/demo/pull/12",
                  "user": {"login": "octocat"},
                  "updated_at": "2026-01-02T00:00:00Z",
                  "labels": [{"name": "enhancement"}],
                  "body": "PR cached body",
                  "head": {"ref": "feat/offline", "sha": "0123456789abcdef0123456789abcdef01234567", "repo": {"full_name": "octocat/demo"}},
                  "base": {"ref": "main", "repo": {"full_name": "octocat/demo"}}
                }
                """.trimIndent()

            DetailStubServer { _ -> DetailStubResponse(200, prJson, etag = "\"pr-12\"") }.use { server ->
                val loader =
                    GitHubPullRequestLoader(
                        client = GitHubHttpClient(server.baseUri),
                        accessToken = "token-1",
                        cacheStore = cache,
                        accountLogin = "octocat",
                        nowMillis = { 3_000_000L },
                    )
                val online = loader.load(pr) as GitHubPullRequestDetailResult.Loaded
                assertFalse(online.isOfflineCache)
                assertEquals("PR cached body", online.detail.body)
                assertEquals("0123456789abcdef0123456789abcdef01234567", online.detail.headSha)
            }

            val closedPort = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val offlineLoader =
                GitHubPullRequestLoader(
                    client = GitHubHttpClient(URI("http://127.0.0.1:$closedPort/")),
                    accessToken = "token-1",
                    cacheStore = cache,
                    accountLogin = "octocat",
                    nowMillis = { 3_050_000L },
                )
            val offline = offlineLoader.load(pr)
            assertTrue(offline is GitHubPullRequestDetailResult.Loaded)
            val cached = offline as GitHubPullRequestDetailResult.Loaded
            assertTrue(cached.isOfflineCache)
            assertEquals(3_000_000L, cached.cachedAtMillis)
            assertEquals("PR cached body", cached.detail.body)
        }

    @Test
    fun fallbackMetadataHelpersPreservePassedInFields() {
        val repo =
            GitHubRepository(
                id = 5L,
                name = "app",
                fullName = "octocat/app",
                owner = "octocat",
                isPrivate = true,
                description = "Offline repo desc",
                language = "Kotlin",
                stars = 33,
                pushedAt = Instant.parse("2026-01-01T00:00:00Z"),
            )
        val fallbackRepo = repo.toFallbackDetail()
        assertEquals("octocat/app", fallbackRepo.fullName)
        assertEquals("Offline repo desc", fallbackRepo.description)
        assertEquals("private", fallbackRepo.visibility)
        assertEquals(33L, fallbackRepo.stars)

        val pr =
            GitHubPullRequest(
                number = 18,
                title = "Offline PR",
                state = GitHubPullRequestState.OPEN,
                repository = "octocat/app",
                author = "octocat",
                labels = listOf("ui"),
                updatedAt = Instant.parse("2026-01-01T00:00:00Z"),
            )
        val fallbackPr = pr.toFallbackDetail()
        assertEquals("Offline PR", fallbackPr.title)
        assertEquals("octocat/app", fallbackPr.repository)
        assertEquals(18, fallbackPr.number)
        assertEquals("", fallbackPr.headSha)
    }
}

private data class DetailStubResponse(
    val statusCode: Int,
    val body: String,
    val etag: String? = null,
)

private class DetailStubServer(
    private val handler: (String) -> DetailStubResponse,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI("http://127.0.0.1:${server.localPort}/")

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(' ').getOrNull(1).orEmpty()
                        while (!reader.readLine().isNullOrEmpty()) {
                            // Consume headers
                        }
                        val response = handler(path)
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
        runCatching { server.close() }
        worker.join(1_000)
    }
}

private class InMemoryDetailCacheStore(
    private val nowMillis: () -> Long,
) : GitHubCacheStore {
    private val entries = mutableMapOf<Pair<String, String>, CachedResponse>()

    override fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse? = entries[accountLogin.lowercase(Locale.ROOT) to resourceKey]

    override fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        val now = nowMillis()
        entries[accountLogin.lowercase(Locale.ROOT) to resourceKey] =
            CachedResponse(
                accountLogin = accountLogin.lowercase(Locale.ROOT),
                resourceKey = resourceKey,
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
        val key = accountLogin.lowercase(Locale.ROOT) to resourceKey
        val existing = entries[key] ?: return false
        entries[key] =
            existing.copy(
                createdAtMillis = revalidatedAtMillis,
                expiresAtMillis = revalidatedAtMillis + ttlMillis,
                etag = etag ?: existing.etag,
            )
        return true
    }

    override fun clear(accountLogin: String): Boolean {
        entries.keys.removeAll { it.first == accountLogin.lowercase(Locale.ROOT) }
        return true
    }

    override fun clearAll(): Boolean {
        entries.clear()
        return true
    }
}
