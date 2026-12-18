@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

internal const val WORK_LIST_SEARCH_DEBOUNCE_MILLIS = 400L

internal enum class WorkItemSort(
    val label: String,
    val searchSort: String,
    val searchOrder: String,
    val restIssueSort: String,
    val restPullSort: String,
    val restDirection: String,
) {
    DEFAULT(
        label = "Padrão",
        searchSort = "updated",
        searchOrder = "desc",
        restIssueSort = "created",
        restPullSort = "created",
        restDirection = "desc",
    ),
    UPDATED_DESC(
        label = "Atualizadas",
        searchSort = "updated",
        searchOrder = "desc",
        restIssueSort = "updated",
        restPullSort = "updated",
        restDirection = "desc",
    ),
    CREATED_DESC(
        label = "Mais recentes",
        searchSort = "created",
        searchOrder = "desc",
        restIssueSort = "created",
        restPullSort = "created",
        restDirection = "desc",
    ),
    CREATED_ASC(
        label = "Mais antigas",
        searchSort = "created",
        searchOrder = "asc",
        restIssueSort = "created",
        restPullSort = "created",
        restDirection = "asc",
    ),
    COMMENTS_DESC(
        label = "Mais comentadas",
        searchSort = "comments",
        searchOrder = "desc",
        restIssueSort = "comments",
        restPullSort = "popularity",
        restDirection = "desc",
    ),
}

internal data class WorkListFilter(
    val query: String = "",
    val label: String? = null,
    val author: String? = null,
    val sort: WorkItemSort = WorkItemSort.DEFAULT,
) {
    val normalizedQuery: String
        get() = sanitizeSearchKeywords(query)

    val normalizedLabel: String?
        get() = label?.trim()?.takeIf(String::isNotBlank)

    val normalizedAuthor: String?
        get() = sanitizeAuthorLogin(author)

    val hasActiveCriteria: Boolean
        get() =
            normalizedQuery.isNotEmpty() ||
                normalizedLabel != null ||
                normalizedAuthor != null

    val hasActiveFilters: Boolean
        get() = hasActiveCriteria || sort != WorkItemSort.DEFAULT

    fun cleared(): WorkListFilter = WorkListFilter()
}

internal val WorkListFilterSaver: Saver<WorkListFilter, Any> =
    listSaver(
        save = { filter ->
            listOf(
                filter.query,
                filter.label,
                filter.author,
                filter.sort.name,
            )
        },
        restore = { saved ->
            if (saved.size < 4) return@listSaver WorkListFilter()
            val query = saved[0] as? String ?: ""
            val label = saved[1] as? String
            val author = saved[2] as? String
            val sortName = saved[3] as? String
            val sort = sortName?.let { runCatching { WorkItemSort.valueOf(it) }.getOrNull() } ?: WorkItemSort.DEFAULT
            WorkListFilter(
                query = query,
                label = label,
                author = author,
                sort = sort,
            )
        },
    )

internal fun sanitizeSearchKeywords(raw: String): String =
    raw
        .map { if (it.isISOControl()) ' ' else it }
        .joinToString("")
        .trim()
        .replace(WHITESPACE_REGEX, " ")

internal fun sanitizeAuthorLogin(raw: String?): String? {
    val trimmed = raw?.trim()?.removePrefix("@")?.trim() ?: return null
    val cleaned =
        trimmed
            .filter { !it.isISOControl() && !it.isWhitespace() && it != '"' && it != '\\' }
    return cleaned.takeIf(String::isNotBlank)
}

internal fun formatSearchLabelQualifier(rawLabel: String): String? {
    val cleaned =
        rawLabel
            .map { if (it.isISOControl()) ' ' else it }
            .joinToString("")
            .trim()
            .replace("\"", "")
    if (cleaned.isEmpty()) return null
    val needsQuotes = cleaned.any { it.isWhitespace() || it == ':' || it == ',' }
    return if (needsQuotes) "label:\"$cleaned\"" else "label:$cleaned"
}

internal fun formatSearchAuthorQualifier(rawAuthor: String?): String? {
    val sanitized = sanitizeAuthorLogin(rawAuthor)
    return sanitized?.let { "author:$it" }
}

internal fun WorkListFilter.forIssueScope(scope: GitHubIssueScope): WorkListFilter {
    val dropAuthor = scope == GitHubIssueScope.CREATED && author != null
    return if (dropAuthor) copy(author = null) else this
}

internal fun githubIssuesUsesSearchEndpoint(
    filter: WorkListFilter,
    scope: GitHubIssueScope = GitHubIssueScope.ASSIGNED,
): Boolean {
    val scopedFilter = filter.forIssueScope(scope)
    val hasQuery = scopedFilter.normalizedQuery.isNotEmpty()
    return hasQuery || scopedFilter.normalizedAuthor != null
}

internal fun githubRepositoryIssuesUsesSearchEndpoint(filter: WorkListFilter): Boolean {
    val query = filter.normalizedQuery
    return query.isNotEmpty()
}

internal fun githubRepositoryPullRequestsUsesSearchEndpoint(filter: WorkListFilter): Boolean =
    filter.normalizedQuery.isNotEmpty() ||
        filter.normalizedLabel != null ||
        filter.normalizedAuthor != null

internal fun githubIssuesPath(
    scope: GitHubIssueScope,
    state: GitHubIssueState,
    filter: WorkListFilter,
): String {
    val scopedFilter = filter.forIssueScope(scope)
    return when {
        !scopedFilter.hasActiveFilters -> githubIssuesPath(scope, state)
        !githubIssuesUsesSearchEndpoint(scopedFilter, scope) -> buildRestIssuesPath(scope, state, scopedFilter)
        else -> buildSearchIssuesPath(scope, state, scopedFilter)
    }
}

private fun buildRestIssuesPath(
    scope: GitHubIssueScope,
    state: GitHubIssueState,
    filter: WorkListFilter,
): String {
    val params =
        buildList {
            add("filter=${scope.queryValue}")
            add("state=${state.queryValue}")
            add("pulls=false")
            filter.normalizedLabel?.let { add("labels=${encodeQueryParameter(it)}") }
            if (filter.sort != WorkItemSort.DEFAULT) {
                add("sort=${filter.sort.restIssueSort}")
                add("direction=${filter.sort.restDirection}")
            }
            add("per_page=50")
        }
    return "/issues?${params.joinToString("&")}"
}

private fun buildSearchIssuesPath(
    scope: GitHubIssueScope,
    state: GitHubIssueState,
    filter: WorkListFilter,
): String {
    val qualifiers =
        buildList {
            add("is:issue")
            when (scope) {
                GitHubIssueScope.ASSIGNED -> add("assignee:@me")
                GitHubIssueScope.CREATED -> add("author:@me")
                GitHubIssueScope.ALL -> add("involves:@me")
            }
            when (state) {
                GitHubIssueState.OPEN -> add("state:open")
                GitHubIssueState.CLOSED -> add("state:closed")
                GitHubIssueState.ALL -> Unit
            }
            filter.normalizedLabel?.let(::formatSearchLabelQualifier)?.let(::add)
            if (scope != GitHubIssueScope.CREATED) {
                formatSearchAuthorQualifier(filter.author)?.let(::add)
            }
            if (filter.normalizedQuery.isNotEmpty()) add(filter.normalizedQuery)
        }
    return buildSearchEndpointPath(qualifiers, filter.sort)
}

internal fun githubRepositoryIssuesPath(
    repository: String,
    state: GitHubIssueState,
    filter: WorkListFilter,
): String =
    when {
        !filter.hasActiveFilters -> githubRepositoryIssuesPath(repository, state)
        !githubRepositoryIssuesUsesSearchEndpoint(filter) -> buildRestRepositoryIssuesPath(repository, state, filter)
        else -> buildSearchRepositoryIssuesPath(repository, state, filter)
    }

private fun buildRestRepositoryIssuesPath(
    repository: String,
    state: GitHubIssueState,
    filter: WorkListFilter,
): String {
    val parts = parseValidatedRepositoryParts(repository)
    val owner = encodePathSegment(parts[0])
    val repo = encodePathSegment(parts[1])
    val params =
        buildList {
            add("state=${state.queryValue}")
            filter.normalizedLabel?.let { add("labels=${encodeQueryParameter(it)}") }
            filter.normalizedAuthor?.let { add("creator=${encodeQueryParameter(it)}") }
            if (filter.sort != WorkItemSort.DEFAULT) {
                add("sort=${filter.sort.restIssueSort}")
                add("direction=${filter.sort.restDirection}")
            }
            add("per_page=50")
        }
    return "/repos/$owner/$repo/issues?${params.joinToString("&")}"
}

private fun buildSearchRepositoryIssuesPath(
    repository: String,
    state: GitHubIssueState,
    filter: WorkListFilter,
): String {
    val parts = parseValidatedRepositoryParts(repository)
    val qualifiers =
        buildList {
            add("repo:${parts[0]}/${parts[1]}")
            add("is:issue")
            when (state) {
                GitHubIssueState.OPEN -> add("state:open")
                GitHubIssueState.CLOSED -> add("state:closed")
                GitHubIssueState.ALL -> Unit
            }
            filter.normalizedLabel?.let(::formatSearchLabelQualifier)?.let(::add)
            formatSearchAuthorQualifier(filter.author)?.let(::add)
            if (filter.normalizedQuery.isNotEmpty()) add(filter.normalizedQuery)
        }
    return buildSearchEndpointPath(qualifiers, filter.sort)
}

internal fun githubPullRequestsPath(
    filter: GitHubPullRequestFilter,
    workFilter: WorkListFilter,
): String {
    if (!workFilter.hasActiveFilters) {
        return githubPullRequestsPath(filter)
    }
    val qualifiers =
        buildList {
            add(filter.query)
            workFilter.normalizedLabel?.let(::formatSearchLabelQualifier)?.let(::add)
            formatSearchAuthorQualifier(workFilter.author)?.let(::add)
            if (workFilter.normalizedQuery.isNotEmpty()) add(workFilter.normalizedQuery)
        }
    return buildSearchEndpointPath(qualifiers, workFilter.sort)
}

internal fun githubRepositoryPullRequestsPath(
    repository: String,
    state: GitHubRepositoryPullRequestState,
    workFilter: WorkListFilter,
): String =
    when {
        !workFilter.hasActiveFilters -> {
            githubRepositoryPullRequestsPath(repository, state)
        }

        !githubRepositoryPullRequestsUsesSearchEndpoint(workFilter) -> {
            buildRestRepositoryPullsPath(repository, state, workFilter)
        }

        else -> {
            buildSearchRepositoryPullsPath(repository, state, workFilter)
        }
    }

private fun buildRestRepositoryPullsPath(
    repository: String,
    state: GitHubRepositoryPullRequestState,
    workFilter: WorkListFilter,
): String {
    val parts = parseValidatedRepositoryParts(repository)
    val owner = encodePathSegment(parts[0])
    val repo = encodePathSegment(parts[1])
    val sort = workFilter.sort
    return "/repos/$owner/$repo/pulls" +
        "?state=${state.queryValue}&sort=${sort.restPullSort}&direction=${sort.restDirection}&per_page=50"
}

private fun buildSearchRepositoryPullsPath(
    repository: String,
    state: GitHubRepositoryPullRequestState,
    workFilter: WorkListFilter,
): String {
    val parts = parseValidatedRepositoryParts(repository)
    val qualifiers =
        buildList {
            add("repo:${parts[0]}/${parts[1]}")
            add("is:pr")
            when (state) {
                GitHubRepositoryPullRequestState.OPEN -> add("state:open")
                GitHubRepositoryPullRequestState.CLOSED -> add("state:closed")
                GitHubRepositoryPullRequestState.ALL -> Unit
            }
            workFilter.normalizedLabel?.let(::formatSearchLabelQualifier)?.let(::add)
            formatSearchAuthorQualifier(workFilter.author)?.let(::add)
            if (workFilter.normalizedQuery.isNotEmpty()) add(workFilter.normalizedQuery)
        }
    return buildSearchEndpointPath(qualifiers, workFilter.sort)
}

private fun buildSearchEndpointPath(
    qualifiers: List<String>,
    sort: WorkItemSort,
): String {
    val encodedQuery = encodeQueryParameter(qualifiers.joinToString(" "))
    return "/search/issues?q=$encodedQuery&sort=${sort.searchSort}&order=${sort.searchOrder}&per_page=50"
}

@Suppress("LongParameterList")
internal fun <T> resolveOfflineFilteredPageFallback(
    result: GitHubPageResult<T>,
    workFilter: WorkListFilter,
    cacheStore: GitHubCacheStore?,
    accountLogin: String?,
    defaultPath: String,
    decodeAndFilter: (String) -> List<T>,
): GitHubPageResult<T> {
    val canFallback =
        result is GitHubPageResult.Failed &&
            result.error == GitHubHttpError.NETWORK &&
            result.items.isEmpty() &&
            workFilter.hasActiveFilters
    val cached = if (canFallback && accountLogin != null) cacheStore?.get(accountLogin, defaultPath) else null
    val filtered = cached?.let { runCatching { decodeAndFilter(it.payload) }.getOrNull() }
    return if (cached != null && filtered != null) {
        GitHubPageResult.Loaded(
            items = filtered,
            hasNext = false,
            isOfflineCache = true,
            cachedAtMillis = cached.createdAtMillis,
        )
    } else {
        result
    }
}

@Suppress("LongParameterList")
internal fun resolveOfflineFilteredPullRequestFallback(
    result: GitHubPageResult<GitHubPullRequest>,
    filter: GitHubPullRequestFilter,
    workFilter: WorkListFilter,
    cacheStore: GitHubCacheStore?,
    accountLogin: String?,
    defaultPath: String,
): GitHubPullRequestPageResult.Loaded? {
    val canFallback =
        result is GitHubPageResult.Failed &&
            result.error == GitHubHttpError.NETWORK &&
            result.items.isEmpty() &&
            workFilter.hasActiveFilters
    val cached = if (canFallback && accountLogin != null) cacheStore?.get(accountLogin, defaultPath) else null
    val parsed = cached?.let { runCatching { parseGitHubPullRequestSearch(it.payload, filter) }.getOrNull() }
    return if (cached != null && parsed != null) {
        val filtered = filterPullRequestsLocally(parsed.items, workFilter)
        GitHubPullRequestPageResult.Loaded(
            GitHubPullRequestPage(
                items = filtered,
                hasNext = false,
                totalCount = filtered.size,
                incomplete = parsed.incomplete,
                isOfflineCache = true,
                cachedAtMillis = cached.createdAtMillis,
            ),
        )
    } else {
        null
    }
}

internal fun filterIssuesLocally(
    issues: List<GitHubIssue>,
    filter: WorkListFilter,
): List<GitHubIssue> {
    if (!filter.hasActiveFilters) return issues
    val keywords = filter.normalizedQuery.split(' ').filter(String::isNotBlank)
    val labelFilter = filter.normalizedLabel
    val authorFilter = filter.normalizedAuthor
    val filtered =
        issues.filter { issue ->
            val matchesLabel =
                labelFilter == null || issue.labels.any { it.equals(labelFilter, ignoreCase = true) }
            val matchesAuthor =
                authorFilter == null || issue.author?.equals(authorFilter, ignoreCase = true) == true
            val matchesKeywords =
                keywords.isEmpty() ||
                    keywords.all { token ->
                        issue.title.contains(token, ignoreCase = true) ||
                            "#${issue.number}".contains(token, ignoreCase = true) ||
                            issue.number.toString() == token ||
                            issue.repository.contains(token, ignoreCase = true) ||
                            issue.author?.contains(token, ignoreCase = true) == true ||
                            issue.labels.any { it.contains(token, ignoreCase = true) }
                    }
            matchesLabel && matchesAuthor && matchesKeywords
        }
    return sortIssuesLocally(filtered, filter.sort)
}

internal fun filterPullRequestsLocally(
    pullRequests: List<GitHubPullRequest>,
    filter: WorkListFilter,
): List<GitHubPullRequest> {
    if (!filter.hasActiveFilters) return pullRequests
    val keywords = filter.normalizedQuery.split(' ').filter(String::isNotBlank)
    val labelFilter = filter.normalizedLabel
    val authorFilter = filter.normalizedAuthor
    val filtered =
        pullRequests.filter { pr ->
            val matchesLabel =
                labelFilter == null || pr.labels.any { it.equals(labelFilter, ignoreCase = true) }
            val matchesAuthor =
                authorFilter == null || pr.author?.equals(authorFilter, ignoreCase = true) == true
            val matchesKeywords =
                keywords.isEmpty() ||
                    keywords.all { token ->
                        pr.title.contains(token, ignoreCase = true) ||
                            "#${pr.number}".contains(token, ignoreCase = true) ||
                            pr.number.toString() == token ||
                            pr.repository.contains(token, ignoreCase = true) ||
                            pr.author?.contains(token, ignoreCase = true) == true ||
                            pr.labels.any { it.contains(token, ignoreCase = true) }
                    }
            matchesLabel && matchesAuthor && matchesKeywords
        }
    return sortPullRequestsLocally(filtered, filter.sort)
}

private fun sortIssuesLocally(
    issues: List<GitHubIssue>,
    sort: WorkItemSort,
): List<GitHubIssue> =
    when (sort) {
        WorkItemSort.DEFAULT, WorkItemSort.COMMENTS_DESC -> issues
        WorkItemSort.UPDATED_DESC -> issues.sortedWith(compareByDescending(nullsFirst()) { it.updatedAt })
        WorkItemSort.CREATED_DESC -> issues.sortedByDescending { it.number }
        WorkItemSort.CREATED_ASC -> issues.sortedBy { it.number }
    }

private fun sortPullRequestsLocally(
    pullRequests: List<GitHubPullRequest>,
    sort: WorkItemSort,
): List<GitHubPullRequest> =
    when (sort) {
        WorkItemSort.DEFAULT, WorkItemSort.COMMENTS_DESC -> pullRequests
        WorkItemSort.UPDATED_DESC -> pullRequests.sortedWith(compareByDescending(nullsFirst()) { it.updatedAt })
        WorkItemSort.CREATED_DESC -> pullRequests.sortedByDescending { it.number }
        WorkItemSort.CREATED_ASC -> pullRequests.sortedBy { it.number }
    }

internal fun parseValidatedRepositoryParts(repository: String): List<String> {
    val parts = repository.split('/')
    require(parts.size == 2 && parts.none { it.isBlank() || it == "." || it == ".." })
    return parts
}

private fun encodeQueryParameter(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

private fun encodePathSegment(value: String): String {
    val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    return encoded.replace("+", "%20")
}

private val WHITESPACE_REGEX = Regex("\\s+")

internal fun mergeDistinctSortedLabels(
    existing: List<String>,
    incoming: List<String>,
): List<String> =
    (existing + incoming)
        .map(String::trim)
        .filter(String::isNotBlank)
        .distinctBy { it.lowercase(Locale.ROOT) }
        .sortedBy { it.lowercase(Locale.ROOT) }

internal fun mergeDistinctSortedAuthors(
    existing: List<String>,
    incoming: List<String>,
): List<String> =
    (existing + incoming)
        .mapNotNull(::sanitizeAuthorLogin)
        .distinctBy { it.lowercase(Locale.ROOT) }
        .sortedBy { it.lowercase(Locale.ROOT) }
