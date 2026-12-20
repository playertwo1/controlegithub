package com.playertwo.controlegithub

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

class GitHubNotificationTriageTest {
    @Test
    fun reasonFilterMatchesAllSupportedReasonsAndCombinesWithReadAndTypeFilters() {
        val items =
            listOf(
                sampleNotification(id = "n-review", unread = true, reason = "review_requested", type = "PullRequest"),
                sampleNotification(id = "n-mention", unread = true, reason = "mention", type = "Issue"),
                sampleNotification(id = "n-team", unread = false, reason = "team_mention", type = "Issue"),
                sampleNotification(id = "n-assign", unread = true, reason = "assign", type = "Issue"),
                sampleNotification(id = "n-ci", unread = true, reason = "ci_activity", type = "CheckSuite"),
                sampleNotification(id = "n-author", unread = false, reason = "author", type = "PullRequest"),
                sampleNotification(id = "n-comment", unread = true, reason = "comment", type = "Issue"),
                sampleNotification(id = "n-security", unread = true, reason = "security_alert", type = "Repository"),
                sampleNotification(id = "n-unknown", unread = false, reason = "custom_reason", type = null),
            )

        assertEquals(
            listOf("n-review"),
            filteredIds(items, reason = NotificationReasonFilter.REVIEW_REQUESTED),
        )
        assertEquals(
            listOf("n-mention", "n-team"),
            filteredIds(items, reason = NotificationReasonFilter.MENTIONS),
        )
        assertEquals(
            listOf("n-mention"),
            filteredIds(
                items,
                read = NotificationReadFilter.UNREAD,
                type = NotificationTypeFilter.ISSUE,
                reason = NotificationReasonFilter.MENTIONS,
            ),
        )
        assertEquals(
            listOf("n-assign"),
            filteredIds(items, reason = NotificationReasonFilter.ASSIGNED),
        )
        assertEquals(
            listOf("n-ci"),
            filteredIds(items, type = NotificationTypeFilter.OTHER, reason = NotificationReasonFilter.CI),
        )
        assertEquals(
            listOf("n-author"),
            filteredIds(
                items,
                read = NotificationReadFilter.READ,
                type = NotificationTypeFilter.PULL_REQUEST,
                reason = NotificationReasonFilter.AUTHOR,
            ),
        )
        assertEquals(
            listOf("n-comment", "n-security", "n-unknown"),
            filteredIds(items, reason = NotificationReasonFilter.OTHER),
        )
        assertEquals(items.size, filteredIds(items).size)
    }

    private fun filteredIds(
        items: List<GitHubNotification>,
        read: NotificationReadFilter = NotificationReadFilter.ALL,
        type: NotificationTypeFilter = NotificationTypeFilter.ALL,
        reason: NotificationReasonFilter = NotificationReasonFilter.ALL,
    ): List<String> = filterNotifications(items, read, type, reason).map { it.id }

    @Test
    fun matchesNotificationReasonNormalizesCaseAndWhitespace() {
        assertTrue(matchesNotificationReason(NotificationReasonFilter.REVIEW_REQUESTED, " REVIEW_REQUESTED "))
        assertTrue(matchesNotificationReason(NotificationReasonFilter.MENTIONS, "Team_Mention"))
        assertTrue(matchesNotificationReason(NotificationReasonFilter.CI, "CI_ACTIVITY"))
        assertFalse(matchesNotificationReason(NotificationReasonFilter.OTHER, "assign"))
        assertTrue(matchesNotificationReason(NotificationReasonFilter.OTHER, "subscribed"))
    }

    @Test
    fun activeNotificationFilterCountAndSummaryLabelsCoverDefaultsAndCombinations() {
        assertEquals(
            0,
            activeNotificationFilterCount(
                NotificationReadFilter.ALL,
                NotificationTypeFilter.ALL,
                NotificationReasonFilter.ALL,
            ),
        )
        assertEquals(
            1,
            activeNotificationFilterCount(
                NotificationReadFilter.UNREAD,
                NotificationTypeFilter.ALL,
                NotificationReasonFilter.ALL,
            ),
        )
        assertEquals(
            2,
            activeNotificationFilterCount(
                NotificationReadFilter.READ,
                NotificationTypeFilter.ISSUE,
                NotificationReasonFilter.ALL,
            ),
        )
        assertEquals(
            3,
            activeNotificationFilterCount(
                NotificationReadFilter.UNREAD,
                NotificationTypeFilter.PULL_REQUEST,
                NotificationReasonFilter.REVIEW_REQUESTED,
            ),
        )
        assertEquals("1 filtro ativo", notificationActiveFilterSummaryLabel(1))
        assertEquals("2 filtros ativos", notificationActiveFilterSummaryLabel(2))
        assertEquals("3 filtros ativos", notificationActiveFilterSummaryLabel(3))
    }

    @Test
    fun notificationFilteredEmptyPaginationHintFormatsSingularAndPlural() {
        assertEquals(
            "Os filtros consideram apenas a notificação carregada até agora. " +
                "Você pode carregar mais páginas abaixo.",
            notificationFilteredEmptyPaginationHint(1),
        )
        assertEquals(
            "Os filtros consideram apenas as 5 notificações carregadas até agora. " +
                "Você pode carregar mais páginas abaixo.",
            notificationFilteredEmptyPaginationHint(5),
        )
    }

    @Test
    fun allFourTriageEndpointsSendExpectedRequestsAndBodies() {
        TriageTestServer(
            responses =
                mapOf(
                    "PATCH /notifications/threads/thread-1" to 205,
                    "PUT /notifications" to 202,
                    "DELETE /notifications/threads/thread-1" to 204,
                    "PUT /notifications/threads/thread-1/subscription" to 200,
                ),
        ).use { server ->
            val client = GitHubHttpClient(server.baseUri)
            val timestamp = Instant.parse("2026-12-16T10:15:30.456Z")

            assertEquals(MarkNotificationReadResult.Success, markNotificationAsRead(client, "tok", "thread-1"))
            assertEquals(MarkNotificationReadResult.Success, markAllNotificationsAsRead(client, "tok", timestamp))
            assertEquals(MarkNotificationReadResult.Success, markNotificationAsDone(client, "tok", "thread-1"))
            assertEquals(MarkNotificationReadResult.Success, muteNotificationThread(client, "tok", "thread-1"))

            assertEquals(4, server.requests.size)
            assertEquals("PATCH /notifications/threads/thread-1", server.requests[0].line)
            assertEquals("PUT /notifications", server.requests[1].line)
            val bulkPayload = JSONObject(server.requests[1].body)
            assertEquals("2026-12-16T10:15:30Z", bulkPayload.getString("last_read_at"))
            assertTrue(bulkPayload.getBoolean("read"))

            assertEquals("DELETE /notifications/threads/thread-1", server.requests[2].line)

            assertEquals("PUT /notifications/threads/thread-1/subscription", server.requests[3].line)
            val mutePayload = JSONObject(server.requests[3].body)
            assertTrue(mutePayload.getBoolean("ignored"))
        }
    }

    @Test
    fun triageEndpointsPropagateHttpErrorsAndValidateThreadIds() {
        TriageTestServer(
            responses =
                mapOf(
                    "PUT /notifications" to 401,
                    "DELETE /notifications/threads/thread-2" to 500,
                    "PUT /notifications/threads/thread-2/subscription" to 403,
                ),
        ).use { server ->
            val client = GitHubHttpClient(server.baseUri)

            assertEquals(
                MarkNotificationReadResult.Failure(GitHubHttpError.UNAUTHORIZED),
                markAllNotificationsAsRead(client, "tok"),
            )
            assertEquals(
                MarkNotificationReadResult.Failure(GitHubHttpError.SERVER),
                markNotificationAsDone(client, "tok", "thread-2"),
            )
            assertEquals(
                MarkNotificationReadResult.Failure(GitHubHttpError.FORBIDDEN),
                muteNotificationThread(client, "tok", "thread-2"),
            )

            assertThrows(IllegalArgumentException::class.java) {
                markNotificationAsDone(client, "tok", "../bad")
            }
            assertThrows(IllegalArgumentException::class.java) {
                muteNotificationThread(client, "tok", "")
            }
        }
    }

    @Test
    fun invalidateNotificationCachesRemovesListFallbackAndThreadEntries() {
        val store = InMemoryTriageCacheStore()
        store.put("alice", GitHubNotificationPager.FIRST_PAGE_PATH, "[]")
        store.put("alice", "/notifications", "[]")
        store.put("alice", "/notifications/threads/thread-9", "{}")
        store.put("alice", "/user/repos", "[]")

        invalidateNotificationCaches(store, "alice", threadId = "thread-9")

        assertNull(store.get("alice", GitHubNotificationPager.FIRST_PAGE_PATH))
        assertNull(store.get("alice", "/notifications"))
        assertNull(store.get("alice", "/notifications/threads/thread-9"))
        assertNotNull(store.get("alice", "/user/repos"))
    }

    @Test
    fun restoreNotificationAtReinsertsItemAtOriginalIndexWithoutDuplicating() {
        val first = sampleNotification(id = "n-1", unread = true, reason = "assign", type = "Issue")
        val second = sampleNotification(id = "n-2", unread = true, reason = "mention", type = "Issue")
        val third = sampleNotification(id = "n-3", unread = true, reason = "ci_activity", type = "CheckSuite")

        val restored = restoreNotificationAt(listOf(first, third), second, index = 1)
        assertEquals(listOf("n-1", "n-2", "n-3"), restored.map { it.id })

        val noDup = restoreNotificationAt(restored, second, index = 0)
        assertEquals(listOf("n-1", "n-2", "n-3"), noDup.map { it.id })
    }

    @Test
    fun resolveNotificationOriginRouteReturnsDirectRouteOrNullWhenUnavailable() {
        val issue =
            sampleNotification(
                id = "n-issue",
                unread = true,
                reason = "assign",
                type = "Issue",
                url = "https://api.github.com/repos/acme/app/issues/42",
            )
        val pr =
            sampleNotification(
                id = "n-pr",
                unread = true,
                reason = "review_requested",
                type = "PullRequest",
                url = "https://api.github.com/repos/acme/app/pulls/7",
            )
        val release =
            sampleNotification(
                id = "n-rel",
                unread = true,
                reason = "subscribed",
                type = "Release",
                url = "https://api.github.com/repos/acme/app/releases/99",
            )
        val invalidIssue =
            sampleNotification(
                id = "n-invalid",
                unread = true,
                reason = "assign",
                type = "Issue",
                url = "https://evil.example/repos/acme/app/issues/42",
            )

        assertTrue(resolveNotificationOriginRoute(issue, isOffline = false) is AppRoute.IssueDetail)
        assertTrue(resolveNotificationOriginRoute(pr, isOffline = false) is AppRoute.PullRequestDetail)
        assertTrue(resolveNotificationOriginRoute(release, isOffline = false) is AppRoute.RepositoryReleases)
        assertNull(resolveNotificationOriginRoute(invalidIssue, isOffline = false))
    }

    private fun sampleNotification(
        id: String,
        unread: Boolean,
        reason: String,
        type: String?,
        url: String? = "https://api.github.com/repos/acme/app/issues/1",
    ) = GitHubNotification(
        id = id,
        unread = unread,
        reason = reason,
        title = "Title $id",
        subjectType = type,
        repositoryId = 10L,
        repositoryFullName = "acme/app",
        updatedAt = Instant.parse("2026-12-16T10:00:00Z"),
        subjectApiUrl = url,
    )
}

private class InMemoryTriageCacheStore : GitHubCacheStore {
    private val map = mutableMapOf<Pair<String, String>, CachedResponse>()

    override fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse? = map[accountLogin to resourceKey]

    override fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        map[accountLogin to resourceKey] =
            CachedResponse(accountLogin, resourceKey, payload, statusCode, 1_000L, Long.MAX_VALUE, etag)
        return true
    }

    override fun updateTimestamp(
        accountLogin: String,
        resourceKey: String,
        revalidatedAtMillis: Long,
        ttlMillis: Long,
        etag: String?,
    ): Boolean = true

    override fun remove(
        accountLogin: String,
        resourceKey: String,
    ): Boolean = map.remove(accountLogin to resourceKey) != null

    override fun clear(accountLogin: String): Boolean {
        map.keys.removeAll { it.first == accountLogin }
        return true
    }

    override fun clearAll(): Boolean {
        map.clear()
        return true
    }
}

private data class RecordedHttpRequest(
    val line: String,
    val body: String,
)

private class TriageTestServer(
    private val responses: Map<String, Int>,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI.create("http://127.0.0.1:${server.localPort}/")
    val requests = CopyOnWriteArrayList<RecordedHttpRequest>()

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(socket.getInputStream().reader(StandardCharsets.UTF_8))
                        val requestLine = reader.readLine().orEmpty()
                        val key = requestLine.substringBefore(" HTTP/")
                        var contentLength = 0
                        var header = reader.readLine()
                        while (!header.isNullOrEmpty()) {
                            if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                            header = reader.readLine()
                        }
                        val body =
                            if (contentLength > 0) {
                                val buffer = CharArray(contentLength)
                                var read = 0
                                while (read < contentLength) {
                                    val count = reader.read(buffer, read, contentLength - read)
                                    if (count <= 0) break
                                    read += count
                                }
                                String(buffer, 0, read)
                            } else {
                                ""
                            }
                        requests += RecordedHttpRequest(key, body)
                        val status = responses[key] ?: 404
                        val responseBody = if (status == 200) "{}" else ""
                        val bytes = responseBody.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write(
                                "HTTP/1.1 $status Status\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                                    .toByteArray(StandardCharsets.US_ASCII),
                            )
                            if (bytes.isNotEmpty()) write(bytes)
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
