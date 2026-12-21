package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val COMMITS_PER_PAGE = 30
private const val SHORT_SHA_LENGTH = 7
private const val HTTP_CONFLICT_EMPTY_REPO = 409
private const val COMMIT_MILLIS_PER_MINUTE = 60_000L
private const val COMMIT_MILLIS_PER_HOUR = 3_600_000L
private const val COMMIT_MILLIS_PER_DAY = 86_400_000L
private const val COMMIT_RELATIVE_DAY_LIMIT = 7L
private val COMMIT_SHA_REGEX = Regex("^[0-9a-fA-F]{7,40}$")

internal data class GitHubCommitVerification(
    val verified: Boolean,
    val reason: String?,
)

internal data class GitHubCommitParent(
    val sha: String,
) {
    val shortSha: String
        get() = sha.take(SHORT_SHA_LENGTH)
}

internal data class GitHubCommitSummary(
    val sha: String,
    val message: String,
    val authorName: String?,
    val authorLogin: String?,
    val committedAt: Instant?,
    val verification: GitHubCommitVerification? = null,
    val parentShas: List<String> = emptyList(),
) {
    val shortSha: String
        get() = sha.take(SHORT_SHA_LENGTH)

    val headline: String
        get() =
            message
                .lineSequence()
                .firstOrNull()
                ?.trim()
                .orEmpty()
                .ifEmpty { "(sem mensagem)" }

    val displayAuthor: String
        get() =
            authorLogin?.takeIf(String::isNotBlank)?.let { "@$it" }
                ?: authorName?.takeIf(String::isNotBlank)
                ?: "Autor indisponível"
}

internal data class GitHubCommitStats(
    val additions: Int,
    val deletions: Int,
    val total: Int,
)

internal data class GitHubCommitFile(
    val filename: String,
    val previousFilename: String?,
    val status: String,
    val additions: Int,
    val deletions: Int,
    val changes: Int,
    val patch: String?,
)

internal data class GitHubCommitDetail(
    val sha: String,
    val message: String,
    val authorName: String?,
    val authorLogin: String?,
    val committedAt: Instant?,
    val verification: GitHubCommitVerification? = null,
    val parents: List<GitHubCommitParent> = emptyList(),
    val stats: GitHubCommitStats? = null,
    val files: List<GitHubCommitFile> = emptyList(),
) {
    val shortSha: String
        get() = sha.take(SHORT_SHA_LENGTH)

    val headline: String
        get() =
            message
                .lineSequence()
                .firstOrNull()
                ?.trim()
                .orEmpty()
                .ifEmpty { "(sem mensagem)" }

    val messageBody: String?
        get() =
            message
                .replace("\r\n", "\n")
                .substringAfter('\n', missingDelimiterValue = "")
                .trim()
                .takeIf(String::isNotEmpty)

    val displayAuthor: String
        get() =
            authorLogin?.takeIf(String::isNotBlank)?.let { "@$it" }
                ?: authorName?.takeIf(String::isNotBlank)
                ?: "Autor indisponível"
}

internal data class GitHubCommitsQuery(
    val owner: String,
    val name: String,
    val ref: String?,
)

internal sealed interface GitHubCommitDetailResult {
    data class Loaded(
        val detail: GitHubCommitDetail,
    ) : GitHubCommitDetailResult

    data object Unauthorized : GitHubCommitDetailResult

    data class RateLimited(
        val retryAtEpochMillis: Long,
    ) : GitHubCommitDetailResult

    data class Failed(
        val message: String,
        val error: GitHubHttpError? = null,
    ) : GitHubCommitDetailResult
}

internal fun githubCommitsPath(
    owner: String,
    name: String,
    ref: String?,
    perPage: Int = COMMITS_PER_PAGE,
): String {
    val cleanOwner = encodeCommitSegment(owner)
    val cleanName = encodeCommitSegment(name)
    val refQuery =
        ref
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { "sha=${encodeCommitSegment(it)}&" }
            .orEmpty()
    return "/repos/$cleanOwner/$cleanName/commits?${refQuery}per_page=$perPage"
}

internal fun githubCommitDetailPath(
    owner: String,
    name: String,
    sha: String,
): String {
    val cleanSha = sha.trim()
    require(COMMIT_SHA_REGEX.matches(cleanSha)) { "SHA de commit inválido" }
    val cleanOwner = encodeCommitSegment(owner)
    val cleanName = encodeCommitSegment(name)
    return "/repos/$cleanOwner/$cleanName/commits/${cleanSha.lowercase(Locale.ROOT)}"
}

internal fun parseGitHubCommits(json: String): List<GitHubCommitSummary> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: throw IOException("Commit inválido")
            add(parseCommitSummaryObject(item))
        }
    }
}

internal fun parseGitHubCommitDetail(json: String): GitHubCommitDetail {
    val item = JSONObject(json)
    val summary = parseCommitSummaryObject(item)
    val statsObj = item.optJSONObject("stats")
    val stats =
        statsObj?.let {
            GitHubCommitStats(
                additions = it.optInt("additions", 0).coerceAtLeast(0),
                deletions = it.optInt("deletions", 0).coerceAtLeast(0),
                total = it.optInt("total", 0).coerceAtLeast(0),
            )
        }
    val filesArray = item.optJSONArray("files")
    val files =
        buildList {
            if (filesArray != null) {
                for (index in 0 until filesArray.length()) {
                    val fileObj = filesArray.optJSONObject(index)
                    val filename = fileObj?.optString("filename")?.trim().orEmpty()
                    if (fileObj != null && filename.isNotEmpty()) {
                        add(
                            GitHubCommitFile(
                                filename = filename,
                                previousFilename = fileObj.optCommitString("previous_filename"),
                                status = fileObj.optCommitString("status") ?: "modified",
                                additions = fileObj.optInt("additions", 0).coerceAtLeast(0),
                                deletions = fileObj.optInt("deletions", 0).coerceAtLeast(0),
                                changes = fileObj.optInt("changes", 0).coerceAtLeast(0),
                                patch = if (fileObj.isNull("patch")) null else fileObj.optString("patch"),
                            ),
                        )
                    }
                }
            }
        }
    return GitHubCommitDetail(
        sha = summary.sha,
        message = summary.message,
        authorName = summary.authorName,
        authorLogin = summary.authorLogin,
        committedAt = summary.committedAt,
        verification = summary.verification,
        parents = summary.parentShas.map(::GitHubCommitParent),
        stats = stats,
        files = files,
    )
}

internal fun loadGitHubCommitDetail(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    sha: String,
): GitHubCommitDetailResult {
    val path =
        try {
            githubCommitDetailPath(owner, name, sha)
        } catch (_: IllegalArgumentException) {
            return GitHubCommitDetailResult.Failed("Identificador de commit inválido.")
        }
    return when (val response = client.get(path, accessToken).execute()) {
        is GitHubHttpResult.Success -> {
            runCatching { GitHubCommitDetailResult.Loaded(parseGitHubCommitDetail(response.body)) }
                .getOrElse { GitHubCommitDetailResult.Failed("Não foi possível interpretar os detalhes do commit.") }
        }

        is GitHubHttpResult.Failure -> {
            when (response.error) {
                GitHubHttpError.UNAUTHORIZED -> {
                    GitHubCommitDetailResult.Unauthorized
                }

                GitHubHttpError.RATE_LIMITED -> {
                    GitHubCommitDetailResult.RateLimited(response.retryAtEpochMillis ?: Long.MAX_VALUE)
                }

                else -> {
                    GitHubCommitDetailResult.Failed(response.error.userMessage, response.error)
                }
            }
        }
    }
}

internal class GitHubCommitsPager(
    client: GitHubHttpClient,
    accessToken: String,
    query: GitHubCommitsQuery,
    cacheStore: GitHubCacheStore? = null,
    accountLogin: String? = null,
) {
    private val paginator =
        GitHubPaginator(
            client = client,
            firstPath = githubCommitsPath(query.owner, query.name, query.ref),
            accessToken = accessToken,
            decode = ::parseGitHubCommits,
            itemKey = { it.sha },
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext(): PagedFetchResult<GitHubCommitSummary> =
        when (val result = paginator.loadNext()) {
            is GitHubPageResult.Failed -> {
                if (result.statusCode == HTTP_CONFLICT_EMPTY_REPO && result.items.isEmpty()) {
                    PagedFetchResult.Loaded(items = emptyList(), hasNext = false)
                } else {
                    result.toPagedFetchResult()
                }
            }

            else -> {
                result.toPagedFetchResult()
            }
        }

    fun cancel() = paginator.cancel()
}

internal fun formatCommitRelativeTime(
    instant: Instant?,
    nowMillis: Long = System.currentTimeMillis(),
): String? {
    val target = instant ?: return null
    val elapsedMillis = (nowMillis - target.toEpochMilli()).coerceAtLeast(0L)
    val days = elapsedMillis / COMMIT_MILLIS_PER_DAY
    return when {
        elapsedMillis < COMMIT_MILLIS_PER_MINUTE -> "agora"
        elapsedMillis < COMMIT_MILLIS_PER_HOUR -> "há ${elapsedMillis / COMMIT_MILLIS_PER_MINUTE} min"
        elapsedMillis < COMMIT_MILLIS_PER_DAY -> "há ${elapsedMillis / COMMIT_MILLIS_PER_HOUR} h"
        days < COMMIT_RELATIVE_DAY_LIMIT -> "há $days d"
        else -> DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault()).format(target)
    }
}

internal fun commitFileStatusLabel(status: String): String =
    when (status.lowercase(Locale.ROOT)) {
        "added" -> "Adicionado"
        "removed" -> "Removido"
        "renamed" -> "Renomeado"
        "copied" -> "Copiado"
        "changed" -> "Alterado"
        else -> "Modificado"
    }

private fun parseCommitSummaryObject(item: JSONObject): GitHubCommitSummary {
    val sha = item.optCommitString("sha") ?: throw IOException("SHA ausente")
    val commitObj = item.optJSONObject("commit") ?: throw IOException("Dados do commit ausentes")
    val message = if (commitObj.isNull("message")) "" else commitObj.optString("message")
    val commitAuthor = commitObj.optJSONObject("author")
    val commitCommitter = commitObj.optJSONObject("committer")
    val authorLogin = item.optJSONObject("author")?.optCommitString("login")
    val authorName = commitAuthor?.optCommitString("name") ?: commitCommitter?.optCommitString("name")
    val rawDate = commitAuthor?.optCommitString("date") ?: commitCommitter?.optCommitString("date")
    val committedAt = rawDate?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val verificationObj = commitObj.optJSONObject("verification")
    val verification =
        verificationObj?.let {
            GitHubCommitVerification(
                verified = it.optBoolean("verified", false),
                reason = it.optCommitString("reason"),
            )
        }
    val parentsArray = item.optJSONArray("parents")
    val parentShas =
        buildList {
            if (parentsArray != null) {
                for (index in 0 until parentsArray.length()) {
                    val parentSha = parentsArray.optJSONObject(index)?.optCommitString("sha")
                    if (parentSha != null) add(parentSha)
                }
            }
        }
    return GitHubCommitSummary(
        sha = sha,
        message = message,
        authorName = authorName,
        authorLogin = authorLogin,
        committedAt = committedAt,
        verification = verification,
        parentShas = parentShas,
    )
}

private fun JSONObject.optCommitString(key: String): String? {
    val raw = if (isNull(key)) null else optString(key).trim()
    return raw?.takeIf(String::isNotEmpty)
}

private fun encodeCommitSegment(value: String): String {
    val encoded = URLEncoder.encode(value.trim(), StandardCharsets.UTF_8.name())
    return encoded.replace("+", "%20")
}
