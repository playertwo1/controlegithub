package com.playertwo.controlegithub

import androidx.compose.runtime.saveable.Saver
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

internal const val ISSUE_METADATA_DEFAULT_MAX_PAGES = 5
private const val ISSUE_METADATA_PAGE_SIZE = 100
private const val HEX_COLOR_LENGTH = 6
private const val HEX_RADIX = 16
private const val OPAQUE_ALPHA_MASK = 0xFF000000L

internal data class GitHubRepositoryLabel(
    val name: String,
    val colorHex: String?,
    val description: String?,
)

internal data class GitHubRepositoryAssignee(
    val login: String,
    val avatarUrl: String?,
)

internal sealed interface IssueMetadataLoadResult<out T> {
    data class Loaded<T>(
        val items: List<T>,
        val hasMore: Boolean,
    ) : IssueMetadataLoadResult<T>

    data class Failed<T>(
        val message: String,
        val error: GitHubHttpError? = null,
    ) : IssueMetadataLoadResult<T>
}

internal val StringListSaver: Saver<List<String>, ArrayList<String>> =
    Saver(
        save = { ArrayList(it) },
        restore = { it.toList() },
    )

internal fun githubRepositoryLabelsPath(repository: String): String {
    val (owner, repo) = IssueMetadataSupport.validateRepository(repository)
    val encodedOwner = IssueMetadataSupport.encodeSegment(owner)
    val encodedRepo = IssueMetadataSupport.encodeSegment(repo)
    return "/repos/$encodedOwner/$encodedRepo/labels?per_page=$ISSUE_METADATA_PAGE_SIZE"
}

internal fun githubRepositoryAssigneesPath(repository: String): String {
    val (owner, repo) = IssueMetadataSupport.validateRepository(repository)
    val encodedOwner = IssueMetadataSupport.encodeSegment(owner)
    val encodedRepo = IssueMetadataSupport.encodeSegment(repo)
    return "/repos/$encodedOwner/$encodedRepo/assignees?per_page=$ISSUE_METADATA_PAGE_SIZE"
}

internal fun parseGitHubRepositoryLabels(json: String): List<GitHubRepositoryLabel> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw IOException("Resposta de rótulos inválida")
            val name = IssueMetadataSupport.optionalString(item, "name")?.trim()?.takeIf(String::isNotEmpty) ?: continue
            val color = IssueMetadataSupport.normalizeColorHex(IssueMetadataSupport.optionalString(item, "color"))
            val description =
                IssueMetadataSupport.optionalString(item, "description")?.trim()?.takeIf(String::isNotEmpty)
            add(GitHubRepositoryLabel(name = name, colorHex = color, description = description))
        }
    }
}

internal fun parseGitHubRepositoryAssignees(json: String): List<GitHubRepositoryAssignee> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw IOException("Resposta de responsáveis inválida")
            val login =
                IssueMetadataSupport.optionalString(item, "login")?.trim()?.takeIf(String::isNotEmpty) ?: continue
            val avatarUrl =
                IssueMetadataSupport.optionalString(item, "avatar_url")?.trim()?.takeIf(String::isNotEmpty)
            add(GitHubRepositoryAssignee(login = login, avatarUrl = avatarUrl))
        }
    }
}

internal fun filterRepositoryLabels(
    labels: List<GitHubRepositoryLabel>,
    query: String,
): List<GitHubRepositoryLabel> {
    val trimmed = query.trim()
    return if (trimmed.isEmpty()) {
        labels
    } else {
        labels.filter { label ->
            label.name.contains(trimmed, ignoreCase = true) ||
                label.description?.contains(trimmed, ignoreCase = true) == true
        }
    }
}

internal fun filterRepositoryAssignees(
    assignees: List<GitHubRepositoryAssignee>,
    query: String,
): List<GitHubRepositoryAssignee> {
    val trimmed = query.trim().removePrefix("@").trim()
    return if (trimmed.isEmpty()) {
        assignees
    } else {
        assignees.filter { it.login.contains(trimmed, ignoreCase = true) }
    }
}

internal fun toggleMetadataSelection(
    current: List<String>,
    value: String,
): List<String> {
    val normalized = value.trim()
    val exists = normalized.isNotEmpty() && current.any { it.equals(normalized, ignoreCase = true) }
    return when {
        normalized.isEmpty() -> current
        exists -> current.filterNot { it.equals(normalized, ignoreCase = true) }
        else -> current + normalized
    }
}

internal fun parseLabelColorArgb(colorHex: String?): Long? =
    IssueMetadataSupport
        .normalizeColorHex(colorHex)
        ?.toLongOrNull(HEX_RADIX)
        ?.let { OPAQUE_ALPHA_MASK or it }

internal class GitHubRepositoryLabelPager(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
) {
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = githubRepositoryLabelsPath(repository),
            accessToken = accessToken,
            decode = ::parseGitHubRepositoryLabels,
            itemKey = { it.name.lowercase(Locale.ROOT) },
        )

    fun loadNext(): GitHubPageResult<GitHubRepositoryLabel> = pager.loadNext()

    fun loadAll(
        maxPages: Int = ISSUE_METADATA_DEFAULT_MAX_PAGES,
    ): IssueMetadataLoadResult<GitHubRepositoryLabel> {
        val result = IssueMetadataSupport.loadBoundedPages(pager, maxPages)
        return result
    }

    fun cancel() = pager.cancel()
}

internal class GitHubRepositoryAssigneePager(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
) {
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = githubRepositoryAssigneesPath(repository),
            accessToken = accessToken,
            decode = ::parseGitHubRepositoryAssignees,
            itemKey = { it.login.lowercase(Locale.ROOT) },
        )

    fun loadNext(): GitHubPageResult<GitHubRepositoryAssignee> = pager.loadNext()

    fun loadAll(
        maxPages: Int = ISSUE_METADATA_DEFAULT_MAX_PAGES,
    ): IssueMetadataLoadResult<GitHubRepositoryAssignee> {
        val result = IssueMetadataSupport.loadBoundedPages(pager, maxPages)
        return result
    }

    fun cancel() = pager.cancel()
}

private object IssueMetadataSupport {
    fun <T> loadBoundedPages(
        pager: GitHubPaginator<T>,
        maxPages: Int,
    ): IssueMetadataLoadResult<T> {
        require(maxPages > 0)
        var pagesLoaded = 0
        var outcome: IssueMetadataLoadResult<T>? = null
        while (pagesLoaded < maxPages && outcome == null) {
            when (val page = pager.loadNext()) {
                is GitHubPageResult.Loaded -> {
                    pagesLoaded++
                    if (!page.hasNext || pagesLoaded >= maxPages) {
                        outcome = IssueMetadataLoadResult.Loaded(items = page.items, hasMore = page.hasNext)
                    }
                }

                is GitHubPageResult.RateLimited -> {
                    outcome =
                        IssueMetadataLoadResult.Failed(
                            message = GitHubHttpError.RATE_LIMITED.userMessage,
                            error = GitHubHttpError.RATE_LIMITED,
                        )
                }

                is GitHubPageResult.Failed -> {
                    outcome = IssueMetadataLoadResult.Failed(message = page.message, error = page.error)
                }
            }
        }
        return outcome ?: IssueMetadataLoadResult.Loaded(emptyList(), hasMore = false)
    }

    fun validateRepository(repository: String): Pair<String, String> {
        val parts = repository.trim().split('/')
        val validParts =
            parts.size == 2 &&
                parts.none { it.isBlank() || it == "." || it == ".." || it.any(Char::isWhitespace) }
        require(validParts) {
            "Repositório inválido: $repository"
        }
        return parts[0] to parts[1]
    }

    fun encodeSegment(value: String): String {
        val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
        return encoded.replace("+", "%20")
    }

    fun normalizeColorHex(raw: String?): String? {
        val cleaned = raw?.trim()?.removePrefix("#")?.lowercase(Locale.ROOT)
        val isValid =
            cleaned != null &&
                cleaned.length == HEX_COLOR_LENGTH &&
                cleaned.all { it in '0'..'9' || it in 'a'..'f' }
        return if (isValid) cleaned else null
    }

    fun optionalString(
        obj: JSONObject,
        key: String,
    ): String? =
        when (val value = obj.opt(key)) {
            null, JSONObject.NULL -> null
            is String -> value
            else -> throw IOException("Metadados de issue inválidos")
        }
}
