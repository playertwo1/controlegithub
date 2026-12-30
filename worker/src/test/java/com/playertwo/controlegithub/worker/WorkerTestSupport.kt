package com.playertwo.controlegithub.worker

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLClassLoader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors

internal const val STATUS_OK = 200
internal const val STATUS_REDIRECT = 302
internal const val STATUS_UNAUTHORIZED = 401
internal const val STATUS_FORBIDDEN = 403
internal const val STATUS_TOO_MANY = 429
internal const val STATUS_UNAVAILABLE = 503
internal const val EPOCH_DAY_SECONDS = 86_400L
internal const val INTERVAL_FIVE_MIN = 300_000L
internal const val START_CLOCK = 10_000L
internal const val SHORT_TIMEOUT_MS = 80L
internal const val SLOW_SERVER_DELAY_MS = 250L
internal const val PROCESS_TIMEOUT_SEC = 30L
internal const val LATCH_TIMEOUT_SEC = 30L
internal const val BACKOFF_CEILING_MS = 30_000L
internal const val DEFAULT_PAGE_SIZE = 100

internal data class RecordedRequest(
    val method: String,
    val path: String,
    val body: String,
)

internal data class PullSpec(
    val number: Int,
    val createdAt: String,
    val base: String,
    val head: String,
    val headSha: String,
    val headRepo: String? = "acme/app",
)

internal fun pullJson(spec: PullSpec): String = pullJsonObject(spec).toString()

internal fun pullJsonObject(spec: PullSpec): JSONObject {
    val headObj =
        JSONObject()
            .put("ref", spec.head)
            .put("sha", spec.headSha)
            .put(
                "repo",
                spec.headRepo?.let { JSONObject().put("full_name", it) } ?: JSONObject.NULL,
            )
    return JSONObject()
        .put("number", spec.number)
        .put("created_at", spec.createdAt)
        .put("base", JSONObject().put("ref", spec.base))
        .put("head", headObj)
}

internal fun checkRunJson(
    name: String,
    status: String,
    conclusion: String,
    appId: Long,
): String =
    JSONObject()
        .put("__typename", "CheckRun")
        .put("name", name)
        .put("status", status)
        .put("conclusion", conclusion)
        .put("checkSuite", JSONObject().put("app", JSONObject().put("databaseId", appId)))
        .toString()

internal fun graphQlCheckBody(
    head: String,
    base: String,
    hasNextPage: Boolean,
    cursor: String?,
    nodes: JSONArray,
): String {
    val pageInfo = JSONObject().put("hasNextPage", hasNextPage)
    if (cursor != null) pageInfo.put("endCursor", cursor)
    val rollup = JSONObject().put("contexts", JSONObject().put("pageInfo", pageInfo).put("nodes", nodes))
    val commit = JSONObject().put("commit", JSONObject().put("oid", head).put("statusCheckRollup", rollup))
    val pull =
        JSONObject()
            .put("state", "OPEN")
            .put("isDraft", false)
            .put("mergeable", "MERGEABLE")
            .put("mergeStateStatus", "CLEAN")
            .put("reviewDecision", JSONObject.NULL)
            .put("headRefOid", head)
            .put("baseRefName", base)
            .put("commits", JSONObject().put("nodes", JSONArray().put(commit)))
    return JSONObject()
        .put("data", JSONObject().put("repository", JSONObject().put("pullRequest", pull)))
        .toString()
}

internal fun readinessBody(
    head: String,
    base: String,
    state: String = "OPEN",
    autoMerge: Boolean = false,
): String {
    val checkNode = JSONObject(checkRunJson("ci", "COMPLETED", "SUCCESS", 1))
    val rollup =
        JSONObject().put(
            "contexts",
            JSONObject()
                .put("pageInfo", JSONObject().put("hasNextPage", false))
                .put("nodes", JSONArray().put(checkNode)),
        )
    val commit = JSONObject().put("commit", JSONObject().put("oid", head).put("statusCheckRollup", rollup))
    val pull =
        JSONObject()
            .put("state", state)
            .put("isDraft", false)
            .put("mergeable", "MERGEABLE")
            .put("mergeStateStatus", "CLEAN")
            .put("reviewDecision", JSONObject.NULL)
            .put("headRefOid", head)
            .put("baseRefName", base)
            .put("commits", JSONObject().put("nodes", JSONArray().put(commit)))
    if (autoMerge) {
        pull.put("autoMergeRequest", JSONObject().put("enabledAt", "2026-01-01T00:00:00Z"))
    }
    return JSONObject()
        .put("data", JSONObject().put("repository", JSONObject().put("pullRequest", pull)))
        .toString()
}

internal fun staticVault(token: String): WorkerTokenStore =
    object : WorkerTokenStore {
        override fun save(token: CharArray) = Unit

        override fun read(): String = token

        override fun delete() = Unit
    }

internal fun startWorkerProcess(
    rootDir: Path,
    baseUri: URI,
    token: String,
    vararg args: String,
): Process {
    val javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString()
    val classpath = resolveTestClasspath()
    val command =
        listOf(
            javaBin,
            "-cp",
            classpath,
            "com.playertwo.controlegithub.worker.TestWorkerProcessMain",
            rootDir.toString(),
            baseUri.toString(),
            token,
        ) + args
    return ProcessBuilder(command).start()
}

private fun resolveTestClasspath(): String {
    val urls = mutableListOf<String>()
    var loader: ClassLoader? = TestWorkerProcessMain::class.java.classLoader
    while (loader != null) {
        if (loader is URLClassLoader) {
            loader.urLs.forEach { urls += Path.of(it.toURI()).toString() }
        }
        loader = loader.parent
    }
    return if (urls.isNotEmpty()) {
        urls.distinct().joinToString(File.pathSeparator)
    } else {
        System.getProperty("java.class.path")
    }
}

internal fun writeConfig(
    path: Path,
    repo: String,
    bases: List<String>,
) {
    val json =
        JSONObject().put(
            "repositories",
            JSONArray().put(
                JSONObject()
                    .put("repository", repo)
                    .put("bases", JSONArray(bases)),
            ),
        )
    Files.writeString(path, json.toString())
}

internal fun captureStreams(block: () -> Unit): Pair<String, String> {
    val oldOut = System.out
    val oldErr = System.err
    val outBuf = ByteArrayOutputStream()
    val errBuf = ByteArrayOutputStream()
    System.setOut(PrintStream(outBuf, true, StandardCharsets.UTF_8))
    System.setErr(PrintStream(errBuf, true, StandardCharsets.UTF_8))
    try {
        block()
    } finally {
        System.setOut(oldOut)
        System.setErr(oldErr)
    }
    return outBuf.toString(StandardCharsets.UTF_8) to errBuf.toString(StandardCharsets.UTF_8)
}

internal fun transport(server: HttpServer) = SafeGitHubTransport(setOf("acme/app"), baseUri = localUri(server))

internal inline fun <R> HttpServer.use(block: (HttpServer) -> R): R =
    try {
        block(this)
    } finally {
        stop(0)
    }

internal fun localUri(server: HttpServer) = URI("http://127.0.0.1:${server.address.port}")

internal fun server(handler: (HttpExchange) -> Unit): HttpServer =
    HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { handler(it) }
        start()
    }

internal fun HttpExchange.respond(
    status: Int,
    body: String,
) {
    val bytes = body.toByteArray()
    sendResponseHeaders(status, bytes.size.toLong())
    responseBody.use { it.write(bytes) }
}
