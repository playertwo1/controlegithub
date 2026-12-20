package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

class PullRequestManagementTest {
    private val sampleSha = "11223344556677889900aabbccddeeff11223344"

    @Test
    fun parseGitHubPullRequestDetailParsesNodeIdAndRequestedReviewers() {
        val json =
            pullRequestJson(
                PrJsonSpec(
                    nodeId = "PR_kwDOA123",
                    reviewers = listOf("alice", "Bob", "ALICE", "carol"),
                ),
            )
        val detail = parseGitHubPullRequestDetail(json, "playertwo1/controlegithub", PULL_NUMBER)
        assertEquals("PR_kwDOA123", detail.nodeId)
        assertEquals(listOf("alice", "Bob", "carol"), detail.requestedReviewers)
    }

    @Test
    fun parseGitHubPullRequestDetailHandlesMissingAndMalformedRequestedReviewers() {
        val withoutReviewers =
            """{
                "number": $PULL_NUMBER,
                "title": "PR sem revisores",
                "state": "open",
                "merged_at": null,
                "user": { "login": "playertwo1" },
                "head": { "ref": "feat", "sha": "$sampleSha", "repo": { "full_name": "playertwo1/controlegithub" } },
                "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
            }"""
        val parsed = parseGitHubPullRequestDetail(withoutReviewers, "playertwo1/controlegithub", PULL_NUMBER)
        assertNull(parsed.nodeId)
        assertTrue(parsed.requestedReviewers.isEmpty())

        val malformed =
            """{
                "number": $PULL_NUMBER,
                "title": "PR inválido",
                "state": "open",
                "merged_at": null,
                "requested_reviewers": "not-an-array",
                "user": { "login": "playertwo1" },
                "head": { "ref": "feat", "sha": "$sampleSha", "repo": { "full_name": "playertwo1/controlegithub" } },
                "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
            }"""
        val failed = runCatching { parseGitHubPullRequestDetail(malformed, "playertwo1/controlegithub", PULL_NUMBER) }
        assertTrue(failed.exceptionOrNull() is IOException)
    }

    @Test
    fun editPullRequestSendsPatchAndHandlesValidationAndOffline() {
        val updatedJson = pullRequestJson(PrJsonSpec(title = "Título revisado", body = "Novo resumo **Markdown**"))
        mockServer { _, _, _ -> HTTP_OK to updatedJson }.use { server ->
            val result =
                editPullRequest(
                    client = server.client(),
                    accessToken = "test-token",
                    request =
                        EditPullRequestRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = PULL_NUMBER,
                            title = "  Título revisado  ",
                            body = "Novo resumo **Markdown**",
                        ),
                )
            assertTrue(result is EditPullRequestResult.Success)
            val detail = (result as EditPullRequestResult.Success).detail
            assertEquals("Título revisado", detail.title)
            assertEquals("Novo resumo **Markdown**", detail.body)
            assertEquals("PATCH", server.requests.single().method)
            assertEquals("/repos/playertwo1/controlegithub/pulls/$PULL_NUMBER", server.requests.single().path)
            val sent = JSONObject(server.requests.single().body)
            assertEquals("Título revisado", sent.getString("title"))
            assertEquals("Novo resumo **Markdown**", sent.getString("body"))

            val empty =
                editPullRequest(
                    client = server.client(),
                    accessToken = "test-token",
                    request = EditPullRequestRequest("playertwo1/controlegithub", PULL_NUMBER, "   ", "body"),
                )
            assertEquals(EditPullRequestResult.EmptyTitle, empty)

            val offline =
                editPullRequest(
                    client = server.client(),
                    accessToken = "test-token",
                    request = EditPullRequestRequest("playertwo1/controlegithub", PULL_NUMBER, "ok", "body"),
                    isOffline = true,
                )
            assertEquals(EditPullRequestResult.Offline, offline)
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun editPullRequestHandlesUnauthorizedAndForbiddenErrors() {
        val cases =
            listOf(
                Triple(HTTP_UNAUTHORIZED, GitHubHttpError.UNAUTHORIZED, "sessão expirou"),
                Triple(HTTP_FORBIDDEN, GitHubHttpError.FORBIDDEN, "permissão"),
                Triple(HTTP_UNPROCESSABLE, GitHubHttpError.UNEXPECTED, "salvar as alterações"),
            )
        for ((status, expectedError, expectedSnippet) in cases) {
            mockServer { _, _, _ -> status to """{"message":"error"}""" }.use { server ->
                val result =
                    editPullRequest(
                        client = server.client(),
                        accessToken = "test-token",
                        request = EditPullRequestRequest("playertwo1/controlegithub", PULL_NUMBER, "Novo", "Corpo"),
                    )
                assertTrue(result is EditPullRequestResult.Failure)
                val failure = result as EditPullRequestResult.Failure
                assertEquals(expectedError, failure.error)
                assertEquals(status, failure.statusCode)
                assertTrue(
                    editPullRequestErrorMessage(failure.error, failure.statusCode)
                        .contains(expectedSnippet, ignoreCase = true),
                )
            }
        }
    }

    @Test
    fun togglePullRequestDraftMarksReadyAndRefreshesDetail() {
        val refreshedJson = pullRequestJson(PrJsonSpec(draft = false, mergeable = true, mergeableState = "clean"))
        val initial =
            parseGitHubPullRequestDetail(
                pullRequestJson(PrJsonSpec(draft = true)),
                "playertwo1/controlegithub",
                PULL_NUMBER,
            )
        mockServer { method, path, _ ->
            when {
                method == "POST" && path == "/graphql" -> {
                    val readyJson =
                        "{\"data\":{\"markPullRequestReadyForReview\":" +
                            "{\"pullRequest\":{\"id\":\"PR_kwDOA123\",\"isDraft\":false}}}}"
                    HTTP_OK to readyJson
                }

                method == "GET" && path == "/repos/playertwo1/controlegithub/pulls/$PULL_NUMBER" -> {
                    HTTP_OK to refreshedJson
                }

                else -> {
                    HTTP_NOT_FOUND to "{}"
                }
            }
        }.use { server ->
            val request =
                PullRequestDraftToggleRequest("playertwo1/controlegithub", PULL_NUMBER, "PR_kwDOA123", true)
            val result =
                togglePullRequestDraft(
                    client = server.client(),
                    accessToken = "test-token",
                    request = request,
                    currentDetail = initial,
                )
            assertTrue(result is PullRequestDraftToggleResult.Success)
            val detail = (result as PullRequestDraftToggleResult.Success).detail
            assertFalse(detail.draft)
            assertEquals(true, detail.mergeable)
            assertEquals("clean", detail.mergeableState)
            assertEquals(2, server.requests.size)
            assertTrue(server.requests[0].body.contains("markPullRequestReadyForReview"))
            assertTrue(server.requests[0].body.contains("PR_kwDOA123"))
        }
    }

    @Test
    fun togglePullRequestDraftConvertsToDraftWithFallbackWhenRefreshFails() {
        val initial =
            parseGitHubPullRequestDetail(
                pullRequestJson(PrJsonSpec(draft = false)),
                "playertwo1/controlegithub",
                PULL_NUMBER,
            )
        mockServer { method, path, _ ->
            if (method == "POST" && path == "/graphql") {
                val draftJson =
                    "{\"data\":{\"convertPullRequestToDraft\":" +
                        "{\"pullRequest\":{\"id\":\"PR_kwDOA123\",\"isDraft\":true}}}}"
                HTTP_OK to draftJson
            } else {
                HTTP_SERVER_ERROR to "{}"
            }
        }.use { server ->
            val request =
                PullRequestDraftToggleRequest("playertwo1/controlegithub", PULL_NUMBER, "PR_kwDOA123", false)
            val result =
                togglePullRequestDraft(
                    client = server.client(),
                    accessToken = "test-token",
                    request = request,
                    currentDetail = initial,
                )
            assertTrue(result is PullRequestDraftToggleResult.Success)
            assertTrue((result as PullRequestDraftToggleResult.Success).detail.draft)
            assertTrue(server.requests[0].body.contains("convertPullRequestToDraft"))
        }
    }

    @Test
    fun togglePullRequestDraftHandlesGraphQlForbiddenAndMissingNodeId() {
        val initial =
            parseGitHubPullRequestDetail(
                pullRequestJson(PrJsonSpec(draft = false)),
                "playertwo1/controlegithub",
                PULL_NUMBER,
            )
        mockServer { _, _, _ ->
            HTTP_OK to """{"errors":[{"type":"FORBIDDEN","message":"Resource not accessible"}]}"""
        }.use { server ->
            val forbiddenRequest =
                PullRequestDraftToggleRequest("playertwo1/controlegithub", PULL_NUMBER, "PR_kwDOA123", true)
            val forbidden =
                togglePullRequestDraft(
                    client = server.client(),
                    accessToken = "test-token",
                    request = forbiddenRequest,
                    currentDetail = initial,
                )
            assertTrue(forbidden is PullRequestDraftToggleResult.Failure)
            val failure = forbidden as PullRequestDraftToggleResult.Failure
            assertEquals(GitHubHttpError.FORBIDDEN, failure.error)
            assertEquals(HTTP_FORBIDDEN, failure.statusCode)
            assertTrue(
                togglePullRequestDraftErrorMessage(failure.error, failure.statusCode)
                    .contains("permissão", ignoreCase = true),
            )
            val missingRequest = PullRequestDraftToggleRequest("playertwo1/controlegithub", PULL_NUMBER, null, true)
            assertEquals(
                PullRequestDraftToggleResult.MissingNodeId,
                togglePullRequestDraft(
                    client = server.client(),
                    accessToken = "test-token",
                    request = missingRequest,
                    currentDetail = initial,
                ),
            )
        }
    }

    @Test
    fun updatePullRequestReviewersAddsAndRemovesViaPostAndDelete() {
        mockServer { method, _, _ ->
            when (method) {
                "POST" -> HTTP_CREATED to pullRequestJson(PrJsonSpec(reviewers = listOf("alice", "bob")))
                "DELETE" -> HTTP_OK to pullRequestJson(PrJsonSpec(reviewers = listOf("bob")))
                else -> HTTP_NOT_FOUND to "{}"
            }
        }.use { server ->
            val expectedReviewersPath = "/repos/playertwo1/controlegithub/pulls/$PULL_NUMBER/requested_reviewers"
            val result =
                updatePullRequestReviewers(
                    client = server.client(),
                    accessToken = "test-token",
                    request =
                        UpdatePullRequestReviewersRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = PULL_NUMBER,
                            currentReviewers = listOf("alice"),
                            selectedReviewers = listOf("bob"),
                        ),
                )
            assertTrue(result is UpdatePullRequestReviewersResult.Success)
            val detail = (result as UpdatePullRequestReviewersResult.Success).detail
            assertEquals(listOf("bob"), detail.requestedReviewers)
            assertEquals(2, server.requests.size)
            assertEquals("POST", server.requests[0].method)
            assertEquals(expectedReviewersPath, server.requests[0].path)
            assertTrue(server.requests[0].body.contains("\"bob\""))
            assertEquals("DELETE", server.requests[1].method)
            assertEquals(expectedReviewersPath, server.requests[1].path)
            assertTrue(server.requests[1].body.contains("\"alice\""))

            val noOp =
                updatePullRequestReviewers(
                    client = server.client(),
                    accessToken = "test-token",
                    request =
                        UpdatePullRequestReviewersRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = PULL_NUMBER,
                            currentReviewers = listOf("Alice"),
                            selectedReviewers = listOf("alice"),
                        ),
                )
            assertEquals(UpdatePullRequestReviewersResult.NoChanges, noOp)
            assertEquals(2, server.requests.size)
        }
    }

    @Test
    fun updatePullRequestReviewersHandlesUnauthorizedForbiddenAndOffline() {
        mockServer { _, _, _ -> HTTP_FORBIDDEN to """{"message":"forbidden"}""" }.use { server ->
            val forbidden =
                updatePullRequestReviewers(
                    client = server.client(),
                    accessToken = "test-token",
                    request =
                        UpdatePullRequestReviewersRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = PULL_NUMBER,
                            currentReviewers = emptyList(),
                            selectedReviewers = listOf("bob"),
                        ),
                )
            assertTrue(forbidden is UpdatePullRequestReviewersResult.Failure)
            val failure = forbidden as UpdatePullRequestReviewersResult.Failure
            assertEquals(GitHubHttpError.FORBIDDEN, failure.error)
            assertEquals(HTTP_FORBIDDEN, failure.statusCode)
            assertTrue(
                updatePullRequestReviewersErrorMessage(failure.error, failure.statusCode)
                    .contains("permissão", ignoreCase = true),
            )

            val offline =
                updatePullRequestReviewers(
                    client = server.client(),
                    accessToken = "test-token",
                    request =
                        UpdatePullRequestReviewersRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = PULL_NUMBER,
                            currentReviewers = emptyList(),
                            selectedReviewers = listOf("bob"),
                        ),
                    isOffline = true,
                )
            assertEquals(UpdatePullRequestReviewersResult.Offline, offline)
        }

        val candidates =
            buildReviewerCandidates(
                collaborators = listOf("authorUser", "bob", "CAROL"),
                currentReviewers = listOf("alice"),
                participants = listOf("Bob", "dave"),
                author = "AuthorUser",
            )
        assertEquals(listOf("alice", "bob", "CAROL", "dave"), candidates)
    }

    private data class PrJsonSpec(
        val title: String = "PR original",
        val body: String = "Descrição inicial",
        val draft: Boolean = false,
        val mergeable: Boolean = true,
        val mergeableState: String = "clean",
        val nodeId: String = "PR_kwDOA123",
        val reviewers: List<String> = emptyList(),
    )

    private fun pullRequestJson(spec: PrJsonSpec = PrJsonSpec()): String {
        val reviewersJson = spec.reviewers.joinToString(",") { """{"login":"$it"}""" }
        return """{
            "number": $PULL_NUMBER,
            "node_id": "${spec.nodeId}",
            "title": "${spec.title}",
            "state": "open",
            "merged_at": null,
            "draft": ${spec.draft},
            "mergeable": ${spec.mergeable},
            "mergeable_state": "${spec.mergeableState}",
            "user": { "login": "playertwo1" },
            "body": "${spec.body}",
            "labels": [],
            "requested_reviewers": [$reviewersJson],
            "head": { "ref": "feat", "sha": "$sampleSha", "repo": { "full_name": "playertwo1/controlegithub" } },
            "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
        }"""
    }

    private data class RecordedHttpRequest(
        val method: String,
        val path: String,
        val body: String,
    )

    private class MockPrServer(
        handler: (String, String, String) -> Pair<Int, String>,
    ) : AutoCloseable {
        val requests = CopyOnWriteArrayList<RecordedHttpRequest>()
        private val server =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/") { exchange ->
                    val method = exchange.requestMethod
                    val path = exchange.requestURI.rawPath
                    val body = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    requests.add(RecordedHttpRequest(method, path, body))
                    val (status, responseBody) = handler(method, path, body)
                    val bytes = responseBody.toByteArray(Charsets.UTF_8)
                    exchange.responseHeaders.add("Content-Type", "application/json")
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                start()
            }

        fun client(): GitHubHttpClient {
            val base = URI.create("http://127.0.0.1:${server.address.port}/")
            return GitHubHttpClient(baseUrl = base)
        }

        override fun close() {
            server.stop(0)
        }
    }

    private fun mockServer(handler: (String, String, String) -> Pair<Int, String>) = MockPrServer(handler)

    private companion object {
        const val PULL_NUMBER = 42
        const val HTTP_OK = 200
        const val HTTP_CREATED = 201
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_UNPROCESSABLE = 422
        const val HTTP_SERVER_ERROR = 500
    }
}
