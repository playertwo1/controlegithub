package com.playertwo.controlegithub

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets

private const val UI_WAIT_TIMEOUT_MS = 10_000L
private const val MOCK_HTTP_OK = 200
private const val MOCK_HTTP_CONFLICT = 409
private const val MOCK_HTTP_RATE_LIMIT = 429
private const val TRUNCATED_PATCH_REPEATS = 1_200

class GitHubCommitsUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun emptyRepositoryDisplaysPortugueseEmptyState() {
        CommitsUiMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubCommitsScreen(
                        client = server.client(),
                        accessToken = "token",
                        target = GitHubCommitsTarget(owner = "acme", name = "empty", defaultBranch = "main"),
                        callbacks = GitHubCommitsCallbacks(onBack = {}, onSessionExpired = {}),
                    )
                }
            }
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commits_empty_state").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("commits_empty_state").assertIsDisplayed()
        }
    }

    @Test
    fun paginatesSwitchesBranchesAndOpensCommitDetailWithDiffs() {
        CommitsUiMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubCommitsScreen(
                        client = server.client(),
                        accessToken = "token",
                        target = GitHubCommitsTarget(owner = "acme", name = "app", defaultBranch = "main"),
                        callbacks = GitHubCommitsCallbacks(onBack = {}, onSessionExpired = {}),
                    )
                }
            }
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commit_row_1111111").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("commit_verified_badge_1111111").assertIsDisplayed()
            compose.onNodeWithTag("commits_load_more_button").performClick()
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commit_row_2222222").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("commits_ref_button").performClick()
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commits_ref_feature/ui").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("commits_ref_feature/ui").performClick()
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commit_row_3333333").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("commit_row_3333333").performClick()
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commit_detail_headline").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("commit_stats_summary").assertIsDisplayed()
            compose.onNodeWithTag("commit_parent_1111111").assertIsDisplayed()
            compose.onNodeWithTag("commit_file_App.kt").performClick()
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("pr_diff_block").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("commit_file_logo.png").performScrollTo().performClick()
            compose.onNodeWithTag("commit_file_unavailable_diff").assertIsDisplayed()
            compose.onNodeWithTag("commit_file_large.txt").performScrollTo().performClick()
            compose.onNodeWithTag("commit_file_truncated_notice").assertIsDisplayed()
        }
    }

    @Test
    fun offlineModeDisplaysLocalizedBanner() {
        CommitsUiMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubCommitsScreen(
                        client = server.client(),
                        accessToken = "token",
                        target =
                            GitHubCommitsTarget(
                                owner = "acme",
                                name = "app",
                                defaultBranch = "main",
                                isOffline = true,
                            ),
                        callbacks = GitHubCommitsCallbacks(onBack = {}, onSessionExpired = {}),
                    )
                }
            }
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commits_offline_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("commits_offline_banner").assertIsDisplayed()
        }
    }

    @Test
    fun rateLimitDisplaysLocalizedErrorBannerWithRetry() {
        CommitsUiMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubCommitsScreen(
                        client = server.client(),
                        accessToken = "rate-limit",
                        target = GitHubCommitsTarget(owner = "acme", name = "app", defaultBranch = "main"),
                        callbacks = GitHubCommitsCallbacks(onBack = {}, onSessionExpired = {}),
                    )
                }
            }
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commits_error_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("commits_retry_button").assertIsDisplayed()
        }
    }

    @Test
    fun codeBrowserHeaderOpensCommitsForActiveBranch() {
        CommitsUiMockServer().use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubCodeBrowserScreen(
                        client = server.client(),
                        accessToken = "token",
                        owner = "acme",
                        name = "app",
                        defaultBranch = "main",
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("code_commits_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_commits_button").performClick()
            compose.waitUntil(UI_WAIT_TIMEOUT_MS) {
                compose.onAllNodesWithTag("commit_row_1111111").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Primeiro commit na main").assertIsDisplayed()
        }
    }

    private class CommitsUiMockServer : AutoCloseable {
        private val socket = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        private val baseUrl = "http://127.0.0.1:${socket.localPort}"
        private val worker =
            Thread {
                while (!socket.isClosed) {
                    val conn = runCatching { socket.accept() }.getOrNull() ?: break
                    conn.use(::handle)
                }
            }.apply { start() }

        fun client() = GitHubHttpClient(URI.create("$baseUrl/"))

        private fun handle(conn: java.net.Socket) {
            val reader = BufferedReader(InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            var auth = ""
            var line = reader.readLine()
            while (!line.isNullOrEmpty()) {
                if (line.startsWith("Authorization:", ignoreCase = true)) {
                    auth = line.substringAfter(':').trim()
                }
                line = reader.readLine()
            }
            val (code, headers, body) = route(path, auth)
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            val responseHeader =
                buildString {
                    append("HTTP/1.1 $code OK\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                    headers.forEach { (k, v) -> append("$k: $v\r\n") }
                    append("Connection: close\r\n\r\n")
                }
            conn.getOutputStream().apply {
                write(responseHeader.toByteArray(StandardCharsets.UTF_8))
                write(bytes)
                flush()
            }
        }

        private fun route(
            path: String,
            auth: String,
        ): Triple<Int, Map<String, String>, String> =
            when {
                auth == "Bearer rate-limit" -> {
                    Triple(MOCK_HTTP_RATE_LIMIT, mapOf("Retry-After" to "60"), """{"message":"Rate limit"}""")
                }

                path.startsWith("/repos/acme/empty/commits") -> {
                    Triple(MOCK_HTTP_CONFLICT, emptyMap(), """{"message":"Git Repository is empty."}""")
                }

                path.contains("/branches") -> {
                    Triple(MOCK_HTTP_OK, emptyMap(), """[{"name":"main"},{"name":"feature/ui"}]""")
                }

                path.contains("/tags") -> {
                    Triple(MOCK_HTTP_OK, emptyMap(), "[]")
                }

                path.contains("/contents") -> {
                    Triple(MOCK_HTTP_OK, emptyMap(), """[{"name":"App.kt","path":"App.kt","type":"file"}]""")
                }

                path.contains("sha=feature%2Fui") -> {
                    Triple(
                        MOCK_HTTP_OK,
                        emptyMap(),
                        """[{"sha":"3333333444444455555556666666777777788888","commit":{"message":"Ajuste na branch feature\n\nDescrição longa"},"author":{"login":"carol"}}]""",
                    )
                }

                path.contains("page=2") -> {
                    Triple(
                        MOCK_HTTP_OK,
                        emptyMap(),
                        """[{"sha":"2222222333333344444445555555666666677777","commit":{"message":"Segundo commit paginado"},"author":{"login":"bob"}}]""",
                    )
                }

                path.startsWith("/repos/acme/app/commits?") -> {
                    val nextHeader = """<$baseUrl/repos/acme/app/commits?sha=main&per_page=30&page=2>; rel="next""""
                    val body =
                        """[{"sha":"1111111222222233333334444444555555566666","commit":{"message":"Primeiro commit na main","verification":{"verified":true,"reason":"valid"}},"author":{"login":"alice"}}]"""
                    Triple(MOCK_HTTP_OK, mapOf("Link" to nextHeader), body)
                }

                path.startsWith("/repos/acme/app/commits/3333333") -> {
                    val largePatch = "@@ -1,1 +1,1 @@\\n+" + "a".repeat(TRUNCATED_PATCH_REPEATS * 20)
                    val body =
                        """
                        {
                          "sha": "3333333444444455555556666666777777788888",
                          "commit": { "message": "Ajuste na branch feature\n\nDescrição longa", "author": { "name": "Carol", "date": "2026-12-20T12:00:00Z" } },
                          "author": { "login": "carol" },
                          "parents": [{ "sha": "1111111222222233333334444444555555566666" }],
                          "stats": { "additions": 10, "deletions": 2, "total": 12 },
                          "files": [
                            { "filename": "App.kt", "status": "modified", "additions": 10, "deletions": 2, "changes": 12, "patch": "@@ -1,1 +1,2 @@\n-old\n+new\n+more" },
                            { "filename": "logo.png", "status": "added", "additions": 0, "deletions": 0, "changes": 0, "patch": null },
                            { "filename": "large.txt", "status": "modified", "additions": 1, "deletions": 0, "changes": 1, "patch": "$largePatch" }
                          ]
                        }
                        """.trimIndent()
                    Triple(MOCK_HTTP_OK, emptyMap(), body)
                }

                else -> {
                    Triple(MOCK_HTTP_OK, emptyMap(), "[]")
                }
            }

        override fun close() {
            socket.close()
            worker.join(2_000L)
        }
    }
}
