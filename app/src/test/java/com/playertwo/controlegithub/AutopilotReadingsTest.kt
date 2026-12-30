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

class AutopilotReadingsTest {
    private val head = "a".repeat(40)
    private val requests = CopyOnWriteArrayList<String>()
    private val readNumbers = CopyOnWriteArrayList<Int>()
    private var expired = 0

    private fun item(
        number: Int,
        ci: String? = "SUCCESS",
    ) = PullDashboardItem(
        pullRequest =
            GitHubPullRequest(
                number = number,
                title = "PR $number",
                state = GitHubPullRequestState.OPEN,
                repository = "acme/app",
                author = null,
                labels = emptyList(),
                updatedAt = null,
                createdAt = Instant.ofEpochSecond(number.toLong()),
            ),
        isDraft = false,
        mergeState = PullDashboardMergeState.MERGEABLE,
        gitHubState = GitHubMergeState.CLEAN,
        reviewDecision = null,
        checks = PullDashboardChecks(ci, passed = 1, total = 1),
        additions = 1,
        deletions = 1,
        changedFiles = 1,
        branches = PullDashboardBranches("main", "b$number"),
    )

    private val readAt = Instant.ofEpochSecond(1)

    private fun snapshot(vararg items: PullDashboardItem) = PullDashboardSnapshot(items.toList(), items.size, readAt)

    private fun pullRequest(conclusion: String): String {
        val check =
            JSONObject()
                .put("__typename", "CheckRun")
                .put("name", "build")
                .put("status", "COMPLETED")
                .put("conclusion", conclusion)
                .put("isRequired", false)
        val contexts = JSONObject().put("nodes", JSONArray().put(check))
        val rollup = JSONObject().put("contexts", contexts)
        val commit = JSONObject().put("oid", head).put("statusCheckRollup", rollup)
        val node =
            JSONObject()
                .put("state", "OPEN")
                .put("isDraft", false)
                .put("mergeable", "MERGEABLE")
                .put("mergeStateStatus", "CLEAN")
                .put("reviewDecision", JSONObject.NULL)
                .put("headRefOid", head)
                .put("baseRefName", "main")
                .put("commits", JSONObject().put("nodes", JSONArray().put(JSONObject().put("commit", commit))))
        val data = JSONObject().put("repository", JSONObject().put("pullRequest", node))
        return JSONObject().put("data", data).toString()
    }

    private fun withReadings(
        respond: (Int) -> Pair<Int, String>,
        branchUpdates: Map<String, BranchUpdate> = emptyMap(),
        block: suspend (AutopilotReadings) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val body = exchange.requestBody.readBytes().decodeToString()
            requests += "${exchange.requestMethod} ${exchange.requestURI.path}"
            val (status, answer) =
                when {
                    exchange.requestURI.path == "/graphql" -> {
                        val number = JSONObject(body).getJSONObject("variables").getInt("number")
                        readNumbers += number
                        assertTrue(JSONObject(body).getString("query").startsWith("query"))
                        respond(number)
                    }

                    exchange.requestURI.path.contains("/compare/") -> {
                        200 to "{\"behind_by\":0}"
                    }

                    else -> {
                        200 to "[]"
                    }
                }
            val bytes = answer.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))
            val session =
                GitHubSession(
                    GitHubUser("conta-exemplo", "https://github.com/conta-exemplo"),
                    SessionCredentials("fixture-token"),
                )
            runBlocking { block(AutopilotReadings(MergeReadinessLoader(client), session, branchUpdates) { expired++ }) }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `le ate o proximo e depois so os que o painel mostra parados`() {
        val answers = { number: Int -> 200 to pullRequest(if (number in setOf(1, 4)) "FAILURE" else "SUCCESS") }
        withReadings(answers) { readings ->
            val snapshot = snapshot(item(1, "FAILURE"), item(2), item(3), item(4, "FAILURE"))
            readings.read(snapshot, snapshot.mergeQueues(), isOffline = false)

            assertEquals(listOf(1, 2, 4), readNumbers.toList())
            val entries = resolveMergeQueue(snapshot.mergeQueues().single(), readings.readings, trusted = true)
            assertEquals(
                listOf(QueuePosition.STOPPED, QueuePosition.NEXT, QueuePosition.QUEUED, QueuePosition.STOPPED),
                entries.map(QueueEntry::position),
            )
            assertTrue(entries.first().message, "build" in entries.first().message)

            readings.read(snapshot, snapshot.mergeQueues(), isOffline = false)
            assertEquals("a mesma leitura do painel não consulta de novo", 3, readNumbers.size)
            val newer = snapshot.copy(fetchedAt = Instant.ofEpochSecond(2))
            readings.read(newer, newer.mergeQueues(), isOffline = false)
            assertEquals(6, readNumbers.size)
            assertTrue(readings.isFor(newer, isOffline = false))
            assertFalse(readings.isFor(snapshot, isOffline = false))
            assertFalse(readings.isFor(newer, isOffline = true))
            assertTrue(requests.all { it.startsWith("GET ") || it == "POST /graphql" })
        }
    }

    @Test
    fun `explica no maximo trinta parados depois do proximo`() {
        withReadings({ 200 to pullRequest(if (it == 1) "SUCCESS" else "FAILURE") }) { readings ->
            val snapshot = snapshot(item(1), *(2..60).map { item(it, "FAILURE") }.toTypedArray())
            readings.read(snapshot, snapshot.mergeQueues(), isOffline = false)
            assertEquals((1..31).toList(), readNumbers.toList())
        }
    }

    @Test
    fun `branch atualizada espera o commit novo por um prazo`() {
        val id = item(1).pullRequest.identity
        val updates = mutableMapOf<String, BranchUpdate>()
        withReadings({ 200 to pullRequest("SUCCESS") }, updates) { readings ->
            val snapshot = snapshot(item(1), item(2))
            readings.read(snapshot, snapshot.mergeQueues(), isOffline = false)
            val readAt = readings.snapshotOf(id)!!.fetchedAt

            updates[id] = BranchUpdate(head, readAt.plusSeconds(1))
            assertEquals(QueueReadingState.STOPPED, readings.readings.getValue(id).state)
            assertEquals(CI_RUNNING_LABEL, readings.readings.getValue(id).label)

            updates[id] = BranchUpdate("b".repeat(40), readAt.plusSeconds(1))
            assertEquals("o commit mudou", QueueReadingState.READY, readings.readings.getValue(id).state)
            updates[id] = BranchUpdate(head, readAt)
            assertEquals("o prazo passou", QueueReadingState.READY, readings.readings.getValue(id).state)
        }
    }

    @Test
    fun `erro que se repetiria para a leitura e avisa`() {
        withReadings({ 401 to "{}" }) { readings ->
            val snapshot = snapshot(item(1), item(2), item(3, "FAILURE"))
            readings.read(snapshot, snapshot.mergeQueues(), isOffline = false)

            assertEquals(listOf(1), readNumbers.toList())
            assertEquals(GitHubHttpError.UNAUTHORIZED, readings.failure?.error)
            assertEquals(1, expired)
        }
    }

    @Test
    fun `erro de um so pr nao interrompe os outros nem cede o lugar`() {
        withReadings({ if (it == 1) 404 to "{}" else 200 to pullRequest("FAILURE") }) { readings ->
            val snapshot = snapshot(item(1), item(2), item(3, "FAILURE"))
            readings.read(snapshot, snapshot.mergeQueues(), isOffline = false)

            assertEquals(listOf(1, 3), readNumbers.toList())
            assertNull(readings.failure)
            val entries = resolveMergeQueue(snapshot.mergeQueues().single(), readings.readings, trusted = true)
            assertTrue(entries.none { it.position == QueuePosition.NEXT })
        }
    }

    @Test
    fun `sem conexao nada e enviado`() {
        withReadings({ 200 to pullRequest("SUCCESS") }) { readings ->
            val snapshot = snapshot(item(1), item(2))
            readings.read(snapshot, snapshot.mergeQueues(), isOffline = true)

            assertEquals(emptyList<String>(), requests.toList())
            assertEquals(
                QueueReadingState.UNKNOWN,
                readings.readings.values
                    .first()
                    .state,
            )
        }
    }
}
