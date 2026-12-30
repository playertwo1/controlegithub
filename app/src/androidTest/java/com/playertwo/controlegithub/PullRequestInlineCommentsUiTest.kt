package com.playertwo.controlegithub

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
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

class PullRequestInlineCommentsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession() =
        GitHubSession(
            GitHubUser("maintainer", "https://github.com/maintainer"),
            SessionCredentials("fixture-token"),
        )

    private fun fixturePullRequest() =
        GitHubPullRequest(
            number = 142,
            title = "Adicionar comentários inline no diff",
            state = GitHubPullRequestState.OPEN,
            repository = "playertwo1/controlegithub",
            author = "mariana",
            labels = listOf("enhancement"),
            updatedAt = null,
        )

    @Test
    fun displaysFileThreadBadgeInlineThreadOutdatedSectionAndPostsCommentAndReply() {
        InlineCommentsMockServer().use { server ->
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
                runCatching {
                    compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasText("GitHubPullRequests.kt"))
                    true
                }.getOrDefault(false) &&
                    compose
                        .onAllNodesWithTag("pr_file_thread_count_GitHubPullRequests.kt", useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .isNotEmpty()
            }
            compose.onNodeWithText("2 comentários", useUnmergedTree = true).assertIsDisplayed()

            compose.onNodeWithText("GitHubPullRequests.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("inline_thread_701").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Considere usar per_page=100.", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("inline_thread_701"))
            compose.onNodeWithText("Considere usar per_page=100.", substring = true).assertIsDisplayed()

            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_file_outdated_toggle"))
            compose.onNodeWithTag("pr_file_outdated_toggle").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("inline_thread_702").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Comentário antigo após rebase.", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("inline_thread_702"))
            compose.onNodeWithText("Comentário antigo após rebase.", substring = true).assertIsDisplayed()

            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("diff_row_hunk"))
            compose.onNodeWithTag("diff_row_hunk").performClick()
            compose.waitForIdle()
            assertTrue(compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isEmpty())

            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("diff_row_addition"))
            compose.onNodeWithTag("diff_row_addition").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Comentar na linha 712").assertIsDisplayed()
            compose.onNodeWithText("GitHubPullRequests.kt · Direita (+712)").assertIsDisplayed()

            compose.onNodeWithTag("pr_inline_comment_submit").performScrollTo().performClick()
            compose.onNodeWithText("O comentário não pode ficar em branco.").assertIsDisplayed()

            compose.onNodeWithTag("pr_inline_comment_input").performTextInput("Novo comentário na linha")
            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.waitForIdle()
            compose.onNodeWithTag("pr_inline_comment_submit").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithText("Novo comentário na linha", substring = true).fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("inline_thread_reply_701"))
            compose.onNodeWithTag("inline_thread_reply_701").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_inline_comment_input").performTextInput("Ajustado para 100!")
            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.waitForIdle()
            compose.onNodeWithTag("pr_inline_comment_submit").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithText("Ajustado para 100!", substring = true).fetchSemanticsNodes().isNotEmpty()
            }

            val postRequests = server.requests.filter { it.firstLine.startsWith("POST /repos/") }
            assertEquals(2, postRequests.size)
            assertTrue(postRequests[0].firstLine.startsWith("POST /repos/playertwo1/controlegithub/pulls/142/comments "))
            assertTrue(postRequests[0].body.contains("\"side\":\"RIGHT\""))
            assertTrue(postRequests[0].body.contains("\"line\":712"))
            assertTrue(postRequests[1].firstLine.startsWith("POST /repos/playertwo1/controlegithub/pulls/142/comments/701/replies "))
        }
    }

    @Test
    fun offlineModeKeepsCachedInlineThreadsReadableAndBlocksWritesCleanly() {
        val cache = TestInlineCacheStore()
        val pr = fixturePullRequest()
        cache.put(
            accountLogin = "maintainer",
            resourceKey = GitHubPullRequestLoader.reviewCommentsPath(pr),
            payload =
                """
                [
                  {
                    "id": 701,
                    "path": "GitHubPullRequests.kt",
                    "line": 712,
                    "original_line": 712,
                    "side": "RIGHT",
                    "body": "Thread em cache offline.",
                    "user": { "login": "mariana" },
                    "created_at": "2026-12-16T10:00:00Z"
                  }
                ]
                """.trimIndent(),
            statusCode = 200,
        )

        InlineCommentsMockServer(failReviewComments = true).use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier,
                        client = server.client(),
                        session = fixtureSession(),
                        pullRequest = pr,
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = true,
                        cacheStore = cache,
                    )
                }
            }

            compose.waitUntil(10_000) {
                runCatching {
                    compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasText("GitHubPullRequests.kt"))
                    true
                }.getOrDefault(false)
            }
            compose.onNodeWithText("GitHubPullRequests.kt").performClick()
            compose.waitUntil(10_000) {
                runCatching {
                    compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("inline_thread_701"))
                    true
                }.getOrDefault(false) &&
                    compose.onAllNodesWithText("Thread em cache offline.", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Thread em cache offline.", substring = true).assertIsDisplayed()
            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("diff_row_addition"))
            compose.onNodeWithTag("diff_row_addition").performClick()
            compose.waitUntil(10_000) {
                runCatching {
                    compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_inline_offline_notice"))
                    true
                }.getOrDefault(false) &&
                    compose.onAllNodesWithTag("pr_inline_offline_notice").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isEmpty())
            assertTrue(server.requests.none { it.firstLine.startsWith("POST /repos/") })
        }
    }

    @Test
    fun wideFirstDiffSegmentRemainsHorizontallyScrollableWhenTrailingSegmentIsNarrow() {
        val tailMarker = "TAIL_MARKER_END"
        val wideLine =
            "+val veryLongConfigurationIdentifierForHorizontalScrollRegression = " +
                "\"${"segment0_payload_".repeat(8)}$tailMarker\""
        val patch =
            """
            @@ -10,2 +10,3 @@
            $wideLine
             val shortTrailingLine = true
            """.trimIndent()
        val anchor = DiffLineAnchor(line = 10, side = PullRequestDiffSide.RIGHT)
        val thread = fixtureInlineThread(id = 901L, path = "WideDiff.kt", line = 10)

        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                UnifiedDiffBlock(
                    patch = patch,
                    inlineState = UnifiedDiffInlineState(threadsByAnchor = mapOf(anchor to listOf(thread))),
                )
            }
        }

        compose.onNodeWithTag("pr_diff_horizontal_scroll").assertIsDisplayed()
        compose.onNodeWithTag("inline_thread_901").assertIsDisplayed()
        compose.onNodeWithTag("pr_diff_horizontal_scroll_1").assertIsDisplayed()

        val firstMaxScroll = horizontalScrollRange("pr_diff_horizontal_scroll").maxValue()
        val secondMaxScroll = horizontalScrollRange("pr_diff_horizontal_scroll_1").maxValue()
        assertTrue(
            "Segmento 0 largo deve manter alcance horizontal > 0, mas maxValue=$firstMaxScroll",
            firstMaxScroll > 0f,
        )
        assertEquals(0f, secondMaxScroll, 0.01f)

        compose
            .onNodeWithTag("pr_diff_horizontal_scroll")
            .performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy ->
                scrollBy(firstMaxScroll, 0f)
            }
        compose.waitForIdle()

        val scrolledFirstValue = horizontalScrollRange("pr_diff_horizontal_scroll").value()
        val secondValueAfterScroll = horizontalScrollRange("pr_diff_horizontal_scroll_1").value()
        assertTrue(
            "Scroll horizontal do segmento 0 deveria avançar, mas value=$scrolledFirstValue",
            scrolledFirstValue > 0f,
        )
        assertEquals(0f, secondValueAfterScroll, 0.01f)
        compose.onNodeWithText(tailMarker, substring = true).assertIsDisplayed()
    }

    @Test
    fun commentedLineStaysAboveTheRealSheet() {
        InlineCommentsMockServer().use { server ->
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
            openDiffLineInlineComposer()
            compose.waitForIdle()

            val line = compose.onNodeWithTag("diff_row_addition").fetchSemanticsNode().boundsInRoot
            val list = compose.onNodeWithTag("pr_detail_list").fetchSemanticsNode().boundsInRoot
            val limit = with(compose.density) { 96.dp.toPx() }
            assertTrue("linha em ${line.top}, lista em ${list.top}", line.height > 0f && line.top - list.top <= limit)
            val lineOnScreen = compose.onNodeWithTag("diff_row_addition").fetchSemanticsNode()
            val lineBottom = lineOnScreen.positionOnScreen.y + lineOnScreen.size.height
            // A marca da folha fica no contêiner do Material, que começa no topo da tela. A borda visível está acima do
            // título: 48 dp da alça e 12 dp de margem.
            val title = compose.onNodeWithTag("pr_inline_comment_title").fetchSemanticsNode()
            val sheetTop = title.positionOnScreen.y - with(compose.density) { 60.dp.toPx() }
            assertTrue("a linha termina em $lineBottom e a folha começa em $sheetTop", lineBottom <= sheetTop)
        }
    }

    @Test
    fun inlineComposerGuardsUnsavedDraftExposesHeadingAndClosesImmediatelyWhenBlank() {
        InlineCommentsMockServer().use { server ->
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

            openDiffLineInlineComposer()

            compose
                .onNodeWithTag("pr_inline_comment_title")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

            // Blank draft closes immediately without showing a discard dialog.
            compose.onNodeWithTag("pr_inline_comment_cancel").performScrollTo().performClick()
            compose.onNodeWithTag("pr_inline_comment_sheet").assertDoesNotExist()
            compose.onNodeWithTag("pr_inline_comment_discard_dialog").assertDoesNotExist()

            // Reopen, type text, and tap Cancel -> prompts for confirmation.
            compose.onNodeWithTag("diff_row_addition").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("pr_inline_comment_input").performTextInput("Rascunho não enviado")
            closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("pr_inline_comment_cancel").performScrollTo().performClick()

            compose.onNodeWithTag("pr_inline_comment_discard_dialog").assertIsDisplayed()
            compose.onNodeWithTag("pr_inline_comment_discard_cancel").performClick()
            compose.onNodeWithTag("pr_inline_comment_discard_dialog").assertDoesNotExist()
            compose.onNodeWithTag("pr_inline_comment_sheet").assertIsDisplayed()
            compose.onNodeWithTag("pr_inline_comment_input").assertTextContains("Rascunho não enviado")

            // Confirming discard closes both dialog and sheet.
            compose.onNodeWithTag("pr_inline_comment_cancel").performScrollTo().performClick()
            compose.onNodeWithTag("pr_inline_comment_discard_dialog").assertIsDisplayed()
            compose.onNodeWithTag("pr_inline_comment_discard_confirm").performClick()
            compose.onNodeWithTag("pr_inline_comment_discard_dialog").assertDoesNotExist()
            compose.onNodeWithTag("pr_inline_comment_sheet").assertDoesNotExist()
        }
    }

    @Test
    fun inlineComposerPreservesTargetBodyAndErrorAcrossStateRestoration() {
        InlineCommentsMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier,
                        client = client,
                        session = fixtureSession(),
                        pullRequest = fixturePullRequest(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = false,
                    )
                }
            }

            openDiffLineInlineComposer()
            compose.onNodeWithTag("pr_inline_comment_submit").performScrollTo().performClick()
            compose.onNodeWithText("O comentário não pode ficar em branco.").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Comentar na linha 712").assertIsDisplayed()
            compose.onNodeWithText("GitHubPullRequests.kt · Direita (+712)").assertIsDisplayed()
            compose.onNodeWithText("O comentário não pode ficar em branco.").assertIsDisplayed()

            compose.onNodeWithTag("pr_inline_comment_input").performTextInput("Draft preservado na rotação")
            closeSoftKeyboard()
            compose.waitForIdle()

            restorationTester.emulateSavedInstanceStateRestore()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Comentar na linha 712").assertIsDisplayed()
            compose.onNodeWithTag("pr_inline_comment_input").assertTextContains("Draft preservado na rotação")
        }
    }

    private fun openDiffLineInlineComposer() {
        compose.waitUntil(10_000) {
            runCatching {
                compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasText("GitHubPullRequests.kt"))
                true
            }.getOrDefault(false)
        }
        compose.onNodeWithText("GitHubPullRequests.kt").performClick()
        compose.waitUntil(10_000) {
            runCatching {
                compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("diff_row_addition"))
                true
            }.getOrDefault(false)
        }
        compose.onNodeWithTag("diff_row_addition").performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("pr_inline_comment_sheet").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun horizontalScrollRange(tag: String): ScrollAxisRange {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        return node.config[SemanticsProperties.HorizontalScrollAxisRange]
    }

    private fun fixtureInlineThread(
        id: Long,
        path: String,
        line: Int,
    ): PullRequestInlineThread =
        PullRequestInlineThread(
            rootCommentId = id,
            path = path,
            line = line,
            originalLine = line,
            side = PullRequestDiffSide.RIGHT,
            isOutdated = false,
            comments =
                listOf(
                    GitHubPullRequestReviewComment(
                        id = id,
                        path = path,
                        line = line,
                        originalLine = line,
                        side = PullRequestDiffSide.RIGHT,
                        body = "Comentário entre segmentos.",
                        author = "mariana",
                        createdAt = null,
                    ),
                ),
        )

    private data class RecordedRequest(
        val firstLine: String,
        val body: String,
    )

    private class InlineCommentsMockServer(
        private val failReviewComments: Boolean = false,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        private val sha = "a".repeat(40)

        @Volatile private var closed = false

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
            val bodyBytes =
                if (contentLength > 0) {
                    val buf = ByteArray(contentLength)
                    var offset = 0
                    while (offset < contentLength) {
                        val read = input.read(buf, offset, contentLength - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    buf
                } else {
                    ByteArray(0)
                }
            val body = String(bodyBytes, StandardCharsets.UTF_8)
            requests.add(RecordedRequest(firstLine, body))

            if (failReviewComments && firstLine.startsWith("GET /repos/playertwo1/controlegithub/pulls/142/comments")) {
                return
            }

            val (status, responseBody) = route(firstLine)
            val payload = responseBody.toByteArray(StandardCharsets.UTF_8)
            val response =
                buildString {
                    append("HTTP/1.1 $status OK\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${payload.size}\r\n")
                    append("Connection: close\r\n\r\n")
                }.toByteArray(StandardCharsets.UTF_8)
            val out = clientSocket.getOutputStream()
            out.write(response)
            out.write(payload)
            out.flush()
        }

        private fun route(firstLine: String): Pair<Int, String> =
            when {
                firstLine.startsWith("GET /repos/playertwo1/controlegithub/pulls/142 ") -> {
                    200 to
                        """
                        {
                          "number": 142,
                          "title": "Adicionar comentários inline no diff",
                          "state": "open",
                          "merged_at": null,
                          "draft": false,
                          "mergeable": true,
                          "mergeable_state": "clean",
                          "body": "Descrição do PR",
                          "user": { "login": "mariana" },
                          "labels": [],
                          "head": { "ref": "feat/inline", "sha": "$sha", "repo": { "full_name": "playertwo1/controlegithub" } },
                          "base": { "ref": "main", "repo": { "full_name": "playertwo1/controlegithub" } }
                        }
                        """.trimIndent()
                }

                firstLine.startsWith("GET /repos/playertwo1/controlegithub/pulls/142/files") -> {
                    200 to
                        """
                        [
                          {
                            "filename": "GitHubPullRequests.kt",
                            "status": "modified",
                            "additions": 1,
                            "deletions": 1,
                            "changes": 2,
                            "patch": "@@ -711,2 +711,2 @@\n val baseUrl = pr.baseUrl\n-val oldPath = \"/old\"\n+fun reviewCommentsPath(pr: GitHubPullRequest)"
                          }
                        ]
                        """.trimIndent()
                }

                firstLine.startsWith("GET /repos/playertwo1/controlegithub/pulls/142/comments") -> {
                    200 to
                        """
                        [
                          {
                            "id": 701,
                            "path": "GitHubPullRequests.kt",
                            "line": 712,
                            "original_line": 712,
                            "side": "RIGHT",
                            "body": "Considere usar per_page=100.",
                            "user": { "login": "mariana" },
                            "created_at": "2026-12-16T10:00:00Z"
                          },
                          {
                            "id": 702,
                            "path": "GitHubPullRequests.kt",
                            "line": null,
                            "original_line": 690,
                            "side": "LEFT",
                            "body": "Comentário antigo após rebase.",
                            "user": { "login": "ana" },
                            "created_at": "2026-12-16T09:00:00Z"
                          }
                        ]
                        """.trimIndent()
                }

                firstLine.startsWith("POST /repos/playertwo1/controlegithub/pulls/142/comments/701/replies") -> {
                    201 to
                        """
                        {
                          "id": 704,
                          "path": "GitHubPullRequests.kt",
                          "line": 712,
                          "original_line": 712,
                          "side": "RIGHT",
                          "body": "Ajustado para 100!",
                          "user": { "login": "maintainer" },
                          "created_at": "2026-12-16T10:20:00Z",
                          "in_reply_to_id": 701
                        }
                        """.trimIndent()
                }

                firstLine.startsWith("POST /repos/playertwo1/controlegithub/pulls/142/comments") -> {
                    201 to
                        """
                        {
                          "id": 703,
                          "path": "GitHubPullRequests.kt",
                          "line": 712,
                          "original_line": 712,
                          "side": "RIGHT",
                          "body": "Novo comentário na linha",
                          "user": { "login": "maintainer" },
                          "created_at": "2026-12-16T10:15:00Z"
                        }
                        """.trimIndent()
                }

                firstLine.contains("/check-runs") -> {
                    200 to """{"total_count":0,"check_runs":[]}"""
                }

                firstLine.contains("/status") -> {
                    200 to """{"sha":"$sha","state":"success","statuses":[]}"""
                }

                else -> {
                    200 to "[]"
                }
            }

        private fun readLine(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) return if (out.size() == 0) null else out.toString("UTF-8")
                if (b == '\n'.code) break
                if (b != '\r'.code) out.write(b)
            }
            return out.toString("UTF-8")
        }

        override fun close() {
            closed = true
            runCatching { socket.close() }
        }
    }

    private class TestInlineCacheStore : GitHubCacheStore {
        private val entries = LinkedHashMap<Pair<String, String>, CachedResponse>()

        override fun get(
            accountLogin: String,
            resourceKey: String,
        ): CachedResponse? = entries[accountLogin.lowercase() to resourceKey]

        override fun put(
            accountLogin: String,
            resourceKey: String,
            payload: String,
            statusCode: Int,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            val now = System.currentTimeMillis()
            entries[accountLogin.lowercase() to resourceKey] =
                CachedResponse(
                    accountLogin = accountLogin.lowercase(),
                    resourceKey = resourceKey,
                    payload = payload,
                    statusCode = statusCode,
                    createdAtMillis = now,
                    expiresAtMillis = now + ttlMillis,
                    etag = etag,
                )
            return true
        }

        override fun updateTimestamp(
            accountLogin: String,
            resourceKey: String,
            revalidatedAtMillis: Long,
            ttlMillis: Long,
            etag: String?,
        ): Boolean = false

        override fun clear(accountLogin: String): Boolean {
            entries.keys.removeIf { it.first == accountLogin.lowercase() }
            return true
        }

        override fun clearAll(): Boolean {
            entries.clear()
            return true
        }
    }
}
