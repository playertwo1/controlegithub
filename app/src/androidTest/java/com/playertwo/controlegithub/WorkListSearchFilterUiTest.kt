package com.playertwo.controlegithub

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.closeSoftKeyboard
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class WorkListSearchFilterUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun issuesScreenSearchesFiltersAndResetsEmptyState() {
        WorkListFixtureApi().use { api ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubIssuesScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(api.baseUri),
                        session = fixtureWorkSession(),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Corrigir erro de login").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issues_search_input").performTextInput("login")
            compose.waitUntil(10_000) {
                api.requests.any { it.contains("/search/issues?q=") && it.contains("login") }
            }

            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.onNodeWithTag("issues_filter_label").performClick()
            compose.onNodeWithTag("issues_label_dialog_option_bug").performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.contains("label%3Abug") } &&
                    compose.onAllNodesWithTag("issues_active_label").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issues_search_clear").performClick()
            compose.onNodeWithTag("issues_search_input").performTextInput("semresultado")
            compose.onNodeWithTag("issues_search_input").performImeAction()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issues_empty_clear_filters").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("issues_empty_clear_filters").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Corrigir erro de login").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("issues_active_filters_row").fetchSemanticsNodes().isEmpty()
            }
        }
    }

    @Test fun pullRequestsScreenFiltersByAuthorAndKeywordWithOneTapRemoval() {
        WorkListFixtureApi().use { api ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestsScreen(
                        modifier = Modifier,
                        client = GitHubHttpClient(api.baseUri),
                        session = fixtureWorkSession(),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        onShowIssues = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("PR de login").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("pulls_filter_author").performClick()
            compose.onNodeWithTag("pulls_author_dialog_option_alice").performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.contains("author%3Aalice") } &&
                    compose.onAllNodesWithTag("pulls_active_author").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("pulls_active_author").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pulls_active_filters_row").fetchSemanticsNodes().isEmpty()
            }
            assertTrue(api.requests.any { it.contains("author%3Aalice") })
        }
    }

    @Test fun repositoryWorkScreenFiltersLocallyWhenOffline() {
        val cache = FakeWorkListCacheStore()
        val repo =
            GitHubRepository(
                id = 99L,
                name = "Mobile",
                fullName = "acme/Mobile",
                owner = "acme",
                isPrivate = false,
                description = null,
                language = "Kotlin",
                stars = 10,
            )
        cache.put(
            "octocat",
            githubRepositoryIssuesPath("acme/Mobile", GitHubIssueState.OPEN),
            """[
                {
                    "number": 101,
                    "title": "Bug no login offline",
                    "state": "open",
                    "html_url": "https://github.com/acme/Mobile/issues/101",
                    "user": { "login": "alice" },
                    "assignees": [],
                    "labels": [{ "name": "bug" }]
                },
                {
                    "number": 102,
                    "title": "Ajustar paleta de cores",
                    "state": "open",
                    "html_url": "https://github.com/acme/Mobile/issues/102",
                    "user": { "login": "bob" },
                    "assignees": [],
                    "labels": [{ "name": "ui" }]
                }
            ]""",
            200,
        )

        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                GitHubRepositoryWorkScreen(
                    modifier = Modifier,
                    client = GitHubHttpClient(URI.create("http://127.0.0.1:1/")),
                    session = fixtureWorkSession(isOffline = true),
                    repository = repo,
                    cacheStore = cache,
                    isOffline = true,
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                )
            }
        }

        // A tela abre na aba de pull requests.
        compose.onNodeWithTag("repo_work_tab_issues").performClick()
        scrollListTo(hasText("Bug no login offline"))
        scrollListTo(hasText("Ajustar paleta de cores"))

        // Busca o segundo item: o primeiro some e o segundo sobe, sem depender da altura da tela.
        scrollListTo(hasTestTag("repo_work_search_input"))
        compose.onNodeWithTag("repo_work_search_input").performScrollTo().performTextInput("paleta")
        compose.onNodeWithTag("repo_work_search_input").performImeAction()
        scrollListTo(hasText("Ajustar paleta de cores"))
        compose.onNodeWithText("Ajustar paleta de cores").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Bug no login offline").assertDoesNotExist()

        scrollListTo(hasTestTag("repo_work_clear_all_filters"))
        compose.onNodeWithTag("repo_work_clear_all_filters").performScrollTo().performClick()
        scrollListTo(hasText("Bug no login offline"))
        scrollListTo(hasText("Ajustar paleta de cores"))
    }

    // A lista só compõe o que está perto da área visível: espera o item existir rolando até ele.
    private fun scrollListTo(matcher: SemanticsMatcher) {
        compose.waitUntil(10_000) {
            runCatching {
                compose.onNode(hasScrollToIndexAction()).performScrollToNode(matcher)
            }.isSuccess
        }
    }

    private fun fixtureWorkSession(isOffline: Boolean = false) =
        GitHubSession(
            user = GitHubUser("octocat", "https://github.com/octocat"),
            credentials = SessionCredentials("fixture-token"),
            isOffline = isOffline,
        )

    private class WorkListFixtureApi : AutoCloseable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newSingleThreadExecutor()
        val baseUri: URI = URI.create("http://127.0.0.1:${server.localPort}/")
        val requests = CopyOnWriteArrayList<String>()

        init {
            executor.submit {
                while (!server.isClosed) {
                    val socket =
                        try {
                            server.accept()
                        } catch (_: Exception) {
                            break
                        }
                    socket.serve { client ->
                        val reader = BufferedReader(InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))
                        val requestLine = reader.readLine() ?: return@serve
                        requests.add(requestLine)
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                        }
                        val body = responseBodyFor(requestLine).toByteArray(StandardCharsets.UTF_8)
                        val headers =
                            (
                                "HTTP/1.1 200 OK\r\n" +
                                    "Content-Type: application/json\r\n" +
                                    "Content-Length: ${body.size}\r\n" +
                                    "Connection: close\r\n\r\n"
                            ).toByteArray(StandardCharsets.UTF_8)
                        client.getOutputStream().apply {
                            write(headers)
                            write(body)
                            flush()
                        }
                    }
                }
            }
        }

        private fun responseBodyFor(requestLine: String): String =
            when {
                requestLine.contains("semresultado") -> {
                    """{"total_count":0,"incomplete_results":false,"items":[]}"""
                }

                requestLine.startsWith("GET /search/issues") && requestLine.contains("is%3Apr") -> {
                    """{
                        "total_count": 1,
                        "incomplete_results": false,
                        "items": [{
                            "number": 27,
                            "title": "PR de login",
                            "state": "open",
                            "repository_url": "https://api.github.com/repos/acme/Mobile",
                            "html_url": "https://github.com/acme/Mobile/pull/27",
                            "pull_request": { "url": "https://api.github.com/repos/acme/Mobile/pulls/27" },
                            "user": { "login": "alice" },
                            "labels": [{ "name": "bug" }]
                        }]
                    }"""
                }

                requestLine.startsWith("GET /search/issues") -> {
                    """{
                        "total_count": 1,
                        "incomplete_results": false,
                        "items": [{
                            "number": 18,
                            "title": "Corrigir erro de login",
                            "state": "open",
                            "repository_url": "https://api.github.com/repos/acme/Mobile",
                            "html_url": "https://github.com/acme/Mobile/issues/18",
                            "user": { "login": "alice" },
                            "assignees": [],
                            "labels": [{ "name": "bug" }]
                        }]
                    }"""
                }

                else -> {
                    """[{
                        "number": 18,
                        "title": "Corrigir erro de login",
                        "state": "open",
                        "repository": { "full_name": "acme/Mobile" },
                        "html_url": "https://github.com/acme/Mobile/issues/18",
                        "user": { "login": "alice" },
                        "assignees": [],
                        "labels": [{ "name": "bug" }]
                    }]"""
                }
            }

        override fun close() {
            server.close()
            executor.shutdownNow()
        }
    }

    private class FakeWorkListCacheStore : GitHubCacheStore {
        private val entries = mutableMapOf<Pair<String, String>, CachedResponse>()

        override fun get(
            accountLogin: String,
            resourceKey: String,
        ): CachedResponse? = entries[accountLogin to resourceKey]

        override fun put(
            accountLogin: String,
            resourceKey: String,
            payload: String,
            statusCode: Int,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            val now = System.currentTimeMillis()
            entries[accountLogin to resourceKey] =
                CachedResponse(accountLogin, resourceKey, payload, statusCode, now, now + ttlMillis, etag)
            return true
        }

        override fun updateTimestamp(
            accountLogin: String,
            resourceKey: String,
            revalidatedAtMillis: Long,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            val existing = entries[accountLogin to resourceKey] ?: return false
            entries[accountLogin to resourceKey] =
                existing.copy(
                    createdAtMillis = revalidatedAtMillis,
                    expiresAtMillis = revalidatedAtMillis + ttlMillis,
                    etag = etag ?: existing.etag,
                )
            return true
        }

        override fun clear(accountLogin: String): Boolean {
            entries.keys.removeAll { it.first == accountLogin }
            return true
        }

        override fun clearAll(): Boolean {
            entries.clear()
            return true
        }
    }
}
