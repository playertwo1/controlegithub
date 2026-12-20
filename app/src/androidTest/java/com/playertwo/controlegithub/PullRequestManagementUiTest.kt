package com.playertwo.controlegithub

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

class PullRequestManagementUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession() =
        GitHubSession(
            GitHubUser("maintainer", "https://github.com/maintainer"),
            SessionCredentials("fixture-token"),
            isOffline = false,
        )

    private fun fixturePullRequest() =
        GitHubPullRequest(
            number = PULL_NUMBER,
            title = "Título original do PR",
            state = GitHubPullRequestState.OPEN,
            repository = "playertwo1/controlegithub",
            author = "contributor",
            labels = listOf("enhancement"),
            updatedAt = null,
        )

    @Test
    fun editModeUpdatesTitleAndBodyViaPatch() {
        PrManagementMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier,
                        client = server.client(),
                        session = fixtureSession(),
                        pullRequest = fixturePullRequest(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = false,
                    )
                }
            }

            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("pr_edit_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_edit_button").performClick()
            compose.onNodeWithTag("pr_edit_title_input").performTextClearance()
            compose.onNodeWithTag("pr_edit_title_input").performTextInput("Título atualizado")
            compose.onNodeWithTag("pr_edit_body_input").performTextClearance()
            compose.onNodeWithTag("pr_edit_body_input").performTextInput("Descrição atualizada")
            compose.onNodeWithTag("pr_edit_save_button").performClick()

            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithText("Título atualizado").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Descrição atualizada", substring = true).assertIsDisplayed()
            assertTrue(server.requests.any { it.firstLine.startsWith("PATCH /repos/playertwo1/controlegithub/pulls/$PULL_NUMBER") })
        }
    }

    @Test
    fun readyForReviewClearsDraftBadgeAndEnablesMerge() {
        PrManagementMockServer(initialDraft = true).use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier,
                        client = server.client(),
                        session = fixtureSession(),
                        pullRequest = fixturePullRequest(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = false,
                    )
                }
            }

            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("pr_ready_for_review_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_draft_badge").assertIsDisplayed()
            compose.onNodeWithTag("pr_ready_for_review_button").performClick()
            compose.onNodeWithTag("pr_draft_confirm_button").performClick()

            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("pr_draft_badge").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("pr_merge_button").assertIsEnabled()
            assertTrue(server.requests.any { it.firstLine.startsWith("POST /graphql") && it.body.contains("markPullRequestReadyForReview") })
        }
    }

    @Test
    fun reviewerPickerFiltersAndUpdatesRequestedReviewersChips() {
        PrManagementMockServer(initialReviewers = listOf("alice")).use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier,
                        client = server.client(),
                        session = fixtureSession(),
                        pullRequest = fixturePullRequest(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = false,
                    )
                }
            }

            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("pr_reviewer_chip_alice").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_reviewers_button").performClick()
            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("pr_reviewer_option_bob").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_reviewers_search_input").performTextInput("bob")
            compose.onNodeWithTag("pr_reviewer_option_bob").performClick()
            compose.onNodeWithTag("pr_reviewers_save_button").performClick()

            compose.waitUntil(WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("pr_reviewer_chip_bob").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_reviewer_chip_alice").assertIsDisplayed()
            compose.onNodeWithTag("pr_reviewer_chip_bob").assertIsDisplayed()
            assertTrue(
                server.requests.any {
                    it.firstLine.startsWith("POST /repos/playertwo1/controlegithub/pulls/$PULL_NUMBER/requested_reviewers")
                },
            )
        }
    }

    private companion object {
        const val PULL_NUMBER = 42
        const val WAIT_TIMEOUT_MS = 10_000L
    }
}

private data class RecordedPrManagementRequest(
    val firstLine: String,
    val body: String,
)

private class PrManagementMockServer(
    initialDraft: Boolean = false,
    initialReviewers: List<String> = emptyList(),
) : AutoCloseable {
    private val socket = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    private val sha = "a".repeat(SHA_LENGTH)

    @Volatile
    private var title = "Título original do PR"

    @Volatile
    private var body = "Descrição inicial"

    @Volatile
    private var draft = initialDraft

    @Volatile
    private var reviewers = initialReviewers

    val requests = CopyOnWriteArrayList<RecordedPrManagementRequest>()

    private val thread =
        Thread {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching {
                    client.use { conn ->
                        val request = readHttpRequest(conn.getInputStream())
                        requests.add(request)
                        val response = route(request)
                        conn.getOutputStream().write(response.toByteArray(StandardCharsets.UTF_8))
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

    fun client(): GitHubHttpClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:${socket.localPort}/"))

    private fun route(request: RecordedPrManagementRequest): String {
        val parts = request.firstLine.split(" ")
        val method = parts.getOrNull(0).orEmpty()
        val path = parts.getOrNull(1).orEmpty()
        return when {
            method == "GET" && path == "/repos/playertwo1/controlegithub/pulls/42" -> {
                httpResponse(HTTP_OK, detailJson())
            }

            method == "PATCH" && path == "/repos/playertwo1/controlegithub/pulls/42" -> {
                val payload = JSONObject(request.body)
                title = payload.optString("title", title)
                body = payload.optString("body", body)
                httpResponse(HTTP_OK, detailJson())
            }

            method == "POST" && path == "/graphql" -> {
                val markReady = request.body.contains("markPullRequestReadyForReview")
                draft = !markReady
                val field = if (markReady) "markPullRequestReadyForReview" else "convertPullRequestToDraft"
                httpResponse(HTTP_OK, """{"data":{"$field":{"pullRequest":{"id":"PR_kwDOA123","isDraft":$draft}}}}""")
            }

            method == "GET" && path.startsWith("/repos/playertwo1/controlegithub/collaborators") -> {
                httpResponse(HTTP_OK, """[{"login":"alice"},{"login":"bob"},{"login":"contributor"}]""")
            }

            method == "POST" && path == "/repos/playertwo1/controlegithub/pulls/42/requested_reviewers" -> {
                val added = extractReviewers(request.body)
                reviewers = (reviewers + added).distinct()
                httpResponse(HTTP_CREATED, detailJson())
            }

            method == "DELETE" && path == "/repos/playertwo1/controlegithub/pulls/42/requested_reviewers" -> {
                val removed = extractReviewers(request.body).toSet()
                reviewers = reviewers.filterNot { it in removed }
                httpResponse(HTTP_OK, detailJson())
            }

            method == "GET" && path.contains("/check-runs") -> {
                httpResponse(HTTP_OK, """{"check_runs":[]}""")
            }

            method == "GET" && path.contains("/status") -> {
                httpResponse(HTTP_OK, """{"state":"success","statuses":[]}""")
            }

            else -> {
                httpResponse(HTTP_OK, "[]")
            }
        }
    }

    private fun extractReviewers(json: String): List<String> {
        val array = JSONObject(json).optJSONArray("reviewers") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                array.optString(index).takeIf(String::isNotBlank)?.let(::add)
            }
        }
    }

    private fun detailJson(): String {
        val reviewersJson = reviewers.joinToString(",") { """{"login":"$it"}""" }
        val mergeable = !draft
        val mergeableState = if (draft) "draft" else "clean"
        return """{
            "number": 42,
            "node_id": "PR_kwDOA123",
            "title": "$title",
            "state": "open",
            "merged_at": null,
            "draft": $draft,
            "mergeable": $mergeable,
            "mergeable_state": "$mergeableState",
            "user": { "login": "contributor" },
            "body": "$body",
            "labels": [],
            "requested_reviewers": [$reviewersJson],
            "head": { "ref": "feature/edit", "sha": "$sha", "repo": { "full_name": "playertwo1/controlegithub" } },
            "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
        }"""
    }

    private fun httpResponse(
        status: Int,
        body: String,
    ): String {
        val bytes = body.toByteArray(StandardCharsets.UTF_8)
        return "HTTP/1.1 $status OK\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n" +
            body
    }

    private fun readHttpRequest(input: InputStream): RecordedPrManagementRequest {
        val headers = ByteArrayOutputStream()
        var matched = 0
        val delimiter = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (matched < delimiter.size) {
            val next = input.read()
            if (next == -1) break
            headers.write(next)
            matched = if (next.toByte() == delimiter[matched]) matched + 1 else 0
        }
        val headerText = headers.toString(StandardCharsets.UTF_8.name())
        val lines = headerText.split("\r\n")
        val contentLength =
            lines
                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.toIntOrNull()
                ?: 0
        val bodyBytes = ByteArray(contentLength)
        var read = 0
        while (read < contentLength) {
            val chunk = input.read(bodyBytes, read, contentLength - read)
            if (chunk <= 0) break
            read += chunk
        }
        return RecordedPrManagementRequest(
            firstLine = lines.firstOrNull().orEmpty(),
            body = String(bodyBytes, 0, read, StandardCharsets.UTF_8),
        )
    }

    override fun close() {
        runCatching { socket.close() }
        thread.join(JOIN_TIMEOUT_MS)
    }

    private companion object {
        const val SHA_LENGTH = 40
        const val HTTP_OK = 200
        const val HTTP_CREATED = 201
        const val JOIN_TIMEOUT_MS = 2_000L
    }
}
