package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class GitHubRepositoryDetailConcurrencyTest {
    @Test
    fun detailLoaderRunsEmptyProbeAndReadmeConcurrently() =
        runBlocking {
            val rttMs = 100L
            val maxAllowedMs = (rttMs * 2.5).toLong()
            LatencyServer(delayMs = rttMs).use { server ->
                val loader = GitHubRepositoryDetailLoader(server.client(), "token-123")
                server.warmup()
                val repo =
                    GitHubRepository(
                        id = 2L,
                        name = "empty",
                        fullName = "acme/empty",
                        owner = "acme",
                        isPrivate = false,
                        description = null,
                        language = null,
                        stars = 0,
                        sizeKb = 0L,
                    )

                val startNanos = System.nanoTime()
                val result = loader.load(repo) as GitHubRepositoryDetailResult.Loaded
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

                assertTrue(result.detail.confirmedEmpty)
                assertEquals(GitHubReadmeResult.Missing, result.readme)
                assertTrue(
                    "Expected >= 2 concurrent in-flight requests, got ${server.maxInFlight.get()}",
                    server.maxInFlight.get() >= 2,
                )
                assertTrue(
                    "Expected empty-candidate detail load < $maxAllowedMs ms, got $elapsedMs ms",
                    elapsedMs < maxAllowedMs,
                )
            }
        }

    @Test
    fun combinedDetailAndSocialFlowForStandardRepoCompletesWithinTwoRoundTrips() =
        runBlocking {
            val rttMs = 100L
            val maxAllowedMs = (rttMs * 2.5).toLong()
            LatencyServer(delayMs = rttMs).use { server ->
                val client = server.client()
                val loader = GitHubRepositoryDetailLoader(client, "token-123")
                val socialClient = GitHubRepositorySocialClient(client, "token-123")
                server.warmup()

                val standardRepo =
                    GitHubRepository(
                        id = 1L,
                        name = "mobile",
                        fullName = "acme/mobile",
                        owner = "acme",
                        isPrivate = false,
                        description = "Standard repo",
                        language = "Kotlin",
                        stars = 42,
                        sizeKb = 128L,
                    )
                val startNanos = System.nanoTime()
                val socialDeferred =
                    async { socialClient.loadState(standardRepo.owner, standardRepo.name) }
                val detail = loader.load(standardRepo) as GitHubRepositoryDetailResult.Loaded
                val social = socialDeferred.await() as GitHubRepositorySocialResult.Loaded
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

                assertEquals("acme/mobile", detail.detail.fullName)
                assertEquals(GitHubReadmeResult.Found("# Hello"), detail.readme)
                assertEquals(
                    GitHubRepositorySocialState(starred = true, watching = true),
                    social.state,
                )
                assertTrue(
                    "Expected >= 2 concurrent requests for standard repo, got ${server.maxInFlight.get()}",
                    server.maxInFlight.get() >= 2,
                )
                assertTrue(
                    "Expected standard 4-call load < $maxAllowedMs ms, got $elapsedMs ms",
                    elapsedMs < maxAllowedMs,
                )
            }
        }

    @Test
    fun combinedDetailAndSocialFlowForEmptyCandidateCompletesWithinTwoRoundTrips() =
        runBlocking {
            val rttMs = 100L
            val maxAllowedMs = (rttMs * 2.5).toLong()
            LatencyServer(delayMs = rttMs).use { server ->
                val client = server.client()
                val loader = GitHubRepositoryDetailLoader(client, "token-123")
                val socialClient = GitHubRepositorySocialClient(client, "token-123")
                server.warmup()

                val emptyRepo =
                    GitHubRepository(
                        id = 2L,
                        name = "empty",
                        fullName = "acme/empty",
                        owner = "acme",
                        isPrivate = false,
                        description = null,
                        language = null,
                        stars = 0,
                        sizeKb = 0L,
                    )
                val startNanos = System.nanoTime()
                val socialDeferred =
                    async { socialClient.loadState(emptyRepo.owner, emptyRepo.name) }
                val detail = loader.load(emptyRepo) as GitHubRepositoryDetailResult.Loaded
                val social = socialDeferred.await() as GitHubRepositorySocialResult.Loaded
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

                assertTrue(detail.detail.confirmedEmpty)
                assertEquals(GitHubReadmeResult.Missing, detail.readme)
                assertEquals(
                    GitHubRepositorySocialState(starred = false, watching = false),
                    social.state,
                )
                assertTrue(
                    "Expected >= 2 concurrent requests for empty repo, got ${server.maxInFlight.get()}",
                    server.maxInFlight.get() >= 2,
                )
                assertTrue(
                    "Expected empty-candidate 5-call load < $maxAllowedMs ms, got $elapsedMs ms",
                    elapsedMs < maxAllowedMs,
                )
            }
        }

    private class LatencyServer(
        private val delayMs: Long,
    ) : AutoCloseable {
        val requests = CopyOnWriteArrayList<String>()
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        private val executor = Executors.newCachedThreadPool()

        private val encodedReadme =
            Base64.getEncoder().encodeToString("# Hello".toByteArray(StandardCharsets.UTF_8))

        private val server =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                executor = this@LatencyServer.executor
                createContext("/") { exchange ->
                    val path = exchange.requestURI.rawPath
                    if (path == "/warmup") {
                        exchange.responseHeaders.add("Connection", "close")
                        exchange.sendResponseHeaders(204, -1)
                        exchange.close()
                        return@createContext
                    }
                    val current = inFlight.incrementAndGet()
                    maxInFlight.accumulateAndGet(current, Math::max)
                    try {
                        val query =
                            exchange.requestURI.rawQuery
                                ?.let { "?$it" }
                                .orEmpty()
                        val fullPath = "$path$query"
                        requests.add("${exchange.requestMethod} $fullPath")
                        Thread.sleep(delayMs)

                        val (status, body) = responseFor(fullPath)
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        exchange.responseHeaders.add("Connection", "close")
                        if (status == 204) {
                            exchange.sendResponseHeaders(204, -1)
                        } else {
                            exchange.responseHeaders.add("Content-Type", "application/json")
                            exchange.sendResponseHeaders(status, bytes.size.toLong())
                            exchange.responseBody.use { it.write(bytes) }
                        }
                        exchange.close()
                    } finally {
                        inFlight.decrementAndGet()
                    }
                }
                start()
            }

        fun client() = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))

        suspend fun warmup() {
            withContext(Dispatchers.IO) {
                client().get("/warmup", "token-123").execute()
            }
            resetMetrics()
        }

        fun resetMetrics() {
            requests.clear()
            maxInFlight.set(0)
        }

        private fun responseFor(fullPath: String): Pair<Int, String> =
            when {
                fullPath == "/repos/acme/mobile" -> {
                    200 to
                        (
                            """{"id":1,"name":"mobile","full_name":"acme/mobile",""" +
                                """"owner":{"login":"acme"},"private":false,""" +
                                """"default_branch":"main","size":128}"""
                        )
                }

                fullPath == "/repos/acme/mobile/readme?ref=main" -> {
                    200 to """{"encoding":"base64","content":"$encodedReadme"}"""
                }

                fullPath == "/user/starred/acme/mobile" -> {
                    204 to ""
                }

                fullPath == "/repos/acme/mobile/subscription" -> {
                    200 to """{"subscribed":true,"ignored":false}"""
                }

                fullPath == "/repos/acme/empty" -> {
                    200 to
                        (
                            """{"id":2,"name":"empty","full_name":"acme/empty",""" +
                                """"owner":{"login":"acme"},"private":false,"size":0}"""
                        )
                }

                fullPath == "/repos/acme/empty/commits?per_page=1" -> {
                    409 to """{"message":"Git Repository is empty."}"""
                }

                fullPath == "/repos/acme/empty/readme" -> {
                    404 to """{"message":"Not Found"}"""
                }

                fullPath == "/user/starred/acme/empty" -> {
                    404 to "{}"
                }

                fullPath == "/repos/acme/empty/subscription" -> {
                    404 to "{}"
                }

                else -> {
                    404 to "{}"
                }
            }

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
