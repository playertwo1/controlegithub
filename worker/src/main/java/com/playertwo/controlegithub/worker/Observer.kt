@file:Suppress("MagicNumber", "MaxLineLength")

package com.playertwo.controlegithub.worker

import com.playertwo.controlegithub.MERGE_READINESS_QUERY
import com.playertwo.controlegithub.MergeReadinessSnapshot
import com.playertwo.controlegithub.QueueCandidate
import com.playertwo.controlegithub.QueuePosition
import com.playertwo.controlegithub.buildMergeQueues
import com.playertwo.controlegithub.checkContexts
import com.playertwo.controlegithub.encodeSegment
import com.playertwo.controlegithub.lastCommit
import com.playertwo.controlegithub.parseMergeReadiness
import com.playertwo.controlegithub.queueReading
import com.playertwo.controlegithub.resolveMergeQueue
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

private const val PAGE_LIMIT = 10
private const val PER_PAGE = 100
private val shaPattern = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

internal class Observer(
    private val transport: SafeGitHubTransport,
    private val now: () -> Instant = Instant::now,
) {
    fun read(
        config: List<RepositoryConfig>,
        token: String,
    ): List<StoredRow> {
        if (config.isEmpty()) return emptyList()
        val candidates = mutableListOf<QueueCandidate>()
        val captured = mutableMapOf<String, MergeReadinessSnapshot>()
        for (entry in config) {
            val metadata = transport.get("/repos/${entry.repository}", token)
            val metadataNode = JSONObject(metadata.body)
            check(metadata.status == 200 && metadataNode.opt("private") == false) { "${entry.repository}: repositório não público ou sem permissão." }
            val pulls = readPulls(entry.repository, token)
            for (pull in pulls) {
                val number = pull.optInt("number")
                val base =
                    pull
                        .optJSONObject("base")
                        ?.optString("ref")
                        .orEmpty()
                if (number <= 0 || base !in entry.bases) continue
                val headRef = pull.optJSONObject("head")?.optString("ref")
                val candidate = QueueCandidate(entry.repository, number, runCatching { Instant.parse(pull.optString("created_at")) }.getOrNull(), base, headRef)
                candidates += candidate
                captured[candidate.id] = readPull(entry, number, token)
            }
        }
        check(captured.values.all { it.reading.checks != null && it.reading.requiredChecks != null && it.reading.behindBy != null }) {
            "Leitura incompleta; a última fila completa foi preservada."
        }
        val queues = buildMergeQueues(candidates)
        val readings = captured.mapValues { queueReading(it.value) }
        return queues.flatMap { resolveMergeQueue(it, readings, trusted = true) }.map { resolved ->
            val candidate = resolved.slot.candidate
            val snapshot = captured[candidate.id] ?: error("Leitura ausente.")
            val reason = snapshot.verdict.problems.firstNotNullOfOrNull { it.reason?.code } ?: "READY"
            StoredRow(candidate.repository, candidate.number, snapshot.headSha, resolved.position.name, reason, action(resolved.position, reason))
        }
    }

    private fun readPulls(
        repository: String,
        token: String,
    ): List<JSONObject> {
        val all = mutableListOf<JSONObject>()
        for (page in 1..PAGE_LIMIT) {
            val response = transport.get("/repos/$repository/pulls?state=open&sort=created&direction=desc&per_page=$PER_PAGE&page=$page", token)
            check(response.status == 200) { "$repository: ${response.failureDescription()}${response.retryAtMillis?.let { "; retryAt=${Instant.ofEpochMilli(it)}"}.orEmpty()}." }
            val items = JSONArray(response.body)
            for (index in 0 until items.length()) all += items.getJSONObject(index)
            if (items.length() < PER_PAGE) return all
        }
        error("$repository: limite de páginas de PRs atingido; leitura incompleta.")
    }

    @Suppress("LongMethod", "CyclomaticComplexMethod", "LoopWithTooManyJumpStatements")
    private fun readPull(
        entry: RepositoryConfig,
        number: Int,
        token: String,
    ): MergeReadinessSnapshot {
        val owner = entry.repository.substringBefore('/')
        val name = entry.repository.substringAfter('/')
        val contexts = JSONArray()
        var first: JSONObject? = null
        var repositoryNode: JSONObject? = null
        var cursor: String? = null
        var complete = true
        for (pageNumber in 1..PAGE_LIMIT) {
            val variables =
                JSONObject()
                    .put("owner", owner)
                    .put("name", name)
                    .put("number", number)
                    .put("after", cursor ?: JSONObject.NULL)
            val response = transport.graphql(JSONObject().put("query", MERGE_READINESS_QUERY).put("variables", variables).toString(), token)
            check(response.status == 200) { "${entry.repository} #$number: ${response.failureDescription()}${response.retryAtMillis?.let { "; retryAt=${Instant.ofEpochMilli(it)}"}.orEmpty()}." }
            val root = JSONObject(response.body)
            val data = root.optJSONObject("data") ?: error("${entry.repository} #$number: leitura incompleta.")
            val repo = data.optJSONObject("repository") ?: error("${entry.repository} #$number: leitura incompleta.")
            val pull = repo.optJSONObject("pullRequest") ?: error("${entry.repository} #$number: leitura incompleta.")
            val page = pull.checkContexts()
            val head = pull.optString("headRefOid")
            complete = complete && root.optJSONArray("errors").let { it == null || it.length() == 0 } && head == pull.lastCommit()?.optString("oid") && (first == null || first?.optString("headRefOid") == head)
            if (first == null) {
                first = pull
                repositoryNode = JSONObject(repo.toString()).also { it.remove("pullRequest") }
            }
            page?.optJSONArray("nodes")?.let { nodes -> for (index in 0 until nodes.length()) contexts.put(nodes.getJSONObject(index)) }
            val pageInfo = page?.optJSONObject("pageInfo")
            val hasNextPage = pageInfo?.optBoolean("hasNextPage") == true
            cursor = pageInfo?.optString("endCursor")?.takeIf(String::isNotBlank).takeIf { hasNextPage }
            if (hasNextPage && cursor == null) complete = false
            if (cursor == null) break
            if (pageNumber == PAGE_LIMIT) complete = false
        }
        val initial = first ?: error("${entry.repository} #$number: leitura vazia.")
        val base = initial.optString("baseRefName")
        require(base in entry.bases) { "${entry.repository} #$number: base não autorizada." }
        val head = initial.optString("headRefOid")
        require(shaPattern.matches(head)) { "${entry.repository} #$number: commit inválido." }
        val rules = JSONArray()
        var rulesComplete = false
        var rulesStatus = 200
        for (page in 1..PAGE_LIMIT) {
            val response = transport.get("/repos/${entry.repository}/rules/branches/${encodeSegment(base)}?per_page=$PER_PAGE&page=$page", token)
            rulesStatus = response.status
            if (response.status != 200) break
            val items = JSONArray(response.body)
            for (index in 0 until items.length()) rules.put(items.getJSONObject(index))
            if (items.length() < PER_PAGE) {
                rulesComplete = true
                break
            }
        }
        val compareResponse = transport.get("/repos/${entry.repository}/compare/${encodeSegment(base)}...$head?per_page=1", token)
        val behind = if (compareResponse.status == 200) JSONObject(compareResponse.body).opt("behind_by") as? Int else null
        val finalCheck =
            transport.graphql(
                JSONObject()
                    .put("query", MERGE_READINESS_QUERY)
                    .put(
                        "variables",
                        JSONObject()
                            .put("owner", owner)
                            .put("name", name)
                            .put("number", number)
                            .put("after", JSONObject.NULL),
                    ).toString(),
                token,
            )
        check(finalCheck.status == 200) { "${entry.repository} #$number: não foi possível confirmar o commit final (${finalCheck.failureDescription()})${finalCheck.retryAtMillis?.let { "; retryAt=${Instant.ofEpochMilli(it)}"}.orEmpty()}." }
        val finalNode = JSONObject(finalCheck.body).optJSONObject("data")?.optJSONObject("repository")?.optJSONObject("pullRequest")
        complete = complete && finalNode?.optString("headRefOid") == head && finalNode.optString("baseRefName") == base
        val payload =
            JSONObject()
                .put("pullRequest", initial)
                .put("repository", repositoryNode)
                .put("contexts", contexts)
                .put("complete", complete && rulesComplete && rulesStatus == 200 && compareResponse.status == 200)
                .put("rules", rules)
                .put("behindBy", behind ?: JSONObject.NULL)
        return parseMergeReadiness(payload.toString(), now()) ?: error("${entry.repository} #$number: leitura inválida.")
    }

    private fun action(
        position: QueuePosition,
        reason: String,
    ) = when (position) {
        QueuePosition.NEXT -> "INTEGRARIA"
        QueuePosition.QUEUED -> "AGUARDARIA_FILA"
        QueuePosition.WAITING -> "AGUARDARIA_DEPENDENCIA"
        QueuePosition.STOPPED -> "PARADO:$reason"
        QueuePosition.READING -> "LEITURA_INCOMPLETA"
    }
}
