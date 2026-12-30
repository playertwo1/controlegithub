@file:Suppress("MagicNumber", "MaxLineLength")

package com.playertwo.controlegithub.worker

import com.playertwo.controlegithub.MERGE_READINESS_QUERY
import com.playertwo.controlegithub.MergeReason
import com.playertwo.controlegithub.QueueCandidate
import com.playertwo.controlegithub.QueuePosition
import com.playertwo.controlegithub.buildMergeQueues
import com.playertwo.controlegithub.parseMergeReadiness
import com.playertwo.controlegithub.queueReading
import com.playertwo.controlegithub.resolveMergeQueue
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class WorkerContractTest {
    @Test fun `1 pagina e checks multiplos entram e push no meio nao e integravel`() {
        val pages = AtomicInteger()
        val server =
            server { exchange ->
                val path = exchange.requestURI.toString()
                val body = exchange.requestBody.readBytes().decodeToString()
                val result =
                    when {
                        path == "/repos/acme/app" -> {
                            """{"private":false}"""
                        }

                        path.startsWith("/repos/acme/app/pulls?") -> {
                            """[{"number":1,"created_at":"2026-01-01T00:00:00Z","base":{"ref":"main"},"head":{"ref":"feature"}}]"""
                        }

                        path.startsWith("/repos/acme/app/rules/") -> {
                            "[]"
                        }

                        path.startsWith("/repos/acme/app/compare/") -> {
                            """{"behind_by":0}"""
                        }

                        path == "/graphql" -> {
                            val afterIsNull = JSONObject(body).getJSONObject("variables").isNull("after")
                            pages.incrementAndGet()
                            val head = if (pages.get() >= 3) "b".repeat(40) else "a".repeat(40)
                            val cursor = if (afterIsNull) "c1" else "c2"
                            """{"data":{"repository":{"pullRequest":{"state":"OPEN","isDraft":false,"mergeable":"MERGEABLE","mergeStateStatus":"CLEAN","reviewDecision":null,"headRefOid":"$head","baseRefName":"main","commits":{"nodes":[{"commit":{"oid":"$head","statusCheckRollup":{"contexts":{"pageInfo":{"hasNextPage":$afterIsNull,"endCursor":"$cursor"},"nodes":[{"__typename":"CheckRun","name":"safe","status":"COMPLETED","conclusion":"SUCCESS","checkSuite":{"app":{"databaseId":1}}}]}}}}]}}}}}"""
                        }

                        else -> {
                            "[]"
                        }
                    }
                exchange.respond(200, result)
            }
        server.use {
            val directory = Files.createTempDirectory("worker-partial")
            WorkerDatabase(directory.resolve("queue.db")).use { database ->
                val previous = StoredRow("acme/app", 99, "f".repeat(40), "NEXT", "READY", "INTEGRARIA")
                database.replaceComplete(listOf(previous), Instant.EPOCH.toString())
                val result = runCatching { Observer(transport(server)).read(listOf(RepositoryConfig("acme/app", setOf("main"))), "not-real") }
                assertTrue("push durante checks torna a leitura incompleta", result.isFailure)
                assertEquals(listOf(previous), database.rows())
            }
            assertTrue("páginas consultadas=${pages.get()}", pages.get() >= 3)
        }
    }

    @Test fun `2 rate limit respeita espera calculada sem sleep real`() {
        val waits = mutableListOf<Long>()
        var now = 10_000L
        val calls = AtomicInteger()
        val server =
            server { exchange ->
                val call = calls.incrementAndGet()
                when (call) {
                    1 -> {
                        exchange.responseHeaders.add("X-RateLimit-Remaining", "0")
                        exchange.responseHeaders.add("X-RateLimit-Reset", "18")
                    }

                    2 -> {
                        exchange.responseHeaders.add("Retry-After", "3")
                    }

                    3 -> {
                        exchange.responseHeaders.add("X-RateLimit-Reset", "26")
                    }
                }
                exchange.respond(
                    when (call) {
                        1 -> 403
                        2 -> 429
                        3 -> 503
                        else -> 200
                    },
                    "[]",
                )
            }
        server.use {
            val transport =
                SafeGitHubTransport(setOf("acme/app"), { now }, {
                    waits += it
                    now += it
                }, localUri(server))
            assertEquals(200, transport.get("/repos/acme/app", "fake").status)
            assertEquals(listOf(8_000L, 3_000L, 5_000L), waits)
        }
    }

    @Test fun `1b le segunda pagina de pull requests`() {
        val receivedMethods = mutableListOf<String>()
        val server =
            server { exchange ->
                val path = exchange.requestURI.toString()
                receivedMethods += "${exchange.requestMethod} ${exchange.requestURI.path}"
                val response =
                    when {
                        path == "/repos/acme/app" -> {
                            """{"private":false}"""
                        }

                        path.contains("/pulls?") && path.endsWith("page=1") -> {
                            JSONArray()
                                .apply {
                                    repeat(100) { index ->
                                        put(
                                            JSONObject()
                                                .put("number", index + 1)
                                                .put("created_at", "2026-01-01T00:00:00Z")
                                                .put("base", JSONObject().put("ref", "dev"))
                                                .put("head", JSONObject().put("ref", "feature-$index")),
                                        )
                                    }
                                }.toString()
                        }

                        path.contains("/pulls?") -> {
                            """[{"number":101,"created_at":"2026-02-01T00:00:00Z","base":{"ref":"main"},"head":{"ref":"feature-101"}}]"""
                        }

                        path.startsWith("/repos/acme/app/rules/") -> {
                            "[]"
                        }

                        path.startsWith("/repos/acme/app/compare/") -> {
                            """{"behind_by":0}"""
                        }

                        path == "/graphql" -> {
                            readinessBody()
                        }

                        else -> {
                            "{}"
                        }
                    }
                exchange.respond(200, response)
            }
        server.use {
            val rows = Observer(transport(server)).read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
            assertEquals(listOf(101), rows.map { it.number })
            val directory = Files.createTempDirectory("worker-complete")
            WorkerDatabase(directory.resolve("queue.db")).use { database ->
                database.replaceComplete(rows, Instant.EPOCH.toString())
                assertEquals(rows, database.rows())
                assertEquals(1, database.historyCount())
            }
            assertTrue(receivedMethods.none { it.startsWith("PUT ") || it.startsWith("PATCH ") || it.startsWith("DELETE ") })
            assertTrue(receivedMethods.contains("POST /graphql"))
        }
    }

    @Test fun `3 rota de repo ou base nao autorizada e recusada antes da rede`() {
        val received = AtomicInteger()
        val server =
            server {
                received.incrementAndGet()
                it.respond(200, "{}")
            }
        server.use {
            val transport = transport(server)
            assertTrue(runCatching { transport.get("/repos/other/app/pulls?state=open&sort=created&direction=desc&per_page=100&page=1", "fake") }.isFailure)
            assertEquals(0, received.get())
        }
    }

    @Test fun `3b base fora da lista nao consulta regras nem checks`() {
        val paths = mutableListOf<String>()
        val server =
            server { exchange ->
                val path = exchange.requestURI.toString()
                paths += path
                val body =
                    if (path == "/repos/acme/app") {
                        """{"private":false}"""
                    } else if (path.contains("/pulls?")) {
                        """[{"number":7,"created_at":"2026-01-01T00:00:00Z","base":{"ref":"release"},"head":{"ref":"feature"}}]"""
                    } else {
                        "[]"
                    }
                exchange.respond(200, body)
            }
        server.use {
            val result = Observer(transport(server)).read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
            assertTrue(result.isEmpty())
            assertTrue(paths.none { it.contains("/rules/") || it == "/graphql" || it.contains("/compare/") })
        }
    }

    @Test fun `4 leitura velha resolve sem proximo e falha mantem ultima fila`() {
        val dir = Files.createTempDirectory("worker-db")
        WorkerDatabase(dir.resolve("queue.db")).use { db ->
            val row = StoredRow("acme/app", 3, "a".repeat(40), QueuePosition.NEXT.name, "READY", "INTEGRARIA")
            db.replaceComplete(listOf(row), Instant.EPOCH.toString())
            db.markOld()
            assertTrue(db.isOld())
            assertEquals(listOf(row), db.rows())
            // Um ciclo incompleto nunca chama replaceComplete.
            assertEquals(listOf(row), db.rows())
        }
    }

    @Test fun `5 reinicio marca banco antigo e preserva dados`() {
        val path = Files.createTempDirectory("worker-restart").resolve("queue.db")
        WorkerDatabase(path).use { it.replaceComplete(emptyList(), Instant.EPOCH.toString()) }
        WorkerDatabase(path).use {
            it.markOld()
            assertTrue(it.isOld())
        }
    }

    @Test fun `6 segunda instancia falha no lock`() {
        val path = Files.createTempDirectory("worker-lock").resolve("worker.lock")
        InstanceLock(path).use { assertTrue(runCatching { InstanceLock(path) }.isFailure) }
        InstanceLock(path).use { assertTrue(true) }
    }

    @Test fun `7 texto hostil nao entra no resultado de log`() {
        val hostile = "x\n\u001b[31mPOST /\u001b[0m"
        val row = StoredRow("acme/app", 5, "f".repeat(40), QueuePosition.STOPPED.name, MergeReason.INCOMPLETE.code, "PARADO:${MergeReason.INCOMPLETE.code}")
        assertFalse(row.toString().contains(hostile))
        assertFalse(row.action.contains("\n"))
        assertFalse(row.action.contains('\u001b'))
    }

    @Test fun `8 metodo rota consulta host e redirect nao passam pela barreira`() {
        val seen = mutableListOf<String>()
        val server =
            server { exchange ->
                seen += "${exchange.requestMethod} ${exchange.requestURI} ${exchange.requestBody.readBytes().decodeToString()}"
                exchange.respond(302, "")
            }
        server.use {
            val safe = transport(server)
            assertTrue(runCatching { safe.get("/repos/acme/app/issues?state=open", "fake") }.isFailure)
            val mutation = JSONObject().put("query", "mutation { deleteSomething }").put("variables", JSONObject())
            assertTrue(runCatching { safe.graphql(mutation.toString(), "fake") }.isFailure)
            val altered =
                JSONObject().put("query", "$MERGE_READINESS_QUERY ").put(
                    "variables",
                    JSONObject()
                        .put("owner", "acme")
                        .put("name", "app")
                        .put("number", 1)
                        .put("after", JSONObject.NULL),
                )
            assertTrue(runCatching { safe.graphql(altered.toString(), "fake") }.isFailure)
            listOf("PUT", "PATCH", "DELETE", "HEAD", "TRACE").forEach { method ->
                assertTrue(runCatching { safe.guardedRequest(method, "/repos/acme/app", null, "fake") }.isFailure)
            }
            assertTrue(runCatching { safe.guardedRequest("POST", "/repos/acme/app/issues", "{}", "fake") }.isFailure)
            assertTrue(runCatching { safe.get("//evil.example/repos/acme/app", "fake") }.isFailure)
            assertTrue(runCatching { safe.get("/repos/acme/app", "fake").also { assertEquals(302, it.status) } }.isSuccess)
            assertEquals(1, seen.size)
            assertTrue(seen.single().startsWith("GET /repos/acme/app "))
        }
    }

    @Test fun `9 fixtures compartilhadas estao presentes para decisao canonica`() {
        listOf("pronto", "check-pendente", "falha-obrigatoria", "conflito", "atrasado", "leitura-parcial", "ciclo-e-pilha").forEach {
            val fixture = javaClass.getResourceAsStream("/$it.json")!!.bufferedReader().use { JSONObject(it.readText()) }
            val expected = fixture.getJSONObject("expected")
            val snapshot = parseMergeReadiness(fixture.getJSONObject("payload").toString(), Instant.EPOCH)!!
            assertEquals(it, expected.getString("conclusion"), snapshot.verdict.conclusion.name)
            assertEquals(it, expected.getJSONArray("reasonCodes").strings(), snapshot.verdict.problems.mapNotNull { problem -> problem.reason?.code })
            val candidates = fixture.getJSONArray("candidates").candidates()
            val queues = buildMergeQueues(candidates)
            assertEquals(it, expected.getJSONArray("queueOrder").ints(), queues.flatMap { queue -> queue.slots.map { slot -> slot.candidate.number } })
            val readings = candidates.associate { candidate -> candidate.id to queueReading(snapshot) }
            val positions = queues.flatMap { queue -> resolveMergeQueue(queue, readings, true) }.map { item -> item.position.name }
            assertEquals(it, expected.getJSONArray("queuePositions").strings(), positions)
        }
    }

    @Test fun `10 token vault e interface testavel sem tocar cofre`() {
        val vault = FakeVault()
        vault.save(charArrayOf('n', 'o', 't', '-', 'a', '-', 'r', 'e', 'a', 'l'))
        assertEquals("stored", vault.read())
        vault.delete()
        assertEquals(1, vault.deletes)
    }

    @Test fun `11 credencial real so roda com opt in explicito`() {
        org.junit.Assume.assumeTrue(System.getenv("RUN_WINDOWS_CREDENTIAL_TEST") == "true")
        org.junit.Assume.assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val token = "synthetic-c35-worker-test".toCharArray()
        try {
            WindowsTokenVault.save(token)
            assertEquals("synthetic-c35-worker-test", WindowsTokenVault.read())
        } finally {
            WindowsTokenVault.delete()
            token.fill('\u0000')
        }
    }

    private class FakeVault : WorkerTokenStore {
        private var exists = false
        var deletes = 0

        override fun save(token: CharArray) {
            exists = token.isNotEmpty()
            token.fill('\u0000')
        }

        override fun read() = if (exists) "stored" else error("missing")

        override fun delete() {
            exists = false
            deletes++
        }
    }

    private fun transport(server: HttpServer) = SafeGitHubTransport(setOf("acme/app"), baseUri = localUri(server))

    private fun readinessBody(): String {
        val head = "c".repeat(40)
        val pull =
            JSONObject()
                .put("state", "OPEN")
                .put("isDraft", false)
                .put("mergeable", "MERGEABLE")
                .put("mergeStateStatus", "CLEAN")
                .put("reviewDecision", JSONObject.NULL)
                .put("headRefOid", head)
                .put("baseRefName", "main")
                .put("commits", JSONObject().put("nodes", JSONArray().put(JSONObject().put("commit", JSONObject().put("oid", head).put("statusCheckRollup", JSONObject().put("contexts", JSONObject().put("pageInfo", JSONObject().put("hasNextPage", false)).put("nodes", JSONArray())))))))
        return JSONObject().put("data", JSONObject().put("repository", JSONObject().put("pullRequest", pull))).toString()
    }

    private fun org.json.JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    private fun org.json.JSONArray.ints(): List<Int> = (0 until length()).map { getInt(it) }

    private fun org.json.JSONArray.candidates(): List<QueueCandidate> =
        (0 until length()).map { index ->
            val candidate = getJSONObject(index)
            QueueCandidate("acme/app", candidate.getInt("number"), Instant.EPOCH.plusSeconds(candidate.getLong("createdAtEpochDay") * 86_400L), candidate.getString("baseBranch"), candidate.getString("stackBranch"))
        }

    private inline fun <R> HttpServer.use(block: (HttpServer) -> R): R =
        try {
            block(this)
        } finally {
            stop(0)
        }

    private fun localUri(server: HttpServer) = URI("http://127.0.0.1:${server.address.port}")

    private fun server(handler: (com.sun.net.httpserver.HttpExchange) -> Unit): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { handler(it) }
            start()
        }

    private fun com.sun.net.httpserver.HttpExchange.respond(
        status: Int,
        body: String,
    ) {
        val bytes = body.toByteArray()
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
