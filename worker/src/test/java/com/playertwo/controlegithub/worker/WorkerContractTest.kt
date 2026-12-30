package com.playertwo.controlegithub.worker

import com.playertwo.controlegithub.MERGE_READINESS_QUERY
import com.playertwo.controlegithub.MergeQueue
import com.playertwo.controlegithub.QueueCandidate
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
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WorkerContractTest {
    @Test fun `1 pagina e checks multiplos entram e push no meio nao e integravel`() {
        val pages = AtomicInteger()
        val server = pushMidCheckServer(pages)
        server.use {
            val directory = Files.createTempDirectory("worker-partial")
            WorkerDatabase(directory.resolve("queue.db")).use { database ->
                val previous =
                    StoredRow("acme/app", "main", 0, 99, "f".repeat(40), "NEXT", "READY", "INTEGRARIA")
                database.replaceComplete(listOf(previous), Instant.EPOCH.toString())
                val result =
                    runCatching {
                        Observer(transport(server))
                            .read(listOf(RepositoryConfig("acme/app", setOf("main"))), "not-real")
                    }
                assertTrue("push durante checks torna a leitura incompleta", result.isFailure)
                assertEquals(listOf(previous.copy(observedAt = Instant.EPOCH.toString())), database.rows())
            }
            assertTrue("páginas consultadas=${pages.get()}", pages.get() >= 3)
        }
    }

    @Test fun `1b le segunda pagina de pull requests e grava apenas GET e POST graphql`() {
        val recorded = CopyOnWriteArrayList<RecordedRequest>()
        val server = pagedPullsServer(recorded)
        server.use {
            val rows =
                Observer(transport(server))
                    .read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
            assertEquals(listOf(101), rows.map { it.number })
            val directory = Files.createTempDirectory("worker-complete")
            WorkerDatabase(directory.resolve("queue.db")).use { database ->
                database.replaceComplete(rows, Instant.EPOCH.toString())
                assertEquals(rows.map { it.copy(observedAt = Instant.EPOCH.toString()) }, database.rows())
                assertEquals(1, database.historyCount())
            }
            assertTrue(recorded.isNotEmpty())
            assertTrue(recorded.all { it.method == "GET" || (it.method == "POST" && it.path == "/graphql") })
            recorded.filter { it.method == "POST" }.forEach { req ->
                assertEquals(MERGE_READINESS_QUERY, JSONObject(req.body).getString("query"))
                assertFalse(req.body.contains("mutation"))
            }
        }
    }

    @Test fun `2 rate limit respeita espera calculada sem sleep real e 5xx ignora reset sem remaining zero`() {
        val events = mutableListOf<String>()
        val waits = mutableListOf<Long>()
        var now = START_CLOCK
        val server = rateLimitSequenceServer()
        server.use {
            val transport =
                SafeGitHubTransport(
                    allowedRepositories = setOf("acme/app"),
                    clockMillis = { now },
                    wait = { ms ->
                        events += "wait:$ms"
                        waits += ms
                        now += ms
                    },
                    baseUri = localUri(server),
                    onRetryWait = { code, retryAt -> events += "record:$code@$retryAt" },
                )
            assertEquals(STATUS_OK, transport.get("/repos/acme/app", "fake").status)
            assertEquals(listOf(8_000L, 3_000L, 4_000L), waits)
            assertEquals(
                listOf(
                    "record:http_403@18000",
                    "wait:8000",
                    "record:http_429@21000",
                    "wait:3000",
                    "record:http_503@25000",
                    "wait:4000",
                ),
                events,
            )
        }
    }

    @Test fun `3 rota de repo ou base nao autorizada e recusada antes da rede`() {
        val received = AtomicInteger()
        val server =
            server {
                received.incrementAndGet()
                it.respond(STATUS_OK, "{}")
            }
        server.use {
            val transport = transport(server)
            val path = "/repos/other/app/pulls?state=open&sort=created&direction=desc&per_page=100&page=1"
            assertTrue(runCatching { transport.get(path, "fake") }.isFailure)
            assertEquals(0, received.get())
        }
    }

    @Test fun `3b base fora da lista nao consulta regras nem checks`() {
        val paths = CopyOnWriteArrayList<String>()
        val server =
            server { exchange ->
                val path = exchange.requestURI.toString()
                paths += path
                val body =
                    when {
                        path == "/repos/acme/app" -> {
                            """{"private":false,"default_branch":"main"}"""
                        }

                        path.contains("/pulls?") -> {
                            val pull = pullJson(PullSpec(7, "2026-01-01T00:00:00Z", "release", "feat", "a".repeat(40)))
                            "[$pull]"
                        }

                        else -> {
                            "[]"
                        }
                    }
                exchange.respond(STATUS_OK, body)
            }
        server.use {
            val result =
                Observer(transport(server))
                    .read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
            assertTrue(result.isEmpty())
            assertTrue(paths.none { it.contains("/rules/") || it == "/graphql" || it.contains("/compare/") })
        }
    }

    @Test fun `4 ciclo incompleto apos completo preserva fila e marca como antiga`() {
        val dir = Files.createTempDirectory("worker-incomplete-cycle")
        writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
        val sha = "a".repeat(40)
        val failSecondCycle = AtomicInteger()
        val server =
            server { exchange ->
                val path = exchange.requestURI.toString()
                val body =
                    when {
                        path == "/repos/acme/app" -> {
                            """{"private":false,"default_branch":"main"}"""
                        }

                        path.startsWith("/repos/acme/app/pulls?") -> {
                            val pull = pullJson(PullSpec(3, "2026-01-01T00:00:00Z", "main", "feat-3", sha))
                            "[$pull]"
                        }

                        path.startsWith("/repos/acme/app/rules/") -> {
                            "[]"
                        }

                        path.startsWith("/repos/acme/app/compare/") -> {
                            """{"behind_by":0}"""
                        }

                        path == "/graphql" && failSecondCycle.get() == 1 -> {
                            """{"data":{"repository":{"pullRequest":null}}}"""
                        }

                        path == "/graphql" -> {
                            readinessBody(sha, "main")
                        }

                        else -> {
                            "{}"
                        }
                    }
                exchange.respond(STATUS_OK, body)
            }
        server.use {
            val env = WorkerEnvironment(dir, localUri(server), staticVault("fake"))
            assertEquals(0, runWorker(arrayOf("observar", "--uma-vez"), env))
            failSecondCycle.set(1)
            val (_, err) = captureStreams { assertEquals(2, runWorker(arrayOf("observar", "--uma-vez"), env)) }
            assertTrue(err.contains("[incomplete_reading]"))

            val (filaOut, _) = captureStreams { assertEquals(0, runWorker(arrayOf("fila"), env)) }
            assertTrue(filaOut.contains("antiga"))
            assertTrue(filaOut.contains("acme/app [main] #3 $sha NEXT READY INTEGRARIA"))
        }
    }

    @Test fun `5 processo filho morto no meio da leitura preserva fila e marca antiga`() {
        val dir = Files.createTempDirectory("worker-kill-mid-read")
        writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
        val sha1 = "a".repeat(40)
        val sha2 = "b".repeat(40)
        val holdInFlight = CountDownLatch(1)
        val enteredGraphQl = CountDownLatch(1)
        val mode = AtomicInteger(1)
        val server = killMidReadServer(mode, enteredGraphQl, holdInFlight, sha1, sha2)
        server.use {
            val firstProc = startWorkerProcess(dir, localUri(server), "fake", "observar", "--uma-vez")
            assertTrue(firstProc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS))
            assertEquals(0, firstProc.exitValue())

            mode.set(2)
            val killedProc = startWorkerProcess(dir, localUri(server), "fake", "observar", "--uma-vez")
            assertTrue(enteredGraphQl.await(LATCH_TIMEOUT_SEC, TimeUnit.SECONDS))
            killedProc.destroyForcibly()
            assertTrue(killedProc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS))
            holdInFlight.countDown()

            val filaProc = startWorkerProcess(dir, localUri(server), "fake", "fila")
            assertTrue(filaProc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS))
            val filaOut = filaProc.inputStream.bufferedReader().readText()
            assertTrue(filaOut.contains("antiga") && filaOut.contains("acme/app [main] #1 $sha1 NEXT READY INTEGRARIA"))

            mode.set(3)
            val restartProc = startWorkerProcess(dir, localUri(server), "fake", "observar", "--uma-vez")
            assertTrue(restartProc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS))
            assertEquals(0, restartProc.exitValue())
            WorkerDatabase(dir.resolve("worker.sqlite"), readOnly = true).use { db ->
                assertFalse(db.isOld())
                assertEquals(sha2, db.rows().single().commit)
            }
        }
    }

    @Test fun `6 dois processos no mesmo diretorio segundo falha sem rede e fila funciona`() {
        val dir = Files.createTempDirectory("worker-two-procs")
        writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
        val sha = "a".repeat(40)
        WorkerDatabase(dir.resolve("worker.sqlite")).use { db ->
            db.replaceComplete(
                listOf(StoredRow("acme/app", "main", 0, 9, sha, "NEXT", "READY", "INTEGRARIA")),
                Instant.EPOCH.toString(),
            )
        }
        val startedFirst = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val totalCalls = AtomicInteger()
        val server = lockingProcessServer(totalCalls, startedFirst, releaseFirst, sha)
        server.use {
            val firstProc = startWorkerProcess(dir, localUri(server), "fake", "observar", "--uma-vez")
            try {
                assertTrue(startedFirst.await(LATCH_TIMEOUT_SEC, TimeUnit.SECONDS))
                val callsBeforeSecond = totalCalls.get()

                val secondProc = startWorkerProcess(dir, localUri(server), "fake", "observar", "--uma-vez")
                assertTrue(secondProc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS))
                assertTrue(secondProc.exitValue() != 0)
                assertTrue(
                    secondProc.errorStream
                        .bufferedReader()
                        .readText()
                        .contains("[instance_locked]"),
                )
                assertEquals(callsBeforeSecond, totalCalls.get())

                val filaProc = startWorkerProcess(dir, localUri(server), "fake", "fila")
                assertTrue(filaProc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS))
                assertEquals(0, filaProc.exitValue())
                assertTrue(
                    filaProc.inputStream
                        .bufferedReader()
                        .readText()
                        .contains("acme/app [main] #9 "),
                )
            } finally {
                releaseFirst.countDown()
                firstProc.waitFor(PROCESS_TIMEOUT_SEC, TimeUnit.SECONDS)
            }
        }
    }

    @Test fun `7 texto hostil vindo do servidor falso nao vaza em saida nem no banco`() {
        val hostileTitle = "Titulo\n\u001b[31m; rm -rf /\u001b[0m \"aspas\" 'simples'"
        val hostileBody = "Corpo\r\n; rm -rf /tmp \"body\" \u001b[2J"
        val hostileBranch = "feat/\n; rm \"branch\"\u001b[0m"
        val hostileCheck = "check\n; rm \"ci\"\u001b[33m"
        val sha = "f".repeat(40)
        val server = hostileServer(hostileTitle, hostileBody, hostileBranch, hostileCheck, sha)
        server.use {
            val dir = Files.createTempDirectory("worker-hostile")
            writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
            val env = WorkerEnvironment(dir, localUri(server), staticVault("fake"))
            val (obsOut, obsErr) = captureStreams { assertEquals(0, runWorker(arrayOf("observar", "--uma-vez"), env)) }
            val (filaOut, filaErr) = captureStreams { assertEquals(0, runWorker(arrayOf("fila"), env)) }

            val forbiddenTokens =
                listOf(
                    "; rm",
                    "\u001b",
                    hostileTitle,
                    hostileBody,
                    hostileBranch,
                    hostileCheck,
                    "\"aspas\"",
                    "\"body\"",
                )
            val allOutput = obsOut + obsErr + filaOut + filaErr
            forbiddenTokens.forEach { assertFalse("vazou $it", allOutput.contains(it)) }
            assertTrue(filaOut.contains("PARADO:required_check_failed"))
            assertDatabaseClean(dir.resolve("worker.sqlite"), forbiddenTokens + listOf("\"", "'"))
        }
    }

    @Test fun `8 metodo rota consulta host e redirect nao passam pela barreira`() {
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        val server =
            server { exchange ->
                seen +=
                    RecordedRequest(
                        exchange.requestMethod,
                        exchange.requestURI.toString(),
                        exchange.requestBody.readBytes().decodeToString(),
                    )
                exchange.respond(STATUS_REDIRECT, "")
            }
        server.use {
            val safe = transport(server)
            assertTrue(runCatching { safe.get("/repos/acme/app/issues?state=open", "fake") }.isFailure)
            val mutation = JSONObject().put("query", "mutation { deleteSomething }").put("variables", JSONObject())
            assertTrue(runCatching { safe.graphql(mutation.toString(), "fake") }.isFailure)
            val altered =
                JSONObject()
                    .put("query", "$MERGE_READINESS_QUERY ")
                    .put(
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
            assertEquals(STATUS_REDIRECT, safe.get("/repos/acme/app", "fake").status)
            assertEquals(1, seen.size)
            assertEquals(RecordedRequest("GET", "/repos/acme/app", ""), seen.single())
        }
    }

    @Test fun `9 fixtures compartilhadas estao presentes para decisao canonica`() {
        val fixtures =
            listOf(
                "pronto",
                "check-pendente",
                "falha-obrigatoria",
                "conflito",
                "atrasado",
                "leitura-parcial",
                "ciclo-e-pilha",
            )
        fixtures.forEach { fixtureName ->
            val fixture =
                javaClass
                    .getResourceAsStream("/$fixtureName.json")!!
                    .bufferedReader()
                    .use { JSONObject(it.readText()) }
            val expected = fixture.getJSONObject("expected")
            val snapshot = parseMergeReadiness(fixture.getJSONObject("payload").toString(), Instant.EPOCH)!!
            assertEquals(fixtureName, expected.getString("conclusion"), snapshot.verdict.conclusion.name)
            assertEquals(
                fixtureName,
                expected.getJSONArray("reasonCodes").strings(),
                snapshot.verdict.problems.mapNotNull { problem -> problem.reason?.code },
            )
            val candidates = fixture.getJSONArray("candidates").candidates()
            val queues: List<MergeQueue> = buildMergeQueues(candidates)
            assertEquals(
                fixtureName,
                expected.getJSONArray("queueOrder").ints(),
                queues.flatMap { queue -> queue.slots.map { slot -> slot.candidate.number } },
            )
            val readings = candidates.associate { candidate -> candidate.id to queueReading(snapshot) }
            val positions =
                queues
                    .flatMap { queue -> resolveMergeQueue(queue, readings, true) }
                    .map { item -> item.position.name }
            assertEquals(fixtureName, expected.getJSONArray("queuePositions").strings(), positions)
        }
    }

    @Test fun `10 token vault e interface testavel sem tocar cofre`() {
        val vault = FakeVault()
        vault.save(charArrayOf('n', 'o', 't', '-', 'a', '-', 'r', 'e', 'a', 'l'))
        assertEquals("stored", vault.read())
        vault.delete()
        assertEquals(1, vault.deletes)
    }

    @Test fun `11 credencial real usa nome de teste e nao apaga producao`() {
        assumeTrue(System.getenv("RUN_WINDOWS_CREDENTIAL_TEST") == "true")
        assumeTrue(System.getProperty("os.name").startsWith("Windows"))
        val testVault = WindowsTokenVault(targetName = "ControleGitHubWorker.Test")
        val token = "synthetic-c35-worker-test".toCharArray()
        try {
            testVault.save(token)
            assertEquals("synthetic-c35-worker-test", testVault.read())
        } finally {
            testVault.delete()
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
}

private fun pushMidCheckServer(pages: AtomicInteger): HttpServer =
    server { exchange ->
        val path = exchange.requestURI.toString()
        val body = exchange.requestBody.readBytes().decodeToString()
        val result =
            when {
                path == "/repos/acme/app" -> {
                    """{"private":false,"default_branch":"main"}"""
                }

                path.startsWith("/repos/acme/app/pulls?") -> {
                    val pull = pullJson(PullSpec(1, "2026-01-01T00:00:00Z", "main", "feature", "a".repeat(40)))
                    "[$pull]"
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
                    val nodes = JSONArray().put(JSONObject(checkRunJson("safe", "COMPLETED", "SUCCESS", 1)))
                    graphQlCheckBody(head, "main", afterIsNull, cursor, nodes)
                }

                else -> {
                    "[]"
                }
            }
        exchange.respond(STATUS_OK, result)
    }

private fun pagedPullsServer(recorded: MutableList<RecordedRequest>): HttpServer =
    server { exchange ->
        val path = exchange.requestURI.toString()
        val body = exchange.requestBody.readBytes().decodeToString()
        recorded += RecordedRequest(exchange.requestMethod, path, body)
        val response =
            when {
                path == "/repos/acme/app" -> {
                    """{"private":false,"default_branch":"main"}"""
                }

                path.contains("/pulls?") && path.endsWith("page=1") -> {
                    JSONArray()
                        .apply {
                            repeat(DEFAULT_PAGE_SIZE) { index ->
                                val spec =
                                    PullSpec(
                                        number = index + 1,
                                        createdAt = "2026-01-01T00:00:00Z",
                                        base = "dev",
                                        head = "feature-$index",
                                        headSha = "d".repeat(40),
                                    )
                                put(pullJsonObject(spec))
                            }
                        }.toString()
                }

                path.contains("/pulls?") -> {
                    "[" + pullJson(PullSpec(101, "2026-02-01T00:00:00Z", "main", "feature-101", "c".repeat(40))) + "]"
                }

                path.startsWith("/repos/acme/app/rules/") -> {
                    "[]"
                }

                path.startsWith("/repos/acme/app/compare/") -> {
                    """{"behind_by":0}"""
                }

                path == "/graphql" -> {
                    readinessBody("c".repeat(40), "main")
                }

                else -> {
                    "{}"
                }
            }
        exchange.respond(STATUS_OK, response)
    }

private fun rateLimitSequenceServer(): HttpServer {
    val calls = AtomicInteger()
    return server { exchange ->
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
                exchange.responseHeaders.add("X-RateLimit-Remaining", "4999")
                exchange.responseHeaders.add("X-RateLimit-Reset", "3600")
            }
        }
        val status =
            when (call) {
                1 -> STATUS_FORBIDDEN
                2 -> STATUS_TOO_MANY
                3 -> STATUS_UNAVAILABLE
                else -> STATUS_OK
            }
        exchange.respond(status, "[]")
    }
}

private fun killMidReadServer(
    mode: AtomicInteger,
    enteredGraphQl: CountDownLatch,
    holdInFlight: CountDownLatch,
    sha1: String,
    sha2: String,
): HttpServer =
    server { exchange ->
        val path = exchange.requestURI.toString()
        if (path == "/graphql" && mode.get() == 2) {
            enteredGraphQl.countDown()
            holdInFlight.await(LATCH_TIMEOUT_SEC, TimeUnit.SECONDS)
        }
        val currentSha = if (mode.get() == 3) sha2 else sha1
        val response =
            when {
                path == "/repos/acme/app" -> {
                    """{"private":false,"default_branch":"main"}"""
                }

                path.startsWith("/repos/acme/app/pulls?") -> {
                    "[" + pullJson(PullSpec(1, "2026-01-01T00:00:00Z", "main", "feat", currentSha)) + "]"
                }

                path.startsWith("/repos/acme/app/rules/") -> {
                    "[]"
                }

                path.startsWith("/repos/acme/app/compare/") -> {
                    """{"behind_by":0}"""
                }

                path == "/graphql" -> {
                    readinessBody(currentSha, "main")
                }

                else -> {
                    "{}"
                }
            }
        exchange.respond(STATUS_OK, response)
    }

private fun lockingProcessServer(
    totalCalls: AtomicInteger,
    startedFirst: CountDownLatch,
    releaseFirst: CountDownLatch,
    sha: String,
): HttpServer =
    server { exchange ->
        totalCalls.incrementAndGet()
        val path = exchange.requestURI.toString()
        if (path == "/repos/acme/app") {
            startedFirst.countDown()
            releaseFirst.await(LATCH_TIMEOUT_SEC, TimeUnit.SECONDS)
        }
        val response =
            when {
                path == "/repos/acme/app" -> {
                    """{"private":false,"default_branch":"main"}"""
                }

                path.startsWith("/repos/acme/app/pulls?") -> {
                    "[" + pullJson(PullSpec(9, "2026-01-01T00:00:00Z", "main", "feat", sha)) + "]"
                }

                path.startsWith("/repos/acme/app/rules/") -> {
                    "[]"
                }

                path.startsWith("/repos/acme/app/compare/") -> {
                    """{"behind_by":0}"""
                }

                path == "/graphql" -> {
                    readinessBody(sha, "main")
                }

                else -> {
                    "{}"
                }
            }
        exchange.respond(STATUS_OK, response)
    }

private fun hostileServer(
    hostileTitle: String,
    hostileBody: String,
    hostileBranch: String,
    hostileCheck: String,
    sha: String,
): HttpServer =
    server { exchange ->
        val path = exchange.requestURI.toString()
        val response =
            when {
                path == "/repos/acme/app" -> {
                    """{"private":false,"default_branch":"main"}"""
                }

                path.startsWith("/repos/acme/app/pulls?") -> {
                    JSONArray()
                        .put(
                            pullJsonObject(PullSpec(5, "2026-01-01T00:00:00Z", "main", hostileBranch, sha))
                                .put("title", hostileTitle)
                                .put("body", hostileBody),
                        ).toString()
                }

                path.startsWith("/repos/acme/app/rules/") -> {
                    JSONArray()
                        .put(
                            JSONObject()
                                .put("type", "required_status_checks")
                                .put(
                                    "parameters",
                                    JSONObject().put(
                                        "required_status_checks",
                                        JSONArray().put(
                                            JSONObject().put("context", hostileCheck).put("integration_id", 1),
                                        ),
                                    ),
                                ),
                        ).toString()
                }

                path.startsWith("/repos/acme/app/compare/") -> {
                    """{"behind_by":0}"""
                }

                path == "/graphql" -> {
                    graphQlCheckBody(
                        sha,
                        "main",
                        false,
                        null,
                        JSONArray().put(JSONObject(checkRunJson(hostileCheck, "COMPLETED", "FAILURE", 1))),
                    )
                }

                else -> {
                    "{}"
                }
            }
        exchange.respond(STATUS_OK, response)
    }

private fun assertDatabaseClean(
    dbPath: java.nio.file.Path,
    forbiddenTokens: List<String>,
) {
    DriverManager.getConnection("jdbc:sqlite:$dbPath").use { conn ->
        listOf("current_queue", "history", "metadata").forEach { table ->
            assertTableClean(conn, table, forbiddenTokens)
        }
    }
}

private fun assertTableClean(
    conn: java.sql.Connection,
    table: String,
    forbiddenTokens: List<String>,
) {
    val allValues =
        conn.createStatement().use { stmt ->
            stmt.executeQuery("SELECT * FROM $table").use { rs ->
                val cols = rs.metaData.columnCount
                buildList {
                    while (rs.next()) {
                        addAll((1..cols).map { rs.getString(it).orEmpty() })
                    }
                }
            }
        }
    allValues.forEach { value ->
        forbiddenTokens.forEach { token ->
            assertFalse("SQLite $table vazou $token", value.contains(token))
        }
    }
}

private fun JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

private fun JSONArray.ints(): List<Int> = (0 until length()).map { getInt(it) }

private fun JSONArray.candidates(): List<QueueCandidate> =
    (0 until length()).map { index ->
        val candidate = getJSONObject(index)
        QueueCandidate(
            repository = "acme/app",
            number = candidate.getInt("number"),
            createdAt = Instant.EPOCH.plusSeconds(candidate.getLong("createdAtEpochDay") * EPOCH_DAY_SECONDS),
            baseBranch = candidate.getString("baseBranch"),
            stackBranch = candidate.opt("stackBranch") as? String,
        )
    }
