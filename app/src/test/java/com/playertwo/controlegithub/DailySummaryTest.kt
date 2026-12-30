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
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class DailySummaryTest {
    private val now = Instant.parse("2026-10-17T12:00:00Z")
    private val windowStart = now.minusSeconds(86400) // 24h prior
    private val windowEnd = now
    private val zoneSaoPaulo = ZoneId.of("America/Sao_Paulo")

    @Test
    fun buildDailySummaryCalculatesMetricsAndDeduplicates() {
        val notif1 =
            GitHubNotification(
                id = "101",
                unread = true,
                reason = "review_requested",
                title = "PR review needed",
                subjectType = "PullRequest",
                repositoryId = 1L,
                repositoryFullName = "owner/repo",
                updatedAt = now.minusSeconds(3600),
                subjectApiUrl = null,
            )
        // Duplicate of notif1 with same id
        val notif1Duplicate = notif1.copy(unread = false)

        val notif2 =
            GitHubNotification(
                id = "102",
                unread = true,
                reason = "mention",
                title = "Mentioned in issue",
                subjectType = "Issue",
                repositoryId = 1L,
                repositoryFullName = "owner/repo",
                updatedAt = now.minusSeconds(7200),
                subjectApiUrl = null,
            )

        // Notification outside window
        val notifOutside = notif1.copy(id = "103", updatedAt = now.minusSeconds(100000))

        val runSuccess =
            GitHubWorkflowRun(
                id = 201L,
                workflowId = 1L,
                workflowName = "CI Test",
                runNumber = 42L,
                event = "push",
                status = "completed",
                conclusion = "success",
                branch = "main",
                createdAt = now.minusSeconds(1800),
            )
        // Duplicate run
        val runSuccessDuplicate = runSuccess.copy(workflowName = "Duplicate CI")

        val runFailure =
            runSuccess.copy(
                id = 202L,
                conclusion = "failure",
                createdAt = now.minusSeconds(900),
            )

        val issue =
            GitHubIssue(
                number = 15,
                title = "Fix crash",
                state = GitHubIssueState.OPEN,
                repository = "owner/repo",
                author = "dev",
                assignees = listOf("dev"),
                labels = listOf("bug"),
                updatedAt = now.minusSeconds(600),
            )

        val summary =
            buildDailySummary(
                notifications = listOf(notif1, notif1Duplicate, notif2, notifOutside),
                workflowRuns = listOf(runSuccess, runSuccessDuplicate, runFailure),
                issues = listOf(issue, issue), // duplicate issue
                windowStart = windowStart,
                windowEnd = windowEnd,
                zoneId = zoneSaoPaulo,
                isOfflineCache = false,
            )

        // Metrics verification
        assertEquals(2, summary.metrics.totalNotifications) // notif1 + notif2 (notifOutside excluded, duplicate deduplicated)
        assertEquals(2, summary.metrics.unreadNotifications)
        assertEquals(1, summary.metrics.reviewRequests)
        assertEquals(1, summary.metrics.mentions)
        assertEquals(1, summary.metrics.successfulWorkflows)
        assertEquals(1, summary.metrics.failedWorkflows)
        assertEquals(1, summary.metrics.activeIssues)

        // Total deduplicated items = 2 notifications + 2 runs + 1 issue = 5 items
        assertEquals(5, summary.items.size)
        assertEquals(DailySummaryDataSource.ONLINE, summary.dataSource)
        assertEquals(zoneSaoPaulo, summary.zoneId)
    }

    @Test
    fun buildDailySummaryHandlesOfflineAndPartialSources() {
        val summaryCached =
            buildDailySummary(
                windowStart = windowStart,
                windowEnd = windowEnd,
                zoneId = zoneSaoPaulo,
                isOfflineCache = true,
                cachedAtMillis = 1729166400000L,
            )
        assertEquals(DailySummaryDataSource.CACHED, summaryCached.dataSource)
        assertEquals(1729166400000L, summaryCached.cachedAtMillis)

        val summaryPartial =
            buildDailySummary(
                windowStart = windowStart,
                windowEnd = windowEnd,
                zoneId = zoneSaoPaulo,
                hasPartialFailure = true,
            )
        assertEquals(DailySummaryDataSource.PARTIAL, summaryPartial.dataSource)
    }

    @Test
    fun exportDailySummaryToMarkdownProducesStructuredDocument() {
        val summary =
            buildDailySummary(
                notifications =
                    listOf(
                        GitHubNotification(
                            id = "1",
                            unread = true,
                            reason = "review_requested",
                            title = "PR Ready for Review",
                            subjectType = "PullRequest",
                            repositoryId = 1L,
                            repositoryFullName = "player/app",
                            updatedAt = now.minusSeconds(1800),
                            subjectApiUrl = null,
                        ),
                    ),
                windowStart = windowStart,
                windowEnd = windowEnd,
                zoneId = zoneSaoPaulo,
                isOfflineCache = false,
            )

        val markdown = exportDailySummaryToMarkdown(summary)

        assertTrue(markdown.contains("# Resumo Diário de Atividades"))
        assertTrue(markdown.contains("America/Sao_Paulo"))
        assertTrue(markdown.contains("Fonte: Dados ao vivo do GitHub"))
        assertTrue(markdown.contains("| Notificações recebidas | 1 |"))
        assertTrue(markdown.contains("| Solicitações de revisão (PR) | 1 |"))
        assertTrue(markdown.contains("## Principais Eventos"))
        assertTrue(markdown.contains("PR Ready for Review"))
        assertTrue(markdown.contains("player/app · review_requested"))
    }

    @Test
    fun exportDailySummaryToMarkdownOutputsUnavailableAndCiScopeAndEvents() {
        val summary =
            buildDailySummary(
                notifications =
                    listOf(
                        GitHubNotification(
                            id = "n1",
                            unread = false,
                            reason = "mention",
                            title = "Release checklist",
                            subjectType = "Issue",
                            repositoryId = 10L,
                            repositoryFullName = "octocat/app",
                            updatedAt = now.minusSeconds(1200),
                            subjectApiUrl = null,
                        ),
                    ),
                workflowRuns =
                    listOf(
                        GitHubWorkflowRun(
                            id = 501L,
                            workflowId = 10L,
                            workflowName = "Android CI",
                            runNumber = 88L,
                            event = "push",
                            status = "completed",
                            conclusion = "success",
                            branch = "main",
                            createdAt = now.minusSeconds(600),
                        ),
                    ),
                issues = emptyList(),
                windowStart = windowStart,
                windowEnd = windowEnd,
                zoneId = zoneSaoPaulo,
                notificationsStatus = DailySummarySourceStatus.LIVE,
                workflowsStatus = DailySummarySourceStatus.LIVE,
                issuesStatus = DailySummarySourceStatus.UNAVAILABLE,
                monitoredCiRepositories = 3,
            )

        assertEquals(DailySummaryDataSource.PARTIAL, summary.dataSource)

        val markdown = exportDailySummaryToMarkdown(summary)
        assertTrue(markdown.contains("Fonte: Cobertura parcial"))
        assertTrue(markdown.contains("- **Cobertura de CI:** CI em 3 repositórios ativos"))
        assertTrue(markdown.contains("| Notificações recebidas | 1 |"))
        assertTrue(markdown.contains("| Workflows de CI com sucesso | 1 |"))
        assertTrue(markdown.contains("| Issues ativas no período | Indisponível |"))
        assertTrue(markdown.contains("## Principais Eventos"))
        assertTrue(markdown.contains("Android CI"))
    }

    @Test
    fun loaderFetchesAllSourcesCapsCiFanOutAtFiveAndCachesPayloads() =
        runBlocking {
            val recentUpdated = now.minusSeconds(1800).toString()
            val oldUpdated = now.minusSeconds(172800).toString()
            val notificationsJson =
                """
                [
                  {
                    "id": "10",
                    "unread": false,
                    "reason": "review_requested",
                    "updated_at": "$recentUpdated",
                    "subject": {"title": "Review PR #7", "type": "PullRequest"},
                    "repository": {"id": 10, "full_name": "octocat/repo-recent-1"}
                  },
                  {
                    "id": "11",
                    "unread": true,
                    "reason": "mention",
                    "updated_at": "$recentUpdated",
                    "subject": {"title": "Mention in repo 4", "type": "Issue"},
                    "repository": {"id": 14, "full_name": "octocat/repo-notif-4"}
                  },
                  {
                    "id": "12",
                    "unread": true,
                    "reason": "mention",
                    "updated_at": "$recentUpdated",
                    "subject": {"title": "Mention in repo 5", "type": "Issue"},
                    "repository": {"id": 15, "full_name": "octocat/repo-notif-5"}
                  },
                  {
                    "id": "13",
                    "unread": true,
                    "reason": "mention",
                    "updated_at": "$recentUpdated",
                    "subject": {"title": "Mention in repo 6 (over cap)", "type": "Issue"},
                    "repository": {"id": 16, "full_name": "octocat/repo-notif-6"}
                  },
                  {
                    "id": "14",
                    "unread": true,
                    "reason": "mention",
                    "updated_at": "$oldUpdated",
                    "subject": {"title": "Old notification", "type": "Issue"},
                    "repository": {"id": 17, "full_name": "octocat/repo-old"}
                  }
                ]
                """.trimIndent()
            val issuesJson =
                """
                [
                  {
                    "number": 42,
                    "title": "Fix daily summary",
                    "state": "open",
                    "html_url": "https://github.com/octocat/repo-recent-1/issues/42",
                    "repository": {"full_name": "octocat/repo-recent-1"},
                    "user": {"login": "octocat"},
                    "assignees": [],
                    "labels": [],
                    "updated_at": "$recentUpdated"
                  }
                ]
                """.trimIndent()
            val runCreated = now.minusSeconds(900).toString()

            StubDailySummaryServer { path ->
                when {
                    path == GitHubNotificationPager.FIRST_PAGE_PATH -> {
                        200 to notificationsJson
                    }

                    path == githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> {
                        200 to issuesJson
                    }

                    path == "/repos/octocat/repo-recent-1/actions/runs?per_page=20" -> {
                        200 to
                            """
                            {"workflow_runs":[{"id":1001,"workflow_id":1,"name":"CI Build","run_number":10,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$runCreated"}]}
                            """.trimIndent()
                    }

                    path == "/repos/octocat/repo-recent-2/actions/runs?per_page=20" -> {
                        200 to
                            """
                            {"workflow_runs":[{"id":1002,"workflow_id":2,"name":"Lint","run_number":11,"event":"push","status":"completed","conclusion":"failure","head_branch":"main","created_at":"$runCreated"}]}
                            """.trimIndent()
                    }

                    path.startsWith("/repos/octocat/") && path.endsWith("/actions/runs?per_page=20") -> {
                        200 to """{"workflow_runs":[]}"""
                    }

                    else -> {
                        404 to "{}"
                    }
                }
            }.use { server ->
                val cacheStore = InMemoryTestCacheStore(nowMillis = now.toEpochMilli())
                val recentStore =
                    InMemoryRecentRepositoriesStore(
                        mapOf(
                            "octocat" to
                                listOf(
                                    RecentRepositoryEntry(1, "octocat", "repo-recent-1", "octocat/repo-recent-1"),
                                    RecentRepositoryEntry(2, "octocat", "repo-recent-2", "octocat/repo-recent-2"),
                                    RecentRepositoryEntry(3, "octocat", "repo-recent-3", "octocat/repo-recent-3"),
                                ),
                        ),
                    )
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cacheStore,
                        recentRepositoriesStore = recentStore,
                        nowProvider = { now },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                val result = loader.load(session)
                assertFalse(result.unauthorized)
                val summary = result.summary
                assertNotNull(summary)
                summary!!

                assertEquals(DailySummaryDataSource.ONLINE, summary.dataSource)
                assertEquals(DailySummarySourceStatus.LIVE, summary.notificationsStatus)
                assertEquals(DailySummarySourceStatus.LIVE, summary.workflowsStatus)
                assertEquals(DailySummarySourceStatus.LIVE, summary.issuesStatus)
                assertEquals(5, summary.monitoredCiRepositories)
                assertEquals(4, summary.metrics.totalNotifications) // read notification included, old excluded
                assertEquals(3, summary.metrics.unreadNotifications)
                assertEquals(1, summary.metrics.reviewRequests)
                assertEquals(1, summary.metrics.successfulWorkflows)
                assertEquals(1, summary.metrics.failedWorkflows)
                assertEquals(1, summary.metrics.activeIssues)

                val ciPaths = server.requestedPaths.filter { it.contains("/actions/runs?per_page=20") }
                assertEquals(5, ciPaths.size)
                assertFalse(ciPaths.any { it.contains("repo-notif-6") })
                assertFalse(ciPaths.any { it.contains("repo-old") })

                assertNotNull(cacheStore.get("octocat", GitHubNotificationPager.FIRST_PAGE_PATH))
                assertNotNull(cacheStore.get("octocat", githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL)))
                assertNotNull(cacheStore.get("octocat", "/repos/octocat/repo-recent-1/actions/runs?per_page=20"))

                val markdown = exportDailySummaryToMarkdown(summary)
                assertTrue(markdown.contains("CI em 5 repositórios ativos"))
                assertTrue(markdown.contains("CI Build"))
                assertTrue(markdown.contains("Fix daily summary"))
            }
        }

    @Test
    fun loaderFallsBackToCacheIndividuallyAndMarksPartialWhenUncachedSourceFails() =
        runBlocking {
            val recentUpdated = now.minusSeconds(1200).toString()
            val cachedAt = now.minusSeconds(600).toEpochMilli()
            val notificationsJson =
                """
                [
                  {
                    "id": "20",
                    "unread": true,
                    "reason": "review_requested",
                    "updated_at": "$recentUpdated",
                    "subject": {"title": "Cached PR", "type": "PullRequest"},
                    "repository": {"id": 20, "full_name": "octocat/repo-a"}
                  }
                ]
                """.trimIndent()

            val cacheStore = InMemoryTestCacheStore(nowMillis = cachedAt)
            cacheStore.put("octocat", GitHubNotificationPager.FIRST_PAGE_PATH, notificationsJson)

            StubDailySummaryServer { path ->
                when (path) {
                    GitHubNotificationPager.FIRST_PAGE_PATH -> {
                        503 to "{}"
                    }

                    githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> {
                        500 to "{}"
                    }

                    "/repos/octocat/repo-a/actions/runs?per_page=20" -> {
                        200 to
                            """
                            {"workflow_runs":[{"id":3001,"workflow_id":1,"name":"Unit Tests","run_number":5,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$recentUpdated"}]}
                            """.trimIndent()
                    }

                    else -> {
                        404 to "{}"
                    }
                }
            }.use { server ->
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cacheStore,
                        recentRepositoriesStore = InMemoryRecentRepositoriesStore(),
                        nowProvider = { now },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                val result = loader.load(session)
                assertFalse(result.unauthorized)
                val summary = result.summary!!

                assertEquals(DailySummaryDataSource.PARTIAL, summary.dataSource)
                assertEquals(DailySummarySourceStatus.CACHED, summary.notificationsStatus)
                assertEquals(DailySummarySourceStatus.LIVE, summary.workflowsStatus)
                assertEquals(DailySummarySourceStatus.UNAVAILABLE, summary.issuesStatus)
                assertEquals(1, summary.monitoredCiRepositories)
                assertEquals(1, summary.metrics.totalNotifications)
                assertEquals(1, summary.metrics.successfulWorkflows)
                assertEquals(cachedAt, summary.cachedAtMillis)
            }
        }

    @Test
    fun loaderMarksPartialWhenSomeCiRepositoriesFailWithoutCache() =
        runBlocking {
            val recentUpdated = now.minusSeconds(1200).toString()
            StubDailySummaryServer { path ->
                when (path) {
                    GitHubNotificationPager.FIRST_PAGE_PATH -> {
                        200 to "[]"
                    }

                    githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> {
                        200 to "[]"
                    }

                    "/repos/octocat/repo-ok/actions/runs?per_page=20" -> {
                        200 to
                            """
                            {"workflow_runs":[{"id":4001,"workflow_id":1,"name":"Build","run_number":2,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$recentUpdated"}]}
                            """.trimIndent()
                    }

                    "/repos/octocat/repo-fail/actions/runs?per_page=20" -> {
                        502 to "{}"
                    }

                    else -> {
                        404 to "{}"
                    }
                }
            }.use { server ->
                val recentStore =
                    InMemoryRecentRepositoriesStore(
                        mapOf(
                            "octocat" to
                                listOf(
                                    RecentRepositoryEntry(1, "octocat", "repo-ok", "octocat/repo-ok"),
                                    RecentRepositoryEntry(2, "octocat", "repo-fail", "octocat/repo-fail"),
                                ),
                        ),
                    )
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = null,
                        recentRepositoriesStore = recentStore,
                        nowProvider = { now },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                val result = loader.load(session)
                val summary = result.summary!!
                assertEquals(DailySummaryDataSource.PARTIAL, summary.dataSource)
                assertEquals(1, summary.monitoredCiRepositories)
                assertEquals(1, summary.metrics.successfulWorkflows)
            }
        }

    @Test
    fun loaderPropagatesUnauthorizedWithoutFallingBackToCache() =
        runBlocking {
            val cacheStore = InMemoryTestCacheStore(nowMillis = now.minusSeconds(600).toEpochMilli())
            cacheStore.put("octocat", GitHubNotificationPager.FIRST_PAGE_PATH, "[]")
            cacheStore.put("octocat", githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL), "[]")

            StubDailySummaryServer { path ->
                when (path) {
                    GitHubNotificationPager.FIRST_PAGE_PATH -> 200 to "[]"
                    githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> 401 to "{}"
                    else -> 200 to "{}"
                }
            }.use { server ->
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cacheStore,
                        recentRepositoriesStore = InMemoryRecentRepositoriesStore(),
                        nowProvider = { now },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                val result = loader.load(session)
                assertTrue(result.unauthorized)
                assertNull(result.summary)
            }
        }

    @Test
    fun loaderSetsNoRepositoriesStatusWhenNoRecentOrNotifiedReposExist() =
        runBlocking {
            StubDailySummaryServer { path ->
                when (path) {
                    GitHubNotificationPager.FIRST_PAGE_PATH -> 200 to "[]"
                    githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> 200 to "[]"
                    else -> 404 to "{}"
                }
            }.use { server ->
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = null,
                        recentRepositoriesStore = InMemoryRecentRepositoriesStore(),
                        nowProvider = { now },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                val result = loader.load(session)
                val summary = result.summary!!
                assertEquals(DailySummaryDataSource.ONLINE, summary.dataSource)
                assertEquals(DailySummarySourceStatus.NO_REPOSITORIES, summary.workflowsStatus)
                assertEquals(0, summary.monitoredCiRepositories)
            }
        }

    @Test
    fun loaderServesFreshCacheWithoutNetworkOrCacheWritesAndPreservesMetrics() =
        runBlocking {
            val recentUpdated = now.minusSeconds(1800).toString()
            val runCreated = now.minusSeconds(900).toString()
            val notificationsJson =
                """
                [
                  {
                    "id": "10",
                    "unread": true,
                    "reason": "review_requested",
                    "updated_at": "$recentUpdated",
                    "subject": {"title": "Review PR #7", "type": "PullRequest"},
                    "repository": {"id": 10, "full_name": "octocat/repo-1"}
                  }
                ]
                """.trimIndent()
            val issuesJson =
                """
                [
                  {
                    "number": 42,
                    "title": "Fix cache",
                    "state": "open",
                    "html_url": "https://github.com/octocat/repo-1/issues/42",
                    "repository": {"full_name": "octocat/repo-1"},
                    "user": {"login": "octocat"},
                    "assignees": [],
                    "labels": [],
                    "updated_at": "$recentUpdated"
                  }
                ]
                """.trimIndent()
            val runsJson =
                """
                {"workflow_runs":[{"id":1001,"workflow_id":1,"name":"CI","run_number":1,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$runCreated"}]}
                """.trimIndent()

            var currentNow = now
            val cacheStore = InMemoryTestCacheStore(nowMillisProvider = { currentNow.toEpochMilli() })
            val recentStore =
                InMemoryRecentRepositoriesStore(
                    mapOf(
                        "octocat" to
                            (1..5).map { idx ->
                                RecentRepositoryEntry(idx.toLong(), "octocat", "repo-$idx", "octocat/repo-$idx")
                            },
                    ),
                )

            StubDailySummaryServer(
                responderWithHeaders = { path, _ ->
                    when (path) {
                        GitHubNotificationPager.FIRST_PAGE_PATH -> StubResponse(200, notificationsJson, etag = "\"notif-v1\"")
                        githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> StubResponse(200, issuesJson, etag = "\"issues-v1\"")
                        "/repos/octocat/repo-1/actions/runs?per_page=20" -> StubResponse(200, runsJson, etag = "\"runs-1\"")
                        else -> StubResponse(200, """{"workflow_runs":[]}""", etag = "\"runs-empty\"")
                    }
                },
            ).use { server ->
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cacheStore,
                        recentRepositoriesStore = recentStore,
                        nowProvider = { currentNow },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                // Cold load: 7 HTTP requests, 1 batched cache write of 7 entries, 0 standalone puts
                val coldResult = loader.load(session, forceRefresh = false)
                val coldSummary = coldResult.summary!!
                assertEquals(7, server.requestedPaths.size)
                assertEquals(1, cacheStore.putBatchCalls)
                assertEquals(7, cacheStore.lastBatchSize)
                assertEquals(0, cacheStore.putCalls)

                // Subsequent load within freshness TTL (30s later): 0 HTTP requests, 0 cache writes
                currentNow = now.plusSeconds(30)
                val requestsBefore = server.requestedPaths.size
                val batchWritesBefore = cacheStore.putBatchCalls
                val updatesBefore = cacheStore.updateTimestampCalls

                val freshResult = loader.load(session, forceRefresh = false)
                val freshSummary = freshResult.summary!!

                assertEquals(requestsBefore, server.requestedPaths.size)
                assertEquals(batchWritesBefore, cacheStore.putBatchCalls)
                assertEquals(updatesBefore, cacheStore.updateTimestampCalls)
                assertEquals(coldSummary.metrics.totalNotifications, freshSummary.metrics.totalNotifications)
                assertEquals(coldSummary.metrics.unreadNotifications, freshSummary.metrics.unreadNotifications)
                assertEquals(coldSummary.metrics.reviewRequests, freshSummary.metrics.reviewRequests)
                assertEquals(coldSummary.metrics.successfulWorkflows, freshSummary.metrics.successfulWorkflows)
                assertEquals(coldSummary.metrics.failedWorkflows, freshSummary.metrics.failedWorkflows)
                assertEquals(coldSummary.metrics.activeIssues, freshSummary.metrics.activeIssues)
                assertEquals(coldSummary.monitoredCiRepositories, freshSummary.monitoredCiRepositories)
            }
        }

    @Test
    fun loaderForceRefreshAndTtlExpirySendIfNoneMatchAndReturnLiveOn304() =
        runBlocking {
            val recentUpdated = now.minusSeconds(1800).toString()
            val notificationsJson =
                """
                [
                  {
                    "id": "10",
                    "unread": true,
                    "reason": "mention",
                    "updated_at": "$recentUpdated",
                    "subject": {"title": "Ping", "type": "Issue"},
                    "repository": {"id": 10, "full_name": "octocat/repo-1"}
                  }
                ]
                """.trimIndent()
            val issuesJson = "[]"
            val runsJson =
                """
                {"workflow_runs":[{"id":1001,"workflow_id":1,"name":"CI","run_number":1,"event":"push","status":"completed","conclusion":"success","head_branch":"main","created_at":"$recentUpdated"}]}
                """.trimIndent()

            var currentNow = now
            val cacheStore = InMemoryTestCacheStore(nowMillisProvider = { currentNow.toEpochMilli() })
            val recentStore =
                InMemoryRecentRepositoriesStore(
                    mapOf("octocat" to listOf(RecentRepositoryEntry(1L, "octocat", "repo-1", "octocat/repo-1"))),
                )

            StubDailySummaryServer(
                responderWithHeaders = { path, headers ->
                    val expectedEtag =
                        when (path) {
                            GitHubNotificationPager.FIRST_PAGE_PATH -> "\"etag-notif\""
                            githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> "\"etag-issues\""
                            "/repos/octocat/repo-1/actions/runs?per_page=20" -> "\"etag-runs\""
                            else -> null
                        }
                    if (expectedEtag != null && headers["if-none-match"] == expectedEtag) {
                        StubResponse(304, "", etag = expectedEtag)
                    } else {
                        when (path) {
                            GitHubNotificationPager.FIRST_PAGE_PATH -> StubResponse(200, notificationsJson, etag = expectedEtag)
                            githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> StubResponse(200, issuesJson, etag = expectedEtag)
                            "/repos/octocat/repo-1/actions/runs?per_page=20" -> StubResponse(200, runsJson, etag = expectedEtag)
                            else -> StubResponse(404, "{}")
                        }
                    }
                },
            ).use { server ->
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cacheStore,
                        recentRepositoriesStore = recentStore,
                        nowProvider = { currentNow },
                        zoneIdProvider = { zoneSaoPaulo },
                        freshnessTtlMillis = 60_000L,
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                // Initial load (200 OK)
                val first = loader.load(session, forceRefresh = false).summary!!
                assertEquals(DailySummaryDataSource.ONLINE, first.dataSource)
                assertEquals(3, server.requestedPaths.size)

                // Manual forceRefresh within TTL sends If-None-Match and receives 304 -> LIVE + timestamp updated
                currentNow = now.plusSeconds(10)
                val forced = loader.load(session, forceRefresh = true).summary!!
                assertEquals(DailySummaryDataSource.ONLINE, forced.dataSource)
                assertEquals(DailySummarySourceStatus.LIVE, forced.notificationsStatus)
                assertEquals(DailySummarySourceStatus.LIVE, forced.workflowsStatus)
                assertEquals(DailySummarySourceStatus.LIVE, forced.issuesStatus)
                assertEquals(1, forced.metrics.totalNotifications)
                assertEquals(1, forced.metrics.successfulWorkflows)
                assertEquals(3, cacheStore.updateTimestampCalls)
                assertEquals(
                    currentNow.toEpochMilli(),
                    cacheStore.get("octocat", GitHubNotificationPager.FIRST_PAGE_PATH)?.createdAtMillis,
                )

                // After TTL expiry (65s later), non-forced load also revalidates with If-None-Match -> 304 LIVE
                currentNow = currentNow.plusSeconds(65)
                val expired = loader.load(session, forceRefresh = false).summary!!
                assertEquals(DailySummaryDataSource.ONLINE, expired.dataSource)
                assertEquals(6, cacheStore.updateTimestampCalls)
                assertEquals(6, server.receivedIfNoneMatchHeaders.size)
            }
        }

    @Test
    fun loaderForceRefreshAfterPartialFailureRevalidatesAndClearsPartial() =
        runBlocking {
            val recentUpdated = now.minusSeconds(1200).toString()
            var failIssues = true
            var currentNow = now
            val cacheStore = InMemoryTestCacheStore(nowMillisProvider = { currentNow.toEpochMilli() })

            StubDailySummaryServer(
                responderWithHeaders = { path, headers ->
                    when (path) {
                        GitHubNotificationPager.FIRST_PAGE_PATH -> {
                            if (headers["if-none-match"] == "\"n-1\"") {
                                StubResponse(304, "", etag = "\"n-1\"")
                            } else {
                                StubResponse(200, "[]", etag = "\"n-1\"")
                            }
                        }

                        githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL) -> {
                            if (failIssues) {
                                StubResponse(503, "{}")
                            } else {
                                StubResponse(
                                    200,
                                    """[{"number":7,"title":"Recovered","state":"open","html_url":"https://github.com/octocat/r/issues/7","repository":{"full_name":"octocat/r"},"user":{"login":"octocat"},"assignees":[],"labels":[],"updated_at":"$recentUpdated"}]""",
                                    etag = "\"i-1\"",
                                )
                            }
                        }

                        else -> {
                            StubResponse(404, "{}")
                        }
                    }
                },
            ).use { server ->
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cacheStore,
                        recentRepositoriesStore = InMemoryRecentRepositoriesStore(),
                        nowProvider = { currentNow },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )

                val partial = loader.load(session, forceRefresh = false).summary!!
                assertEquals(DailySummaryDataSource.PARTIAL, partial.dataSource)
                assertEquals(DailySummarySourceStatus.UNAVAILABLE, partial.issuesStatus)

                // Recover and force refresh immediately (within TTL)
                failIssues = false
                currentNow = now.plusSeconds(5)
                val recovered = loader.load(session, forceRefresh = true).summary!!
                assertEquals(DailySummaryDataSource.ONLINE, recovered.dataSource)
                assertEquals(DailySummarySourceStatus.LIVE, recovered.notificationsStatus)
                assertEquals(DailySummarySourceStatus.LIVE, recovered.issuesStatus)
                assertEquals(1, recovered.metrics.activeIssues)
            }
        }

    @Test
    fun savedSummaryNeedsEverySourceAndNeverTouchesTheNetwork() =
        runBlocking {
            val saved = now.minusSeconds(3_600).toEpochMilli()
            val cacheStore = InMemoryTestCacheStore(nowMillis = saved)
            val repository = RecentRepositoryEntry(1, "octocat", "novo", "octocat/novo")
            val recentStore = InMemoryRecentRepositoriesStore(mapOf("octocat" to listOf(repository)))
            StubDailySummaryServer(
                responderWithHeaders = { _, _ -> error("A leitura guardada não usa a rede") },
            ).use { server ->
                val loader =
                    DailySummaryLoader(
                        client = GitHubHttpClient(server.baseUri),
                        cacheStore = cacheStore,
                        recentRepositoriesStore = recentStore,
                        nowProvider = { now },
                        zoneIdProvider = { zoneSaoPaulo },
                    )
                val session =
                    GitHubSession(
                        GitHubUser("octocat", "https://github.com/octocat"),
                        SessionCredentials("token-123"),
                    )
                assertNull(loader.cached(session))

                val issues = githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL)
                listOf(GitHubNotificationPager.FIRST_PAGE_PATH, issues).forEach {
                    cacheStore.put(
                        accountLogin = "octocat",
                        resourceKey = it,
                        payload = "[]",
                        statusCode = 200,
                        etag = null,
                    )
                }
                assertNull("falta o CI do repositório novo", loader.cached(session))

                cacheStore.put(
                    accountLogin = "octocat",
                    resourceKey = "/repos/octocat/novo/actions/runs?per_page=20",
                    payload = """{"workflow_runs":[]}""",
                    statusCode = 200,
                    etag = null,
                )
                val summary = loader.cached(session)
                assertEquals(DailySummaryDataSource.CACHED, summary?.dataSource)
                assertEquals(saved, summary?.cachedAtMillis)
                assertTrue(server.requestedPaths.isEmpty())
            }
        }
}

private class InMemoryTestCacheStore(
    private val nowMillisProvider: () -> Long,
) : GitHubCacheStore {
    constructor(nowMillis: Long) : this({ nowMillis })

    private val entries = ConcurrentHashMap<String, CachedResponse>()
    var putCalls = 0
    var putBatchCalls = 0
    var lastBatchSize = 0
    var updateTimestampCalls = 0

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
        putCalls++
        val nowMillis = nowMillisProvider()
        entries[key(accountLogin, resourceKey)] =
            CachedResponse(
                accountLogin = accountLogin.trim().lowercase(Locale.ROOT),
                resourceKey = resourceKey.trim(),
                payload = payload,
                statusCode = statusCode,
                createdAtMillis = nowMillis,
                expiresAtMillis = nowMillis + ttlMillis,
                etag = etag,
            )
        return true
    }

    override fun putBatch(entries: List<CachePutEntry>): Int {
        putBatchCalls++
        lastBatchSize = entries.size
        val nowMillis = nowMillisProvider()
        var written = 0
        for (entry in entries) {
            if (!isCacheableResource(entry.resourceKey, entry.payload)) continue
            this.entries[key(entry.accountLogin, entry.resourceKey)] =
                CachedResponse(
                    accountLogin = entry.accountLogin.trim().lowercase(Locale.ROOT),
                    resourceKey = entry.resourceKey.trim(),
                    payload = entry.payload,
                    statusCode = entry.statusCode,
                    createdAtMillis = nowMillis,
                    expiresAtMillis = nowMillis + entry.ttlMillis,
                    etag = entry.etag,
                )
            written++
        }
        return written
    }

    override fun updateTimestamp(
        accountLogin: String,
        resourceKey: String,
        revalidatedAtMillis: Long,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        val k = key(accountLogin, resourceKey)
        val existing = entries[k] ?: return false
        updateTimestampCalls++
        entries[k] =
            existing.copy(
                createdAtMillis = revalidatedAtMillis,
                expiresAtMillis = revalidatedAtMillis + ttlMillis,
                etag = etag ?: existing.etag,
            )
        return true
    }

    override fun clear(accountLogin: String): Boolean {
        val prefix = "${accountLogin.trim().lowercase(Locale.ROOT)}|"
        entries.keys.removeIf { it.startsWith(prefix) }
        return true
    }

    override fun clearAll(): Boolean {
        entries.clear()
        return true
    }
}

private data class StubResponse(
    val statusCode: Int,
    val body: String,
    val etag: String? = null,
)

private class StubDailySummaryServer(
    private val responderWithHeaders: (String, Map<String, String>) -> StubResponse,
) : AutoCloseable {
    constructor(responder: (String) -> Pair<Int, String>) : this({ path, _ ->
        val (status, body) = responder(path)
        StubResponse(status, body)
    })

    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI("http://127.0.0.1:${server.localPort}/")
    val requestedPaths = CopyOnWriteArrayList<String>()
    val receivedIfNoneMatchHeaders = CopyOnWriteArrayList<String>()

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val headerLine = reader.readLine() ?: break
                            if (headerLine.isEmpty()) break
                            val colon = headerLine.indexOf(':')
                            if (colon > 0) {
                                headers[headerLine.substring(0, colon).trim().lowercase(Locale.ROOT)] =
                                    headerLine.substring(colon + 1).trim()
                            }
                        }
                        headers["if-none-match"]?.let { receivedIfNoneMatchHeaders += it }
                        val path = requestLine.split(' ').getOrNull(1) ?: "/"
                        requestedPaths += path
                        val response = responderWithHeaders(path, headers)
                        val bytes = response.body.toByteArray(StandardCharsets.UTF_8)
                        val reason =
                            when (response.statusCode) {
                                200 -> "OK"
                                304 -> "Not Modified"
                                401 -> "Unauthorized"
                                403 -> "Forbidden"
                                404 -> "Not Found"
                                else -> "Server Error"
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
                            if (response.statusCode != 304) {
                                write(bytes)
                            }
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
