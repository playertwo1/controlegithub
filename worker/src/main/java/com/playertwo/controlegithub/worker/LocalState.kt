package com.playertwo.controlegithub.worker

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import org.json.JSONException
import org.json.JSONObject
import org.sqlite.SQLiteConfig
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.sql.Connection
import java.sql.DriverManager
import java.util.Locale

private const val CONFIG_ROOT_FIELDS = 1
private const val CONFIG_ENTRY_FIELDS = 2
private const val MAX_BRANCH_LENGTH = 255
private const val BUSY_TIMEOUT_MILLIS = 5_000
private const val LAST_WRITTEN_BYTES = 8
private const val PERSIST_LOCAL_MACHINE = 2
private val repositoryPattern = Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")

internal data class RepositoryConfig(
    val repository: String,
    val bases: Set<String>,
)

internal class WorkerPaths(
    private val root: Path,
) {
    val database: Path = root.resolve("worker.sqlite")
    val config: Path = root.resolve("config.json")
    val lock: Path = root.resolve("worker.lock")

    fun prepare() = Files.createDirectories(root)
}

internal class InstanceLock(
    path: Path,
) : AutoCloseable {
    private val channel: FileChannel
    private val fileLock: java.nio.channels.FileLock

    init {
        Files.createDirectories(path.parent)
        channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE)
        fileLock =
            try {
                channel.tryLock() ?: run {
                    channel.close()
                    throw WorkerException(WorkerErrorCode.INSTANCE_ALREADY_RUNNING)
                }
            } catch (error: OverlappingFileLockException) {
                channel.close()
                throw WorkerException(WorkerErrorCode.INSTANCE_ALREADY_RUNNING, cause = error)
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

internal class WindowsTokenVault(
    private val targetName: String = DEFAULT_TARGET,
    private val userNameValue: String = DEFAULT_USER_NAME,
) : WorkerTokenStore {
    @Structure.FieldOrder(
        "flags",
        "type",
        "targetName",
        "comment",
        "lastWritten",
        "blobSize",
        "blob",
        "persist",
        "attributeCount",
        "attributes",
        "targetAlias",
        "userName",
    )
    internal class Credential(
        pointer: Pointer? = null,
    ) : Structure(pointer) {
        @JvmField var flags = 0

        @JvmField var type = 0

        @JvmField var targetName: WString? = null

        @JvmField var comment: WString? = null

        @JvmField var lastWritten = ByteArray(LAST_WRITTEN_BYTES)

        @JvmField var blobSize = 0

        @JvmField var blob: Pointer? = null

        @JvmField var persist = PERSIST_LOCAL_MACHINE

        @JvmField var attributeCount = 0

        @JvmField var attributes: Pointer? = null

        @JvmField var targetAlias: WString? = null

        @JvmField var userName: WString? = null
    }

    @Suppress("FunctionName")
    internal interface WinCredApi : StdCallLibrary {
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
        workerGuard(isWindows(), WorkerErrorCode.VAULT_UNAVAILABLE)
        val bytes = String(token).toByteArray(Charsets.UTF_16LE)
        try {
            val memory = Memory(bytes.size.toLong())
            memory.write(0, bytes, 0, bytes.size)
            val credential =
                Credential().apply {
                    type = CRED_TYPE_GENERIC
                    targetName = WString(this@WindowsTokenVault.targetName)
                    userName = WString(userNameValue)
                    blobSize = bytes.size
                    blob = memory
                    persist = PERSIST_LOCAL_MACHINE
                }
            credential.write()
            workerGuard(api.CredWriteW(credential, 0), WorkerErrorCode.VAULT_WRITE_FAILED)
        } finally {
            bytes.fill(0)
        }
    }

    override fun read(): String {
        workerGuard(isWindows(), WorkerErrorCode.VAULT_UNAVAILABLE)
        val resultPointer = PointerByReference()
        workerGuard(
            api.CredReadW(WString(targetName), CRED_TYPE_GENERIC, 0, resultPointer),
            WorkerErrorCode.VAULT_MISSING_TOKEN,
        )
        val credential = Credential(resultPointer.value).apply { read() }
        return try {
            val blob = credential.blob ?: throw WorkerException(WorkerErrorCode.VAULT_MISSING_TOKEN)
            blob
                .getByteArray(0, credential.blobSize)
                .toString(Charsets.UTF_16LE)
                .trimEnd('\u0000')
        } finally {
            api.CredFree(resultPointer.value)
        }
    }

    override fun delete() {
        workerGuard(isWindows(), WorkerErrorCode.VAULT_UNAVAILABLE)
        api.CredDeleteW(WString(targetName), CRED_TYPE_GENERIC, 0)
    }

    private fun isWindows(): Boolean = System.getProperty("os.name").startsWith("Windows")

    companion object {
        const val DEFAULT_TARGET = "ControleGitHubWorker.ReadOnly"
        const val DEFAULT_USER_NAME = "ControleGitHubWorker"
        private const val CRED_TYPE_GENERIC = 1
    }
}

internal fun readConfig(path: Path): List<RepositoryConfig> {
    if (!Files.exists(path)) return emptyList()
    return try {
        val root = JSONObject(Files.readString(path))
        workerGuard(
            root.length() == CONFIG_ROOT_FIELDS && root.has("repositories"),
            WorkerErrorCode.INVALID_CONFIG,
        )
        val entries = root.getJSONArray("repositories")
        val result =
            (0 until entries.length()).map { index ->
                val item = entries.getJSONObject(index)
                workerGuard(
                    item.length() == CONFIG_ENTRY_FIELDS && item.has("repository") && item.has("bases"),
                    WorkerErrorCode.INVALID_CONFIG,
                )
                val repo = item.getString("repository")
                workerGuard(repositoryPattern.matches(repo), WorkerErrorCode.INVALID_CONFIG)
                val basesJson = item.getJSONArray("bases")
                val bases = (0 until basesJson.length()).map { basesJson.getString(it) }.toSet()
                workerGuard(
                    bases.isNotEmpty() && bases.all { it.isNotBlank() && it.length <= MAX_BRANCH_LENGTH },
                    WorkerErrorCode.INVALID_CONFIG,
                )
                RepositoryConfig(repo, bases)
            }
        val uniqueRepos = result.map { it.repository.lowercase(Locale.ROOT) }.distinct().size
        workerGuard(uniqueRepos == result.size, WorkerErrorCode.INVALID_CONFIG)
        result
    } catch (error: JSONException) {
        throw WorkerException(WorkerErrorCode.INVALID_CONFIG, cause = error)
    }
}

internal class WorkerDatabase(
    path: Path,
    readOnly: Boolean = false,
) : AutoCloseable {
    private val connection: Connection =
        DriverManager.getConnection(
            "jdbc:sqlite:$path",
            SQLiteConfig()
                .apply {
                    if (readOnly) setReadOnly(true)
                    setBusyTimeout(BUSY_TIMEOUT_MILLIS)
                }.toProperties(),
        )

    init {
        if (!readOnly) {
            connection.createStatement().use { statement ->
                statement.execute("PRAGMA journal_mode=WAL")
                statement.execute(CREATE_CURRENT_QUEUE_SQL)
                statement.execute(CREATE_HISTORY_SQL)
                statement.execute(CREATE_METADATA_SQL)
            }
            ensureColumn("current_queue", "base_branch", "TEXT NOT NULL DEFAULT ''")
            ensureColumn("current_queue", "queue_order", "INTEGER NOT NULL DEFAULT 0")
            ensureColumn("history", "base_branch", "TEXT NOT NULL DEFAULT ''")
        }
    }

    private fun ensureColumn(
        table: String,
        column: String,
        definition: String,
    ) {
        val existing = mutableSetOf<String>()
        connection.createStatement().use { statement ->
            statement.executeQuery("PRAGMA table_info($table)").use { result ->
                while (result.next()) existing += result.getString("name")
            }
            if (column !in existing) {
                statement.execute("ALTER TABLE $table ADD COLUMN $column $definition")
            }
        }
    }

    fun markOld() {
        connection.createStatement().use {
            it.execute("INSERT OR REPLACE INTO metadata (key, value) VALUES ('old', 'true')")
        }
    }

    fun isOld(): Boolean =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT value FROM metadata WHERE key = 'old'").use { result ->
                !result.next() || result.getString(1) != "false"
            }
        }

    fun lastObservedAt(): String? =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT value FROM metadata WHERE key = 'last_observed_at'").use { result ->
                if (result.next()) result.getString(1) else null
            }
        }

    fun replaceComplete(
        rows: List<StoredRow>,
        at: String,
    ) {
        var committed = false
        connection.autoCommit = false
        try {
            val previousByKey = rows().associateBy { it.repository to it.number }
            connection.createStatement().use { it.executeUpdate("DELETE FROM current_queue") }
            rows.forEach { row ->
                insertQueueRow(connection, "current_queue", row, at, includeOrder = true)
                val previous = previousByKey[row.repository to row.number]
                if (previous == null || row.historyChangedFrom(previous)) {
                    insertQueueRow(connection, "history", row, at, includeOrder = false)
                }
            }
            writeMetadata(connection, "old", "false")
            writeMetadata(connection, "last_observed_at", at)
            connection.commit()
            committed = true
        } finally {
            if (!committed) runCatching { connection.rollback() }
            connection.autoCommit = true
        }
    }

    fun rows(): List<StoredRow> =
        connection.createStatement().use { statement ->
            statement
                .executeQuery(
                    "SELECT repository, base_branch, queue_order, number, commit_sha, position, " +
                        "reason_code, action, observed_at " +
                        "FROM current_queue ORDER BY queue_order ASC, repository ASC, number ASC",
                ).use { result ->
                    buildList {
                        while (result.next()) {
                            add(
                                StoredRow(
                                    repository = result.getString("repository"),
                                    baseBranch = result.getString("base_branch"),
                                    queueOrder = result.getInt("queue_order"),
                                    number = result.getInt("number"),
                                    commit = result.getString("commit_sha"),
                                    position = result.getString("position"),
                                    reason = result.getString("reason_code"),
                                    action = result.getString("action"),
                                    observedAt = result.getString("observed_at"),
                                ),
                            )
                        }
                    }
                }
        }

    fun historyCount(): Int =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(*) FROM history").use { result ->
                result.next()
                result.getInt(1)
            }
        }

    override fun close() = connection.close()

    companion object {
        private const val CREATE_CURRENT_QUEUE_SQL =
            "CREATE TABLE IF NOT EXISTS current_queue (" +
                "repository TEXT, base_branch TEXT, queue_order INTEGER, number INTEGER, " +
                "commit_sha TEXT, position TEXT, reason_code TEXT, action TEXT, observed_at TEXT)"
        private const val CREATE_HISTORY_SQL =
            "CREATE TABLE IF NOT EXISTS history (" +
                "observed_at TEXT, repository TEXT, base_branch TEXT, number INTEGER, " +
                "commit_sha TEXT, position TEXT, reason_code TEXT, action TEXT)"
        private const val CREATE_METADATA_SQL =
            "CREATE TABLE IF NOT EXISTS metadata (key TEXT PRIMARY KEY, value TEXT)"
    }
}

private fun writeMetadata(
    connection: Connection,
    key: String,
    value: String,
) {
    connection.prepareStatement("INSERT OR REPLACE INTO metadata (key, value) VALUES (?, ?)").use { statement ->
        statement.setString(1, key)
        statement.setString(2, value)
        statement.executeUpdate()
    }
}

private fun insertQueueRow(
    connection: Connection,
    table: String,
    row: StoredRow,
    at: String,
    includeOrder: Boolean,
) {
    val sql =
        if (includeOrder) {
            "INSERT INTO $table (repository, base_branch, queue_order, number, commit_sha, " +
                "position, reason_code, action, observed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
        } else {
            "INSERT INTO $table (repository, base_branch, number, commit_sha, " +
                "position, reason_code, action, observed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
        }
    connection.prepareStatement(sql).use { statement ->
        var idx = 1
        statement.setString(idx++, row.repository)
        statement.setString(idx++, row.baseBranch)
        if (includeOrder) statement.setInt(idx++, row.queueOrder)
        statement.setInt(idx++, row.number)
        statement.setString(idx++, row.commit)
        statement.setString(idx++, row.position)
        statement.setString(idx++, row.reason)
        statement.setString(idx++, row.action)
        statement.setString(idx, at)
        statement.executeUpdate()
    }
}

internal data class StoredRow(
    val repository: String,
    val baseBranch: String,
    val queueOrder: Int,
    val number: Int,
    val commit: String,
    val position: String,
    val reason: String,
    val action: String,
    val observedAt: String = "",
) {
    fun historyChangedFrom(previous: StoredRow): Boolean =
        commit != previous.commit ||
            position != previous.position ||
            reason != previous.reason ||
            action != previous.action
}
