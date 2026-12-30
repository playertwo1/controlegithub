package com.playertwo.controlegithub

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class DailySummaryUiTest {
    @get:Rule val compose = createComposeRule()

    private val now = Instant.parse("2026-10-17T15:00:00Z")
    private val zone = ZoneId.of("America/Sao_Paulo")

    private fun fixtureSummary(
        source: DailySummaryDataSource = DailySummaryDataSource.ONLINE,
        cachedAt: Long? = null,
        notificationsStatus: DailySummarySourceStatus = DailySummarySourceStatus.LIVE,
        workflowsStatus: DailySummarySourceStatus = DailySummarySourceStatus.LIVE,
        issuesStatus: DailySummarySourceStatus = DailySummarySourceStatus.LIVE,
        monitoredCiRepositories: Int = 3,
    ): DailySummary {
        val windowStart = now.minusSeconds(86400)
        val windowEnd = now
        val metrics =
            DailySummaryMetrics(
                totalNotifications = 5,
                unreadNotifications = 2,
                reviewRequests = 1,
                mentions = 2,
                successfulWorkflows = 3,
                failedWorkflows = 1,
                activeIssues = 4,
                notificationsStatus = notificationsStatus,
                workflowsStatus = workflowsStatus,
                issuesStatus = issuesStatus,
                monitoredCiRepositories = monitoredCiRepositories,
            )
        val items =
            listOf(
                DailySummaryItem("1", "Pull Request Review", "owner/repo · review_requested", "Notificação", now.minusSeconds(3600)),
                DailySummaryItem("2", "CI Build", "owner/repo · success", "CI/CD", now.minusSeconds(7200)),
            )
        return DailySummary(
            windowStart = windowStart,
            windowEnd = windowEnd,
            zoneId = zone,
            metrics = metrics,
            items = items,
            dataSource = source,
            cachedAtMillis = cachedAt,
        )
    }

    @Test
    fun dailySummaryDisplaysPeriodTimezoneAndMetrics() {
        val summary = fixtureSummary(DailySummaryDataSource.ONLINE)
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                DailySummaryCard(
                    summary = summary,
                )
            }
        }

        // Verify period & timezone
        compose.onNodeWithTag("daily_summary_period").assertIsDisplayed()
        compose.onNodeWithTag("daily_summary_timezone").assertIsDisplayed()
        compose.onNodeWithText("Fuso horário: America/Sao_Paulo").assertIsDisplayed()

        // Verify source badge
        compose.onNodeWithTag("daily_summary_source").assertIsDisplayed()
        compose.onNodeWithText("Ao vivo do GitHub").assertIsDisplayed()

        // Verify metrics
        compose.onNodeWithText("5").assertIsDisplayed() // Notificações
        compose.onNodeWithText("2 não lidas").assertIsDisplayed()
        compose.onNodeWithText("1").assertIsDisplayed() // Revisões PR
        compose.onNodeWithText("3 / 1").assertIsDisplayed() // CI / Workflows
        compose.onNodeWithText("4").assertIsDisplayed() // Issues
        compose.onNodeWithTag("daily_summary_ci_scope").assertIsDisplayed()
        compose.onNodeWithText("CI em 3 repositórios ativos").assertIsDisplayed()
    }

    @Test
    fun dailySummaryExportMarkdownCopiesToClipboardAndShowsFeedback() {
        val summary = fixtureSummary(DailySummaryDataSource.ONLINE)
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                DailySummaryCard(
                    summary = summary,
                )
            }
        }

        // Export button is displayed
        compose.onNodeWithTag("daily_summary_export_button").assertIsDisplayed()
        compose.onNodeWithText("Exportar Markdown").performClick()

        // Feedback is displayed
        compose.onNodeWithTag("daily_summary_export_feedback").assertIsDisplayed()
        compose.onNodeWithText("Resumo copiado em formato Markdown!").assertIsDisplayed()
    }

    @Test
    fun dailySummaryDisplaysCachedSourceWhenOffline() {
        val cachedSummary =
            fixtureSummary(
                source = DailySummaryDataSource.CACHED,
                cachedAt = 1729166400000L,
            )
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                DailySummaryCard(
                    summary = cachedSummary,
                )
            }
        }

        compose.onNodeWithTag("daily_summary_source").assertIsDisplayed()
        compose.onNodeWithText("Cache local").assertIsDisplayed()
        compose.onNodeWithTag("daily_summary_cached_timestamp").assertIsDisplayed()
    }

    @Test
    fun dailySummaryDisplaysPartialCoverageSource() {
        var retried = false
        val partialSummary =
            fixtureSummary(
                source = DailySummaryDataSource.PARTIAL,
                issuesStatus = DailySummarySourceStatus.UNAVAILABLE,
            )
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                DailySummaryCard(
                    summary = partialSummary,
                    onRetry = { retried = true },
                )
            }
        }

        compose.onNodeWithTag("daily_summary_source").assertIsDisplayed()
        compose.onNodeWithText("Cobertura parcial").assertIsDisplayed()
        compose.onNodeWithText("—").assertIsDisplayed()
        compose.onNodeWithText("indisponível").assertIsDisplayed()
        compose.onNodeWithTag("daily_summary_retry_button").assertIsDisplayed().performClick()
        assertTrue(retried)
    }

    @Test
    fun homeScreenLoadsLiveMultiSourceSummaryAndExportsMarkdown() {
        val recentTime = Instant.now().minusSeconds(1800).toString()
        val clipboard = RecordingClipboardManager()
        val recentStore =
            InMemoryRecentRepositoriesStore(
                mapOf(
                    "octocat" to
                        listOf(
                            RecentRepositoryEntry(1L, "octocat", "app", "octocat/app"),
                            RecentRepositoryEntry(2L, "octocat", "core", "octocat/core"),
                        ),
                ),
            )
        val cacheStore = UiTestMemoryCacheStore()

        DailySummaryStubServer { path ->
            when (path) {
                "/user" -> {
                    200 to """{"login":"octocat","html_url":"https://github.com/octocat","name":"Octocat","public_repos":5,"owned_private_repos":2,"followers":10}"""
                }

                GitHubNotificationPager.FIRST_PAGE_PATH -> {
                    200 to
                        """
                        [
                          {
                            "id": "n-1",
                            "unread": true,
                            "reason": "review_requested",
                            "updated_at": "$recentTime",
                            "subject": {"title": "Review PR #9", "type": "PullRequest"},
                            "repository": {"id": 1, "full_name": "octocat/app"}
                          },
                          {
                            "id": "n-2",
                            "unread": false,
                            "reason": "mention",
                            "updated_at": "$recentTime",
                            "subject": {"title": "Already read mention", "type": "Issue"},
                            "repository": {"id": 3, "full_name": "octocat/docs"}
                          }
                        ]
                        """.trimIndent()
                }

                githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> {
                    200 to
                        """
                        [
                          {
                            "number": 12,
                            "title": "Fix Home Summary",
                            "state": "open",
                            "html_url": "https://github.com/octocat/app/issues/12",
                            "repository": {"full_name": "octocat/app"},
                            "user": {"login": "octocat"},
                            "assignees": [],
                            "labels": [],
                            "updated_at": "$recentTime"
                          }
                        ]
                        """.trimIndent()
                }

                "/repos/octocat/app/actions/runs?per_page=20" -> {
                    200 to
                        """
                        {"workflow_runs":[{"id":101,"workflow_id":1,"name":"Android CI","run_number":7,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$recentTime"}]}
                        """.trimIndent()
                }

                "/repos/octocat/core/actions/runs?per_page=20" -> {
                    200 to
                        """
                        {"workflow_runs":[{"id":102,"workflow_id":2,"name":"Core Lint","run_number":3,"event":"push","status":"completed","conclusion":"failure","head_branch":"main","created_at":"$recentTime"}]}
                        """.trimIndent()
                }

                "/repos/octocat/docs/actions/runs?per_page=20" -> {
                    200 to """{"workflow_runs":[]}"""
                }

                else -> {
                    404 to "{}"
                }
            }
        }.use { server ->
            val session =
                GitHubSession(
                    GitHubUser("octocat", "https://github.com/octocat"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CompositionLocalProvider(
                        LocalRecentRepositoriesStore provides recentStore,
                        LocalClipboardManager provides clipboard,
                    ) {
                        GitHubHomeScreen(
                            modifier = Modifier,
                            client = GitHubHttpClient(server.baseUri),
                            session = session,
                            sessionRestoring = false,
                            onOpenRepositories = {},
                            onSessionExpired = {},
                            onLogout = {},
                            onAppearance = {},
                            cacheStore = cacheStore,
                        )
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("daily_summary_card").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("daily_summary_source").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Ao vivo do GitHub").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("1 / 1").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("CI em 3 repositórios ativos").performScrollTo().assertIsDisplayed()

            compose.onNodeWithTag("daily_summary_export_button").performScrollTo().performClick()
            val exported = clipboard.lastText.orEmpty()
            assertTrue(exported.contains("Fonte: Dados ao vivo do GitHub"))
            assertTrue(exported.contains("CI em 3 repositórios ativos"))
            assertTrue(exported.contains("| Workflows de CI com sucesso | 1 |"))
            assertTrue(exported.contains("| Workflows de CI com falha | 1 |"))
            assertTrue(exported.contains("| Issues ativas no período | 1 |"))
            assertTrue(exported.contains("## Principais Eventos"))
            assertTrue(exported.contains("Android CI"))
            assertTrue(exported.contains("Fix Home Summary"))
        }
    }

    @Test
    fun homeScreenShowsPartialCoverageOnFailureAndRecoversOnRetry() {
        val recentTime = Instant.now().minusSeconds(1800).toString()
        val failIssues = AtomicBoolean(true)
        val clipboard = RecordingClipboardManager()
        val recentStore =
            InMemoryRecentRepositoriesStore(
                mapOf("octocat" to listOf(RecentRepositoryEntry(1L, "octocat", "app", "octocat/app"))),
            )

        DailySummaryStubServer { path ->
            when (path) {
                "/user" -> {
                    200 to """{"login":"octocat","html_url":"https://github.com/octocat","name":"Octocat","public_repos":5,"owned_private_repos":2,"followers":10}"""
                }

                GitHubNotificationPager.FIRST_PAGE_PATH -> {
                    200 to "[]"
                }

                githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> {
                    if (failIssues.get()) {
                        500 to "{}"
                    } else {
                        200 to
                            """
                            [
                              {
                                "number": 99,
                                "title": "Recovered issue",
                                "state": "open",
                                "html_url": "https://github.com/octocat/app/issues/99",
                                "repository": {"full_name": "octocat/app"},
                                "user": {"login": "octocat"},
                                "assignees": [],
                                "labels": [],
                                "updated_at": "$recentTime"
                              }
                            ]
                            """.trimIndent()
                    }
                }

                "/repos/octocat/app/actions/runs?per_page=20" -> {
                    200 to
                        """
                        {"workflow_runs":[{"id":201,"workflow_id":1,"name":"App CI","run_number":9,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$recentTime"}]}
                        """.trimIndent()
                }

                else -> {
                    404 to "{}"
                }
            }
        }.use { server ->
            val session =
                GitHubSession(
                    GitHubUser("octocat", "https://github.com/octocat"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CompositionLocalProvider(
                        LocalRecentRepositoriesStore provides recentStore,
                        LocalClipboardManager provides clipboard,
                    ) {
                        GitHubHomeScreen(
                            modifier = Modifier,
                            client = GitHubHttpClient(server.baseUri),
                            session = session,
                            sessionRestoring = false,
                            onOpenRepositories = {},
                            onSessionExpired = {},
                            onLogout = {},
                            onAppearance = {},
                        )
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Cobertura parcial").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Cobertura parcial").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("—").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("indisponível").performScrollTo().assertIsDisplayed()

            compose.onNodeWithTag("daily_summary_export_button").performScrollTo().performClick()
            val partialMarkdown = clipboard.lastText.orEmpty()
            assertTrue(partialMarkdown.contains("| Issues ativas no período | Indisponível |"))

            failIssues.set(false)
            compose.onNodeWithTag("daily_summary_retry_button").performScrollTo().performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Ao vivo do GitHub").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Ao vivo do GitHub").performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun homeScreenFallsBackToCacheWhenNetworkFails() {
        val recentTime = Instant.now().minusSeconds(1800).toString()
        val cacheStore = UiTestMemoryCacheStore()
        cacheStore.put(
            "octocat",
            GitHubNotificationPager.FIRST_PAGE_PATH,
            """
            [
              {
                "id": "c-1",
                "unread": true,
                "reason": "review_requested",
                "updated_at": "$recentTime",
                "subject": {"title": "Cached PR", "type": "PullRequest"},
                "repository": {"id": 1, "full_name": "octocat/app"}
              }
            ]
            """.trimIndent(),
        )
        cacheStore.put("octocat", githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL), "[]")
        cacheStore.put(
            "octocat",
            "/repos/octocat/app/actions/runs?per_page=20",
            """{"workflow_runs":[{"id":301,"workflow_id":1,"name":"Cached CI","run_number":4,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$recentTime"}]}""",
        )

        DailySummaryStubServer { path ->
            when (path) {
                "/user" -> 200 to """{"login":"octocat","html_url":"https://github.com/octocat","name":"Octocat","public_repos":5,"owned_private_repos":2,"followers":10}"""
                else -> 503 to "{}"
            }
        }.use { server ->
            val session =
                GitHubSession(
                    GitHubUser("octocat", "https://github.com/octocat"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CompositionLocalProvider(
                        LocalRecentRepositoriesStore provides InMemoryRecentRepositoriesStore(),
                    ) {
                        GitHubHomeScreen(
                            modifier = Modifier,
                            client = GitHubHttpClient(server.baseUri),
                            session = session,
                            sessionRestoring = false,
                            onOpenRepositories = {},
                            onSessionExpired = {},
                            onLogout = {},
                            onAppearance = {},
                            cacheStore = cacheStore,
                        )
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Cache local").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Cache local").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("1 / 0").performScrollTo().assertIsDisplayed()
        }
    }
}

private class RecordingClipboardManager : ClipboardManager {
    var lastText: String? = null

    override fun setText(annotatedString: AnnotatedString) {
        lastText = annotatedString.text
    }

    override fun getText(): AnnotatedString? = lastText?.let(::AnnotatedString)
}

internal class UiTestMemoryCacheStore(
    private val ageMillis: Long = 0L,
) : GitHubCacheStore {
    private val entries = ConcurrentHashMap<String, CachedResponse>()

    private fun key(
        accountLogin: String,
        resourceKey: String,
    ): String = "${accountLogin.trim().lowercase(Locale.ROOT)}|${resourceKey.trim()}"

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
        val now = System.currentTimeMillis() - ageMillis
        entries[key(accountLogin, resourceKey)] =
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
    ): Boolean = false

    override fun clear(accountLogin: String): Boolean = true

    override fun clearAll(): Boolean = true
}

internal class DailySummaryStubServer(
    private val responder: (String) -> Pair<Int, String>,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI("http://127.0.0.1:${server.localPort}/")
    val requestedPaths = CopyOnWriteArrayList<String>()

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        val path = requestLine.split(' ').getOrNull(1) ?: "/"
                        requestedPaths += path
                        val (status, body) = responder(path)
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        val reason =
                            when (status) {
                                200 -> "OK"
                                401 -> "Unauthorized"
                                403 -> "Forbidden"
                                404 -> "Not Found"
                                else -> "Server Error"
                            }
                        socket.getOutputStream().apply {
                            write(
                                (
                                    "HTTP/1.1 $status $reason\r\n" +
                                        "Content-Type: application/json\r\n" +
                                        "Content-Length: ${bytes.size}\r\n" +
                                        "Connection: close\r\n\r\n"
                                ).toByteArray(StandardCharsets.US_ASCII),
                            )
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
