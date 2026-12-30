package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class QueueMergerTest {
    private val head = "a".repeat(40)
    private val writes = CopyOnWriteArrayList<Pair<String, JSONObject>>()
    private val readings = AtomicInteger()

    /** GitHub falso. Cada campo é o que ele responde no momento da releitura ou do envio. */
    private data class Server(
        val head: String = "a".repeat(40),
        val base: String = "main",
        val state: String = "OPEN",
        val check: String = "SUCCESS",
        val review: String? = null,
        val rules: Pair<Int, String> = 200 to "[]",
        val autoMerge: Boolean = false,
        val queue: Boolean = false,
        val reading: Int = 200,
        val merge: Pair<Int, String> = 200 to "{\"merged\":true}",
        /** A resposta do merge nunca chega. */
        val hangs: Boolean = false,
        /** Respostas a "foi integrado?", em ordem; a última se repete. */
        val merged: List<Pair<Int, String>> = listOf(200 to "{\"merged\":false}"),
        val update: Int = 202,
        val retryAfter: String? = null,
        /** Segura a resposta do merge até o teste liberar. */
        val gate: CountDownLatch? = null,
        val readingGate: CountDownLatch? = null,
    )

    private fun Server.pullRequest(): String {
        val check =
            JSONObject()
                .put("__typename", "CheckRun")
                .put("name", "build")
                .put("status", "COMPLETED")
                .put("conclusion", check)
        val rollup = JSONObject().put("contexts", JSONObject().put("nodes", JSONArray().put(check)))
        val commit = JSONObject().put("oid", head).put("statusCheckRollup", rollup)
        val node =
            JSONObject()
                .put("state", state)
                .put("isDraft", false)
                .put("mergeable", "MERGEABLE")
                .put("mergeStateStatus", "CLEAN")
                .put("reviewDecision", review ?: JSONObject.NULL)
                .put("headRefOid", head)
                .put("baseRefName", base)
                .put("isMergeQueueEnabled", queue)
                .put("autoMergeRequest", if (autoMerge) JSONObject().put("enabledAt", "x") else JSONObject.NULL)
                .put("commits", JSONObject().put("nodes", JSONArray().put(JSONObject().put("commit", commit))))
        val repository =
            JSONObject()
                .put("mergeCommitAllowed", true)
                .put("squashMergeAllowed", true)
                .put("rebaseMergeAllowed", false)
                .put("viewerDefaultMergeMethod", "SQUASH")
                .put("pullRequest", node)
        return JSONObject().put("data", JSONObject().put("repository", repository)).toString()
    }

    @Suppress("CyclomaticComplexMethod")
    private fun <T> withMerger(
        server: Server,
        readTimeout: Int = READ_TIMEOUT,
        block: suspend (QueueMerger) -> T,
    ): T {
        val merged = ArrayDeque(server.merged)
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        http.executor = executor
        http.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            val body = exchange.requestBody.readBytes().decodeToString()
            if (exchange.requestMethod == "PUT") writes += path to JSONObject(body)
            val (status, answer) =
                when {
                    path == "/graphql" -> server.reading to server.pullRequest()
                    path.contains("/rules/") -> server.rules
                    path.contains("/compare/") -> 200 to "{\"behind_by\":0}"
                    path.endsWith("/update-branch") -> server.update to "{}"
                    path.endsWith("/merge") -> server.merge
                    else -> if (merged.size > 1) merged.removeFirst() else merged.first()
                }
            if (path.endsWith("/merge") && server.hangs) Thread.sleep(READ_TIMEOUT * 3L)
            if (path == "/graphql") {
                readings.incrementAndGet()
                server.readingGate?.await(10, TimeUnit.SECONDS)
            }
            if (path.endsWith("/merge")) {
                server.gate?.await(10, TimeUnit.SECONDS)
                server.retryAfter?.let { exchange.responseHeaders.add("Retry-After", it) }
            }
            runCatching {
                val bytes = answer.toByteArray()
                exchange.sendResponseHeaders(status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        http.start()
        return try {
            val url = URI.create("http://127.0.0.1:${http.address.port}/")
            val client = GitHubHttpClient(url, readTimeoutMillis = readTimeout)
            val user = GitHubUser("conta-exemplo", "https://github.com/conta-exemplo")
            val session = GitHubSession(user, SessionCredentials("fixture-token"))
            val loader = MergeReadinessLoader(client, calculatingDelayMillis = 1)
            runBlocking { block(QueueMerger(client, loader, session, confirmDelayMillis = 1)) }
        } finally {
            http.stop(0)
            executor.shutdownNow()
        }
    }

    private val pullRequest =
        GitHubPullRequest(
            number = 31,
            title = "Filtro de avisos",
            state = GitHubPullRequestState.OPEN,
            repository = "conta-exemplo/exemplo-app",
            author = null,
            labels = emptyList(),
            updatedAt = null,
        )

    private val approval =
        QueueApproval(
            pullRequest = pullRequest,
            snapshot =
                MergeReadinessSnapshot(
                    headSha = head,
                    baseBranch = "main",
                    reading =
                        MergeReading(
                            isOpen = true,
                            isDraft = false,
                            conflict = MergeConflictState.NONE,
                            gitHubState = GitHubMergeState.CLEAN,
                            review = MergeReviewState.NOT_REQUIRED,
                            checks = listOf(MergeCheck("build", MergeCheckState.PASSED)),
                            requiredChecks = emptyList(),
                            behindBy = 0,
                        ),
                    fetchedAt = Instant.EPOCH,
                ),
            method = PullRequestMergeMethod.SQUASH,
        )

    private fun integrate(server: Server) = withMerger(server) { it.integrate(approval) }

    @Test
    fun `envia o commit aprovado e so confirma com merged`() {
        assertEquals(QueueMergeOutcome.Merged, integrate(Server()))
        val (path, body) = writes.single()
        assertEquals("/repos/conta-exemplo/exemplo-app/pulls/31/merge", path)
        assertEquals(head, body.getString("sha"))
        assertEquals("squash", body.getString("merge_method"))
    }

    @Test
    fun `mudanca antes do envio cancela sem escrever`() {
        val changes =
            mapOf(
                "commit novo" to Server(head = "b".repeat(40)),
                "destino mudou" to Server(base = "release"),
                "build" to Server(check = "FAILURE"),
                "revis" to Server(review = "REVIEW_REQUIRED"),
                "regras" to Server(rules = 500 to "{}"),
                "fechado ou integrado" to Server(state = "MERGED"),
                "auto-merge" to Server(autoMerge = true),
                "fila de merge" to Server(queue = true),
                "reler" to Server(reading = 502),
            )
        changes.forEach { (expected, server) ->
            val outcome = integrate(server) as QueueMergeOutcome.Stopped
            assertTrue("$expected: ${outcome.message}", expected in outcome.message)
            assertTrue(outcome.message, outcome.message.startsWith("Nada foi enviado"))
        }
        assertEquals(0, writes.size)
    }

    @Test
    fun `recusa do github para e pede nova aprovacao`() {
        listOf(403, 405, 409, 422, 429).forEach { status ->
            writes.clear()
            val outcome = integrate(Server(merge = status to "{}", merged = listOf(200 to "{\"merged\":true}")))
            assertTrue("$status $outcome", outcome is QueueMergeOutcome.Stopped)
            assertTrue("$status $outcome", "aprove outra vez" in (outcome as QueueMergeOutcome.Stopped).message)
            assertEquals("$status", 1, writes.size)
        }
        val expired = integrate(Server(merge = 401 to "{}")) as QueueMergeOutcome.Stopped
        assertEquals(GitHubHttpError.UNAUTHORIZED, expired.error)
    }

    @Test
    fun `resposta perdida consulta o pr e nunca envia de novo`() {
        val yes = 200 to "{\"merged\":true}"
        val no = 200 to "{\"merged\":false}"
        val expected =
            listOf(
                listOf(yes) to QueueMergeOutcome.Merged::class,
                listOf(no, yes) to QueueMergeOutcome.Merged::class,
                listOf(no) to QueueMergeOutcome.Stopped::class,
                listOf(500 to "{}") to QueueMergeOutcome.Unconfirmed::class,
            )
        expected.forEach { (answers, outcome) ->
            listOf(Server(hangs = true), Server(merge = 502 to "{}"), Server(merge = 200 to "{}")).forEach { server ->
                writes.clear()
                assertEquals(outcome, integrate(server.copy(merged = answers))::class)
                assertEquals(1, writes.size)
            }
        }
    }

    @Test
    fun `atualizar branch envia o commit esperado`() {
        assertNull(withMerger(Server()) { it.updateBranch(pullRequest, head) })
        val (path, body) = writes.single()
        assertEquals("/repos/conta-exemplo/exemplo-app/pulls/31/update-branch", path)
        assertEquals(head, body.getString("expected_head_sha"))

        listOf(403, 422, 500).forEach { status ->
            val stopped = withMerger(Server(update = status)) { it.updateBranch(pullRequest, head) }
            assertTrue("$status", stopped != null)
        }
    }

    @Test
    fun `limite de uso nao vira falta de permissao`() {
        val outcome = integrate(Server(merge = 403 to "{}", retryAfter = "60")) as QueueMergeOutcome.Stopped
        assertEquals(GitHubHttpError.RATE_LIMITED, outcome.error)
        assertTrue(outcome.message, "permissão" !in outcome.message)
    }

    @Test
    fun `tela descartada no meio do envio nao permite um segundo`() {
        val gate = CountDownLatch(1)
        withMerger(Server(gate = gate), readTimeout = 10_000) { merger ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val state = QueueMergeState(scope)
            state.attach(merger) { }
            state.open(pullRequest, approval.snapshot)
            state.integrate()
            state.integrate()
            awaitUntil { writes.isNotEmpty() }

            // A Activity foi recriada: a tela antiga sai e outra entra com o mesmo pedido em andamento.
            state.detach(merger)
            state.attach(merger) { }
            assertEquals(QueueMergeStep.Working, state.step)
            state.open(pullRequest, approval.snapshot)
            state.integrate()
            state.askUpdate(pullRequest, approval.snapshot)
            assertNull(state.updating)
            state.close()
            assertEquals(QueueMergeStep.Working, state.step)

            gate.countDown()
            awaitUntil { state.step is QueueMergeStep.Finished && state.changes == 1 }
            assertEquals(QueueMergeStep.Finished(QueueMergeOutcome.Merged), state.step)
            assertEquals(1, writes.size)
            scope.cancel()
        }
    }

    @Test
    fun `sair durante a releitura desiste do envio`() {
        val gate = CountDownLatch(1)
        withMerger(Server(readingGate = gate), readTimeout = 10_000) { merger ->
            val state = QueueMergeState(CoroutineScope(Dispatchers.Default))
            state.attach(merger) { }
            state.open(pullRequest, approval.snapshot)
            state.integrate()
            awaitUntil { readings.get() > 0 }
            state.detach(merger)
            gate.countDown()
            awaitUntil { state.changes == 1 }
            val outcome = (state.step as QueueMergeStep.Finished).outcome as QueueMergeOutcome.Stopped
            assertTrue(outcome.message, outcome.message.startsWith("Nada foi enviado"))
            assertEquals(0, writes.size)
        }
    }

    @Test
    fun `401 de um pedido antigo nao encerra a sessao renovada`() {
        listOf(false to 1, true to 0).forEach { (renewed, expected) ->
            writes.clear()
            val gate = CountDownLatch(1)
            val expired = AtomicInteger()
            withMerger(Server(merge = 401 to "{}", gate = gate), readTimeout = 10_000) { merger ->
                val state = QueueMergeState(CoroutineScope(Dispatchers.Default))
                state.attach(merger) { expired.incrementAndGet() }
                state.open(pullRequest, approval.snapshot)
                state.integrate()
                awaitUntil { writes.isNotEmpty() }
                if (renewed) {
                    state.detach(merger)
                    withMerger(Server()) { state.attach(it) { expired.incrementAndGet() } }
                }
                gate.countDown()
                awaitUntil { state.changes == 1 }
                delay(50)
                assertEquals("renovada=$renewed", expected, expired.get())
            }
        }
    }

    @Test
    fun `sair da tela esquece a aprovacao que nao foi confirmada`() {
        withMerger(Server()) { merger ->
            val state = QueueMergeState(CoroutineScope(Dispatchers.Default))
            state.attach(merger) { }
            state.open(pullRequest, approval.snapshot)
            state.detach(merger)
            assertNull(state.approval)
            state.integrate()
            assertEquals(0, writes.size)
        }
    }

    private suspend fun awaitUntil(condition: () -> Boolean) = withTimeout(10_000) { while (!condition()) delay(10) }

    private companion object {
        const val READ_TIMEOUT = 300
    }
}
