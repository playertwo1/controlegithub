package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Locale

internal enum class GitHubIssueScope(
    val queryValue: String,
    val label: String,
) {
    ASSIGNED("assigned", "Atribuídas a mim"),
    CREATED("created", "Criadas por mim"),
    ALL("all", "Todas visíveis"),
}

internal enum class GitHubIssueState(
    val queryValue: String,
    val label: String,
) {
    OPEN("open", "Abertas"),
    CLOSED("closed", "Fechadas"),
    ALL("all", "Todas"),
}

internal data class GitHubIssue(
    val number: Int,
    val title: String,
    val state: GitHubIssueState,
    val repository: String,
    val author: String?,
    val assignees: List<String>,
    val labels: List<String>,
    val updatedAt: Instant?,
) {
    val identity: String get() = "${repository.lowercase(Locale.ROOT)}/$number"
}

internal fun githubIssuesPath(
    scope: GitHubIssueScope,
    state: GitHubIssueState,
): String = "/issues?filter=${scope.queryValue}&state=${state.queryValue}&pulls=false&per_page=50"

internal fun githubRepositoryIssuesPath(
    repository: String,
    state: GitHubIssueState,
): String {
    val parts = repository.split('/')
    require(parts.size == 2 && parts.none { it.isBlank() || it == "." || it == ".." })
    return "/repos/${encodeIssueSegment(parts[0])}/${encodeIssueSegment(parts[1])}/issues?state=${state.queryValue}&per_page=50"
}

private fun encodeIssueSegment(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

internal fun parseGitHubIssues(
    json: String,
    fallbackRepository: String? = null,
): List<GitHubIssue> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw IOException("Resposta de issues inválida")
            if (item.has("pull_request") && item.opt("pull_request") != JSONObject.NULL) continue
            try {
                add(item.toGitHubIssue(fallbackRepository))
            } catch (_: Exception) {
                // O endpoint pode devolver itens removidos/inconsistentes durante a paginação.
                // Ignorar o item evita exibir metadados parciais como uma issue real.
            }
        }
    }
}

private fun JSONObject.toGitHubIssue(fallbackRepository: String? = null): GitHubIssue {
    val rawNumber = opt("number") as? Number ?: throw IOException("Issue inválida")
    val longNumber = rawNumber.toLong()
    if (rawNumber.toDouble() != longNumber.toDouble() || longNumber !in 1..Int.MAX_VALUE) {
        throw IOException("Issue inválida")
    }
    val number = longNumber.toInt()
    val title = requiredIssueString("title")
    val state =
        when (requiredIssueString("state")) {
            "open" -> GitHubIssueState.OPEN
            "closed" -> GitHubIssueState.CLOSED
            else -> throw IOException("Issue inválida")
        }
    val rawRepository = optJSONObject("repository")?.optionalIssueString("full_name")?.takeIf(String::isNotBlank)
    val repository = rawRepository ?: fallbackRepository ?: throw IOException("Issue inválida")
    if (fallbackRepository != null && !repository.equals(fallbackRepository, ignoreCase = true)) {
        throw IOException("Issue inválida")
    }
    val repositoryParts = repository.split('/')
    if (repositoryParts.size != 2 || repositoryParts.any { it.isBlank() || it.any(Char::isWhitespace) }) {
        throw IOException("Issue inválida")
    }
    validateIssueUrl(requiredIssueString("html_url"), repository, number)

    val author = optJSONObject("user")?.optionalIssueString("login")?.takeIf(String::isNotBlank)
    val assignees: List<String> =
        when (val raw = opt("assignees")) {
            null, JSONObject.NULL -> {
                emptyList()
            }

            is JSONArray -> {
                buildList<String> {
                    for (index in 0 until raw.length()) {
                        val login = raw.optJSONObject(index)?.optionalIssueString("login")?.takeIf(String::isNotBlank)
                        if (login != null) add(login)
                    }
                }
            }

            else -> {
                throw IOException("Issue inválida")
            }
        }
    val labels: List<String> =
        when (val raw = opt("labels")) {
            null, JSONObject.NULL -> {
                emptyList()
            }

            is JSONArray -> {
                buildList<String> {
                    for (index in 0 until raw.length()) {
                        val label = raw.optJSONObject(index)?.optionalIssueString("name")
                        if (!label.isNullOrBlank()) add(label)
                    }
                }
            }

            else -> {
                throw IOException("Issue inválida")
            }
        }
    val updatedAt =
        optionalIssueString("updated_at")?.let { value ->
            try {
                Instant.parse(value)
            } catch (_: Exception) {
                null
            }
        }
    return GitHubIssue(number, title, state, repository, author, assignees, labels, updatedAt)
}

private fun validateIssueUrl(
    value: String,
    repository: String,
    number: Int,
) {
    if (parseTrustedGitHubHttpsUri(value, "github.com", "/$repository/issues/$number") == null) {
        throw IOException("Issue inválida")
    }
}

private fun JSONObject.requiredIssueString(key: String): String =
    optionalIssueString(key)?.takeIf(String::isNotBlank)
        ?: throw IOException("Issue inválida")

private fun JSONObject.optionalIssueString(key: String): String? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> null
        is String -> value
        else -> throw IOException("Issue inválida")
    }

@Suppress("LongParameterList")
internal class GitHubIssuePager(
    client: GitHubHttpClient,
    accessToken: String,
    scope: GitHubIssueScope,
    state: GitHubIssueState,
    private val cacheStore: GitHubCacheStore? = null,
    private val accountLogin: String? = null,
    private val decode: (String) -> List<GitHubIssue> = { parseGitHubIssues(it) },
    private val workFilter: WorkListFilter = WorkListFilter(),
) {
    private val effectiveWorkFilter = workFilter.forIssueScope(scope)
    private val defaultPath = githubIssuesPath(scope, state)
    private val activeDecode: (String) -> List<GitHubIssue> =
        if (githubIssuesUsesSearchEndpoint(effectiveWorkFilter, scope)) {
            { parseGitHubIssueSearch(it) }
        } else {
            decode
        }
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = githubIssuesPath(scope, state, effectiveWorkFilter),
            accessToken = accessToken,
            decode = activeDecode,
            itemKey = GitHubIssue::identity,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext(): GitHubPageResult<GitHubIssue> =
        resolveOfflineFilteredPageFallback(
            result = pager.loadNext(),
            workFilter = effectiveWorkFilter,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
            defaultPath = defaultPath,
            decodeAndFilter = { payload -> filterIssuesLocally(decode(payload), effectiveWorkFilter) },
        )

    fun cancel() = pager.cancel()
}

@Suppress("LongParameterList")
internal class GitHubRepositoryIssuePager(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    state: GitHubIssueState,
    private val cacheStore: GitHubCacheStore? = null,
    private val accountLogin: String? = null,
    private val decode: (String) -> List<GitHubIssue> = { parseGitHubIssues(it, fallbackRepository = repository) },
    private val workFilter: WorkListFilter = WorkListFilter(),
) {
    private val defaultPath = githubRepositoryIssuesPath(repository, state)
    private val activeDecode: (String) -> List<GitHubIssue> =
        if (githubRepositoryIssuesUsesSearchEndpoint(workFilter)) {
            { parseGitHubIssueSearch(it, fallbackRepository = repository) }
        } else {
            decode
        }
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = githubRepositoryIssuesPath(repository, state, workFilter),
            accessToken = accessToken,
            decode = activeDecode,
            itemKey = GitHubIssue::identity,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext(): GitHubPageResult<GitHubIssue> =
        resolveOfflineFilteredPageFallback(
            result = pager.loadNext(),
            workFilter = workFilter,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
            defaultPath = defaultPath,
            decodeAndFilter = { payload -> filterIssuesLocally(decode(payload), workFilter) },
        )

    fun cancel() = pager.cancel()
}

internal sealed interface CreateIssueResult {
    data class Success(
        val issue: GitHubIssue,
    ) : CreateIssueResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : CreateIssueResult

    data object EmptyTitle : CreateIssueResult

    data object Offline : CreateIssueResult
}

internal fun parseCreatedIssue(
    json: String,
    fallbackRepository: String,
): GitHubIssue {
    val obj = JSONObject(json)
    val rawNumber = obj.opt("number") as? Number ?: throw IOException("Issue criada inválida")
    val number = rawNumber.toInt()
    val title = obj.requiredIssueString("title")
    val state =
        when (obj.requiredIssueString("state")) {
            "open" -> GitHubIssueState.OPEN
            "closed" -> GitHubIssueState.CLOSED
            else -> GitHubIssueState.OPEN
        }
    val repository =
        obj.optJSONObject("repository")?.optionalIssueString("full_name")?.takeIf(String::isNotBlank)
            ?: fallbackRepository
    val repositoryParts = repository.split('/')
    if (repositoryParts.size != 2 || repositoryParts.any { it.isBlank() || it.any(Char::isWhitespace) }) {
        throw IOException("Repositório da issue inválido")
    }
    val author = obj.optJSONObject("user")?.optionalIssueString("login")?.takeIf(String::isNotBlank)
    val assignees: List<String> =
        when (val raw = obj.opt("assignees")) {
            null, JSONObject.NULL -> {
                emptyList()
            }

            is JSONArray -> {
                buildList<String> {
                    for (index in 0 until raw.length()) {
                        val login = raw.optJSONObject(index)?.optionalIssueString("login")?.takeIf(String::isNotBlank)
                        if (login != null) add(login)
                    }
                }
            }

            else -> {
                emptyList()
            }
        }
    val labels: List<String> =
        when (val raw = obj.opt("labels")) {
            null, JSONObject.NULL -> {
                emptyList()
            }

            is JSONArray -> {
                buildList<String> {
                    for (index in 0 until raw.length()) {
                        val label = raw.optJSONObject(index)?.optionalIssueString("name")
                        if (!label.isNullOrBlank()) add(label)
                    }
                }
            }

            else -> {
                emptyList()
            }
        }
    val updatedAt =
        obj.optionalIssueString("updated_at")?.let { value ->
            try {
                Instant.parse(value)
            } catch (_: Exception) {
                null
            }
        }
    return GitHubIssue(number, title, state, repository, author, assignees, labels, updatedAt)
}

internal fun escapeJson(value: String): String =
    buildString(value.length + 8) {
        for (char in value) {
            when (char) {
                '\\' -> {
                    append("\\\\")
                }

                '"' -> {
                    append("\\\"")
                }

                '\b' -> {
                    append("\\b")
                }

                '\u000C' -> {
                    append("\\f")
                }

                '\n' -> {
                    append("\\n")
                }

                '\r' -> {
                    append("\\r")
                }

                '\t' -> {
                    append("\\t")
                }

                else -> {
                    if (char < ' ') {
                        append(String.format("\\u%04x", char.code))
                    } else {
                        append(char)
                    }
                }
            }
        }
    }

internal const val ISSUE_HTTP_UNPROCESSABLE_ENTITY = 422

@Suppress("LongParameterList", "ReturnCount")
internal fun createGitHubIssue(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    title: String,
    body: String?,
    labels: List<String> = emptyList(),
    assignees: List<String> = emptyList(),
    isOffline: Boolean = false,
): CreateIssueResult {
    if (isOffline) return CreateIssueResult.Offline

    val trimmedTitle = title.trim()
    if (trimmedTitle.isEmpty()) return CreateIssueResult.EmptyTitle

    val parts = repository.trim().split('/')
    if (parts.size != 2 || parts.any { it.isBlank() || it.any(Char::isWhitespace) }) {
        return CreateIssueResult.Failure(GitHubHttpError.UNEXPECTED)
    }

    val normalizedLabels = labels.map(String::trim).filter(String::isNotEmpty).distinct()
    val normalizedAssignees = assignees.map(String::trim).filter(String::isNotEmpty).distinct()
    val payload =
        buildString {
            append("{\"title\":\"").append(escapeJson(trimmedTitle)).append("\"")
            val trimmedBody = body?.trim()
            if (!trimmedBody.isNullOrBlank()) {
                append(",\"body\":\"").append(escapeJson(trimmedBody)).append("\"")
            }
            if (normalizedLabels.isNotEmpty()) {
                append(",\"labels\":[")
                append(normalizedLabels.joinToString(",") { "\"${escapeJson(it)}\"" })
                append("]")
            }
            if (normalizedAssignees.isNotEmpty()) {
                append(",\"assignees\":[")
                append(normalizedAssignees.joinToString(",") { "\"${escapeJson(it)}\"" })
                append("]")
            }
            append("}")
        }

    val path = "/repos/$repository/issues"
    val call = client.post(path, accessToken = accessToken, jsonBody = payload)
    return when (val result = call.execute()) {
        is GitHubHttpResult.Success -> {
            try {
                val created = parseCreatedIssue(result.body, repository)
                CreateIssueResult.Success(created)
            } catch (_: Exception) {
                CreateIssueResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }
        }

        is GitHubHttpResult.Failure -> {
            CreateIssueResult.Failure(result.error, result.statusCode)
        }
    }
}
