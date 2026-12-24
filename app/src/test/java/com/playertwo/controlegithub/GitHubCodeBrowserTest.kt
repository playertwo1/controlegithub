package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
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

    @Test fun repoCodeSearchPathAndTreePathEncodeAndValidateInputs() {
        assertEquals(
            "/search/code?q=fun+main+repo%3Aacme%2Fapp&per_page=30&page=1",
            githubRepoCodeSearchPath("acme", "app", "  fun main  "),
        )
        assertEquals(
            "/search/code?q=NavHost+repo%3Aacme%2Fapp&per_page=50&page=2",
            githubRepoCodeSearchPath("acme", "app", "NavHost", page = 2, perPage = 50),
        )
        assertEquals(
            "/repos/acme/app/git/trees/release%2F1?recursive=1",
            githubRepoTreePath("acme", "app", "release/1"),
        )
        assertTrue(
            runCatching { githubRepoCodeSearchPath("acme", "app", "   ") }.exceptionOrNull()
                is IllegalArgumentException,
        )
        assertTrue(
            runCatching { githubRepoCodeSearchPath("acme", "app", "main", page = 0) }.exceptionOrNull()
                is IllegalArgumentException,
        )
        assertTrue(
            runCatching { githubRepoCodeSearchPath("acme", "app", "main", perPage = 101) }.exceptionOrNull()
                is IllegalArgumentException,
        )
        assertTrue(
            runCatching { githubRepoTreePath("acme", "app", " ") }.exceptionOrNull()
                is IllegalArgumentException,
        )
    }

    @Test fun parseRepoCodeSearchExtractsSnippetsAndRejectsMalformedJson() {
        val json =
            """{
                "total_count": 2,
                "items": [
                    {
                        "name": "App.kt",
                        "path": "src/App.kt",
                        "text_matches": [
                            {"fragment": "fun main() {\n  println()\n}"},
                            {"fragment": "fun main() {\n  println()\n}"},
                            {"fragment": "val app = App()"}
                        ]
                    },
                    {"name": "App.kt", "path": "src/App.kt"},
                    {"path": "README.md"}
                ]
            }"""
        val matches = parseRepoCodeSearch(json)
        assertEquals(2, matches.size)
        assertEquals("App.kt", matches[0].name)
        assertEquals("src/App.kt", matches[0].path)
        assertEquals(listOf("fun main() {\n  println()\n}", "val app = App()"), matches[0].snippets)
        assertEquals("README.md", matches[1].name)
        assertEquals(emptyList<String>(), matches[1].snippets)

        assertEquals(emptyList<RepoCodeMatch>(), parseRepoCodeSearch("""{"items":[]}"""))
        assertTrue(runCatching { parseRepoCodeSearch("not json") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { parseRepoCodeSearch("""{"items":"bad"}""") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { parseRepoCodeSearch("""{"items":["bad"]}""") }.exceptionOrNull() is IOException)
    }

    @Test fun parseRepoTreeFilesFiltersBlobsPreservesTruncatedAndRejectsMalformedJson() {
        val json =
            """{
                "truncated": true,
                "tree": [
                    {"path": "src", "type": "tree"},
                    {"path": "src/Main.kt", "type": "blob"},
                    {"path": "app/App.kt", "type": "blob"},
                    {"path": "vendor", "type": "commit"},
                    {"path": "src/Main.kt", "type": "blob"}
                ]
            }"""
        val parsed = parseRepoTreeFiles(json)
        assertTrue(parsed.truncated)
        assertEquals(listOf("app/App.kt", "src/Main.kt"), parsed.paths)

        val notTruncated = parseRepoTreeFiles("""{"truncated":false,"tree":[]}""")
        assertFalse(notTruncated.truncated)
        assertEquals(emptyList<String>(), notTruncated.paths)

        assertTrue(runCatching { parseRepoTreeFiles("{bad") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { parseRepoTreeFiles("""{"truncated":false}""") }.exceptionOrNull() is IOException)
        assertTrue(runCatching { parseRepoTreeFiles("""{"tree":["bad"]}""") }.exceptionOrNull() is IOException)
    }

    @Test fun filterRepoTreeFilesRanksFilenameMatchesAheadOfPathMatches() {
        val paths =
            listOf(
                "docs/browser/guide.md",
                "src/GitHubCodeBrowser.kt",
                "src/browser/App.kt",
                "src/BrowserScreen.kt",
            )
        assertEquals(
            listOf("src/BrowserScreen.kt", "src/GitHubCodeBrowser.kt", "docs/browser/guide.md", "src/browser/App.kt"),
            filterRepoTreeFiles(paths, "browser"),
        )
        assertEquals(listOf("docs/browser/guide.md"), filterRepoTreeFiles(paths, "docs guide"))
        assertEquals(paths.take(2), filterRepoTreeFiles(paths, " ", limit = 2))
    }

    @Test fun loadRepoCodeSearchSendsTextMatchAcceptAndHandlesRateLimitAndTreeLoad() {
        codeServer(
            status = 200,
            body = """{"items":[{"name":"App.kt","path":"src/App.kt","text_matches":[{"fragment":"fun main()"}]}]}""",
        ).use { server ->
            val result = loadRepoCodeSearch(server.client(), "token", "acme", "app", "fun main")
            val found = result as RepoCodeSearchLoad.Found
            assertEquals("src/App.kt", found.matches.single().path)
            assertEquals(listOf("fun main()"), found.matches.single().snippets)
            assertEquals(GITHUB_TEXT_MATCH_ACCEPT, server.acceptHeader)
            assertTrue(server.path.startsWith("/search/code?q=fun+main+repo%3Aacme%2Fapp"))
        }

        codeServer(status = 403, body = """{"message":"rate limit"}""").use { server ->
            val result = loadRepoCodeSearch(server.client(), "token", "acme", "app", "main")
            val failed = result as RepoCodeSearchLoad.Failed
            assertTrue(failed.isRateLimited)
            assertTrue(failed.message.contains("403"))
        }

        codeServer(status = 401, body = """{"message":"unauthorized"}""").use { server ->
            assertEquals(
                RepoCodeSearchLoad.Unauthorized,
                loadRepoCodeSearch(server.client(), "token", "acme", "app", "main"),
            )
            assertEquals(
                RepoTreeLoad.Unauthorized,
                loadRepoTreeFiles(server.client(), "token", "acme", "app", "main"),
            )
        }

        codeServer(
            status = 200,
            body = """{"truncated":false,"tree":[{"path":"App.kt","type":"blob"}]}""",
        ).use { server ->
            val result = loadRepoTreeFiles(server.client(), "token", "acme", "app", "main")
            val found = result as RepoTreeLoad.Found
            assertEquals(listOf("App.kt"), found.tree.paths)
            assertEquals("/repos/acme/app/git/trees/main?recursive=1", server.path)
        }
    }

    private fun codeServer(
        status: Int,
        body: String,
    ) = object : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var path = ""
        var acceptHeader: String? = null

        init {
            server.createContext("/") { exchange ->
                path = exchange.requestURI.toString()
                acceptHeader = exchange.requestHeaders.getFirst("Accept")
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
