@file:Suppress("MagicNumber", "MaxLineLength")

package com.playertwo.controlegithub.worker

import com.playertwo.controlegithub.MERGE_READINESS_QUERY
import org.json.JSONObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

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
) {
    private val client =
        HttpClient
            .newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(15))
            .build()

    init {
        require((baseUri.scheme == "https" && baseUri.host == "api.github.com") || (baseUri.scheme == "http" && baseUri.host in setOf("127.0.0.1", "localhost")))
        require(baseUri.userInfo == null && baseUri.fragment == null)
    }

    fun get(
        path: String,
        token: String,
    ): HttpResult {
        require(isAllowedGet(path)) { "Rota GET recusada." }
        return send("GET", path, null, token)
    }

    internal fun guardedRequest(
        method: String,
        path: String,
        body: String?,
        token: String,
    ): HttpResult {
        require(method == "GET" || method == "POST") { "Método recusado." }
        if (method == "GET") return get(path, token)
        require(path == "/graphql" && body != null) { "Rota POST recusada." }
        return graphql(body, token)
    }

    fun graphql(
        body: String,
        token: String,
    ): HttpResult {
        require(URI("/graphql").path == "/graphql")
        val json = JSONObject(body)
        require(json.length() == 2 && json.opt("query") == MERGE_READINESS_QUERY) { "Consulta GraphQL recusada." }
        val variables = json.optJSONObject("variables") ?: error("Variáveis GraphQL recusadas.")
        require(variables.length() == 4 && variables.opt("owner") is String && variables.opt("name") is String && variables.opt("number") is Int && (variables.isNull("after") || variables.opt("after") is String)) { "Variáveis GraphQL recusadas." }
        val repo = "${variables.getString("owner")}/${variables.getString("name")}".lowercase()
        require(allowedRepositories.any { it.lowercase() == repo }) { "Repositório não autorizado." }
        return send("POST", "/graphql", body, token)
    }

    @Suppress("ReturnCount")
    private fun isAllowedGet(path: String): Boolean {
        val repo = allowedRepositories.firstOrNull { path == "/repos/$it" || path.startsWith("/repos/$it/") } ?: return false
        if (path == "/repos/$repo") return true
        val rest = path.removePrefix("/repos/$repo/")
        return rest.isEmpty() || rest.matches(Regex("pulls\\?state=open&sort=created&direction=desc&per_page=100&page=[1-9][0-9]*")) ||
            rest.matches(Regex("rules/branches/[A-Za-z0-9._%~-]+\\?per_page=100&page=[1-9][0-9]*")) ||
            rest.matches(Regex("compare/[A-Za-z0-9._%~-]+\\.\\.[.][0-9a-f]{40,64}\\?per_page=1"))
    }

    @Suppress("CyclomaticComplexMethod")
    private fun send(
        method: String,
        path: String,
        body: String?,
        token: String,
    ): HttpResult {
        var attempt = 0
        while (true) {
            val uri = baseUri.resolve(path)
            require(uri.scheme == baseUri.scheme && uri.host == baseUri.host && uri.port == baseUri.port && uri.userInfo == null && uri.path == path.substringBefore('?')) { "Destino recusado." }
            val builder =
                HttpRequest
                    .newBuilder(uri)
                    .timeout(Duration.ofSeconds(30))
                    .header("Accept", "application/vnd.github+json")
                    .header("Authorization", "Bearer $token")
            val request = if (method == "GET") builder.GET().build() else builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body!!)).build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            val headers = response.headers().map().mapValues { it.value.firstOrNull().orEmpty() }
            val retryable = response.statusCode() == 429 || response.statusCode() >= 500 || (response.statusCode() == 403 && headers["x-ratelimit-remaining"] == "0")
            val backoff = minOf(MAX_BACKOFF_MILLIS, BASE_BACKOFF_MILLIS shl attempt)
            val retryAt =
                retryAfterMillis(headers["retry-after"], clockMillis())
                    ?: headers["x-ratelimit-reset"]?.toLongOrNull()?.times(1000)
                    ?: if (retryable) clockMillis() + backoff else null
            if (!retryable || attempt >= 4) return HttpResult(response.statusCode(), response.body(), headers, retryAt)
            val retryAfter = retryAt?.minus(clockMillis())
            val reset = headers["x-ratelimit-reset"]?.toLongOrNull()?.times(1000)?.minus(clockMillis())
            wait(maxOf(0, retryAfter ?: reset ?: backoff))
            attempt++
        }
    }

    private fun retryAfterMillis(
        value: String?,
        now: Long,
    ): Long? =
        value?.toLongOrNull()?.takeIf { it >= 0 }?.let { now + it * MILLIS_PER_SECOND }
            ?: runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
}

internal fun HttpResult.failureDescription(): String =
    when (status) {
        401 -> "token não autorizado (HTTP 401)"
        403 -> "permissão negada ou limite não identificado (HTTP 403)"
        else -> "falha HTTP $status"
    }

private const val BASE_BACKOFF_MILLIS = 1_000L
private const val MAX_BACKOFF_MILLIS = 60_000L
private const val MILLIS_PER_SECOND = 1_000L
