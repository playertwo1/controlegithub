package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.time.Instant

private const val API_REPO_PATH_SEGMENTS = 3

internal fun parseGitHubIssueSearch(
    json: String,
    fallbackRepository: String? = null,
): List<GitHubIssue> {
    val root = JSONObject(json)
    val items = root.optJSONArray("items") ?: throw IOException("Busca de issues inválida")
    return buildList {
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index)
            val isPullRequest = item?.has("pull_request") == true && item.opt("pull_request") != JSONObject.NULL
            if (item != null && !isPullRequest) {
                runCatching { item.toSearchGitHubIssue(fallbackRepository) }.getOrNull()?.let(::add)
            }
        }
    }
}

internal fun parseGitHubRepositoryPullRequestSearch(
    json: String,
    repository: String,
): List<GitHubPullRequest> {
    parseValidatedRepositoryParts(repository)
    val root = JSONObject(json)
    val items = root.optJSONArray("items") ?: throw IOException("Busca de pull requests inválida")
    return buildList {
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index)
            if (item != null) {
                runCatching { item.toSearchRepositoryPullRequest(repository) }.getOrNull()?.let(::add)
            }
        }
    }
}

private fun JSONObject.toSearchGitHubIssue(fallbackRepository: String?): GitHubIssue {
    val number = requirePositiveWorkInt("number")
    val title = requireNonBlankWorkString("title")
    val state =
        when (requireNonBlankWorkString("state")) {
            "open" -> GitHubIssueState.OPEN
            "closed" -> GitHubIssueState.CLOSED
            else -> throw IOException("Issue inválida")
        }
    val repository = resolveSearchRepository(fallbackRepository)
    val htmlUrl = requireNonBlankWorkString("html_url")
    val repositoryMatches = fallbackRepository == null || repository.equals(fallbackRepository, ignoreCase = true)
    val urlValid = parseTrustedGitHubHttpsUri(htmlUrl, "github.com", "/$repository/issues/$number") != null
    if (!repositoryMatches || !urlValid) {
        throw IOException("Issue inválida")
    }
    return GitHubIssue(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = optJSONObject("user")?.optionalWorkString("login")?.takeIf(String::isNotBlank),
        assignees = parseObjectStringArray("assignees", "login"),
        labels = parseObjectStringArray("labels", "name"),
        updatedAt = optionalWorkString("updated_at")?.let { runCatching { Instant.parse(it) }.getOrNull() },
    )
}

private fun JSONObject.toSearchRepositoryPullRequest(repository: String): GitHubPullRequest {
    val pullObject = requireNotNull(optJSONObject("pull_request")) { "Item não é pull request" }
    val number = requirePositiveWorkInt("number")
    val title = requireNonBlankWorkString("title")
    val rawState = requireNonBlankWorkString("state")
    val resolvedRepository = resolveSearchRepository(repository)
    val rawMergedAt = pullObject.optionalWorkString("merged_at")?.takeIf(String::isNotBlank)
    val mergedAt =
        if (rawMergedAt != null) {
            requireNotNull(runCatching { Instant.parse(rawMergedAt) }.getOrNull()) { "Pull request inválido" }
        } else {
            null
        }
    val state =
        when {
            mergedAt != null -> GitHubPullRequestState.MERGED
            rawState == "open" -> GitHubPullRequestState.OPEN
            rawState == "closed" -> GitHubPullRequestState.CLOSED
            else -> throw IOException("Pull request inválido")
        }
    val htmlUrl = requireNonBlankWorkString("html_url")
    val repoMatches = resolvedRepository.equals(repository, ignoreCase = true)
    val urlValid = parseTrustedGitHubHttpsUri(htmlUrl, "github.com", "/$repository/pull/$number") != null
    require(repoMatches && urlValid) { "Pull request inválido" }
    return GitHubPullRequest(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = optJSONObject("user")?.optionalWorkString("login")?.takeIf(String::isNotBlank),
        labels = parseObjectStringArray("labels", "name"),
        updatedAt = optionalWorkString("updated_at")?.let { runCatching { Instant.parse(it) }.getOrNull() },
    )
}

private fun JSONObject.resolveSearchRepository(fallbackRepository: String?): String {
    val fromObject = optJSONObject("repository")?.optionalWorkString("full_name")?.takeIf(String::isNotBlank)
    val fromUrl = optionalWorkString("repository_url")?.let(::parseApiRepositoryUrl)
    val resolved = fromObject ?: fromUrl ?: fallbackRepository ?: throw IOException("Repositório inválido")
    parseValidatedRepositoryParts(resolved)
    return resolved
}

private fun parseApiRepositoryUrl(rawUrl: String): String {
    val uri = requireNotNull(runCatching { URI(rawUrl) }.getOrNull()) { "URL de repositório inválida" }
    val validHost = uri.scheme == "https" && uri.host.equals("api.github.com", ignoreCase = true)
    val hasNoExtras = listOf(uri.userInfo, uri.query, uri.fragment).all { it == null } && uri.port == -1
    val segments =
        uri.path
            .orEmpty()
            .split('/')
            .drop(1)
    require(validHost && hasNoExtras && segments.size == API_REPO_PATH_SEGMENTS && segments[0] == "repos")
    val fullName = "${segments[1]}/${segments[2]}"
    require(fullName.none(Char::isWhitespace))
    parseValidatedRepositoryParts(fullName)
    return fullName
}

private fun JSONObject.requirePositiveWorkInt(key: String): Int {
    val raw = opt(key) as? Number ?: throw IOException("Número inválido")
    val longValue = raw.toLong()
    if (raw.toDouble() != longValue.toDouble() || longValue !in 1..Int.MAX_VALUE) {
        throw IOException("Número inválido")
    }
    return longValue.toInt()
}

private fun JSONObject.requireNonBlankWorkString(key: String): String {
    val value = optionalWorkString(key)?.takeIf(String::isNotBlank)
    return value ?: throw IOException("Campo obrigatório ausente")
}

private fun JSONObject.optionalWorkString(key: String): String? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> null
        is String -> value
        else -> throw IOException("Campo inválido")
    }

private fun JSONObject.parseObjectStringArray(
    key: String,
    field: String,
): List<String> {
    val raw = opt(key)
    if (raw == null || raw == JSONObject.NULL) return emptyList()
    val array = raw as? JSONArray ?: throw IOException("Lista inválida")
    return buildList {
        for (index in 0 until array.length()) {
            array
                .optJSONObject(index)
                ?.optionalWorkString(field)
                ?.takeIf(String::isNotBlank)
                ?.let(::add)
        }
    }
}
