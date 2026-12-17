package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ParallelDetailPagersTest {
    private val dispatchers = PagedListDispatchers(io = Dispatchers.IO, state = Dispatchers.Unconfined)

    @Test
    fun pullRequestIndependentPagersCompleteBeforeDetailResolvesAndRefreshReloadsBoth() =
        ConcurrentDetailServer().use { server ->
            val client = GitHubHttpClient(server.baseUri)
            runBlocking {
                val firstHold = server.holdNextPrDetail()
                val loader = GitHubPullRequestLoader(client, TOKEN)
                val commentsState = prCommentsState(client)
                val reviewsState = prReviewsState(client)
                val filesState = prFilesState(client)

                val detailDeferred = async(Dispatchers.IO) { loader.load(samplePr) }
                awaitAll(
                    async { commentsState.loadNext() },
                    async { reviewsState.loadNext() },
                    async { filesState.loadNext() },
                )

                assertTrue(server.prDetailArrived.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                assertTrue(commentsState.loaded && commentsState.items.size == 1)
                assertTrue(reviewsState.loaded && reviewsState.items.size == 1)
                assertTrue(filesState.loaded && filesState.items.size == 1)
                assertEquals(0, server.checkRequests.get())
                assertEquals(0, server.statusRequests.get())

                firstHold.countDown()
                val detail = detailDeferred.await() as GitHubPullRequestDetailResult.Loaded
                val headSha = detail.detail.headSha!!

                awaitAll(
                    async { prChecksState(client, headSha).loadNext() },
                    async { prStatusesState(client, headSha).loadNext() },
                )
                assertEquals(1, server.checkRequests.get())
                assertEquals(1, server.statusRequests.get())

                val secondHold = server.holdNextPrDetail()
                commentsState.reset(GitHubPullRequestCommentPager(client, TOKEN, samplePr))
                reviewsState.reset(GitHubPullRequestReviewPager(client, TOKEN, samplePr))
                filesState.reset(GitHubPullRequestFilesPager(client, TOKEN, samplePr))

                val refreshedDetail = async(Dispatchers.IO) { GitHubPullRequestLoader(client, TOKEN).load(samplePr) }
                awaitAll(
                    async { commentsState.loadNext() },
                    async { reviewsState.loadNext() },
                    async { filesState.loadNext() },
                )
                assertEquals(2, server.commentRequests.get())
                assertEquals(2, server.reviewRequests.get())
                assertEquals(2, server.fileRequests.get())

                secondHold.countDown()
                assertTrue(refreshedDetail.await() is GitHubPullRequestDetailResult.Loaded)
                assertEquals(2, server.prDetailRequests.get())
            }
        }

    @Test
    fun issueCommentsCompleteBeforeDetailResolvesAndReloadTogetherOnRefresh() =
        ConcurrentDetailServer().use { server ->
            val client = GitHubHttpClient(server.baseUri)
            runBlocking {
                val firstHold = server.holdNextIssueDetail()
                val loader = GitHubIssueDetailLoader(client, TOKEN)
                val commentsState = issueCommentsState(client)

                val detailDeferred = async(Dispatchers.IO) { loader.load(sampleIssue) }
                commentsState.loadNext()

                assertTrue(server.issueDetailArrived.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                assertTrue(commentsState.loaded && commentsState.items.size == 1)
                assertEquals(1, server.commentRequests.get())

                firstHold.countDown()
                assertTrue(detailDeferred.await() is GitHubIssueDetailResult.Loaded)

                val secondHold = server.holdNextIssueDetail()
                commentsState.reset(GitHubIssueCommentPager(client, TOKEN, sampleIssue))

                val refreshedDetail = async(Dispatchers.IO) { GitHubIssueDetailLoader(client, TOKEN).load(sampleIssue) }
                commentsState.loadNext()
                assertEquals(2, server.commentRequests.get())

                secondHold.countDown()
                assertTrue(refreshedDetail.await() is GitHubIssueDetailResult.Loaded)
                assertEquals(2, server.issueDetailRequests.get())
            }
        }

    @Test
    fun parallelPagerErrorsSettleCleanlyWhenPrimaryDetailReturnsNotFound() =
        ConcurrentDetailServer(statusCode = HTTP_NOT_FOUND).use { server ->
            val client = GitHubHttpClient(server.baseUri)
            runBlocking {
                val prLoader = GitHubPullRequestLoader(client, TOKEN)
                val commentsState = prCommentsState(client)
                val reviewsState = prReviewsState(client)
                val filesState = prFilesState(client)

                val detailDeferred = async(Dispatchers.IO) { prLoader.load(samplePr) }
                awaitAll(
                    async { commentsState.loadNext() },
                    async { reviewsState.loadNext() },
                    async { filesState.loadNext() },
                )

                assertTrue(detailDeferred.await() is GitHubPullRequestDetailResult.Unavailable)
                assertNotNull(commentsState.errorMessage)
                assertNotNull(reviewsState.errorMessage)
                assertNotNull(filesState.errorMessage)
            }
        }

    private fun prCommentsState(client: GitHubHttpClient) =
        PagedListState<GitHubPullRequestCommentPager, GitHubPullRequestComment>(
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestCommentPager::cancel,
            dispatchers = dispatchers,
        ).also { it.attachPager(GitHubPullRequestCommentPager(client, TOKEN, samplePr)) }

    private fun prReviewsState(client: GitHubHttpClient) =
        PagedListState<GitHubPullRequestReviewPager, GitHubPullRequestReview>(
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestReviewPager::cancel,
            dispatchers = dispatchers,
        ).also { it.attachPager(GitHubPullRequestReviewPager(client, TOKEN, samplePr)) }

    private fun prFilesState(client: GitHubHttpClient) =
        PagedListState<GitHubPullRequestFilesPager, GitHubPullRequestFile>(
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestFilesPager::cancel,
            dispatchers = dispatchers,
        ).also { it.attachPager(GitHubPullRequestFilesPager(client, TOKEN, samplePr)) }

    private fun prChecksState(
        client: GitHubHttpClient,
        headSha: String,
    ) = PagedListState<GitHubPullRequestCheckPager, GitHubPullRequestCheck>(
        loadPage = { it.loadNext().toPagedFetchResult() },
        cancelPager = GitHubPullRequestCheckPager::cancel,
        dispatchers = dispatchers,
    ).also { it.attachPager(GitHubPullRequestCheckPager(client, TOKEN, samplePr, headSha)) }

    private fun prStatusesState(
        client: GitHubHttpClient,
        headSha: String,
    ) = PagedListState<GitHubCommitStatusPager, GitHubCommitStatus>(
        loadPage = { it.loadNext().toPagedFetchResult() },
        cancelPager = GitHubCommitStatusPager::cancel,
        dispatchers = dispatchers,
    ).also { it.attachPager(GitHubCommitStatusPager(client, TOKEN, samplePr, headSha)) }

    private fun issueCommentsState(client: GitHubHttpClient) =
        PagedListState<GitHubIssueCommentPager, GitHubIssueComment>(
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubIssueCommentPager::cancel,
            dispatchers = dispatchers,
        ).also { it.attachPager(GitHubIssueCommentPager(client, TOKEN, sampleIssue)) }

    private class ConcurrentDetailServer(
        private val statusCode: Int = HTTP_OK,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val executor = Executors.newCachedThreadPool()
        val baseUri: URI = URI.create("http://127.0.0.1:${server.address.port}/")
        val prDetailRequests = AtomicInteger()
        val issueDetailRequests = AtomicInteger()
        val commentRequests = AtomicInteger()
        val reviewRequests = AtomicInteger()
        val fileRequests = AtomicInteger()
        val checkRequests = AtomicInteger()
        val statusRequests = AtomicInteger()
        val prDetailArrived = CountDownLatch(1)
        val issueDetailArrived = CountDownLatch(1)
        private val prDetailGate = AtomicReference<CountDownLatch?>(null)
        private val issueDetailGate = AtomicReference<CountDownLatch?>(null)

        fun holdNextPrDetail(): CountDownLatch =
            CountDownLatch(1).also { latch ->
                prDetailGate.set(latch)
            }

        fun holdNextIssueDetail(): CountDownLatch =
            CountDownLatch(1).also { latch ->
                issueDetailGate.set(latch)
            }

        init {
            server.executor = executor
            server.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                recordAndGate(path)
                val body = if (statusCode != HTTP_OK) "{}" else responseBody(path)
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(statusCode, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        private fun recordAndGate(path: String) {
            when (path) {
                "/repos/owner/project/pulls/27" -> {
                    prDetailRequests.incrementAndGet()
                    prDetailArrived.countDown()
                    prDetailGate.getAndSet(null)?.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                }

                "/repos/owner/project/issues/18" -> {
                    issueDetailRequests.incrementAndGet()
                    issueDetailArrived.countDown()
                    issueDetailGate.getAndSet(null)?.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                }

                "/repos/owner/project/issues/27/comments",
                "/repos/owner/project/issues/18/comments",
                -> {
                    commentRequests.incrementAndGet()
                }

                "/repos/owner/project/pulls/27/reviews" -> {
                    reviewRequests.incrementAndGet()
                }

                "/repos/owner/project/pulls/27/files" -> {
                    fileRequests.incrementAndGet()
                }

                "/repos/owner/project/commits/$HEAD_SHA/check-runs" -> {
                    checkRequests.incrementAndGet()
                }

                "/repos/owner/project/commits/$HEAD_SHA/status" -> {
                    statusRequests.incrementAndGet()
                }
            }
        }

        private fun responseBody(path: String): String =
            when (path) {
                "/repos/owner/project/pulls/27" -> PR_DETAIL_JSON

                "/repos/owner/project/issues/18" -> ISSUE_DETAIL_JSON

                "/repos/owner/project/issues/27/comments",
                "/repos/owner/project/issues/18/comments",
                -> COMMENTS_JSON

                "/repos/owner/project/pulls/27/reviews" -> REVIEWS_JSON

                "/repos/owner/project/pulls/27/files" -> FILES_JSON

                "/repos/owner/project/commits/$HEAD_SHA/check-runs" -> CHECKS_JSON

                "/repos/owner/project/commits/$HEAD_SHA/status" -> STATUS_JSON

                else -> "{}"
            }

        override fun close() {
            prDetailGate.getAndSet(null)?.countDown()
            issueDetailGate.getAndSet(null)?.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }

    private companion object {
        const val TOKEN = "fixture-token"
        const val HTTP_OK = 200
        const val HTTP_NOT_FOUND = 404
        const val TIMEOUT_SECONDS = 5L
        val HEAD_SHA = "a".repeat(40)
        val PR_DETAIL_JSON =
            """
            {
              "number": 27,
              "title": "Fixture PR",
              "state": "open",
              "merged_at": null,
              "body": "PR body",
              "user": { "login": "author" },
              "labels": [],
              "head": { "ref": "feature", "sha": "$HEAD_SHA", "repo": { "full_name": "owner/project" } },
              "base": { "ref": "main", "repo": { "full_name": "owner/project" } }
            }
            """.trimIndent()
        val ISSUE_DETAIL_JSON =
            """
            {
              "number": 18,
              "title": "Fixture issue",
              "state": "open",
              "html_url": "https://github.com/owner/project/issues/18",
              "body": "Issue body",
              "user": { "login": "author" },
              "labels": []
            }
            """.trimIndent()
        val COMMENTS_JSON =
            """
            [
              {
                "id": 1,
                "body": "Comment",
                "created_at": "2026-10-01T09:00:00Z",
                "user": { "login": "commenter" }
              }
            ]
            """.trimIndent()
        val REVIEWS_JSON =
            """
            [
              {
                "id": 2,
                "state": "APPROVED",
                "submitted_at": "2026-10-01T10:00:00Z",
                "user": { "login": "reviewer" }
              }
            ]
            """.trimIndent()
        val FILES_JSON =
            """
            [
              {
                "filename": "src/Foo.kt",
                "status": "modified",
                "additions": 1,
                "deletions": 1,
                "changes": 2,
                "patch": "@@ -1 +1 @@\n-old\n+new"
              }
            ]
            """.trimIndent()
        val CHECKS_JSON =
            """
            {
              "total_count": 1,
              "check_runs": [
                {
                  "id": 1,
                  "name": "build",
                  "status": "completed",
                  "conclusion": "success",
                  "head_sha": "$HEAD_SHA"
                }
              ]
            }
            """.trimIndent()
        val STATUS_JSON =
            """
            {
              "state": "success",
              "sha": "$HEAD_SHA",
              "statuses": [
                {
                  "id": 2,
                  "context": "lint",
                  "state": "success",
                  "description": "ok"
                }
              ]
            }
            """.trimIndent()
        val samplePr =
            GitHubPullRequest(
                number = 27,
                title = "Fixture PR",
                state = GitHubPullRequestState.OPEN,
                repository = "owner/project",
                author = "author",
                labels = emptyList(),
                updatedAt = null,
            )
        val sampleIssue =
            GitHubIssue(
                number = 18,
                title = "Fixture issue",
                state = GitHubIssueState.OPEN,
                repository = "owner/project",
                author = "author",
                assignees = emptyList(),
                labels = emptyList(),
                updatedAt = null,
            )
    }
}
