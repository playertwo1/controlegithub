package com.playertwo.controlegithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal data class GitHubRepositorySocialState(
    val starred: Boolean,
    val watching: Boolean,
)

internal sealed interface GitHubRepositorySocialResult {
    data class Loaded(
        val state: GitHubRepositorySocialState,
    ) : GitHubRepositorySocialResult

    data class Failed(
        val error: GitHubHttpError,
        val message: String = error.userMessage,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubRepositorySocialResult
}

internal class GitHubRepositorySocialClient(
    private val client: GitHubHttpClient,
    private val accessToken: String,
) {
    suspend fun loadState(
        owner: String,
        repo: String,
    ): GitHubRepositorySocialResult =
        withContext(Dispatchers.IO) {
            if (!isValidSegment(owner) || !isValidSegment(repo)) {
                return@withContext GitHubRepositorySocialResult.Failed(GitHubHttpError.UNEXPECTED)
            }
            val starPath = starredPath(owner, repo)
            val subPath = subscriptionPath(owner, repo)
            val (starResponse, subResponse) =
                coroutineScope {
                    val starDeferred =
                        async { client.get(starPath, accessToken = accessToken).execute() }
                    val subDeferred =
                        async { client.get(subPath, accessToken = accessToken).execute() }
                    starDeferred.await() to subDeferred.await()
                }
            val starred =
                when (val outcome = parseStarredResponse(starResponse)) {
                    is FlagOutcome.Failed -> return@withContext outcome.result
                    is FlagOutcome.Value -> outcome.value
                }
            val watching =
                when (val outcome = parseSubscriptionResponse(subResponse)) {
                    is FlagOutcome.Failed -> return@withContext outcome.result
                    is FlagOutcome.Value -> outcome.value
                }
            GitHubRepositorySocialResult.Loaded(
                GitHubRepositorySocialState(starred = starred, watching = watching),
            )
        }

    private sealed interface FlagOutcome {
        data class Value(
            val value: Boolean,
        ) : FlagOutcome

        data class Failed(
            val result: GitHubRepositorySocialResult.Failed,
        ) : FlagOutcome
    }

    private fun parseStarredResponse(response: GitHubHttpResult): FlagOutcome =
        when (response) {
            is GitHubHttpResult.Success -> {
                FlagOutcome.Value(response.statusCode in 200..299)
            }

            is GitHubHttpResult.Failure -> {
                when (response.statusCode) {
                    404 -> {
                        FlagOutcome.Value(false)
                    }

                    else -> {
                        FlagOutcome.Failed(
                            GitHubRepositorySocialResult.Failed(
                                error = response.error,
                                message = response.error.userMessage,
                                retryAtEpochMillis = response.retryAtEpochMillis,
                            ),
                        )
                    }
                }
            }
        }

    private fun parseSubscriptionResponse(response: GitHubHttpResult): FlagOutcome =
        when (response) {
            is GitHubHttpResult.Success -> {
                when (response.statusCode) {
                    204 -> {
                        FlagOutcome.Value(true)
                    }

                    else -> {
                        try {
                            FlagOutcome.Value(parseSubscribedFlag(response.body))
                        } catch (_: Exception) {
                            FlagOutcome.Failed(
                                GitHubRepositorySocialResult.Failed(GitHubHttpError.UNEXPECTED),
                            )
                        }
                    }
                }
            }

            is GitHubHttpResult.Failure -> {
                when (response.statusCode) {
                    404 -> {
                        FlagOutcome.Value(false)
                    }

                    else -> {
                        FlagOutcome.Failed(
                            GitHubRepositorySocialResult.Failed(
                                error = response.error,
                                message = response.error.userMessage,
                                retryAtEpochMillis = response.retryAtEpochMillis,
                            ),
                        )
                    }
                }
            }
        }

    fun setStarred(
        owner: String,
        repo: String,
        targetStarred: Boolean,
        currentWatching: Boolean = false,
    ): GitHubRepositorySocialResult {
        if (!isValidSegment(owner) || !isValidSegment(repo)) {
            return GitHubRepositorySocialResult.Failed(GitHubHttpError.UNEXPECTED)
        }
        val path = starredPath(owner, repo)
        val call =
            if (targetStarred) {
                client.put(path, accessToken = accessToken)
            } else {
                client.delete(path, accessToken = accessToken)
            }
        return when (val response = call.execute()) {
            is GitHubHttpResult.Success -> {
                GitHubRepositorySocialResult.Loaded(
                    GitHubRepositorySocialState(starred = targetStarred, watching = currentWatching),
                )
            }

            is GitHubHttpResult.Failure -> {
                GitHubRepositorySocialResult.Failed(
                    error = response.error,
                    message = response.error.userMessage,
                    retryAtEpochMillis = response.retryAtEpochMillis,
                )
            }
        }
    }

    fun setWatching(
        owner: String,
        repo: String,
        targetWatching: Boolean,
        currentStarred: Boolean = false,
    ): GitHubRepositorySocialResult {
        if (!isValidSegment(owner) || !isValidSegment(repo)) {
            return GitHubRepositorySocialResult.Failed(GitHubHttpError.UNEXPECTED)
        }
        val path = subscriptionPath(owner, repo)
        val call =
            if (targetWatching) {
                client.put(path, accessToken = accessToken, jsonBody = """{"subscribed":true}""")
            } else {
                client.delete(path, accessToken = accessToken)
            }
        return when (val response = call.execute()) {
            is GitHubHttpResult.Success -> {
                val watching =
                    if (!targetWatching || response.statusCode == 204 || response.body.isBlank()) {
                        targetWatching
                    } else {
                        try {
                            parseSubscribedFlag(response.body)
                        } catch (_: Exception) {
                            return GitHubRepositorySocialResult.Failed(GitHubHttpError.UNEXPECTED)
                        }
                    }
                GitHubRepositorySocialResult.Loaded(
                    GitHubRepositorySocialState(starred = currentStarred, watching = watching),
                )
            }

            is GitHubHttpResult.Failure -> {
                GitHubRepositorySocialResult.Failed(
                    error = response.error,
                    message = response.error.userMessage,
                    retryAtEpochMillis = response.retryAtEpochMillis,
                )
            }
        }
    }

    private fun starredPath(
        owner: String,
        repo: String,
    ): String = "/user/starred/${encodeSegment(owner)}/${encodeSegment(repo)}"

    private fun subscriptionPath(
        owner: String,
        repo: String,
    ): String = "/repos/${encodeSegment(owner)}/${encodeSegment(repo)}/subscription"

    private fun encodeSegment(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun isValidSegment(segment: String): Boolean = segment.isNotBlank() && segment != "." && segment != ".." && SAFE_SEGMENT.matches(segment)

    private fun parseSubscribedFlag(json: String): Boolean {
        val root = JSONObject(json)
        val ignored = root.optBoolean("ignored", false)
        if (ignored) return false
        return when (val raw = root.opt("subscribed")) {
            is Boolean -> raw
            else -> throw IllegalArgumentException("Campo subscribed ausente")
        }
    }

    private companion object {
        val SAFE_SEGMENT = Regex("^[A-Za-z0-9_.-]+$")
    }
}
