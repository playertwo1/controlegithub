package com.playertwo.controlegithub

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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

class CommentActionsAndReactionsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession() =
        GitHubSession(
            GitHubUser("fixture-user", "https://github.com/fixture-user"),
            SessionCredentials("fixture-token"),
        )

    private fun fixtureIssue() =
        GitHubIssue(
            number = 18,
            title = "Fixture issue",
            state = GitHubIssueState.OPEN,
            repository = "fixture-owner/fixture-repo",
            author = "fixture-author",
            assignees = emptyList(),
            labels = listOf("bug"),
            updatedAt = null,
        )

    @Test
    fun overflowMenuIsAuthorGatedAndEditUpdatesComment() {
        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = server.client(),
                    session = fixtureSession(),
                    issue = fixtureIssue(),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_menu_101").fetchSemanticsNodes().isNotEmpty()
            }

            // Own comment (case-insensitive match Fixture-User == fixture-user) has overflow menu
            compose.onNodeWithTag("comment_menu_101").assertIsDisplayed()
            // Other user's comment hides overflow menu
            assertTrue(compose.onAllNodesWithTag("comment_menu_102").fetchSemanticsNodes().isEmpty())

            // Edit own comment via bottom sheet
            compose.onNodeWithTag("comment_menu_101").performScrollTo().performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_input").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("comment_edit_input").performTextClearance()
            compose.onNodeWithTag("comment_edit_input").performTextInput("Comentario editado com sucesso")
            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.onNodeWithTag("comment_edit_save").performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.firstLine.startsWith("PATCH /repos/fixture-owner/fixture-repo/issues/comments/101") } &&
                    compose.onAllNodesWithText("Comentario editado com sucesso").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test
    fun deleteOwnCommentRequiresConfirmationAndRemovesCard() {
        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = server.client(),
                    session = fixtureSession(),
                    issue = fixtureIssue(),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_menu_101").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("comment_menu_101").performScrollTo().performClick()
            compose.onNodeWithTag("comment_delete_action_101").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_delete_dialog").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("comment_delete_confirm").performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.firstLine.startsWith("DELETE /repos/fixture-owner/fixture-repo/issues/comments/101") } &&
                    compose.onAllNodesWithText("Meu comentario original").fetchSemanticsNodes().isEmpty()
            }
        }
    }

    @Test
    fun reactionPickerAddsChipAndTappingChipRemovesReaction() {
        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = server.client(),
                    session = fixtureSession(),
                    issue = fixtureIssue(),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_reaction_chip_102_+1").fetchSemanticsNodes().isNotEmpty()
            }

            // Add rocket reaction via picker
            compose.onNodeWithTag("comment_reaction_add_102").performScrollTo().performClick()
            compose.onNodeWithTag("comment_reaction_option_102_rocket").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_reaction_chip_102_rocket").fetchSemanticsNodes().isNotEmpty()
            }

            // Toggle rocket reaction off by tapping its chip
            compose.onNodeWithTag("comment_reaction_chip_102_rocket").performScrollTo().performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.firstLine.startsWith("DELETE /repos/fixture-owner/fixture-repo/issues/comments/102/reactions/7001") } &&
                    compose.onAllNodesWithTag("comment_reaction_chip_102_rocket").fetchSemanticsNodes().isEmpty()
            }
        }
    }

    @Test
    fun commentEditSheetDismissGuardsUnsavedChangesAndClosesImmediatelyWhenUnchanged() {
        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CommentActionsAndReactions(
                        comment = fixtureCommentCardState(),
                        context = fixtureCommentContext(server.client()),
                        onCommentUpdated = {},
                        onCommentDeleted = {},
                        onReactionsChanged = { _, _ -> },
                    )
                }
            }

            compose.onNodeWithTag("comment_menu_101").performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()
            compose.onNodeWithTag("comment_edit_sheet").assertIsDisplayed()

            // Dismissing with unchanged text closes immediately without a discard dialog.
            compose.onNodeWithTag("comment_edit_cancel").performClick()
            compose.onNodeWithTag("comment_edit_sheet").assertDoesNotExist()
            compose.onNodeWithTag("comment_edit_discard_dialog").assertDoesNotExist()

            // Reopen, edit text, and attempt to dismiss -> opens discard confirmation dialog.
            compose.onNodeWithTag("comment_menu_101").performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()
            compose.onNodeWithTag("comment_edit_input").performTextClearance()
            compose.onNodeWithTag("comment_edit_input").performTextInput("Rascunho alterado")
            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.onNodeWithTag("comment_edit_cancel").performClick()

            compose.onNodeWithTag("comment_edit_discard_dialog").assertIsDisplayed()
            compose.onNodeWithTag("comment_edit_discard_cancel").performClick()
            compose.onNodeWithTag("comment_edit_discard_dialog").assertDoesNotExist()
            compose.onNodeWithTag("comment_edit_sheet").assertIsDisplayed()
            compose.onNodeWithTag("comment_edit_input").assertTextContains("Rascunho alterado")

            // Confirming discard closes both the dialog and the edit sheet.
            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.onNodeWithTag("comment_edit_cancel").performClick()
            compose.onNodeWithTag("comment_edit_discard_dialog").assertIsDisplayed()
            compose.onNodeWithTag("comment_edit_discard_confirm").performClick()
            compose.onNodeWithTag("comment_edit_discard_dialog").assertDoesNotExist()
            compose.onNodeWithTag("comment_edit_sheet").assertDoesNotExist()
        }
    }

    @Test
    fun commentEditSheetTitleExposesHeadingAndDeleteConfirmUsesErrorColors() {
        var expectedError: Color? = null
        var expectedOnError: Color? = null
        var deleteConfirmColors: ButtonColors? = null

        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    expectedError = MaterialTheme.colorScheme.error
                    expectedOnError = MaterialTheme.colorScheme.onError
                    deleteConfirmColors = commentDeleteConfirmButtonColors()
                    CommentActionsAndReactions(
                        comment = fixtureCommentCardState(),
                        context = fixtureCommentContext(server.client()),
                        onCommentUpdated = {},
                        onCommentDeleted = {},
                        onReactionsChanged = { _, _ -> },
                    )
                }
            }

            compose.onNodeWithTag("comment_menu_101").performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()
            compose
                .onNodeWithTag("comment_edit_title")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

            compose.onNodeWithTag("comment_edit_cancel").performClick()
            compose.onNodeWithTag("comment_menu_101").performClick()
            compose.onNodeWithTag("comment_delete_action_101").performClick()
            compose.onNodeWithTag("comment_delete_dialog").assertIsDisplayed()
            compose.onNodeWithTag("comment_delete_confirm").assertIsDisplayed()

            assertEquals(expectedError, deleteConfirmColors?.containerColor)
            assertEquals(expectedOnError, deleteConfirmColors?.contentColor)
        }
    }

    @Test
    fun commentActionsPreservesEditSheetInputAndErrorsAcrossStateRestoration() {
        CommentLifecycleMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CommentActionsAndReactions(
                        comment = fixtureCommentCardState(),
                        context = fixtureCommentContext(client),
                        onCommentUpdated = {},
                        onCommentDeleted = {},
                        onReactionsChanged = { _, _ -> },
                    )
                }
            }

            compose.onNodeWithTag("comment_menu_101").performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()
            compose.onNodeWithTag("comment_edit_input").performTextClearance()
            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.onNodeWithTag("comment_edit_save").performClick()
            compose.onNodeWithText("O comentário não pode ficar em branco.").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.onNodeWithTag("comment_edit_sheet").assertIsDisplayed()
            compose.onNodeWithText("O comentário não pode ficar em branco.").assertIsDisplayed()

            compose.onNodeWithTag("comment_edit_input").performTextInput("Texto preservado na rotacao")
            restorationTester.emulateSavedInstanceStateRestore()

            compose.onNodeWithTag("comment_edit_sheet").assertIsDisplayed()
            compose.onNodeWithTag("comment_edit_input").assertTextContains("Texto preservado na rotacao")
        }
    }

    @Test
    fun commentActionsPreservesDeleteDialogAndActionErrorAcrossStateRestoration() {
        CommentLifecycleMockServer(deleteStatus = 403).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CommentActionsAndReactions(
                        comment = fixtureCommentCardState(),
                        context = fixtureCommentContext(client),
                        onCommentUpdated = {},
                        onCommentDeleted = {},
                        onReactionsChanged = { _, _ -> },
                    )
                }
            }

            compose.onNodeWithTag("comment_menu_101").performClick()
            compose.onNodeWithTag("comment_delete_action_101").performClick()
            compose.onNodeWithTag("comment_delete_dialog").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()
            compose.onNodeWithTag("comment_delete_dialog").assertIsDisplayed()

            compose.onNodeWithTag("comment_delete_confirm").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_action_error_101").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()
            compose.onNodeWithTag("comment_action_error_101").assertIsDisplayed()
        }
    }

    private fun fixtureCommentCardState() =
        CommentCardState(
            commentId = 101L,
            author = "Fixture-User",
            body = "Meu comentario original",
            reactions = CommentReactionCounts(),
            userReactions = emptySet(),
        )

    private fun fixtureCommentContext(client: GitHubHttpClient) =
        CommentActionContext(
            client = client,
            accessToken = "fixture-token",
            repository = "fixture-owner/fixture-repo",
            currentUserLogin = "fixture-user",
            isOffline = false,
            reactionCache = CommentReactionCache(),
        )

    private data class CapturedRequest(
        val firstLine: String,
        val body: String,
    )

    private class CommentLifecycleMockServer(
        private val deleteStatus: Int = 204,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<CapturedRequest>()

        @Volatile
        private var closed = false

        private val thread =
            Thread {
                while (!closed) {
                    val client =
                        try {
                            socket.accept()
                        } catch (_: Exception) {
                            break
                        }
                    Thread { handle(client) }.start()
                }
            }.apply { start() }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:${socket.localPort}/"),
                connectTimeoutMillis = 5_000,
                readTimeoutMillis = 5_000,
            )

        private fun handle(client: java.net.Socket) {
            client.serve { conn ->
                val input = conn.getInputStream()
                val firstLine = readLine(input) ?: return
                var contentLength = 0
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                val bodyBytes = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val read = input.read(bodyBytes, offset, contentLength - offset)
                    if (read <= 0) break
                    offset += read
                }
                val body = String(bodyBytes, StandardCharsets.UTF_8)
                requests.add(CapturedRequest(firstLine, body))

                val (status, responseBody) = route(firstLine, body)
                val out = conn.getOutputStream()
                val bytes = responseBody.toByteArray(Charsets.UTF_8)
                val header =
                    "HTTP/1.1 $status\r\n" +
                        "Content-Type: application/json\r\n" +
                        "Content-Length: ${bytes.size}\r\n" +
                        "Connection: close\r\n\r\n"
                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                if (bytes.isNotEmpty()) out.write(bytes)
                out.flush()
            }
        }

        private fun route(
            firstLine: String,
            body: String,
        ): Pair<String, String> =
            when {
                firstLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18 ") -> {
                    "200 OK" to
                        """
                        {
                          "number": 18,
                          "title": "Fixture issue",
                          "state": "open",
                          "html_url": "https://github.com/fixture-owner/fixture-repo/issues/18",
                          "user": {"login": "fixture-author"},
                          "body": "Issue body",
                          "labels": [{"name": "bug"}],
                          "assignees": []
                        }
                        """.trimIndent()
                }

                firstLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18/comments") -> {
                    "200 OK" to
                        """
                        [
                          {
                            "id": 101,
                            "user": {"login": "Fixture-User"},
                            "body": "Meu comentario original",
                            "created_at": "2026-01-10T10:00:00Z",
                            "reactions": {}
                          },
                          {
                            "id": 102,
                            "user": {"login": "other-user"},
                            "body": "Comentario de outro usuario",
                            "created_at": "2026-01-10T11:00:00Z",
                            "reactions": {"+1": 2}
                          }
                        ]
                        """.trimIndent()
                }

                firstLine.startsWith("PATCH /repos/fixture-owner/fixture-repo/issues/comments/101") -> {
                    val updated =
                        if (body.contains("Comentario editado com sucesso")) {
                            "Comentario editado com sucesso"
                        } else {
                            "Atualizado"
                        }
                    "200 OK" to
                        """
                        {
                          "id": 101,
                          "user": {"login": "Fixture-User"},
                          "body": "$updated",
                          "created_at": "2026-01-10T10:00:00Z",
                          "reactions": {}
                        }
                        """.trimIndent()
                }

                firstLine.startsWith("DELETE /repos/fixture-owner/fixture-repo/issues/comments/101 ") -> {
                    if (deleteStatus == 204) {
                        "204 No Content" to ""
                    } else {
                        "$deleteStatus Forbidden" to """{"message":"Forbidden"}"""
                    }
                }

                firstLine.startsWith("POST /repos/fixture-owner/fixture-repo/issues/comments/102/reactions") -> {
                    "201 Created" to """{"id": 7001, "content": "rocket", "user": {"login": "fixture-user"}}"""
                }

                firstLine.startsWith("DELETE /repos/fixture-owner/fixture-repo/issues/comments/102/reactions/7001") -> {
                    "204 No Content" to ""
                }

                firstLine.startsWith("GET /repos/fixture-owner/fixture-repo/collaborators") -> {
                    "200 OK" to "[]"
                }

                else -> {
                    "404 Not Found" to """{"message":"Not Found"}"""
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
            thread.join(2_000)
        }
    }
}
