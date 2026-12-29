package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

class PullRequestDashboardTest {
    private fun rollup(
        state: String,
        success: Int,
        failure: Int = 0,
    ): JSONObject =
        JSONObject()
            .put("state", state)
            .put(
                "contexts",
                JSONObject()
                    .put("totalCount", success + failure)
                    .put(
                        "checkRunCountsByState",
                        JSONArray()
                            .put(JSONObject().put("state", "SUCCESS").put("count", success))
                            .put(JSONObject().put("state", "FAILURE").put("count", failure)),
                    ).put("statusContextCountsByState", JSONArray()),
            )

    @Suppress("LongParameterList")
    private fun node(
        number: Int,
        repository: String = "acme/app",
        rollup: JSONObject? = rollup("SUCCESS", success = 2),
        draft: Boolean = false,
        mergeable: String = "MERGEABLE",
        gitHubState: String? = "CLEAN",
        review: String? = null,
        createdAt: String = "2026-12-20T10:00:00Z",
        updatedAt: String = "2026-12-21T10:00:00Z",
    ): JSONObject {
        val commit = JSONObject().put("statusCheckRollup", rollup ?: JSONObject.NULL)
        val commits = JSONObject().put("nodes", JSONArray().put(JSONObject().put("commit", commit)))
        return JSONObject()
            .put("number", number)
            .put("title", "PR $number")
            .put("isDraft", draft)
            .put("mergeable", mergeable)
            .put("mergeStateStatus", gitHubState ?: JSONObject.NULL)
            .put("reviewDecision", review ?: JSONObject.NULL)
            .put("createdAt", createdAt)
            .put("updatedAt", updatedAt)
            .put("additions", 10)
            .put("deletions", 3)
            .put("changedFiles", 1)
            .put("author", JSONObject().put("login", "octocat"))
            .put("repository", JSONObject().put("nameWithOwner", repository))
            .put("commits", commits)
    }

    private fun items(vararg nodes: JSONObject) = parsePullDashboardItems(JSONArray(nodes.toList()))

    private fun page(
        total: Int,
        next: String?,
        vararg nodes: JSONObject,
    ): String {
        val pageInfo = JSONObject().put("hasNextPage", next != null).put("endCursor", next ?: JSONObject.NULL)
        val search =
            JSONObject().put("issueCount", total).put("pageInfo", pageInfo).put("nodes", JSONArray(nodes.toList()))
        return JSONObject().put("data", JSONObject().put("search", search)).toString()
    }

    @Test fun eachPullRequestHasExactlyOneStatusAndTheSumMatchesTheTotal() {
        val parsed =
            items(
                node(1),
                node(2, rollup = rollup("FAILURE", success = 1, failure = 2), draft = true),
                node(3, rollup = null, draft = true),
                node(4, rollup = rollup("PENDING", success = 0)),
                node(5, draft = true),
                node(6, mergeable = "CONFLICTING"),
                node(7, mergeable = "UNKNOWN"),
                node(8, review = "CHANGES_REQUESTED"),
            )
        val expected =
            listOf("READY", "FAILING", "NO_CHECKS", "PENDING", "BLOCKED", "BLOCKED", "BLOCKED", "BLOCKED")
        assertEquals(expected, parsed.map { it.status.name })
        assertEquals(listOf("Conflito ainda não verificado"), parsed[6].blockers())
        assertEquals(PullDashboardChecks("FAILURE", passed = 1, total = 3), parsed[1].checks)

        val overview = buildPullDashboardOverview(parsed)
        assertEquals(overview.total, overview.counts.values.sum())
        assertEquals(3, overview.drafts)
    }

    @Test fun readyNeedsAnAnswerFromGitHubThatAllowsTheMerge() {
        val blockers =
            mapOf(
                "CLEAN" to emptyList(),
                "HAS_HOOKS" to emptyList(),
                "BEHIND" to listOf("Branch atrasada"),
                "UNSTABLE" to listOf("Check sem passar"),
                "BLOCKED" to listOf("Bloqueado pelo GitHub"),
                "UNKNOWN" to listOf("Situação não confirmada"),
                null to listOf("Situação não confirmada"),
            )
        blockers.forEach { (state, expected) ->
            val item = items(node(1, gitHubState = state)).single()
            assertEquals("$state", expected, item.blockers())
            val status = if (expected.isEmpty()) PullDashboardStatus.READY else PullDashboardStatus.BLOCKED
            assertEquals("$state", status, item.status)
        }
        val waitingReview = items(node(1, review = "REVIEW_REQUIRED", gitHubState = "BLOCKED")).single()
        assertEquals(listOf("Aguardando revisão"), waitingReview.blockers())
    }

    @Test fun branchesFeedTheQueueAndDefaultOrForkHeadsHoldNobody() {
        fun branches(
            number: Int,
            base: String,
            head: String,
            fork: Boolean = false,
        ) = node(number)
            .put("baseRefName", base)
            .put("headRefName", head)
            .put("isCrossRepository", fork)
            .apply { getJSONObject("repository").put("defaultBranchRef", JSONObject().put("name", "main")) }

        val parsed =
            items(
                branches(1, base = "main", head = "a"),
                branches(2, base = "a", head = "b"),
                branches(3, base = "release", head = "main"),
                branches(4, base = "main", head = "a", fork = true),
            )
        assertEquals(listOf("a", "b", null, null), parsed.map { it.branches?.stack })

        val snapshot = PullDashboardSnapshot(parsed, totalCount = 4, fetchedAt = Instant.EPOCH)
        assertTrue(snapshot.hasAllBranches)
        assertEquals(
            mapOf("main" to listOf(1 to null, 2 to 1, 4 to null), "release" to listOf(3 to null)),
            snapshot.mergeQueues().associate { queue ->
                queue.baseBranch to queue.slots.map { it.candidate.number to it.waitsFor }
            },
        )
        assertEquals(emptyList<MergeQueue>(), snapshot.mergeQueues("acme/outro"))

        val old = PullDashboardSnapshot(items(node(1)), totalCount = 1, fetchedAt = Instant.EPOCH)
        assertFalse(old.hasAllBranches)
        assertEquals(emptyList<MergeQueue>(), old.mergeQueues())
    }

    @Test fun overviewPointsToBottleneckAndRepositoriesWithoutCi() {
        val failing = rollup("FAILURE", success = 0, failure = 1)
        val overview =
            buildPullDashboardOverview(
                items(
                    node(1, "acme/app", failing),
                    node(2, "acme/app", failing),
                    node(3, "acme/app"),
                    node(1, "acme/docs", rollup = null),
                    node(2, "acme/docs", rollup = null),
                    node(1, "acme/solo", rollup = null),
                ),
            )
        assertEquals(listOf("acme/app", "acme/docs", "acme/solo"), overview.repositories.map { it.fullName })
        assertEquals("acme/app", overview.ciBottleneck?.fullName)
        assertEquals(listOf("acme/docs"), overview.unvalidated.map { it.fullName })
        assertNull(buildPullDashboardOverview(emptyList()).ciBottleneck)
    }

    @Test fun filterCombinesCategoryRepositorySearchAndSort() {
        val parsed =
            items(
                node(10, createdAt = "2026-12-01T00:00:00Z", updatedAt = "2026-12-21T00:00:00Z"),
                node(11, createdAt = "2026-12-10T00:00:00Z", updatedAt = "2026-12-11T00:00:00Z", draft = true),
                node(10, "acme/docs", createdAt = "2026-12-05T00:00:00Z", updatedAt = "2026-12-22T00:00:00Z"),
            )

        fun ids(filter: PullDashboardFilter) = filterPullDashboard(parsed, filter).map { it.pullRequest.identity }
        assertEquals(listOf("acme/docs/10", "acme/app/10", "acme/app/11"), ids(PullDashboardFilter()))
        assertEquals("acme/app/11", ids(PullDashboardFilter(sort = PullDashboardSort.NEWEST)).first())
        assertEquals("acme/app/10", ids(PullDashboardFilter(sort = PullDashboardSort.OLDEST)).first())
        assertEquals(listOf("acme/app/11"), ids(PullDashboardFilter(PullDashboardCategory.DRAFTS)))
        assertEquals(listOf("acme/docs/10", "acme/app/10"), ids(PullDashboardFilter(query = "#10")))
        assertEquals(listOf("acme/app/10"), ids(PullDashboardFilter(repository = "acme/app", query = "10")))
        assertEquals(listOf("acme/docs/10"), ids(PullDashboardFilter(query = "DOCS")))
    }

    @Test fun loaderReadsEveryPageAndKeepsTheLastReadingForOfflineUse() {
        GraphQlServer(200 to page(3, "c1", node(1), node(2)), 200 to page(3, null, node(2), node(3))).use { server ->
            val cache = MemoryCache()
            val loader = PullRequestDashboardLoader(server.client(), cache) { 9_000 }
            val progress = mutableListOf<Pair<Int, Int>>()
            val result = runBlocking { loader.load(session) { loaded, total -> progress += loaded to total } }

            val snapshot = (result as PullDashboardLoadResult.Loaded).snapshot
            assertEquals(listOf(1, 2, 3), snapshot.items.map { it.pullRequest.number })
            assertEquals(Instant.ofEpochMilli(9_000), snapshot.fetchedAt)
            assertEquals(2 to 3, progress.first())
            assertTrue(JSONObject(server.bodies[0]).getJSONObject("variables").isNull("after"))
            assertEquals("c1", JSONObject(server.bodies[1]).getJSONObject("variables").getString("after"))
            assertTrue(server.bodies[0].contains("user:octocat"))

            val saved = runBlocking { loader.cached("octocat") }
            assertEquals(snapshot.items, saved?.items)
            assertNull(runBlocking { loader.cached("outra-conta") })
        }
    }

    @Test fun loaderRetriesOnceOnServerErrorAndThenFails() {
        GraphQlServer(502 to "", 200 to page(1, null, node(1))).use { server ->
            val result = runBlocking { PullRequestDashboardLoader(server.client()).load(session) }
            assertTrue(result is PullDashboardLoadResult.Loaded)
        }
        GraphQlServer(502 to "", 502 to "").use { server ->
            val result = runBlocking { PullRequestDashboardLoader(server.client()).load(session) }
            assertEquals(PullDashboardLoadResult.Failed(GitHubHttpError.SERVER), result)
            assertEquals(2, server.bodies.size)
        }
    }

    @Test fun failureInTheMiddleOfPagingIsNotReportedAsACompleteReading() {
        GraphQlServer(200 to page(2, "c1", node(1)), 401 to "").use { server ->
            val cache = MemoryCache()
            val loader = PullRequestDashboardLoader(server.client(), cache)
            assertEquals(
                PullDashboardLoadResult.Failed(GitHubHttpError.UNAUTHORIZED),
                runBlocking { loader.load(session) },
            )
            assertNull(runBlocking { loader.cached("octocat") })
        }
    }

    @Test fun graphQlErrorsWithoutDataAreFailures() {
        val limited = """{"data":null,"errors":[{"type":"RATE_LIMITED","message":"limit"}]}"""
        GraphQlServer(200 to limited, 200 to "não é json").use { server ->
            val loader = PullRequestDashboardLoader(server.client())
            assertEquals(
                PullDashboardLoadResult.Failed(GitHubHttpError.RATE_LIMITED),
                runBlocking { loader.load(session) },
            )
            assertEquals(
                PullDashboardLoadResult.Failed(GitHubHttpError.UNEXPECTED),
                runBlocking { loader.load(session) },
            )
        }
    }

    @Test fun dataWithErrorsIsPartialAndDoesNotReplaceTheSavedReading() {
        fun withError(type: String) =
            JSONObject(page(1, null, node(1, rollup = null)))
                .put("errors", JSONArray().put(JSONObject().put("type", type)))
                .toString()
        val partial = 200 to withError("FORBIDDEN")
        val limited = 200 to withError("RATE_LIMITED")
        GraphQlServer(200 to page(1, null, node(1)), partial, limited).use { server ->
            val loader = PullRequestDashboardLoader(server.client(), MemoryCache())
            runBlocking {
                val complete = (loader.load(session) as PullDashboardLoadResult.Loaded).snapshot
                assertFalse(complete.isPartial)
                assertTrue((loader.load(session) as PullDashboardLoadResult.Loaded).snapshot.isPartial)
                assertEquals(complete.items, loader.cached("octocat")?.items)
                assertEquals(PullDashboardLoadResult.Failed(GitHubHttpError.RATE_LIMITED), loader.load(session))
            }
        }
    }

    @Test fun failedRefreshKeepsTheSavedReadingAndUnauthorizedExpiresTheSession() {
        GraphQlServer(200 to page(1, null, node(1)), 502 to "", 502 to "", 401 to "").use { server ->
            val loader = PullRequestDashboardLoader(server.client(), MemoryCache())
            var expired = 0
            runBlocking {
                loader.load(session)
                val state = PullDashboardState()
                state.refresh(loader, session) { expired++ }
                assertEquals(listOf(1), state.snapshot?.items?.map { it.pullRequest.number })
                assertTrue(state.fromCache)
                assertFalse(state.loading)
                assertEquals(GitHubHttpError.SERVER, state.failure?.error)
                assertEquals(0, expired)

                state.refresh(loader, session) { expired++ }
                assertEquals(1, expired)
            }
        }
    }

    @Test fun categoryCountsFollowTheRepositoryAndSearch() {
        val parsed = items(node(1), node(2, "acme/docs", rollup = null), node(3, rollup = rollup("FAILURE", 0, 1)))
        val filter = PullDashboardFilter(PullDashboardCategory.FAILING, repository = "acme/docs")
        val counts = pullDashboardCategoryCounts(parsed, filter)
        assertEquals(1, PullDashboardCategory.ALL.count(counts))
        assertEquals(1, PullDashboardCategory.NO_CHECKS.count(counts))
        assertEquals(0, PullDashboardCategory.FAILING.count(counts))
    }

    private val session =
        GitHubSession(GitHubUser("octocat", "https://github.com/octocat"), SessionCredentials("fixture-token"))

    private class MemoryCache : GitHubCacheStore {
        private val entries = mutableMapOf<Pair<String, String>, CachedResponse>()

        override fun get(
            accountLogin: String,
            resourceKey: String,
        ) = entries[accountLogin to resourceKey]

        override fun put(
            accountLogin: String,
            resourceKey: String,
            payload: String,
            statusCode: Int,
            ttlMillis: Long,
            etag: String?,
        ): Boolean {
            entries[accountLogin to resourceKey] =
                CachedResponse(accountLogin, resourceKey, payload, statusCode, createdAtMillis = 5_000, 0)
            return true
        }

        override fun updateTimestamp(
            accountLogin: String,
            resourceKey: String,
            revalidatedAtMillis: Long,
            ttlMillis: Long,
            etag: String?,
        ) = false

        override fun clear(accountLogin: String) = false

        override fun clearAll() = false
    }

    private class GraphQlServer(
        vararg responses: Pair<Int, String>,
    ) : AutoCloseable {
        val bodies = CopyOnWriteArrayList<String>()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

        init {
            server.createContext("/graphql") { exchange ->
                bodies += exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) }
                val (status, body) = responses[bodies.lastIndex]
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
        }

        fun client() = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))

        override fun close() = server.stop(0)
    }
}
