package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

private const val HTTP_CREATED = 201
private const val HTTP_NOT_FOUND = 404

internal enum class ReactionType(
    val apiValue: String,
    val emoji: String,
    val label: String,
) {
    PLUS_ONE("+1", "\uD83D\uDC4D", "Curtir"),
    MINUS_ONE("-1", "\uD83D\uDC4E", "Não curtir"),
    LAUGH("laugh", "\uD83D\uDE04", "Rir"),
    HOORAY("hooray", "\uD83C\uDF89", "Comemorar"),
    CONFUSED("confused", "\uD83D\uDE15", "Confuso"),
    HEART("heart", "\u2764\uFE0F", "Amei"),
    ROCKET("rocket", "\uD83D\uDE80", "Foguete"),
    EYES("eyes", "\uD83D\uDC40", "Olhos"),
    ;

    companion object {
        fun fromApiValue(value: String?): ReactionType? = entries.firstOrNull { it.apiValue == value }
    }
}

internal data class CommentReactionCounts(
    val counts: Map<ReactionType, Int> = emptyMap(),
) {
    fun countFor(type: ReactionType): Int = counts[type] ?: 0

    fun nonZeroEntries(): List<Pair<ReactionType, Int>> =
        ReactionType.entries.mapNotNull { type ->
            val count = countFor(type)
            if (count > 0) type to count else null
        }

    fun withDelta(
        type: ReactionType,
        delta: Int,
    ): CommentReactionCounts {
        val next = (countFor(type) + delta).coerceAtLeast(0)
        val updated = counts.toMutableMap()
        if (next == 0) {
            updated.remove(type)
        } else {
            updated[type] = next
        }
        return CommentReactionCounts(updated)
    }

    fun withAtLeastOne(type: ReactionType): CommentReactionCounts {
        val current = countFor(type)
        return if (current >= 1) this else CommentReactionCounts(counts + (type to 1))
    }
}

internal data class CommentReaction(
    val id: Long,
    val content: ReactionType,
    val userLogin: String?,
)

internal class CommentReactionCache {
    private val lock = Any()
    private val loadedComments = HashSet<Long>()
    private val userReactionIds = HashMap<Long, MutableMap<ReactionType, Long>>()

    fun isLoaded(commentId: Long): Boolean = synchronized(lock) { commentId in loadedComments }

    fun reactionIdFor(
        commentId: Long,
        type: ReactionType,
    ): Long? = synchronized(lock) { userReactionIds[commentId]?.get(type) }

    fun userReactionsFor(commentId: Long): Set<ReactionType> =
        synchronized(lock) {
            userReactionIds[commentId]?.keys?.toSet().orEmpty()
        }

    fun recordListed(
        commentId: Long,
        currentUserLogin: String,
        reactions: List<CommentReaction>,
    ): Set<ReactionType> =
        synchronized(lock) {
            loadedComments.add(commentId)
            val map = userReactionIds.getOrPut(commentId) { LinkedHashMap() }
            map.clear()
            reactions.forEach { reaction ->
                if (reaction.userLogin.equals(currentUserLogin, ignoreCase = true)) {
                    map[reaction.content] = reaction.id
                }
            }
            map.keys.toSet()
        }

    fun put(
        commentId: Long,
        type: ReactionType,
        reactionId: Long,
    ): Set<ReactionType> =
        synchronized(lock) {
            val map = userReactionIds.getOrPut(commentId) { LinkedHashMap() }
            map[type] = reactionId
            map.keys.toSet()
        }

    fun remove(
        commentId: Long,
        type: ReactionType,
    ): Set<ReactionType> =
        synchronized(lock) {
            val map = userReactionIds[commentId]
            map?.remove(type)
            map?.keys?.toSet().orEmpty()
        }
}

internal sealed interface CommentReactionsListResult {
    data class Success(
        val reactions: List<CommentReaction>,
    ) : CommentReactionsListResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : CommentReactionsListResult

    data object Offline : CommentReactionsListResult
}

internal sealed interface CreateCommentReactionResult {
    data class Success(
        val reaction: CommentReaction,
        val created: Boolean,
    ) : CreateCommentReactionResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : CreateCommentReactionResult

    data object Offline : CreateCommentReactionResult
}

internal sealed interface DeleteCommentReactionResult {
    data object Success : DeleteCommentReactionResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : DeleteCommentReactionResult

    data object Offline : DeleteCommentReactionResult
}

internal sealed interface ToggleCommentReactionResult {
    data class Success(
        val reactions: CommentReactionCounts,
        val userReactions: Set<ReactionType>,
    ) : ToggleCommentReactionResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
    ) : ToggleCommentReactionResult

    data object Offline : ToggleCommentReactionResult
}

internal fun parseCommentReactions(json: String): List<CommentReaction> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            parseSingleCommentReaction(item)?.let(::add)
        }
    }
}

internal fun listIssueCommentReactions(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    isOffline: Boolean = false,
): CommentReactionsListResult {
    val basePath = issueCommentPath(repository, commentId)
    return when {
        isOffline -> {
            CommentReactionsListResult.Offline
        }

        basePath == null -> {
            CommentReactionsListResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            val path = "$basePath/reactions?per_page=100"
            when (val result = client.get(path, accessToken = accessToken).execute()) {
                is GitHubHttpResult.Success -> {
                    runCatching { parseCommentReactions(result.body) }.fold(
                        onSuccess = { CommentReactionsListResult.Success(it) },
                        onFailure = {
                            CommentReactionsListResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
                        },
                    )
                }

                is GitHubHttpResult.Failure -> {
                    CommentReactionsListResult.Failure(result.error, result.statusCode)
                }
            }
        }
    }
}

@Suppress("LongParameterList")
internal fun createIssueCommentReaction(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    reaction: ReactionType,
    isOffline: Boolean = false,
): CreateCommentReactionResult {
    val basePath = issueCommentPath(repository, commentId)
    return when {
        isOffline -> {
            CreateCommentReactionResult.Offline
        }

        basePath == null -> {
            CreateCommentReactionResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            val payload = "{\"content\":\"${reaction.apiValue}\"}"
            val path = "$basePath/reactions"
            when (val result = client.post(path, accessToken = accessToken, jsonBody = payload).execute()) {
                is GitHubHttpResult.Success -> {
                    val created =
                        runCatching {
                            parseSingleCommentReaction(JSONObject(result.body))
                                ?: throw IOException("Reação inválida")
                        }
                    created.fold(
                        onSuccess = {
                            CreateCommentReactionResult.Success(
                                reaction = it,
                                created = result.statusCode == HTTP_CREATED,
                            )
                        },
                        onFailure = {
                            CreateCommentReactionResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
                        },
                    )
                }

                is GitHubHttpResult.Failure -> {
                    CreateCommentReactionResult.Failure(result.error, result.statusCode)
                }
            }
        }
    }
}

@Suppress("LongParameterList")
internal fun deleteIssueCommentReaction(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    reactionId: Long,
    isOffline: Boolean = false,
): DeleteCommentReactionResult {
    val basePath = issueCommentPath(repository, commentId)
    return when {
        isOffline -> {
            DeleteCommentReactionResult.Offline
        }

        basePath == null || reactionId <= 0L -> {
            DeleteCommentReactionResult.Failure(GitHubHttpError.UNEXPECTED)
        }

        else -> {
            val path = "$basePath/reactions/$reactionId"
            when (val result = client.delete(path, accessToken = accessToken).execute()) {
                is GitHubHttpResult.Success -> DeleteCommentReactionResult.Success
                is GitHubHttpResult.Failure -> DeleteCommentReactionResult.Failure(result.error, result.statusCode)
            }
        }
    }
}

@Suppress("LongParameterList")
internal fun toggleIssueCommentReaction(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    currentUserLogin: String,
    reaction: ReactionType,
    currentCounts: CommentReactionCounts,
    cache: CommentReactionCache,
    isOffline: Boolean = false,
): ToggleCommentReactionResult {
    if (isOffline) return ToggleCommentReactionResult.Offline

    val lookup =
        resolveReactionLookup(
            client = client,
            accessToken = accessToken,
            repository = repository,
            commentId = commentId,
            currentUserLogin = currentUserLogin,
            reaction = reaction,
            currentCounts = currentCounts,
            cache = cache,
        )
    return when (lookup) {
        is ReactionLookup.Failed -> {
            lookup.result
        }

        is ReactionLookup.Found -> {
            removeCachedReaction(
                client = client,
                accessToken = accessToken,
                repository = repository,
                commentId = commentId,
                reactionId = lookup.reactionId,
                reaction = reaction,
                currentCounts = currentCounts,
                cache = cache,
            )
        }

        ReactionLookup.NotPresent -> {
            addReaction(
                client = client,
                accessToken = accessToken,
                repository = repository,
                commentId = commentId,
                reaction = reaction,
                currentCounts = currentCounts,
                cache = cache,
            )
        }
    }
}

private sealed interface ReactionLookup {
    data class Found(
        val reactionId: Long,
    ) : ReactionLookup

    data object NotPresent : ReactionLookup

    data class Failed(
        val result: ToggleCommentReactionResult,
    ) : ReactionLookup
}

@Suppress("LongParameterList")
private fun resolveReactionLookup(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    currentUserLogin: String,
    reaction: ReactionType,
    currentCounts: CommentReactionCounts,
    cache: CommentReactionCache,
): ReactionLookup {
    val cachedId = cache.reactionIdFor(commentId, reaction)
    val needsFetch = cachedId == null && !cache.isLoaded(commentId) && currentCounts.countFor(reaction) > 0
    return when {
        cachedId != null -> {
            ReactionLookup.Found(cachedId)
        }

        !needsFetch -> {
            ReactionLookup.NotPresent
        }

        else -> {
            when (
                val listResult =
                    listIssueCommentReactions(client, accessToken, repository, commentId, isOffline = false)
            ) {
                is CommentReactionsListResult.Success -> {
                    cache.recordListed(commentId, currentUserLogin, listResult.reactions)
                    cache.reactionIdFor(commentId, reaction)?.let(ReactionLookup::Found) ?: ReactionLookup.NotPresent
                }

                is CommentReactionsListResult.Failure -> {
                    ReactionLookup.Failed(ToggleCommentReactionResult.Failure(listResult.error, listResult.statusCode))
                }

                CommentReactionsListResult.Offline -> {
                    ReactionLookup.Failed(ToggleCommentReactionResult.Offline)
                }
            }
        }
    }
}

@Suppress("LongParameterList")
private fun removeCachedReaction(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    reactionId: Long,
    reaction: ReactionType,
    currentCounts: CommentReactionCounts,
    cache: CommentReactionCache,
): ToggleCommentReactionResult =
    when (val deleteResult = deleteIssueCommentReaction(client, accessToken, repository, commentId, reactionId)) {
        DeleteCommentReactionResult.Success -> {
            val userReactions = cache.remove(commentId, reaction)
            ToggleCommentReactionResult.Success(
                reactions = currentCounts.withDelta(reaction, -1),
                userReactions = userReactions,
            )
        }

        is DeleteCommentReactionResult.Failure -> {
            if (deleteResult.statusCode == HTTP_NOT_FOUND) {
                cache.remove(commentId, reaction)
            }
            ToggleCommentReactionResult.Failure(deleteResult.error, deleteResult.statusCode)
        }

        DeleteCommentReactionResult.Offline -> {
            ToggleCommentReactionResult.Offline
        }
    }

@Suppress("LongParameterList")
private fun addReaction(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    commentId: Long,
    reaction: ReactionType,
    currentCounts: CommentReactionCounts,
    cache: CommentReactionCache,
): ToggleCommentReactionResult =
    when (val createResult = createIssueCommentReaction(client, accessToken, repository, commentId, reaction)) {
        is CreateCommentReactionResult.Success -> {
            val userReactions = cache.put(commentId, reaction, createResult.reaction.id)
            val updatedCounts =
                if (createResult.created) {
                    currentCounts.withDelta(reaction, 1)
                } else {
                    currentCounts.withAtLeastOne(reaction)
                }
            ToggleCommentReactionResult.Success(
                reactions = updatedCounts,
                userReactions = userReactions,
            )
        }

        is CreateCommentReactionResult.Failure -> {
            ToggleCommentReactionResult.Failure(createResult.error, createResult.statusCode)
        }

        CreateCommentReactionResult.Offline -> {
            ToggleCommentReactionResult.Offline
        }
    }

private fun parseSingleCommentReaction(item: JSONObject): CommentReaction? {
    val rawId = item.opt("id") as? Number ?: return null
    val id = rawId.toLong()
    val validId = id > 0L && rawId.toDouble() == id.toDouble()
    val content = ReactionType.fromApiValue(item.optString("content"))
    val login =
        item
            .optJSONObject("user")
            ?.opt("login")
            ?.let { if (it is String && it.isNotBlank()) it else null }
    return if (validId && content != null) CommentReaction(id = id, content = content, userLogin = login) else null
}
