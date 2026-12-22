package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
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

class PullRequestInsightsTest {
    private val now = Instant.parse("2026-12-17T12:00:00Z")

    @Test fun ageIsFormattedInPortuguese() {
        assertNull(formatPullRequestAge(null, now))
        assertEquals("há 5 min", formatPullRequestAge(now.minusSeconds(5 * 60), now))
        assertEquals("há 3 h", formatPullRequestAge(now.minusSeconds(3 * 3600), now))
        assertEquals("há 1 dia", formatPullRequestAge(now.minusSeconds(24 * 3600), now))
        assertEquals("há 12 dias", formatPullRequestAge(now.minusSeconds(12 * 24 * 3600L), now))
        assertEquals("há 2 meses", formatPullRequestAge(now.minusSeconds(65 * 24 * 3600L), now))
        assertEquals("há 1 ano", formatPullRequestAge(now.minusSeconds(400 * 24 * 3600L), now))
    }

    @Test fun summaryQueryUsesAliasesAndSkipsInvalidNames() {
        val query = buildRepositoryPullSummaryQuery(listOf("acme/app", "bad name/x", "acme/lib"))
        assertEquals(true, query.contains("r0:repository(owner:\"acme\",name:\"app\")"))
        assertEquals(true, query.contains("r1:repository(owner:\"acme\",name:\"lib\")"))
        assertEquals(false, query.contains("bad name"))
    }

    private fun node(
        draft: Boolean,
        mergeable: String,
        rollup: String?,
    ): String {
        val state = rollup?.let { """{"state":"$it"}""" } ?: "null"
        val commit = """{"commit":{"statusCheckRollup":$state}}"""
        return """{"isDraft":$draft,"mergeable":"$mergeable","reviewDecision":null,"commits":{"nodes":[$commit]}}"""
    }

    @Test fun summaryCountsGreenAndNeedsReview() {
        val nodes =
            listOf(
                node(false, "MERGEABLE", "SUCCESS"),
                node(false, "MERGEABLE", "FAILURE"),
                node(true, "MERGEABLE", null),
                node(false, "CONFLICTING", null),
            ).joinToString(",")
        val json = """{"data":{"r0":{"pullRequests":{"totalCount":4,"nodes":[$nodes]}},"r1":null}}"""
        val result = parseRepositoryPullSummaries(json, listOf("acme/App", "acme/gone"))
        val summary = result.getValue("acme/app")
        assertEquals(4, summary.open)
        assertEquals(1, summary.green)
        assertEquals(3, summary.needsReview)
        assertEquals(1, result.size)
    }

    @Test fun ciVerdictPrioritizesFailureThenPending() {
        fun check(
            status: String,
            conclusion: String?,
        ) = GitHubPullRequestCheck(1, "ci", status, conclusion, null, null)
        val success = listOf(check("completed", "success"))
        val failure = listOf(check("completed", "failure"))
        val running = listOf(check("in_progress", null))
        assertEquals(PullRequestCiVerdict.GREEN, resolvePullRequestCiVerdict(success, "success"))
        assertEquals(PullRequestCiVerdict.FAILING, resolvePullRequestCiVerdict(failure, null))
        assertEquals(PullRequestCiVerdict.PENDING, resolvePullRequestCiVerdict(running, null))
        assertEquals(PullRequestCiVerdict.NONE, resolvePullRequestCiVerdict(emptyList(), null))
    }

    @Test fun ciHeaderStateDistinguishesErrorsFromLoadingAndDisablesRetryInFlight() {
        val loaded = PullRequestCiFetchSnapshot(loaded = true, loading = false, error = null)
        val loading = PullRequestCiFetchSnapshot(loaded = false, loading = true, error = null)
        val failed = PullRequestCiFetchSnapshot(loaded = false, loading = false, error = "Falha de rede")
        val checkSuccess = listOf(GitHubPullRequestCheck(1, "ci", "completed", "success", null, null))

        assertEquals(
            PullRequestCiHeaderState.Loading,
            resolvePullRequestCiHeaderState(true, loading, loaded, emptyList(), null),
        )
        assertEquals(
            PullRequestCiHeaderState.Unavailable(retryChecks = true, retryStatuses = false, retryEnabled = true),
            resolvePullRequestCiHeaderState(true, failed, loaded, emptyList(), "success"),
        )
        assertEquals(
            PullRequestCiHeaderState.Unavailable(retryChecks = false, retryStatuses = true, retryEnabled = true),
            resolvePullRequestCiHeaderState(true, loaded, failed, checkSuccess, null),
        )
        assertEquals(
            PullRequestCiHeaderState.Unavailable(retryChecks = true, retryStatuses = true, retryEnabled = true),
            resolvePullRequestCiHeaderState(true, failed, failed, emptyList(), null),
        )
        assertEquals(
            PullRequestCiHeaderState.Unavailable(retryChecks = true, retryStatuses = false, retryEnabled = false),
            resolvePullRequestCiHeaderState(true, failed, loading, emptyList(), null),
        )
        assertEquals(
            PullRequestCiHeaderState.Unavailable(retryChecks = false, retryStatuses = false, retryEnabled = false),
            resolvePullRequestCiHeaderState(
                hasHeadSha = false,
                checksFetch = PullRequestCiFetchSnapshot(false, false, null),
                statusesFetch = PullRequestCiFetchSnapshot(false, false, null),
                checks = emptyList(),
                combinedStatus = null,
            ),
        )
        assertEquals(
            PullRequestCiHeaderState.Resolved(PullRequestCiVerdict.GREEN),
            resolvePullRequestCiHeaderState(true, loaded, loaded, checkSuccess, "success"),
        )
    }

    @Test fun fetchRepositoryPullSummariesReturnsTypedLoadedAndFailedResults() {
        val nodes = node(false, "MERGEABLE", "SUCCESS")
        val successBody = """{"data":{"r0":{"pullRequests":{"totalCount":1,"nodes":[$nodes]}}}}"""
        SingleResponseServer(200, successBody).use { server ->
            val result = fetchRepositoryPullSummaries(GitHubHttpClient(server.baseUri), "token", listOf("acme/app"))
            assertTrue(result is RepositoryPullSummaryResult.Loaded)
            val summaries = (result as RepositoryPullSummaryResult.Loaded).summaries
            assertEquals(RepositoryPullSummary(open = 1, green = 1), summaries["acme/app"])
        }

        SingleResponseServer(500, """{"message":"boom"}""").use { server ->
            val result = fetchRepositoryPullSummaries(GitHubHttpClient(server.baseUri), "token", listOf("acme/app"))
            assertTrue(result is RepositoryPullSummaryResult.Failed)
            assertEquals(GitHubHttpError.SERVER, (result as RepositoryPullSummaryResult.Failed).error)
        }

        SingleResponseServer(200, """{"errors":[{"message":"rate limit"}]}""").use { server ->
            val result = fetchRepositoryPullSummaries(GitHubHttpClient(server.baseUri), "token", listOf("acme/app"))
            assertTrue(result is RepositoryPullSummaryResult.Failed)
            assertEquals(GitHubHttpError.UNEXPECTED, (result as RepositoryPullSummaryResult.Failed).error)
        }

        SingleResponseServer(200, "not-json").use { server ->
            val result = fetchRepositoryPullSummaries(GitHubHttpClient(server.baseUri), "token", listOf("acme/app"))
            assertTrue(result is RepositoryPullSummaryResult.Failed)
            assertEquals(GitHubHttpError.UNEXPECTED, (result as RepositoryPullSummaryResult.Failed).error)
        }
    }

    @Test fun browserUrlIsBuiltOnlyForValidRepositories() {
        assertEquals("https://github.com/acme/app/pull/7", githubPullRequestBrowserUrl("acme/app", 7))
        assertNull(githubPullRequestBrowserUrl("acme/../x", 7))
        assertNull(githubPullRequestBrowserUrl("acme/app", 0))
    }

    private class SingleResponseServer(
        private val statusCode: Int,
        private val body: String,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        val baseUri: URI = URI.create("http://127.0.0.1:${server.localPort}/")

        private val thread =
            Thread {
                try {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        while (reader.readLine()?.isNotEmpty() == true) Unit
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        val statusLine = if (statusCode == 200) "HTTP/1.1 200 OK" else "HTTP/1.1 $statusCode Error"
                        val response =
                            "$statusLine\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${bytes.size}\r\n" +
                                "Connection: close\r\n\r\n"
                        socket.getOutputStream().apply {
                            write(response.toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
                            flush()
                        }
                    }
                } catch (_: Exception) {
                }
            }.apply {
                isDaemon = true
                start()
            }

        override fun close() {
            server.close()
            thread.join(1_000)
        }
    }
}
