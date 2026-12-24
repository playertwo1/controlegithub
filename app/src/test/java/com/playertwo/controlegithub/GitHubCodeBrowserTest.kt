package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class GitHubCodeBrowserTest {
    @Test fun contentsPathUsesRefAndDoesNotGuessBranch() {
        assertEquals(
            "/repos/acme/app/contents?ref=main",
            githubContentsPath("acme", "app", "", "main"),
        )
        assertEquals(
            "/repos/acme/app/contents/src/App.kt?ref=release%2F1",
            githubContentsPath("acme", "app", "src/App.kt", "release/1"),
        )
        assertEquals("/repos/acme/app/tags?per_page=100", githubRefListPath("acme", "app", "tags"))
    }

    @Test fun directorySortsFoldersFirstAndFileDecodesText() {
        val listing =
            parseCodeListing(
                """[{"name":"b.kt","path":"b.kt","type":"file","size":3},{"name":"src","path":"src","type":"dir","size":0}]""",
            )
        val directory = listing as CodeListing.Directory
        assertEquals(listOf("src", "b.kt"), directory.entries.map { it.name })
        assertEquals(CodeEntryKind.DIR, directory.entries.first().kind)

        val encoded = Base64.getEncoder().encodeToString("fun main()".toByteArray())
        val file =
            parseCodeListing(
                """{"name":"App.kt","path":"App.kt","type":"file","size":11,"encoding":"base64","content":"$encoded","html_url":"https://github.com/acme/app/blob/main/App.kt"}""",
            ) as CodeListing.File
        val text = file.body as CodeFileBody.Text
        assertEquals("fun main()", text.text)
        assertEquals(CodeLanguage.KOTLIN, text.language)
        assertEquals(listOf("main", "v1"), parseRefNames("""[{"name":"main"},{"name":"v1"},{"name":" "}]"""))
    }

    @Test fun oversizedOrBinaryFileDoesNotBecomeBrokenText() {
        val large =
            parseCodeListing(
                """{"name":"big.bin","path":"big.bin","type":"file","size":1048577,"encoding":"none","content":"","html_url":"https://github.com/acme/app/blob/main/big.bin"}""",
            ) as CodeListing.File
        assertTrue(large.body is CodeFileBody.Unavailable)
        assertEquals("https://github.com/acme/app/blob/main/big.bin", (large.body as CodeFileBody.Unavailable).htmlUrl)

        val binary = Base64.getEncoder().encodeToString(byteArrayOf(0x00, 0x01))
        val broken =
            parseCodeListing(
                """{"name":"a.dat","path":"a.dat","type":"file","size":2,"encoding":"base64","content":"$binary"}""",
            ) as CodeListing.File
        assertTrue(broken.body is CodeFileBody.Unavailable)
        assertNull((broken.body as CodeFileBody.Unavailable).htmlUrl)
    }

    @Test fun kotlinHighlightMarksKeywordAndString() {
        val line = "fun main() { \"oi\" }"
        val tokens = highlightCode(line, CodeLanguage.KOTLIN)
        assertTrue(tokens.any { it.kind == CodeTokenKind.KEYWORD && line.substring(it.start, it.end) == "fun" })
        assertTrue(tokens.any { it.kind == CodeTokenKind.STRING && line.substring(it.start, it.end) == "\"oi\"" })
    }

    @Test fun lookupReadsContentsForTheSelectedRef() {
        codeServer(200, """[{"name":"src","path":"src","type":"dir"}]""").use { server ->
            val result = loadCodeListing(server.client(), "token", "acme", "app", "", "develop")
            val directory = (result as CodeLoad.Found).listing as CodeListing.Directory
            assertEquals("src", directory.entries.single().name)
            assertTrue(server.path.startsWith("/repos/acme/app/contents?ref=develop"))
        }
    }

    @Test fun directoryPreservesSpecialEntryTypesAndLabels() {
        val json =
            """[
                {"name":"link-readme","path":"link-readme","type":"symlink"},
                {"name":"vendor","path":"vendor","type":"submodule"},
                {"name":"mystery","path":"mystery","type":"custom"}
            ]"""
        val directory = parseCodeListing(json) as CodeListing.Directory
        assertEquals(listOf("link-readme", "mystery", "vendor"), directory.entries.map { it.name })
        assertTrue(directory.entries.all { it.kind == CodeEntryKind.OTHER })
        val byName = directory.entries.associateBy { it.name }
        assertEquals("symlink", byName.getValue("link-readme").rawType)
        assertEquals("Symlink", codeEntryTypeLabel(byName.getValue("link-readme")))
        assertEquals("submodule", byName.getValue("vendor").rawType)
        assertEquals("Submódulo", codeEntryTypeLabel(byName.getValue("vendor")))
        assertEquals("Especial", codeEntryTypeLabel(byName.getValue("mystery")))
    }

    @Test fun loadRefNamesReturnsFailedOnServerError() {
        codeServer(500, """{"message":"server error"}""").use { server ->
            assertEquals(RefLoad.Failed, loadRefNames(server.client(), "token", "acme", "app", "branches"))
        }
    }

    @Test fun loadRepositoryRefsFetchesBranchesAndTagsConcurrently() =
        runBlocking {
            val bothArrived = CountDownLatch(2)
            val inFlight = AtomicInteger(0)
            val maxInFlight = AtomicInteger(0)
            val executor = Executors.newCachedThreadPool()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = executor
            server.createContext("/") { exchange ->
                val current = inFlight.incrementAndGet()
                maxInFlight.accumulateAndGet(current, Math::max)
                try {
                    bothArrived.countDown()
                    assertTrue(
                        "Expected branches and tags requests in flight together",
                        bothArrived.await(2, TimeUnit.SECONDS),
                    )
                    val path = exchange.requestURI.rawPath
                    val body =
                        if (path.endsWith("/branches")) {
                            """[{"name":"main"},{"name":"develop"}]"""
                        } else {
                            """[{"name":"v1.0"},{"name":"main"}]"""
                        }
                    val bytes = body.toByteArray()
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                } finally {
                    inFlight.decrementAndGet()
                }
            }
            server.start()
            try {
                val client = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))
                val loaded = loadRepositoryRefs(client, "token", "acme", "app", "main") as CodeRefsLoad.Loaded
                assertEquals(listOf("main", "develop", "v1.0"), loaded.refs)
                assertFalse(loaded.partialFailure)
                assertTrue("Expected >= 2 in-flight requests, got ${maxInFlight.get()}", maxInFlight.get() >= 2)
            } finally {
                server.stop(0)
                executor.shutdownNow()
            }
        }

    @Test fun loadRepositoryRefsIsolatesPartialFailuresAndDetectsUnauthorized() =
        runBlocking {
            val responses =
                mutableMapOf(
                    "/repos/acme/app/branches" to (200 to """[{"name":"develop"}]"""),
                    "/repos/acme/app/tags" to (500 to """{"message":"server error"}"""),
                )
            val executor = Executors.newCachedThreadPool()
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = executor
            server.createContext("/") { exchange ->
                val (status, body) = responses[exchange.requestURI.rawPath] ?: (404 to "{}")
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            try {
                val client = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))

                val branchesOnly = loadRepositoryRefs(client, "token", "acme", "app", "main") as CodeRefsLoad.Loaded
                assertEquals(listOf("main", "develop"), branchesOnly.refs)
                assertTrue(branchesOnly.partialFailure)

                responses["/repos/acme/app/branches"] = 500 to """{"message":"server error"}"""
                responses["/repos/acme/app/tags"] = 200 to """[{"name":"v2.0"}]"""
                val tagsOnly = loadRepositoryRefs(client, "token", "acme", "app", "main") as CodeRefsLoad.Loaded
                assertEquals(listOf("main", "v2.0"), tagsOnly.refs)
                assertTrue(tagsOnly.partialFailure)

                responses["/repos/acme/app/branches"] = 200 to """[{"name":"develop"}]"""
                responses["/repos/acme/app/tags"] = 401 to """{"message":"unauthorized"}"""
                assertEquals(CodeRefsLoad.Unauthorized, loadRepositoryRefs(client, "token", "acme", "app", "main"))
            } finally {
                server.stop(0)
                executor.shutdownNow()
            }
        }

    @Test fun repoCodeSearchPathIncludesRepoQualifierAndPagination() {
        assertEquals(
            "/search/code?q=fun+main+repo%3Aacme%2Fapp&page=2&per_page=25",
            githubRepoCodeSearchPath("acme", "app", "fun main", page = 2, perPage = 25),
        )
    }

    @Test fun parseRepoCodeSearchExtractsPathsAndTextMatchSnippets() {
        val json =
            """{
                "total_count": 2,
                "items": [
                    {
                        "name": "App.kt",
                        "path": "src/App.kt",
                        "text_matches": [
                            {"fragment": "fun main() { println(\"hi\") }"}
                        ]
                    },
                    {
                        "name": "Util.kt",
                        "path": "src/Util.kt"
                    }
                ]
            }"""
        val page = parseRepoCodeSearch(json)
        assertEquals(2, page.totalCount)
        assertEquals(2, page.items.size)
        assertEquals("App.kt", page.items[0].name)
        assertEquals("src/App.kt", page.items[0].path)
        assertEquals(listOf("fun main() { println(\"hi\") }"), page.items[0].snippets)
        assertEquals(emptyList<String>(), page.items[1].snippets)
    }

    @Test(expected = Exception::class)
    fun parseRepoCodeSearchRejectsMalformedJson() {
        parseRepoCodeSearch("""{"total_count": 1}""")
    }

    @Test fun repoTreePathEncodesRefAndUsesRecursiveFlag() {
        assertEquals(
            "/repos/acme/app/git/trees/release%2F1.0?recursive=1",
            githubRepoTreePath("acme", "app", "release/1.0"),
        )
    }

    @Test fun parseRepoTreeFilesFiltersBlobsAndPreservesTruncatedFlag() {
        val json =
            """{
                "truncated": true,
                "tree": [
                    {"path": "src", "type": "tree"},
                    {"path": "src/App.kt", "type": "blob"},
                    {"path": "README.md", "type": "blob"},
                    {"path": "sub", "type": "commit"}
                ]
            }"""
        val tree = parseRepoTreeFiles(json)
        assertTrue(tree.truncated)
        assertEquals(listOf("src/App.kt", "README.md"), tree.paths)
    }

    @Test(expected = Exception::class)
    fun parseRepoTreeFilesRejectsMalformedJson() {
        parseRepoTreeFiles("""{"truncated": false}""")
    }

    @Test fun loadRepoCodeSearchSendsTextMatchAcceptHeaderAndHandlesRateLimit403() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var capturedAccept: String? = null
        var statusToReturn = 200
        server.createContext("/") { exchange ->
            capturedAccept = exchange.requestHeaders.getFirst("Accept")
            val body =
                if (statusToReturn == 200) {
                    """{"total_count":1,"items":[{"name":"App.kt","path":"src/App.kt",""" +
                        """"text_matches":[{"fragment":"fun main()"}]}]}"""
                } else {
                    """{"message":"API rate limit exceeded"}"""
                }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(statusToReturn, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"), 1_000, 1_000)
            val found = loadRepoCodeSearch(client, "token", "acme", "app", "main") as CodeSearchLoad.Found
            assertEquals(GITHUB_TEXT_MATCH_ACCEPT, capturedAccept)
            assertEquals(
                "src/App.kt",
                found.page.items
                    .single()
                    .path,
            )

            statusToReturn = 403
            val limited = loadRepoCodeSearch(client, "token", "acme", "app", "main")
            assertTrue(limited is CodeSearchLoad.RateLimited)

            statusToReturn = 401
            assertEquals(CodeSearchLoad.Unauthorized, loadRepoCodeSearch(client, "token", "acme", "app", "main"))
        } finally {
            server.stop(0)
        }
    }

    @Test fun filterRepoTreePathsRanksFilenameMatchesAheadOfPathMatches() {
        val paths =
            listOf(
                "docs/browser/guide.md",
                "src/GitHubCodeBrowser.kt",
                "src/browser/App.kt",
                "src/BrowserScreen.kt",
            )
        assertEquals(
            listOf("src/BrowserScreen.kt", "src/GitHubCodeBrowser.kt", "src/browser/App.kt", "docs/browser/guide.md"),
            filterRepoTreePaths(paths, "browser"),
        )
        assertEquals(paths.take(2), filterRepoTreePaths(paths, " ", limit = 2))
    }

    @Test fun loadRepoTreeFilesLoadsPathsAndHandlesUnauthorizedAndRateLimit() {
        codeServer(
            status = 200,
            body = """{"truncated":false,"tree":[{"path":"App.kt","type":"blob"}]}""",
        ).use { server ->
            val found = loadRepoTreeFiles(server.client(), "token", "acme", "app", "main") as RepoTreeLoad.Found
            assertEquals(listOf("App.kt"), found.tree.paths)
            assertFalse(found.tree.truncated)
            assertEquals("/repos/acme/app/git/trees/main?recursive=1", server.path)
        }

        codeServer(status = 401, body = """{"message":"unauthorized"}""").use { server ->
            assertEquals(RepoTreeLoad.Unauthorized, loadRepoTreeFiles(server.client(), "token", "acme", "app", "main"))
        }

        codeServer(status = 403, body = """{"message":"rate limit"}""").use { server ->
            assertTrue(loadRepoTreeFiles(server.client(), "token", "acme", "app", "main") is RepoTreeLoad.RateLimited)
        }
    }

    private fun codeServer(
        status: Int,
        body: String,
    ) = object : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var path = ""

        init {
            server.createContext("/") { exchange ->
                path = exchange.requestURI.toString()
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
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
