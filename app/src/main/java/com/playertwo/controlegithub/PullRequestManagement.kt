package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale

private const val MANAGEMENT_HTTP_FORBIDDEN = 403
private const val MANAGEMENT_HTTP_UNPROCESSABLE = 422

internal data class EditPullRequestRequest(
    val repository: String,
    val pullNumber: Int,
    val title: String,
    val body: String?,
)

internal sealed interface EditPullRequestResult {
    data class Success(
        val detail: GitHubPullRequestDetail,
    ) : EditPullRequestResult

    data object EmptyTitle : EditPullRequestResult

    data object Offline : EditPullRequestResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : EditPullRequestResult
}

internal data class PullRequestDraftToggleRequest(
    val repository: String,
    val pullNumber: Int,
    val nodeId: String?,
    val markReady: Boolean,
)

internal sealed interface PullRequestDraftToggleResult {
    data class Success(
        val detail: GitHubPullRequestDetail,
    ) : PullRequestDraftToggleResult

    data object MissingNodeId : PullRequestDraftToggleResult

    data object Offline : PullRequestDraftToggleResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : PullRequestDraftToggleResult
}

internal data class UpdatePullRequestReviewersRequest(
    val repository: String,
    val pullNumber: Int,
    val currentReviewers: List<String>,
    val selectedReviewers: List<String>,
)

internal data class ReviewerDiff(
    val toAdd: List<String>,
    val toRemove: List<String>,
)

internal sealed interface UpdatePullRequestReviewersResult {
    data class Success(
        val detail: GitHubPullRequestDetail,
    ) : UpdatePullRequestReviewersResult

    data object NoChanges : UpdatePullRequestReviewersResult

    data object Offline : UpdatePullRequestReviewersResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : UpdatePullRequestReviewersResult
}

internal fun editPullRequest(
    client: GitHubHttpClient,
    accessToken: String,
    request: EditPullRequestRequest,
    isOffline: Boolean = false,
): EditPullRequestResult {
    val trimmedTitle = request.title.trim()
    val segments = PullRequestManagementSupport.validRepoSegments(request.repository)
    return when {
        isOffline -> EditPullRequestResult.Offline
        trimmedTitle.isEmpty() -> EditPullRequestResult.EmptyTitle
        segments == null || request.pullNumber <= 0 -> EditPullRequestResult.Failure(GitHubHttpError.UNEXPECTED)
        else -> PullRequestManagementSupport.executeEdit(client, accessToken, segments, request, trimmedTitle)
    }
}

internal fun editPullRequestErrorMessage(
    error: GitHubHttpError,
    statusCode: Int?,
): String =
    when (statusCode) {
        MANAGEMENT_HTTP_FORBIDDEN -> "Você não tem permissão para editar este pull request."
        MANAGEMENT_HTTP_UNPROCESSABLE -> "Não foi possível salvar as alterações deste pull request."
        else -> error.userMessage
    }

internal fun togglePullRequestDraft(
    client: GitHubHttpClient,
    accessToken: String,
    request: PullRequestDraftToggleRequest,
    currentDetail: GitHubPullRequestDetail,
    isOffline: Boolean = false,
): PullRequestDraftToggleResult {
    val nodeId = request.nodeId?.trim()?.takeIf(String::isNotEmpty)
    val segments = PullRequestManagementSupport.validRepoSegments(request.repository)
    return when {
        isOffline -> {
            PullRequestDraftToggleResult.Offline
        }

        nodeId == null -> {
            PullRequestDraftToggleResult.MissingNodeId
        }

        segments == null || request.pullNumber <= 0 -> {
            PullRequestDraftToggleResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            val ctx =
                DraftToggleContext(
                    client = client,
                    accessToken = accessToken,
                    segments = segments,
                    request = request,
                    currentDetail = currentDetail,
                )
            PullRequestManagementSupport.executeDraftToggle(ctx, nodeId)
        }
    }
}

internal fun togglePullRequestDraftErrorMessage(
    error: GitHubHttpError,
    statusCode: Int?,
): String =
    when (statusCode) {
        MANAGEMENT_HTTP_FORBIDDEN -> "Você não tem permissão para alterar o status de rascunho deste pull request."
        MANAGEMENT_HTTP_UNPROCESSABLE -> "Não foi possível alterar o status de rascunho deste pull request."
        else -> error.userMessage
    }

internal fun computeReviewerDiff(
    currentReviewers: List<String>,
    selectedReviewers: List<String>,
): ReviewerDiff {
    val normalizedCurrent =
        currentReviewers
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinctBy { it.lowercase(Locale.ROOT) }
    val normalizedSelected =
        selectedReviewers
            .map(String::trim)
            .filter(String::isNotEmpty)
            .distinctBy { it.lowercase(Locale.ROOT) }
    val currentKeys = normalizedCurrent.map { it.lowercase(Locale.ROOT) }.toSet()
    val selectedKeys = normalizedSelected.map { it.lowercase(Locale.ROOT) }.toSet()
    return ReviewerDiff(
        toAdd = normalizedSelected.filter { it.lowercase(Locale.ROOT) !in currentKeys },
        toRemove = normalizedCurrent.filter { it.lowercase(Locale.ROOT) !in selectedKeys },
    )
}

internal fun updatePullRequestReviewers(
    client: GitHubHttpClient,
    accessToken: String,
    request: UpdatePullRequestReviewersRequest,
    isOffline: Boolean = false,
): UpdatePullRequestReviewersResult {
    val segments = PullRequestManagementSupport.validRepoSegments(request.repository)
    val diff = computeReviewerDiff(request.currentReviewers, request.selectedReviewers)
    return when {
        isOffline -> {
            UpdatePullRequestReviewersResult.Offline
        }

        segments == null || request.pullNumber <= 0 -> {
            UpdatePullRequestReviewersResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        diff.toAdd.isEmpty() && diff.toRemove.isEmpty() -> {
            UpdatePullRequestReviewersResult.NoChanges
        }

        else -> {
            PullRequestManagementSupport.executeReviewersUpdate(client, accessToken, segments, request, diff)
        }
    }
}

internal fun updatePullRequestReviewersErrorMessage(
    error: GitHubHttpError,
    statusCode: Int?,
): String =
    when (statusCode) {
        MANAGEMENT_HTTP_FORBIDDEN -> {
            "Você não tem permissão para alterar revisores deste pull request."
        }

        MANAGEMENT_HTTP_UNPROCESSABLE -> {
            "Não foi possível atualizar os revisores. Verifique se os usuários são colaboradores do repositório."
        }

        else -> {
            error.userMessage
        }
    }

internal fun buildReviewerCandidates(
    collaborators: List<String>,
    currentReviewers: List<String>,
    participants: List<String>,
    author: String?,
): List<String> {
    val authorKey = author?.trim()?.lowercase(Locale.ROOT)
    val seen = linkedSetOf<String>()
    return (currentReviewers + collaborators + participants)
        .map(String::trim)
        .filter { login ->
            val key = login.lowercase(Locale.ROOT)
            login.isNotEmpty() && key != authorKey && seen.add(key)
        }
}

private data class DraftToggleContext(
    val client: GitHubHttpClient,
    val accessToken: String,
    val segments: Pair<String, String>,
    val request: PullRequestDraftToggleRequest,
    val currentDetail: GitHubPullRequestDetail,
)

private object PullRequestManagementSupport {
    private const val READY_FOR_REVIEW_MUTATION =
        "mutation(\$pullRequestId: ID!) { " +
            "markPullRequestReadyForReview(input: { pullRequestId: \$pullRequestId }) { " +
            "pullRequest { id isDraft } } }"
    private const val CONVERT_TO_DRAFT_MUTATION =
        "mutation(\$pullRequestId: ID!) { " +
            "convertPullRequestToDraft(input: { pullRequestId: \$pullRequestId }) { " +
            "pullRequest { id isDraft } } }"

    fun validRepoSegments(repository: String): Pair<String, String>? {
        val parts = repository.trim().split('/')
        val invalid =
            parts.size != 2 ||
                parts.any { it.isBlank() || it == "." || it == ".." || it.any(Char::isWhitespace) }
        return if (invalid) null else parts[0] to parts[1]
    }

    fun encodeSegment(value: String): String {
        val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
        return encoded.replace("+", "%20")
    }

    fun pullPath(
        segments: Pair<String, String>,
        pullNumber: Int,
    ): String {
        val owner = encodeSegment(segments.first)
        val repo = encodeSegment(segments.second)
        return "/repos/$owner/$repo/pulls/$pullNumber"
    }

    fun executeEdit(
        client: GitHubHttpClient,
        accessToken: String,
        segments: Pair<String, String>,
        request: EditPullRequestRequest,
        trimmedTitle: String,
    ): EditPullRequestResult {
        val payload =
            JSONObject()
                .put("title", trimmedTitle)
                .put("body", request.body?.trim().orEmpty())
                .toString()
        val path = pullPath(segments, request.pullNumber)
        return when (val result = client.patch(path, accessToken = accessToken, jsonBody = payload).execute()) {
            is GitHubHttpResult.Success -> {
                runCatching {
                    parseGitHubPullRequestDetail(result.body, request.repository.trim(), request.pullNumber)
                }.fold(
                    onSuccess = { EditPullRequestResult.Success(it) },
                    onFailure = { EditPullRequestResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode) },
                )
            }

            is GitHubHttpResult.Failure -> {
                EditPullRequestResult.Failure(result.error, result.statusCode)
            }
        }
    }

    fun executeDraftToggle(
        ctx: DraftToggleContext,
        nodeId: String,
    ): PullRequestDraftToggleResult {
        val query = if (ctx.request.markReady) READY_FOR_REVIEW_MUTATION else CONVERT_TO_DRAFT_MUTATION
        val payload =
            JSONObject()
                .put("query", query)
                .put("variables", JSONObject().put("pullRequestId", nodeId))
                .toString()
        val call = ctx.client.post("/graphql", accessToken = ctx.accessToken, jsonBody = payload)
        return when (val result = call.execute()) {
            is GitHubHttpResult.Success -> handleDraftGraphQlResponse(ctx, result)
            is GitHubHttpResult.Failure -> PullRequestDraftToggleResult.Failure(result.error, result.statusCode)
        }
    }

    private fun handleDraftGraphQlResponse(
        ctx: DraftToggleContext,
        result: GitHubHttpResult.Success,
    ): PullRequestDraftToggleResult {
        val parsed = runCatching { JSONObject(result.body) }.getOrNull()
        val errors = parsed?.optJSONArray("errors")
        val fieldName = if (ctx.request.markReady) "markPullRequestReadyForReview" else "convertPullRequestToDraft"
        val prNode = parsed?.optJSONObject("data")?.optJSONObject(fieldName)?.optJSONObject("pullRequest")
        return when {
            parsed == null -> {
                PullRequestDraftToggleResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }

            errors != null && errors.length() > 0 -> {
                mapGraphQlError(errors)
            }

            prNode == null -> {
                PullRequestDraftToggleResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
            }

            else -> {
                val updatedDraft = prNode.optBoolean("isDraft", !ctx.request.markReady)
                val refreshed =
                    refreshDetailAfterToggle(ctx)
                        ?: ctx.currentDetail.copy(draft = updatedDraft)
                PullRequestDraftToggleResult.Success(refreshed)
            }
        }
    }

    private fun mapGraphQlError(errors: JSONArray): PullRequestDraftToggleResult.Failure {
        var forbidden = false
        for (index in 0 until errors.length()) {
            val err = errors.optJSONObject(index) ?: continue
            val type = err.optString("type")
            val message = err.optString("message")
            if (type.equals("FORBIDDEN", ignoreCase = true) ||
                message.contains("permission", ignoreCase = true) ||
                message.contains("forbidden", ignoreCase = true)
            ) {
                forbidden = true
            }
        }
        return if (forbidden) {
            PullRequestDraftToggleResult.Failure(GitHubHttpError.FORBIDDEN, MANAGEMENT_HTTP_FORBIDDEN)
        } else {
            PullRequestDraftToggleResult.Failure(GitHubHttpError.UNEXPECTED, MANAGEMENT_HTTP_UNPROCESSABLE)
        }
    }

    private fun refreshDetailAfterToggle(ctx: DraftToggleContext): GitHubPullRequestDetail? {
        val path = pullPath(ctx.segments, ctx.request.pullNumber)
        val response =
            ctx.client.get(path, accessToken = ctx.accessToken).execute() as? GitHubHttpResult.Success
                ?: return null
        return runCatching {
            parseGitHubPullRequestDetail(response.body, ctx.request.repository.trim(), ctx.request.pullNumber)
        }.getOrNull()
    }

    fun executeReviewersUpdate(
        client: GitHubHttpClient,
        accessToken: String,
        segments: Pair<String, String>,
        request: UpdatePullRequestReviewersRequest,
        diff: ReviewerDiff,
    ): UpdatePullRequestReviewersResult {
        val path = "${pullPath(segments, request.pullNumber)}/requested_reviewers"
        var latestDetail: GitHubPullRequestDetail? = null
        var failure: UpdatePullRequestReviewersResult.Failure? = null

        if (diff.toAdd.isNotEmpty()) {
            val payload = JSONObject().put("reviewers", JSONArray(diff.toAdd)).toString()
            when (val res = parseReviewerMutation(client.post(path, accessToken, payload).execute(), request)) {
                is UpdatePullRequestReviewersResult.Success -> latestDetail = res.detail
                is UpdatePullRequestReviewersResult.Failure -> failure = res
                else -> Unit
            }
        }
        if (failure == null && diff.toRemove.isNotEmpty()) {
            val payload = JSONObject().put("reviewers", JSONArray(diff.toRemove)).toString()
            when (val res = parseReviewerMutation(client.delete(path, accessToken, payload).execute(), request)) {
                is UpdatePullRequestReviewersResult.Success -> latestDetail = res.detail
                is UpdatePullRequestReviewersResult.Failure -> failure = res
                else -> Unit
            }
        }

        return when {
            failure != null -> failure
            latestDetail != null -> UpdatePullRequestReviewersResult.Success(latestDetail)
            else -> UpdatePullRequestReviewersResult.Failure(GitHubHttpError.UNEXPECTED)
        }
    }

    private fun parseReviewerMutation(
        result: GitHubHttpResult,
        request: UpdatePullRequestReviewersRequest,
    ): UpdatePullRequestReviewersResult =
        when (result) {
            is GitHubHttpResult.Success -> {
                runCatching {
                    parseGitHubPullRequestDetail(result.body, request.repository.trim(), request.pullNumber)
                }.fold(
                    onSuccess = { UpdatePullRequestReviewersResult.Success(it) },
                    onFailure = {
                        UpdatePullRequestReviewersResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
                    },
                )
            }

            is GitHubHttpResult.Failure -> {
                UpdatePullRequestReviewersResult.Failure(result.error, result.statusCode)
            }
        }
}
