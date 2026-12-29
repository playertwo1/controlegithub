@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant
import java.time.format.DateTimeParseException

internal const val PULL_DASHBOARD_CACHE_KEY = "graphql:pull-request-dashboard"
private const val PULL_DASHBOARD_PAGE_SIZE = 50

// A busca do GitHub entrega no máximo 1.000 itens.
private const val PULL_DASHBOARD_MAX_PAGES = 20
private const val RATE_LIMITED_TYPE = "RATE_LIMITED"
private val passedCheckStates = setOf("SUCCESS", "NEUTRAL", "SKIPPED")
private val dashboardLoginPattern = Regex("[A-Za-z0-9_-]+")
private val retryableDashboardErrors = setOf(GitHubHttpError.SERVER, GitHubHttpError.TIMEOUT)

private const val PULL_DASHBOARD_QUERY =
    "query(\$q:String!,\$after:String){search(query:\$q,type:ISSUE,first:$PULL_DASHBOARD_PAGE_SIZE,after:\$after){" +
        "issueCount pageInfo{hasNextPage endCursor} nodes{... on PullRequest{" +
        "number title isDraft mergeable mergeStateStatus reviewDecision " +
        "createdAt updatedAt additions deletions changedFiles " +
        "baseRefName headRefName isCrossRepository " +
        "author{login} repository{nameWithOwner defaultBranchRef{name}} " +
        "commits(last:1){nodes{commit{statusCheckRollup{state contexts(first:1){totalCount " +
        "checkRunCountsByState{state count} statusContextCountsByState{state count}}}}}}}}}}"

internal sealed interface PullDashboardLoadResult {
    data class Loaded(
        val snapshot: PullDashboardSnapshot,
    ) : PullDashboardLoadResult

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : PullDashboardLoadResult
}

internal data class PullDashboardPage(
    val nodes: JSONArray,
    val totalCount: Int,
    val nextCursor: String?,
    val errorTypes: Set<String> = emptySet(),
)

internal fun buildPullDashboardBody(
    login: String,
    after: String?,
): String {
    require(dashboardLoginPattern.matches(login))
    val variables =
        JSONObject()
            .put("q", "is:pr is:open archived:false user:$login sort:updated-desc")
            .put("after", after ?: JSONObject.NULL)
    return JSONObject().put("query", PULL_DASHBOARD_QUERY).put("variables", variables).toString()
}

private fun JSONObject.textOrNull(key: String): String? = (opt(key) as? String)?.takeIf(String::isNotBlank)

private fun JSONObject.instantOrNull(key: String): Instant? =
    try {
        textOrNull(key)?.let(Instant::parse)
    } catch (_: DateTimeParseException) {
        null
    }

private fun JSONArray?.objects(): List<JSONObject> {
    val array = this ?: return emptyList()
    return (0 until array.length()).mapNotNull(array::optJSONObject)
}

private fun parsePullDashboardChecks(node: JSONObject): PullDashboardChecks {
    val commit =
        node
            .optJSONObject("commits")
            ?.optJSONArray("nodes")
            .objects()
            .firstOrNull()
            ?.optJSONObject("commit")
    val rollup = commit?.optJSONObject("statusCheckRollup") ?: return PullDashboardChecks(state = null)
    val contexts = rollup.optJSONObject("contexts")
    val counts =
        contexts?.optJSONArray("checkRunCountsByState").objects() +
            contexts?.optJSONArray("statusContextCountsByState").objects()
    return PullDashboardChecks(
        state = rollup.textOrNull("state"),
        passed = counts.filter { it.optString("state") in passedCheckStates }.sumOf { it.optInt("count") },
        total = contexts?.optInt("totalCount") ?: 0,
    )
}

private fun parsePullDashboardItem(node: JSONObject): PullDashboardItem? {
    val number = node.optInt("number")
    val title = node.textOrNull("title")
    val repository = node.optJSONObject("repository")?.textOrNull("nameWithOwner")
    if (number <= 0 || title == null || repository == null) return null
    return PullDashboardItem(
        pullRequest =
            GitHubPullRequest(
                number = number,
                title = title,
                state = GitHubPullRequestState.OPEN,
                repository = repository,
                author = node.optJSONObject("author")?.textOrNull("login"),
                labels = emptyList(),
                updatedAt = node.instantOrNull("updatedAt"),
                createdAt = node.instantOrNull("createdAt"),
            ),
        isDraft = node.optBoolean("isDraft"),
        mergeState =
            PullDashboardMergeState.entries.firstOrNull { it.name == node.optString("mergeable") }
                ?: PullDashboardMergeState.UNKNOWN,
        gitHubState =
            GitHubMergeState.entries.firstOrNull { it.name == node.optString("mergeStateStatus") }
                ?: GitHubMergeState.UNKNOWN,
        reviewDecision = node.textOrNull("reviewDecision"),
        checks = parsePullDashboardChecks(node),
        additions = node.optInt("additions"),
        deletions = node.optInt("deletions"),
        changedFiles = node.optInt("changedFiles"),
        branches = parsePullDashboardBranches(node),
    )
}

private fun parsePullDashboardBranches(node: JSONObject): PullDashboardBranches? {
    val base = node.textOrNull("baseRefName")
    val head = node.textOrNull("headRefName")
    val isFork = node.opt("isCrossRepository") as? Boolean
    if (base == null || head == null || isFork == null) return null
    val defaultBranch = node.optJSONObject("repository")?.optJSONObject("defaultBranchRef")?.textOrNull("name")
    // Um PR da branch padrão para outra (main → release) não segura os que entram na padrão.
    return PullDashboardBranches(base, stack = head.takeUnless { isFork || it == defaultBranch })
}

internal fun parsePullDashboardItems(nodes: JSONArray): List<PullDashboardItem> =
    nodes
        .objects()
        .mapNotNull(::parsePullDashboardItem)
        .distinctBy { it.pullRequest.identity }

/** Lê uma página da busca GraphQL; null quando a resposta não traz dados. */
internal fun parsePullDashboardPage(json: String): PullDashboardPage? {
    val root = JSONObject(json)
    val search = root.optJSONObject("data")?.optJSONObject("search") ?: return null
    val pageInfo = search.optJSONObject("pageInfo")
    return PullDashboardPage(
        nodes = search.optJSONArray("nodes") ?: JSONArray(),
        totalCount = search.optInt("issueCount"),
        nextCursor = pageInfo?.takeIf { it.optBoolean("hasNextPage") }?.textOrNull("endCursor"),
        errorTypes = graphQlErrorTypes(root),
    )
}

private fun graphQlErrorTypes(root: JSONObject): Set<String> =
    root
        .optJSONArray("errors")
        .objects()
        .map { it.optString("type") }
        .toSet()

private fun graphQlError(json: String): GitHubHttpError =
    if (RATE_LIMITED_TYPE in graphQlErrorTypes(JSONObject(json))) {
        GitHubHttpError.RATE_LIMITED
    } else {
        GitHubHttpError.UNEXPECTED
    }

/** Carrega todos os PRs abertos dos repositórios da conta e guarda a última leitura para uso offline. */
internal class PullRequestDashboardLoader(
    private val client: GitHubHttpClient,
    private val cacheStore: GitHubCacheStore? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    suspend fun cached(login: String): PullDashboardSnapshot? =
        withContext(Dispatchers.IO) {
            val entry = cacheStore?.get(login, PULL_DASHBOARD_CACHE_KEY) ?: return@withContext null
            try {
                val saved = JSONObject(entry.payload)
                snapshot(saved.getJSONArray("nodes"), saved.getInt("total"), entry.createdAtMillis)
            } catch (_: JSONException) {
                null
            }
        }

    suspend fun load(
        session: GitHubSession,
        onProgress: (loaded: Int, total: Int) -> Unit = { _, _ -> },
    ): PullDashboardLoadResult =
        withContext(Dispatchers.IO) {
            try {
                loadPages(session, onProgress)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: JSONException) {
                PullDashboardLoadResult.Failed(GitHubHttpError.UNEXPECTED)
            } catch (_: IllegalArgumentException) {
                PullDashboardLoadResult.Failed(GitHubHttpError.UNEXPECTED)
            }
        }

    private suspend fun loadPages(
        session: GitHubSession,
        onProgress: (Int, Int) -> Unit,
    ): PullDashboardLoadResult {
        val nodes = JSONArray()
        var total = 0
        var cursor: String? = null
        var pages = 0
        var hasErrors = false
        do {
            val response = request(session, cursor)
            val page = (response as? GitHubHttpResult.Success)?.let { parsePullDashboardPage(it.body) }
            if (page == null || RATE_LIMITED_TYPE in page.errorTypes) return failure(response)
            hasErrors = hasErrors || page.errorTypes.isNotEmpty()
            page.nodes.objects().forEach(nodes::put)
            total = page.totalCount
            cursor = page.nextCursor
            pages++
            onProgress(nodes.length(), total)
        } while (cursor != null && pages < PULL_DASHBOARD_MAX_PAGES)

        // Uma leitura com erros aparece marcada como parcial e não substitui a última leitura íntegra.
        if (!hasErrors) {
            val payload = JSONObject().put("total", total).put("nodes", nodes).toString()
            cacheStore?.put(session.user.login, PULL_DASHBOARD_CACHE_KEY, payload)
        }
        return PullDashboardLoadResult.Loaded(snapshot(nodes, total, nowMillis()).copy(hasErrors = hasErrors))
    }

    private fun failure(response: GitHubHttpResult): PullDashboardLoadResult.Failed =
        when (response) {
            is GitHubHttpResult.Success -> PullDashboardLoadResult.Failed(graphQlError(response.body))
            is GitHubHttpResult.Failure -> PullDashboardLoadResult.Failed(response.error, response.retryAtEpochMillis)
        }

    /** Uma nova tentativa imediata: a busca GraphQL às vezes devolve 502 sob carga. */
    private suspend fun request(
        session: GitHubSession,
        cursor: String?,
    ): GitHubHttpResult {
        val body = buildPullDashboardBody(session.user.login, cursor)
        val first = client.post("/graphql", session.accessToken, body).await()
        val retry = first is GitHubHttpResult.Failure && first.error in retryableDashboardErrors
        return if (retry) client.post("/graphql", session.accessToken, body).await() else first
    }

    private fun snapshot(
        nodes: JSONArray,
        total: Int,
        fetchedAtMillis: Long,
    ) = PullDashboardSnapshot(parsePullDashboardItems(nodes), total, Instant.ofEpochMilli(fetchedAtMillis))
}
