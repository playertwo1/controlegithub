package com.playertwo.controlegithub

import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun editCommentCleanDismissSkipsDialogAndTitleIsAccessibleHeading() {
        val store = MemoryMarkdownDraftStore()
        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                CompositionLocalProvider(LocalMarkdownDraftStore provides store) {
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
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_menu_101").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("comment_menu_101").performScrollTo().performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_title").fetchSemanticsNodes().isNotEmpty()
            }

            compose
                .onNodeWithTag("comment_edit_title")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

            compose.onNodeWithTag("comment_edit_cancel").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_sheet").fetchSemanticsNodes().isEmpty()
            }
            compose.onAllNodesWithTag("comment_edit_discard_dialog").assertCountEquals(0)
        }
    }

    @Test
    fun editCommentDirtyDismissPromptsPersistsAndClearsDraftOnDiscard() {
        val store = MemoryMarkdownDraftStore()
        val draftKey = commentEditDraftKey("fixture-user", "fixture-owner/fixture-repo", 101L)
        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                CompositionLocalProvider(LocalMarkdownDraftStore provides store) {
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
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_menu_101").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("comment_menu_101").performScrollTo().performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_input").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("comment_edit_input").performTextClearance()
            compose.onNodeWithTag("comment_edit_input").performTextInput("Rascunho alterado")
            compose.waitUntil(10_000) { runBlocking { store.load(draftKey) } == "Rascunho alterado" }

            compose.onNodeWithTag("comment_edit_cancel").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_discard_dialog").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("comment_edit_discard_cancel").performClick()
            compose.onNodeWithTag("comment_edit_input").assertTextContains("Rascunho alterado")

            compose.onNodeWithTag("comment_edit_cancel").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_discard_confirm").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("comment_edit_discard_confirm").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_sheet").fetchSemanticsNodes().isEmpty() &&
                    runBlocking { store.load(draftKey) } == null
            }
            assertNull(runBlocking { store.load(draftKey) })
        }
    }

    @Test
    fun editCommentSaveClearsDraftAndDeleteConfirmUsesErrorColors() {
        val store = MemoryMarkdownDraftStore()
        val draftKey = commentEditDraftKey("fixture-user", "fixture-owner/fixture-repo", 101L)
        var scheme: ColorScheme? = null
        var deleteColors: ButtonColors? = null

        CommentLifecycleMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    scheme = MaterialTheme.colorScheme
                    deleteColors = commentDeleteConfirmButtonColors()
                    CompositionLocalProvider(LocalMarkdownDraftStore provides store) {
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
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_menu_101").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("comment_menu_101").performScrollTo().performClick()
            compose.onNodeWithTag("comment_edit_action_101").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_input").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("comment_edit_input").performTextClearance()
            compose.onNodeWithTag("comment_edit_input").performTextInput("Comentario editado com sucesso")
            compose.waitUntil(10_000) {
                runBlocking { store.load(draftKey) } == "Comentario editado com sucesso"
            }
            compose.onNodeWithTag("comment_edit_save").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("comment_edit_sheet").fetchSemanticsNodes().isEmpty() &&
                    runBlocking { store.load(draftKey) } == null
            }
            assertNull(runBlocking { store.load(draftKey) })

            val colorScheme = requireNotNull(scheme)
            assertNotNull(deleteColors)
            assertEquals(colorScheme.error, deleteColors?.containerColor)
            assertEquals(colorScheme.onError, deleteColors?.contentColor)
        }
    }

    private data class CapturedRequest(
        val firstLine: String,
        val body: String,
    )

    private class CommentLifecycleMockServer : AutoCloseable {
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
            client.use { conn ->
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
                    "204 No Content" to ""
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
