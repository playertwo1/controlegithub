@file:Suppress("MaxLineLength")

package com.playertwo.controlegithub.worker

import java.nio.file.Path
import java.time.Instant

private const val INTERVAL_MILLIS = 60_000L

@Suppress("CyclomaticComplexMethod", "NestedBlockDepth", "TooGenericExceptionCaught", "InstanceOfCheckForException")
fun main(args: Array<String>) {
    val root =
        System.getenv("LOCALAPPDATA")?.takeIf(String::isNotBlank)?.let { Path.of(it, "ControleGitHubWorker") }
            ?: Path.of(System.getProperty("user.home"), "AppData", "Local", "ControleGitHubWorker")
    val paths = WorkerPaths(root)
    paths.prepare()
    try {
        InstanceLock(paths.lock).use {
            WorkerDatabase(paths.database).use { database ->
                database.markOld()
                when (args.toList()) {
                    listOf("token", "salvar") -> {
                        saveToken()
                    }

                    listOf("token", "apagar") -> {
                        WindowsTokenVault.delete()
                        println("Token apagado do Gerenciador de Credenciais do Windows.")
                    }

                    listOf("fila") -> {
                        printQueue(database)
                    }

                    listOf("observar", "--uma-vez") -> {
                        observe(paths, database)
                    }

                    listOf("observar") -> {
                        while (true) {
                            observe(paths, database)
                            Thread.sleep(INTERVAL_MILLIS)
                        }
                    }

                    else -> {
                        error("Uso: token salvar | token apagar | observar [--uma-vez] | fila")
                    }
                }
            }
        }
    } catch (error: Exception) {
        val safeMessage =
            if (error is IllegalArgumentException || error is IllegalStateException) {
                error.message?.takeIf { it.matches(Regex("[\\p{L}\\p{N} .,;:#/=_-]{1,180}")) }
            } else {
                null
            }
        System.err.println(safeMessage ?: "Falha no observador; confira configuração, conexão ou permissões.")
        kotlin.system.exitProcess(2)
    }
}

private fun saveToken() {
    val console = System.console() ?: error("Não há console seguro; o token não foi lido.")
    val token = console.readPassword("Token fine-grained (entrada oculta): ") ?: error("Token não informado.")
    require(token.isNotEmpty()) { "Token vazio." }
    try {
        WindowsTokenVault.save(token)
        println("Token salvo no Gerenciador de Credenciais do Windows.")
    } finally {
        token.fill('\u0000')
    }
}

private fun observe(
    paths: WorkerPaths,
    database: WorkerDatabase,
) {
    val config = readConfig(paths.config)
    if (config.isEmpty()) {
        println("Nenhum repositório autorizado; nenhuma chamada foi feita.")
        return
    }
    val token = WindowsTokenVault.read()
    val rows = Observer(SafeGitHubTransport(config.map { it.repository }.toSet())).read(config, token)
    database.replaceComplete(rows, Instant.now().toString())
    rows.forEach { println("${it.repository} #${it.number} ${it.commit} ${it.position} ${it.reason} ${it.action}") }
}

private fun printQueue(database: WorkerDatabase) {
    println(if (database.isOld()) "ÚLTIMA FILA (antiga)" else "ÚLTIMA FILA")
    database.rows().forEach { println("${it.repository} #${it.number} ${it.commit} ${it.position} ${it.reason} ${it.action}") }
}
