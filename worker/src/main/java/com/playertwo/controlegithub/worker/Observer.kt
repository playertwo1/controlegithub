package com.playertwo.controlegithub.worker

import com.playertwo.controlegithub.MERGE_READINESS_QUERY
import com.playertwo.controlegithub.MergeQueue
import com.playertwo.controlegithub.MergeReadinessSnapshot
import com.playertwo.controlegithub.QueueCandidate
import com.playertwo.controlegithub.QueueEntry
import com.playertwo.controlegithub.QueuePosition
import com.playertwo.controlegithub.buildMergeQueues
import com.playertwo.controlegithub.checkContexts
import com.playertwo.controlegithub.encodeSegment
import com.playertwo.controlegithub.lastCommit
import com.playertwo.controlegithub.objects
import com.playertwo.controlegithub.parseMergeReadiness
import com.playertwo.controlegithub.queueReading
import com.playertwo.controlegithub.resolveMergeQueue
import com.playertwo.controlegithub.text
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

private const val PAGE_LIMIT = 10
private const val PER_PAGE = 100
private const val READY_REASON_CODE = "READY"
private const val WAITS_FOR_PR_REASON_CODE = "waits_for_pr"
private const val CYCLE_REASON_CODE = "dependency_cycle"
private const val AUTOMATION_REASON_CODE = "github_automation"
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
        val keptQueues = mutableListOf<MergeQueue>()
        val listHeadShas = mutableMapOf<String, String>()
        val captured = mutableMapOf<String, MergeReadinessSnapshot>()

        for (entry in config) {
            val defaultBranch = readPublicDefaultBranch(entry.repository, token)
            val pulls = readPulls(entry.repository, token)
            val repoCandidates = collectCandidates(entry, defaultBranch, pulls, listHeadShas)
            val authorizedQueues = buildMergeQueues(repoCandidates).filter { it.baseBranch in entry.bases }
            keptQueues += authorizedQueues
            readQueueSnapshots(entry, authorizedQueues, listHeadShas, captured, token)
        }

        val allComplete =
            captured.values.all {
                it.reading.checks != null &&
                    it.reading.requiredChecks != null &&
                    it.reading.behindBy != null
            }
        workerGuard(allComplete, WorkerErrorCode.INCOMPLETE_READING)

        val readings = captured.mapValues { queueReading(it.value) }
        val resolvedEntries =
            keptQueues.flatMap { queue ->
                resolveMergeQueue(queue, readings, trusted = true).map { resolved -> queue.baseBranch to resolved }
            }
        return resolvedEntries.mapIndexed { order, (baseBranch, resolved) ->
            toStoredRow(baseBranch, order, resolved, listHeadShas, captured)
        }
    }

    private fun readPublicDefaultBranch(
        repository: String,
        token: String,
    ): String? {
        val metadata = transport.get("/repos/$repository", token)
        requireOk(metadata)
        val metadataNode = parseJsonObject(metadata.body)
        workerGuard(metadataNode.opt("private") == false, WorkerErrorCode.REPO_NOT_PUBLIC)
        return metadataNode.text("default_branch")
    }

    private fun readQueueSnapshots(
        entry: RepositoryConfig,
        queues: List<MergeQueue>,
        listHeadShas: Map<String, String>,
        captured: MutableMap<String, MergeReadinessSnapshot>,
        token: String,
    ) {
        for (queue in queues) {
            for (slot in queue.slots) {
                if (slot.waitsFor == null && !slot.inCycle) {
                    captured[slot.candidate.id] =
                        readPull(entry, slot.candidate.number, slot.candidate.baseBranch, token)
                } else {
                    val listSha = listHeadShas[slot.candidate.id]
                    workerGuard(listSha != null && shaPattern.matches(listSha), WorkerErrorCode.INVALID_RESPONSE)
                }
            }
        }
    }

    private fun readPulls(
        repository: String,
        token: String,
    ): List<JSONObject> {
        val all = mutableListOf<JSONObject>()
        for (page in 1..PAGE_LIMIT) {
            val path = "/repos/$repository/pulls?state=open&sort=created&direction=desc&per_page=$PER_PAGE&page=$page"
            val response = transport.get(path, token)
            requireOk(response)
            val items = parseJsonArray(response.body)
            for (index in 0 until items.length()) {
                val item = items.optJSONObject(index) ?: throw WorkerException(WorkerErrorCode.INVALID_RESPONSE)
                all += item
            }
            if (items.length() < PER_PAGE) return all
        }
        throw WorkerException(WorkerErrorCode.INCOMPLETE_READING)
    }

    private fun readPull(
        entry: RepositoryConfig,
        number: Int,
        expectedBase: String,
        token: String,
    ): MergeReadinessSnapshot {
        val checkRead = readCheckContexts(entry, number, token)
        val initial = checkRead.first
        val base = initial.text("baseRefName")
        workerGuard(base == expectedBase, WorkerErrorCode.INCOMPLETE_READING)
        val head = initial.text("headRefOid")
        workerGuard(head != null && shaPattern.matches(head), WorkerErrorCode.INVALID_RESPONSE)
        val rules = readBranchRules(entry, base!!, token)
        val behind = readBehindBy(entry, base, head!!, token)
        val finalOk = confirmFinalState(entry, number, head, base, token)
        val payload =
            JSONObject()
                .put("pullRequest", initial)
                .put("repository", checkRead.repositoryNode ?: JSONObject.NULL)
                .put("contexts", checkRead.contexts)
                .put("complete", checkRead.complete && finalOk)
                .put("rules", rules ?: JSONObject.NULL)
                .put("behindBy", behind ?: JSONObject.NULL)
        return parseMergeReadiness(payload.toString(), now())
            ?: throw WorkerException(WorkerErrorCode.INVALID_RESPONSE)
    }

    private fun readCheckContexts(
        entry: RepositoryConfig,
        number: Int,
        token: String,
    ): CheckContextsRead {
        val owner = entry.repository.substringBefore('/')
        val name = entry.repository.substringAfter('/')
        val contexts = JSONArray()
        var first: JSONObject? = null
        var repositoryNode: JSONObject? = null
        var cursor: String? = null
        var complete = true
        for (pageNumber in 1..PAGE_LIMIT) {
            val response = transport.graphql(graphQlBody(owner, name, number, cursor), token)
            requireOk(response)
            val parsed = parseGraphQlPage(response, first, contexts)
            if (first == null) {
                first = parsed.pull
                repositoryNode = parsed.repositorySettings
            }
            complete = complete && parsed.complete
            cursor = parsed.nextCursor
            if (cursor == null || pageNumber == PAGE_LIMIT) {
                if (cursor != null) complete = false
                break
            }
        }
        return CheckContextsRead(
            first = first ?: throw WorkerException(WorkerErrorCode.INCOMPLETE_READING),
            repositoryNode = repositoryNode,
            contexts = contexts,
            complete = complete,
        )
    }

    private fun readBranchRules(
        entry: RepositoryConfig,
        base: String,
        token: String,
    ): JSONArray? {
        val rules = JSONArray()
        var completed = false
        var page = 1
        var keepReading = true
        while (page <= PAGE_LIMIT && keepReading) {
            val path = "/repos/${entry.repository}/rules/branches/${encodeSegment(base)}?per_page=$PER_PAGE&page=$page"
            val response = transport.get(path, token)
            failIfHardHttpError(response)
            val items = if (response.status == HTTP_OK) parseJsonArray(response.body) else null
            val pageOk = items != null && appendJsonObjects(items, rules)
            completed = pageOk && items!!.length() < PER_PAGE
            keepReading = pageOk && !completed
            page++
        }
        return rules.takeIf { completed }
    }

    private fun readBehindBy(
        entry: RepositoryConfig,
        base: String,
        head: String,
        token: String,
    ): Int? {
        val path = "/repos/${entry.repository}/compare/${encodeSegment(base)}...$head?per_page=1"
        val response = transport.get(path, token)
        failIfHardHttpError(response)
        if (response.status != HTTP_OK) return null
        return parseJsonObject(response.body).opt("behind_by") as? Int
    }

    private fun confirmFinalState(
        entry: RepositoryConfig,
        number: Int,
        expectedHead: String,
        expectedBase: String,
        token: String,
    ): Boolean {
        val owner = entry.repository.substringBefore('/')
        val name = entry.repository.substringAfter('/')
        val finalCheck = transport.graphql(graphQlBody(owner, name, number, null), token)
        requireOk(finalCheck)
        val finalRoot = parseJsonObject(finalCheck.body)
        val errorTypes = checkGraphQlErrors(finalRoot, finalCheck.retryAtMillis)
        val finalNode =
            finalRoot
                .optJSONObject("data")
                ?.optJSONObject("repository")
                ?.optJSONObject("pullRequest")
        return errorTypes.isEmpty() &&
            finalNode != null &&
            finalNode.text("state") == "OPEN" &&
            finalNode.text("headRefOid") == expectedHead &&
            finalNode.text("baseRefName") == expectedBase
    }
}

private data class CheckContextsRead(
    val first: JSONObject,
    val repositoryNode: JSONObject?,
    val contexts: JSONArray,
    val complete: Boolean,
)

private data class ParsedGraphQlPage(
    val pull: JSONObject,
    val repositorySettings: JSONObject,
    val complete: Boolean,
    val nextCursor: String?,
)

private fun collectCandidates(
    entry: RepositoryConfig,
    defaultBranch: String?,
    pulls: List<JSONObject>,
    listHeadShas: MutableMap<String, String>,
): List<QueueCandidate> =
    pulls.mapNotNull { pull ->
        val number = pull.optInt("number")
        val base = pull.optJSONObject("base")?.text("ref")
        if (number <= 0 || base == null) return@mapNotNull null
        val headObj = pull.optJSONObject("head")
        val headRef = headObj?.text("ref")
        val headRepo = headObj?.optJSONObject("repo")?.text("full_name")
        val isFork = headRepo == null || !headRepo.equals(entry.repository, ignoreCase = true)
        val stackBranch = headRef?.takeUnless { isFork || it == defaultBranch }
        val createdAt = runCatching { Instant.parse(pull.optString("created_at")) }.getOrNull()
        QueueCandidate(entry.repository, number, createdAt, base, stackBranch).also { candidate ->
            headObj?.text("sha")?.let { listHeadShas[candidate.id] = it }
        }
    }

private fun toStoredRow(
    baseBranch: String,
    order: Int,
    resolved: QueueEntry,
    listHeadShas: Map<String, String>,
    captured: Map<String, MergeReadinessSnapshot>,
): StoredRow {
    val candidate = resolved.slot.candidate
    val snapshot = captured[candidate.id]
    val commit = snapshot?.headSha ?: listHeadShas.getValue(candidate.id)
    val reason =
        when {
            resolved.slot.inCycle -> CYCLE_REASON_CODE
            resolved.slot.waitsFor != null -> WAITS_FOR_PR_REASON_CODE
            snapshot?.automation != null -> AUTOMATION_REASON_CODE
            else -> snapshot?.verdict?.problems?.firstNotNullOfOrNull { it.reason?.code } ?: READY_REASON_CODE
        }
    return StoredRow(
        repository = candidate.repository,
        baseBranch = baseBranch,
        queueOrder = order,
        number = candidate.number,
        commit = commit,
        position = resolved.position.name,
        reason = reason,
        action = action(resolved.position, reason),
    )
}

private fun parseGraphQlPage(
    response: HttpResult,
    first: JSONObject?,
    contexts: JSONArray,
): ParsedGraphQlPage {
    val root = parseJsonObject(response.body)
    val errorTypes = checkGraphQlErrors(root, response.retryAtMillis)
    val repo = root.optJSONObject("data")?.optJSONObject("repository")
    val pull =
        repo?.optJSONObject("pullRequest")
            ?: throw graphQlMissingPullException(errorTypes, response.retryAtMillis)
    val head = pull.text("headRefOid")
    val sameCommit = head == pull.lastCommit()?.text("oid") && (first == null || first.text("headRefOid") == head)
    val page = pull.checkContexts()
    val nodesOk = appendContextNodes(page?.optJSONArray("nodes"), contexts)
    val pageInfo = page?.optJSONObject("pageInfo")
    val hasNextPage = pageInfo?.optBoolean("hasNextPage") == true
    val endCursor = pageInfo?.text("endCursor").takeIf { hasNextPage }
    val cursorValid = !hasNextPage || endCursor != null
    val settings = JSONObject(repo.toString()).also { it.remove("pullRequest") }
    return ParsedGraphQlPage(
        pull = pull,
        repositorySettings = settings,
        complete = errorTypes.isEmpty() && sameCommit && nodesOk && cursorValid,
        nextCursor = endCursor,
    )
}

private fun appendContextNodes(
    nodes: JSONArray?,
    target: JSONArray,
): Boolean {
    if (nodes == null) return true
    var allPresent = true
    for (index in 0 until nodes.length()) {
        val node = nodes.optJSONObject(index)
        if (node == null) {
            allPresent = false
        } else {
            target.put(node)
        }
    }
    return allPresent
}

private fun appendJsonObjects(
    source: JSONArray,
    target: JSONArray,
): Boolean {
    for (index in 0 until source.length()) {
        val item = source.optJSONObject(index) ?: return false
        target.put(item)
    }
    return true
}

private fun graphQlBody(
    owner: String,
    name: String,
    number: Int,
    cursor: String?,
): String =
    JSONObject()
        .put("query", MERGE_READINESS_QUERY)
        .put(
            "variables",
            JSONObject()
                .put("owner", owner)
                .put("name", name)
                .put("number", number)
                .put("after", cursor ?: JSONObject.NULL),
        ).toString()

private fun checkGraphQlErrors(
    root: JSONObject,
    retryAtMillis: Long?,
): List<String> {
    val errorTypes = root.optJSONArray("errors").objects().map { it.optString("type") }
    if ("RATE_LIMITED" in errorTypes) {
        throw WorkerException(WorkerErrorCode.RATE_LIMITED, retryAtMillis = retryAtMillis)
    }
    if ("FORBIDDEN" in errorTypes) {
        throw WorkerException(WorkerErrorCode.FORBIDDEN)
    }
    return errorTypes
}

private fun graphQlMissingPullException(
    errorTypes: List<String>,
    retryAtMillis: Long?,
): WorkerException =
    when {
        "RATE_LIMITED" in errorTypes -> WorkerException(WorkerErrorCode.RATE_LIMITED, retryAtMillis = retryAtMillis)
        "FORBIDDEN" in errorTypes -> WorkerException(WorkerErrorCode.FORBIDDEN)
        else -> WorkerException(WorkerErrorCode.INCOMPLETE_READING)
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
