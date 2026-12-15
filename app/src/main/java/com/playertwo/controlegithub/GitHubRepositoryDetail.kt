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
    ) : GitHubRepositoryDetailResult

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubRepositoryDetailResult
}

internal class GitHubRepositoryDetailLoader(
    private val client: GitHubHttpClient,
    private val accessToken: String,
) {
    suspend fun load(repository: GitHubRepository): GitHubRepositoryDetailResult =
        withContext(Dispatchers.IO) {
            val route = repositoryRoute(repository.owner, repository.name)
            val metadata =
                when (val outcome = fetchMetadata(route, repository)) {
                    is MetadataOutcome.Failed -> return@withContext outcome.result
                    is MetadataOutcome.Loaded -> outcome.detail
                }
            val readmePath =
                "$route/readme" +
                    metadata.defaultBranch
                        ?.let {
                            "?ref=${encodePathSegment(it)}"
                        }.orEmpty()

            coroutineScope {
                val emptyProbeDeferred =
                    if (isEmptyRepositoryCandidate(metadata.archived, metadata.sizeKb)) {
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
                val readmeDeferred = async { fetchReadme(readmePath) }

                val confirmedEmpty = emptyProbeDeferred?.await() ?: false
                val resolvedMetadata =
                    if (confirmedEmpty) metadata.copy(confirmedEmpty = true) else metadata
                GitHubRepositoryDetailResult.Loaded(resolvedMetadata, readmeDeferred.await())
            }
        }

    private sealed interface MetadataOutcome {
        data class Loaded(
            val detail: GitHubRepositoryDetail,
        ) : MetadataOutcome

        data class Failed(
            val result: GitHubRepositoryDetailResult.Failed,
        ) : MetadataOutcome
    }

    private fun fetchMetadata(
        route: String,
        repository: GitHubRepository,
    ): MetadataOutcome =
        when (val response = client.get(route, accessToken).execute()) {
            is GitHubHttpResult.Failure -> {
                MetadataOutcome.Failed(
                    GitHubRepositoryDetailResult.Failed(
                        response.error,
                        response.retryAtEpochMillis,
                    ),
                )
            }

            is GitHubHttpResult.Success -> {
                val parsed =
                    try {
                        parseGitHubRepositoryDetail(response.body)
                    } catch (_: Exception) {
                        null
                    }
                val idMatches =
                    parsed != null &&
                        (repository.id == UNRESOLVED_GITHUB_REPOSITORY_ID || parsed.id == repository.id)
                val nameMatches =
                    parsed != null && parsed.fullName.equals(repository.fullName, ignoreCase = true)
                if (parsed != null && idMatches && nameMatches) {
                    MetadataOutcome.Loaded(parsed)
                } else {
                    MetadataOutcome.Failed(
                        GitHubRepositoryDetailResult.Failed(GitHubHttpError.UNEXPECTED),
                    )
                }
            }
        }

    private fun fetchReadme(readmePath: String): GitHubReadmeResult =
        when (val response = client.get(readmePath, accessToken).execute()) {
            is GitHubHttpResult.Success -> {
                try {
                    GitHubReadmeResult.Found(parseGitHubReadme(response.body))
                } catch (_: Exception) {
                    GitHubReadmeResult.Failed(GitHubHttpError.UNEXPECTED)
                }
            }

            is GitHubHttpResult.Failure -> {
                when (response.statusCode) {
                    404 -> GitHubReadmeResult.Missing
                    else -> GitHubReadmeResult.Failed(response.error, response.retryAtEpochMillis)
                }
            }
        }

    private fun repositoryRoute(
        owner: String,
        name: String,
    ) = "/repos/${encodePathSegment(owner)}/${encodePathSegment(name)}"

    private fun encodePathSegment(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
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
