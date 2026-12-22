package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PullRequestInsightsTest {
    private val now = Instant.parse("2026-12-17T12:00:00Z")

    private fun repository(
        id: Long,
        fullName: String,
        archived: Boolean = false,
        openIssues: Int? = 1,
        confirmedEmpty: Boolean = false,
    ) = GitHubRepository(
        id = id,
        name = fullName.substringAfter('/'),
        fullName = fullName,
        owner = fullName.substringBefore('/'),
        isPrivate = false,
        description = null,
        language = null,
        stars = 0,
        archived = archived,
        openIssues = openIssues,
        confirmedEmpty = confirmedEmpty,
    )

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

    @Test fun loadSummariesPreFiltersInactiveReposAndQueriesNullOpenIssues() =
        runBlocking {
            val queried = Collections.synchronizedList(mutableListOf<String>())
            val repositories =
                listOf(
                    repository(id = 1L, fullName = "acme/zero", openIssues = 0),
                    repository(id = 2L, fullName = "acme/archived", archived = true, openIssues = 4),
                    repository(id = 3L, fullName = "acme/empty", openIssues = 2, confirmedEmpty = true),
                    repository(id = 4L, fullName = "acme/unknown", openIssues = null),
                    repository(id = 5L, fullName = "acme/active", openIssues = 3),
                    repository(id = 6L, fullName = "acme/cached", openIssues = 7),
                )
            val existing = mapOf("acme/cached" to RepositoryPullSummary(open = 2, green = 1))

            val results =
                loadRepositoryPullSummaries(
                    repositories = repositories,
                    existingSummaries = existing,
                ) { batch ->
                    queried.addAll(batch)
                    RepositoryPullSummaryResult.Loaded(
                        batch.associate { name -> name.lowercase() to RepositoryPullSummary(open = 1, green = 1) },
                    )
                }

            assertNull(results.firstError)
            assertEquals(listOf("acme/unknown", "acme/active"), queried)
            assertEquals(RepositoryPullSummary(open = 0, green = 0), results.summaries["acme/zero"])
            assertEquals(RepositoryPullSummary(open = 0, green = 0), results.summaries["acme/archived"])
            assertEquals(RepositoryPullSummary(open = 0, green = 0), results.summaries["acme/empty"])
            assertEquals(RepositoryPullSummary(open = 1, green = 1), results.summaries["acme/unknown"])
            assertEquals(RepositoryPullSummary(open = 1, green = 1), results.summaries["acme/active"])
            assertEquals(RepositoryPullSummary(open = 2, green = 1), results.summaries["acme/cached"])
        }

    @Test fun loadSummariesCapsConcurrencyAtFourPermitsAndIsolatesPartialFailures() =
        runBlocking {
            val repositories =
                (1L..12L).map { id ->
                    repository(id = id, fullName = "acme/repo-$id", openIssues = 1)
                }
            val fullConcurrencyReached = CountDownLatch(PULL_SUMMARY_BATCH_CONCURRENCY)
            val inFlight = AtomicInteger(0)
            val maxInFlight = AtomicInteger(0)

            val results =
                withContext(Dispatchers.IO) {
                    loadRepositoryPullSummaries(
                        repositories = repositories,
                        batchSize = 2,
                    ) { batch ->
                        val current = inFlight.incrementAndGet()
                        maxInFlight.accumulateAndGet(current, Math::max)
                        try {
                            fullConcurrencyReached.countDown()
                            assertTrue(
                                "Expected $PULL_SUMMARY_BATCH_CONCURRENCY concurrent batches",
                                fullConcurrencyReached.await(2, TimeUnit.SECONDS),
                            )
                            Thread.sleep(30L)
                            when (batch.first()) {
                                "acme/repo-3" -> {
                                    RepositoryPullSummaryResult.Failed(GitHubHttpError.SERVER)
                                }

                                "acme/repo-5" -> {
                                    error("partial batch failure")
                                }

                                else -> {
                                    val summary = RepositoryPullSummary(open = 2, green = 1)
                                    RepositoryPullSummaryResult.Loaded(batch.associate { it.lowercase() to summary })
                                }
                            }
                        } finally {
                            inFlight.decrementAndGet()
                        }
                    }
                }

            assertEquals(PULL_SUMMARY_BATCH_CONCURRENCY, maxInFlight.get())
            assertEquals(GitHubHttpError.SERVER, results.firstError)
            assertEquals(8, results.summaries.size)
            assertEquals(RepositoryPullSummary(open = 2, green = 1), results.summaries["acme/repo-1"])
            assertNull(results.summaries["acme/repo-3"])
            assertNull(results.summaries["acme/repo-5"])
            assertEquals(RepositoryPullSummary(open = 2, green = 1), results.summaries["acme/repo-12"])
        }

    @Test fun loadSummariesPropagatesCancellationAndSkipsPendingBatches() =
        runBlocking {
            val repositories =
                listOf(
                    repository(id = 1L, fullName = "acme/zero", openIssues = 0),
                    repository(id = 2L, fullName = "acme/active", openIssues = 1),
                )
            var called = false
            val skippedWhenCancelled =
                loadRepositoryPullSummaries(
                    repositories = repositories,
                    isCancelled = { true },
                ) {
                    called = true
                    RepositoryPullSummaryResult.Loaded(emptyMap())
                }
            assertFalse(called)
            assertNull(skippedWhenCancelled.firstError)
            assertEquals(RepositoryPullSummary(open = 0, green = 0), skippedWhenCancelled.summaries["acme/zero"])
            assertNull(skippedWhenCancelled.summaries["acme/active"])

            try {
                withContext(Dispatchers.IO) {
                    loadRepositoryPullSummaries(
                        repositories = listOf(repository(id = 3L, fullName = "acme/cancel", openIssues = 1)),
                    ) {
                        throw CancellationException("screen closed")
                    }
                }
                fail("Expected CancellationException to propagate")
            } catch (cancelled: CancellationException) {
                assertEquals("screen closed", cancelled.message)
            }
        }

    @Test fun cancellingHttpCallAbortsInFlightPullSummaryRequest() =
        HeldGraphQlServer().use { server ->
            val client =
                GitHubHttpClient(
                    URI.create("http://127.0.0.1:${server.port}/"),
                    connectTimeoutMillis = 1_000,
                    readTimeoutMillis = 10_000,
                )
            val activeCall = AtomicReference<GitHubHttpCall>()
            val result = AtomicReference<RepositoryPullSummaryResult?>()
            val worker =
                Thread {
                    result.set(
                        fetchRepositoryPullSummaries(
                            client = client,
                            accessToken = "fixture-token",
                            repositories = listOf("acme/app"),
                            onCallCreated = { activeCall.set(it) },
                        ),
                    )
                }
            worker.start()

            assertTrue(server.requestReceived.await(2, TimeUnit.SECONDS))
            activeCall.get().cancel()
            worker.join(2_000)

            assertFalse("cancelling the pull summary call should stop its HTTP worker", worker.isAlive)
            assertTrue(result.get() is RepositoryPullSummaryResult.Failed)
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

    private class HeldGraphQlServer : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requestReceived = CountDownLatch(1)
        val releaseResponse = CountDownLatch(1)
        val port: Int get() = server.address.port
        private val executor = Executors.newCachedThreadPool()

        init {
            server.executor = executor
            server.createContext("/graphql") { exchange ->
                requestReceived.countDown()
                releaseResponse.await(5, TimeUnit.SECONDS)
                val body = """{"data":{"r0":{"pullRequests":{"totalCount":1,"nodes":[]}}}}"""
                val bytes = body.toByteArray(Charsets.UTF_8)
                runCatching {
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
            }
            server.start()
        }

        override fun close() {
            releaseResponse.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
