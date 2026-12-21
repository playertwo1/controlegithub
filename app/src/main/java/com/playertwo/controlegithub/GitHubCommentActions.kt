package com.playertwo.controlegithub

import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal sealed interface UpdateCommentResult {
    data class Success(
        val comment: GitHubIssueComment,
    ) : UpdateCommentResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : UpdateCommentResult

    data object EmptyBody : UpdateCommentResult

    data object Offline : UpdateCommentResult
}

internal sealed interface DeleteCommentResult {
    data object Success : DeleteCommentResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : DeleteCommentResult

    data object Offline : DeleteCommentResult
}

internal fun canEditOrDeleteComment(
    author: String?,
    currentUserLogin: String?,
): Boolean =
    !author.isNullOrBlank() &&
        !currentUserLogin.isNullOrBlank() &&
        author.equals(currentUserLogin, ignoreCase = true)

internal fun hasUnsavedCommentEditChanges(
    originalBody: String?,
    editedBody: String,
): Boolean = editedBody.trim() != originalBody.orEmpty().trim()

internal fun commentEditDraftKey(
    account: String,
    repository: String,
    commentId: Long,
): String = markdownDraftKey(account, repository, "comment-edit-$commentId")

@Suppress("LongParameterList")
internal fun updateIssueComment(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    body: String,
    isOffline: Boolean = false,
): UpdateCommentResult {
    val trimmedBody = body.trim()
    val path = issueCommentPath(repository, commentId)
    return when {
        isOffline -> {
            UpdateCommentResult.Offline
        }

        trimmedBody.isEmpty() -> {
            UpdateCommentResult.EmptyBody
        }

        path == null -> {
            UpdateCommentResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            val payload = "{\"body\":\"${escapeJson(trimmedBody)}\"}"
            when (val result = client.patch(path, accessToken = accessToken, jsonBody = payload).execute()) {
                is GitHubHttpResult.Success -> {
                    runCatching { parseCreatedIssueComment(result.body) }.fold(
                        onSuccess = { UpdateCommentResult.Success(it) },
                        onFailure = { UpdateCommentResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode) },
                    )
                }

                is GitHubHttpResult.Failure -> {
                    UpdateCommentResult.Failure(result.error, result.statusCode)
                }
            }
        }
    }
}

internal fun deleteIssueComment(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    isOffline: Boolean = false,
): DeleteCommentResult {
    val path = issueCommentPath(repository, commentId)
    return when {
        isOffline -> {
            DeleteCommentResult.Offline
        }

        path == null -> {
            DeleteCommentResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            when (val result = client.delete(path, accessToken = accessToken).execute()) {
                is GitHubHttpResult.Success -> DeleteCommentResult.Success
                is GitHubHttpResult.Failure -> DeleteCommentResult.Failure(result.error, result.statusCode)
            }
        }
    }
}

internal fun issueCommentPath(
    repository: String,
    commentId: Long,
): String? {
    val parts = repository.trim().split('/')
    val valid = parts.size == 2 && parts.none { it.isBlank() || it.any(Char::isWhitespace) } && commentId > 0L
    return if (valid) {
        val owner = encodeCommentSegment(parts[0])
        val repo = encodeCommentSegment(parts[1])
        "/repos/$owner/$repo/issues/comments/$commentId"
    } else {
        null
    }
}

internal fun parseCommentReactionCounts(obj: JSONObject?): CommentReactionCounts {
    if (obj == null) return CommentReactionCounts()
    val counts = LinkedHashMap<ReactionType, Int>()
    ReactionType.entries.forEach { type ->
        obj.optionalPositiveReactionCount(type.apiValue)?.let { count ->
            counts[type] = count
        }
    }
    return CommentReactionCounts(counts)
}

private fun JSONObject.optionalPositiveReactionCount(key: String): Int? {
    val raw = opt(key) as? Number ?: return null
    val value = raw.toLong()
    val valid = value in 1L..Int.MAX_VALUE && raw.toDouble() == value.toDouble()
    return if (valid) value.toInt() else null
}

private fun encodeCommentSegment(value: String): String {
    val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    return encoded.replace("+", "%20")
}
