@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant

private const val PAGE_SIZE = 100
private val commitPattern = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

const val MERGE_READINESS_QUERY =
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
enum class GitHubMergeAutomation(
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

data class MergeReadinessSnapshot(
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

fun JSONObject.text(key: String): String? = (opt(key) as? String)?.takeIf(String::isNotBlank)

fun JSONArray?.objects(): List<JSONObject> {
    val array = this ?: return emptyList()
    return (0 until array.length()).mapNotNull(array::optJSONObject)
}

fun encodeSegment(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

fun JSONObject.lastCommit(): JSONObject? =
    optJSONObject("commits")
        ?.optJSONArray("nodes")
        .objects()
        .firstOrNull()
        ?.optJSONObject("commit")

fun JSONObject.checkContexts(): JSONObject? {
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
fun parseMergeReadiness(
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
