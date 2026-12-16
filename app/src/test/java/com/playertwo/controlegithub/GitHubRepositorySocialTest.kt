package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class GitHubRepositorySocialTest {
    @Test
    fun loadStateReturnsFalseWhenStarAndSubscriptionReturn404() =
        runBlocking {
            SocialServer(
                starStatus = 404,
                subscriptionStatus = 404,
            ).use { server ->
                val social = GitHubRepositorySocialClient(server.client(), "token-123")
                val result = social.loadState("acme", "Mobile")

                assertEquals(
                    GitHubRepositorySocialResult.Loaded(
                        GitHubRepositorySocialState(starred = false, watching = false),
                    ),
                    result,
                )
                assertEquals(
                    setOf("GET /user/starred/acme/Mobile", "GET /repos/acme/Mobile/subscription"),
                    server.requests.toSet(),
                )
            }
        }

    @Test
    fun loadStateReturnsTrueWhenStarReturns204AndSubscriptionIsSubscribed() =
        runBlocking {
            SocialServer(
                starStatus = 204,
                subscriptionStatus = 200,
                subscriptionBody = """{"subscribed":true,"ignored":false}""",
            ).use { server ->
                val social = GitHubRepositorySocialClient(server.client(), "token-123")
                val result = social.loadState("acme", "Mobile")

                assertEquals(
                    GitHubRepositorySocialResult.Loaded(
                        GitHubRepositorySocialState(starred = true, watching = true),
                    ),
                    result,
                )
            }
        }

    @Test
    fun loadStateRunsStarAndSubscriptionRequestsConcurrently() =
        runBlocking {
            val latencyMs = 100L
            SocialServer(
                starStatus = 204,
                subscriptionStatus = 200,
                subscriptionBody = """{"subscribed":true,"ignored":false}""",
                responseDelayMs = latencyMs,
            ).use { server ->
                val social = GitHubRepositorySocialClient(server.client(), "token-123")
                val startNanos = System.nanoTime()
                val result = social.loadState("acme", "Mobile")
                val elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L

                assertEquals(
                    GitHubRepositorySocialResult.Loaded(
                        GitHubRepositorySocialState(starred = true, watching = true),
                    ),
                    result,
                )
                assertTrue(
                    "Expected >= 2 concurrent in-flight requests, got ${server.maxInFlight.get()}",
                    server.maxInFlight.get() >= 2,
                )
                assertTrue(
                    "Expected concurrent social load < 180 ms, got $elapsedMs ms",
                    elapsedMs < 180L,
                )
            }
        }

    @Test
    fun setStarredAndSetWatchingSendPutAndDeleteRequests() =
        SocialServer().use { server ->
            val social = GitHubRepositorySocialClient(server.client(), "token-123")

            val starOn = social.setStarred("acme", "Mobile", targetStarred = true, currentWatching = false)
            assertEquals(
                GitHubRepositorySocialResult.Loaded(GitHubRepositorySocialState(starred = true, watching = false)),
                starOn,
            )
            assertTrue(server.requests.contains("PUT /user/starred/acme/Mobile"))

            val watchOn = social.setWatching("acme", "Mobile", targetWatching = true, currentStarred = true)
            assertEquals(
                GitHubRepositorySocialResult.Loaded(GitHubRepositorySocialState(starred = true, watching = true)),
                watchOn,
            )
            assertTrue(server.requests.contains("PUT /repos/acme/Mobile/subscription"))
            assertEquals("""{"subscribed":true}""", server.lastBody)

            val starOff = social.setStarred("acme", "Mobile", targetStarred = false, currentWatching = true)
            assertEquals(
                GitHubRepositorySocialResult.Loaded(GitHubRepositorySocialState(starred = false, watching = true)),
                starOff,
            )
            assertTrue(server.requests.contains("DELETE /user/starred/acme/Mobile"))

            val watchOff = social.setWatching("acme", "Mobile", targetWatching = false, currentStarred = false)
            assertEquals(
                GitHubRepositorySocialResult.Loaded(GitHubRepositorySocialState(starred = false, watching = false)),
                watchOff,
            )
            assertTrue(server.requests.contains("DELETE /repos/acme/Mobile/subscription"))
        }

    @Test
    fun returnsFailureOnHttpErrorsOrInvalidPathSegments() =
        runBlocking {
            SocialServer(
                starPutStatus = 403,
            ).use { server ->
                val social = GitHubRepositorySocialClient(server.client(), "token-123")

                val forbidden = social.setStarred("acme", "Mobile", targetStarred = true, currentWatching = false)
                assertTrue(forbidden is GitHubRepositorySocialResult.Failed)
                assertEquals(GitHubHttpError.FORBIDDEN, (forbidden as GitHubRepositorySocialResult.Failed).error)

                val invalidOwner = social.loadState("../evil", "Mobile")
                assertTrue(invalidOwner is GitHubRepositorySocialResult.Failed)
                assertFalse(server.requests.any { it.contains("evil") })
            }
        }

    private class SocialServer(
        private val starStatus: Int = 404,
        private val subscriptionStatus: Int = 404,
        private val subscriptionBody: String = """{"subscribed":false}""",
        private val starPutStatus: Int = 204,
        private val responseDelayMs: Long = 0L,
    ) : AutoCloseable {
        val requests = CopyOnWriteArrayList<String>()
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        private val executor = Executors.newCachedThreadPool()

        @Volatile var lastBody: String = ""

        private val server =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                executor = this@SocialServer.executor
                createContext("/") { exchange ->
                    val current = inFlight.incrementAndGet()
                    maxInFlight.accumulateAndGet(current, Math::max)
                    try {
                        val method = exchange.requestMethod
                        val path = exchange.requestURI.rawPath
                        requests.add("$method $path")
                        lastBody = exchange.requestBody.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                        if (responseDelayMs > 0L) {
                            Thread.sleep(responseDelayMs)
                        }

                        val (status, body) =
                            when ("$method $path") {
                                "GET /user/starred/acme/Mobile" -> starStatus to ""
                                "PUT /user/starred/acme/Mobile" -> starPutStatus to ""
                                "DELETE /user/starred/acme/Mobile" -> 204 to ""
                                "GET /repos/acme/Mobile/subscription" -> subscriptionStatus to subscriptionBody
                                "PUT /repos/acme/Mobile/subscription" -> 200 to """{"subscribed":true}"""
                                "DELETE /repos/acme/Mobile/subscription" -> 204 to ""
                                else -> 404 to "{}"
                            }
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

        override fun close() {
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
