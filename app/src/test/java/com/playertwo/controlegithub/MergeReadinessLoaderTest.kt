package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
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

class MergeReadinessLoaderTest {
    private val head = "a".repeat(40)

    private fun checkRun(
        name: String,
        conclusion: String? = "SUCCESS",
        appId: Int = 7,
        required: Boolean = false,
    ) = JSONObject()
        .put("__typename", "CheckRun")
        .put("name", name)
        .put("status", if (conclusion == null) "IN_PROGRESS" else "COMPLETED")
        .put("conclusion", conclusion ?: JSONObject.NULL)
        .put("isRequired", required)
        .put("checkSuite", JSONObject().put("app", JSONObject().put("databaseId", appId)))

    private fun pullRequest(
        contexts: List<JSONObject>?,
        next: String? = null,
        oid: String = head,
        classic: List<String>? = null,
    ): JSONObject {
        val pageInfo = JSONObject().put("hasNextPage", next != null).put("endCursor", next ?: JSONObject.NULL)
        val page =
            JSONObject()
                .put("pageInfo", pageInfo)
                .put("nodes", JSONArray(contexts.orEmpty()))
        val rollup = if (contexts == null) JSONObject.NULL else JSONObject().put("contexts", page)
        val commit = JSONObject().put("oid", oid).put("statusCheckRollup", rollup)
        val rule = classic?.let { JSONObject().put("requiredStatusCheckContexts", JSONArray(it)) } ?: JSONObject.NULL
        return JSONObject()
            .put("state", "OPEN")
            .put("isDraft", false)
            .put("mergeable", "MERGEABLE")
            .put("mergeStateStatus", "CLEAN")
            .put("reviewDecision", JSONObject.NULL)
            .put("headRefOid", head)
            .put("baseRefName", "release/2.x")
            .put("baseRef", JSONObject().put("refUpdateRule", rule))
            .put("commits", JSONObject().put("nodes", JSONArray().put(JSONObject().put("commit", commit))))
    }

    private fun response(
        pullRequest: JSONObject,
        error: String? = null,
    ): String =
        JSONObject()
            .put("data", JSONObject().put("repository", JSONObject().put("pullRequest", pullRequest)))
            .apply { error?.let { put("errors", JSONArray().put(JSONObject().put("type", it))) } }
            .toString()

    private fun rules(vararg checks: Pair<String, Int?>): String {
        val required =
            checks.map { (name, app) ->
                JSONObject().put("context", name).put("integration_id", app ?: JSONObject.NULL)
            }
        val parameters = JSONObject().put("required_status_checks", JSONArray(required))
        val rule = JSONObject().put("type", "required_status_checks").put("parameters", parameters)
        return JSONArray().put(JSONObject().put("type", "deletion")).put(rule).toString()
    }

    private fun load(
        graphQl: List<String>,
        rules: Pair<Int, String> = 200 to "[]",
        compare: Pair<Int, String> = 200 to """{"behind_by":0}""",
        requests: MutableList<String> = mutableListOf(),
    ): MergeReadinessResult {
        val pending = ArrayDeque(graphQl)
        val seen = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val target =
                exchange.requestURI.rawPath +
                    exchange.requestURI.rawQuery
                        ?.let { "?$it" }
                        .orEmpty()
            seen += "${exchange.requestMethod} $target"
            val (status, body) =
                when {
                    "/rules/" in target -> rules
                    "/compare/" in target -> compare
                    else -> 200 to (if (pending.size > 1) pending.removeFirst() else pending.first())
                }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        return try {
            val client = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))
            val loader = MergeReadinessLoader(client, nowMillis = { 1_000 }, calculatingDelayMillis = 1)
            runBlocking { loader.load("octo", "token", "acme/app", 5) }
        } finally {
            server.stop(0)
            requests += seen
        }
    }

    private fun MergeReadinessResult.snapshot() = (this as MergeReadinessResult.Loaded).snapshot

    private fun one(
        vararg contexts: JSONObject,
        change: JSONObject.() -> Unit = {},
    ) = listOf(response(pullRequest(contexts.toList()).apply(change)))

    @Test
    fun `leitura completa conclui pronto e consulta regra e atraso da base`() {
        val requests = mutableListOf<String>()
        val snapshot = load(one(checkRun("build")), rules = 200 to rules("build" to 7), requests = requests).snapshot()

        assertEquals(MergeConclusion.READY, snapshot.verdict.conclusion)
        assertEquals(head, snapshot.headSha)
        assertEquals(Instant.ofEpochMilli(1_000), snapshot.fetchedAt)
        assertEquals(
            listOf(
                "POST /graphql",
                "GET /repos/acme/app/rules/branches/release%2F2.x?per_page=100&page=1",
                "GET /repos/acme/app/compare/release%2F2.x...$head?per_page=1",
            ),
            requests,
        )
    }

    @Test
    fun `check de outro emissor nao cumpre a regra`() {
        val snapshot = load(one(checkRun("build", appId = 9)), rules = 200 to rules("build" to 7)).snapshot()

        assertEquals(MergeReason.REQUIRED_CHECK_MISSING, snapshot.verdict.main?.reason)
    }

    @Test
    fun `protecao classica exige check mesmo com lista de regras vazia`() {
        val classic = response(pullRequest(listOf(checkRun("lint")), classic = listOf("build")))
        val main = load(listOf(classic)).snapshot().verdict.main

        assertEquals(MergeReason.REQUIRED_CHECK_MISSING, main?.reason)
        assertTrue("build" in main?.message.orEmpty())
    }

    @Test
    fun `check marcado pelo github como exigido conta mesmo sem regra lida`() {
        val main = load(one(checkRun("build", "FAILURE", required = true))).snapshot().verdict.main

        assertEquals(MergeReason.REQUIRED_CHECK_FAILED, main?.reason)
    }

    @Test
    fun `status de commit exigido vale pela confirmacao do github`() {
        fun status(required: Boolean) =
            JSONObject()
                .put("__typename", "StatusContext")
                .put("context", "ci/ext")
                .put("state", "SUCCESS")
                .put("isRequired", required)
        val rule = 200 to rules("ci/ext" to 7)

        assertEquals(MergeConclusion.READY, load(one(status(true)), rules = rule).snapshot().verdict.conclusion)
        val unconfirmed = load(one(status(false)), rules = rule).snapshot()
        assertEquals(MergeReason.REQUIRED_CHECK_MISSING, unconfirmed.verdict.main?.reason)
    }

    @Test
    fun `segunda pagina de checks e lida`() {
        val pages =
            listOf(
                response(pullRequest(listOf(checkRun("a")), next = "c1")),
                response(pullRequest(listOf(checkRun("b", "FAILURE")))),
            )

        assertEquals(
            MergeReason.CHECK_FAILED,
            load(pages)
                .snapshot()
                .verdict.main
                ?.reason,
        )
    }

    @Test
    fun `dado ausente ou parcial nao confirma`() {
        val build = checkRun("build")
        val partial = response(pullRequest(listOf(build)), error = "SERVICE_UNAVAILABLE")
        val otherCommit = response(pullRequest(listOf(build), oid = "b".repeat(40)))
        val cases =
            mapOf(
                "erro parcial" to load(listOf(partial)),
                "commit mudou" to load(listOf(otherCommit)),
                "regra proibida" to load(one(build), rules = 403 to "{}"),
                "comparacao falhou" to load(one(build), compare = 500 to "{}"),
                "comparacao sem o campo" to load(one(build), compare = 200 to "{}"),
                "estado ausente" to load(one(build) { remove("mergeStateStatus") }),
                "revisao ausente" to load(one(build) { remove("reviewDecision") }),
                "check sem nome" to load(one(checkRun("build").apply { remove("name") })),
            )
        cases.forEach { (name, result) ->
            assertEquals(name, MergeConclusion.UNCONFIRMED, result.snapshot().verdict.conclusion)
        }
    }

    @Test
    fun `sem checks e atraso aparecem como risco`() {
        val withoutChecks = listOf(response(pullRequest(null)))
        val snapshot = load(withoutChecks, compare = 200 to """{"behind_by":2}""").snapshot()

        assertEquals(
            listOf(MergeReason.BEHIND, MergeReason.NO_CHECKS),
            snapshot.verdict.problems.map(MergeRuleResult::reason),
        )
    }

    @Test
    fun `conflito ainda em calculo e lido de novo`() {
        val calculating = one(checkRun("build")) { put("mergeable", "UNKNOWN").put("mergeStateStatus", "UNKNOWN") }

        assertEquals(MergeConclusion.READY, load(calculating + one(checkRun("build"))).snapshot().verdict.conclusion)
        val stuck = load(calculating + calculating + calculating).snapshot()
        assertEquals(MergeReason.CONFLICT_UNKNOWN, stuck.verdict.main?.reason)
    }

    @Test
    fun `sessao expirada em qualquer leitura encerra com nao autorizado`() {
        val expired = MergeReadinessResult.Failed(GitHubHttpError.UNAUTHORIZED)

        assertEquals(expired, load(one(checkRun("build")), rules = 401 to "{}"))
        assertEquals(expired, load(one(checkRun("build")), compare = 401 to "{}"))
        val limited = load(one(checkRun("build")), compare = 429 to "{}") as MergeReadinessResult.Failed
        assertEquals(GitHubHttpError.RATE_LIMITED, limited.error)
    }

    @Test
    fun `erro parcial nao culpa as regras lidas`() {
        val partial = response(pullRequest(listOf(checkRun("build"))), error = "SERVICE_UNAVAILABLE")

        assertEquals(
            MergeReason.INCOMPLETE,
            load(listOf(partial))
                .snapshot()
                .verdict.main
                ?.reason,
        )
        val forbidden = load(one(checkRun("build")), rules = 403 to "{}").snapshot()
        assertEquals(MergeReason.RULES_UNREADABLE, forbidden.verdict.main?.reason)
    }

    @Test
    fun `pr inacessivel ou limite devolve falha`() {
        val missing = """{"data":{"repository":{"pullRequest":null}},"errors":[{"type":"NOT_FOUND"}]}"""
        val cases =
            mapOf(
                missing to GitHubHttpError.NOT_FOUND,
                """{"errors":[{"type":"RATE_LIMITED"}]}""" to GitHubHttpError.RATE_LIMITED,
                "não é json" to GitHubHttpError.UNEXPECTED,
            )
        cases.forEach { (body, error) -> assertEquals(MergeReadinessResult.Failed(error), load(listOf(body))) }
        assertNull(parseMergeReadiness("{}", Instant.EPOCH))
    }
}
