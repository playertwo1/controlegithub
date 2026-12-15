package com.playertwo.controlegithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.Base64

internal data class GitHubRepositoryDetail(
    val id: Long,
    val fullName: String,
    val description: String?,
    val visibility: String?,
    val defaultBranch: String?,
    val stars: Long?,
    val forks: Long?,
    val openIssuesAndPullRequests: Long?,
    val pushedAt: Instant?,
    val archived: Boolean = false,
    val sizeKb: Long? = null,
    val confirmedEmpty: Boolean = false,
)

internal sealed interface GitHubReadmeResult {
    data class Found(
        val text: String,
    ) : GitHubReadmeResult

    data object Missing : GitHubReadmeResult

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubReadmeResult
}

internal sealed interface GitHubRepositoryDetailResult {
    data class Loaded(
        val detail: GitHubRepositoryDetail,
        val readme: GitHubReadmeResult,
        val isOfflineCache: Boolean = false,
        val cachedAtMillis: Long? = null,
    ) : GitHubRepositoryDetailResult

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubRepositoryDetailResult
}

internal fun GitHubRepository.toFallbackDetail(): GitHubRepositoryDetail =
    GitHubRepositoryDetail(
        id = id,
        fullName = fullName,
        description = description,
        visibility = if (isPrivate) "private" else "public",
        defaultBranch = null,
        stars = stars.toLong(),
        forks = null,
        openIssuesAndPullRequests = openIssues?.toLong(),
        pushedAt = pushedAt,
        archived = archived,
        sizeKb = sizeKb,
        confirmedEmpty = confirmedEmpty,
    )

internal class GitHubRepositoryDetailLoader(
    private val client: GitHubHttpClient,
    private val accessToken: String,
    private val cacheStore: GitHubCacheStore? = null,
    private val accountLogin: String? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    suspend fun load(repository: GitHubRepository): GitHubRepositoryDetailResult =
        withContext(Dispatchers.IO) {
            val route = repositoryRoute(repository.owner, repository.name)
            val cachedRepo = readCache(route)
            val repoOutcome = loadMetadata(repository, route, cachedRepo)
            if (repoOutcome is RepoLoadOutcome.Failed) {
                return@withContext GitHubRepositoryDetailResult.Failed(
                    repoOutcome.error,
                    repoOutcome.retryAtEpochMillis,
                )
            }
            val loadedRepo = repoOutcome as RepoLoadOutcome.Success
            val readmePath = readmeRoute(route, loadedRepo.detail.defaultBranch)
            val cachedReadme = readCache(readmePath) ?: readCache("$route/readme")
            if (loadedRepo.isOfflineCache) {
                val offlineReadme =
                    cachedReadme?.let { entry ->
                        runCatching { GitHubReadmeResult.Found(parseGitHubReadme(entry.payload)) }.getOrNull()
                    } ?: GitHubReadmeResult.Failed(GitHubHttpError.NETWORK)
                return@withContext GitHubRepositoryDetailResult.Loaded(
                    detail = loadedRepo.detail,
                    readme = offlineReadme,
                    isOfflineCache = true,
                    cachedAtMillis = loadedRepo.cachedAtMillis,
                )
            }

            coroutineScope {
                val emptyProbeDeferred =
                    if (isEmptyRepositoryCandidate(loadedRepo.detail.archived, loadedRepo.detail.sizeKb)) {
                        async {
                            val probe =
                                confirmRepositoryEmpty(
                                    client,
                                    accessToken,
                                    repository.owner,
                                    repository.name,
                                )
                            probe.status == RepositoryEmptyStatus.EMPTY
                        }
                    } else {
                        null
                    }
                val readmeDeferred = async { loadReadme(readmePath, cachedReadme) }

                val confirmedEmpty = emptyProbeDeferred?.await() ?: false
                val resolvedMetadata =
                    if (confirmedEmpty) loadedRepo.detail.copy(confirmedEmpty = true) else loadedRepo.detail
                val readmeOutcome = readmeDeferred.await()
                GitHubRepositoryDetailResult.Loaded(
                    detail = resolvedMetadata,
                    readme = readmeOutcome.readme,
                    isOfflineCache = readmeOutcome.isOfflineCache,
                    cachedAtMillis = readmeOutcome.cachedAtMillis,
                )
            }
        }

    private fun loadMetadata(
        repository: GitHubRepository,
        route: String,
        cached: CachedResponse?,
    ): RepoLoadOutcome =
        when (val response = client.get(route, accessToken, ifNoneMatch = cached?.etag).execute()) {
            is GitHubHttpResult.Failure -> {
                if (response.error == GitHubHttpError.NETWORK && cached != null) {
                    val parsed = parseAndValidateMetadata(cached.payload, repository)
                    if (parsed != null) {
                        RepoLoadOutcome.Success(parsed, isOfflineCache = true, cachedAtMillis = cached.createdAtMillis)
                    } else {
                        RepoLoadOutcome.Failed(response.error, response.retryAtEpochMillis)
                    }
                } else {
                    RepoLoadOutcome.Failed(response.error, response.retryAtEpochMillis)
                }
            }

            is GitHubHttpResult.Success -> {
                handleMetadataSuccess(repository, route, cached, response, allowUnconditionalRetry = true)
            }
        }

    private fun handleMetadataSuccess(
        repository: GitHubRepository,
        route: String,
        cached: CachedResponse?,
        response: GitHubHttpResult.Success,
        allowUnconditionalRetry: Boolean,
    ): RepoLoadOutcome =
        if (response.statusCode == HTTP_NOT_MODIFIED) {
            val cachedDetail = cached?.let { parseAndValidateMetadata(it.payload, repository) }
            when {
                cached != null && cachedDetail != null -> {
                    val etag = response.headers.etag ?: cached.etag
                    accountLogin?.let { login -> cacheStore?.updateTimestamp(login, route, nowMillis(), etag = etag) }
                    RepoLoadOutcome.Success(cachedDetail, isOfflineCache = false, cachedAtMillis = null)
                }

                allowUnconditionalRetry -> {
                    when (val fresh = client.get(route, accessToken, ifNoneMatch = null).execute()) {
                        is GitHubHttpResult.Success -> {
                            handleMetadataSuccess(
                                repository,
                                route,
                                cached,
                                fresh,
                                allowUnconditionalRetry = false,
                            )
                        }

                        is GitHubHttpResult.Failure -> {
                            RepoLoadOutcome.Failed(fresh.error, fresh.retryAtEpochMillis)
                        }
                    }
                }

                else -> {
                    RepoLoadOutcome.Failed(GitHubHttpError.UNEXPECTED)
                }
            }
        } else {
            val parsed = parseAndValidateMetadata(response.body, repository)
            if (parsed == null) {
                RepoLoadOutcome.Failed(GitHubHttpError.UNEXPECTED)
            } else {
                accountLogin?.let { login ->
                    cacheStore?.put(
                        login,
                        route,
                        response.body,
                        response.statusCode,
                        etag = response.headers.etag,
                    )
                }
                RepoLoadOutcome.Success(parsed, isOfflineCache = false, cachedAtMillis = null)
            }
        }

    private fun loadReadme(
        readmePath: String,
        cached: CachedResponse?,
    ): ReadmeLoadOutcome =
        when (val response = client.get(readmePath, accessToken, ifNoneMatch = cached?.etag).execute()) {
            is GitHubHttpResult.Success -> {
                handleReadmeSuccess(readmePath, cached, response, allowUnconditionalRetry = true)
            }

            is GitHubHttpResult.Failure -> {
                when {
                    response.statusCode == 404 -> {
                        ReadmeLoadOutcome(GitHubReadmeResult.Missing)
                    }

                    response.error == GitHubHttpError.NETWORK && cached != null -> {
                        val parsed = runCatching { parseGitHubReadme(cached.payload) }.getOrNull()
                        if (parsed != null) {
                            ReadmeLoadOutcome(
                                readme = GitHubReadmeResult.Found(parsed),
                                isOfflineCache = true,
                                cachedAtMillis = cached.createdAtMillis,
                            )
                        } else {
                            ReadmeLoadOutcome(GitHubReadmeResult.Failed(response.error, response.retryAtEpochMillis))
                        }
                    }

                    else -> {
                        ReadmeLoadOutcome(GitHubReadmeResult.Failed(response.error, response.retryAtEpochMillis))
                    }
                }
            }
        }

    private fun handleReadmeSuccess(
        readmePath: String,
        cached: CachedResponse?,
        response: GitHubHttpResult.Success,
        allowUnconditionalRetry: Boolean,
    ): ReadmeLoadOutcome =
        if (response.statusCode == HTTP_NOT_MODIFIED) {
            val cachedText = cached?.let { runCatching { parseGitHubReadme(it.payload) }.getOrNull() }
            when {
                cached != null && cachedText != null -> {
                    val etag = response.headers.etag ?: cached.etag
                    accountLogin?.let { login ->
                        cacheStore?.updateTimestamp(login, readmePath, nowMillis(), etag = etag)
                    }
                    ReadmeLoadOutcome(GitHubReadmeResult.Found(cachedText))
                }

                allowUnconditionalRetry -> {
                    when (val fresh = client.get(readmePath, accessToken, ifNoneMatch = null).execute()) {
                        is GitHubHttpResult.Success -> {
                            handleReadmeSuccess(
                                readmePath,
                                cached,
                                fresh,
                                allowUnconditionalRetry = false,
                            )
                        }

                        is GitHubHttpResult.Failure -> {
                            ReadmeLoadOutcome(GitHubReadmeResult.Failed(fresh.error, fresh.retryAtEpochMillis))
                        }
                    }
                }

                else -> {
                    ReadmeLoadOutcome(GitHubReadmeResult.Failed(GitHubHttpError.UNEXPECTED))
                }
            }
        } else {
            val text = runCatching { parseGitHubReadme(response.body) }.getOrNull()
            if (text == null) {
                ReadmeLoadOutcome(GitHubReadmeResult.Failed(GitHubHttpError.UNEXPECTED))
            } else {
                accountLogin?.let { login ->
                    cacheStore?.put(
                        login,
                        readmePath,
                        response.body,
                        response.statusCode,
                        etag = response.headers.etag,
                    )
                }
                ReadmeLoadOutcome(GitHubReadmeResult.Found(text))
            }
        }

    private fun parseAndValidateMetadata(
        body: String,
        repository: GitHubRepository,
    ): GitHubRepositoryDetail? =
        runCatching { parseGitHubRepositoryDetail(body) }
            .getOrNull()
            ?.takeIf { metadata ->
                val idMatches =
                    repository.id == UNRESOLVED_GITHUB_REPOSITORY_ID || metadata.id == repository.id
                idMatches && metadata.fullName.equals(repository.fullName, ignoreCase = true)
            }

    private fun readCache(key: String): CachedResponse? {
        val login = accountLogin ?: return null
        return cacheStore?.get(login, key)
    }

    private fun repositoryRoute(
        owner: String,
        name: String,
    ) = "/repos/${encodePathSegment(owner)}/${encodePathSegment(name)}"

    private fun readmeRoute(
        repoRoute: String,
        defaultBranch: String?,
    ) = "$repoRoute/readme" + defaultBranch?.let { "?ref=${encodePathSegment(it)}" }.orEmpty()

    private fun encodePathSegment(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private sealed interface RepoLoadOutcome {
        data class Success(
            val detail: GitHubRepositoryDetail,
            val isOfflineCache: Boolean,
            val cachedAtMillis: Long?,
        ) : RepoLoadOutcome

        data class Failed(
            val error: GitHubHttpError,
            val retryAtEpochMillis: Long? = null,
        ) : RepoLoadOutcome
    }

    private data class ReadmeLoadOutcome(
        val readme: GitHubReadmeResult,
        val isOfflineCache: Boolean = false,
        val cachedAtMillis: Long? = null,
    )

    private companion object {
        const val HTTP_NOT_MODIFIED = 304
    }
}

internal fun parseGitHubRepositoryDetail(json: String): GitHubRepositoryDetail {
    val repository = JSONObject(json)
    val id = repository.requiredNonNegativeLong("id")
    val name = repository.requiredString("name")
    val fullName = repository.requiredString("full_name")
    val owner =
        repository.optJSONObject("owner")?.requiredString("login")
            ?: throw IOException("Resposta de repositório inválida")
    if (!fullName.equals("$owner/$name", ignoreCase = true)) {
        throw IOException("Resposta de repositório inválida")
    }

    val isPrivate =
        repository.opt("private") as? Boolean
            ?: throw IOException("Resposta de repositório inválida")
    val visibility =
        repository
            .optionalString("visibility")
            ?.lowercase()
            ?.takeIf { it in setOf("public", "private", "internal") }
            ?: if (isPrivate) "private" else "public"
    val pushedAt =
        repository.optionalString("pushed_at")?.let { value ->
            try {
                Instant.parse(value)
            } catch (_: DateTimeParseException) {
                null
            }
        }

    return GitHubRepositoryDetail(
        id = id,
        fullName = fullName,
        description = repository.optionalString("description"),
        visibility = visibility,
        defaultBranch = repository.optionalString("default_branch")?.takeIf(String::isNotBlank),
        stars = repository.optionalNonNegativeLong("stargazers_count"),
        forks = repository.optionalNonNegativeLong("forks_count"),
        openIssuesAndPullRequests = repository.optionalNonNegativeLong("open_issues_count"),
        pushedAt = pushedAt,
        archived = repository.opt("archived") as? Boolean ?: false,
        sizeKb = repository.lenientNonNegativeLong("size"),
    )
}

internal fun parseGitHubReadme(json: String): String {
    val readme = JSONObject(json)
    if (readme.optString("encoding") != "base64") throw IOException("Formato de README inválido")
    val encoded = readme.opt("content") as? String ?: throw IOException("README inválido")
    val bytes =
        try {
            Base64.getDecoder().decode(encoded.filterNot(Char::isWhitespace))
        } catch (_: IllegalArgumentException) {
            throw IOException("README inválido")
        }
    return try {
        StandardCharsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Exception) {
        throw IOException("README inválido")
    }
}

private fun JSONObject.requiredString(key: String): String =
    (opt(key) as? String)?.takeIf(String::isNotBlank)
        ?: throw IOException("Resposta de repositório inválida")

private fun JSONObject.optionalString(key: String): String? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> null
        is String -> value
        else -> throw IOException("Resposta de repositório inválida")
    }

private fun JSONObject.requiredNonNegativeLong(key: String): Long = optionalNonNegativeLong(key) ?: throw IOException("Resposta de repositório inválida")

private fun JSONObject.optionalNonNegativeLong(key: String): Long? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> {
            null
        }

        is Number -> {
            value.toLong().takeIf { it >= 0 && value.toDouble() == it.toDouble() }
                ?: throw IOException("Resposta de repositório inválida")
        }

        else -> {
            throw IOException("Resposta de repositório inválida")
        }
    }

private fun JSONObject.lenientNonNegativeLong(key: String): Long? =
    when (val value = opt(key)) {
        is Number -> value.toLong().takeIf { it >= 0L && value.toDouble() == it.toDouble() }
        else -> null
    }
