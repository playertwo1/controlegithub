package com.playertwo.controlegithub

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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

class NavigationStateAndSafeguardsUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession(login: String = "fixture-user") =
        GitHubSession(
            GitHubUser(login, "https://github.com/$login"),
            SessionCredentials("fixture-token"),
        )

    @Test
    fun cancelCloseIssueDialogDoesNotSendPatch() {
        SimpleMockServer().use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier,
                        client = client,
                        session = fixtureSession(),
                        issue =
                            GitHubIssue(
                                number = 42,
                                title = "Issue de teste",
                                state = GitHubIssueState.OPEN,
                                repository = "owner/repo",
                                author = "fixture-user",
                                assignees = emptyList(),
                                labels = emptyList(),
                                updatedAt = null,
                            ),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = false,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_close_button").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issue_close_button").performClick()
            compose.onNodeWithText("Fechar issue?").assertIsDisplayed()
            compose.onNodeWithTag("issue_state_dismiss_button").performClick()
            compose.onNodeWithText("Fechar issue?").assertDoesNotExist()
            assertEquals(0, server.requests.count { it.startsWith("PATCH") })
        }
    }

    @Test
    fun clearRecentHistoryOnHomeRequiresConfirmation() {
        SimpleMockServer().use { server ->
            val client = server.client()
            val recentStore =
                InMemoryRecentRepositoriesStore(
                    mutableListOf(
                        RecentRepositoryEntry(
                            id = 1L,
                            owner = "owner",
                            name = "repo",
                            fullName = "owner/repo",
                        ),
                    ),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    CompositionLocalProvider(LocalRecentRepositoriesStore provides recentStore) {
                        GitHubHomeScreen(
                            modifier = Modifier,
                            client = client,
                            session = fixtureSession(),
                            sessionRestoring = false,
                            onOpenRepositories = {},
                            onSessionExpired = {},
                            onLogout = {},
                            onAppearance = {},
                        )
                    }
                }
            }

            // Perfil e resumo chegam depois e empurram a seção para baixo.
            compose.waitUntil(10_000) {
                listOf("Sair da conta", "RESUMO DIÁRIO").all { compose.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty() } &&
                    compose.onAllNodesWithTag("clear_recent_repositories_button").fetchSemanticsNodes().isNotEmpty()
            }

            // Cancel preserves recent history
            compose.onNodeWithTag("clear_recent_repositories_button").performScrollTo().performClick()
            // O nó existe antes de a janela do diálogo ser posicionada.
            compose.waitUntil(10_000) { compose.onNodeWithText("Limpar histórico?").isDisplayed() }
            compose.onNodeWithTag("dismiss_clear_recent_repositories_button").performClick()
            assertEquals(0, recentStore.clearCount)
            compose.onNodeWithTag("home_recent_repositories_section").assertIsDisplayed()

            // Confirm clears recent history
            compose.onNodeWithTag("clear_recent_repositories_button").performScrollTo().performClick()
            compose.waitUntil(10_000) { compose.onNodeWithText("Limpar histórico?").isDisplayed() }
            compose.onNodeWithTag("confirm_clear_recent_repositories_button").performClick()
            compose.waitUntil(10_000) { recentStore.clearCount == 1 }
            assertEquals(1, recentStore.clearCount)
        }
    }

    @Test
    fun pullRequestsScreenShowsQuadroChipAndInvokesCallback() {
        SimpleMockServer().use { server ->
            val client = server.client()
            var kanbanTapped = false
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestsScreen(
                        modifier = Modifier,
                        client = client,
                        session = fixtureSession(),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        onShowIssues = {},
                        onShowKanban = { kanbanTapped = true },
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("filter_chip_kanban").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Issues").assertIsDisplayed()
            compose.onNodeWithText("Pull requests").assertIsDisplayed()
            compose.onNodeWithTag("filter_chip_kanban").assertIsDisplayed().performClick()
            assertTrue(kanbanTapped)
        }
    }

    @Test
    fun codeBrowserPreservesPathAcrossStateRestoration() {
        SimpleMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubCodeBrowserScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        owner = "owner",
                        name = "repo",
                        defaultBranch = "main",
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_src").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_src").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Main.kt").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Main.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Main.kt").assertIsDisplayed()
        }
    }

    @Test
    fun openRepositorySurvivesRecreationWhileSessionIsRestored() {
        SimpleMockServer().use { server ->
            val session = mutableStateOf<GitHubSession?>(fixtureSession())
            val restoring = mutableStateOf(false)
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent { RepositoriesUnderTest(server, session.value, restoring.value) }
            openFixtureRepository()

            // Como na Activity recriada: primeiro sem sessão, depois ela volta do armazenamento.
            compose.runOnIdle {
                session.value = null
                restoring.value = true
            }
            restorationTester.emulateSavedInstanceStateRestore()
            compose.onNodeWithContentDescription("Voltar aos repositórios").assertDoesNotExist()
            compose.runOnIdle {
                session.value = fixtureSession()
                restoring.value = false
            }

            compose.onNodeWithContentDescription("Voltar aos repositórios").assertIsDisplayed()
        }
    }

    @Test
    fun switchingAccountDoesNotReuseTheOpenRepository() {
        SimpleMockServer().use { server ->
            val session = mutableStateOf<GitHubSession?>(fixtureSession())
            compose.setContent { RepositoriesUnderTest(server, session.value, false) }
            openFixtureRepository()
            compose.waitForIdle()
            val before = server.requests.count { it.startsWith("GET /repos/owner/repo") }

            compose.runOnIdle { session.value = fixtureSession("other-user") }
            compose.waitForIdle()

            compose.onNodeWithContentDescription("Voltar aos repositórios").assertDoesNotExist()
            assertEquals(before, server.requests.count { it.startsWith("GET /repos/owner/repo") })
        }
    }

    @Test
    fun repositoryWorkScreenPreservesOpenIssueAcrossStateRestoration() {
        SimpleMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubRepositoryWorkScreen(
                        modifier = Modifier,
                        client = client,
                        session = fixtureSession(),
                        repository = fixtureRepository(),
                        onBack = {},
                        onCreateIssue = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }

            compose.onNodeWithTag("repo_work_tab_issues").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Issue de teste").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Issue de teste").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Voltar às issues").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Voltar às issues").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar às issues").assertIsDisplayed()
        }
    }

    @Test
    fun repositoryWorkScreenPreservesOpenPullRequestAcrossStateRestoration() {
        SimpleMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubRepositoryWorkScreen(
                        modifier = Modifier,
                        client = client,
                        session = fixtureSession(),
                        repository = fixtureRepository(),
                        onBack = {},
                        onCreateIssue = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repo_work_tab_pulls").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_work_tab_pulls").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("PR de teste").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("PR de teste").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Voltar aos pull requests").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Voltar aos pull requests").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar aos pull requests").assertIsDisplayed()
        }
    }

    @Test
    fun releasesScreenPreservesManualSelectionAcrossStateRestoration() {
        SimpleMockServer().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubReleasesScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = fixtureRepository(),
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Release 1.0.0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Release 1.0.0").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Tag v1.0.0").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Tag v1.0.0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Tag v1.0.0").assertIsDisplayed()
        }
    }

    @Test
    fun issueDetailTopBarBackExitsEditModeWithoutClosingScreen() {
        SimpleMockServer().use { server ->
            val client = server.client()
            var backCalls = 0
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier,
                        client = client,
                        session = fixtureSession(),
                        issue =
                            GitHubIssue(
                                number = 42,
                                title = "Issue de teste",
                                state = GitHubIssueState.OPEN,
                                repository = "owner/repo",
                                author = "fixture-user",
                                assignees = emptyList(),
                                labels = emptyList(),
                                updatedAt = null,
                            ),
                        onBack = { backCalls++ },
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
                compose.onAllNodesWithTag("issue_edit_title_input").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithContentDescription("Voltar às issues").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_edit_button").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(0, backCalls)

            compose.onNodeWithContentDescription("Voltar às issues").performClick()
            assertEquals(1, backCalls)
        }
    }

    private fun fixtureRepository() =
        GitHubRepository(
            id = 1L,
            name = "repo",
            fullName = "owner/repo",
            owner = "owner",
            isPrivate = false,
            description = null,
            language = "Kotlin",
            stars = 0,
            pushedAt = null,
        )

    private fun openFixtureRepository() {
        compose.waitUntil(30_000) {
            compose.onAllNodesWithText("owner/repo").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("owner/repo").performClick()
        compose.onNodeWithContentDescription("Voltar aos repositórios").assertIsDisplayed()
    }

    @Composable
    private fun RepositoriesUnderTest(
        server: SimpleMockServer,
        session: GitHubSession?,
        restoring: Boolean,
    ) {
        ControleTheme(AppThemeMode.LIGHT) {
            GitHubRepositoriesScreen(
                modifier = Modifier,
                client = remember { server.client() },
                session = session,
                sessionRestoring = restoring,
                sessionStorageError = false,
                sessionExpired = false,
                onConnected = { true },
                onSessionExpired = {},
                onLogout = {},
                onAppearance = {},
            )
        }
    }

    private class InMemoryRecentRepositoriesStore(
        private val entries: MutableList<RecentRepositoryEntry>,
    ) : RecentRepositoriesStore {
        var clearCount: Int = 0

        override suspend fun load(accountLogin: String): List<RecentRepositoryEntry> = entries.toList()

        override suspend fun recordVisit(
            accountLogin: String,
            entry: RecentRepositoryEntry,
        ): List<RecentRepositoryEntry> {
            entries.removeAll { it.fullName.equals(entry.fullName, ignoreCase = true) }
            entries.add(0, entry)
            return entries.toList()
        }

        override suspend fun clear(accountLogin: String) {
            clearCount++
            entries.clear()
        }
    }

    @Test
    fun markdownExternalLinkDialogSurvivesStateRestoration() {
        val restorationTester = StateRestorationTester(compose)
        restorationTester.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                GitHubMarkdownContent(
                    markdown = "Consulte a [Documentação externa](https://example.com/guia).",
                )
            }
        }

        // Enquanto o Markdown é interpretado, a tela mostra o texto bruto, que ainda não tem link.
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Consulte a Documentação externa.").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Documentação externa", substring = true).performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Abrir link externo?").fetchSemanticsNodes().isNotEmpty()
        }

        restorationTester.emulateSavedInstanceStateRestore()

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Abrir link externo?").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Abrir link externo?").assertIsDisplayed()
        compose.onNodeWithText("example.com").assertIsDisplayed()
    }

    private class SimpleMockServer : AutoCloseable {
        private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<String>()

        private val worker =
            Thread {
                while (!server.isClosed) {
                    runCatching {
                        server.accept().use { socket ->
                            val input = socket.getInputStream()
                            val firstLine = readLine(input)
                            if (firstLine.isEmpty()) return@use
                            while (readLine(input).isNotEmpty()) {}
                            requests += firstLine
                            val body =
                                when {
                                    firstLine.startsWith("GET /repos/owner/repo/issues/42/comments") -> {
                                        "[]"
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/issues/42") -> {
                                        """{"number":42,"title":"Issue de teste","state":"open","html_url":"https://github.com/owner/repo/issues/42","body":"Descricao","user":{"login":"fixture-user"},"assignees":[],"labels":[]}"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/issues/7/comments") -> {
                                        "[]"
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/issues") -> {
                                        """[{"number":42,"title":"Issue de teste","state":"open","html_url":"https://github.com/owner/repo/issues/42","user":{"login":"fixture-user"},"assignees":[],"labels":[]}]"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/pulls/7/reviews") -> {
                                        "[]"
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/pulls/7/files") -> {
                                        "[]"
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/pulls/7") -> {
                                        """{"number":7,"title":"PR de teste","state":"open","html_url":"https://github.com/owner/repo/pull/7","merged_at":null,"body":"Descricao PR","user":{"login":"fixture-user"},"labels":[],"head":{"ref":"feat","sha":"${"a".repeat(40)}","repo":{"full_name":"owner/repo"}},"base":{"ref":"main","repo":{"full_name":"owner/repo"}}}"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/pulls") -> {
                                        """[{"number":7,"title":"PR de teste","state":"open","html_url":"https://github.com/owner/repo/pull/7","user":{"login":"fixture-user"},"labels":[]}]"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/commits/") -> {
                                        """{"total_count":0,"check_runs":[],"state":"pending","statuses":[]}"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/releases") -> {
                                        """[{"id":901,"tag_name":"v1.0.0","name":"Release 1.0.0","body":"Notas da release","draft":false,"prerelease":false,"published_at":"2026-10-01T10:00:00Z","author":{"login":"fixture-user"},"assets":[]}]"""
                                    }

                                    firstLine.startsWith("GET /user/repos") -> {
                                        """[{"id":1,"name":"repo","full_name":"owner/repo","owner":{"login":"owner"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0}]"""
                                    }

                                    firstLine.startsWith("GET /user") -> {
                                        """{"login":"fixture-user","name":"Fixture","html_url":"https://github.com/fixture-user","public_repos":1,"owned_private_repos":0,"followers":0}"""
                                    }

                                    firstLine.startsWith("GET /search/issues") -> {
                                        """{"total_count":0,"incomplete_results":false,"items":[]}"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/branches") -> {
                                        """[{"name":"main"}]"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/tags") -> {
                                        "[]"
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/contents/src") -> {
                                        """[{"name":"Main.kt","path":"src/Main.kt","type":"file","size":10}]"""
                                    }

                                    firstLine.startsWith("GET /repos/owner/repo/contents") -> {
                                        """[{"name":"src","path":"src","type":"dir","size":0}]"""
                                    }

                                    else -> {
                                        "[]"
                                    }
                                }
                            val bytes = body.toByteArray(StandardCharsets.UTF_8)
                            val response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            socket.getOutputStream().write(response.toByteArray(StandardCharsets.US_ASCII))
                            socket.getOutputStream().write(bytes)
                            socket.getOutputStream().flush()
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:${server.localPort}/"),
                connectTimeoutMillis = 5_000,
                readTimeoutMillis = 5_000,
            )

        override fun close() {
            runCatching { server.close() }
            worker.interrupt()
        }

        private fun readLine(input: InputStream): String {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1 || b == '\n'.code) break
                if (b != '\r'.code) out.write(b)
            }
            return out.toString(StandardCharsets.US_ASCII.name())
        }
    }
}
