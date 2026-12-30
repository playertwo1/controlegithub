package com.playertwo.controlegithub.worker

import java.net.URI
import java.nio.file.Path
import kotlin.system.exitProcess

object TestWorkerProcessMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val root = Path.of(args[0])
        val baseUri = URI(args[1])
        val token = args[2]
        val workerArgs = args.drop(3).toTypedArray()
        val store =
            object : WorkerTokenStore {
                override fun save(token: CharArray) = Unit

                override fun read(): String = token

                override fun delete() = Unit
            }
        val code = runWorker(workerArgs, WorkerEnvironment(rootDirectory = root, baseUri = baseUri, tokenStore = store))
        exitProcess(code)
    }
}
