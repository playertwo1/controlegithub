package com.playertwo.controlegithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

private const val PAGE_SIZE = 100
private const val MAX_PAGES = 10
private const val CALCULATING_RETRIES = 2
private val repositoryPattern = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
private val commitPattern = Regex("[0-9a-f]{40}|[0-9a-f]{64}")

internal sealed interface MergeReadinessResult {
    data class Loaded(
        val snapshot: MergeReadinessSnapshot,
    ) : MergeReadinessResult

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : MergeReadinessResult
}

/** Lê um PR ao abrir a folha ou o detalhe: dados do PR, regras da base e quantos commits faltam. */
internal class MergeReadinessLoader(
    private val client: GitHubHttpClient,
    private val cacheStore: GitHubCacheStore? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val calculatingDelayMillis: Long = 1_500,
) {
    private fun cacheKey(
        repository: String,
        number: Int,
    ) = "graphql:merge-readiness:$repository#$number"

    suspend fun cached(
        login: String,
        repository: String,
        number: Int,
    ): MergeReadinessSnapshot? =
        withContext(Dispatchers.IO) {
            val entry = cacheStore?.get(login, cacheKey(repository, number)) ?: return@withContext null
            try {
                parseMergeReadiness(entry.payload, Instant.ofEpochMilli(entry.createdAtMillis), fromCache = true)
            } catch (_: JSONException) {
                null
            }
        }

    suspend fun load(
        login: String,
        accessToken: String,
        repository: String,
        number: Int,
    ): MergeReadinessResult =
        withContext(Dispatchers.IO) {
            try {
                var result = read(login, accessToken, repository, number)
                // O GitHub só calcula o conflito quando alguém pergunta: a primeira resposta costuma vir desconhecida.
                repeat(CALCULATING_RETRIES) {
                    if (!result.isCalculating()) return@repeat
                    delay(calculatingDelayMillis)
                    result = read(login, accessToken, repository, number)
                }
                result
            } catch (_: JSONException) {
                MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
            } catch (stopped: StoppedReadingException) {
                stopped.failure
            }
        }

    private class StoppedReadingException(
        val failure: MergeReadinessResult.Failed,
    ) : Exception()

    private fun MergeReadinessResult.isCalculating() =
        this is MergeReadinessResult.Loaded &&
            snapshot.verdict.problems.any { it.reason == MergeReason.CONFLICT_UNKNOWN }

    /** Leitura complementar: falhar só deixa o dado desconhecido, menos sem sessão ou sem cota. */
    private suspend fun readOptional(
        accessToken: String,
        path: String,
    ): String? =
        when (val response = client.get(path, accessToken).await()) {
            is GitHubHttpResult.Success -> {
                response.body
            }

            is GitHubHttpResult.Failure -> {
                if (response.error in setOf(GitHubHttpError.UNAUTHORIZED, GitHubHttpError.RATE_LIMITED)) {
                    val failure = MergeReadinessResult.Failed(response.error, response.retryAtEpochMillis)
                    throw StoppedReadingException(failure)
                }
                null
            }
        }

    @Suppress("ReturnCount")
    private suspend fun read(
        login: String,
        accessToken: String,
        repository: String,
        number: Int,
    ): MergeReadinessResult {
        if (!repositoryPattern.matches(repository) || number <= 0) {
            return MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
        }
        val payload =
            when (val pages = readPullRequest(accessToken, repository, number)) {
                is PullRequestPages.Failed -> return pages.failure
                is PullRequestPages.Read -> pages.payload
            }
        val pullRequest = payload.getJSONObject("pullRequest")
        val base = pullRequest.text("baseRefName")
        val head = pullRequest.text("headRefOid")?.takeIf(commitPattern::matches)
        if (base == null || head == null) return MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
        payload.put("rules", readRules(accessToken, repository, base) ?: JSONObject.NULL)
        payload.put("behindBy", readBehindBy(accessToken, repository, base, head) ?: JSONObject.NULL)

        val fetchedAt = nowMillis()
        val snapshot =
            parseMergeReadiness(payload.toString(), Instant.ofEpochMilli(fetchedAt))
                ?: return MergeReadinessResult.Failed(GitHubHttpError.UNEXPECTED)
        cacheStore?.put(login, cacheKey(repository, number), payload.toString())
        return MergeReadinessResult.Loaded(snapshot)
    }

    private sealed interface PullRequestPages {
        data class Read(
            val payload: JSONObject,
        ) : PullRequestPages

        data class Failed(
            val failure: MergeReadinessResult.Failed,
        ) : PullRequestPages
    }

    @Suppress("ReturnCount")
    private suspend fun readPullRequest(
        accessToken: String,
        repository: String,
        number: Int,
    ): PullRequestPages {
        val contexts = JSONArray()
        var first: JSONObject? = null
        var settings: JSONObject? = null
        var complete = true
        var cursor: String? = null
        var pages = 0
        do {
            val variables =
                JSONObject()
                    .put("owner", repository.substringBefore('/'))
                    .put("name", repository.substringAfter('/'))
                    .put("number", number)
                    .put("after", cursor ?: JSONObject.NULL)
            val body = JSONObject().put("query", MERGE_READINESS_QUERY).put("variables", variables).toString()
            val root =
                when (val response = client.post("/graphql", accessToken, body).await()) {
                    is GitHubHttpResult.Failure -> {
                        val failure = MergeReadinessResult.Failed(response.error, response.retryAtEpochMillis)
                        return PullRequestPages.Failed(failure)
                    }

                    is GitHubHttpResult.Success -> {
                        JSONObject(response.body)
                    }
                }
            val errors = root.optJSONArray("errors").objects()
            val repositoryNode = root.optJSONObject("data")?.optJSONObject("repository")
            val node = repositoryNode?.optJSONObject("pullRequest")
            if (node == null) return PullRequestPages.Failed(MergeReadinessResult.Failed(graphQlFailure(errors)))
            val page = node.checkContexts()
            val head = node.text("headRefOid")
            // Um push no meio da leitura mistura checks de commits diferentes.
            val firstHead = (first ?: node).text("headRefOid")
            val sameCommit = head == node.lastCommit()?.text("oid") && head == firstHead
            complete = complete && errors.isEmpty() && sameCommit
            if (first == null) {
                first = node
                repositoryNode.remove("pullRequest")
                settings = repositoryNode
            }
            page?.optJSONArray("nodes").objects().forEach(contexts::put)
            cursor = page?.optJSONObject("pageInfo")?.takeIf { it.optBoolean("hasNextPage") }?.text("endCursor")
            pages++
        } while (cursor != null && pages < MAX_PAGES)
        return PullRequestPages.Read(
            JSONObject()
                .put("pullRequest", first)
                .put("repository", settings)
                .put("contexts", contexts)
                .put("complete", complete && cursor == null),
        )
    }

    private fun graphQlFailure(errors: List<JSONObject>): GitHubHttpError {
        val types = errors.map { it.optString("type") }
        return when {
            "RATE_LIMITED" in types -> GitHubHttpError.RATE_LIMITED
            "NOT_FOUND" in types -> GitHubHttpError.NOT_FOUND
            "FORBIDDEN" in types -> GitHubHttpError.FORBIDDEN
            else -> GitHubHttpError.UNEXPECTED
        }
    }

    /** Regras ativas da base; null quando qualquer página falha, porque uma lista parcial esconderia exigências. */
    @Suppress("ReturnCount")
    private suspend fun readRules(
        accessToken: String,
        repository: String,
        base: String,
    ): JSONArray? {
        val rules = JSONArray()
        for (page in 1..MAX_PAGES) {
            val path = "/repos/$repository/rules/branches/${encodeSegment(base)}?per_page=$PAGE_SIZE&page=$page"
            val items = JSONArray(readOptional(accessToken, path) ?: return null)
            for (index in 0 until items.length()) rules.put(items.getJSONObject(index))
            if (items.length() < PAGE_SIZE) return rules
        }
        return null
    }

    private suspend fun readBehindBy(
        accessToken: String,
        repository: String,
        base: String,
        head: String,
    ): Int? {
        val path = "/repos/$repository/compare/${encodeSegment(base)}...$head?per_page=1"
        val comparison = readOptional(accessToken, path) ?: return null
        return (JSONObject(comparison).opt("behind_by") as? Number)?.toInt()
    }
}
