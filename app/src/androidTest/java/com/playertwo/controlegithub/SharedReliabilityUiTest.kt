package com.playertwo.controlegithub

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
class SharedReliabilityUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun fixtureSession(isOffline: Boolean = false) =
        GitHubSession(
            user = GitHubUser("fixture-user", "https://github.com/fixture-user"),
            credentials = SessionCredentials("fixture-token"),
            isOffline = isOffline,
        )

    private fun fixtureIssue() =
        GitHubIssue(
            number = 18,
            title = "Fixture issue",
            state = GitHubIssueState.OPEN,
            repository = "fixture-owner/fixture-repo",
            author = "fixture-author",
            assignees = emptyList(),
            labels = listOf("bug"),
            updatedAt = null,
        )

    private fun fixturePullRequest() =
        GitHubPullRequest(
            number = 42,
            title = "Fixture PR",
            state = GitHubPullRequestState.OPEN,
            repository = "fixture-owner/fixture-repo",
            author = "other-author",
            labels = emptyList(),
            updatedAt = null,
        )

    private fun issueJson() =
        """
        {
          "number": 18,
          "title": "Fixture issue",
          "state": "open",
          "html_url": "https://github.com/fixture-owner/fixture-repo/issues/18",
          "body": "Body text",
          "user": {"login": "fixture-author"},
          "assignees": [],
          "labels": [{"name": "bug"}],
          "updated_at": "2026-10-01T10:00:00Z"
        }
        """.trimIndent()

    private fun prJson() =
        """
        {
          "number": 42,
          "title": "Fixture PR",
          "state": "open",
          "body": "PR description",
          "user": {"login": "other-author"},
          "labels": [],
          "head": {"ref": "feature", "sha": "0123456789abcdef0123456789abcdef01234567", "repo": {"full_name": "fixture-owner/fixture-repo"}},
          "base": {"ref": "main", "repo": {"full_name": "fixture-owner/fixture-repo"}},
          "html_url": "https://github.com/fixture-owner/fixture-repo/pull/42"
        }
        """.trimIndent()

    @Test
    fun issueEdit401TriggersSessionExpiredExactlyOnce() {
        UiReliabilityServer { requestLine ->
            when {
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18/comments") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18") -> UiStubResponse(200, body = issueJson())
                requestLine.startsWith("PATCH /repos/fixture-owner/fixture-repo/issues/18") -> UiStubResponse(401, body = "{}")
                else -> UiStubResponse(200, body = "[]")
            }
        }.use { server ->
            val expiredCount = AtomicInteger(0)
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(),
                        issue = fixtureIssue(),
                        onBack = {},
                        onSessionExpired = { expiredCount.incrementAndGet() },
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_edit_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_button").performClick()
            compose.onNodeWithTag("issue_edit_save_button").performScrollTo().performClick()

            compose.waitUntil(10_000) { expiredCount.get() == 1 }
            // Retry click again to verify idempotency
            compose.onNodeWithTag("issue_edit_save_button").performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(1, expiredCount.get())
        }
    }

    @Test
    fun issueStateToggle401TriggersSessionExpiredExactlyOnce() {
        UiReliabilityServer { requestLine ->
            when {
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18/comments") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18") -> UiStubResponse(200, body = issueJson())
                requestLine.startsWith("PATCH /repos/fixture-owner/fixture-repo/issues/18") -> UiStubResponse(401, body = "{}")
                else -> UiStubResponse(200, body = "[]")
            }
        }.use { server ->
            val expiredCount = AtomicInteger(0)
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(),
                        issue = fixtureIssue(),
                        onBack = {},
                        onSessionExpired = { expiredCount.incrementAndGet() },
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_close_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("issue_close_button").performClick()
            compose.onNodeWithTag("issue_state_confirm_button").performClick()

            compose.waitUntil(10_000) { expiredCount.get() == 1 }
            compose.waitForIdle()
            assertEquals(1, expiredCount.get())
        }
    }

    @Test
    fun issueCommentSubmit401TriggersSessionExpiredExactlyOnce() {
        UiReliabilityServer { requestLine ->
            when {
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18/comments") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18") -> UiStubResponse(200, body = issueJson())
                requestLine.startsWith("POST /repos/fixture-owner/fixture-repo/issues/18/comments") -> UiStubResponse(401, body = "{}")
                else -> UiStubResponse(200, body = "[]")
            }
        }.use { server ->
            val expiredCount = AtomicInteger(0)
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(),
                        issue = fixtureIssue(),
                        onBack = {},
                        onSessionExpired = { expiredCount.incrementAndGet() },
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture issue").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("issue_comment_input").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("issue_comment_input").performScrollTo().performTextInput("Token expirado")
            closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("issue_comment_submit_button").performScrollTo().performClick()

            compose.waitUntil(10_000) { expiredCount.get() == 1 }
            compose.onNodeWithTag("issue_comment_submit_button").performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(1, expiredCount.get())
        }
    }

    @Test
    fun homeRateLimitShowsFormattedRetryTimeAndKeepsDailySummaryRetryVisible() {
        val resetEpochSeconds = (System.currentTimeMillis() / 1_000L) + 180L
        val expectedHint = formatRateLimitRetryHint(formatLocalRetryTime(context, resetEpochSeconds * 1_000L))
        val now = Instant.parse("2026-10-17T15:00:00Z")
        val partialSummary =
            DailySummary(
                windowStart = now.minusSeconds(86400),
                windowEnd = now,
                zoneId = ZoneId.of("America/Sao_Paulo"),
                metrics =
                    DailySummaryMetrics(
                        totalNotifications = 2,
                        unreadNotifications = 1,
                        reviewRequests = 0,
                        mentions = 0,
                        successfulWorkflows = 0,
                        failedWorkflows = 0,
                        activeIssues = 1,
                        notificationsStatus = DailySummarySourceStatus.LIVE,
                        workflowsStatus = DailySummarySourceStatus.UNAVAILABLE,
                        issuesStatus = DailySummarySourceStatus.LIVE,
                        monitoredCiRepositories = 0,
                    ),
                items = emptyList(),
                dataSource = DailySummaryDataSource.PARTIAL,
            )

        UiReliabilityServer {
            UiStubResponse(
                statusCode = 429,
                headers =
                    mapOf(
                        "X-RateLimit-Remaining" to "0",
                        "X-RateLimit-Reset" to resetEpochSeconds.toString(),
                    ),
                body = "{}",
            )
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CompositionLocalProvider(LocalRecentRepositoriesStore provides InMemoryRecentRepositoriesStore()) {
                        GitHubHomeScreen(
                            modifier = Modifier,
                            client = GitHubHttpClient(server.baseUri),
                            session = fixtureSession(),
                            sessionRestoring = false,
                            onOpenRepositories = {},
                            onSessionExpired = {},
                            onLogout = {},
                            onAppearance = {},
                            providedSummary = partialSummary,
                        )
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(expectedHint).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(GitHubHttpError.RATE_LIMITED.userMessage).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(expectedHint).performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("home_profile_retry_button").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("daily_summary_retry_button").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun repositoriesRateLimitShowsFormattedRetryTimeAndOfflineGlobalSearchShowsBanner() {
        val resetEpochSeconds = (System.currentTimeMillis() / 1_000L) + 180L
        val expectedHint = formatRateLimitRetryHint(formatLocalRetryTime(context, resetEpochSeconds * 1_000L))

        UiReliabilityServer {
            UiStubResponse(
                statusCode = 429,
                headers =
                    mapOf(
                        "X-RateLimit-Remaining" to "0",
                        "X-RateLimit-Reset" to resetEpochSeconds.toString(),
                    ),
                body = "{}",
            )
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubRepositoriesScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(isOffline = true),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        sessionExpired = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(expectedHint).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(GitHubHttpError.RATE_LIMITED.userMessage).assertIsDisplayed()
            compose.onNodeWithText(expectedHint).assertIsDisplayed()

            compose.onNodeWithTag("global_search_mode_chip").performClick()
            compose.onNodeWithTag("global_search_offline_banner").assertIsDisplayed()
            compose.onNodeWithTag("global_search_submit_button").assertIsNotEnabled()
        }
    }

    @Test
    fun issueDetailAndPullRequestDetailRateLimitShowFormattedRetryTime() {
        val resetEpochSeconds = (System.currentTimeMillis() / 1_000L) + 180L
        val expectedHint = formatRateLimitRetryHint(formatLocalRetryTime(context, resetEpochSeconds * 1_000L))

        UiReliabilityServer {
            UiStubResponse(
                statusCode = 429,
                headers =
                    mapOf(
                        "X-RateLimit-Remaining" to "0",
                        "X-RateLimit-Reset" to resetEpochSeconds.toString(),
                    ),
                body = "{}",
            )
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(),
                        issue = fixtureIssue(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(expectedHint).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(GitHubHttpError.RATE_LIMITED.userMessage).assertIsDisplayed()
            compose.onNodeWithText(expectedHint).assertIsDisplayed()
        }
    }

    @Test
    fun pullRequestDetailRateLimitShowsFormattedRetryTime() {
        val resetEpochSeconds = (System.currentTimeMillis() / 1_000L) + 180L
        val expectedHint = formatRateLimitRetryHint(formatLocalRetryTime(context, resetEpochSeconds * 1_000L))

        UiReliabilityServer {
            UiStubResponse(
                statusCode = 429,
                headers =
                    mapOf(
                        "X-RateLimit-Remaining" to "0",
                        "X-RateLimit-Reset" to resetEpochSeconds.toString(),
                    ),
                body = "{}",
            )
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(),
                        pullRequest = fixturePullRequest(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(expectedHint).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(GitHubHttpError.RATE_LIMITED.userMessage).assertIsDisplayed()
            compose.onNodeWithText(expectedHint).assertIsDisplayed()
        }
    }

    @Test
    fun openingPullRequestFromCachedListPropagatesOfflineAndHidesEditors() {
        val cacheStore = ReliabilityMemoryCacheStore()
        val cachedSearchPayload =
            """
            {
              "total_count": 1,
              "incomplete_results": false,
              "items": [
                {
                  "number": 42,
                  "title": "Cached PR from list",
                  "state": "open",
                  "repository_url": "https://api.github.com/repos/fixture-owner/fixture-repo",
                  "html_url": "https://github.com/fixture-owner/fixture-repo/pull/42",
                  "pull_request": {"url": "https://api.github.com/repos/fixture-owner/fixture-repo/pulls/42"},
                  "user": {"login": "other-author"},
                  "labels": [],
                  "updated_at": "2026-10-01T10:00:00Z"
                }
              ]
            }
            """.trimIndent()
        cacheStore.put(
            "fixture-user",
            githubPullRequestsPath(GitHubPullRequestFilter.OPEN),
            cachedSearchPayload,
            statusCode = 200,
        )

        UiReliabilityServer { requestLine ->
            when {
                requestLine.startsWith("GET /search/issues") -> UiStubResponse(statusCode = -1)
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/pulls/42/files") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/pulls/42/reviews") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/42/comments") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/commits/") -> UiStubResponse(200, body = """{"check_runs":[],"statuses":[],"state":"success"}""")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/pulls/42") -> UiStubResponse(200, body = prJson())
                else -> UiStubResponse(200, body = "[]")
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestsScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(isOffline = false),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        onShowIssues = {},
                        cacheStore = cacheStore,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Cached PR from list").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Cached PR from list").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("PR description").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_comment_input").assertDoesNotExist()
            compose.onNodeWithTag("pr_review_input").assertDoesNotExist()
        }
    }

    @Test
    fun openingPullRequestFromCachedNotificationsPropagatesOfflineAndHidesEditors() {
        val cacheStore = ReliabilityMemoryCacheStore()
        val cachedNotificationsPayload =
            """
            [
              {
                "id": "notif-pr-42",
                "unread": true,
                "reason": "review_requested",
                "updated_at": "2026-10-01T10:00:00Z",
                "subject": {
                  "title": "Cached PR notification",
                  "type": "PullRequest",
                  "url": "https://api.github.com/repos/fixture-owner/fixture-repo/pulls/42"
                },
                "repository": {
                  "id": 1,
                  "full_name": "fixture-owner/fixture-repo"
                }
              }
            ]
            """.trimIndent()
        cacheStore.put(
            "fixture-user",
            GitHubNotificationPager.FIRST_PAGE_PATH,
            cachedNotificationsPayload,
            statusCode = 200,
        )

        UiReliabilityServer { requestLine ->
            when {
                requestLine.startsWith("GET /notifications") -> UiStubResponse(statusCode = -1)
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/pulls/42/files") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/pulls/42/reviews") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/42/comments") -> UiStubResponse(200, body = "[]")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/commits/") -> UiStubResponse(200, body = """{"check_runs":[],"statuses":[],"state":"success"}""")
                requestLine.startsWith("GET /repos/fixture-owner/fixture-repo/pulls/42") -> UiStubResponse(200, body = prJson())
                else -> UiStubResponse(200, body = "[]")
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubNotificationsScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession(isOffline = false),
                        sessionRestoring = false,
                        onSessionExpired = {},
                        onAppearance = {},
                        cacheStore = cacheStore,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notification-card-notif-pr-42").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notification-card-notif-pr-42").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notification-open-origin").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notification-open-origin").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("PR description").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_comment_input").assertDoesNotExist()
            compose.onNodeWithTag("pr_review_input").assertDoesNotExist()
        }
    }
}

private data class UiStubResponse(
    val statusCode: Int,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "{}",
)

private class UiReliabilityServer(
    private val responder: (String) -> UiStubResponse,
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
                        var contentLength = 0
                        while (true) {
                            val header = reader.readLine() ?: break
                            if (header.isEmpty()) break
                            if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLength > 0) {
                            repeat(contentLength) { reader.read() }
                        }
                        val response = responder(requestLine)
                        if (response.statusCode < 0) {
                            return@use
                        }
                        val bytes = response.body.toByteArray(StandardCharsets.UTF_8)
                        val headerLines =
                            buildString {
                                append("HTTP/1.1 ${response.statusCode} Status\r\n")
                                append("Content-Type: application/json\r\n")
                                response.headers.forEach { (k, v) -> append("$k: $v\r\n") }
                                append("Content-Length: ${bytes.size}\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                        socket.getOutputStream().apply {
                            write(headerLines.toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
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

private class ReliabilityMemoryCacheStore : GitHubCacheStore {
    private val entries = java.util.concurrent.ConcurrentHashMap<String, CachedResponse>()

    private fun key(
        accountLogin: String,
        resourceKey: String,
    ): String = "${accountLogin.trim().lowercase(java.util.Locale.ROOT)}|${resourceKey.trim()}"

    override fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse? = entries[key(accountLogin, resourceKey)]

    override fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        val now = System.currentTimeMillis()
        entries[key(accountLogin, resourceKey)] =
            CachedResponse(
                accountLogin = accountLogin.trim().lowercase(java.util.Locale.ROOT),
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
    ): Boolean = false

    override fun clear(accountLogin: String): Boolean = true

    override fun clearAll(): Boolean = true
}
