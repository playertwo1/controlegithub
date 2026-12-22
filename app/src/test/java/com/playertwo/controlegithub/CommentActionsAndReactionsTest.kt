package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

class CommentActionsAndReactionsTest {
    @Test
    fun parseIssueCommentsParsesNonZeroReactionsAndOmitsMissing() {
        val json =
            """
            [
              {
                "id": 101,
                "user": {"login": "octocat"},
                "body": "First comment",
                "created_at": "2026-01-10T12:00:00Z",
                "reactions": {
                  "+1": 3,
                  "-1": 0,
                  "laugh": 1,
                  "hooray": 0,
                  "confused": 0,
                  "heart": 2,
                  "rocket": 0,
                  "eyes": 4
                }
              },
              {
                "id": 102,
                "user": {"login": "hubot"},
                "body": "No reactions field",
                "created_at": "2026-01-10T12:05:00Z"
              }
            ]
            """.trimIndent()

        val comments = parseGitHubIssueComments(json)
        assertEquals(2, comments.size)
        assertEquals(
            listOf(
                ReactionType.PLUS_ONE to 3,
                ReactionType.LAUGH to 1,
                ReactionType.HEART to 2,
                ReactionType.EYES to 4,
            ),
            comments[0].reactions.nonZeroEntries(),
        )
        assertTrue(comments[1].reactions.nonZeroEntries().isEmpty())
    }

    @Test
    fun parsePullRequestCommentsParsesReactions() {
        val json =
            """
            [
              {
                "id": 201,
                "user": {"login": "reviewer"},
                "body": "Looks great!",
                "created_at": "2026-01-11T10:00:00Z",
                "reactions": {
                  "hooray": 2,
                  "rocket": 1,
                  "confused": 0
                }
              }
            ]
            """.trimIndent()

        val comments = parseGitHubPullRequestComments(json)
        assertEquals(1, comments.size)
        assertEquals(
            listOf(
                ReactionType.HOORAY to 2,
                ReactionType.ROCKET to 1,
            ),
            comments[0].reactions.nonZeroEntries(),
        )
    }

    @Test
    fun canEditOrDeleteCommentMatchesCaseInsensitively() {
        assertTrue(canEditOrDeleteComment("OctoCat", "octocat"))
        assertTrue(canEditOrDeleteComment("octocat", "OCTOCAT"))
        assertFalse(canEditOrDeleteComment("hubot", "octocat"))
        assertFalse(canEditOrDeleteComment(null, "octocat"))
        assertFalse(canEditOrDeleteComment("octocat", ""))
    }

    @Test
    fun updateIssueCommentSendsPatchAndParsesUpdatedComment() {
        val responseBody =
            """
            {
              "id": 55,
              "user": {"login": "octocat"},
              "body": "Updated text",
              "created_at": "2026-01-10T12:00:00Z",
              "reactions": {"+1": 2}
            }
            """.trimIndent()

        MockServer { req ->
            assertEquals("PATCH", req.method)
            assertEquals("/repos/playertwo1/controlegithub/issues/comments/55", req.path)
            assertEquals("""{"body":"Updated text"}""", req.body)
            MockResponse(200, responseBody)
        }.use { server ->
            val result =
                updateIssueComment(
                    client = server.client(),
                    accessToken = "tok",
                    repository = "playertwo1/controlegithub",
                    commentId = 55L,
                    body = "  Updated text  ",
                )
            assertTrue(result is UpdateCommentResult.Success)
            val updated = (result as UpdateCommentResult.Success).comment
            assertEquals(55L, updated.id)
            assertEquals("Updated text", updated.body)
            assertEquals(2, updated.reactions.countFor(ReactionType.PLUS_ONE))
        }
    }

    @Test
    fun updateIssueCommentValidatesEmptyBodyAndOfflineWithoutNetwork() {
        MockServer { MockResponse(200, "{}") }.use { server ->
            assertEquals(
                UpdateCommentResult.EmptyBody,
                updateIssueComment(server.client(), "tok", "owner/repo", 10L, "   "),
            )
            assertEquals(
                UpdateCommentResult.Offline,
                updateIssueComment(server.client(), "tok", "owner/repo", 10L, "valid", isOffline = true),
            )
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test
    fun deleteIssueCommentSendsDeleteAndHandles204AndOffline() {
        MockServer { req ->
            assertEquals("DELETE", req.method)
            assertEquals("/repos/playertwo1/controlegithub/issues/comments/77", req.path)
            MockResponse(204, "")
        }.use { server ->
            assertEquals(
                DeleteCommentResult.Offline,
                deleteIssueComment(server.client(), "tok", "playertwo1/controlegithub", 77L, isOffline = true),
            )
            assertTrue(server.requests.isEmpty())

            val result = deleteIssueComment(server.client(), "tok", "playertwo1/controlegithub", 77L)
            assertEquals(DeleteCommentResult.Success, result)
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun toggleReactionAddsNewThenRemovesFromCacheWithoutGet() {
        val cache = CommentReactionCache()
        MockServer { req ->
            when {
                req.method == "POST" && req.path == "/repos/owner/repo/issues/comments/10/reactions" -> {
                    assertEquals("""{"content":"rocket"}""", req.body)
                    MockResponse(201, """{"id": 9001, "content": "rocket", "user": {"login": "me"}}""")
                }

                req.method == "DELETE" && req.path == "/repos/owner/repo/issues/comments/10/reactions/9001" -> {
                    MockResponse(204, "")
                }

                else -> {
                    MockResponse(500, "{}")
                }
            }
        }.use { server ->
            val added =
                toggleIssueCommentReaction(
                    client = server.client(),
                    accessToken = "tok",
                    repository = "owner/repo",
                    commentId = 10L,
                    currentUserLogin = "me",
                    reaction = ReactionType.ROCKET,
                    currentCounts = CommentReactionCounts(),
                    cache = cache,
                )
            assertTrue(added is ToggleCommentReactionResult.Success)
            val afterAdd = added as ToggleCommentReactionResult.Success
            assertEquals(1, afterAdd.reactions.countFor(ReactionType.ROCKET))
            assertEquals(setOf(ReactionType.ROCKET), afterAdd.userReactions)

            val removed =
                toggleIssueCommentReaction(
                    client = server.client(),
                    accessToken = "tok",
                    repository = "owner/repo",
                    commentId = 10L,
                    currentUserLogin = "me",
                    reaction = ReactionType.ROCKET,
                    currentCounts = afterAdd.reactions,
                    cache = cache,
                )
            assertTrue(removed is ToggleCommentReactionResult.Success)
            val afterRemove = removed as ToggleCommentReactionResult.Success
            assertEquals(0, afterRemove.reactions.countFor(ReactionType.ROCKET))
            assertTrue(afterRemove.userReactions.isEmpty())
            assertEquals(listOf("POST", "DELETE"), server.requests.map(RecordedRequest::method))
        }
    }

    @Test
    fun toggleExistingUncachedReactionListsOnceThenDeletesAndReusesCache() {
        val cache = CommentReactionCache()
        val listPayload =
            """[{"id":501,"content":"+1","user":{"login":"other"}},{"id":502,"content":"+1","user":{"login":"Me"}}]"""
        MockServer { req ->
            when {
                req.method == "GET" && req.path == "/repos/owner/repo/issues/comments/20/reactions?per_page=100" -> {
                    MockResponse(200, listPayload)
                }

                req.method == "DELETE" && req.path == "/repos/owner/repo/issues/comments/20/reactions/502" -> {
                    MockResponse(204, "")
                }

                req.method == "POST" && req.path == "/repos/owner/repo/issues/comments/20/reactions" -> {
                    MockResponse(201, """{"id": 503, "content": "+1", "user": {"login": "Me"}}""")
                }

                else -> {
                    MockResponse(500, "{}")
                }
            }
        }.use { server ->
            val initialCounts = CommentReactionCounts(mapOf(ReactionType.PLUS_ONE to 2))
            val removed =
                toggleIssueCommentReaction(
                    server.client(),
                    "tok",
                    "owner/repo",
                    20L,
                    "me",
                    ReactionType.PLUS_ONE,
                    initialCounts,
                    cache,
                ) as ToggleCommentReactionResult.Success
            assertEquals(1, removed.reactions.countFor(ReactionType.PLUS_ONE))
            assertTrue(removed.userReactions.isEmpty())

            val reAdded =
                toggleIssueCommentReaction(
                    server.client(),
                    "tok",
                    "owner/repo",
                    20L,
                    "me",
                    ReactionType.PLUS_ONE,
                    removed.reactions,
                    cache,
                ) as ToggleCommentReactionResult.Success
            assertEquals(2, reAdded.reactions.countFor(ReactionType.PLUS_ONE))
            assertEquals(setOf(ReactionType.PLUS_ONE), reAdded.userReactions)
            assertEquals(listOf("GET", "DELETE", "POST"), server.requests.map(RecordedRequest::method))
        }
    }

    @Test
    fun hasUnsavedCommentEditChangesDetectsTrimmedDifferences() {
        assertFalse(hasUnsavedCommentEditChanges("Original comment", "Original comment"))
        assertFalse(hasUnsavedCommentEditChanges("Original comment", "  Original comment \n "))
        assertFalse(hasUnsavedCommentEditChanges("  Original comment  ", "Original comment"))
        assertFalse(hasUnsavedCommentEditChanges(null, "   "))
        assertFalse(hasUnsavedCommentEditChanges("", ""))

        assertTrue(hasUnsavedCommentEditChanges("Original comment", "Edited comment"))
        assertTrue(hasUnsavedCommentEditChanges("Original comment", "   "))
        assertTrue(hasUnsavedCommentEditChanges(null, "New text"))
    }

    private data class RecordedRequest(
        val method: String,
        val path: String,
        val body: String,
    )

    private data class MockResponse(
        val status: Int,
        val body: String,
    )

    private class MockServer(
        private val handler: (RecordedRequest) -> MockResponse,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = CopyOnWriteArrayList<RecordedRequest>()

        init {
            server.createContext("/") { exchange ->
                val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val req = RecordedRequest(exchange.requestMethod, exchange.requestURI.toString(), body)
                requests.add(req)
                val response = handler(req)
                val bytes = response.body.toByteArray(Charsets.UTF_8)
                if (response.status == 204) {
                    exchange.sendResponseHeaders(204, -1)
                } else {
                    exchange.sendResponseHeaders(response.status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
            }
            server.start()
        }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:${server.address.port}/"),
                connectTimeoutMillis = 1_000,
                readTimeoutMillis = 1_000,
            )

        override fun close() = server.stop(0)
    }
}
