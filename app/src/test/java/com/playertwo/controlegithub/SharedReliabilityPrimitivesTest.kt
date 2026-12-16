package com.playertwo.controlegithub

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets

class SharedReliabilityPrimitivesTest {
    private val dummyContext: Context = ContextWrapper(null)

    @Test
    fun openExternalUriSafelyCatchesActivityNotFoundOnHomeLogoutAndSignInUrls() {
        val urls =
            listOf(
                "https://github.com/octocat",
                "https://github.com/settings/connections/applications/client-id",
                "https://github.com/login/device",
            )
        urls.forEach { url ->
            var fallbackMessage: String? = null
            val opened =
                openExternalUriSafely(
                    context = dummyContext,
                    url = url,
                    launch = { _, _ -> throw ActivityNotFoundException("No browser") },
                    onFailure = { _, message -> fallbackMessage = message },
                )
            assertFalse("Expected false for $url", opened)
            assertEquals(NO_BROWSER_AVAILABLE_MESSAGE, fallbackMessage)
        }
    }

    @Test
    fun openExternalUriSafelyCatchesIllegalArgumentAndBlankUrlsWithoutThrowing() {
        val urls =
            listOf(
                "https://github.com/octocat",
                "https://github.com/settings/connections/applications/client-id",
                "https://github.com/login/device",
                "   ",
            )
        urls.forEach { url ->
            var fallbackMessage: String? = null
            val opened =
                openExternalUriSafely(
                    context = dummyContext,
                    url = url,
                    launch = { _, _ -> throw IllegalArgumentException("Invalid URI") },
                    onFailure = { _, message -> fallbackMessage = message },
                )
            assertFalse("Expected false for '$url'", opened)
            assertEquals(NO_BROWSER_AVAILABLE_MESSAGE, fallbackMessage)
        }
    }

    @Test
    fun openExternalUriSafelyReturnsTrueWhenBrowserLaunchSucceeds() {
        val launchedUrls = mutableListOf<String>()
        val urls =
            listOf(
                "https://github.com/octocat",
                "https://github.com/settings/connections/applications/client-id",
                "https://github.com/login/device",
            )
        urls.forEach { url ->
            val opened =
                openExternalUriSafely(
                    context = dummyContext,
                    url = url,
                    launch = { _, target -> launchedUrls += target },
                    onFailure = { _, _ -> error("Should not fail for $url") },
                )
            assertTrue(opened)
        }
        assertEquals(urls, launchedUrls)
    }

    @Test
    fun issueAndPullRequestDetailLoadersPreserveRetryAtEpochMillisOnRateLimit() {
        val resetEpochSeconds = (System.currentTimeMillis() / 1_000L) + 120L
        ReliabilityStubServer {
            ReliabilityStubResponse(
                statusCode = 429,
                headers =
                    mapOf(
                        "X-RateLimit-Remaining" to "0",
                        "X-RateLimit-Reset" to resetEpochSeconds.toString(),
                    ),
                body = "{}",
            )
        }.use { server ->
            val client = GitHubHttpClient(server.baseUri)
            val issue =
                GitHubIssue(
                    number = 7,
                    title = "Issue",
                    state = GitHubIssueState.OPEN,
                    repository = "octocat/app",
                    author = "octocat",
                    assignees = emptyList(),
                    labels = emptyList(),
                    updatedAt = null,
                )
            val issueResult = GitHubIssueDetailLoader(client, "token").load(issue)
            assertTrue(issueResult is GitHubIssueDetailResult.Failed)
            val issueFailed = issueResult as GitHubIssueDetailResult.Failed
            assertEquals(GitHubHttpError.RATE_LIMITED, issueFailed.error)
            assertNotNull(issueFailed.retryAtEpochMillis)
            assertTrue(issueFailed.retryAtEpochMillis!! >= resetEpochSeconds * 1_000L)

            val pr =
                GitHubPullRequest(
                    number = 9,
                    title = "PR",
                    state = GitHubPullRequestState.OPEN,
                    repository = "octocat/app",
                    author = "octocat",
                    labels = emptyList(),
                    updatedAt = null,
                )
            val prResult = GitHubPullRequestLoader(client, "token").load(pr)
            assertTrue(prResult is GitHubPullRequestDetailResult.Failed)
            val prFailed = prResult as GitHubPullRequestDetailResult.Failed
            assertEquals(GitHubHttpError.RATE_LIMITED, prFailed.error)
            assertNotNull(prFailed.retryAtEpochMillis)
            assertTrue(prFailed.retryAtEpochMillis!! >= resetEpochSeconds * 1_000L)
        }
    }

    @Test
    fun issueWriteOperationsReturnUnauthorizedOn401() {
        ReliabilityStubServer {
            ReliabilityStubResponse(statusCode = 401, body = "{}")
        }.use { server ->
            val client = GitHubHttpClient(server.baseUri)
            val issue =
                GitHubIssue(
                    number = 12,
                    title = "Original",
                    state = GitHubIssueState.OPEN,
                    repository = "octocat/app",
                    author = "octocat",
                    assignees = emptyList(),
                    labels = emptyList(),
                    updatedAt = null,
                )

            val editResult =
                editGitHubIssue(
                    client = client,
                    accessToken = "expired",
                    currentIssue = issue,
                    title = "Updated",
                    body = "Body",
                    labels = emptyList(),
                    assignees = emptyList(),
                    isOffline = false,
                )
            assertTrue(editResult is EditIssueResult.Failure)
            assertEquals(GitHubHttpError.UNAUTHORIZED, (editResult as EditIssueResult.Failure).error)

            val stateResult =
                updateIssueState(
                    client = client,
                    accessToken = "expired",
                    currentIssue = issue,
                    newState = GitHubIssueState.CLOSED,
                    isOffline = false,
                )
            assertTrue(stateResult is MutateIssueStateResult.Failure)
            assertEquals(GitHubHttpError.UNAUTHORIZED, (stateResult as MutateIssueStateResult.Failure).error)

            val commentResult =
                createIssueComment(
                    client = client,
                    accessToken = "expired",
                    repository = issue.repository,
                    issueNumber = issue.number,
                    body = "Hello",
                    isOffline = false,
                )
            assertTrue(commentResult is CreateIssueCommentResult.Failure)
            assertEquals(GitHubHttpError.UNAUTHORIZED, (commentResult as CreateIssueCommentResult.Failure).error)
        }
    }
}

private data class ReliabilityStubResponse(
    val statusCode: Int,
    val headers: Map<String, String> = emptyMap(),
    val body: String = "{}",
)

private class ReliabilityStubServer(
    private val responder: (String) -> ReliabilityStubResponse,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI("http://127.0.0.1:${server.localPort}/")

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@use
                        var contentLength = 0
                        while (true) {
                            val header = reader.readLine() ?: break
                            if (header.isEmpty()) break
                            if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLength > 0) {
                            repeat(contentLength) { reader.read() }
                        }
                        val response = responder(requestLine)
                        val bytes = response.body.toByteArray(StandardCharsets.UTF_8)
                        val headerLines =
                            buildString {
                                append("HTTP/1.1 ${response.statusCode} Status\r\n")
                                append("Content-Type: application/json\r\n")
                                response.headers.forEach { (k, v) -> append("$k: $v\r\n") }
                                append("Content-Length: ${bytes.size}\r\n")
                                append("Connection: close\r\n\r\n")
                            }
                        socket.getOutputStream().apply {
                            write(headerLines.toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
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
