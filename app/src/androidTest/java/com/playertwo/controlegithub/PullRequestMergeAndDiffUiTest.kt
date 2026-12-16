package com.playertwo.controlegithub

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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

class PullRequestMergeAndDiffUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession() =
        GitHubSession(
            GitHubUser("maintainer", "https://github.com/maintainer"),
            SessionCredentials("fixture-token"),
        )

    private fun fixturePullRequest(state: GitHubPullRequestState = GitHubPullRequestState.OPEN) =
        GitHubPullRequest(
            number = 42,
            title = "Adicionar merge e diff colorido",
            state = state,
            repository = "playertwo1/controlegithub",
            author = "contributor",
            labels = listOf("enhancement"),
            updatedAt = null,
        )

    @Test
    fun mergeDialogSelectsStrategyConfirmsAndUpdatesHeaderToMerged() {
        PrActionsMockServer().use { server ->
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

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_merge_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_button").assertIsEnabled().performClick()
            compose.onNodeWithText("Mesclar pull request?").assertIsDisplayed()
            compose.onNodeWithTag("pr_merge_method_squash").performClick()
            compose.onNodeWithTag("pr_merge_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Mesclado", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_button").assertDoesNotExist()
            compose.onNodeWithTag("pr_close_button").assertDoesNotExist()
            val putRequest = server.requests.first { it.firstLine.startsWith("PUT ") }
            assertTrue(putRequest.firstLine.startsWith("PUT /repos/playertwo1/controlegithub/pulls/42/merge"))
            assertTrue(putRequest.body.contains("\"merge_method\":\"squash\""))
            assertTrue(putRequest.body.contains("\"sha\":\"${"a".repeat(40)}\""))
        }
    }

    @Test
    fun closeAndReopenDialogsUpdatePullRequestState() {
        PrActionsMockServer(initialState = "open").use { server ->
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

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_close_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_close_button").performClick()
            compose.onNodeWithText("Fechar pull request?").assertIsDisplayed()
            compose.onNodeWithTag("pr_state_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_reopen_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Fechado", substring = true).assertIsDisplayed()

            compose.onNodeWithTag("pr_reopen_button").performClick()
            compose.onNodeWithText("Reabrir pull request?").assertIsDisplayed()
            compose.onNodeWithTag("pr_state_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_merge_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Aberto", substring = true).assertIsDisplayed()
            val patchRequests = server.requests.filter { it.firstLine.startsWith("PATCH ") }
            assertTrue(patchRequests.any { it.body.contains("\"state\":\"closed\"") })
            assertTrue(patchRequests.any { it.body.contains("\"state\":\"open\"") })
        }
    }

    @Test
    fun offlineModeDisablesMergeAndCloseButtons() {
        PrActionsMockServer().use { server ->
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
                        isOffline = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_merge_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_button").assertIsNotEnabled()
            compose.onNodeWithTag("pr_close_button").assertIsNotEnabled()
            compose.onNodeWithTag("pr_actions_offline_notice").assertIsDisplayed()
        }
    }

    @Test
    fun expandedFileCardRendersColoredDiffRowsWithDualLineNumbers() {
        PrActionsMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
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

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_merge_button").fetchSemanticsNodes().isNotEmpty() &&
                    server.responsesSent.any { it.contains("/files") }
            }
            compose.waitUntil(10_000) {
                runCatching {
                    compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasText("GitHubPullRequestsScreen.kt"))
                    true
                }.getOrDefault(false)
            }
            compose.onNodeWithText("GitHubPullRequestsScreen.kt").performClick()
            compose.waitForIdle()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_diff_block").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasText("Verificações do commit"))
            compose.waitForIdle()

            compose.onNodeWithTag("pr_diff_block").assertIsDisplayed()
            compose.onNodeWithTag("pr_diff_horizontal_scroll").assertIsDisplayed()
            compose.onAllNodesWithTag("diff_row_hunk").assertCountEquals(1)
            compose.onAllNodesWithTag("diff_row_deletion").assertCountEquals(1)
            compose.onAllNodesWithTag("diff_row_addition").assertCountEquals(2)
            compose.onAllNodesWithTag("diff_row_context").assertCountEquals(1)
            compose.onNodeWithText("@@ -10,2 +10,3 @@", substring = true).assertIsDisplayed()
            compose.onNodeWithText("-oldCall()", substring = true).assertIsDisplayed()
            compose.onNodeWithText("+newCall()", substring = true).assertIsDisplayed()
        }
    }

    private data class RecordedRequest(
        val firstLine: String,
        val body: String,
    )

    private class PrActionsMockServer(
        private val initialState: String = "open",
        private val draft: Boolean = false,
        private val mergeable: Boolean = true,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        val responsesSent = CopyOnWriteArrayList<String>()
        private val sha = "a".repeat(40)

        @Volatile private var closed = false

        @Volatile private var currentState = initialState

        private val thread =
            Thread {
                while (!closed) {
                    val clientSocket =
                        try {
                            socket.accept()
                        } catch (_: Exception) {
                            break
                        }
                    clientSocket.use { handle(it) }
                }
            }.apply { isDaemon = true }

        init {
            thread.start()
        }

        fun client(): GitHubHttpClient = GitHubHttpClient(URI.create("http://127.0.0.1:${socket.localPort}/"))

        private fun handle(clientSocket: java.net.Socket) {
            val input = clientSocket.getInputStream()
            val firstLine = readLine(input) ?: return
            var contentLength = 0
            while (true) {
                val header = readLine(input) ?: break
                if (header.isEmpty()) break
                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            val bodyBytes = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val read = input.read(bodyBytes, offset, contentLength - offset)
                if (read <= 0) break
                offset += read
            }
            val body = String(bodyBytes, 0, offset, StandardCharsets.UTF_8)
            requests.add(RecordedRequest(firstLine, body))

            val (status, responseBody) =
                when {
                    firstLine.startsWith("PUT ") && firstLine.contains("/merge") -> {
                        200 to """{"sha":"$sha","merged":true,"message":"Pull Request successfully merged"}"""
                    }

                    firstLine.startsWith("PATCH ") -> {
                        currentState = if (body.contains("\"closed\"")) "closed" else "open"
                        200 to detailJson(currentState)
                    }

                    firstLine.contains("/files") -> {
                        200 to
                            """[{
                                "filename":"GitHubPullRequestsScreen.kt",
                                "status":"modified",
                                "additions":2,
                                "deletions":1,
                                "changes":3,
                                "patch":"@@ -10,2 +10,3 @@\n val keep = 1\n-oldCall()\n+newCall()\n+extraCall()"
                            }]"""
                    }

                    firstLine.contains("/check-runs") -> {
                        200 to """{"total_count":0,"check_runs":[]}"""
                    }

                    firstLine.contains("/status") -> {
                        200 to """{"sha":"$sha","state":"success","statuses":[]}"""
                    }

                    firstLine.contains("/comments") || firstLine.contains("/reviews") -> {
                        200 to "[]"
                    }

                    else -> {
                        200 to detailJson(currentState)
                    }
                }

            val bytes = responseBody.toByteArray(StandardCharsets.UTF_8)
            val response =
                "HTTP/1.1 $status OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
            clientSocket.getOutputStream().use { out ->
                out.write(response.toByteArray(StandardCharsets.UTF_8))
                out.write(bytes)
                out.flush()
            }
            responsesSent.add(firstLine)
        }

        private fun detailJson(state: String): String =
            """{
                "number": 42,
                "title": "Adicionar merge e diff colorido",
                "state": "$state",
                "merged_at": null,
                "draft": $draft,
                "mergeable": $mergeable,
                "mergeable_state": "clean",
                "user": { "login": "contributor" },
                "body": "Descrição do PR",
                "labels": [{ "name": "enhancement" }],
                "head": { "ref": "feature/pr-merge", "sha": "$sha", "repo": { "full_name": "playertwo1/controlegithub" } },
                "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
            }"""

        private fun readLine(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) return if (out.size() == 0) null else out.toString(StandardCharsets.UTF_8.name())
                if (b == '\n'.code) break
                if (b != '\r'.code) out.write(b)
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }

        override fun close() {
            closed = true
            runCatching { socket.close() }
        }
    }
}
