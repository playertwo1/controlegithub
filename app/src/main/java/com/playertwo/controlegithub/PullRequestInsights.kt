package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.util.Locale

/** Resumo de PRs abertos de um repositório: total, prontos para merge (verdes) e os que precisam de revisão. */
internal data class RepositoryPullSummary(
    val open: Int,
    val green: Int,
) {
    val needsReview: Int get() = (open - green).coerceAtLeast(0)
}

internal const val PULL_SUMMARY_BATCH_SIZE = 20
private const val PULL_SUMMARY_NODES_PER_REPOSITORY = 50
private val summaryRepositoryPattern = Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+")

internal fun buildRepositoryPullSummaryQuery(repositories: List<String>): String {
    val valid = repositories.filter { summaryRepositoryPattern.matches(it) }
    return buildString {
        append("query{")
        valid.forEachIndexed { index, fullName ->
            val owner = fullName.substringBefore('/')
            val name = fullName.substringAfter('/')
            append("r$index:repository(owner:\"$owner\",name:\"$name\"){nameWithOwner ")
            append("pullRequests(states:OPEN,first:$PULL_SUMMARY_NODES_PER_REPOSITORY){totalCount nodes{")
            append("isDraft mergeable reviewDecision ")
            append("commits(last:1){nodes{commit{statusCheckRollup{state}}}}")
            append("}}}")
        }
        append("}")
    }
}

internal fun buildRepositoryPullSummaryBody(repositories: List<String>): String =
    JSONObject().put("query", buildRepositoryPullSummaryQuery(repositories)).toString()

/** Um PR é "verde" quando não é rascunho, não tem conflito, a CI não falhou/está pendente e nada bloqueia a revisão. */
internal fun isPullRequestGreen(node: JSONObject): Boolean {
    if (node.optBoolean("isDraft", false)) return false
    if (node.optString("mergeable") == "CONFLICTING") return false
    val decision = node.optString("reviewDecision")
    if (decision == "CHANGES_REQUESTED" || decision == "REVIEW_REQUIRED") return false
    val rollup =
        node
            .optJSONObject("commits")
            ?.optJSONArray("nodes")
            ?.optJSONObject(0)
            ?.optJSONObject("commit")
            ?.optJSONObject("statusCheckRollup")
            ?.optString("state")
            ?.takeIf(String::isNotBlank)
    return rollup == null || rollup == "SUCCESS"
}

internal fun parseRepositoryPullSummaries(
    json: String,
    repositories: List<String>,
): Map<String, RepositoryPullSummary> {
    val data = JSONObject(json).optJSONObject("data") ?: return emptyMap()
    val valid = repositories.filter { summaryRepositoryPattern.matches(it) }
    val result = LinkedHashMap<String, RepositoryPullSummary>()
    valid.forEachIndexed { index, fullName ->
        val repository = data.optJSONObject("r$index") ?: return@forEachIndexed
        val pulls = repository.optJSONObject("pullRequests") ?: return@forEachIndexed
        val nodes = pulls.optJSONArray("nodes") ?: JSONArray()
        var green = 0
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            if (isPullRequestGreen(node)) green++
        }
        val total = pulls.optInt("totalCount", nodes.length()).coerceAtLeast(0)
        result[fullName.lowercase(Locale.ROOT)] = RepositoryPullSummary(open = total, green = green.coerceAtMost(total))
    }
    return result
}

/** Busca o resumo de PRs em uma única chamada GraphQL. Retorna null em qualquer falha (informação opcional). */
internal fun fetchRepositoryPullSummaries(
    client: GitHubHttpClient,
    accessToken: String,
    repositories: List<String>,
): Map<String, RepositoryPullSummary>? {
    if (repositories.isEmpty()) return emptyMap()
    return try {
        val result = client.post("/graphql", accessToken, buildRepositoryPullSummaryBody(repositories)).execute()
        (result as? GitHubHttpResult.Success)?.let { parseRepositoryPullSummaries(it.body, repositories) }
    } catch (_: Exception) {
        null
    }
}

internal fun RepositoryPullSummary.compactLabel(): String = "PR $open · ✓$green · !$needsReview"

internal fun RepositoryPullSummary.fullLabel(): String = "$open PRs abertos · $green verdes para merge · $needsReview para revisar"

internal fun RepositoryPullSummary.accessibilityLabel(): String = "$open pull requests abertos, $green verdes para merge, $needsReview precisam ser vistos"

/** Idade legível ("há 3 dias") de uma data até [now]; null quando a data é desconhecida. */
internal fun formatPullRequestAge(
    createdAt: Instant?,
    now: Instant = Instant.now(),
): String? {
    createdAt ?: return null
    val minutes = Duration.between(createdAt, now).toMinutes().coerceAtLeast(0)
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "agora há pouco"
        minutes < 60 -> "há $minutes min"
        hours < 24 -> "há $hours h"
        days < 30 -> if (days == 1L) "há 1 dia" else "há $days dias"
        days < 365 -> (days / 30).let { if (it == 1L) "há 1 mês" else "há $it meses" }
        else -> (days / 365).let { if (it == 1L) "há 1 ano" else "há $it anos" }
    }
}

internal enum class PullRequestCiVerdict(
    val label: String,
) {
    GREEN("Tudo verde: verificações aprovadas"),
    FAILING("Há verificações com falha"),
    PENDING("Verificações em andamento"),
    NONE("Sem verificações de CI"),
}

internal fun resolvePullRequestCiVerdict(
    checks: List<GitHubPullRequestCheck>,
    combinedStatus: String?,
): PullRequestCiVerdict {
    val failed = setOf("failure", "timed_out", "cancelled", "action_required", "startup_failure")
    if (checks.any { it.status == "completed" && it.conclusion in failed } || combinedStatus == "failure" || combinedStatus == "error") {
        return PullRequestCiVerdict.FAILING
    }
    if (checks.any { it.status != "completed" } || combinedStatus == "pending") return PullRequestCiVerdict.PENDING
    if (checks.isEmpty() && combinedStatus == null) return PullRequestCiVerdict.NONE
    if (checks.isEmpty() && combinedStatus != "success") return PullRequestCiVerdict.NONE
    return PullRequestCiVerdict.GREEN
}

internal fun githubPullRequestBrowserUrl(
    repository: String,
    number: Int,
): String? = githubRepositoryBrowserUrl(repository)?.takeIf { number > 0 }?.let { "$it/pull/$number" }
