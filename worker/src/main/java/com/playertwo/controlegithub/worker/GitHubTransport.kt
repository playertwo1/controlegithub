package com.playertwo.controlegithub.worker

import com.playertwo.controlegithub.MERGE_READINESS_QUERY
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val CONNECT_TIMEOUT_SECONDS = 15L
private const val DEFAULT_REQUEST_TIMEOUT_SECONDS = 30L
private const val BASE_BACKOFF_MILLIS = 1_000L
private const val MAX_BACKOFF_MILLIS = 30_000L
private const val MAX_IN_REQUEST_WAIT_MILLIS = 120_000L
private const val MAX_RETRY_ATTEMPTS = 7
private const val MILLIS_PER_SECOND = 1_000L
private const val GRAPHQL_BODY_FIELD_COUNT = 2
private const val GRAPHQL_VARIABLES_FIELD_COUNT = 4

internal const val HTTP_OK = 200
internal const val HTTP_UNAUTHORIZED = 401
internal const val HTTP_FORBIDDEN = 403
internal const val HTTP_TOO_MANY_REQUESTS = 429
internal const val HTTP_SERVER_ERROR_MIN = 500

private val pullsPathRegex =
    Regex("pulls\\?state=open&sort=created&direction=desc&per_page=100&page=[1-9][0-9]*")
private val rulesPathRegex =
    Regex("rules/branches/[A-Za-z0-9._%~-]+\\?per_page=100&page=[1-9][0-9]*")
private val comparePathRegex =
    Regex("compare/[A-Za-z0-9._%~-]+\\.\\.[.][0-9a-f]{40,64}\\?per_page=1")

internal data class HttpResult(
    val status: Int,
    val body: String,
    val headers: Map<String, String>,
    val retryAtMillis: Long? = null,
)

internal class SafeGitHubTransport(
    private val allowedRepositories: Set<String>,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val wait: (Long) -> Unit = Thread::sleep,
    private val baseUri: URI = URI("https://api.github.com"),
    private val requestTimeout: Duration = Duration.ofSeconds(DEFAULT_REQUEST_TIMEOUT_SECONDS),
    private val onRetryWait: (String, Long) -> Unit = { _, _ -> },
) {
    private val client =
        HttpClient
            .newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS))
            .build()

    init {
        val isProdHost = baseUri.scheme == "https" && baseUri.host == "api.github.com"
        val isLocalTestHost = baseUri.scheme == "http" && baseUri.host in setOf("127.0.0.1", "localhost")
        workerGuard(isProdHost || isLocalTestHost)
        workerGuard(baseUri.userInfo == null && baseUri.fragment == null)
    }

    fun get(
        path: String,
        token: String,
    ): HttpResult {
        workerGuard(isAllowedGet(path))
        return send("GET", path, null, token)
    }

    internal fun guardedRequest(
        method: String,
        path: String,
        body: String?,
        token: String,
    ): HttpResult {
        workerGuard(method == "GET" || method == "POST")
        if (method == "GET") return get(path, token)
        workerGuard(path == "/graphql" && body != null)
        return graphql(body!!, token)
    }

    fun graphql(
        body: String,
        token: String,
    ): HttpResult {
        val json =
            try {
                JSONObject(body)
            } catch (error: JSONException) {
                throw WorkerException(WorkerErrorCode.UNSAFE_REQUEST, cause = error)
            }
        workerGuard(json.length() == GRAPHQL_BODY_FIELD_COUNT && json.opt("query") == MERGE_READINESS_QUERY)
        val variables = json.optJSONObject("variables")
        workerGuard(variables != null && variables.length() == GRAPHQL_VARIABLES_FIELD_COUNT)
        val validVars =
            variables!!.opt("owner") is String &&
                variables.opt("name") is String &&
                variables.opt("number") is Int &&
                (variables.isNull("after") || variables.opt("after") is String)
        workerGuard(validVars)
        val repo = "${variables.getString("owner")}/${variables.getString("name")}".lowercase(Locale.ROOT)
        workerGuard(allowedRepositories.any { it.lowercase(Locale.ROOT) == repo })
        return send("POST", "/graphql", body, token)
    }

    private fun isAllowedGet(path: String): Boolean {
        val repo =
            allowedRepositories.firstOrNull {
                path == "/repos/$it" || path.startsWith("/repos/$it/")
            }
        return when {
            repo == null -> {
                false
            }

            path == "/repos/$repo" -> {
                true
            }

            else -> {
                val rest = path.removePrefix("/repos/$repo/")
                rest.matches(pullsPathRegex) ||
                    rest.matches(rulesPathRegex) ||
                    rest.matches(comparePathRegex)
            }
        }
    }

    private fun send(
        method: String,
        path: String,
        body: String?,
        token: String,
    ): HttpResult {
        val request = buildHttpRequest(method, path, body, token)
        var attempt = 0
        while (true) {
            val now = clockMillis()
            val backoff = minOf(MAX_BACKOFF_MILLIS, BASE_BACKOFF_MILLIS shl minOf(attempt, MAX_RETRY_ATTEMPTS))
            val response = executeRequest(request, attempt, now, backoff)
            if (response != null) {
                val result = evaluateResponse(response, now, backoff)
                if (result.shouldReturn(attempt, now)) return result.httpResult
                val waitMillis = result.waitMillis(now)
                val retryAt = maxOf(now, result.httpResult.retryAtMillis ?: (now + waitMillis))
                onRetryWait("http_${result.httpResult.status}", retryAt)
                wait(waitMillis)
            }
            attempt++
        }
    }

    private fun buildHttpRequest(
        method: String,
        path: String,
        body: String?,
        token: String,
    ): HttpRequest {
        val uri = baseUri.resolve(path)
        val expectedRawPath = path.substringBefore('?')
        val expectedRawQuery = if ('?' in path) path.substringAfter('?') else null
        workerGuard(
            uri.scheme == baseUri.scheme &&
                uri.host == baseUri.host &&
                uri.port == baseUri.port &&
                uri.userInfo == null &&
                uri.rawFragment == null &&
                uri.rawPath == expectedRawPath &&
                uri.rawQuery == expectedRawQuery,
        )
        val builder =
            HttpRequest
                .newBuilder(uri)
                .timeout(requestTimeout)
                .header("Accept", "application/vnd.github+json")
                .header("Authorization", "Bearer $token")
        return if (method == "GET") {
            builder.GET().build()
        } else {
            builder
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.orEmpty()))
                .build()
        }
    }

    private fun executeRequest(
        request: HttpRequest,
        attempt: Int,
        now: Long,
        backoff: Long,
    ): HttpResponse<String>? =
        try {
            client.send(request, HttpResponse.BodyHandlers.ofString())
        } catch (error: IOException) {
            val retryAt = now + backoff
            if (attempt >= MAX_RETRY_ATTEMPTS) {
                throw WorkerException(WorkerErrorCode.NETWORK_ERROR, retryAtMillis = retryAt, cause = error)
            }
            onRetryWait(WorkerErrorCode.NETWORK_ERROR.code, retryAt)
            wait(backoff)
            null
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw WorkerException(WorkerErrorCode.NETWORK_ERROR, cause = error)
        }

    private fun evaluateResponse(
        response: HttpResponse<String>,
        now: Long,
        backoff: Long,
    ): EvaluatedResponse {
        val headers =
            response
                .headers()
                .map()
                .mapKeys { it.key.lowercase(Locale.ROOT) }
                .mapValues { it.value.firstOrNull().orEmpty() }
        val status = response.statusCode()
        val retryAfter = retryAfterMillis(headers["retry-after"], now)
        val resetAt =
            if (headers["x-ratelimit-remaining"] == "0") {
                headers["x-ratelimit-reset"]?.toLongOrNull()?.times(MILLIS_PER_SECOND)
            } else {
                null
            }
        val retryable =
            status == HTTP_TOO_MANY_REQUESTS ||
                status >= HTTP_SERVER_ERROR_MIN ||
                (status == HTTP_FORBIDDEN && (headers["x-ratelimit-remaining"] == "0" || retryAfter != null))
        val retryAt = if (retryable) retryAfter ?: resetAt ?: (now + backoff) else null
        return EvaluatedResponse(
            httpResult = HttpResult(status, response.body(), headers, retryAt),
            retryable = retryable,
        )
    }

    private data class EvaluatedResponse(
        val httpResult: HttpResult,
        val retryable: Boolean,
    ) {
        fun waitMillis(now: Long): Long = maxOf(0L, (httpResult.retryAtMillis ?: now) - now)

        fun shouldReturn(
            attempt: Int,
            now: Long,
        ): Boolean = !retryable || attempt >= MAX_RETRY_ATTEMPTS || waitMillis(now) > MAX_IN_REQUEST_WAIT_MILLIS
    }

    private fun retryAfterMillis(
        value: String?,
        now: Long,
    ): Long? =
        value?.toLongOrNull()?.takeIf { it >= 0 }?.let { now + it * MILLIS_PER_SECOND }
            ?: runCatching {
                ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }.getOrNull()
}
