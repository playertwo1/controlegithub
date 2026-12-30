package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.closeSoftKeyboard
import org.junit.Assert.assertEquals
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class PullRequestMergeAndDiffUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val enabledMergeButton = hasTestTag("pr_merge_button") and isEnabled()

    private fun fixtureSession(isOffline: Boolean = false) =
        GitHubSession(
            GitHubUser("maintainer", "https://github.com/maintainer"),
            SessionCredentials("fixture-token"),
            isOffline = isOffline,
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
                compose.onAllNodes(enabledMergeButton).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_button").performClick()
            compose.onNodeWithTag("merge_risk_dialog").assertDoesNotExist()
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
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_diff_block"))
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

    @Test
    fun blockedMergeableStateDisablesMergeButtonAndShowsBlockerStatus() {
        PrActionsMockServer(readiness = MergeReadinessFixture(gitHubState = "BLOCKED")).use { server ->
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
                compose.onAllNodesWithTag("pr_merge_blocker_status").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_readiness_card").assertIsDisplayed()
            compose.onNodeWithTag("pr_merge_button").assertIsNotEnabled()
            compose.onNodeWithTag("pr_close_button").assertIsEnabled()
            compose.onNodeWithTag("pr_merge_blocker_status").assertIsDisplayed()
            compose
                .onNodeWithText("Não foi possível confirmar: O GitHub bloqueia o merge por outra regra da branch.")
                .assertIsDisplayed()
        }
    }

    @Test
    fun mergeDoesNotIssueSecondRequestToPaginatedSubLists() {
        PrActionsMockServer(paginateSubLists = true).use { server ->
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
                compose.onAllNodes(enabledMergeButton).fetchSemanticsNodes().isNotEmpty() &&
                    subListEndpoints.all { path -> server.responsesSent.any { it.contains(path) } }
            }
            compose.onNodeWithTag("pr_merge_button").assertIsEnabled().performClick()
            compose.onNodeWithTag("pr_merge_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Mesclado", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            subListEndpoints.forEach { path ->
                assertEquals(
                    "Expected exactly 1 request to $path",
                    1,
                    server.requests.count { it.firstLine.contains(path) },
                )
            }
        }
    }

    @Test
    fun closeAndReopenDoNotIssueSecondRequestToPaginatedSubLists() {
        PrActionsMockServer(initialState = "open", paginateSubLists = true).use { server ->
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
                compose.onAllNodesWithTag("pr_close_button").fetchSemanticsNodes().isNotEmpty() &&
                    subListEndpoints.all { path -> server.responsesSent.any { it.contains(path) } }
            }
            compose.onNodeWithTag("pr_close_button").performClick()
            compose.onNodeWithTag("pr_state_confirm_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_reopen_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("pr_reopen_button").performClick()
            compose.onNodeWithTag("pr_state_confirm_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_merge_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            subListEndpoints.forEach { path ->
                assertEquals(
                    "Expected exactly 1 request to $path",
                    1,
                    server.requests.count { it.firstLine.contains(path) },
                )
            }
        }
    }

    @Test
    fun mergeAndStateDialogsSurviveConfigurationChanges() {
        PrActionsMockServer().use { server ->
            val restoration = StateRestorationTester(compose)
            restoration.setContent {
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
                compose.onAllNodes(enabledMergeButton).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_button").performClick()
            compose.onNodeWithTag("pr_merge_commit_title").performTextInput("feat: manter diálogo")
            closeSoftKeyboard()
            compose.waitForIdle()

            restoration.emulateSavedInstanceStateRestore()
            // A leitura recomeça depois de girar: só com os mesmos riscos a confirmação continua valendo.
            compose.waitUntil(10_000) {
                compose
                    .onAllNodes(hasTestTag("pr_merge_confirm_button") and isEnabled())
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_commit_title").assertTextContains("feat: manter diálogo")
            compose.onNodeWithTag("pr_merge_dismiss_button").performClick()

            compose.onNodeWithTag("pr_close_button").performClick()
            compose.onNodeWithText("Fechar pull request?").assertIsDisplayed()
            restoration.emulateSavedInstanceStateRestore()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fechar pull request?").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test
    fun commentAndReviewControlsDisabledWhilePrMutationIsInFlight() {
        val mergeGate = CountDownLatch(1)
        PrActionsMockServer(mergeGate = mergeGate).use { server ->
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
                compose.onAllNodes(enabledMergeButton).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_merge_button").performClick()
            compose.onNodeWithTag("pr_merge_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_merge_progress").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_comment_input"))
            compose.onNodeWithTag("pr_comment_input").assertIsNotEnabled()
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_comment_submit_button"))
            compose.onNodeWithTag("pr_comment_submit_button").assertIsNotEnabled()
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_review_event_approve"))
            compose.onNodeWithTag("pr_review_event_approve").assertIsNotEnabled()
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_review_input"))
            compose.onNodeWithTag("pr_review_input").assertIsNotEnabled()
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_review_submit_button"))
            compose.onNodeWithTag("pr_review_submit_button").assertIsNotEnabled()
            mergeGate.countDown()
        }
    }

    @Test
    fun effectiveOfflineFromSessionBlocksCommentAndReviewForms() {
        PrActionsMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier,
                        client = server.client(),
                        session = fixtureSession(isOffline = true),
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
            compose.onNodeWithTag("pr_merge_button").assertIsNotEnabled()
            compose.onNodeWithTag("pr_close_button").assertIsNotEnabled()
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_comment_offline_banner"))
            compose.onNodeWithTag("pr_comment_offline_banner").assertIsDisplayed()
            compose.onAllNodesWithTag("pr_comment_submit_button").assertCountEquals(0)
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_review_offline_banner"))
            compose.onNodeWithTag("pr_review_offline_banner").assertIsDisplayed()
            compose.onAllNodesWithTag("pr_review_submit_button").assertCountEquals(0)
        }
    }

    @Test
    fun pagedLoadMoreButtonFillsWidthAndShowsCompactSpinnerWhenLoading() {
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                Box(Modifier.width(320.dp)) {
                    PagedLoadMoreButton(
                        label = "Carregar mais itens",
                        loading = true,
                        onClick = {},
                        modifier = Modifier.testTag("paged_load_more_test"),
                    )
                }
            }
        }

        compose
            .onNodeWithTag("paged_load_more_test")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertWidthIsEqualTo(320.dp)
        compose
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertIsDisplayed()
            .assertWidthIsEqualTo(18.dp)
            .assertHeightIsEqualTo(18.dp)
    }

    private val subListEndpoints =
        listOf(
            "/files",
            "/check-runs",
            "/status",
            "/issues/42/comments",
            "/pulls/42/comments",
            "/reviews",
        )

    internal data class RecordedRequest(
        val firstLine: String,
        val body: String,
    )

    internal class PrActionsMockServer(
        private val initialState: String = "open",
        private val draft: Boolean = false,
        private val mergeable: Boolean = true,
        private val mergeableState: String = "clean",
        private val paginateSubLists: Boolean = false,
        private val mergeGate: CountDownLatch? = null,
        private val readiness: MergeReadinessFixture = MergeReadinessFixture(),
        private val readingGate: CountDownLatch? = null,
        private val mergeStatus: Int = 200,
        /** Responde pela consulta enviada, quando a mesma tela lê vários PRs. */
        private val graphQl: (String) -> Pair<Int, String>? = { null },
        private val onWrite: (String) -> Unit = {},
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
                    clientSocket.serve { handle(it) }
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
            if (firstLine.startsWith("PUT ")) onWrite(firstLine)

            if (firstLine.startsWith("POST /graphql")) readingGate?.await(30, TimeUnit.SECONDS)
            val (status, responseBody) =
                body.takeIf { firstLine.startsWith("POST /graphql") }?.let(graphQl) ?: readiness.respond(firstLine) ?: when {
                    firstLine.contains("/update-branch") -> {
                        202 to """{"message":"Updating pull request branch."}"""
                    }

                    firstLine.startsWith("PUT ") && firstLine.contains("/merge") -> {
                        mergeGate?.await(30, TimeUnit.SECONDS)
                        mergeStatus to """{"sha":"$sha","merged":true,"message":"Pull Request successfully merged"}"""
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

            val linkHeader =
                if (
                    paginateSubLists &&
                    firstLine.startsWith("GET ") &&
                    listOf("/files", "/check-runs", "/status", "/comments", "/reviews").any(firstLine::contains) &&
                    !firstLine.contains("page=2")
                ) {
                    val path = firstLine.substringAfter("GET ").substringBefore(" ").substringBefore("?")
                    "Link: <http://127.0.0.1:${socket.localPort}$path?page=2>; rel=\"next\"\r\n"
                } else {
                    ""
                }
            val bytes = responseBody.toByteArray(StandardCharsets.UTF_8)
            val response =
                "HTTP/1.1 $status OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    linkHeader +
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
                "mergeable_state": "$mergeableState",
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
