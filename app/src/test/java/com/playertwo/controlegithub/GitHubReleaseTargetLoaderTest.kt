package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class GitHubReleaseTargetLoaderTest {
    @Test
    fun fetchesTargetReleaseConcurrentlyWithPageOneWithoutSequentialScan() =
        ParallelReleaseServer(
            pageOneBody = PAGE_ONE_JSON,
            pageTwoBody = PAGE_TWO_JSON,
            singleReleaseBody = OLD_RELEASE_JSON,
            gatePageOneUntilSingleArrives = true,
        ).use { server ->
            val pager = GitHubReleasePager(GitHubHttpClient(server.baseUri), TOKEN, REPO)

            val resolution =
                runBlocking {
                    loadReleasesPageWithTarget(pager, OLD_RELEASE_ID, Dispatchers.IO)
                }

            assertTrue(
                "Page 1 and single release must execute concurrently",
                server.singleArrivedWhilePageOneBlocked.get() > 0,
            )
            assertEquals(1, server.pageOneRequests.get())
            assertEquals(1, server.singleReleaseRequests.get())
            assertEquals(0, server.pageTwoRequests.get())
            assertEquals(2, server.recordedPaths.size)
            assertEquals(OLD_RELEASE_ID, resolution.selectedRelease?.id)
            assertEquals(OLD_RELEASE_ID, resolution.pinnedRelease?.id)
            assertTrue(resolution.targetConsumed)
            assertNull(resolution.fallbackMessage)
            assertFalse(resolution.sessionExpired)

            val mergedPageOne = mergePinnedRelease(resolution.page.items, resolution.pinnedRelease)
            assertEquals(listOf(OLD_RELEASE_ID, LATEST_RELEASE_ID), mergedPageOne.map(GitHubRelease::id))

            val pageTwo = pager.loadNext() as GitHubPageResult.Loaded
            assertEquals(1, server.pageTwoRequests.get())
            val mergedAfterPageTwo = mergePinnedRelease(pageTwo.items, resolution.pinnedRelease)
            assertEquals(
                listOf(OLD_RELEASE_ID, LATEST_RELEASE_ID, OTHER_OLDER_RELEASE_ID),
                mergedAfterPageTwo.map(GitHubRelease::id),
            )
        }

    @Test
    fun avoidsDuplicatesWhenLinkedReleaseIsAlreadyOnPageOne() =
        ParallelReleaseServer(
            pageOneBody = PAGE_ONE_JSON,
            singleReleaseBody = LATEST_RELEASE_JSON,
        ).use { server ->
            val pager = GitHubReleasePager(GitHubHttpClient(server.baseUri), TOKEN, REPO)

            val resolution =
                runBlocking {
                    loadReleasesPageWithTarget(pager, LATEST_RELEASE_ID, Dispatchers.IO)
                }

            assertEquals(LATEST_RELEASE_ID, resolution.selectedRelease?.id)
            assertNull(resolution.pinnedRelease)
            assertTrue(resolution.targetConsumed)
            assertNull(resolution.fallbackMessage)
            val merged = mergePinnedRelease(resolution.page.items, resolution.pinnedRelease)
            assertEquals(listOf(LATEST_RELEASE_ID), merged.map(GitHubRelease::id))
        }

    @Test
    fun returnsNotFoundFallbackWhileKeepingPageOneAvailable() =
        ParallelReleaseServer(
            pageOneBody = PAGE_ONE_JSON,
            singleReleaseStatus = HTTP_NOT_FOUND,
            singleReleaseBody = "{}",
        ).use { server ->
            val pager = GitHubReleasePager(GitHubHttpClient(server.baseUri), TOKEN, REPO)

            val resolution =
                runBlocking {
                    loadReleasesPageWithTarget(pager, OLD_RELEASE_ID, Dispatchers.IO)
                }

            assertNull(resolution.selectedRelease)
            assertNull(resolution.pinnedRelease)
            assertTrue(resolution.targetConsumed)
            assertFalse(resolution.sessionExpired)
            assertEquals(
                "A release desta notificação não foi encontrada no repositório. " +
                    "Exibindo as releases disponíveis.",
                resolution.fallbackMessage,
            )
            assertEquals(listOf(LATEST_RELEASE_ID), resolution.page.items.map(GitHubRelease::id))
            assertEquals(0, server.pageTwoRequests.get())
        }

    @Test
    fun preservesUnauthorizedAndRateLimitHandling() =
        ParallelReleaseServer(
            pageOneBody = PAGE_ONE_JSON,
            singleReleaseStatus = HTTP_UNAUTHORIZED,
            singleReleaseBody = "{}",
        ).use { unauthorizedServer ->
            val unauthorizedPager = GitHubReleasePager(GitHubHttpClient(unauthorizedServer.baseUri), TOKEN, REPO)
            val unauthorized =
                runBlocking {
                    loadReleasesPageWithTarget(unauthorizedPager, OLD_RELEASE_ID, Dispatchers.IO)
                }
            assertTrue(unauthorized.sessionExpired)
            assertTrue(unauthorized.targetConsumed)
            assertNull(unauthorized.selectedRelease)

            ParallelReleaseServer(
                pageOneBody = PAGE_ONE_JSON,
                singleReleaseStatus = HTTP_TOO_MANY_REQUESTS,
                singleReleaseBody = "{}",
                singleReleaseHeaders = mapOf("X-RateLimit-Remaining" to "0", "Retry-After" to "60"),
            ).use { rateLimitedServer ->
                val rateLimitedPager = GitHubReleasePager(GitHubHttpClient(rateLimitedServer.baseUri), TOKEN, REPO)
                val rateLimited =
                    runBlocking {
                        loadReleasesPageWithTarget(rateLimitedPager, OLD_RELEASE_ID, Dispatchers.IO)
                    }
                assertFalse(rateLimited.sessionExpired)
                assertTrue(rateLimited.targetConsumed)
                assertNotNull(rateLimited.fallbackMessage)
                assertTrue(rateLimited.fallbackMessage!!.contains("Limite de requisições"))
            }
        }

    @Test
    fun normalLoadWithoutTargetCallsOnlyPageOne() =
        ParallelReleaseServer(pageOneBody = PAGE_ONE_JSON).use { server ->
            val pager = GitHubReleasePager(GitHubHttpClient(server.baseUri), TOKEN, REPO)

            val resolution =
                runBlocking {
                    loadReleasesPageWithTarget(pager, targetReleaseId = null, Dispatchers.IO)
                }

            assertEquals(1, server.pageOneRequests.get())
            assertEquals(0, server.singleReleaseRequests.get())
            assertFalse(resolution.targetConsumed)
            assertNull(resolution.selectedRelease)
            assertEquals(listOf(LATEST_RELEASE_ID), resolution.page.items.map(GitHubRelease::id))
        }

    @Test
    fun resolveTargetAgainstLoadedPageReusesLoadedItemsWithoutAdvancingPagination() =
        ParallelReleaseServer(
            pageOneBody = PAGE_ONE_JSON,
            pageTwoBody = PAGE_TWO_JSON,
            singleReleaseBody = OLD_RELEASE_JSON,
        ).use { server ->
            val pager = GitHubReleasePager(GitHubHttpClient(server.baseUri), TOKEN, REPO)
            val pageOne = pager.loadNext()

            val fromLoaded =
                runBlocking {
                    resolveTargetAgainstLoadedPage(pager, pageOne, LATEST_RELEASE_ID, Dispatchers.IO)
                }
            assertEquals(LATEST_RELEASE_ID, fromLoaded.selectedRelease?.id)
            assertEquals(0, server.singleReleaseRequests.get())
            assertEquals(0, server.pageTwoRequests.get())

            val fromDirect =
                runBlocking {
                    resolveTargetAgainstLoadedPage(pager, pageOne, OLD_RELEASE_ID, Dispatchers.IO)
                }
            assertEquals(OLD_RELEASE_ID, fromDirect.selectedRelease?.id)
            assertEquals(OLD_RELEASE_ID, fromDirect.pinnedRelease?.id)
            assertEquals(1, server.singleReleaseRequests.get())
            assertEquals(0, server.pageTwoRequests.get())
        }

    @Test
    fun mergePinnedReleaseDeduplicatesEvenWhenInputContainsTarget() {
        val list = parseGitHubReleases(PAGE_TWO_JSON)
        val pinned = parseGitHubRelease(org.json.JSONObject(OLD_RELEASE_JSON))

        val merged = mergePinnedRelease(list, pinned)
        assertEquals(listOf(OLD_RELEASE_ID, OTHER_OLDER_RELEASE_ID), merged.map(GitHubRelease::id))
        assertEquals(list, mergePinnedRelease(list, null))
    }

    private class ParallelReleaseServer(
        private val pageOneBody: String,
        private val pageTwoBody: String? = null,
        private val singleReleaseBody: String = "{}",
        private val singleReleaseStatus: Int = HTTP_OK,
        private val singleReleaseHeaders: Map<String, String> = emptyMap(),
        private val gatePageOneUntilSingleArrives: Boolean = false,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val executor = Executors.newCachedThreadPool()
        private val pageOneBlockedLatch = CountDownLatch(1)
        private val releasePageOneLatch = CountDownLatch(1)
        val baseUri: URI = URI.create("http://127.0.0.1:${server.address.port}/")
        val recordedPaths = CopyOnWriteArrayList<String>()
        val pageOneRequests = AtomicInteger()
        val pageTwoRequests = AtomicInteger()
        val singleReleaseRequests = AtomicInteger()
        val singleArrivedWhilePageOneBlocked = AtomicInteger()

        init {
            server.executor = executor
            server.createContext("/") { exchange ->
                val rawPath =
                    buildString {
                        append(exchange.requestURI.rawPath)
                        exchange.requestURI.rawQuery?.let { append('?').append(it) }
                    }
                recordedPaths += rawPath
                val (status, body, extraHeaders) = handleRequest(rawPath)
                extraHeaders.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
                exchange.responseHeaders.add("Content-Type", "application/json")
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        private fun handleRequest(rawPath: String): Triple<Int, String, Map<String, String>> =
            when {
                rawPath == "/repos/owner/repo/releases?per_page=30" -> {
                    pageOneRequests.incrementAndGet()
                    if (gatePageOneUntilSingleArrives) {
                        pageOneBlockedLatch.countDown()
                        releasePageOneLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    }
                    val headers =
                        if (pageTwoBody != null) {
                            mapOf("Link" to "<${baseUri}repos/owner/repo/releases?per_page=30&page=2>; rel=\"next\"")
                        } else {
                            emptyMap()
                        }
                    Triple(HTTP_OK, pageOneBody, headers)
                }

                rawPath == "/repos/owner/repo/releases?per_page=30&page=2" -> {
                    pageTwoRequests.incrementAndGet()
                    Triple(HTTP_OK, pageTwoBody ?: "[]", emptyMap())
                }

                rawPath.startsWith("/repos/owner/repo/releases/") -> {
                    singleReleaseRequests.incrementAndGet()
                    if (gatePageOneUntilSingleArrives &&
                        pageOneBlockedLatch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    ) {
                        singleArrivedWhilePageOneBlocked.incrementAndGet()
                        releasePageOneLatch.countDown()
                    }
                    Triple(singleReleaseStatus, singleReleaseBody, singleReleaseHeaders)
                }

                else -> {
                    Triple(HTTP_NOT_FOUND, "{}", emptyMap())
                }
            }

        override fun close() {
            pageOneBlockedLatch.countDown()
            releasePageOneLatch.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private companion object {
        const val TOKEN = "fixture-token"
        const val HTTP_OK = 200
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val TIMEOUT_SECONDS = 5L
        const val LATEST_RELEASE_ID = 100L
        const val OLD_RELEASE_ID = 42L
        const val OTHER_OLDER_RELEASE_ID = 41L
        val REPO = GitHubRepository(1L, "repo", "owner/repo", "owner", false, null, "Kotlin", 0)
        val LATEST_RELEASE_JSON =
            """{"id":$LATEST_RELEASE_ID,"tag_name":"v2.0.0","name":"Versão 2.0","draft":false,""" +
                """"prerelease":false,"published_at":"2026-10-18T10:00:00Z","assets":[]}"""
        val OLD_RELEASE_JSON =
            """{"id":$OLD_RELEASE_ID,"tag_name":"v1.0.0","name":"Versão 1.0","draft":false,""" +
                """"prerelease":false,"published_at":"2026-01-10T10:00:00Z","assets":[]}"""
        val OTHER_OLDER_RELEASE_JSON =
            """{"id":$OTHER_OLDER_RELEASE_ID,"tag_name":"v0.9.0","name":"Versão 0.9","draft":false,""" +
                """"prerelease":false,"published_at":"2025-12-01T10:00:00Z","assets":[]}"""
        val PAGE_ONE_JSON = "[$LATEST_RELEASE_JSON]"
        val PAGE_TWO_JSON = "[$OLD_RELEASE_JSON,$OTHER_OLDER_RELEASE_JSON]"
    }
}
