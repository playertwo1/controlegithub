@file:Suppress("MagicNumber", "MaxLineLength")

package com.playertwo.controlegithub.worker

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import org.json.JSONArray
import org.json.JSONObject
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.sql.Connection
import java.sql.DriverManager

internal data class RepositoryConfig(
    val repository: String,
    val bases: Set<String>,
)

internal class WorkerPaths(
    private val root: Path,
) {
    val database = root.resolve("worker.sqlite")
    val config = root.resolve("config.json")
    val lock = root.resolve("worker.lock")

    fun prepare() = Files.createDirectories(root)
}

internal class InstanceLock(
    private val path: Path,
) : AutoCloseable {
    private val channel: FileChannel
    private val fileLock: java.nio.channels.FileLock

    init {
        Files.createDirectories(path.parent)
        channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        fileLock =
            try {
                checkNotNull(channel.tryLock()) { "Já existe uma instância observadora ativa." }
            } catch (error: java.nio.channels.OverlappingFileLockException) {
                channel.close()
                throw IllegalStateException("Já existe uma instância observadora ativa.", error)
            }
    }

    override fun close() {
        fileLock.release()
        channel.close()
    }
}

internal interface WorkerTokenStore {
    fun save(token: CharArray)

    fun read(): String

    fun delete()
}

internal object WindowsTokenVault : WorkerTokenStore {
    private const val TARGET = "ControleGitHubWorker.ReadOnly"
    private const val CRED_TYPE_GENERIC = 1

    @Structure.FieldOrder("flags", "type", "targetName", "comment", "lastWritten", "blobSize", "blob", "persist", "attributeCount", "attributes", "targetAlias", "userName")
    private class Credential(
        pointer: Pointer? = null,
    ) : Structure(pointer) {
        @JvmField var flags = 0

        @JvmField var type = 0

        @JvmField var targetName: WString? = null

        @JvmField var comment: WString? = null

        @JvmField var lastWritten = ByteArray(8)

        @JvmField var blobSize = 0

        @JvmField var blob: Pointer? = null

        @JvmField var persist = 2

        @JvmField var attributeCount = 0

        @JvmField var attributes: Pointer? = null

        @JvmField var targetAlias: WString? = null

        @JvmField var userName: WString? = null
    }

    @Suppress("FunctionName")
    private interface WinCredApi : StdCallLibrary {
        fun CredWriteW(
            credential: Credential,
            flags: Int,
        ): Boolean

        fun CredReadW(
            target: WString,
            type: Int,
            flags: Int,
            credential: PointerByReference,
        ): Boolean

        fun CredDeleteW(
            target: WString,
            type: Int,
            flags: Int,
        ): Boolean

        fun CredFree(buffer: Pointer)
    }

    private val api: WinCredApi by lazy { Native.load("Advapi32", WinCredApi::class.java) }

    override fun save(token: CharArray) {
        check(System.getProperty("os.name").startsWith("Windows")) { "O Gerenciador de Credenciais requer Windows." }
        val bytes = String(token).toByteArray(Charsets.UTF_16LE)
        try {
            val memory = Memory(bytes.size.toLong())
            memory.write(0, bytes, 0, bytes.size)
            val credential =
                Credential().apply {
                    type = CRED_TYPE_GENERIC
                    targetName = WString(TARGET)
                    userName = WString("ControleGitHubWorker")
                    blobSize = bytes.size
                    blob = memory
                    persist = 2
                }
            credential.write()
            check(api.CredWriteW(credential, 0)) {
                "Falha ao salvar no Gerenciador de Credenciais do Windows (código ${Native.getLastError()})."
            }
        } finally {
            bytes.fill(0)
        }
    }

    override fun read(): String {
        check(System.getProperty("os.name").startsWith("Windows")) { "O Gerenciador de Credenciais requer Windows." }
        val resultPointer = PointerByReference()
        check(api.CredReadW(WString(TARGET), CRED_TYPE_GENERIC, 0, resultPointer)) { "Token ausente no Gerenciador de Credenciais do Windows." }
        val credential = Credential(resultPointer.value).apply { read() }
        return try {
            credential.blob!!
                .getByteArray(0, credential.blobSize)
                .toString(Charsets.UTF_16LE)
                .trimEnd('\u0000')
        } finally {
            api.CredFree(resultPointer.value)
        }
    }

    override fun delete() {
        check(System.getProperty("os.name").startsWith("Windows")) { "O Gerenciador de Credenciais requer Windows." }
        api.CredDeleteW(WString(TARGET), CRED_TYPE_GENERIC, 0)
    }
}

internal fun readConfig(path: Path): List<RepositoryConfig> {
    if (!Files.exists(path)) return emptyList()
    val root = JSONObject(Files.readString(path))
    require(root.length() == 1 && root.has("repositories")) { "Configuração inválida: esperado apenas 'repositories'." }
    val entries = root.getJSONArray("repositories")
    val result =
        (0 until entries.length()).map { index ->
            val item = entries.getJSONObject(index)
            require(item.length() == 2 && item.has("repository") && item.has("bases")) { "Configuração inválida no repositório $index." }
            val repo = item.getString("repository")
            require(repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) { "Nome de repositório inválido na configuração." }
            val basesJson = item.getJSONArray("bases")
            val bases = (0 until basesJson.length()).map { basesJson.getString(it) }.toSet()
            require(bases.isNotEmpty() && bases.all { it.isNotBlank() && it.length <= 255 }) { "Bases inválidas para $repo." }
            RepositoryConfig(repo, bases)
        }
    require(result.map { it.repository.lowercase() }.distinct().size == result.size) { "Repositório repetido na configuração." }
    return result
}

internal class WorkerDatabase(
    path: Path,
) : AutoCloseable {
    private val connection: Connection = DriverManager.getConnection("jdbc:sqlite:$path")

    init {
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA journal_mode=WAL")
            statement.execute("CREATE TABLE IF NOT EXISTS current_queue (repository TEXT, number INTEGER, commit_sha TEXT, position TEXT, reason_code TEXT, action TEXT, observed_at TEXT)")
            statement.execute("CREATE TABLE IF NOT EXISTS history (observed_at TEXT, repository TEXT, number INTEGER, commit_sha TEXT, position TEXT, reason_code TEXT, action TEXT)")
            statement.execute("CREATE TABLE IF NOT EXISTS metadata (key TEXT PRIMARY KEY, value TEXT)")
        }
    }

    fun markOld() {
        connection.createStatement().use { it.execute("INSERT OR REPLACE INTO metadata VALUES ('old','true')") }
    }

    fun isOld(): Boolean = connection.createStatement().use { it.executeQuery("SELECT value FROM metadata WHERE key='old'").use { result -> !result.next() || result.getString(1) != "false" } }

    @Suppress("TooGenericExceptionCaught")
    fun replaceComplete(
        rows: List<StoredRow>,
        at: String,
    ) {
        connection.autoCommit = false
        try {
            connection.createStatement().use { it.executeUpdate("DELETE FROM current_queue") }
            rows.forEach {
                insert("current_queue", it, at)
                insert("history", it, at)
            }
            connection.createStatement().use { it.execute("INSERT OR REPLACE INTO metadata VALUES ('old','false')") }
            connection.commit()
        } catch (error: Exception) {
            connection.rollback()
            throw error
        } finally {
            connection.autoCommit = true
        }
    }

    fun rows(): List<StoredRow> =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT repository,number,commit_sha,position,reason_code,action FROM current_queue ORDER BY repository,number").use { result ->
                buildList { while (result.next()) add(StoredRow(result.getString(1), result.getInt(2), result.getString(3), result.getString(4), result.getString(5), result.getString(6))) }
            }
        }

    fun historyCount(): Int =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(*) FROM history").use { result ->
                result.next()
                result.getInt(1)
            }
        }

    private fun insert(
        table: String,
        row: StoredRow,
        at: String,
    ) {
        connection.prepareStatement("INSERT INTO $table (observed_at,repository,number,commit_sha,position,reason_code,action) VALUES (?,?,?,?,?,?,?)").use { statement ->
            statement.setString(1, at)
            statement.setString(2, row.repository)
            statement.setInt(3, row.number)
            statement.setString(4, row.commit)
            statement.setString(5, row.position)
            statement.setString(6, row.reason)
            statement.setString(7, row.action)
            statement.executeUpdate()
        }
    }

    override fun close() = connection.close()
}

internal data class StoredRow(
    val repository: String,
    val number: Int,
    val commit: String,
    val position: String,
    val reason: String,
    val action: String,
)
