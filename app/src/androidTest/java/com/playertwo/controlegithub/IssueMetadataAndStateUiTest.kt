package com.playertwo.controlegithub

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.espresso.Espresso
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

class IssueMetadataAndStateUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession() =
        GitHubSession(
            GitHubUser("fixture-user", "https://github.com/fixture-user"),
            SessionCredentials("fixture-token"),
        )

    private fun fixtureIssue(state: GitHubIssueState = GitHubIssueState.OPEN) =
        GitHubIssue(
            number = 18,
            title = "Fixture issue one",
            state = state,
            repository = "fixture-owner/fixture-repo",
            author = "fixture-author",
            assignees = listOf("dev1"),
            labels = listOf("bug"),
            updatedAt = null,
        )

    @Test
    fun closeIssueSuccessSendsPatchAndUpdatesUiToClosed() {
        StateMockServer().use { server ->
            val client = server.client()

            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = client,
                    session = fixtureSession(),
                    issue = fixtureIssue(GitHubIssueState.OPEN),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_close_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_close_button").performClick()
            compose.onNodeWithText("Fechar issue?").assertIsDisplayed()
            compose.onNodeWithTag("issue_state_confirm_button").performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.firstLine.startsWith("PATCH") } &&
                    compose.onAllNodesWithTag("issue_reopen_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("fixture-owner/fixture-repo · #18 · Fechada").assertIsDisplayed()

            val patch = server.requests.first { it.firstLine.startsWith("PATCH") }
            assertTrue(patch.body.contains("\"state\":\"closed\""))
            assertEquals("Bearer fixture-token", patch.authHeader)
        }
    }

    @Test
    fun reopenIssueSuccessSendsPatchAndUpdatesUiToOpen() {
        StateMockServer(initialState = GitHubIssueState.CLOSED).use { server ->
            val client = server.client()

            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = client,
                    session = fixtureSession(),
                    issue = fixtureIssue(GitHubIssueState.CLOSED),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_reopen_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_reopen_button").performClick()
            compose.onNodeWithText("Reabrir issue?").assertIsDisplayed()
            compose.onNodeWithTag("issue_state_confirm_button").performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.firstLine.startsWith("PATCH") } &&
                    compose.onAllNodesWithTag("issue_close_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("fixture-owner/fixture-repo · #18 · Aberta").assertIsDisplayed()

            val patch = server.requests.first { it.firstLine.startsWith("PATCH") }
            assertTrue(patch.body.contains("\"state\":\"open\""))
        }
    }

    @Test
    fun editIssueMetadataUpdatesLabelsAndAssignees() {
        StateMockServer().use { server ->
            val client = server.client()

            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = client,
                    session = fixtureSession(),
                    issue = fixtureIssue(),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_edit_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_edit_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_edit_labels_picker_button").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("issue_edit_assignees_picker_button").fetchSemanticsNodes().isNotEmpty()
            }

            // Raw comma-separated text inputs must be removed
            compose.onAllNodesWithTag("issue_edit_labels_input").assertCountEquals(0)
            compose.onAllNodesWithTag("issue_edit_assignees_input").assertCountEquals(0)

            // Remove existing "bug" label via chip and select "enhancement" + "ui" via picker
            compose.onNodeWithTag("issue_edit_label_chip_bug").performScrollTo().performClick()
            compose.onNodeWithTag("issue_edit_labels_picker_button").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("issue_edit_labels_picker_option_enhancement")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_labels_picker_search_input").performTextInput("enh")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("issue_edit_labels_picker_option_enhancement").performClick()
            compose.onNodeWithTag("issue_edit_labels_picker_search_input").performTextClearance()
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("issue_edit_labels_picker_option_ui").performClick()
            compose.onNodeWithTag("issue_edit_labels_picker_done_button").performClick()

            // Remove existing "dev1" assignee and pick "alice" + "bob"
            compose.onNodeWithTag("issue_edit_assignee_chip_dev1").performScrollTo().performClick()
            compose.onNodeWithTag("issue_edit_assignees_picker_button").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("issue_edit_assignees_picker_option_alice")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_assignees_picker_option_alice").performClick()
            compose.onNodeWithTag("issue_edit_assignees_picker_option_bob").performClick()
            compose.onNodeWithTag("issue_edit_assignees_picker_done_button").performClick()

            compose.onNodeWithTag("issue_edit_save_button").performScrollTo().performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.firstLine.startsWith("PATCH") } &&
                    compose.onAllNodesWithTag("issue_assignees_text").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_assignees_text").assertTextContains("Responsáveis: @alice, @bob")
            compose.onNodeWithTag("issue_labels_text").assertTextContains("Rótulos: enhancement · ui")

            val patch = server.requests.first { it.firstLine.startsWith("PATCH") }
            assertTrue(patch.body.contains("\"labels\":[\"enhancement\",\"ui\"]"))
            assertTrue(patch.body.contains("\"assignees\":[\"alice\",\"bob\"]"))
        }
    }

    @Test
    fun editIssueMetadataFailureShowsRetryWithoutBlockingSave() {
        StateMockServer(labelsStatus = 500).use { server ->
            val client = server.client()

            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = client,
                    session = fixtureSession(),
                    issue = fixtureIssue(),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_edit_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_edit_labels_picker_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_labels_picker_button").performScrollTo().performClick()

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("issue_edit_labels_picker_retry_button")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_labels_picker_done_button").performClick()

            compose.onNodeWithTag("issue_edit_labels_inline_retry").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("issue_edit_save_button").performScrollTo().assertIsEnabled()
        }
    }

    @Test
    fun permissionForbidden403DisplaysErrorAndPreservesState() {
        StateMockServer(patchStatus = 403).use { server ->
            val client = server.client()

            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = client,
                    session = fixtureSession(),
                    issue = fixtureIssue(GitHubIssueState.OPEN),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_close_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_close_button").performClick()
            compose.onNodeWithTag("issue_state_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Você não tem permissão para alterar o estado desta issue.").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_close_button").assertIsDisplayed()
            compose.onNodeWithText("fixture-owner/fixture-repo · #18 · Aberta").assertIsDisplayed()
        }
    }

    @Test
    fun mutationGuardAntiDoubleTapDisablesButtonDuringStateChange() {
        val patchGate = CountDownLatch(1)
        StateMockServer(patchGate = patchGate).use { server ->
            val client = server.client()

            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = client,
                    session = fixtureSession(),
                    issue = fixtureIssue(GitHubIssueState.OPEN),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = false,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_close_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_close_button").performClick()
            compose.onNodeWithTag("issue_state_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_state_progress").fetchSemanticsNodes().isNotEmpty() ||
                    !compose
                        .onNodeWithTag("issue_close_button")
                        .fetchSemanticsNode()
                        .config
                        .contains(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            }
            compose.onNodeWithTag("issue_close_button").assertIsNotEnabled()
            patchGate.countDown()

            compose.waitUntil(10_000) {
                server.requests.any { it.firstLine.startsWith("PATCH") } &&
                    compose.onAllNodesWithTag("issue_reopen_button").fetchSemanticsNodes().isNotEmpty()
            }

            assertEquals(1, server.requests.count { it.firstLine.startsWith("PATCH") })
        }
    }

    @Test
    fun mutationGuardOfflineHidesMutationButtons() {
        StateMockServer().use { server ->
            val client = server.client()

            compose.setContent {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = client,
                    session = fixtureSession(),
                    issue = fixtureIssue(GitHubIssueState.OPEN),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = true,
                )
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Modo offline: Conexão necessária para comentar ou editar issues.").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onAllNodesWithTag("issue_close_button").assertCountEquals(0)
            compose.onAllNodesWithTag("issue_reopen_button").assertCountEquals(0)
            compose.onAllNodesWithTag("issue_edit_button").assertCountEquals(0)
            assertEquals(0, server.requests.count { it.firstLine.startsWith("PATCH") })
        }
    }

    private data class RecordedRequest(
        val firstLine: String,
        val authHeader: String?,
        val body: String,
    )

    @Test
    fun issueMetadataPickerSheetPreservesSearchQueryAcrossStateRestoration() {
        val restorationTester = StateRestorationTester(compose)
        val model =
            IssueMetadataPickerSheetModel(
                title = "Selecionar rótulos",
                searchPlaceholder = "Filtrar rótulos",
                emptyRepositoryMessage = "Nenhum rótulo encontrado",
                testTagPrefix = "test_labels_picker",
                options =
                    listOf(
                        IssueMetadataPickerOption(key = "bug", primaryText = "bug"),
                        IssueMetadataPickerOption(key = "enhancement", primaryText = "enhancement"),
                        IssueMetadataPickerOption(key = "ui", primaryText = "ui"),
                    ),
                selectedKeys = emptyList(),
                loading = false,
                errorMessage = null,
            )

        restorationTester.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                IssueMetadataPickerSheet(
                    model = model,
                    onToggleOption = {},
                    onRetry = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithTag("test_labels_picker_search_input").performTextInput("enh")
        Espresso.closeSoftKeyboard()
        compose.waitForIdle()
        compose.onNodeWithTag("test_labels_picker_option_enhancement").assertIsDisplayed()
        compose.onNodeWithTag("test_labels_picker_option_bug").assertDoesNotExist()

        restorationTester.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("test_labels_picker_sheet").assertIsDisplayed()
        compose.onNodeWithTag("test_labels_picker_search_input").assertTextContains("enh")
        compose.onNodeWithTag("test_labels_picker_option_enhancement").assertIsDisplayed()
        compose.onNodeWithTag("test_labels_picker_option_bug").assertDoesNotExist()
    }

    @Test
    fun createIssueScreenPreservesOpenPickerAndSearchQueryAcrossStateRestoration() {
        StateMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)

            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubCreateIssueScreen(
                        client = client,
                        accessToken = "fixture-token",
                        repositoryFullName = "fixture-owner/fixture-repo",
                        accountLogin = "fixture-user",
                        isOffline = false,
                        onIssueCreated = {},
                        onCancel = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("create_issue_labels_picker_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("create_issue_labels_picker_button").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("create_issue_labels_picker_option_enhancement")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            compose.onNodeWithTag("create_issue_labels_picker_search_input").performTextInput("enh")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("create_issue_labels_picker_option_enhancement")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithTag("create_issue_labels_picker_sheet").assertIsDisplayed()
            compose.onNodeWithTag("create_issue_labels_picker_search_input").assertTextContains("enh")
            compose.onNodeWithTag("create_issue_labels_picker_option_bug").assertDoesNotExist()
        }
    }

    @Test
    fun issueDetailScreenPreservesOpenEditPickerAndSearchQueryAcrossStateRestoration() {
        StateMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)

            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier,
                        client = client,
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
                compose.onAllNodesWithTag("issue_edit_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_edit_labels_picker_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_labels_picker_button").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("issue_edit_labels_picker_option_enhancement")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            compose.onNodeWithTag("issue_edit_labels_picker_search_input").performTextInput("enh")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("issue_edit_labels_picker_option_enhancement")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithTag("issue_edit_labels_picker_sheet").assertIsDisplayed()
            compose.onNodeWithTag("issue_edit_labels_picker_search_input").assertTextContains("enh")
            compose.onNodeWithTag("issue_edit_labels_picker_option_bug").assertDoesNotExist()
        }
    }

    private class StateMockServer(
        private val patchStatus: Int = 200,
        private val patchGate: CountDownLatch? = null,
        private val initialState: GitHubIssueState = GitHubIssueState.OPEN,
        private val labelsStatus: Int = 200,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        private var currentState = initialState
        private var currentLabels = listOf("bug")
        private var currentAssignees = listOf("dev1")
        private var currentTitle = "Fixture issue one"
        private var currentBody = "Descricao inicial da issue"

        private val worker =
            Thread {
                while (!server.isClosed) {
                    runCatching {
                        server.accept().use { socket ->
                            val input = socket.getInputStream()
                            val firstLine = readAsciiLine(input)
                            if (firstLine.isEmpty()) return@use

                            var authHeader: String? = null
                            var contentLength = 0

                            while (true) {
                                val header = readAsciiLine(input)
                                if (header.isEmpty()) break
                                if (header.startsWith("Authorization:", ignoreCase = true)) {
                                    authHeader = header.substringAfter(':').trim()
                                } else if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                    contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                                }
                            }

                            val bodyBytes = ByteArray(contentLength)
                            var read = 0
                            while (read < contentLength) {
                                val count = input.read(bodyBytes, read, contentLength - read)
                                if (count == -1) break
                                read += count
                            }
                            val body = String(bodyBytes, 0, read, StandardCharsets.UTF_8)

                            requests += RecordedRequest(firstLine, authHeader, body)

                            val responseBody: String
                            val status: Int
                            val statusText: String

                            when {
                                firstLine.startsWith("GET /repos/fixture-owner/fixture-repo/labels") -> {
                                    status = labelsStatus
                                    statusText = if (labelsStatus == 200) "OK" else "Server Error"
                                    responseBody =
                                        if (labelsStatus == 200) {
                                            """[{"name":"bug","color":"d73a4a"},{"name":"enhancement","color":"a2eeef"},{"name":"ui","color":"0075ca"}]"""
                                        } else {
                                            """{"message":"Server Error"}"""
                                        }
                                }

                                firstLine.startsWith("GET /repos/fixture-owner/fixture-repo/assignees") -> {
                                    status = 200
                                    statusText = "OK"
                                    responseBody = """[{"login":"dev1"},{"login":"alice"},{"login":"bob"}]"""
                                }

                                firstLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18/comments") -> {
                                    status = 200
                                    statusText = "OK"
                                    responseBody = "[]"
                                }

                                firstLine.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18") -> {
                                    status = 200
                                    statusText = "OK"
                                    responseBody = buildIssueDetailJson()
                                }

                                firstLine.startsWith("PATCH /repos/fixture-owner/fixture-repo/issues/18") -> {
                                    patchGate?.await(30, TimeUnit.SECONDS)
                                    status = patchStatus
                                    statusText = if (patchStatus == 200) "OK" else "Forbidden"
                                    if (patchStatus == 200) {
                                        if (body.contains("\"state\":\"closed\"")) currentState = GitHubIssueState.CLOSED
                                        if (body.contains("\"state\":\"open\"")) currentState = GitHubIssueState.OPEN
                                        if (body.contains("\"labels\":[")) {
                                            val labelsJson = body.substringAfter("\"labels\":[").substringBefore("]")
                                            currentLabels =
                                                labelsJson
                                                    .split(',')
                                                    .map { it.trim().removeSurrounding("\"") }
                                                    .filter(String::isNotBlank)
                                        }
                                        if (body.contains("\"assignees\":[")) {
                                            val assigneesJson = body.substringAfter("\"assignees\":[").substringBefore("]")
                                            currentAssignees =
                                                assigneesJson
                                                    .split(',')
                                                    .map { it.trim().removeSurrounding("\"") }
                                                    .filter(String::isNotBlank)
                                        }
                                        responseBody = buildIssueDetailJson()
                                    } else {
                                        responseBody = """{"message":"Forbidden"}"""
                                    }
                                }

                                else -> {
                                    status = 404
                                    statusText = "Not Found"
                                    responseBody = "{}"
                                }
                            }

                            val bytes = responseBody.toByteArray(StandardCharsets.UTF_8)
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 $status $statusText\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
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

        private fun buildIssueDetailJson(): String {
            val stateStr = if (currentState == GitHubIssueState.OPEN) "open" else "closed"
            val labelsJson = currentLabels.joinToString(",") { """{"name":"$it"}""" }
            val assigneesJson = currentAssignees.joinToString(",") { """{"login":"$it"}""" }
            return """
                {
                    "number": 18,
                    "title": "$currentTitle",
                    "state": "$stateStr",
                    "html_url": "https://github.com/fixture-owner/fixture-repo/issues/18",
                    "body": "$currentBody",
                    "user": {"login": "fixture-author"},
                    "assignees": [$assigneesJson],
                    "labels": [$labelsJson],
                    "updated_at": "2026-10-17T20:00:00Z",
                    "repository": {"full_name": "fixture-owner/fixture-repo"}
                }
                """.trimIndent()
        }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:${server.localPort}/"),
                connectTimeoutMillis = 5_000,
                readTimeoutMillis = 5_000,
            )

        override fun close() {
            server.close()
            worker.join(1_000)
        }
    }
}

private fun readAsciiLine(input: InputStream): String {
    val out = ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b == -1 || b == '\n'.code) break
        if (b != '\r'.code) out.write(b)
    }
    return out.toString(StandardCharsets.US_ASCII.name())
}
