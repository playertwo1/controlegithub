@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant

private const val PAGE_SIZE = 100
private const val MAX_PAGES = 10
private const val CALCULATING_RETRIES = 2
private val repositoryPattern = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
private val commitPattern = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

private const val MERGE_READINESS_QUERY =
    "query(\$owner:String!,\$name:String!,\$number:Int!,\$after:String){repository(owner:\$owner,name:\$name){" +
        "mergeCommitAllowed squashMergeAllowed rebaseMergeAllowed viewerDefaultMergeMethod " +
        "pullRequest(number:\$number){state isDraft mergeable mergeStateStatus reviewDecision headRefOid baseRefName " +
        "isMergeQueueEnabled autoMergeRequest{enabledAt} " +
        "baseRef{refUpdateRule{requiredStatusCheckContexts}} " +
        "commits(last:1){nodes{commit{oid statusCheckRollup{contexts(first:$PAGE_SIZE,after:\$after){" +
        "pageInfo{hasNextPage endCursor} nodes{__typename " +
        "... on CheckRun{name status conclusion isRequired(pullRequestNumber:\$number) checkSuite{app{databaseId}}} " +
        "... on StatusContext{context state isRequired(pullRequestNumber:\$number)}}}}}}}}}}"

/** O próprio GitHub vai integrar este PR: o app não compete com ele. */
internal enum class GitHubMergeAutomation(
    val message: String,
) {
    MERGE_QUEUE("Esta base usa a fila de merge do GitHub. A integração é feita por ela."),
    AUTO_MERGE("O auto-merge do GitHub está ligado neste PR. O app não integra junto."),
}

private fun mergeAutomation(pullRequest: JSONObject): GitHubMergeAutomation? =
    when {
        pullRequest.optBoolean("isMergeQueueEnabled") -> GitHubMergeAutomation.MERGE_QUEUE
        pullRequest.optJSONObject("autoMergeRequest") != null -> GitHubMergeAutomation.AUTO_MERGE
        else -> null
    }

private fun mergeMethods(repository: JSONObject?): List<PullRequestMergeMethod> {
    val allowed =
        listOf(
            PullRequestMergeMethod.MERGE to "mergeCommitAllowed",
            PullRequestMergeMethod.SQUASH to "squashMergeAllowed",
            PullRequestMergeMethod.REBASE to "rebaseMergeAllowed",
        ).filter { (_, field) -> repository?.optBoolean(field) == true }.map { it.first }
    return allowed.sortedByDescending { it.name == repository?.text("viewerDefaultMergeMethod") }
}

internal data class MergeReadinessSnapshot(
    val headSha: String,
    val baseBranch: String,
    val reading: MergeReading,
    val fetchedAt: Instant,
    val fromCache: Boolean = false,
    val automation: GitHubMergeAutomation? = null,
    /** Métodos que o repositório aceita, com o preferido primeiro. Vazio quando não foi possível ler. */
    val methods: List<PullRequestMergeMethod> = emptyList(),
) {
    val verdict: MergeVerdict = evaluateMergeReadiness(reading)
}

internal sealed interface MergeReadinessResult {
    data class Loaded(
        val snapshot: MergeReadinessSnapshot,
    ) : MergeReadinessResult

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : MergeReadinessResult
}

private fun JSONObject.text(key: String): String? = (opt(key) as? String)?.takeIf(String::isNotBlank)

private fun JSONArray?.objects(): List<JSONObject> {
    val array = this ?: return emptyList()
    return (0 until array.length()).mapNotNull(array::optJSONObject)
}

private fun encodeSegment(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

private fun JSONObject.lastCommit(): JSONObject? =
    optJSONObject("commits")
        ?.optJSONArray("nodes")
        .objects()
        .firstOrNull()
        ?.optJSONObject("commit")

private fun JSONObject.checkContexts(): JSONObject? {
    val rollup = lastCommit()?.optJSONObject("statusCheckRollup")
    return rollup?.optJSONObject("contexts")
}

private fun checkRunState(node: JSONObject): MergeCheckState =
    when {
        node.text("status") != "COMPLETED" -> MergeCheckState.PENDING
        node.text("conclusion") in setOf("SUCCESS", "NEUTRAL") -> MergeCheckState.PASSED
        node.text("conclusion") == "SKIPPED" -> MergeCheckState.SKIPPED
        else -> MergeCheckState.FAILED
    }

private fun statusContextState(node: JSONObject): MergeCheckState =
    when (node.text("state")) {
        "SUCCESS" -> MergeCheckState.PASSED
        "PENDING", "EXPECTED" -> MergeCheckState.PENDING
        else -> MergeCheckState.FAILED
    }

private fun JSONObject.checkName(): String? = text("name") ?: text("context")

private fun requiredByRules(rules: JSONArray): List<RequiredMergeCheck> =
    rules
        .objects()
        .filter { it.text("type") == "required_status_checks" }
        .flatMap { it.optJSONObject("parameters")?.optJSONArray("required_status_checks").objects() }
        .mapNotNull { check ->
            val appId = (check.opt("integration_id") as? Number)?.toLong()
            check.text("context")?.let { RequiredMergeCheck(it, appId) }
        }

private fun requiredByClassicProtection(pullRequest: JSONObject): List<RequiredMergeCheck> {
    val rule = pullRequest.optJSONObject("baseRef")?.optJSONObject("refUpdateRule")
    val names = rule?.optJSONArray("requiredStatusCheckContexts")
    return (0 until (names?.length() ?: 0)).mapNotNull { names?.opt(it) as? String }.map(::RequiredMergeCheck)
}

/** Junta as três fontes: rulesets, proteção clássica e o que o GitHub marca como exigido neste PR. */
private fun requiredChecks(
    pullRequest: JSONObject,
    contexts: List<JSONObject>,
    rules: JSONArray,
): List<RequiredMergeCheck> {
    val fromRules = requiredByRules(rules)
    val marked = contexts.filter { it.optBoolean("isRequired") }.mapNotNull { it.checkName() }.map(::RequiredMergeCheck)
    val named = fromRules.map(RequiredMergeCheck::name).toSet()
    return (fromRules + (requiredByClassicProtection(pullRequest) + marked).filter { it.name !in named }).distinct()
}

@Suppress("ReturnCount")
private fun mergeCheck(
    node: JSONObject,
    required: List<RequiredMergeCheck>,
): MergeCheck? {
    val name = node.checkName() ?: return null
    if (node.text("__typename") == "CheckRun") {
        val appId = (node.optJSONObject("checkSuite")?.optJSONObject("app")?.opt("databaseId") as? Number)?.toLong()
        return MergeCheck(name, checkRunState(node), appId)
    }
    // O status de commit não informa o emissor: vale a confirmação do GitHub de que ele é o exigido.
    val appId = required.firstOrNull { it.name == name }?.appId.takeIf { node.optBoolean("isRequired") }
    return MergeCheck(name, statusContextState(node), appId)
}

private fun reviewState(pullRequest: JSONObject): MergeReviewState? =
    when {
        !pullRequest.has("reviewDecision") -> {
            null
        }

        pullRequest.isNull("reviewDecision") -> {
            MergeReviewState.NOT_REQUIRED
        }

        else -> {
            when (pullRequest.text("reviewDecision")) {
                "APPROVED" -> MergeReviewState.APPROVED
                "REVIEW_REQUIRED" -> MergeReviewState.REQUIRED
                "CHANGES_REQUESTED" -> MergeReviewState.CHANGES_REQUESTED
                else -> null
            }
        }
    }

/** Interpreta a leitura gravada. Null quando falta a identidade do PR; qualquer outra falta vira "desconhecido". */
@Suppress("ReturnCount")
internal fun parseMergeReadiness(
    payload: String,
    fetchedAt: Instant,
    fromCache: Boolean = false,
): MergeReadinessSnapshot? {
    val root = JSONObject(payload)
    val pullRequest = root.optJSONObject("pullRequest") ?: return null
    val headSha = pullRequest.text("headRefOid")?.takeIf(commitPattern::matches) ?: return null
    val baseBranch = pullRequest.text("baseRefName") ?: return null
    val contexts = root.optJSONArray("contexts")?.takeIf { root.optBoolean("complete") }?.objects()
    val rules = root.optJSONArray("rules")
    val required = if (contexts != null && rules != null) requiredChecks(pullRequest, contexts, rules) else null
    val checks = contexts?.map { mergeCheck(it, required.orEmpty()) }
    return MergeReadinessSnapshot(
        headSha = headSha,
        baseBranch = baseBranch,
        reading =
            MergeReading(
                isOpen = pullRequest.text("state") == "OPEN",
                isDraft = pullRequest.optBoolean("isDraft"),
                conflict =
                    when (pullRequest.text("mergeable")) {
                        "MERGEABLE" -> MergeConflictState.NONE
                        "CONFLICTING" -> MergeConflictState.CONFLICTING
                        else -> MergeConflictState.UNKNOWN
                    },
                gitHubState =
                    GitHubMergeState.entries.firstOrNull { it.name == pullRequest.text("mergeStateStatus") }
                        ?: GitHubMergeState.UNKNOWN,
                review = reviewState(pullRequest).takeIf { root.optBoolean("complete") },
                checks = checks?.filterNotNull()?.takeIf { it.size == checks.size },
                requiredChecks = required,
                behindBy = (root.opt("behindBy") as? Number)?.toInt()?.takeIf { it >= 0 },
            ),
        fetchedAt = fetchedAt,
        fromCache = fromCache,
        automation = mergeAutomation(pullRequest),
        methods = mergeMethods(root.optJSONObject("repository")),
    )
}

/** Lê um PR ao abrir a folha ou o detalhe: dados do PR, regras da base e quantos commits faltam. */
internal class MergeReadinessLoader(
    private val client: GitHubHttpClient,
    private val cacheStore: GitHubCacheStore? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val calculatingDelayMillis: Long = 1_500,
) {
    private fun cacheKey(
        repository: String,
        number: Int,
    ) = "graphql:merge-readiness:$repository#$number"

    suspend fun cached(
        login: String,
        repository: String,
        number: Int,
    ): MergeReadinessSnapshot? =
        withContext(Dispatchers.IO) {
            val entry = cacheStore?.get(login, cacheKey(repository, number)) ?: return@withContext null
            try {
                parseMergeReadiness(entry.payload, Instant.ofEpochMilli(entry.createdAtMillis), fromCache = true)
            } catch (_: JSONException) {
                null
            }
        }

    suspend fun load(
        login: String,
        accessToken: String,
        repository: String,
        number: Int,
    ): MergeReadinessResult =
        withContext(Dispatchers.IO) {
            try {
                var result = read(login, accessToken, repository, number)
                // O GitHub só calcula o conflito quando alguém pergunta: a primeira resposta costuma vir desconhecida.
                repeat(CALCULATING_RETRIES) {
                    if (!result.isCalculating()) return@repeat
                    delay(calculatingDelayMillis)
                    result = read(login, accessToken, repository, number)
                }
                result
            } catch (_: JSONException) {
                MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
            } catch (stopped: StoppedReadingException) {
                stopped.failure
            }
        }

    private class StoppedReadingException(
        val failure: MergeReadinessResult.Failed,
    ) : Exception()

    private fun MergeReadinessResult.isCalculating() =
        this is MergeReadinessResult.Loaded &&
            snapshot.verdict.problems.any { it.reason == MergeReason.CONFLICT_UNKNOWN }

    /** Leitura complementar: falhar só deixa o dado desconhecido, menos sem sessão ou sem cota. */
    private suspend fun readOptional(
        accessToken: String,
        path: String,
    ): String? =
        when (val response = client.get(path, accessToken).await()) {
            is GitHubHttpResult.Success -> {
                response.body
            }

            is GitHubHttpResult.Failure -> {
                if (response.error in setOf(GitHubHttpError.UNAUTHORIZED, GitHubHttpError.RATE_LIMITED)) {
                    val failure = MergeReadinessResult.Failed(response.error, response.retryAtEpochMillis)
                    throw StoppedReadingException(failure)
                }
                null
            }
        }

    @Suppress("ReturnCount")
    private suspend fun read(
        login: String,
        accessToken: String,
        repository: String,
        number: Int,
    ): MergeReadinessResult {
        if (!repositoryPattern.matches(repository) || number <= 0) {
            return MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
        }
        val payload =
            when (val pages = readPullRequest(accessToken, repository, number)) {
                is PullRequestPages.Failed -> return pages.failure
                is PullRequestPages.Read -> pages.payload
            }
        val pullRequest = payload.getJSONObject("pullRequest")
        val base = pullRequest.text("baseRefName")
        val head = pullRequest.text("headRefOid")?.takeIf(commitPattern::matches)
        if (base == null || head == null) return MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
        payload.put("rules", readRules(accessToken, repository, base) ?: JSONObject.NULL)
        payload.put("behindBy", readBehindBy(accessToken, repository, base, head) ?: JSONObject.NULL)

        val fetchedAt = nowMillis()
        val snapshot =
            parseMergeReadiness(payload.toString(), Instant.ofEpochMilli(fetchedAt))
                ?: return MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
        cacheStore?.put(login, cacheKey(repository, number), payload.toString())
        return MergeReadinessResult.Loaded(snapshot)
    }

    private sealed interface PullRequestPages {
        data class Read(
            val payload: JSONObject,
        ) : PullRequestPages

        data class Failed(
            val failure: MergeReadinessResult.Failed,
        ) : PullRequestPages
    }

    @Suppress("ReturnCount")
    private suspend fun readPullRequest(
        accessToken: String,
        repository: String,
        number: Int,
    ): PullRequestPages {
        val contexts = JSONArray()
        var first: JSONObject? = null
        var settings: JSONObject? = null
        var complete = true
        var cursor: String? = null
        var pages = 0
        do {
            val variables =
                JSONObject()
                    .put("owner", repository.substringBefore('/'))
                    .put("name", repository.substringAfter('/'))
                    .put("number", number)
                    .put("after", cursor ?: JSONObject.NULL)
            val body = JSONObject().put("query", MERGE_READINESS_QUERY).put("variables", variables).toString()
            val root =
                when (val response = client.post("/graphql", accessToken, body).await()) {
                    is GitHubHttpResult.Failure -> {
                        val failure = MergeReadinessResult.Failed(response.error, response.retryAtEpochMillis)
                        return PullRequestPages.Failed(failure)
                    }

                    is GitHubHttpResult.Success -> {
                        JSONObject(response.body)
                    }
                }
            val errors = root.optJSONArray("errors").objects()
            val repositoryNode = root.optJSONObject("data")?.optJSONObject("repository")
            val node = repositoryNode?.optJSONObject("pullRequest")
            if (node == null) return PullRequestPages.Failed(MergeReadinessResult.Failed(graphQlFailure(errors)))
            val page = node.checkContexts()
            val head = node.text("headRefOid")
            // Um push no meio da leitura mistura checks de commits diferentes.
            val firstHead = (first ?: node).text("headRefOid")
            val sameCommit = head == node.lastCommit()?.text("oid") && head == firstHead
            complete = complete && errors.isEmpty() && sameCommit
            if (first == null) {
                first = node
                repositoryNode.remove("pullRequest")
                settings = repositoryNode
            }
            page?.optJSONArray("nodes").objects().forEach(contexts::put)
            cursor = page?.optJSONObject("pageInfo")?.takeIf { it.optBoolean("hasNextPage") }?.text("endCursor")
            pages++
        } while (cursor != null && pages < MAX_PAGES)
        return PullRequestPages.Read(
            JSONObject()
                .put("pullRequest", first)
                .put("repository", settings)
                .put("contexts", contexts)
                .put("complete", complete && cursor == null),
        )
    }

    private fun graphQlFailure(errors: List<JSONObject>): GitHubHttpError {
        val types = errors.map { it.optString("type") }
        return when {
            "RATE_LIMITED" in types -> GitHubHttpError.RATE_LIMITED
            "NOT_FOUND" in types -> GitHubHttpError.NOT_FOUND
            "FORBIDDEN" in types -> GitHubHttpError.FORBIDDEN
            else -> GitHubHttpError.UNEXPECTED
        }
    }

    /** Regras ativas da base; null quando qualquer página falha, porque uma lista parcial esconderia exigências. */
    @Suppress("ReturnCount")
    private suspend fun readRules(
        accessToken: String,
        repository: String,
        base: String,
    ): JSONArray? {
        val rules = JSONArray()
        for (page in 1..MAX_PAGES) {
            val path = "/repos/$repository/rules/branches/${encodeSegment(base)}?per_page=$PAGE_SIZE&page=$page"
            val items = JSONArray(readOptional(accessToken, path) ?: return null)
            for (index in 0 until items.length()) rules.put(items.getJSONObject(index))
            if (items.length() < PAGE_SIZE) return rules
        }
        return null
    }

    private suspend fun readBehindBy(
        accessToken: String,
        repository: String,
        base: String,
        head: String,
    ): Int? {
        val path = "/repos/$repository/compare/${encodeSegment(base)}...$head?per_page=1"
        val comparison = readOptional(accessToken, path) ?: return null
        return (JSONObject(comparison).opt("behind_by") as? Number)?.toInt()
    }
}
