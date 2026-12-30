package com.playertwo.controlegithub.worker

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.system.exitProcess

private const val DEFAULT_INTERVAL_MILLIS = 300_000L
private const val DEFAULT_REQUEST_TIMEOUT_SECONDS = 30L
private const val EXIT_CODE_ERROR = 2
private val PRODUCTION_GITHUB_URI = URI("https://api.github.com")

internal data class WorkerEnvironment(
    val rootDirectory: Path,
    val baseUri: URI = PRODUCTION_GITHUB_URI,
    val tokenStore: WorkerTokenStore = WindowsTokenVault(),
    val intervalMillis: Long = DEFAULT_INTERVAL_MILLIS,
    val clockMillis: () -> Long = System::currentTimeMillis,
    val waitMillis: (Long) -> Unit = Thread::sleep,
    val requestTimeout: Duration = Duration.ofSeconds(DEFAULT_REQUEST_TIMEOUT_SECONDS),
    val maxCycles: Int? = null,
)

fun main(args: Array<String>) {
    val root =
        System
            .getenv("LOCALAPPDATA")
            ?.takeIf(String::isNotBlank)
            ?.let { Path.of(it, "ControleGitHubWorker") }
            ?: Path.of(System.getProperty("user.home"), "AppData", "Local", "ControleGitHubWorker")
    val exitCode = runWorker(args, WorkerEnvironment(rootDirectory = root))
    if (exitCode != 0) exitProcess(exitCode)
}

@Suppress("TooGenericExceptionCaught")
internal fun runWorker(
    args: Array<String>,
    env: WorkerEnvironment,
): Int {
    val paths = WorkerPaths(env.rootDirectory)
    return try {
        executeCommand(args, paths, env)
        0
    } catch (error: WorkerException) {
        System.err.println(error.formatSafeMessage())
        EXIT_CODE_ERROR
    } catch (_: Exception) {
        System.err.println("Falha no observador; confira configuração, conexão ou permissões.")
        EXIT_CODE_ERROR
    }
}

private fun executeCommand(
    args: Array<String>,
    paths: WorkerPaths,
    env: WorkerEnvironment,
) {
    when (args.toList()) {
        listOf("token", "salvar") -> {
            saveToken(env.tokenStore)
        }

        listOf("token", "apagar") -> {
            env.tokenStore.delete()
            println("Token apagado do Gerenciador de Credenciais do Windows.")
        }

        listOf("fila") -> {
            printQueue(paths)
        }

        listOf("observar", "--uma-vez") -> {
            runObserver(paths) { database -> observeOnce(paths, database, env) }
        }

        listOf("observar") -> {
            runObserver(paths) { database -> observeLoop(paths, database, env) }
        }

        else -> {
            throw WorkerException(WorkerErrorCode.INVALID_ARGS)
        }
    }
}

private fun runObserver(
    paths: WorkerPaths,
    block: (WorkerDatabase) -> Unit,
) {
    paths.prepare()
    InstanceLock(paths.lock).use {
        WorkerDatabase(paths.database).use { database ->
            database.markOld()
            block(database)
        }
    }
}

private fun saveToken(tokenStore: WorkerTokenStore) {
    val console = System.console() ?: throw WorkerException(WorkerErrorCode.MISSING_CONSOLE)
    val token =
        console.readPassword("Token fine-grained (entrada oculta): ")
            ?: throw WorkerException(WorkerErrorCode.EMPTY_TOKEN)
    workerGuard(token.isNotEmpty(), WorkerErrorCode.EMPTY_TOKEN)
    try {
        tokenStore.save(token)
        println("Token salvo no Gerenciador de Credenciais do Windows.")
    } finally {
        token.fill('\u0000')
    }
}

private fun observeLoop(
    paths: WorkerPaths,
    database: WorkerDatabase,
    env: WorkerEnvironment,
) {
    var cycle = 0
    while (env.maxCycles == null || cycle < env.maxCycles) {
        cycle++
        val cycleStart = env.clockMillis()
        val nextScheduledAt =
            try {
                observeOnce(paths, database, env)
                cycleStart + env.intervalMillis
            } catch (error: WorkerException) {
                if (error.errorCode.fatalInLoop) throw error
                database.markOld()
                val nextAt = maxOf(env.clockMillis() + env.intervalMillis, error.retryAtMillis ?: 0L)
                val codeTag = error.detailCode ?: error.errorCode.code
                System.err.println(
                    "[$codeTag] ${error.errorCode.safeMessage} " +
                        "Próxima tentativa em ${Instant.ofEpochMilli(nextAt)}.",
                )
                nextAt
            }
        if (env.maxCycles != null && cycle >= env.maxCycles) break
        env.waitMillis(maxOf(0L, nextScheduledAt - env.clockMillis()))
    }
}

private fun observeOnce(
    paths: WorkerPaths,
    database: WorkerDatabase,
    env: WorkerEnvironment,
) {
    val config = readConfig(paths.config)
    if (config.isEmpty()) {
        println("Nenhum repositório autorizado; nenhuma chamada foi feita.")
        return
    }
    val token = env.tokenStore.read()
    database.markOld()
    val transport =
        SafeGitHubTransport(
            allowedRepositories = config.map { it.repository }.toSet(),
            clockMillis = env.clockMillis,
            wait = env.waitMillis,
            baseUri = env.baseUri,
            requestTimeout = env.requestTimeout,
            onRetryWait = { code, retryAt ->
                System.err.println("[$code] Tentativa falhou; próxima tentativa em ${Instant.ofEpochMilli(retryAt)}.")
            },
        )
    val rows = Observer(transport) { Instant.ofEpochMilli(env.clockMillis()) }.read(config, token)
    database.replaceComplete(rows, Instant.ofEpochMilli(env.clockMillis()).toString())
    rows.forEach { println(formatRow(it)) }
}

private fun printQueue(paths: WorkerPaths) {
    if (!Files.exists(paths.database)) {
        println("ÚLTIMA FILA (sem leitura)")
        return
    }
    WorkerDatabase(paths.database, readOnly = true).use { database ->
        val status = if (database.isOld()) "antiga" else "atual"
        val observed = database.lastObservedAt()?.let { "leitura em $it" } ?: "sem leitura"
        println("ÚLTIMA FILA ($status, $observed)")
        database.rows().forEach { println(formatRow(it)) }
    }
}

private fun formatRow(row: StoredRow): String =
    listOf(
        row.repository,
        "[${row.baseBranch}]",
        "#${row.number}",
        row.commit,
        row.position,
        row.reason,
        row.action,
    ).joinToString(" ")
