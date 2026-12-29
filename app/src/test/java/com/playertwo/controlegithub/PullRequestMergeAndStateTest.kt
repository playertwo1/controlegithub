package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicReference

class PullRequestMergeAndStateTest {
    private val sampleSha = "11223344556677889900aabbccddeeff11223344"

    @Test
    fun parseGitHubPullRequestDetailParsesDraftMergeableAndMergeableState() {
        val json =
            """{
                "number": 42,
                "title": "Adicionar merge inline",
                "state": "open",
                "merged_at": null,
                "draft": true,
                "mergeable": false,
                "mergeable_state": "dirty",
                "user": { "login": "playertwo1" },
                "body": "Descrição",
                "labels": [],
                "head": { "ref": "feature/merge", "sha": "$sampleSha", "repo": { "full_name": "playertwo1/controlegithub" } },
                "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
            }"""

        val detail = parseGitHubPullRequestDetail(json, "playertwo1/controlegithub", 42)
        assertTrue(detail.draft)
        assertEquals(false, detail.mergeable)
        assertEquals("dirty", detail.mergeableState)
    }

    @Test
    fun parseGitHubPullRequestDetailHandlesNullAndOmittedMergeabilityFields() {
        val json =
            """{
                "number": 43,
                "title": "PR sem campos opcionais",
                "state": "open",
                "merged_at": null,
                "mergeable": null,
                "mergeable_state": null,
                "user": { "login": "playertwo1" },
                "head": { "ref": "feat", "sha": "$sampleSha", "repo": { "full_name": "playertwo1/controlegithub" } },
                "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
            }"""

        val detail = parseGitHubPullRequestDetail(json, "playertwo1/controlegithub", 43)
        assertFalse(detail.draft)
        assertNull(detail.mergeable)
        assertNull(detail.mergeableState)
    }

    @Test
    fun isPullRequestMergeBlockedMatchesMergeReadinessBlockers() {
        fun detail(
            draft: Boolean = false,
            mergeable: Boolean? = true,
            mergeableState: String? = "clean",
        ) = GitHubPullRequestDetail(
            number = 42,
            title = "PR",
            state = GitHubPullRequestState.OPEN,
            repository = "playertwo1/controlegithub",
            author = "playertwo1",
            body = null,
            labels = emptyList(),
            headRepository = "playertwo1/controlegithub",
            headBranch = "feature",
            headSha = sampleSha,
            baseRepository = "playertwo1/controlegithub",
            baseBranch = "main",
            draft = draft,
            mergeable = mergeable,
            mergeableState = mergeableState,
        )

        assertTrue(isPullRequestMergeBlocked(detail(draft = true)))
        assertTrue(isPullRequestMergeBlocked(detail(mergeable = false, mergeableState = "clean")))
        assertTrue(isPullRequestMergeBlocked(detail(mergeable = null, mergeableState = "dirty")))
        assertTrue(isPullRequestMergeBlocked(detail(mergeable = true, mergeableState = "blocked")))
        assertTrue(isPullRequestMergeBlocked(detail(mergeable = null, mergeableState = "blocked")))
        assertFalse(isPullRequestMergeBlocked(detail(mergeable = true, mergeableState = "clean")))
        assertFalse(isPullRequestMergeBlocked(detail(mergeable = true, mergeableState = "behind")))
    }

    @Test
    fun mergePullRequestSendsPutWithMethodShaAndOptionalCommitMetadata() =
        fixture(
            status = 200,
            body = """{"sha":"$sampleSha","merged":true,"message":"Pull Request successfully merged"}""",
        ).use { fixture ->
            val result =
                mergePullRequest(
                    client = fixture.client(),
                    accessToken = "test-token",
                    request =
                        PullRequestMergeRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = 42,
                            mergeMethod = PullRequestMergeMethod.SQUASH,
                            headSha = sampleSha,
                            commitTitle = "feat: inline merge",
                            commitMessage = "Closes #42",
                        ),
                )

            assertTrue(result is MergePullRequestResult.Success)
            val confirmation = (result as MergePullRequestResult.Success).confirmation
            assertTrue(confirmation.merged)
            assertEquals(sampleSha, confirmation.sha)
            assertEquals(1, fixture.requestCount)
            assertEquals("PUT", fixture.requestMethod.get())
            assertEquals("/repos/playertwo1/controlegithub/pulls/42/merge", fixture.requestPath.get())
            assertEquals(
                "{\"merge_method\":\"squash\",\"sha\":\"$sampleSha\"," +
                    "\"commit_title\":\"feat: inline merge\",\"commit_message\":\"Closes #42\"}",
                fixture.requestBody.get(),
            )
        }

    @Test
    fun mergePullRequestOfflineReturnsOfflineWithoutNetworkCall() =
        fixture(200, "{}").use { fixture ->
            val result =
                mergePullRequest(
                    client = fixture.client(),
                    accessToken = "test-token",
                    request =
                        PullRequestMergeRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = 42,
                            mergeMethod = PullRequestMergeMethod.MERGE,
                            headSha = sampleSha,
                        ),
                    isOffline = true,
                )

            assertEquals(MergePullRequestResult.Offline, result)
            assertEquals(0, fixture.requestCount)
        }

    @Test
    fun mergePullRequestWithoutValidHeadShaNeverReachesTheNetwork() {
        for (invalidSha in listOf("", "   ", "main", sampleSha.dropLast(1), sampleSha + "0")) {
            fixture(200, """{"sha":"$sampleSha","merged":true}""").use { fixture ->
                val result =
                    mergePullRequest(
                        client = fixture.client(),
                        accessToken = "test-token",
                        request =
                            PullRequestMergeRequest(
                                repository = "playertwo1/controlegithub",
                                pullNumber = 42,
                                mergeMethod = PullRequestMergeMethod.SQUASH,
                                headSha = invalidSha,
                            ),
                    )

                assertEquals("headSha '$invalidSha'", MergePullRequestResult.MissingHeadSha, result)
                assertEquals(0, fixture.requestCount)
            }
        }
    }

    @Test
    fun mergePullRequestHandlesHttp401_403_405_409_422() {
        val cases =
            listOf(
                Triple(401, GitHubHttpError.UNAUTHORIZED, "sessão expirou"),
                Triple(403, GitHubHttpError.FORBIDDEN, "permissão"),
                Triple(405, GitHubHttpError.UNEXPECTED, "não pode ser mesclado"),
                Triple(409, GitHubHttpError.UNEXPECTED, "conflitos"),
                Triple(422, GitHubHttpError.UNEXPECTED, "rejeitou o merge"),
            )

        for ((status, expectedError, expectedSnippet) in cases) {
            fixture(status = status, body = """{"message":"error $status"}""").use { fixture ->
                val result =
                    mergePullRequest(
                        client = fixture.client(),
                        accessToken = "test-token",
                        request =
                            PullRequestMergeRequest(
                                repository = "playertwo1/controlegithub",
                                pullNumber = 42,
                                mergeMethod = PullRequestMergeMethod.REBASE,
                                headSha = sampleSha,
                            ),
                    )
                assertTrue("Expected Failure for HTTP $status", result is MergePullRequestResult.Failure)
                val failure = result as MergePullRequestResult.Failure
                assertEquals(status, failure.statusCode)
                assertEquals(expectedError, failure.error)
                val message = mergePullRequestErrorMessage(failure.error, failure.statusCode)
                assertTrue(
                    "Expected '$expectedSnippet' in '$message'",
                    message.contains(expectedSnippet, ignoreCase = true),
                )
            }
        }
    }

    @Test
    fun updatePullRequestStateClosesAndReopensViaPatch() {
        val closedJson = pullRequestDetailJson(state = "closed")
        fixture(200, closedJson).use { fixture ->
            val result =
                updatePullRequestState(
                    client = fixture.client(),
                    accessToken = "test-token",
                    request =
                        PullRequestStateUpdateRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = 42,
                            newState = GitHubPullRequestState.CLOSED,
                        ),
                )

            assertTrue(result is MutatePullRequestStateResult.Success)
            assertEquals(GitHubPullRequestState.CLOSED, (result as MutatePullRequestStateResult.Success).detail.state)
            assertEquals("PATCH", fixture.requestMethod.get())
            assertEquals("/repos/playertwo1/controlegithub/pulls/42", fixture.requestPath.get())
            assertEquals("""{"state":"closed"}""", fixture.requestBody.get())
        }

        val openJson = pullRequestDetailJson(state = "open")
        fixture(200, openJson).use { fixture ->
            val result =
                updatePullRequestState(
                    client = fixture.client(),
                    accessToken = "test-token",
                    request =
                        PullRequestStateUpdateRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = 42,
                            newState = GitHubPullRequestState.OPEN,
                        ),
                )

            assertTrue(result is MutatePullRequestStateResult.Success)
            assertEquals(GitHubPullRequestState.OPEN, (result as MutatePullRequestStateResult.Success).detail.state)
            assertEquals("PATCH", fixture.requestMethod.get())
            assertEquals("""{"state":"open"}""", fixture.requestBody.get())
        }
    }

    @Test
    fun updatePullRequestStateOfflineAndInvalidTargetShortCircuit() =
        fixture(200, "{}").use { fixture ->
            val offlineResult =
                updatePullRequestState(
                    client = fixture.client(),
                    accessToken = "test-token",
                    request =
                        PullRequestStateUpdateRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = 42,
                            newState = GitHubPullRequestState.CLOSED,
                        ),
                    isOffline = true,
                )
            val mergedTargetResult =
                updatePullRequestState(
                    client = fixture.client(),
                    accessToken = "test-token",
                    request =
                        PullRequestStateUpdateRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = 42,
                            newState = GitHubPullRequestState.MERGED,
                        ),
                )

            assertEquals(MutatePullRequestStateResult.Offline, offlineResult)
            assertTrue(mergedTargetResult is MutatePullRequestStateResult.Failure)
            assertEquals(0, fixture.requestCount)
        }

    @Test
    fun updatePullRequestStateHandlesHttp401_403_405_409_422() {
        val cases =
            listOf(
                Triple(401, GitHubHttpError.UNAUTHORIZED, "sessão expirou"),
                Triple(403, GitHubHttpError.FORBIDDEN, "permissão"),
                Triple(405, GitHubHttpError.UNEXPECTED, "Não foi possível"),
                Triple(409, GitHubHttpError.UNEXPECTED, "Não foi possível"),
                Triple(422, GitHubHttpError.UNEXPECTED, "alterar o estado"),
            )

        for ((status, expectedError, expectedSnippet) in cases) {
            fixture(status = status, body = """{"message":"error $status"}""").use { fixture ->
                val result =
                    updatePullRequestState(
                        client = fixture.client(),
                        accessToken = "test-token",
                        request =
                            PullRequestStateUpdateRequest(
                                repository = "playertwo1/controlegithub",
                                pullNumber = 42,
                                newState = GitHubPullRequestState.CLOSED,
                            ),
                    )
                assertTrue("Expected Failure for HTTP $status", result is MutatePullRequestStateResult.Failure)
                val failure = result as MutatePullRequestStateResult.Failure
                assertEquals(status, failure.statusCode)
                assertEquals(expectedError, failure.error)
                val message = updatePullRequestStateErrorMessage(failure.error, failure.statusCode)
                assertTrue(
                    "Expected '$expectedSnippet' in '$message'",
                    message.contains(expectedSnippet, ignoreCase = true),
                )
            }
        }
    }

    private fun pullRequestDetailJson(state: String): String =
        """{
            "number": 42,
            "title": "Adicionar merge inline",
            "state": "$state",
            "merged_at": null,
            "draft": false,
            "mergeable": true,
            "mergeable_state": "clean",
            "user": { "login": "playertwo1" },
            "body": "Descrição",
            "labels": [],
            "head": { "ref": "feature/merge", "sha": "$sampleSha", "repo": { "full_name": "playertwo1/controlegithub" } },
            "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
        }"""

    private fun fixture(
        status: Int,
        body: String,
    ): Fixture = Fixture(status, body)

    private class Fixture(
        private val status: Int,
        private val body: String,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requestPath = AtomicReference("")
        val requestMethod = AtomicReference("")
        val requestBody = AtomicReference("")

        @Volatile var requestCount = 0
            private set

        init {
            server.createContext("/") { exchange ->
                requestCount++
                requestMethod.set(exchange.requestMethod)
                requestPath.set(exchange.requestURI.rawPath)
                requestBody.set(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        fun client(): GitHubHttpClient = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))

        override fun close() {
            server.stop(0)
        }
    }
}
