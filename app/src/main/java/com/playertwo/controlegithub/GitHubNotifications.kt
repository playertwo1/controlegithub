package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.time.Instant
import java.time.temporal.ChronoUnit

internal data class GitHubNotification(
    val id: String,
    val unread: Boolean,
    val reason: String,
    val title: String?,
    val subjectType: String?,
    val repositoryId: Long,
    val repositoryFullName: String,
    val updatedAt: Instant?,
    val subjectApiUrl: String?,
)

internal sealed interface GitHubNotificationDestination {
    data class Issue(
        val repository: String,
        val number: Int,
    ) : GitHubNotificationDestination

    data class PullRequest(
        val repository: String,
        val number: Int,
    ) : GitHubNotificationDestination

    data class Release(
        val repository: String,
        val releaseId: Long,
    ) : GitHubNotificationDestination

    data class Repository(
        val repository: String,
    ) : GitHubNotificationDestination

    data object Unavailable : GitHubNotificationDestination
}

internal fun parseGitHubNotifications(json: String): List<GitHubNotification> =
    try {
        val items = JSONArray(json)
        List(items.length()) { index ->
            val item = items.optJSONObject(index) ?: throw IOException("Notificação inválida")
            val repository = item.optJSONObject("repository") ?: throw IOException("Notificação inválida")
            val subject =
                when (val raw = item.opt("subject")) {
                    null, JSONObject.NULL -> JSONObject()
                    is JSONObject -> raw
                    else -> throw IOException("Notificação inválida")
                }
            val id = item.requiredNotificationId()
            val unread = item.opt("unread") as? Boolean ?: throw IOException("Notificação inválida")
            val reason = item.requiredNotificationCode("reason")
            val repositoryId = repository.requiredPositiveLong("id")
            val repositoryFullName = repository.requiredRepositoryFullName()
            val updatedAt =
                item.optionalNotificationString("updated_at")?.let { value ->
                    runCatching { Instant.parse(value) }.getOrNull()
                }
            GitHubNotification(
                id = id,
                unread = unread,
                reason = reason,
                title = subject.optionalNotificationString("title")?.take(200),
                subjectType = subject.optionalNotificationCode("type"),
                repositoryId = repositoryId,
                repositoryFullName = repositoryFullName,
                updatedAt = updatedAt,
                subjectApiUrl = subject.optionalNotificationString("url")?.takeIf { it.length <= 2_048 },
            )
        }
    } catch (error: Exception) {
        if (error is IOException) throw error
        throw IOException("Resposta de notificações inválida", error)
    }

internal fun notificationRepository(item: GitHubNotification): GitHubRepository? {
    if (item.repositoryId <= 0 || !REPOSITORY_NAME.matches(item.repositoryFullName)) {
        return null
    }
    val parts = item.repositoryFullName.split('/', limit = 2)
    if (parts.size != 2) return null
    return GitHubRepository(
        id = item.repositoryId,
        name = parts[1],
        fullName = item.repositoryFullName,
        owner = parts[0],
        isPrivate = false,
        description = null,
        language = null,
        stars = 0,
    )
}

internal fun notificationDestination(item: GitHubNotification): GitHubNotificationDestination {
    val repo = notificationRepository(item) ?: return GitHubNotificationDestination.Unavailable
    if (item.subjectType == "Release") {
        val releaseId = parseTrustedReleaseId(item)
        return if (releaseId != null) {
            GitHubNotificationDestination.Release(repo.fullName, releaseId)
        } else {
            GitHubNotificationDestination.Repository(repo.fullName)
        }
    }
    if (item.subjectType != "Issue" && item.subjectType != "PullRequest") {
        return GitHubNotificationDestination.Repository(repo.fullName)
    }

    val uri = trustedGitHubApiUri(item.subjectApiUrl) ?: return GitHubNotificationDestination.Unavailable

    val match =
        SUBJECT_PATH.matchEntire(uri.path ?: "")
            ?: return GitHubNotificationDestination.Unavailable
    val repository = "${match.groupValues[1]}/${match.groupValues[2]}"
    val number =
        match.groupValues[4].toIntOrNull()
            ?: return GitHubNotificationDestination.Unavailable
    if (!repository.equals(item.repositoryFullName, ignoreCase = true) || number <= 0) {
        return GitHubNotificationDestination.Unavailable
    }

    return when (item.subjectType) {
        "Issue" -> {
            if (match.groupValues[3].equals("issues", ignoreCase = true)) {
                GitHubNotificationDestination.Issue(item.repositoryFullName, number)
            } else {
                GitHubNotificationDestination.Unavailable
            }
        }

        else -> {
            GitHubNotificationDestination.PullRequest(item.repositoryFullName, number)
        }
    }
}

internal fun releaseDestinationFallbackReason(item: GitHubNotification): String? {
    if (item.subjectType != "Release") return null
    if (notificationDestination(item) is GitHubNotificationDestination.Release) return null
    if (notificationRepository(item) == null) {
        return "A origem desta notificação não está disponível."
    }
    val rawUrl =
        item.subjectApiUrl
            ?: return "Esta notificação não informou o identificador da release."
    val uri =
        trustedGitHubApiUri(rawUrl)
            ?: return "O endereço da release nesta notificação não é confiável."
    val match =
        RELEASE_SUBJECT_PATH.matchEntire(uri.path ?: "")
            ?: return "Esta notificação não informou um identificador de release válido."
    val urlRepository = "${match.groupValues[1]}/${match.groupValues[2]}"
    if (!urlRepository.equals(item.repositoryFullName, ignoreCase = true)) {
        return "O endereço da release aponta para outro repositório."
    }
    return "Não foi possível validar o identificador da release."
}

private fun parseTrustedReleaseId(item: GitHubNotification): Long? {
    val uri = trustedGitHubApiUri(item.subjectApiUrl) ?: return null
    val match = RELEASE_SUBJECT_PATH.matchEntire(uri.path ?: "") ?: return null
    val repository = "${match.groupValues[1]}/${match.groupValues[2]}"
    val releaseId = match.groupValues[3].toLongOrNull() ?: return null
    if (!repository.equals(item.repositoryFullName, ignoreCase = true) || releaseId <= 0) return null
    return releaseId
}

private fun trustedGitHubApiUri(rawUrl: String?): URI? = parseTrustedGitHubHttpsUri(rawUrl, "api.github.com")

internal class GitHubNotificationPager(
    client: GitHubHttpClient,
    accessToken: String,
    cacheStore: GitHubCacheStore? = null,
    accountLogin: String? = null,
) {
    private val pager =
        GitHubPaginator(
            client = client,
            firstPath = FIRST_PAGE_PATH,
            accessToken = accessToken,
            decode = ::parseGitHubNotifications,
            itemKey = GitHubNotification::id,
            cacheStore = cacheStore,
            accountLogin = accountLogin,
        )

    fun loadNext(): GitHubPageResult<GitHubNotification> = pager.loadNext()

    fun cancel() = pager.cancel()

    internal companion object {
        const val FIRST_PAGE_PATH = "/notifications?all=true&per_page=50"
    }
}

internal fun fetchNotificationThread(
    client: GitHubHttpClient,
    accessToken: String,
    threadId: String,
    cacheStore: GitHubCacheStore? = null,
    accountLogin: String? = null,
): GitHubNotification? {
    if (!NOTIFICATION_ID.matches(threadId)) return null
    val path = "/notifications/threads/$threadId"
    val cached = if (cacheStore != null && accountLogin != null) cacheStore.get(accountLogin, path) else null
    val response = client.get(path, accessToken, ifNoneMatch = cached?.etag).execute()
    if (response is GitHubHttpResult.Success) {
        if (response.statusCode == 304 && cached != null) {
            return parseSingleNotificationThread(cached.payload, threadId)
        }
        val parsed = parseSingleNotificationThread(response.body, threadId) ?: return null
        if (cacheStore != null && accountLogin != null) {
            cacheStore.put(accountLogin, path, response.body, response.statusCode, etag = response.headers.etag)
        }
        return parsed
    }
    if ((response as? GitHubHttpResult.Failure)?.error == GitHubHttpError.NETWORK) {
        return findCachedNotificationThread(cacheStore, accountLogin, threadId)
    }
    return null
}

internal fun findCachedNotificationThread(
    cacheStore: GitHubCacheStore?,
    accountLogin: String?,
    threadId: String,
): GitHubNotification? {
    if (cacheStore == null || accountLogin == null || !NOTIFICATION_ID.matches(threadId)) return null
    val threadCached = cacheStore.get(accountLogin, "/notifications/threads/$threadId")
    if (threadCached != null) {
        parseSingleNotificationThread(threadCached.payload, threadId)?.let { return it }
    }
    val listCached = cacheStore.get(accountLogin, GitHubNotificationPager.FIRST_PAGE_PATH)
    if (listCached != null) {
        try {
            parseGitHubNotifications(listCached.payload).firstOrNull { it.id == threadId }?.let { return it }
        } catch (_: IOException) {
            return null
        }
    }
    return null
}

private fun parseSingleNotificationThread(
    body: String,
    threadId: String,
): GitHubNotification? =
    try {
        parseGitHubNotifications("[$body]").singleOrNull()?.takeIf { it.id == threadId }
    } catch (_: IOException) {
        null
    }

internal sealed interface MarkNotificationReadResult {
    data object Success : MarkNotificationReadResult

    data class Failure(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long? = null,
    ) : MarkNotificationReadResult
}

internal fun markNotificationAsRead(
    client: GitHubHttpClient,
    accessToken: String,
    threadId: String,
): MarkNotificationReadResult {
    require(NOTIFICATION_ID.matches(threadId)) { "ID de notificação inválido" }
    val call = client.patch("/notifications/threads/$threadId", accessToken)
    return executeNotificationTriageCall(call)
}

internal fun markAllNotificationsAsRead(
    client: GitHubHttpClient,
    accessToken: String,
    lastReadAt: Instant = Instant.now(),
): MarkNotificationReadResult {
    val payload =
        JSONObject()
            .put("last_read_at", lastReadAt.truncatedTo(ChronoUnit.SECONDS).toString())
            .put("read", true)
            .toString()
    val call = client.put("/notifications", accessToken, jsonBody = payload)
    return executeNotificationTriageCall(call)
}

internal fun markNotificationAsDone(
    client: GitHubHttpClient,
    accessToken: String,
    threadId: String,
): MarkNotificationReadResult {
    require(NOTIFICATION_ID.matches(threadId)) { "ID de notificação inválido" }
    val call = client.delete("/notifications/threads/$threadId", accessToken)
    return executeNotificationTriageCall(call)
}

internal fun muteNotificationThread(
    client: GitHubHttpClient,
    accessToken: String,
    threadId: String,
): MarkNotificationReadResult {
    require(NOTIFICATION_ID.matches(threadId)) { "ID de notificação inválido" }
    val payload = JSONObject().put("ignored", true).toString()
    val call = client.put("/notifications/threads/$threadId/subscription", accessToken, jsonBody = payload)
    return executeNotificationTriageCall(call)
}

internal fun invalidateNotificationCaches(
    cacheStore: GitHubCacheStore?,
    accountLogin: String?,
    threadId: String? = null,
) {
    if (cacheStore == null || accountLogin.isNullOrBlank()) return
    cacheStore.remove(accountLogin, GitHubNotificationPager.FIRST_PAGE_PATH)
    cacheStore.remove(accountLogin, "/notifications")
    if (threadId != null && NOTIFICATION_ID.matches(threadId)) {
        cacheStore.remove(accountLogin, "/notifications/threads/$threadId")
    }
}

private fun executeNotificationTriageCall(call: GitHubHttpCall): MarkNotificationReadResult =
    when (val result = call.execute()) {
        is GitHubHttpResult.Success -> MarkNotificationReadResult.Success
        is GitHubHttpResult.Failure -> MarkNotificationReadResult.Failure(result.error, result.retryAtEpochMillis)
    }

private fun JSONObject.requiredNotificationId(): String =
    when (val value = opt("id")) {
        is String -> {
            value.takeIf { NOTIFICATION_ID.matches(it) }
                ?: throw IOException("Notificação inválida")
        }

        is Number -> {
            value
                .toLong()
                .takeIf { it > 0 && value.toDouble() == it.toDouble() }
                ?.toString() ?: throw IOException("Notificação inválida")
        }

        else -> {
            throw IOException("Notificação inválida")
        }
    }

private fun JSONObject.requiredPositiveLong(key: String): Long {
    val value = opt(key) as? Number ?: throw IOException("Notificação inválida")
    return value.toLong().takeIf { it > 0 && value.toDouble() == it.toDouble() }
        ?: throw IOException("Notificação inválida")
}

private fun JSONObject.requiredRepositoryFullName(): String {
    val value =
        optionalNotificationString("full_name")?.takeIf { REPOSITORY_NAME.matches(it) }
            ?: throw IOException("Notificação inválida")
    return value
}

private fun JSONObject.requiredNotificationCode(key: String): String = optionalNotificationCode(key) ?: throw IOException("Notificação inválida")

private fun JSONObject.optionalNotificationCode(key: String): String? =
    optionalNotificationString(key)?.takeIf { NOTIFICATION_CODE.matches(it) }
        ?: if (isNull(key)) null else throw IOException("Notificação inválida")

private fun JSONObject.optionalNotificationString(key: String): String? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> null
        is String -> value.filterNot(Char::isISOControl).trim().takeIf(String::isNotEmpty)
        else -> throw IOException("Notificação inválida")
    }

private fun JSONObject.isNull(key: String) = !has(key) || opt(key) == JSONObject.NULL

private val NOTIFICATION_ID = Regex("[A-Za-z0-9_-]{1,80}")
private val NOTIFICATION_CODE = Regex("[A-Za-z0-9_-]{1,80}")
private val REPOSITORY_NAME = Regex("[^/\\s]{1,100}/[^/\\s]{1,100}")
private val SUBJECT_PATH = Regex("/repos/([^/]+)/([^/]+)/(issues|pulls)/([1-9][0-9]*)", RegexOption.IGNORE_CASE)
private val RELEASE_SUBJECT_PATH = Regex("/repos/([^/]+)/([^/]+)/releases/([1-9][0-9]*)", RegexOption.IGNORE_CASE)
