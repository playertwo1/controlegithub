package com.playertwo.controlegithub

import androidx.compose.runtime.saveable.SaverScope
import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

class PullRequestInlineCommentsTest {
    @Test
    fun parseReviewCommentsParsesActiveRepliesOutdatedAndSkipsMalformed() {
        val json =
            """
            [
              {
                "id": 202,
                "path": "app/src/Main.kt",
                "line": 14,
                "original_line": 14,
                "side": "RIGHT",
                "body": "Boa ideia!",
                "user": { "login": "carlos" },
                "created_at": "2026-12-16T10:05:00Z",
                "in_reply_to_id": 201,
                "commit_id": "${"a".repeat(40)}"
              },
              {
                "id": 201,
                "path": "app/src/Main.kt",
                "line": 14,
                "original_line": 14,
                "side": "RIGHT",
                "body": "Use per_page=100 aqui.",
                "user": { "login": "mariana" },
                "created_at": "2026-12-16T10:00:00Z",
                "commit_id": "${"a".repeat(40)}"
              },
              {
                "id": 203,
                "path": "app/src/Main.kt",
                "line": null,
                "original_line": 8,
                "side": "LEFT",
                "body": "Linha removida no rebase",
                "user": { "login": "ana" },
                "created_at": "2026-12-16T09:00:00Z"
              },
              {
                "id": 0,
                "path": "invalid"
              }
            ]
            """.trimIndent()

        val comments = parseGitHubPullRequestReviewComments(json)

        assertEquals(3, comments.size)
        assertEquals(203L, comments[0].id)
        assertTrue(comments[0].isOutdated)
        assertEquals(PullRequestDiffSide.LEFT, comments[0].side)
        assertEquals(8, comments[0].originalLine)
        assertNull(comments[0].line)

        assertEquals(201L, comments[1].id)
        assertEquals("mariana", comments[1].author)
        assertEquals(14, comments[1].line)
        assertEquals(PullRequestDiffSide.RIGHT, comments[1].side)

        assertEquals(202L, comments[2].id)
        assertEquals(201L, comments[2].inReplyToId)
    }

    @Test
    fun groupReviewCommentThreadsGroupsRepliesAndSeparatesOutdated() {
        val t1 = Instant.parse("2026-12-16T10:00:00Z")
        val t2 = Instant.parse("2026-12-16T10:05:00Z")
        val t3 = Instant.parse("2026-12-16T10:10:00Z")
        val comments =
            listOf(
                GitHubPullRequestReviewComment(
                    id = 10L,
                    path = "GitHubPullRequests.kt",
                    line = 712,
                    originalLine = 712,
                    side = PullRequestDiffSide.RIGHT,
                    body = "Considere per_page=100",
                    author = "mariana",
                    createdAt = t1,
                ),
                GitHubPullRequestReviewComment(
                    id = 11L,
                    path = "GitHubPullRequests.kt",
                    line = 712,
                    originalLine = 712,
                    side = PullRequestDiffSide.RIGHT,
                    body = "Feito!",
                    author = "joao",
                    createdAt = t2,
                    inReplyToId = 10L,
                ),
                GitHubPullRequestReviewComment(
                    id = 12L,
                    path = "GitHubPullRequests.kt",
                    line = null,
                    originalLine = 50,
                    side = PullRequestDiffSide.LEFT,
                    body = "Desatualizado",
                    author = "ana",
                    createdAt = t3,
                ),
            )

        val grouped = groupPullRequestReviewCommentThreads(comments)
        val fileThreads = grouped["GitHubPullRequests.kt"]!!

        assertEquals(2, fileThreads.totalThreadCount)
        assertEquals(3, fileThreads.totalCommentCount)
        val anchor = DiffLineAnchor(712, PullRequestDiffSide.RIGHT)
        val activeThreads = fileThreads.activeByAnchor[anchor]!!
        assertEquals(1, activeThreads.size)
        assertEquals(10L, activeThreads.first().rootCommentId)
        assertEquals(listOf(10L, 11L), activeThreads.first().comments.map { it.id })
        assertEquals(1, fileThreads.outdated.size)
        assertEquals(12L, fileThreads.outdated.first().rootCommentId)
    }

    @Test
    fun diffLineAnchorMappingMatchesAdditionsDeletionsContextAndIgnoresHunkAndMetadata() {
        val patch =
            """
            @@ -10,3 +10,3 @@
             contextLine()
            -deletedLine()
            +addedLine()
            \ No newline at end of file
            """.trimIndent()

        val lines = UnifiedDiffParser.parse(patch)

        assertNull(lines[0].toCommentAnchor())
        assertEquals(DiffLineAnchor(10, PullRequestDiffSide.RIGHT), lines[1].toCommentAnchor())
        assertEquals(
            listOf(
                DiffLineAnchor(10, PullRequestDiffSide.RIGHT),
                DiffLineAnchor(10, PullRequestDiffSide.LEFT),
            ),
            lines[1].matchingThreadAnchors(),
        )
        assertEquals(DiffLineAnchor(11, PullRequestDiffSide.LEFT), lines[2].toCommentAnchor())
        assertEquals(DiffLineAnchor(11, PullRequestDiffSide.RIGHT), lines[3].toCommentAnchor())
        assertNull(lines[4].toCommentAnchor())
    }

    @Test
    fun partitionFileThreadsMovesUnmappedTruncatedLineThreadsToOutdatedSection() {
        val patch =
            """
            @@ -10,2 +10,2 @@
             val a = 1
            +val b = 2
            """.trimIndent()
        val visibleLines = UnifiedDiffParser.parse(patch)
        val grouped =
            groupPullRequestReviewCommentThreads(
                listOf(
                    GitHubPullRequestReviewComment(
                        id = 1L,
                        path = "File.kt",
                        line = 11,
                        originalLine = 11,
                        side = PullRequestDiffSide.RIGHT,
                        body = "Visível",
                        author = "mariana",
                        createdAt = Instant.parse("2026-12-16T10:00:00Z"),
                    ),
                    GitHubPullRequestReviewComment(
                        id = 2L,
                        path = "File.kt",
                        line = 999,
                        originalLine = 999,
                        side = PullRequestDiffSide.RIGHT,
                        body = "Além dos 20.000 caracteres",
                        author = "carlos",
                        createdAt = Instant.parse("2026-12-16T10:01:00Z"),
                    ),
                    GitHubPullRequestReviewComment(
                        id = 3L,
                        path = "File.kt",
                        line = null,
                        originalLine = 4,
                        side = PullRequestDiffSide.LEFT,
                        body = "Desatualizado",
                        author = "ana",
                        createdAt = Instant.parse("2026-12-16T10:02:00Z"),
                    ),
                ),
            )

        val partitioned = partitionFileThreadsForDiff(grouped["File.kt"], visibleLines)

        assertEquals(1, partitioned.visibleByAnchor.size)
        val visibleThread = partitioned.visibleByAnchor[DiffLineAnchor(11, PullRequestDiffSide.RIGHT)]!!.first()
        assertEquals(1L, visibleThread.rootCommentId)
        assertEquals(listOf(3L, 2L), partitioned.outdatedOrUnmapped.map { it.rootCommentId })
    }

    @Test
    fun createPullRequestReviewCommentPostsExpectedPayloadAndParsesResponse() {
        val responseJson =
            """
            {
              "id": 901,
              "path": "GitHubPullRequests.kt",
              "line": 716,
              "original_line": 716,
              "side": "RIGHT",
              "body": "Boa mudança",
              "user": { "login": "maintainer" },
              "created_at": "2026-12-16T12:00:00Z",
              "commit_id": "${"b".repeat(40)}"
            }
            """.trimIndent()
        HttpFixture(201, responseJson).use { fixture ->
            val result =
                createPullRequestReviewComment(
                    client = fixture.client(),
                    accessToken = "token",
                    request =
                        CreatePullRequestReviewCommentRequest(
                            repository = "playertwo1/controlegithub",
                            pullNumber = 142,
                            body = "  Boa mudança  ",
                            commitId = "b".repeat(40),
                            path = "GitHubPullRequests.kt",
                            line = 716,
                            side = PullRequestDiffSide.RIGHT,
                        ),
                )

            assertTrue(result is PullRequestReviewCommentMutationResult.Success)
            val created = (result as PullRequestReviewCommentMutationResult.Success).comment
            assertEquals(901L, created.id)
            assertEquals(716, created.line)
            assertEquals(PullRequestDiffSide.RIGHT, created.side)
            assertEquals("POST", fixture.requestMethod.get())
            assertEquals("/repos/playertwo1/controlegithub/pulls/142/comments", fixture.requestPath.get())
            val expectedBody =
                """{"body":"Boa mudança","commit_id":"${"b".repeat(40)}",""" +
                    """"path":"GitHubPullRequests.kt","line":716,"side":"RIGHT"}"""
            assertEquals(expectedBody, fixture.requestBody.get())
        }
    }

    @Test
    fun createPullRequestReviewCommentValidatesEmptyBodyOfflineAndErrorCodes() {
        HttpFixture(422, """{"message":"Validation Failed"}""").use { fixture ->
            val baseRequest =
                CreatePullRequestReviewCommentRequest(
                    repository = "playertwo1/controlegithub",
                    pullNumber = 142,
                    body = "Texto",
                    commitId = "b".repeat(40),
                    path = "GitHubPullRequests.kt",
                    line = 716,
                    side = PullRequestDiffSide.LEFT,
                )

            assertEquals(
                PullRequestReviewCommentMutationResult.EmptyBody,
                createPullRequestReviewComment(fixture.client(), "token", baseRequest.copy(body = "   ")),
            )
            assertEquals(
                PullRequestReviewCommentMutationResult.Offline,
                createPullRequestReviewComment(fixture.client(), "token", baseRequest, isOffline = true),
            )
            assertEquals(0, fixture.requestCount)

            val staleResult = createPullRequestReviewComment(fixture.client(), "token", baseRequest)
            assertTrue(staleResult is PullRequestReviewCommentMutationResult.Failure)
            val failure = staleResult as PullRequestReviewCommentMutationResult.Failure
            assertEquals(422, failure.statusCode)
            val errorText = pullRequestReviewCommentErrorMessage(failure.error, failure.statusCode)
            assertTrue(errorText.contains("desatualizados"))
        }

        assertEquals(
            "Você não tem permissão para comentar neste pull request.",
            pullRequestReviewCommentErrorMessage(GitHubHttpError.FORBIDDEN, 403),
        )
        assertEquals(
            GitHubHttpError.UNAUTHORIZED.userMessage,
            pullRequestReviewCommentErrorMessage(GitHubHttpError.UNAUTHORIZED, 401),
        )
    }

    @Test
    fun replyToPullRequestReviewCommentPostsToRepliesEndpointAndValidatesGuardrails() {
        val responseJson =
            """
            {
              "id": 902,
              "path": "GitHubPullRequests.kt",
              "line": 712,
              "original_line": 712,
              "side": "RIGHT",
              "body": "Concordo!",
              "user": { "login": "maintainer" },
              "created_at": "2026-12-16T12:05:00Z",
              "in_reply_to_id": 7120
            }
            """.trimIndent()
        HttpFixture(201, responseJson).use { fixture ->
            val emptyResult =
                replyToPullRequestReviewComment(
                    client = fixture.client(),
                    accessToken = "token",
                    request = ReplyToPullRequestReviewCommentRequest("playertwo1/controlegithub", 142, 7120L, " "),
                )
            assertEquals(PullRequestReviewCommentMutationResult.EmptyBody, emptyResult)

            val offlineRequest =
                ReplyToPullRequestReviewCommentRequest("playertwo1/controlegithub", 142, 7120L, "Concordo!")
            val offlineResult =
                replyToPullRequestReviewComment(
                    client = fixture.client(),
                    accessToken = "token",
                    request = offlineRequest,
                    isOffline = true,
                )
            assertEquals(PullRequestReviewCommentMutationResult.Offline, offlineResult)
            assertEquals(0, fixture.requestCount)

            val result =
                replyToPullRequestReviewComment(
                    client = fixture.client(),
                    accessToken = "token",
                    request = offlineRequest,
                )
            assertTrue(result is PullRequestReviewCommentMutationResult.Success)
            val reply = (result as PullRequestReviewCommentMutationResult.Success).comment
            assertEquals(902L, reply.id)
            assertEquals(7120L, reply.inReplyToId)
            assertEquals("POST", fixture.requestMethod.get())
            assertEquals(
                "/repos/playertwo1/controlegithub/pulls/142/comments/7120/replies",
                fixture.requestPath.get(),
            )
            assertEquals("""{"body":"Concordo!"}""", fixture.requestBody.get())
        }
    }

    private fun samplePullRequest() =
        GitHubPullRequest(
            number = 142,
            title = "Inline threads",
            state = GitHubPullRequestState.OPEN,
            repository = "playertwo1/controlegithub",
            author = "mariana",
            labels = emptyList(),
            updatedAt = null,
        )

    @Test
    fun reviewCommentPagerFetchesPerPage100AndFallsBackToOfflineCache() {
        val cache = TestInlineCacheStore()
        val pullRequest = samplePullRequest()
        val payload =
            """[{"id":501,"path":"GitHubPullRequests.kt","line":712,"original_line":712,""" +
                """"side":"RIGHT","body":"Comentário em cache","user":{"login":"mariana"},""" +
                """"created_at":"2026-12-16T10:00:00Z"}]"""

        val clientPort: Int
        HttpFixture(200, payload).use { fixture ->
            clientPort = fixture.port
            val pager =
                GitHubPullRequestReviewCommentPager(
                    client = fixture.client(),
                    accessToken = "token",
                    pullRequest = pullRequest,
                    cacheStore = cache,
                    accountLogin = "maintainer",
                )
            val online = pager.loadNext()
            assertTrue(online is GitHubPageResult.Loaded)
            assertEquals("/repos/playertwo1/controlegithub/pulls/142/comments?per_page=100", fixture.requestPath.get())
            assertEquals(501L, online.items.single().id)
        }

        val offlineClient =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:$clientPort/"),
                connectTimeoutMillis = 200,
                readTimeoutMillis = 200,
            )
        val offlinePager =
            GitHubPullRequestReviewCommentPager(
                client = offlineClient,
                accessToken = "token",
                pullRequest = pullRequest,
                cacheStore = cache,
                accountLogin = "maintainer",
            )
        val cached = offlinePager.loadNext()
        assertTrue(cached is GitHubPageResult.Loaded)
        assertTrue((cached as GitHubPageResult.Loaded).isOfflineCache)
        assertEquals("Comentário em cache", cached.items.single().body)
    }

    @Test
    fun composerLabelsAndDraftKeysMatchTargetDetails() {
        val newLineTarget =
            InlineReviewCommentTarget.NewLineComment(
                path = "GitHubPullRequests.kt",
                line = 716,
                side = PullRequestDiffSide.RIGHT,
            )
        assertEquals("Comentar na linha 716", newLineTarget.title)
        assertEquals("GitHubPullRequests.kt · Direita (+716)", newLineTarget.subtitle)

        val leftReplyTarget =
            InlineReviewCommentTarget.ThreadReply(
                PullRequestInlineThread(
                    rootCommentId = 44L,
                    path = "GitHubPullRequests.kt",
                    line = 50,
                    originalLine = 50,
                    side = PullRequestDiffSide.LEFT,
                    isOutdated = false,
                    comments = emptyList(),
                ),
            )
        assertEquals("Responder na linha 50", leftReplyTarget.title)
        assertEquals("GitHubPullRequests.kt · Esquerda (-50)", leftReplyTarget.subtitle)
        assertTrue(
            markdownDraftKey("Maintainer", "playertwo1/controlegithub", "pr-142-${leftReplyTarget.draftKeySuffix}")
                .endsWith("|pr-142-reply-44"),
        )
    }

    @Test
    fun inlineReviewCommentTargetSaverRoundTripsVariantsAndRejectsMalformedPayloads() {
        val bundleScope =
            SaverScope { value ->
                value is String || value is Int || value is Long || value is Boolean
            }

        fun roundTrip(target: InlineReviewCommentTarget?): InlineReviewCommentTarget? {
            val saved = with(InlineReviewCommentTargetSaver) { bundleScope.save(target) }
            if (saved != null) {
                assertTrue(saved is List<*>)
                (saved as List<*>).forEach { element ->
                    if (element != null) {
                        assertTrue("Element $element must be Bundle-safe", bundleScope.canBeSaved(element))
                    }
                }
            }
            return saved?.let { InlineReviewCommentTargetSaver.restore(it) }
        }

        val newLineTarget =
            InlineReviewCommentTarget.NewLineComment(
                path = "app/src/Main.kt",
                line = 42,
                side = PullRequestDiffSide.LEFT,
            )
        val replyTarget =
            InlineReviewCommentTarget.ThreadReply(
                PullRequestInlineThread(
                    rootCommentId = 701L,
                    path = "GitHubPullRequests.kt",
                    line = 712,
                    originalLine = 710,
                    side = PullRequestDiffSide.RIGHT,
                    isOutdated = false,
                    comments =
                        listOf(
                            GitHubPullRequestReviewComment(
                                id = 701L,
                                path = "GitHubPullRequests.kt",
                                line = 712,
                                originalLine = 710,
                                side = PullRequestDiffSide.RIGHT,
                                body = "Considere usar per_page=100.",
                                author = "mariana",
                                createdAt = Instant.ofEpochMilli(1_730_000_000_000L),
                                inReplyToId = null,
                                commitId = "abc123",
                            ),
                        ),
                ),
            )

        assertNull(roundTrip(null))
        assertEquals(newLineTarget, roundTrip(newLineTarget))
        assertEquals(replyTarget, roundTrip(replyTarget))
        assertNull(InlineReviewCommentTargetSaver.restore(listOf("unknown")))
        assertNull(InlineReviewCommentTargetSaver.restore(listOf("new", "only-path")))
        assertNull(InlineReviewCommentTargetSaver.restore(listOf("reply", 1L)))
    }

    @Test
    fun shouldConfirmInlineCommentDiscardOnlyWhenNonBlankAndNotSubmitting() {
        assertFalse(shouldConfirmInlineCommentDiscard(bodyText = "", submitting = false))
        assertFalse(shouldConfirmInlineCommentDiscard(bodyText = "   \n\t ", submitting = false))
        assertTrue(shouldConfirmInlineCommentDiscard(bodyText = "Sugestão de melhoria", submitting = false))
        assertFalse(shouldConfirmInlineCommentDiscard(bodyText = "Sugestão de melhoria", submitting = true))
    }

    private class HttpFixture(
        private val status: Int,
        private val body: String,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port: Int get() = server.address.port
        val requestPath = AtomicReference("")
        val requestMethod = AtomicReference("")
        val requestBody = AtomicReference("")

        @Volatile var requestCount = 0
            private set

        init {
            server.createContext("/") { exchange ->
                requestCount++
                requestPath.set(exchange.requestURI.toString())
                requestMethod.set(exchange.requestMethod)
                requestBody.set(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:$port/"),
                connectTimeoutMillis = 1_000,
                readTimeoutMillis = 1_000,
            )

        override fun close() = server.stop(0)
    }

    private class TestInlineCacheStore : GitHubCacheStore {
        private val entries = LinkedHashMap<Pair<String, String>, CachedResponse>()

        override fun get(
            accountLogin: String,
            resourceKey: String,
        ): CachedResponse? = entries[accountLogin.lowercase() to resourceKey]

        override fun put(
            accountLogin: String,
            resourceKey: String,
            payload: String,
            statusCode: Int,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            val now = System.currentTimeMillis()
            entries[accountLogin.lowercase() to resourceKey] =
                CachedResponse(
                    accountLogin = accountLogin.lowercase(),
                    resourceKey = resourceKey,
                    payload = payload,
                    statusCode = statusCode,
                    createdAtMillis = now,
                    expiresAtMillis = now + ttlMillis,
                    etag = etag,
                )
            return true
        }

        override fun updateTimestamp(
            accountLogin: String,
            resourceKey: String,
            revalidatedAtMillis: Long,
            ttlMillis: Long,
            etag: String?,
        ): Boolean = false

        override fun clear(accountLogin: String): Boolean {
            entries.keys.removeIf { it.first == accountLogin.lowercase() }
            return true
        }

        override fun clearAll(): Boolean {
            entries.clear()
            return true
        }
    }
}
