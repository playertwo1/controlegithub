package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Locale

internal enum class GitHubPullRequestFilter(
    val label: String,
    internal val query: String,
) {
    OPEN("Abertas", "is:pr involves:@me state:open"),
    CLOSED("Fechadas", "is:pr involves:@me state:closed -is:merged"),
    MERGED("Mescladas", "is:pr involves:@me is:merged"),
}

internal enum class GitHubRepositoryPullRequestState(
    val queryValue: String,
    val label: String,
) {
    OPEN("open", "Abertas"),
    CLOSED("closed", "Fechadas"),
    ALL("all", "Todas"),
}

internal enum class GitHubPullRequestState(
    val label: String,
) {
    OPEN("Aberto"),
    CLOSED("Fechado"),
    MERGED("Mesclado"),
}

internal data class GitHubPullRequest(
    val number: Int,
    val title: String,
    val state: GitHubPullRequestState,
    val repository: String,
    val author: String?,
    val labels: List<String>,
    val updatedAt: Instant?,
) {
    val identity: String get() = "${repository.lowercase(Locale.ROOT)}/$number"
}

internal data class GitHubPullRequestSearch(
    val totalCount: Int,
    val incomplete: Boolean,
    val items: List<GitHubPullRequest>,
)

internal data class GitHubPullRequestDetail(
    val number: Int,
    val title: String,
    val state: GitHubPullRequestState,
    val repository: String,
    val author: String?,
    val body: String?,
    val labels: List<String>,
    val headBranch: String,
    val headSha: String,
    val headRepository: String?,
    val baseBranch: String,
    val baseRepository: String,
    val draft: Boolean = false,
    val mergeable: Boolean? = null,
    val mergeableState: String? = null,
    val nodeId: String? = null,
    val requestedReviewers: List<String> = emptyList(),
)

internal data class GitHubPullRequestComment(
    val id: Long,
    val author: String?,
    val body: String?,
    val createdAt: Instant?,
    val reactions: CommentReactionCounts = CommentReactionCounts(),
)

internal data class GitHubPullRequestReview(
    val id: Long,
    val author: String?,
    val state: String,
    val body: String?,
    val submittedAt: Instant?,
)

internal enum class PullRequestDiffSide(
    val apiValue: String,
    val label: String,
) {
    LEFT("LEFT", "Esquerda"),
    RIGHT("RIGHT", "Direita"),
    ;

    companion object {
        fun fromApiValue(value: String?): PullRequestDiffSide {
            val isLeft = value.equals("LEFT", ignoreCase = true)
            return if (isLeft) LEFT else RIGHT
        }
    }
}

internal data class GitHubPullRequestReviewComment(
    val id: Long,
    val path: String,
    val line: Int?,
    val originalLine: Int?,
    val side: PullRequestDiffSide,
    val body: String?,
    val author: String?,
    val createdAt: Instant?,
    val inReplyToId: Long? = null,
    val commitId: String? = null,
) {
    val isOutdated: Boolean get() = line == null
    val anchorLine: Int? get() = line ?: originalLine
}

internal data class DiffLineAnchor(
    val line: Int,
    val side: PullRequestDiffSide,
)

internal data class PullRequestInlineThread(
    val rootCommentId: Long,
    val path: String,
    val line: Int?,
    val originalLine: Int?,
    val side: PullRequestDiffSide,
    val isOutdated: Boolean,
    val comments: List<GitHubPullRequestReviewComment>,
) {
    val anchor: DiffLineAnchor?
        get() = line?.let { DiffLineAnchor(line = it, side = side) }
}

internal data class PullRequestFileThreads(
    val activeByAnchor: Map<DiffLineAnchor, List<PullRequestInlineThread>>,
    val outdated: List<PullRequestInlineThread>,
    val totalThreadCount: Int,
    val totalCommentCount: Int,
)

internal data class CreatePullRequestReviewCommentRequest(
    val repository: String,
    val pullNumber: Int,
    val body: String,
    val commitId: String,
    val path: String,
    val line: Int,
    val side: PullRequestDiffSide,
)

internal data class ReplyToPullRequestReviewCommentRequest(
    val repository: String,
    val pullNumber: Int,
    val commentId: Long,
    val body: String,
)

internal sealed interface PullRequestReviewCommentMutationResult {
    data class Success(
        val comment: GitHubPullRequestReviewComment,
    ) : PullRequestReviewCommentMutationResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : PullRequestReviewCommentMutationResult

    data object EmptyBody : PullRequestReviewCommentMutationResult

    data object Offline : PullRequestReviewCommentMutationResult
}

internal enum class PullRequestReviewEvent(
    val apiValue: String,
    val label: String,
) {
    APPROVE("APPROVE", "Aprovar"),
    REQUEST_CHANGES("REQUEST_CHANGES", "Solicitar alterações"),
    COMMENT("COMMENT", "Comentar revisão"),
}

internal sealed interface SubmitPullRequestReviewResult {
    data class Success(
        val review: GitHubPullRequestReview,
    ) : SubmitPullRequestReviewResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : SubmitPullRequestReviewResult

    data object EmptyChangesBody : SubmitPullRequestReviewResult

    data object SelfReviewForbidden : SubmitPullRequestReviewResult

    data object Offline : SubmitPullRequestReviewResult
}

internal sealed interface CreatePullRequestCommentResult {
    data class Success(
        val comment: GitHubPullRequestComment,
    ) : CreatePullRequestCommentResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : CreatePullRequestCommentResult

    data object EmptyBody : CreatePullRequestCommentResult

    data object Offline : CreatePullRequestCommentResult
}

internal enum class PullRequestMergeMethod(
    val apiValue: String,
    val label: String,
    val description: String,
) {
    MERGE("merge", "Merge commit", "Mantém todos os commits e cria um commit de merge."),
    SQUASH("squash", "Squash", "Combina todos os commits em um único commit."),
    REBASE("rebase", "Rebase", "Reaplica os commits diretamente sobre a branch de destino."),
}

internal data class PullRequestMergeRequest(
    val repository: String,
    val pullNumber: Int,
    val mergeMethod: PullRequestMergeMethod,
    val headSha: String? = null,
    val commitTitle: String? = null,
    val commitMessage: String? = null,
)

internal data class GitHubPullRequestMergeConfirmation(
    val sha: String?,
    val merged: Boolean,
    val message: String?,
)

internal sealed interface MergePullRequestResult {
    data class Success(
        val confirmation: GitHubPullRequestMergeConfirmation,
    ) : MergePullRequestResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : MergePullRequestResult

    data object Offline : MergePullRequestResult
}

internal data class PullRequestStateUpdateRequest(
    val repository: String,
    val pullNumber: Int,
    val newState: GitHubPullRequestState,
)

internal sealed interface MutatePullRequestStateResult {
    data class Success(
        val detail: GitHubPullRequestDetail,
    ) : MutatePullRequestStateResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : MutatePullRequestStateResult

    data object Offline : MutatePullRequestStateResult
}

internal data class GitHubPullRequestPage(
    val items: List<GitHubPullRequest>,
    val hasNext: Boolean,
    val totalCount: Int,
    val incomplete: Boolean,
    val isOfflineCache: Boolean = false,
    val cachedAtMillis: Long? = null,
)

internal sealed interface GitHubPullRequestPageResult {
    data class Loaded(
        val page: GitHubPullRequestPage,
    ) : GitHubPullRequestPageResult

    data class RateLimited(
        val page: GitHubPullRequestPage,
        val retryAtEpochMillis: Long,
    ) : GitHubPullRequestPageResult

    data class Failed(
        val page: GitHubPullRequestPage,
        val message: String,
        val error: GitHubHttpError?,
    ) : GitHubPullRequestPageResult
}

internal sealed interface GitHubPullRequestDetailResult {
    data class Loaded(
        val detail: GitHubPullRequestDetail,
        val isOfflineCache: Boolean = false,
        val cachedAtMillis: Long? = null,
    ) : GitHubPullRequestDetailResult

    data object Unavailable : GitHubPullRequestDetailResult

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubPullRequestDetailResult
}

internal fun GitHubPullRequest.toFallbackDetail(): GitHubPullRequestDetail =
    GitHubPullRequestDetail(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = author,
        body = null,
        labels = labels,
        headBranch = "Indisponível",
        headSha = "",
        headRepository = null,
        baseBranch = "Indisponível",
        baseRepository = repository,
    )

internal fun githubPullRequestsPath(filter: GitHubPullRequestFilter): String {
    val encodedQuery = URLEncoder.encode(filter.query, StandardCharsets.UTF_8.name())
    return "/search/issues?q=$encodedQuery&sort=updated&order=desc&per_page=50"
}

internal fun githubRepositoryPullRequestsPath(
    repository: String,
    state: GitHubRepositoryPullRequestState,
): String {
    val parts = repository.split('/')
    require(parts.size == 2 && parts.none { it.isBlank() || it == "." || it == ".." })
    return "/repos/${encodePullRequestSegment(parts[0])}/${encodePullRequestSegment(parts[1])}/pulls?state=${state.queryValue}&per_page=50"
}

internal fun parseGitHubRepositoryPullRequests(
    json: String,
    repository: String,
): List<GitHubPullRequest> {
    val repoParts = repository.split('/')
    if (repoParts.size != 2 || repoParts.any { it.isBlank() || it == "." || it == ".." || it.any(Char::isWhitespace) }) {
        throw IOException("Pull request inválido")
    }
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw IOException("Resposta de pull requests inválida")
            try {
                add(item.toRepositoryPullRequest(repository))
            } catch (_: Exception) {
                // O endpoint pode devolver itens removidos/inconsistentes durante a paginação.
            }
        }
    }
}

private fun JSONObject.toRepositoryPullRequest(repository: String): GitHubPullRequest {
    val number = requiredPositiveInt("number")
    val title = requiredNonBlankString("title")
    val rawState = requiredNonBlankString("state")
    val mergedAt =
        when (val raw = opt("merged_at")) {
            null, JSONObject.NULL -> {
                null
            }

            is String -> {
                raw.takeIf(String::isNotBlank)?.let {
                    try {
                        Instant.parse(it)
                    } catch (_: Exception) {
                        throw IOException("Pull request inválido")
                    }
                }
            }

            else -> {
                throw IOException("Pull request inválido")
            }
        }
    val state =
        when {
            mergedAt != null -> GitHubPullRequestState.MERGED
            rawState == "open" -> GitHubPullRequestState.OPEN
            rawState == "closed" -> GitHubPullRequestState.CLOSED
            else -> throw IOException("Pull request inválido")
        }
    val htmlUrl = requiredNonBlankString("html_url")
    if (parseTrustedGitHubHttpsUri(htmlUrl, "github.com", "/$repository/pull/$number") == null) {
        throw IOException("Pull request inválido")
    }

    return GitHubPullRequest(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank),
        labels = optionalLabels("labels"),
        updatedAt =
            optionalString("updated_at")?.let { raw ->
                try {
                    Instant.parse(raw)
                } catch (_: Exception) {
                    null
                }
            },
    )
}

internal fun parseGitHubPullRequestSearch(
    json: String,
    filter: GitHubPullRequestFilter,
): GitHubPullRequestSearch {
    val response = JSONObject(json)
    val totalCount =
        response.optionalNonNegativeInt("total_count")
            ?: throw IOException("Busca de pull requests inválida")
    val incomplete =
        response.opt("incomplete_results") as? Boolean
            ?: throw IOException("Busca de pull requests inválida")
    val items = response.optJSONArray("items") ?: throw IOException("Busca de pull requests inválida")
    val unique = LinkedHashMap<String, GitHubPullRequest>()
    for (index in 0 until items.length()) {
        val item = items.optJSONObject(index) ?: continue
        try {
            val pullRequest = item.toGitHubPullRequest(filter)
            unique.putIfAbsent(pullRequest.identity, pullRequest)
        } catch (_: Exception) {
            // Search can contain items that disappear or change access during pagination.
        }
    }
    return GitHubPullRequestSearch(totalCount, incomplete, unique.values.toList())
}

internal fun parseGitHubPullRequestDetail(
    json: String,
    repository: String,
    expectedNumber: Int,
): GitHubPullRequestDetail {
    val item = JSONObject(json)
    val number = item.requiredPositiveInt("number")
    if (number != expectedNumber) throw IOException("Pull request inválido")
    val title = item.requiredNonBlankString("title")
    val rawState = item.requiredNonBlankString("state")
    val mergedAt =
        when (val raw = item.opt("merged_at")) {
            null, JSONObject.NULL -> {
                null
            }

            is String -> {
                try {
                    Instant.parse(raw)
                } catch (_: Exception) {
                    throw IOException("Pull request inválido")
                }
            }

            else -> {
                throw IOException("Pull request inválido")
            }
        }
    val state =
        when {
            rawState == "closed" && mergedAt != null -> GitHubPullRequestState.MERGED
            rawState == "closed" -> GitHubPullRequestState.CLOSED
            rawState == "open" && mergedAt == null -> GitHubPullRequestState.OPEN
            else -> throw IOException("Pull request inválido")
        }
    val head = item.optJSONObject("head") ?: throw IOException("Pull request inválido")
    val headSha = head.requiredNonBlankString("sha")
    if (!headSha.matches(Regex("[0-9a-fA-F]{40}"))) throw IOException("Pull request inválido")
    val base = item.optJSONObject("base") ?: throw IOException("Pull request inválido")
    val baseRepository =
        base.optJSONObject("repo")?.requiredRepositoryName()
            ?: throw IOException("Pull request inválido")
    if (!baseRepository.equals(repository, ignoreCase = true)) throw IOException("Pull request inválido")
    return GitHubPullRequestDetail(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = item.optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank),
        body = item.optionalString("body"),
        labels = item.optionalLabels("labels"),
        headBranch = head.requiredNonBlankString("ref"),
        headSha = headSha.lowercase(Locale.ROOT),
        headRepository = head.optJSONObject("repo")?.optionalRepositoryName(),
        baseBranch = base.requiredNonBlankString("ref"),
        baseRepository = baseRepository,
        draft = item.optionalBoolean("draft") ?: false,
        mergeable = item.optionalBoolean("mergeable"),
        mergeableState = item.optionalString("mergeable_state")?.takeIf(String::isNotBlank),
        nodeId = item.optionalString("node_id")?.takeIf(String::isNotBlank),
        requestedReviewers = item.optionalRequestedReviewers("requested_reviewers"),
    )
}

internal fun parseGitHubPullRequestComments(json: String): List<GitHubPullRequestComment> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = runCatching { item.requiredPositiveLong("id") }.getOrNull() ?: continue
            add(
                GitHubPullRequestComment(
                    id = id,
                    author = runCatching { item.optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank) }.getOrNull(),
                    body = runCatching { item.optionalString("body") }.getOrNull(),
                    createdAt = runCatching { item.optionalString("created_at")?.let(Instant::parse) }.getOrNull(),
                    reactions = parseCommentReactionCounts(item.optJSONObject("reactions")),
                ),
            )
        }
    }.sortedWith(compareBy<GitHubPullRequestComment> { it.createdAt }.thenBy { it.id })
}

internal fun parseGitHubPullRequestReviews(json: String): List<GitHubPullRequestReview> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = runCatching { item.requiredPositiveLong("id") }.getOrNull() ?: continue
            val state =
                runCatching { item.requiredNonBlankString("state") }
                    .getOrNull()
                    ?.takeIf { it in REVIEW_STATES } ?: continue
            add(
                GitHubPullRequestReview(
                    id = id,
                    author = runCatching { item.optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank) }.getOrNull(),
                    state = state,
                    body = runCatching { item.optionalString("body") }.getOrNull(),
                    submittedAt = runCatching { item.optionalString("submitted_at")?.let(Instant::parse) }.getOrNull(),
                ),
            )
        }
    }.sortedWith(compareBy<GitHubPullRequestReview> { it.submittedAt }.thenBy { it.id })
}

internal fun parseGitHubPullRequestReviewComments(json: String): List<GitHubPullRequestReviewComment> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            runCatching { item.toPullRequestReviewComment() }.getOrNull()?.let(::add)
        }
    }.sortedWith(compareBy<GitHubPullRequestReviewComment> { it.createdAt }.thenBy { it.id })
}

internal fun parseCreatedPullRequestReviewComment(json: String): GitHubPullRequestReviewComment {
    val payload = JSONObject(json)
    return payload.toPullRequestReviewComment()
}

private fun JSONObject.toPullRequestReviewComment(): GitHubPullRequestReviewComment {
    val id = requiredPositiveLong("id")
    val path = requiredNonBlankString("path")
    val line = optionalPositiveInt("line")
    val originalLine = optionalPositiveInt("original_line")
    val side = PullRequestDiffSide.fromApiValue(runCatching { optionalString("side") }.getOrNull())
    val body = runCatching { optionalString("body") }.getOrNull()
    val author =
        runCatching {
            optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank)
        }.getOrNull()
    val createdAt = runCatching { optionalString("created_at")?.let(Instant::parse) }.getOrNull()
    val inReplyToId = optionalPositiveLong("in_reply_to_id")
    val commitId = runCatching { optionalString("commit_id")?.takeIf(String::isNotBlank) }.getOrNull()
    return GitHubPullRequestReviewComment(
        id = id,
        path = path,
        line = line,
        originalLine = originalLine,
        side = side,
        body = body,
        author = author,
        createdAt = createdAt,
        inReplyToId = inReplyToId,
        commitId = commitId,
    )
}

internal fun groupPullRequestReviewCommentThreads(
    comments: List<GitHubPullRequestReviewComment>,
): Map<String, PullRequestFileThreads> {
    if (comments.isEmpty()) return emptyMap()
    val ordered = comments.sortedWith(compareBy<GitHubPullRequestReviewComment> { it.createdAt }.thenBy { it.id })
    val byId = ordered.associateBy(GitHubPullRequestReviewComment::id)
    val grouped = LinkedHashMap<Long, MutableList<GitHubPullRequestReviewComment>>()
    for (comment in ordered) {
        val rootId = resolveThreadRootId(comment, byId)
        grouped.getOrPut(rootId) { mutableListOf() }.add(comment)
    }
    val threads =
        grouped.entries.map { (rootId, items) ->
            val root = items.firstOrNull { it.id == rootId } ?: items.first()
            PullRequestInlineThread(
                rootCommentId = rootId,
                path = root.path,
                line = root.line,
                originalLine = root.originalLine,
                side = root.side,
                isOutdated = root.isOutdated,
                comments = items.toList(),
            )
        }
    return threads.groupBy(PullRequestInlineThread::path).mapValues { (_, fileThreads) ->
        buildPullRequestFileThreads(fileThreads)
    }
}

private fun resolveThreadRootId(
    comment: GitHubPullRequestReviewComment,
    byId: Map<Long, GitHubPullRequestReviewComment>,
): Long {
    var current = comment
    val visited = HashSet<Long>()
    while (current.inReplyToId != null && visited.add(current.id)) {
        val parentId = current.inReplyToId ?: break
        val parent = byId[parentId] ?: return parentId
        current = parent
    }
    return current.id
}

private fun buildPullRequestFileThreads(threads: List<PullRequestInlineThread>): PullRequestFileThreads {
    val active = LinkedHashMap<DiffLineAnchor, MutableList<PullRequestInlineThread>>()
    val outdated = mutableListOf<PullRequestInlineThread>()
    for (thread in threads) {
        val anchor = thread.anchor
        if (thread.isOutdated || anchor == null) {
            outdated.add(thread)
        } else {
            active.getOrPut(anchor) { mutableListOf() }.add(thread)
        }
    }
    val sortedOutdated =
        outdated.sortedWith(
            compareBy<PullRequestInlineThread> { it.originalLine ?: Int.MAX_VALUE }
                .thenBy { it.comments.firstOrNull()?.createdAt }
                .thenBy { it.rootCommentId },
        )
    return PullRequestFileThreads(
        activeByAnchor = active.mapValues { (_, list) -> list.toList() },
        outdated = sortedOutdated,
        totalThreadCount = threads.size,
        totalCommentCount = threads.sumOf { it.comments.size },
    )
}

internal class GitHubPullRequestPager(
    client: GitHubHttpClient,
    accessToken: String,
    private val filter: GitHubPullRequestFilter,
    private val cacheStore: GitHubCacheStore? = null,
    private val accountLogin: String? = null,
    private val workFilter: WorkListFilter = WorkListFilter(),
) {
    private val defaultPath = githubPullRequestsPath(filter)

    @Volatile private var metadata = GitHubPullRequestSearch(0, false, emptyList())

    @Volatile private var currentItems = emptyList<GitHubPullRequest>()
    private var loadedPages = 0
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = githubPullRequestsPath(filter, workFilter),
            accessToken = accessToken,
            decode = { json ->
                parseGitHubPullRequestSearch(json, filter).also { metadata = it }.items
            },
            itemKey = GitHubPullRequest::identity,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext(): GitHubPullRequestPageResult {
        if (loadedPages >= 20) {
            val current = metadata
            return GitHubPullRequestPageResult.Loaded(
                GitHubPullRequestPage(
                    items = currentItems,
                    hasNext = false,
                    totalCount = current.totalCount,
                    incomplete = current.incomplete,
                ),
            )
        }
        val result = pager.loadNext()
        val offlineFallback =
            resolveOfflineFilteredPullRequestFallback(
                result = result,
                filter = filter,
                workFilter = workFilter,
                cacheStore = cacheStore,
                accountLogin = accountLogin,
                defaultPath = defaultPath,
            )
        return offlineFallback ?: mapPageResult(result)
    }

    private fun mapPageResult(result: GitHubPageResult<GitHubPullRequest>): GitHubPullRequestPageResult {
        val current = metadata
        val hasNext =
            when (result) {
                is GitHubPageResult.Loaded -> {
                    loadedPages++
                    currentItems = result.items
                    result.hasNext && result.items.size < 1_000 && loadedPages < 20
                }

                else -> {
                    false
                }
            }
        val isOffline = (result as? GitHubPageResult.Loaded)?.isOfflineCache ?: false
        val cachedAt = (result as? GitHubPageResult.Loaded)?.cachedAtMillis
        val page =
            GitHubPullRequestPage(
                items = result.items,
                hasNext = hasNext,
                totalCount = current.totalCount,
                incomplete = current.incomplete,
                isOfflineCache = isOffline,
                cachedAtMillis = cachedAt,
            )
        return when (result) {
            is GitHubPageResult.Loaded -> GitHubPullRequestPageResult.Loaded(page)
            is GitHubPageResult.RateLimited -> GitHubPullRequestPageResult.RateLimited(page, result.retryAtEpochMillis)
            is GitHubPageResult.Failed -> GitHubPullRequestPageResult.Failed(page, result.message, result.error)
        }
    }

    fun cancel() = pager.cancel()
}

@Suppress("LongParameterList")
internal class GitHubRepositoryPullRequestPager(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    state: GitHubRepositoryPullRequestState,
    private val cacheStore: GitHubCacheStore? = null,
    private val accountLogin: String? = null,
    private val decode: (String) -> List<GitHubPullRequest> = { parseGitHubRepositoryPullRequests(it, repository) },
    private val workFilter: WorkListFilter = WorkListFilter(),
) {
    private val defaultPath = githubRepositoryPullRequestsPath(repository, state)
    private val activeDecode: (String) -> List<GitHubPullRequest> =
        if (githubRepositoryPullRequestsUsesSearchEndpoint(workFilter)) {
            { parseGitHubRepositoryPullRequestSearch(it, repository) }
        } else {
            decode
        }
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = githubRepositoryPullRequestsPath(repository, state, workFilter),
            accessToken = accessToken,
            decode = activeDecode,
            itemKey = GitHubPullRequest::identity,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext(): GitHubPageResult<GitHubPullRequest> =
        resolveOfflineFilteredPageFallback(
            result = pager.loadNext(),
            workFilter = workFilter,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
            defaultPath = defaultPath,
            decodeAndFilter = { payload -> filterPullRequestsLocally(decode(payload), workFilter) },
        )

    fun cancel() = pager.cancel()
}

internal class GitHubPullRequestLoader(
    private val client: GitHubHttpClient,
    private val accessToken: String,
    private val cacheStore: GitHubCacheStore? = null,
    private val accountLogin: String? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var activeCall: GitHubHttpCall? = null
    private var cancelled = false

    fun cancel() {
        synchronized(lock) {
            cancelled = true
            activeCall?.cancel()
        }
    }

    fun load(pullRequest: GitHubPullRequest): GitHubPullRequestDetailResult {
        val path = detailPath(pullRequest)
        val cached = cacheStore?.let { store -> accountLogin?.let { login -> store.get(login, path) } }
        val call =
            synchronized(lock) {
                if (cancelled) return GitHubPullRequestDetailResult.Failed(GitHubHttpError.CANCELLED)
                client.get(path, accessToken, ifNoneMatch = cached?.etag).also { activeCall = it }
            }
        return try {
            when (val result = call.execute()) {
                is GitHubHttpResult.Failure -> {
                    handleFailure(pullRequest, cached, result)
                }

                is GitHubHttpResult.Success -> {
                    handleSuccess(path, pullRequest, cached, result, allowUnconditionalRetry = true)
                }
            }
        } finally {
            synchronized(lock) { if (activeCall === call) activeCall = null }
        }
    }

    private fun handleFailure(
        pullRequest: GitHubPullRequest,
        cached: CachedResponse?,
        result: GitHubHttpResult.Failure,
    ): GitHubPullRequestDetailResult =
        when {
            result.statusCode == HTTP_NOT_FOUND || result.statusCode == HTTP_GONE -> {
                GitHubPullRequestDetailResult.Unavailable
            }

            result.error == GitHubHttpError.NETWORK && cached != null -> {
                val parsed =
                    runCatching {
                        parseGitHubPullRequestDetail(
                            cached.payload,
                            pullRequest.repository,
                            pullRequest.number,
                        )
                    }.getOrNull()
                if (parsed != null) {
                    GitHubPullRequestDetailResult.Loaded(
                        detail = parsed,
                        isOfflineCache = true,
                        cachedAtMillis = cached.createdAtMillis,
                    )
                } else {
                    GitHubPullRequestDetailResult.Failed(result.error, result.retryAtEpochMillis)
                }
            }

            else -> {
                GitHubPullRequestDetailResult.Failed(result.error, result.retryAtEpochMillis)
            }
        }

    private fun handleSuccess(
        path: String,
        pullRequest: GitHubPullRequest,
        cached: CachedResponse?,
        response: GitHubHttpResult.Success,
        allowUnconditionalRetry: Boolean,
    ): GitHubPullRequestDetailResult =
        if (response.statusCode == HTTP_NOT_MODIFIED) {
            handleNotModified(path, pullRequest, cached, response, allowUnconditionalRetry)
        } else {
            val parsed =
                runCatching {
                    parseGitHubPullRequestDetail(response.body, pullRequest.repository, pullRequest.number)
                }.getOrNull()
            if (parsed == null) {
                GitHubPullRequestDetailResult.Failed(GitHubHttpError.UNEXPECTED)
            } else {
                if (cacheStore != null && accountLogin != null) {
                    cacheStore.put(accountLogin, path, response.body, response.statusCode, etag = response.headers.etag)
                }
                GitHubPullRequestDetailResult.Loaded(parsed)
            }
        }

    private fun handleNotModified(
        path: String,
        pullRequest: GitHubPullRequest,
        cached: CachedResponse?,
        response: GitHubHttpResult.Success,
        allowUnconditionalRetry: Boolean,
    ): GitHubPullRequestDetailResult {
        val cachedDetail =
            cached?.let { entry ->
                runCatching {
                    parseGitHubPullRequestDetail(entry.payload, pullRequest.repository, pullRequest.number)
                }.getOrNull()
            }
        return when {
            cached != null && cachedDetail != null -> {
                if (cacheStore != null && accountLogin != null) {
                    cacheStore.updateTimestamp(
                        accountLogin,
                        path,
                        nowMillis(),
                        etag = response.headers.etag ?: cached.etag,
                    )
                }
                GitHubPullRequestDetailResult.Loaded(cachedDetail)
            }

            allowUnconditionalRetry -> {
                val freshCall =
                    synchronized(lock) {
                        if (cancelled) return GitHubPullRequestDetailResult.Failed(GitHubHttpError.CANCELLED)
                        client.get(path, accessToken, ifNoneMatch = null).also { activeCall = it }
                    }
                when (val fresh = freshCall.execute()) {
                    is GitHubHttpResult.Success -> {
                        handleSuccess(path, pullRequest, cached, fresh, allowUnconditionalRetry = false)
                    }

                    is GitHubHttpResult.Failure -> {
                        GitHubPullRequestDetailResult.Failed(fresh.error, fresh.retryAtEpochMillis)
                    }
                }
            }

            else -> {
                GitHubPullRequestDetailResult.Failed(GitHubHttpError.UNEXPECTED)
            }
        }
    }

    companion object {
        private const val HTTP_NOT_MODIFIED = 304
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_GONE = 410

        fun detailPath(pullRequest: GitHubPullRequest): String = "/repos/${encodePullRequestSegment(pullRequest.repositoryPart(0))}/${encodePullRequestSegment(pullRequest.repositoryPart(1))}/pulls/${pullRequest.number}"

        fun commentsPath(pullRequest: GitHubPullRequest): String = "/repos/${encodePullRequestSegment(pullRequest.repositoryPart(0))}/${encodePullRequestSegment(pullRequest.repositoryPart(1))}/issues/${pullRequest.number}/comments?per_page=50"

        fun reviewsPath(pullRequest: GitHubPullRequest): String = "/repos/${encodePullRequestSegment(pullRequest.repositoryPart(0))}/${encodePullRequestSegment(pullRequest.repositoryPart(1))}/pulls/${pullRequest.number}/reviews?per_page=50"

        fun reviewCommentsPath(pullRequest: GitHubPullRequest): String {
            val owner = encodePullRequestSegment(pullRequest.repositoryPart(0))
            val repo = encodePullRequestSegment(pullRequest.repositoryPart(1))
            return "/repos/$owner/$repo/pulls/${pullRequest.number}/comments?per_page=100"
        }
    }
}

internal class GitHubPullRequestCommentPager(
    client: GitHubHttpClient,
    accessToken: String,
    pullRequest: GitHubPullRequest,
    cacheStore: GitHubCacheStore? = null,
    accountLogin: String? = null,
) {
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = GitHubPullRequestLoader.commentsPath(pullRequest),
            accessToken = accessToken,
            decode = ::parseGitHubPullRequestComments,
            itemKey = { it.id.toString() },
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext() = pager.loadNext()

    fun cancel() = pager.cancel()
}

internal class GitHubPullRequestReviewPager(
    client: GitHubHttpClient,
    accessToken: String,
    pullRequest: GitHubPullRequest,
    cacheStore: GitHubCacheStore? = null,
    accountLogin: String? = null,
) {
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = GitHubPullRequestLoader.reviewsPath(pullRequest),
            accessToken = accessToken,
            decode = ::parseGitHubPullRequestReviews,
            itemKey = { it.id.toString() },
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext() = pager.loadNext()

    fun cancel() = pager.cancel()
}

internal class GitHubPullRequestReviewCommentPager(
    client: GitHubHttpClient,
    accessToken: String,
    pullRequest: GitHubPullRequest,
    cacheStore: GitHubCacheStore? = null,
    accountLogin: String? = null,
) {
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = GitHubPullRequestLoader.reviewCommentsPath(pullRequest),
            accessToken = accessToken,
            decode = ::parseGitHubPullRequestReviewComments,
            itemKey = { it.id.toString() },
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext() = pager.loadNext()

    fun cancel() = pager.cancel()
}

private fun JSONObject.toGitHubPullRequest(filter: GitHubPullRequestFilter): GitHubPullRequest {
    if (optJSONObject("pull_request") == null) throw IOException("Item não é pull request")
    val number = requiredPositiveInt("number")
    val title = requiredNonBlankString("title")
    val rawState = requiredNonBlankString("state")
    val state =
        when (filter) {
            GitHubPullRequestFilter.OPEN -> {
                if (rawState != "open") throw IOException("Pull request inválido")
                GitHubPullRequestState.OPEN
            }

            GitHubPullRequestFilter.CLOSED -> {
                if (rawState != "closed") throw IOException("Pull request inválido")
                GitHubPullRequestState.CLOSED
            }

            GitHubPullRequestFilter.MERGED -> {
                if (rawState != "closed") throw IOException("Pull request inválido")
                GitHubPullRequestState.MERGED
            }
        }
    val repository = requiredRepositoryUrl("repository_url")
    return GitHubPullRequest(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank),
        labels = optionalLabels("labels"),
        updatedAt =
            optionalString("updated_at")?.let { raw ->
                try {
                    Instant.parse(raw)
                } catch (_: Exception) {
                    null
                }
            },
    )
}

private fun JSONObject.requiredRepositoryUrl(key: String): String {
    val uri =
        try {
            URI(requiredNonBlankString(key))
        } catch (_: Exception) {
            throw IOException("Pull request inválido")
        }
    if (uri.scheme != "https" || !uri.host.equals("api.github.com", ignoreCase = true) ||
        uri.port != -1 || uri.userInfo != null || uri.query != null || uri.fragment != null
    ) {
        throw IOException("Pull request inválido")
    }
    val segments = uri.path.split('/').drop(1)
    if (segments.size != 3 || segments[0] != "repos" ||
        segments[1].isBlank() || segments[2].isBlank() ||
        segments.drop(1).any { it == "." || it == ".." || it.contains('/') || it.any(Char::isWhitespace) }
    ) {
        throw IOException("Pull request inválido")
    }
    return "${segments[1]}/${segments[2]}"
}

private fun JSONObject.requiredRepositoryName(): String = optionalRepositoryName() ?: throw IOException("Pull request inválido")

private fun JSONObject.optionalRepositoryName(): String? =
    optionalString("full_name")?.takeIf { value ->
        val parts = value.split('/')
        parts.size == 2 && parts.none { it.isBlank() || it.any(Char::isWhitespace) }
    }

private fun JSONObject.requiredPositiveLong(key: String): Long =
    (opt(key) as? Number)?.let { raw -> raw.toLong().takeIf { it > 0 && raw.toDouble() == it.toDouble() } }
        ?: throw IOException("Pull request inválido")

private fun JSONObject.requiredPositiveInt(key: String): Int {
    val raw = opt(key) as? Number ?: throw IOException("Pull request inválido")
    val long = raw.toLong()
    if (raw.toDouble() != long.toDouble() || long !in 1..Int.MAX_VALUE) throw IOException("Pull request inválido")
    return long.toInt()
}

private fun JSONObject.optionalNonNegativeInt(key: String): Int? {
    val raw = opt(key) as? Number ?: return null
    val long = raw.toLong()
    if (raw.toDouble() != long.toDouble() || long !in 0..Int.MAX_VALUE) return null
    return long.toInt()
}

private fun JSONObject.optionalPositiveInt(key: String): Int? = optionalNonNegativeInt(key)?.takeIf { it > 0 }

private fun JSONObject.optionalPositiveLong(key: String): Long? {
    val raw = opt(key) as? Number ?: return null
    val long = raw.toLong()
    return if (raw.toDouble() == long.toDouble() && long > 0L) long else null
}

private fun JSONObject.requiredNonBlankString(key: String): String = optionalString(key)?.takeIf(String::isNotBlank) ?: throw IOException("Pull request inválido")

private fun JSONObject.optionalString(key: String): String? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> null
        is String -> value
        else -> throw IOException("Pull request inválido")
    }

private fun JSONObject.optionalBoolean(key: String): Boolean? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> null
        is Boolean -> value
        else -> throw IOException("Pull request inválido")
    }

private fun JSONObject.optionalLabels(key: String): List<String> {
    val raw = opt(key)
    if (raw == null || raw == JSONObject.NULL) return emptyList()
    val array = raw as? JSONArray ?: throw IOException("Pull request inválido")
    return buildList {
        for (index in 0 until array.length()) {
            array
                .optJSONObject(index)
                ?.optionalString("name")
                ?.takeIf(String::isNotBlank)
                ?.let(::add)
        }
    }
}

private fun JSONObject.optionalRequestedReviewers(key: String): List<String> {
    val raw = opt(key)
    if (raw == null || raw == JSONObject.NULL) return emptyList()
    val array = raw as? JSONArray ?: throw IOException("Pull request inválido")
    val seen = linkedSetOf<String>()
    return buildList {
        for (index in 0 until array.length()) {
            val login =
                array
                    .optJSONObject(index)
                    ?.optionalString("login")
                    ?.trim()
                    ?.takeIf(String::isNotBlank)
                    ?: continue
            if (seen.add(login.lowercase(Locale.ROOT))) {
                add(login)
            }
        }
    }
}

private fun GitHubPullRequest.repositoryPart(index: Int): String {
    val parts = repository.split('/')
    require(parts.size == 2 && parts.all(String::isNotBlank) && number > 0)
    return parts[index]
}

private fun encodePullRequestSegment(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

private val REVIEW_STATES = setOf("APPROVED", "CHANGES_REQUESTED", "COMMENTED", "DISMISSED", "PENDING")

internal fun parseCreatedPullRequestComment(json: String): GitHubPullRequestComment {
    val obj = JSONObject(json)
    val id = obj.requiredPositiveLong("id")
    val author =
        runCatching {
            obj.optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank)
        }.getOrNull()
    val body = obj.optionalString("body")
    val createdAt =
        runCatching {
            obj.optionalString("created_at")?.let(Instant::parse)
        }.getOrNull()
    val reactions = parseCommentReactionCounts(obj.optJSONObject("reactions"))
    return GitHubPullRequestComment(id, author, body, createdAt, reactions)
}

internal fun createPullRequestComment(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    pullNumber: Int,
    body: String,
    isOffline: Boolean = false,
): CreatePullRequestCommentResult {
    if (isOffline) return CreatePullRequestCommentResult.Offline
    val trimmed = body.trim()
    if (trimmed.isEmpty()) return CreatePullRequestCommentResult.EmptyBody

    val parts = repository.trim().split('/')
    if (parts.size != 2 || parts.any { it.isBlank() || it.any(Char::isWhitespace) } || pullNumber <= 0) {
        return CreatePullRequestCommentResult.Failure(GitHubHttpError.UNEXPECTED)
    }

    val payload = "{\"body\":\"${escapeJson(trimmed)}\"}"
    val path = "/repos/${parts[0]}/${parts[1]}/issues/$pullNumber/comments"
    val call = client.post(path, accessToken = accessToken, jsonBody = payload)
    return when (val result = call.execute()) {
        is GitHubHttpResult.Success -> {
            try {
                val comment = parseCreatedPullRequestComment(result.body)
                CreatePullRequestCommentResult.Success(comment)
            } catch (_: Exception) {
                CreatePullRequestCommentResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }
        }

        is GitHubHttpResult.Failure -> {
            CreatePullRequestCommentResult.Failure(result.error, result.statusCode)
        }
    }
}

internal fun parseCreatedPullRequestReview(json: String): GitHubPullRequestReview {
    val obj = JSONObject(json)
    val id = obj.requiredPositiveLong("id")
    val author =
        runCatching {
            obj.optJSONObject("user")?.optionalString("login")?.takeIf(String::isNotBlank)
        }.getOrNull()
    val state =
        runCatching { obj.requiredNonBlankString("state") }
            .getOrNull()
            ?.takeIf { it in REVIEW_STATES } ?: "COMMENTED"
    val body = obj.optionalString("body")
    val submittedAt =
        runCatching {
            obj.optionalString("submitted_at")?.let(Instant::parse)
        }.getOrNull() ?: Instant.now()
    return GitHubPullRequestReview(id, author, state, body, submittedAt)
}

internal fun submitPullRequestReview(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    pullNumber: Int,
    event: PullRequestReviewEvent,
    body: String?,
    commitId: String? = null,
    isOffline: Boolean = false,
): SubmitPullRequestReviewResult {
    if (isOffline) return SubmitPullRequestReviewResult.Offline
    val trimmedBody = body?.trim().orEmpty()
    if (event == PullRequestReviewEvent.REQUEST_CHANGES && trimmedBody.isEmpty()) {
        return SubmitPullRequestReviewResult.EmptyChangesBody
    }

    val parts = repository.trim().split('/')
    if (parts.size != 2 || parts.any { it.isBlank() || it.any(Char::isWhitespace) } || pullNumber <= 0) {
        return SubmitPullRequestReviewResult.Failure(GitHubHttpError.UNEXPECTED)
    }

    val payload =
        buildString {
            append("{\"event\":\"").append(event.apiValue).append("\"")
            if (trimmedBody.isNotEmpty()) {
                append(",\"body\":\"").append(escapeJson(trimmedBody)).append("\"")
            }
            if (!commitId.isNullOrBlank()) {
                append(",\"commit_id\":\"").append(escapeJson(commitId.trim())).append("\"")
            }
            append("}")
        }

    val path = "/repos/${parts[0]}/${parts[1]}/pulls/$pullNumber/reviews"
    val call = client.post(path, accessToken = accessToken, jsonBody = payload)
    return when (val result = call.execute()) {
        is GitHubHttpResult.Success -> {
            try {
                val review = parseCreatedPullRequestReview(result.body)
                SubmitPullRequestReviewResult.Success(review)
            } catch (_: Exception) {
                SubmitPullRequestReviewResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }
        }

        is GitHubHttpResult.Failure -> {
            if (result.statusCode == 422) {
                SubmitPullRequestReviewResult.SelfReviewForbidden
            } else {
                SubmitPullRequestReviewResult.Failure(result.error, result.statusCode)
            }
        }
    }
}

private fun validRepositorySegments(repository: String): Pair<String, String>? {
    val parts = repository.trim().split('/')
    val valid =
        parts.size == 2 &&
            parts.none { it.isBlank() || it == "." || it == ".." || it.any(Char::isWhitespace) }
    return if (valid) parts[0] to parts[1] else null
}

internal fun parseMergedPullRequestConfirmation(json: String): GitHubPullRequestMergeConfirmation {
    val obj = JSONObject(json)
    val merged = obj.optionalBoolean("merged") ?: throw IOException("Resposta de merge inválida")
    val sha = obj.optionalString("sha")?.takeIf(String::isNotBlank)
    val message = obj.optionalString("message")?.takeIf(String::isNotBlank)
    return GitHubPullRequestMergeConfirmation(sha = sha, merged = merged, message = message)
}

internal fun mergePullRequest(
    client: GitHubHttpClient,
    accessToken: String,
    request: PullRequestMergeRequest,
    isOffline: Boolean = false,
): MergePullRequestResult {
    val segments = validRepositorySegments(request.repository)
    return when {
        isOffline -> MergePullRequestResult.Offline
        segments == null || request.pullNumber <= 0 -> MergePullRequestResult.Failure(GitHubHttpError.UNEXPECTED)
        else -> executeMergePullRequest(client, accessToken, segments, request)
    }
}

private fun executeMergePullRequest(
    client: GitHubHttpClient,
    accessToken: String,
    segments: Pair<String, String>,
    request: PullRequestMergeRequest,
): MergePullRequestResult {
    val (owner, repo) = segments
    val trimmedTitle = request.commitTitle?.trim().orEmpty()
    val trimmedMessage = request.commitMessage?.trim().orEmpty()
    val trimmedSha = request.headSha?.trim().orEmpty()
    val payload =
        buildString {
            append("{\"merge_method\":\"").append(request.mergeMethod.apiValue).append("\"")
            if (trimmedSha.isNotEmpty()) {
                append(",\"sha\":\"").append(escapeJson(trimmedSha)).append("\"")
            }
            if (trimmedTitle.isNotEmpty()) {
                append(",\"commit_title\":\"").append(escapeJson(trimmedTitle)).append("\"")
            }
            if (trimmedMessage.isNotEmpty()) {
                append(",\"commit_message\":\"").append(escapeJson(trimmedMessage)).append("\"")
            }
            append("}")
        }

    val encodedOwner = encodePullRequestSegment(owner)
    val encodedRepo = encodePullRequestSegment(repo)
    val path = "/repos/$encodedOwner/$encodedRepo/pulls/${request.pullNumber}/merge"
    val call = client.put(path, accessToken = accessToken, jsonBody = payload)
    return when (val result = call.execute()) {
        is GitHubHttpResult.Success -> {
            try {
                val confirmation = parseMergedPullRequestConfirmation(result.body)
                if (confirmation.merged) {
                    MergePullRequestResult.Success(confirmation)
                } else {
                    MergePullRequestResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
                }
            } catch (_: Exception) {
                MergePullRequestResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }
        }

        is GitHubHttpResult.Failure -> {
            MergePullRequestResult.Failure(result.error, result.statusCode)
        }
    }
}

internal fun updatePullRequestState(
    client: GitHubHttpClient,
    accessToken: String,
    request: PullRequestStateUpdateRequest,
    isOffline: Boolean = false,
): MutatePullRequestStateResult {
    val segments = validRepositorySegments(request.repository)
    val stateString =
        when (request.newState) {
            GitHubPullRequestState.OPEN -> "open"
            GitHubPullRequestState.CLOSED -> "closed"
            GitHubPullRequestState.MERGED -> null
        }
    return when {
        isOffline -> {
            MutatePullRequestStateResult.Offline
        }

        segments == null || request.pullNumber <= 0 || stateString == null -> {
            MutatePullRequestStateResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            executeUpdatePullRequestState(client, accessToken, segments, request, stateString)
        }
    }
}

private fun executeUpdatePullRequestState(
    client: GitHubHttpClient,
    accessToken: String,
    segments: Pair<String, String>,
    request: PullRequestStateUpdateRequest,
    stateString: String,
): MutatePullRequestStateResult {
    val (owner, repo) = segments
    val payload = "{\"state\":\"$stateString\"}"
    val encodedOwner = encodePullRequestSegment(owner)
    val encodedRepo = encodePullRequestSegment(repo)
    val path = "/repos/$encodedOwner/$encodedRepo/pulls/${request.pullNumber}"
    val call = client.patch(path, accessToken = accessToken, jsonBody = payload)
    return when (val result = call.execute()) {
        is GitHubHttpResult.Success -> {
            try {
                val updated = parseGitHubPullRequestDetail(result.body, request.repository.trim(), request.pullNumber)
                MutatePullRequestStateResult.Success(updated)
            } catch (_: Exception) {
                MutatePullRequestStateResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }
        }

        is GitHubHttpResult.Failure -> {
            MutatePullRequestStateResult.Failure(result.error, result.statusCode)
        }
    }
}

internal fun mergePullRequestErrorMessage(
    error: GitHubHttpError,
    statusCode: Int?,
): String =
    when (statusCode) {
        HTTP_FORBIDDEN -> {
            "Você não tem permissão para mesclar este pull request."
        }

        HTTP_METHOD_NOT_ALLOWED -> {
            "Este pull request não pode ser mesclado no estado atual " +
                "(rascunho, bloqueado por regras ou método indisponível)."
        }

        HTTP_CONFLICT -> {
            "Não foi possível mesclar porque há conflitos ou o commit mais recente mudou. " +
                "Atualize e tente novamente."
        }

        HTTP_UNPROCESSABLE_ENTITY -> {
            "O GitHub rejeitou o merge. Verifique se o método é permitido ou se há requisitos pendentes."
        }

        else -> {
            error.userMessage
        }
    }

internal fun updatePullRequestStateErrorMessage(
    error: GitHubHttpError,
    statusCode: Int?,
): String =
    when (statusCode) {
        HTTP_FORBIDDEN -> "Você não tem permissão para alterar o estado deste pull request."
        HTTP_UNPROCESSABLE_ENTITY -> "Não foi possível alterar o estado deste pull request no momento."
        else -> error.userMessage
    }

internal fun createPullRequestReviewComment(
    client: GitHubHttpClient,
    accessToken: String,
    request: CreatePullRequestReviewCommentRequest,
    isOffline: Boolean = false,
): PullRequestReviewCommentMutationResult {
    val trimmedBody = request.body.trim()
    val segments = validRepositorySegments(request.repository)
    return when {
        isOffline -> {
            PullRequestReviewCommentMutationResult.Offline
        }

        trimmedBody.isEmpty() -> {
            PullRequestReviewCommentMutationResult.EmptyBody
        }

        segments == null ||
            request.pullNumber <= 0 ||
            request.commitId.isBlank() ||
            request.path.isBlank() ||
            request.line <= 0 -> {
            PullRequestReviewCommentMutationResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            val (owner, repo) = segments
            val payload =
                buildString {
                    append("{\"body\":\"").append(escapeJson(trimmedBody)).append("\"")
                    append(",\"commit_id\":\"").append(escapeJson(request.commitId.trim())).append("\"")
                    append(",\"path\":\"").append(escapeJson(request.path.trim())).append("\"")
                    append(",\"line\":").append(request.line)
                    append(",\"side\":\"").append(request.side.apiValue).append("\"}")
                }
            val path =
                "/repos/${encodePullRequestSegment(owner)}/${encodePullRequestSegment(repo)}" +
                    "/pulls/${request.pullNumber}/comments"
            executeReviewCommentPost(client, accessToken, path, payload)
        }
    }
}

internal fun replyToPullRequestReviewComment(
    client: GitHubHttpClient,
    accessToken: String,
    request: ReplyToPullRequestReviewCommentRequest,
    isOffline: Boolean = false,
): PullRequestReviewCommentMutationResult {
    val trimmedBody = request.body.trim()
    val segments = validRepositorySegments(request.repository)
    return when {
        isOffline -> {
            PullRequestReviewCommentMutationResult.Offline
        }

        trimmedBody.isEmpty() -> {
            PullRequestReviewCommentMutationResult.EmptyBody
        }

        segments == null || request.pullNumber <= 0 || request.commentId <= 0L -> {
            PullRequestReviewCommentMutationResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            val (owner, repo) = segments
            val payload = "{\"body\":\"${escapeJson(trimmedBody)}\"}"
            val path =
                "/repos/${encodePullRequestSegment(owner)}/${encodePullRequestSegment(repo)}" +
                    "/pulls/${request.pullNumber}/comments/${request.commentId}/replies"
            executeReviewCommentPost(client, accessToken, path, payload)
        }
    }
}

private fun executeReviewCommentPost(
    client: GitHubHttpClient,
    accessToken: String,
    path: String,
    payload: String,
): PullRequestReviewCommentMutationResult =
    when (val result = client.post(path, accessToken = accessToken, jsonBody = payload).execute()) {
        is GitHubHttpResult.Success -> {
            try {
                PullRequestReviewCommentMutationResult.Success(parseCreatedPullRequestReviewComment(result.body))
            } catch (_: Exception) {
                PullRequestReviewCommentMutationResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }
        }

        is GitHubHttpResult.Failure -> {
            PullRequestReviewCommentMutationResult.Failure(result.error, result.statusCode)
        }
    }

internal fun pullRequestReviewCommentErrorMessage(
    error: GitHubHttpError,
    statusCode: Int?,
): String =
    when (statusCode) {
        HTTP_FORBIDDEN -> {
            "Você não tem permissão para comentar neste pull request."
        }

        HTTP_UNPROCESSABLE_ENTITY -> {
            "Não foi possível publicar o comentário nesta linha. " +
                "O commit ou a linha podem estar desatualizados; atualize o pull request e tente novamente."
        }

        else -> {
            error.userMessage
        }
    }

private const val HTTP_FORBIDDEN = 403
private const val HTTP_METHOD_NOT_ALLOWED = 405
private const val HTTP_CONFLICT = 409
private const val HTTP_UNPROCESSABLE_ENTITY = 422
