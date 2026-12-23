package com.playertwo.controlegithub

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

class KanbanUiTest {
    @get:Rule val compose = createComposeRule()

    private class TestMemoryKanbanStore : KanbanStore {
        val storage = mutableMapOf<String, MutableMap<String, KanbanColumn>>()

        override suspend fun load(accountLogin: String): Map<String, KanbanColumn> = storage[accountLogin.lowercase()]?.toMap().orEmpty()

        override suspend fun setColumn(
            accountLogin: String,
            issueIdentity: String,
            column: KanbanColumn,
        ): Map<String, KanbanColumn> {
            val userMap = storage.getOrPut(accountLogin.lowercase()) { mutableMapOf() }
            userMap[issueIdentity.lowercase()] = column
            return userMap.toMap()
        }

        override suspend fun clear(accountLogin: String) {
            storage.remove(accountLogin.lowercase())
        }
    }

    private fun fixtureSession(login: String = "fixture-user") =
        GitHubSession(
            GitHubUser(login, "https://github.com/$login"),
            SessionCredentials("fixture-token"),
        )

    @Test
    fun kanbanViewDisplaysFourColumnsAndLocalBanner() {
        MockIssuesServer().use { server ->
            val store = TestMemoryKanbanStore()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-view-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                    )
                }
            }

            // Wait for issues to load
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture issue one").fetchSemanticsNodes().isNotEmpty()
            }

            // Click "Quadro" chip
            compose.onNodeWithTag("filter_chip_kanban").performClick()

            // Verify local banner is displayed
            compose.onNodeWithTag("kanban_local_banner").assertIsDisplayed()
            compose
                .onNodeWithText("Organização local: mover os cartões organiza seu trabalho neste aparelho e não altera o estado da issue no GitHub.")
                .assertIsDisplayed()

            // Verify the 4 column titles with performScrollTo for horizontal scroll
            compose.onNodeWithText("A fazer").assertIsDisplayed()
            compose.onNodeWithText("Em andamento").assertIsDisplayed()
            compose.onNodeWithText("Em revisão").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Concluído").performScrollTo().assertIsDisplayed()

            // Issue one is open, so it defaults to "A fazer"
            compose.onNodeWithText("A fazer").performScrollTo()
            compose.onNodeWithText("Fixture issue one").assertIsDisplayed()
        }
    }

    @Test
    fun kanbanMoveTransfersCardBetweenColumnsWithoutNetworkMutation() {
        MockIssuesServer().use { server ->
            val store = TestMemoryKanbanStore()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-move-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                        initialKanban = true,
                    )
                }
            }

            // Wait for issue in kanban
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture issue one").fetchSemanticsNodes().isNotEmpty()
            }

            val initialRequestCount = server.requests.size

            // Click "Mover" on issue #18
            compose.onNodeWithTag("kanban_move_card_18").performClick()

            // Assert dialog appears
            compose.onNodeWithText("Mover cartão").assertIsDisplayed()

            // Target "Em andamento"
            compose.onNodeWithTag("kanban_move_target_in_progress").performClick()

            // Dialog dismissed
            compose.onNodeWithText("Mover cartão").assertDoesNotExist()

            // Verify store updated locally
            runBlocking {
                val mapping = store.load("kanban-move-user")
                assertEquals(KanbanColumn.IN_PROGRESS, mapping["fixture-owner/fixture-repo/18"])
            }

            // Verify zero write requests were made to server (mutation guard)
            val writeRequests =
                server.requests.drop(initialRequestCount).filter {
                    it.startsWith("POST") || it.startsWith("PATCH") || it.startsWith("PUT") || it.startsWith("DELETE")
                }
            assertTrue("Nenhuma chamada de mutação deve ser feita ao mover cartão", writeRequests.isEmpty())
        }
    }

    @Test
    fun kanbanPersistenceRestoresPosition() {
        MockIssuesServer().use { server ->
            val store = TestMemoryKanbanStore()
            // Pre-seed issue #18 in "Em revisão"
            runBlocking {
                store.setColumn("kanban-persist-user", "fixture-owner/fixture-repo/18", KanbanColumn.IN_REVIEW)
            }

            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-persist-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                        initialKanban = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture issue one").fetchSemanticsNodes().isNotEmpty()
            }

            // Scroll column "Em revisão" into view
            compose.onNodeWithTag("kanban_column_in_review").performScrollTo()
            compose.onNodeWithText("Fixture issue one").assertIsDisplayed()

            // Move dialog should show "Em revisão (atual)" as disabled
            compose.onNodeWithTag("kanban_move_card_18").performClick()
            compose.onNodeWithText("Em revisão (atual)").assertIsNotEnabled()
            compose.onNodeWithText("Cancelar").performClick()
        }
    }

    @Test
    fun kanbanAccountIsolationAndClear() {
        val store = TestMemoryKanbanStore()
        runBlocking {
            store.setColumn("user_a", "repo/1", KanbanColumn.IN_PROGRESS)
            store.setColumn("user_b", "repo/1", KanbanColumn.DONE)

            assertEquals(KanbanColumn.IN_PROGRESS, store.load("user_a")["repo/1"])
            assertEquals(KanbanColumn.DONE, store.load("user_b")["repo/1"])

            // Clear user_a
            clearKanbanBeforeLogout("user_a", store)

            assertTrue(store.load("user_a").isEmpty())
            assertEquals(KanbanColumn.DONE, store.load("user_b")["repo/1"])
        }
    }

    @Test
    fun kanbanMissingItemHandledGracefully() {
        MockIssuesServer().use { server ->
            val store = TestMemoryKanbanStore()
            // Pre-seed with missing/deleted issue
            runBlocking {
                store.setColumn("kanban-missing-user", "nonexistent/repo/999", KanbanColumn.IN_PROGRESS)
            }

            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-missing-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                        initialKanban = true,
                    )
                }
            }

            // Wait for issues to load
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture issue one").fetchSemanticsNodes().isNotEmpty()
            }

            // Normal issue is visible, missing issue does not crash
            compose.onNodeWithText("Fixture issue one").assertIsDisplayed()
            compose.onNodeWithText("#999").assertDoesNotExist()
        }
    }

    @Test
    fun kanbanRateLimitShowsErrorBannerWithoutEmptyColumnsAndRecoversOnRetry() {
        MockIssuesServer(initialStatus = 429).use { server ->
            val store = TestMemoryKanbanStore()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-error-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                        initialKanban = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("kanban_error_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(GitHubHttpError.RATE_LIMITED.userMessage).assertIsDisplayed()
            compose.onNodeWithText("Tente novamente após", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Nenhuma issue").assertDoesNotExist()

            server.responseStatus = 200
            Thread.sleep(1_100)
            compose.onNodeWithText("Tentar novamente").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture issue one").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Fixture issue one").assertIsDisplayed()
        }
    }

    @Test
    fun kanbanFilterSheetSwitchesFiltersReloadsBoardAndSyncsWithListMode() {
        MockIssuesServer().use { server ->
            val store = TestMemoryKanbanStore()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-filter-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                        initialKanban = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture issue one").fetchSemanticsNodes().isNotEmpty()
            }

            // Summary bar shows active scope and state
            compose.onNodeWithTag("kanban_filter_summary").assertIsDisplayed()
            compose.onNodeWithText("Filtros: Atribuídas a mim · Abertas").assertIsDisplayed()

            // Open filter sheet and verify open-state hint is shown
            compose.onNodeWithTag("kanban_filters_button").performClick()
            compose.onNodeWithTag("kanban_open_state_hint").assertIsDisplayed()

            // Switch Estado to Todas: hint disappears and board reloads with closed issue
            compose.onNodeWithText("Todas").performClick()
            compose.onNodeWithTag("kanban_open_state_hint").assertDoesNotExist()
            compose.onNodeWithTag("kanban_filter_sheet_done").performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.contains("state=all") } &&
                    compose.onAllNodesWithText("Fixture closed issue").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Filtros: Atribuídas a mim · Todas").assertIsDisplayed()
            compose.onNodeWithTag("kanban_column_done").performScrollTo()
            compose.onNodeWithText("Fixture closed issue").assertIsDisplayed()

            // Switch Participação to Criadas por mim and verify reload + sync with list mode
            compose.onNodeWithTag("kanban_filters_button").performClick()
            compose.onNodeWithText("Criadas por mim").performClick()
            compose.onNodeWithTag("kanban_filter_sheet_done").performClick()

            compose.waitUntil(10_000) {
                server.requests.any { it.contains("filter=created") } &&
                    compose.onAllNodesWithText("Fixture created issue").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Filtros: Criadas por mim · Todas").assertIsDisplayed()

            // Switch to Issues list mode and verify both filters remain selected
            compose.onNodeWithText("Issues").performClick()
            compose.onNodeWithText("Criadas por mim").assertIsSelected()
            compose.onNodeWithText("Todas").assertIsSelected()
        }
    }

    @Test
    fun kanbanMoveDialogSurvivesStateRestoration() {
        MockIssuesServer().use { server ->
            val store = TestMemoryKanbanStore()
            val client = GitHubHttpClient(server.baseUri)
            val session = fixtureSession("kanban-restore-user")
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = client,
                        session = session,
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                        initialKanban = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("kanban_move_card_18").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("kanban_move_card_18").performClick()
            compose.onNodeWithText("Mover cartão").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Mover cartão").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Mover cartão").assertIsDisplayed()
            compose.onNodeWithTag("kanban_move_target_in_progress").assertIsDisplayed()
        }
    }

    @Test
    fun kanbanSummaryShowsActiveListFiltersAndClearsInOneTap() {
        MockKanbanWorkFilterServer().use { server ->
            val store = TestMemoryKanbanStore()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-list-filter-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Corrigir erro de login").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Ajustar paleta de cores").fetchSemanticsNodes().isNotEmpty()
            }

            // Apply a label filter in Issues list mode
            compose.onNodeWithTag("issues_filter_label").performClick()
            compose.onNodeWithTag("issues_label_dialog_option_bug").performClick()
            compose.waitUntil(10_000) {
                server.requests.any { it.contains("labels=bug") } &&
                    compose.onAllNodesWithText("Ajustar paleta de cores").fetchSemanticsNodes().isEmpty()
            }

            // Switch to Kanban board and verify active filter summary and Limpar button
            compose.onNodeWithTag("filter_chip_kanban").performClick()
            compose.onNodeWithTag("kanban_filter_summary").assertIsDisplayed()
            compose
                .onNodeWithText("Filtros: Atribuídas a mim · Abertas · Rótulo: bug")
                .assertIsDisplayed()
            compose.onNodeWithTag("kanban_filter_clear_button").assertIsDisplayed()
            compose.onNodeWithText("Corrigir erro de login").assertIsDisplayed()
            compose.onNodeWithText("Ajustar paleta de cores").assertDoesNotExist()

            // Clear filters in one tap from Kanban banner
            compose.onNodeWithTag("kanban_filter_clear_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("kanban_filter_clear_button").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithText("Ajustar paleta de cores").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Filtros: Atribuídas a mim · Abertas").assertIsDisplayed()
            compose.onNodeWithText("Corrigir erro de login").assertIsDisplayed()
            compose.onNodeWithText("Ajustar paleta de cores").assertIsDisplayed()
        }
    }

    @Test
    fun kanbanFilterSheetExposesSearchAndAuthorFiltersDirectly() {
        MockKanbanWorkFilterServer().use { server ->
            val store = TestMemoryKanbanStore()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = androidx.compose.ui.Modifier,
                        client = GitHubHttpClient(server.baseUri),
                        session = fixtureSession("kanban-direct-filter-user"),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        kanbanStore = store,
                        initialKanban = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Corrigir erro de login").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Ajustar paleta de cores").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("kanban_filter_clear_button").assertDoesNotExist()

            // Open Filtros do quadro and apply search query + author filter
            compose.onNodeWithTag("kanban_filters_button").performClick()
            compose.onNodeWithTag("kanban_search_input").performTextInput("login")
            compose.onNodeWithTag("kanban_search_input").performImeAction()
            compose.onNodeWithTag("kanban_filter_author").performClick()
            compose.onNodeWithTag("kanban_author_dialog_option_alice").performClick()
            compose.onNodeWithTag("kanban_filter_sheet_done").performClick()

            compose.waitUntil(10_000) {
                server.requests.any {
                    it.contains("/search/issues?q=") &&
                        it.contains("login") &&
                        it.contains("author%3Aalice")
                } &&
                    compose.onAllNodesWithText("Ajustar paleta de cores").fetchSemanticsNodes().isEmpty()
            }

            compose
                .onNodeWithText("Filtros: Atribuídas a mim · Abertas · Busca: login · Autor: @alice")
                .assertIsDisplayed()
            compose.onNodeWithTag("kanban_filter_clear_button").assertIsDisplayed()
            compose.onNodeWithText("Corrigir erro de login").assertIsDisplayed()
            compose.onNodeWithText("Ajustar paleta de cores").assertDoesNotExist()

            // Clear from banner and verify board restores all issues
            compose.onNodeWithTag("kanban_filter_clear_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("kanban_filter_clear_button").fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodesWithText("Ajustar paleta de cores").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Filtros: Atribuídas a mim · Abertas").assertIsDisplayed()
        }
    }
}

private class MockKanbanWorkFilterServer : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri = java.net.URI("http://127.0.0.1:${server.localPort}/")
    val requests = CopyOnWriteArrayList<String>()

    private val bugIssueRest =
        """{"number":18,"title":"Corrigir erro de login","state":"open","html_url":"https://github.com/fixture-owner/fixture-repo/issues/18","repository":{"full_name":"fixture-owner/fixture-repo"},"user":{"login":"alice"},"labels":[{"name":"bug"}]}"""
    private val uiIssueRest =
        """{"number":19,"title":"Ajustar paleta de cores","state":"open","html_url":"https://github.com/fixture-owner/fixture-repo/issues/19","repository":{"full_name":"fixture-owner/fixture-repo"},"user":{"login":"bob"},"labels":[{"name":"ui"}]}"""
    private val bugIssueSearch =
        """{"number":18,"title":"Corrigir erro de login","state":"open","html_url":"https://github.com/fixture-owner/fixture-repo/issues/18","repository_url":"https://api.github.com/repos/fixture-owner/fixture-repo","user":{"login":"alice"},"labels":[{"name":"bug"}]}"""

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val request = reader.readLine() ?: return@use
                        requests += request
                        while (reader.readLine()?.isNotEmpty() == true) Unit

                        val body =
                            when {
                                request.startsWith("GET /search/issues") -> {
                                    """{"total_count":1,"incomplete_results":false,"items":[$bugIssueSearch]}"""
                                }

                                request.contains("labels=bug") -> {
                                    "[$bugIssueRest]"
                                }

                                else -> {
                                    "[$bugIssueRest,$uiIssueRest]"
                                }
                            }
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write(
                                (
                                    "HTTP/1.1 200 OK\r\n" +
                                        "Content-Type: application/json\r\n" +
                                        "Content-Length: ${bytes.size}\r\n" +
                                        "Connection: close\r\n\r\n"
                                ).toByteArray(StandardCharsets.US_ASCII),
                            )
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
        runCatching { server.close() }
        runCatching { worker.interrupt() }
    }
}

private class MockIssuesServer(
    initialStatus: Int = 200,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri = java.net.URI("http://127.0.0.1:${server.localPort}/")
    val requests = CopyOnWriteArrayList<String>()

    @Volatile var responseStatus: Int = initialStatus

    private val issueOne = """{"number":18,"title":"Fixture issue one","state":"open","html_url":"https://github.com/fixture-owner/fixture-repo/issues/18","repository":{"full_name":"fixture-owner/fixture-repo"},"user":{"login":"fixture-author"}}"""
    private val issueClosed = """{"number":22,"title":"Fixture closed issue","state":"closed","html_url":"https://github.com/fixture-owner/fixture-repo/issues/22","repository":{"full_name":"fixture-owner/fixture-repo"},"user":{"login":"fixture-author"}}"""
    private val issueCreated = """{"number":23,"title":"Fixture created issue","state":"open","html_url":"https://github.com/fixture-owner/fixture-repo/issues/23","repository":{"full_name":"fixture-owner/fixture-repo"},"user":{"login":"fixture-author"}}"""

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val request = reader.readLine() ?: return@use
                        requests += request
                        while (reader.readLine()?.isNotEmpty() == true) Unit

                        val status = responseStatus
                        val body =
                            if (status == 200) {
                                when {
                                    request.contains("filter=created") && request.contains("state=all") -> {
                                        "[$issueCreated,$issueClosed]"
                                    }

                                    request.contains("filter=created") -> {
                                        "[$issueCreated]"
                                    }

                                    request.contains("state=all") -> {
                                        "[$issueOne,$issueClosed]"
                                    }

                                    request.contains("state=closed") -> {
                                        "[$issueClosed]"
                                    }

                                    else -> {
                                        "[$issueOne]"
                                    }
                                }
                            } else {
                                "{}"
                            }
                        val reason = if (status == 200) "OK" else "Too Many Requests"
                        val retryHeader = if (status == 429) "Retry-After: 0\r\n" else ""
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\n${retryHeader}Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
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
        runCatching { server.close() }
        runCatching { worker.interrupt() }
    }
}
