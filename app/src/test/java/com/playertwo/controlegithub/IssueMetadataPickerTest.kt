package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

class IssueMetadataPickerTest {
    @Test
    fun pathsEncodeRepositorySegmentsAndRejectInvalidRepositories() {
        assertEquals(
            "/repos/playertwo1/controlegithub/labels?per_page=100",
            githubRepositoryLabelsPath("playertwo1/controlegithub"),
        )
        assertEquals(
            "/repos/playertwo1/controlegithub/assignees?per_page=100",
            githubRepositoryAssigneesPath("playertwo1/controlegithub"),
        )

        var invalidLabels = false
        try {
            githubRepositoryLabelsPath("../evil")
        } catch (_: IllegalArgumentException) {
            invalidLabels = true
        }
        assertTrue(invalidLabels)

        var invalidAssignees = false
        try {
            githubRepositoryAssigneesPath("missing-slash")
        } catch (_: IllegalArgumentException) {
            invalidAssignees = true
        }
        assertTrue(invalidAssignees)
    }

    @Test
    fun parseGitHubRepositoryLabelsParsesValidItemsAndNormalizesColors() {
        val json =
            """
            [
                {"name": "bug", "color": "D73A4A", "description": "Something isn't working"},
                {"name": "enhancement", "color": "#a2eeef", "description": null},
                {"name": "docs", "color": "invalid", "description": "  Documentation  "},
                {"name": "   ", "color": "000000"}
            ]
            """.trimIndent()

        val labels = parseGitHubRepositoryLabels(json)
        assertEquals(3, labels.size)
        assertEquals(GitHubRepositoryLabel("bug", "d73a4a", "Something isn't working"), labels[0])
        assertEquals(GitHubRepositoryLabel("enhancement", "a2eeef", null), labels[1])
        assertEquals(GitHubRepositoryLabel("docs", null, "Documentation"), labels[2])
    }

    @Test(expected = IOException::class)
    fun parseGitHubRepositoryLabelsRejectsNonObjectEntry() {
        parseGitHubRepositoryLabels("""["not-an-object"]""")
    }

    @Test
    fun parseGitHubRepositoryAssigneesParsesLoginsAndSkipsBlank() {
        val json =
            """
            [
                {"login": "alice", "avatar_url": "https://avatars.githubusercontent.com/u/1"},
                {"login": "bob", "avatar_url": null},
                {"login": "  "}
            ]
            """.trimIndent()

        val assignees = parseGitHubRepositoryAssignees(json)
        assertEquals(2, assignees.size)
        assertEquals(
            GitHubRepositoryAssignee("alice", "https://avatars.githubusercontent.com/u/1"),
            assignees[0],
        )
        assertEquals(GitHubRepositoryAssignee("bob", null), assignees[1])
    }

    @Test
    fun labelPagerFollowsLinkHeaderAndRespectsMaxPages() =
        MetadataServerFixture { path, port ->
            when {
                path.endsWith("/labels?per_page=100") -> {
                    ServerResponse(
                        status = 200,
                        body = """[{"name":"bug","color":"d73a4a"},{"name":"ui","color":"0075ca"}]""",
                        link = """<http://127.0.0.1:$port/repos/acme/app/labels?per_page=100&page=2>; rel="next"""",
                    )
                }

                path.contains("page=2") -> {
                    ServerResponse(
                        status = 200,
                        body = """[{"name":"BUG","color":"d73a4a"},{"name":"enhancement","color":"a2eeef"}]""",
                        link = """<http://127.0.0.1:$port/repos/acme/app/labels?per_page=100&page=3>; rel="next"""",
                    )
                }

                else -> {
                    ServerResponse(
                        status = 200,
                        body = """[{"name":"wontfix","color":"ffffff"}]""",
                    )
                }
            }
        }.use { fixture ->
            val pager = GitHubRepositoryLabelPager(fixture.client(), "token", "acme/app")
            val bounded = pager.loadAll(maxPages = 2)
            assertTrue(bounded is IssueMetadataLoadResult.Loaded)
            val loaded = bounded as IssueMetadataLoadResult.Loaded
            assertEquals(listOf("bug", "ui", "enhancement"), loaded.items.map(GitHubRepositoryLabel::name))
            assertTrue(loaded.hasMore)
            assertEquals(2, fixture.requestedPaths.size)
        }

    @Test
    fun assigneePagerLoadsPagesAndSurfacesFailure() =
        MetadataServerFixture { path, _ ->
            if (path.contains("broken")) {
                ServerResponse(status = 403, body = """{"message":"Forbidden"}""")
            } else {
                ServerResponse(status = 200, body = """[{"login":"alice"},{"login":"bob"}]""")
            }
        }.use { fixture ->
            val okPager = GitHubRepositoryAssigneePager(fixture.client(), "token", "acme/app")
            val okResult = okPager.loadAll()
            assertTrue(okResult is IssueMetadataLoadResult.Loaded)
            assertEquals(
                listOf("alice", "bob"),
                (okResult as IssueMetadataLoadResult.Loaded).items.map(GitHubRepositoryAssignee::login),
            )

            val errPager = GitHubRepositoryAssigneePager(fixture.client(), "token", "acme/broken")
            val errResult = errPager.loadAll()
            assertTrue(errResult is IssueMetadataLoadResult.Failed)
            assertEquals(GitHubHttpError.FORBIDDEN, (errResult as IssueMetadataLoadResult.Failed).error)
        }

    @Test
    fun filterAndToggleHelpersHandleSearchQueriesAndCaseInsensitiveSelection() {
        val labels =
            listOf(
                GitHubRepositoryLabel("bug", "d73a4a", "Unexpected crash"),
                GitHubRepositoryLabel("enhancement", "a2eeef", "New feature request"),
            )
        assertEquals(2, filterRepositoryLabels(labels, "").size)
        assertEquals(listOf("bug"), filterRepositoryLabels(labels, "CRASH").map(GitHubRepositoryLabel::name))
        assertEquals(
            listOf("enhancement"),
            filterRepositoryLabels(labels, "enh").map(GitHubRepositoryLabel::name),
        )

        val assignees =
            listOf(
                GitHubRepositoryAssignee("alice", null),
                GitHubRepositoryAssignee("bob", null),
            )
        assertEquals(listOf("alice"), filterRepositoryAssignees(assignees, "@ALI").map(GitHubRepositoryAssignee::login))
        assertEquals(2, filterRepositoryAssignees(assignees, "  ").size)

        val added = toggleMetadataSelection(emptyList(), "bug")
        assertEquals(listOf("bug"), added)
        val removed = toggleMetadataSelection(added, "BUG")
        assertEquals(emptyList<String>(), removed)
        assertEquals(listOf("bug"), toggleMetadataSelection(added, "   "))

        assertEquals(0xFFD73A4AL, parseLabelColorArgb("#D73A4A"))
        assertEquals(0xFF0075CAL, parseLabelColorArgb("0075ca"))
        assertNull(parseLabelColorArgb("xyz"))
        assertNull(parseLabelColorArgb(null))
    }

    private data class ServerResponse(
        val status: Int,
        val body: String,
        val link: String? = null,
    )

    private class MetadataServerFixture(
        private val responder: (path: String, port: Int) -> ServerResponse,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requestedPaths = CopyOnWriteArrayList<String>()

        init {
            server.createContext("/") { exchange ->
                val path = exchange.requestURI.toString()
                requestedPaths += path
                val response = responder(path, server.address.port)
                response.link?.let { exchange.responseHeaders.add("Link", it) }
                val bytes = response.body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(response.status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:${server.address.port}/"),
                connectTimeoutMillis = 1_000,
                readTimeoutMillis = 1_000,
            )

        override fun close() = server.stop(0)
    }
}
