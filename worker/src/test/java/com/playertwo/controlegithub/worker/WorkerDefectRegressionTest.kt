package com.playertwo.controlegithub.worker

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class WorkerDefectRegressionTest {
    @Test fun `d1 base com barra usa rawPath e rawQuery exatos`() {
        val seenPaths = CopyOnWriteArrayList<String>()
        val sha = "e".repeat(40)
        val server =
            server { exchange ->
                val raw = exchange.requestURI.rawPath + (exchange.requestURI.rawQuery?.let { "?$it" } ?: "")
                seenPaths += raw
                val response =
                    when {
                        raw == "/repos/acme/app" -> {
                            """{"private":false,"default_branch":"main"}"""
                        }

                        raw.startsWith("/repos/acme/app/pulls?") -> {
                            "[" + pullJson(PullSpec(12, "2026-01-01T00:00:00Z", "release/1.x", "fix-1", sha)) + "]"
                        }

                        raw == "/repos/acme/app/rules/branches/release%2F1.x?per_page=100&page=1" -> {
                            "[]"
                        }

                        raw == "/repos/acme/app/compare/release%2F1.x...$sha?per_page=1" -> {
                            """{"behind_by":0}"""
                        }

                        raw == "/graphql" -> {
                            readinessBody(sha, "release/1.x")
                        }

                        else -> {
                            "{}"
                        }
                    }
                exchange.respond(STATUS_OK, response)
            }
        server.use {
            val rows =
                Observer(transport(server))
                    .read(listOf(RepositoryConfig("acme/app", setOf("release/1.x"))), "fake")
            assertEquals(1, rows.size)
            assertEquals("release/1.x", rows.single().baseBranch)
            assertEquals("INTEGRARIA", rows.single().action)
            assertTrue(seenPaths.contains("/repos/acme/app/rules/branches/release%2F1.x?per_page=100&page=1"))
            assertTrue(seenPaths.contains("/repos/acme/app/compare/release%2F1.x...$sha?per_page=1"))
            assertTrue(
                runCatching {
                    transport(server).get("/repos/acme/app/rules/branches/../other?per_page=100&page=1", "fake")
                }.isFailure,
            )
        }
    }

    @Test fun `d2 403 com Retry-After repete e 403 de permissao sem limite nao repete`() {
        val waits = mutableListOf<Long>()
        var now = START_CLOCK
        val calls = AtomicInteger()
        val server =
            server { exchange ->
                when (calls.incrementAndGet()) {
                    1 -> {
                        exchange.responseHeaders.add("X-RateLimit-Remaining", "4990")
                        exchange.responseHeaders.add("Retry-After", "4")
                        exchange.respond(STATUS_FORBIDDEN, "{}")
                    }

                    2 -> {
                        exchange.respond(STATUS_OK, "{}")
                    }

                    else -> {
                        exchange.respond(STATUS_FORBIDDEN, "{}")
                    }
                }
            }
        server.use {
            val transport =
                SafeGitHubTransport(
                    allowedRepositories = setOf("acme/app"),
                    clockMillis = { now },
                    wait = { ms ->
                        waits += ms
                        now += ms
                    },
                    baseUri = localUri(server),
                )
            assertEquals(STATUS_OK, transport.get("/repos/acme/app", "fake").status)
            assertEquals(listOf(4_000L), waits)
            assertEquals(STATUS_FORBIDDEN, transport.get("/repos/acme/app", "fake").status)
            assertEquals(1, waits.size)
        }
    }

    @Test fun `d2 queda de conexao repete com espera crescente ate teto e registra antes`() {
        val events = mutableListOf<String>()
        val waits = mutableListOf<Long>()
        var now = START_CLOCK
        val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val acceptThread =
            Thread {
                while (!socket.isClosed) {
                    runCatching { socket.accept().close() }
                }
            }.apply { start() }
        try {
            val dropTransport =
                SafeGitHubTransport(
                    allowedRepositories = setOf("acme/app"),
                    clockMillis = { now },
                    wait = { ms ->
                        events += "wait:$ms"
                        waits += ms
                        now += ms
                    },
                    baseUri = URI("http://127.0.0.1:${socket.localPort}"),
                    onRetryWait = { code, retryAt -> events += "record:$code@$retryAt" },
                )
            val failed = runCatching { dropTransport.get("/repos/acme/app", "fake") }
            assertTrue(failed.isFailure)
            assertEquals("network_error", (failed.exceptionOrNull() as WorkerException).errorCode.code)
            assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, BACKOFF_CEILING_MS, BACKOFF_CEILING_MS), waits)
            assertEquals("record:network_error@11000", events[0])
            assertEquals("wait:1000", events[1])
        } finally {
            runCatching { socket.close() }
            acceptThread.join(2_000)
        }
    }

    @Test fun `d2 timeout de leitura repete com espera crescente`() {
        val timeoutWaits = mutableListOf<Long>()
        var now = START_CLOCK
        val slowCalls = AtomicInteger()
        val slowServer =
            server { exchange ->
                if (slowCalls.incrementAndGet() <= 2) Thread.sleep(SLOW_SERVER_DELAY_MS)
                exchange.respond(STATUS_OK, "{}")
            }
        slowServer.use {
            val timeoutTransport =
                SafeGitHubTransport(
                    allowedRepositories = setOf("acme/app"),
                    clockMillis = { now },
                    wait = { ms ->
                        timeoutWaits += ms
                        now += ms
                    },
                    baseUri = localUri(slowServer),
                    requestTimeout = Duration.ofMillis(SHORT_TIMEOUT_MS),
                )
            assertEquals(STATUS_OK, timeoutTransport.get("/repos/acme/app", "fake").status)
            assertEquals(listOf(1_000L, 2_000L), timeoutWaits)
        }
    }

    @Test fun `d3 observar continua apos falha transitoria marca antiga preserva fila e espera 5min`() {
        val dir = Files.createTempDirectory("worker-loop")
        writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
        val sha = "a".repeat(40)
        val failAllRequests = AtomicBoolean(false)
        val server = transient503Server(failAllRequests, sha)
        server.use {
            var now = 1_000_000L
            val cycleWaits = mutableListOf<Long>()
            var cycleCompleted = 0
            var oldAfterFailure: Boolean? = null
            val (_, err) =
                captureStreams {
                    val env =
                        WorkerEnvironment(
                            rootDirectory = dir,
                            baseUri = localUri(server),
                            tokenStore = staticVault("fake"),
                            clockMillis = { now },
                            waitMillis = { ms ->
                                if (ms >= INTERVAL_FIVE_MIN) {
                                    cycleCompleted++
                                    if (cycleCompleted == 1) failAllRequests.set(true)
                                    if (cycleCompleted == 2) {
                                        oldAfterFailure = isDbOld(dir)
                                        failAllRequests.set(false)
                                    }
                                }
                                cycleWaits += ms
                                now += ms
                            },
                            maxCycles = 3,
                        )
                    assertEquals(0, runWorker(arrayOf("observar"), env))
                }
            assertEquals(true, oldAfterFailure)
            assertTrue(err.contains("[http_503]") && err.contains("Próxima tentativa em "))
            assertTrue(cycleWaits.any { it >= INTERVAL_FIVE_MIN })
            assertFalse(isDbOld(dir))
            WorkerDatabase(dir.resolve("worker.sqlite"), readOnly = true).use { db ->
                assertEquals(listOf(10), db.rows().map { it.number })
            }
        }
    }

    @Test fun `d3 observar encerra em 401 e configuracao invalida`() {
        val dir401 = Files.createTempDirectory("worker-401")
        writeConfig(dir401.resolve("config.json"), "acme/app", listOf("main"))
        val calls = AtomicInteger()
        val server401 =
            server { exchange ->
                calls.incrementAndGet()
                exchange.respond(STATUS_UNAUTHORIZED, """{"message":"Bad credentials"}""")
            }
        server401.use {
            val (_, err) =
                captureStreams {
                    val env = WorkerEnvironment(dir401, localUri(server401), staticVault("bad"), maxCycles = 3)
                    assertEquals(2, runWorker(arrayOf("observar"), env))
                }
            assertEquals(1, calls.get())
            assertTrue(err.contains("[http_401] Token não autorizado (HTTP 401)."))
        }

        val dirCfg = Files.createTempDirectory("worker-bad-cfg")
        Files.writeString(dirCfg.resolve("config.json"), "{invalid-json")
        val (_, cfgErr) =
            captureStreams {
                val env = WorkerEnvironment(dirCfg, URI("http://127.0.0.1:1"), staticVault("fake"))
                assertEquals(2, runWorker(arrayOf("observar"), env))
            }
        assertTrue(cfgErr.contains("[invalid_config]"))
    }

    @Test fun `d4 stackBranch e nulo para fork e branch padrao`() {
        val queriedPrs = CopyOnWriteArrayList<Int>()
        val sha = "a".repeat(40)
        val pulls =
            JSONArray()
                .put(pullJsonObject(PullSpec(1, "2026-01-01T00:00:00Z", "release", "main", sha, "acme/app")))
                .put(pullJsonObject(PullSpec(2, "2026-01-02T00:00:00Z", "main", "feat-2", sha, "acme/app")))
                .put(pullJsonObject(PullSpec(3, "2026-01-03T00:00:00Z", "main", "feat-fork", sha, "other/app")))
                .put(pullJsonObject(PullSpec(4, "2026-01-04T00:00:00Z", "feat-fork", "child", sha, "acme/app")))
        val server = simpleRepoServer(pulls, queriedPrs) { readinessBody(sha, "main") }
        server.use {
            val rows = Observer(transport(server)).read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
            assertEquals(listOf(2, 3), rows.map { it.number })
            assertEquals(listOf(2, 2, 3, 3), queriedPrs.toList())
        }
    }

    @Test fun `d5 pilha empilhada entra na ordem com commit da lista e sem consultas extras`() {
        val queriedPrs = CopyOnWriteArrayList<Int>()
        val sha10 = "1".repeat(40)
        val sha5 = "2".repeat(40)
        val sha20 = "3".repeat(40)
        val pulls =
            JSONArray()
                .put(pullJsonObject(PullSpec(10, "2026-01-01T00:00:00Z", "main", "feat-a", sha10)))
                .put(pullJsonObject(PullSpec(5, "2026-01-02T00:00:00Z", "feat-a", "feat-b", sha5)))
                .put(pullJsonObject(PullSpec(20, "2026-01-03T00:00:00Z", "main", "feat-c", sha20)))
                .put(pullJsonObject(PullSpec(30, "2026-01-04T00:00:00Z", "dev", "feat-d", "4".repeat(40))))
                .put(pullJsonObject(PullSpec(31, "2026-01-05T00:00:00Z", "feat-d", "feat-e", "5".repeat(40))))
        val server =
            simpleRepoServer(pulls, queriedPrs) { num ->
                readinessBody(if (num == 10) sha10 else sha20, "main")
            }
        server.use {
            val rows = Observer(transport(server)).read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
            assertEquals(listOf(10, 5, 20), rows.map { it.number })
            assertEquals(listOf(0, 1, 2), rows.map { it.queueOrder })
            assertEquals(sha5, rows[1].commit)
            assertEquals("WAITING", rows[1].position)
            assertEquals("waits_for_pr", rows[1].reason)
            assertEquals("AGUARDARIA_DEPENDENCIA", rows[1].action)
            assertTrue(queriedPrs.none { it in setOf(5, 30, 31) })
        }
    }

    @Test fun `d5 ciclo em base autorizada entra com dependency_cycle sem consultas extras`() {
        val cycleQueries = AtomicInteger()
        val pulls =
            JSONArray()
                .put(pullJsonObject(PullSpec(1, "2026-01-01T00:00:00Z", "release", "staging", "1".repeat(40))))
                .put(pullJsonObject(PullSpec(2, "2026-01-02T00:00:00Z", "staging", "release", "2".repeat(40))))
        val cycleServer =
            server { exchange ->
                val path = exchange.requestURI.toString()
                val result =
                    when {
                        path == "/repos/acme/app" -> {
                            """{"private":false,"default_branch":"main"}"""
                        }

                        path.startsWith("/repos/acme/app/pulls?") -> {
                            pulls.toString()
                        }

                        else -> {
                            cycleQueries.incrementAndGet()
                            "{}"
                        }
                    }
                exchange.respond(STATUS_OK, result)
            }
        cycleServer.use {
            val config = listOf(RepositoryConfig("acme/app", setOf("release", "staging")))
            val rows = Observer(transport(cycleServer)).read(config, "fake")
            assertEquals(0, cycleQueries.get())
            assertEquals(2, rows.size)
            assertTrue(rows.all { it.reason == "dependency_cycle" && it.action == "PARADO:dependency_cycle" })
        }
    }

    @Test fun `d6 automacao do github gera codigo github_automation`() {
        val sha = "a".repeat(40)
        val pulls = JSONArray().put(pullJsonObject(PullSpec(7, "2026-01-01T00:00:00Z", "main", "auto-feat", sha)))
        val server = simpleRepoServer(pulls, mutableListOf()) { readinessBody(sha, "main", autoMerge = true) }
        server.use {
            val rows = Observer(transport(server)).read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
            assertEquals("STOPPED", rows.single().position)
            assertEquals("github_automation", rows.single().reason)
            assertEquals("PARADO:github_automation", rows.single().action)
        }
    }

    @Test fun `d7 fila mostra na ordem real da fila com base autorizada e horario`() {
        val dir = Files.createTempDirectory("worker-fila-order")
        writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
        val sha10 = "1".repeat(40)
        val pulls =
            JSONArray()
                .put(pullJsonObject(PullSpec(10, "2026-01-01T00:00:00Z", "main", "feat-a", sha10)))
                .put(pullJsonObject(PullSpec(5, "2026-01-02T00:00:00Z", "feat-a", "feat-b", "2".repeat(40))))
                .put(pullJsonObject(PullSpec(20, "2026-01-03T00:00:00Z", "main", "feat-c", "3".repeat(40))))
        val server =
            simpleRepoServer(pulls, mutableListOf()) { num ->
                readinessBody(if (num == 10) sha10 else "3".repeat(40), "main")
            }
        server.use {
            val env =
                WorkerEnvironment(
                    rootDirectory = dir,
                    baseUri = localUri(server),
                    tokenStore = staticVault("fake"),
                    clockMillis = { 1_700_000_000_000L },
                )
            assertEquals(0, runWorker(arrayOf("observar", "--uma-vez"), env))
            val (out, _) = captureStreams { assertEquals(0, runWorker(arrayOf("fila"), env)) }
            val lines = out.trim().lines()
            assertTrue(lines[0].contains("ÚLTIMA FILA (atual, leitura em 2023-11-14T22:13:20Z)"))
            assertTrue(lines[1].contains("acme/app [main] #10 "))
            assertTrue(lines[2].contains("acme/app [main] #5 "))
            assertTrue(lines[3].contains("acme/app [main] #20 "))
        }
    }

    @Test fun `d8 fila e token nao usam trava nem marcam fila como antiga`() {
        val dir = Files.createTempDirectory("worker-lock-free")
        WorkerDatabase(dir.resolve("worker.sqlite")).use { db ->
            db.replaceComplete(
                listOf(StoredRow("acme/app", "main", 0, 1, "a".repeat(40), "NEXT", "READY", "INTEGRARIA")),
                Instant.EPOCH.toString(),
            )
        }
        var deletes = 0
        val vault =
            object : WorkerTokenStore {
                override fun save(token: CharArray) = Unit

                override fun read() = "stored"

                override fun delete() {
                    deletes++
                }
            }
        InstanceLock(dir.resolve("worker.lock")).use {
            val env = WorkerEnvironment(dir, URI("http://127.0.0.1:1"), vault)
            val (out, _) = captureStreams { assertEquals(0, runWorker(arrayOf("fila"), env)) }
            assertTrue(out.contains("atual"))
            assertEquals(0, runWorker(arrayOf("token", "apagar"), env))
            assertEquals(1, deletes)
        }
        WorkerDatabase(dir.resolve("worker.sqlite"), readOnly = true).use { db -> assertFalse(db.isOld()) }
    }

    @Test fun `d9 excecao propria mantem mensagem segura e desconhecida mostra apenas generico`() {
        val dir = Files.createTempDirectory("worker-ex")
        writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
        val (_, err) =
            captureStreams {
                val throwingStore =
                    object : WorkerTokenStore {
                        override fun save(token: CharArray) = Unit

                        override fun read(): String = error("SEGREDO_INTERNO (stack)")

                        override fun delete() = Unit
                    }
                val env = WorkerEnvironment(dir, URI("http://127.0.0.1:1"), throwingStore)
                assertEquals(2, runWorker(arrayOf("observar", "--uma-vez"), env))
            }
        assertFalse(err.contains("SEGREDO_INTERNO"))
        assertEquals("Falha no observador; confira configuração, conexão ou permissões.", err.trim())
    }

    @Test fun `d11 historico grava somente quando commit posicao motivo ou acao mudam`() {
        val dir = Files.createTempDirectory("worker-history")
        WorkerDatabase(dir.resolve("worker.sqlite")).use { db ->
            val r1 = StoredRow("acme/app", "main", 0, 1, "a".repeat(40), "NEXT", "READY", "INTEGRARIA")
            db.replaceComplete(listOf(r1), "2026-01-01T00:00:00Z")
            assertEquals(1, db.historyCount())

            db.replaceComplete(listOf(r1), "2026-01-01T00:05:00Z")
            assertEquals(1, db.historyCount())

            val r2 = r1.copy(commit = "b".repeat(40))
            db.replaceComplete(listOf(r2), "2026-01-01T00:10:00Z")
            assertEquals(2, db.historyCount())

            db.replaceComplete(listOf(r2), "2026-01-01T00:15:00Z")
            assertEquals(2, db.historyCount())

            val r3 = r2.copy(position = "STOPPED", reason = "behind", action = "PARADO:behind")
            db.replaceComplete(listOf(r3), "2026-01-01T00:20:00Z")
            assertEquals(3, db.historyCount())
        }
    }

    @Test fun `d13 no nulo em contexts vira leitura incompleta com codigo`() {
        val sha = "a".repeat(40)
        val pulls = JSONArray().put(pullJsonObject(PullSpec(1, "2026-01-01T00:00:00Z", "main", "feat", sha)))
        val nodes = JSONArray().put(JSONObject.NULL).put(JSONObject(checkRunJson("ci", "COMPLETED", "SUCCESS", 1)))
        val server =
            simpleRepoServer(pulls, mutableListOf()) {
                graphQlCheckBody(sha, "main", hasNextPage = false, cursor = null, nodes = nodes)
            }
        server.use {
            val dir = Files.createTempDirectory("worker-null-node")
            writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
            val (_, err) =
                captureStreams {
                    val env = WorkerEnvironment(dir, localUri(server), staticVault("fake"))
                    assertEquals(2, runWorker(arrayOf("observar", "--uma-vez"), env))
                }
            assertTrue(err.contains("[incomplete_reading]"))
        }
    }

    @Test fun `d13 pullRequest sem permissao vira codigo especifico`() {
        val sha = "a".repeat(40)
        val pulls = JSONArray().put(pullJsonObject(PullSpec(1, "2026-01-01T00:00:00Z", "main", "feat", sha)))
        val server =
            simpleRepoServer(pulls, mutableListOf()) {
                """{"data":{"repository":{"pullRequest":null}},""" +
                    """"errors":[{"type":"FORBIDDEN","message":"Resource not accessible"}]}"""
            }
        server.use {
            val dir = Files.createTempDirectory("worker-gql-forbidden")
            writeConfig(dir.resolve("config.json"), "acme/app", listOf("main"))
            val (_, err) =
                captureStreams {
                    val env = WorkerEnvironment(dir, localUri(server), staticVault("fake"))
                    assertEquals(2, runWorker(arrayOf("observar", "--uma-vez"), env))
                }
            assertTrue(err.contains("[http_403]"))
        }
    }

    @Test fun `d14 confirmacao final exige state OPEN e ausencia de errors`() {
        val sha = "a".repeat(40)
        val pulls = JSONArray().put(pullJsonObject(PullSpec(1, "2026-01-01T00:00:00Z", "main", "feat", sha)))
        listOf("CLOSED", "ERRORS").forEach { mode ->
            val gqlCalls = AtomicInteger()
            val server =
                simpleRepoServer(pulls, mutableListOf()) {
                    val n = gqlCalls.incrementAndGet()
                    when {
                        n == 1 -> {
                            readinessBody(sha, "main")
                        }

                        mode == "CLOSED" -> {
                            readinessBody(sha, "main", state = "CLOSED")
                        }

                        else -> {
                            JSONObject(readinessBody(sha, "main"))
                                .put("errors", JSONArray().put(JSONObject().put("message", "partial")))
                                .toString()
                        }
                    }
                }
            server.use {
                val res =
                    runCatching {
                        Observer(transport(server)).read(listOf(RepositoryConfig("acme/app", setOf("main"))), "fake")
                    }
                assertTrue("mode=$mode deve falhar", res.isFailure)
                assertEquals(WorkerErrorCode.INCOMPLETE_READING, (res.exceptionOrNull() as WorkerException).errorCode)
            }
        }
    }
}

private fun isDbOld(dir: Path): Boolean {
    val dbPath = dir.resolve("worker.sqlite")
    return WorkerDatabase(dbPath, readOnly = true).use { it.isOld() }
}

private fun transient503Server(
    failAllRequests: AtomicBoolean,
    sha: String,
) = server { exchange ->
    val path = exchange.requestURI.toString()
    if (failAllRequests.get()) {
        exchange.respond(STATUS_UNAVAILABLE, "down")
        return@server
    }
    val body =
        when {
            path == "/repos/acme/app" -> {
                """{"private":false,"default_branch":"main"}"""
            }

            path.startsWith("/repos/acme/app/pulls?") -> {
                "[" + pullJson(PullSpec(10, "2026-01-01T00:00:00Z", "main", "feat", sha)) + "]"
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
    exchange.respond(STATUS_OK, body)
}

private fun simpleRepoServer(
    pulls: JSONArray,
    queriedPrs: MutableList<Int>,
    graphqlResponse: (Int) -> String,
) = server { exchange ->
    val path = exchange.requestURI.toString()
    val body = exchange.requestBody.readBytes().decodeToString()
    val result =
        when {
            path == "/repos/acme/app" -> {
                """{"private":false,"default_branch":"main"}"""
            }

            path.startsWith("/repos/acme/app/pulls?") -> {
                pulls.toString()
            }

            path.startsWith("/repos/acme/app/rules/") -> {
                "[]"
            }

            path.startsWith("/repos/acme/app/compare/") -> {
                """{"behind_by":0}"""
            }

            path == "/graphql" -> {
                val num = JSONObject(body).getJSONObject("variables").getInt("number")
                queriedPrs += num
                graphqlResponse(num)
            }

            else -> {
                "{}"
            }
        }
    exchange.respond(STATUS_OK, result)
}
