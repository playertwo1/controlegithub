package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant

private const val HTTP_OK = 200
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_CONFLICT = 409
private const val HTTP_RATE_LIMITED = 429
private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_HOUR = 3_600_000L
private const val MILLIS_PER_DAY = 86_400_000L

class GitHubCommitsTest {
    @Test
    fun pathsEncodeBranchesAndValidateSha() {
        assertEquals(
            "/repos/acme/app/commits?sha=feature%2Fmobile&per_page=30",
            githubCommitsPath("acme", "app", "feature/mobile"),
        )
        assertEquals(
            "/repos/acme/app/commits?per_page=30",
            githubCommitsPath("acme", "app", null),
        )
        assertEquals(
            "/repos/acme/app/commits/abcdef1234567",
            githubCommitDetailPath("acme", "app", "ABCDEF1234567"),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun detailPathRejectsInvalidSha() {
        githubCommitDetailPath("acme", "app", "../etc/passwd")
    }

    @Test
    fun parseGitHubCommitsExtractsSummaryAuthorVerificationAndParents() {
        val json =
            """
            [
              {
                "sha": "1111111222222233333334444444555555566666",
                "commit": {
                  "message": "Adicionar tela de commits\n\nDetalhes extras do commit.",
                  "author": { "name": "Alice Dev", "date": "2026-12-20T12:00:00Z" },
                  "verification": { "verified": true, "reason": "valid" }
                },
                "author": { "login": "alice" },
                "parents": [{ "sha": "9999999888888877777776666666555555544444" }]
              },
              {
                "sha": "aaaaaaa111111122222223333333444444455555",
                "commit": {
                  "message": "Commit sem login",
                  "author": { "name": "Bob Local", "date": "2026-12-19T12:00:00Z" }
                },
                "author": null,
                "parents": []
              }
            ]
            """.trimIndent()
        val commits = parseGitHubCommits(json)
        assertEquals(2, commits.size)
        assertEquals("1111111", commits[0].shortSha)
        assertEquals("Adicionar tela de commits", commits[0].headline)
        assertEquals("@alice", commits[0].displayAuthor)
        assertTrue(commits[0].verification?.verified == true)
        assertEquals(listOf("9999999888888877777776666666555555544444"), commits[0].parentShas)
        assertEquals("Bob Local", commits[1].displayAuthor)
        assertNull(commits[1].verification)
    }

    @Test
    fun parseGitHubCommitDetailExtractsStatsParentsAndFiles() {
        val json =
            """
            {
              "sha": "1111111222222233333334444444555555566666",
              "commit": {
                "message": "Refatorar parser\n\nCorpo completo da mensagem.",
                "author": { "name": "Alice", "date": "2026-12-20T12:00:00Z" },
                "verification": { "verified": true, "reason": "valid" }
              },
              "author": { "login": "alice" },
              "parents": [{ "sha": "abcdef1234567890abcdef1234567890abcdef12" }],
              "stats": { "additions": 12, "deletions": 3, "total": 15 },
              "files": [
                {
                  "filename": "src/App.kt",
                  "previous_filename": "src/OldApp.kt",
                  "status": "renamed",
                  "additions": 12,
                  "deletions": 3,
                  "changes": 15,
                  "patch": "@@ -1,2 +1,3 @@\n-old\n+new"
                },
                {
                  "filename": "assets/icon.png",
                  "status": "added",
                  "additions": 0,
                  "deletions": 0,
                  "changes": 0,
                  "patch": null
                }
              ]
            }
            """.trimIndent()
        val detail = parseGitHubCommitDetail(json)
        assertEquals("Refatorar parser", detail.headline)
        assertEquals("Corpo completo da mensagem.", detail.messageBody)
        assertEquals(1, detail.parents.size)
        assertEquals("abcdef1", detail.parents[0].shortSha)
        assertEquals(12, detail.stats?.additions)
        assertEquals(3, detail.stats?.deletions)
        assertEquals(2, detail.files.size)
        assertEquals("src/OldApp.kt", detail.files[0].previousFilename)
        assertEquals("Renomeado", commitFileStatusLabel(detail.files[0].status))
        assertNull(detail.files[1].patch)
        assertEquals("Adicionado", commitFileStatusLabel(detail.files[1].status))
    }

    @Test
    fun commitsPagerPaginatesAndHandlesEmptyRepo409() {
        CommitsMockServer().use { server ->
            val pager =
                GitHubCommitsPager(
                    client = server.client(),
                    accessToken = "token",
                    query = GitHubCommitsQuery("acme", "app", "main"),
                )
            val first = pager.loadNext() as PagedFetchResult.Loaded
            assertEquals(1, first.items.size)
            assertTrue(first.hasNext)
            val second = pager.loadNext() as PagedFetchResult.Loaded
            assertEquals(2, second.items.size)
            assertFalse(second.hasNext)

            val emptyPager =
                GitHubCommitsPager(
                    client = server.client(),
                    accessToken = "token",
                    query = GitHubCommitsQuery("acme", "empty-repo", "main"),
                )
            val emptyResult = emptyPager.loadNext() as PagedFetchResult.Loaded
            assertTrue(emptyResult.items.isEmpty())
            assertFalse(emptyResult.hasNext)
        }
    }

    @Test
    fun commitDetailLoaderHandlesSuccessRateLimitAndUnauthorized() {
        CommitsMockServer().use { server ->
            val loaded =
                loadGitHubCommitDetail(
                    client = server.client(),
                    accessToken = "token",
                    owner = "acme",
                    name = "app",
                    sha = "1111111222222233333334444444555555566666",
                )
            assertTrue(loaded is GitHubCommitDetailResult.Loaded)

            val unauth =
                loadGitHubCommitDetail(
                    client = server.client(),
                    accessToken = "expired",
                    owner = "acme",
                    name = "app",
                    sha = "1111111222222233333334444444555555566666",
                )
            assertTrue(unauth is GitHubCommitDetailResult.Unauthorized)

            val limited =
                loadGitHubCommitDetail(
                    client = server.client(),
                    accessToken = "rate-limit",
                    owner = "acme",
                    name = "app",
                    sha = "1111111222222233333334444444555555566666",
                )
            assertTrue(limited is GitHubCommitDetailResult.RateLimited)
        }
    }

    @Test
    fun formatCommitRelativeTimeFormatsExpectedBuckets() {
        val now = Instant.parse("2026-12-20T12:00:00Z").toEpochMilli()
        assertEquals("agora", formatCommitRelativeTime(Instant.ofEpochMilli(now - 10_000L), now))
        assertEquals("há 5 min", formatCommitRelativeTime(Instant.ofEpochMilli(now - 5 * MILLIS_PER_MINUTE), now))
        assertEquals("há 2 h", formatCommitRelativeTime(Instant.ofEpochMilli(now - 2 * MILLIS_PER_HOUR), now))
        assertEquals("há 3 d", formatCommitRelativeTime(Instant.ofEpochMilli(now - 3 * MILLIS_PER_DAY), now))
        assertNull(formatCommitRelativeTime(null, now))
    }

    private class CommitsMockServer : AutoCloseable {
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
            val headerBlock =
                buildString {
                    append("HTTP/1.1 $code OK\r\n")
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                    headers.forEach { (k, v) -> append("$k: $v\r\n") }
                    append("Connection: close\r\n\r\n")
                }
            conn.getOutputStream().apply {
                write(headerBlock.toByteArray(StandardCharsets.UTF_8))
                write(bytes)
                flush()
            }
        }

        private fun route(
            path: String,
            auth: String,
        ): Triple<Int, Map<String, String>, String> =
            when {
                auth == "Bearer expired" -> {
                    Triple(HTTP_UNAUTHORIZED, emptyMap(), """{"message":"Bad credentials"}""")
                }

                auth == "Bearer rate-limit" -> {
                    Triple(HTTP_RATE_LIMITED, mapOf("Retry-After" to "60"), """{"message":"Rate limit"}""")
                }

                path.startsWith("/repos/acme/empty-repo/commits") -> {
                    Triple(HTTP_CONFLICT, emptyMap(), """{"message":"Git Repository is empty."}""")
                }

                path.contains("page=2") -> {
                    val page2 =
                        """[{"sha":"2222222333333344444445555555666666677777","commit":{"message":"Segundo commit"}}]"""
                    Triple(HTTP_OK, emptyMap(), page2)
                }

                path.startsWith("/repos/acme/app/commits?") -> {
                    val nextUrl = "$baseUrl/repos/acme/app/commits?sha=main&per_page=30&page=2"
                    val sha = "1111111222222233333334444444555555566666"
                    val page1 = """[{"sha":"$sha","commit":{"message":"Primeiro commit"}}]"""
                    Triple(HTTP_OK, mapOf("Link" to """<$nextUrl>; rel="next""""), page1)
                }

                path.startsWith("/repos/acme/app/commits/1111111") -> {
                    val sha = "1111111222222233333334444444555555566666"
                    val detail = """{"sha":"$sha","commit":{"message":"Detalhe"},"files":[]}"""
                    Triple(HTTP_OK, emptyMap(), detail)
                }

                else -> {
                    Triple(HTTP_OK, emptyMap(), "[]")
                }
            }

        override fun close() {
            socket.close()
            worker.join(2_000L)
        }
    }
}
