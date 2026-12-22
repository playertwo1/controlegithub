package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Resumo de PRs abertos de um repositório: total, prontos para merge (verdes) e os que precisam de revisão. */
internal data class RepositoryPullSummary(
    val open: Int,
    val green: Int,
) {
    val needsReview: Int get() = (open - green).coerceAtLeast(0)

    fun compactLabel(): String = "PR $open · ✓$green · !$needsReview"

    fun fullLabel(): String = "$open PRs abertos · $green verdes para merge · $needsReview para revisar"

    fun accessibilityLabel(): String = "$open pull requests abertos, $green verdes, $needsReview a revisar"
}

internal const val PULL_SUMMARY_BATCH_SIZE = 20
internal const val PULL_SUMMARY_BATCH_CONCURRENCY = 4
private const val PULL_SUMMARY_NODES_PER_REPOSITORY = 50
private val summaryRepositoryPattern = Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+")
private val blockingReviewDecisions = setOf("CHANGES_REQUESTED", "REVIEW_REQUIRED")

internal fun GitHubRepository.shouldFetchPullSummary(): Boolean = !archived && !confirmedEmpty && openIssues != 0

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

internal fun buildRepositoryPullSummaryBody(repositories: List<String>): String {
    val query = buildRepositoryPullSummaryQuery(repositories)
    return JSONObject().put("query", query).toString()
}

private fun JSONObject.ciRollupState(): String? =
    optJSONObject("commits")
        ?.optJSONArray("nodes")
        ?.optJSONObject(0)
        ?.optJSONObject("commit")
        ?.optJSONObject("statusCheckRollup")
        ?.optString("state")
        ?.takeIf(String::isNotBlank)

/** Um PR é "verde" quando não é rascunho, não tem conflito, a CI passou e nada bloqueia a revisão. */
internal fun isPullRequestGreen(node: JSONObject): Boolean {
    val blocked =
        node.optBoolean("isDraft", false) ||
            node.optString("mergeable") == "CONFLICTING" ||
            node.optString("reviewDecision") in blockingReviewDecisions
    val rollup = node.ciRollupState()
    return !blocked && (rollup == null || rollup == "SUCCESS")
}

internal fun parseRepositoryPullSummaries(
    json: String,
    repositories: List<String>,
): Map<String, RepositoryPullSummary> {
    val data = JSONObject(json).optJSONObject("data") ?: return emptyMap()
    val valid = repositories.filter { summaryRepositoryPattern.matches(it) }
    val result = LinkedHashMap<String, RepositoryPullSummary>()
    valid.forEachIndexed { index, fullName ->
        val pulls = data.optJSONObject("r$index")?.optJSONObject("pullRequests") ?: return@forEachIndexed
        val nodes = pulls.optJSONArray("nodes") ?: JSONArray()
        val green = (0 until nodes.length()).count { i -> nodes.optJSONObject(i)?.let(::isPullRequestGreen) == true }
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
    onCallCreated: (GitHubHttpCall) -> Unit = {},
): Map<String, RepositoryPullSummary>? =
    if (repositories.isEmpty()) {
        emptyMap()
    } else {
        try {
            val call = client.post("/graphql", accessToken, buildRepositoryPullSummaryBody(repositories))
            onCallCreated(call)
            val result = call.execute()
            (result as? GitHubHttpResult.Success)?.let { parseRepositoryPullSummaries(it.body, repositories) }
        } catch (_: Exception) {
            null
        }
    }

internal suspend fun loadRepositoryPullSummaries(
    repositories: List<GitHubRepository>,
    existingSummaries: Map<String, RepositoryPullSummary> = emptyMap(),
    batchSize: Int = PULL_SUMMARY_BATCH_SIZE,
    isCancelled: () -> Boolean = { false },
    fetchBatch: suspend (List<String>) -> Map<String, RepositoryPullSummary>?,
): Map<String, RepositoryPullSummary> {
    require(batchSize > 0)
    val missing =
        repositories
            .asSequence()
            .filter { it.fullName.lowercase(Locale.ROOT) !in existingSummaries }
            .distinctBy { it.fullName.lowercase(Locale.ROOT) }
            .toList()
    if (missing.isEmpty()) return existingSummaries

    val updated = LinkedHashMap<String, RepositoryPullSummary>(existingSummaries)
    val candidates = mutableListOf<String>()
    for (repository in missing) {
        if (repository.shouldFetchPullSummary()) {
            candidates.add(repository.fullName)
        } else {
            updated[repository.fullName.lowercase(Locale.ROOT)] = RepositoryPullSummary(open = 0, green = 0)
        }
    }
    if (candidates.isNotEmpty() && !isCancelled()) {
        val semaphore = Semaphore(permits = PULL_SUMMARY_BATCH_CONCURRENCY)
        val batchResults =
            coroutineScope {
                candidates
                    .chunked(batchSize)
                    .map { batch ->
                        async {
                            fetchPullSummaryBatch(batch, semaphore, isCancelled, fetchBatch)
                        }
                    }.awaitAll()
            }
        for (batchResult in batchResults) {
            if (batchResult != null) updated.putAll(batchResult)
        }
    }
    return updated
}

private suspend fun fetchPullSummaryBatch(
    batch: List<String>,
    semaphore: Semaphore,
    isCancelled: () -> Boolean,
    fetchBatch: suspend (List<String>) -> Map<String, RepositoryPullSummary>?,
): Map<String, RepositoryPullSummary>? {
    if (isCancelled()) return null
    return semaphore.withPermit {
        if (isCancelled()) {
            null
        } else {
            try {
                fetchBatch(batch)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
}
