package com.playertwo.controlegithub

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class CachedResponse(
    val accountLogin: String,
    val resourceKey: String,
    val payload: String,
    val statusCode: Int,
    val createdAtMillis: Long,
    val expiresAtMillis: Long,
    val etag: String? = null,
)

internal data class CachePutEntry(
    val accountLogin: String,
    val resourceKey: String,
    val payload: String,
    val statusCode: Int = 200,
    val ttlMillis: Long = GitHubCacheStore.DEFAULT_TTL_MILLIS,
    val etag: String? = null,
)

internal interface GitHubCacheStore {
    fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse?

    fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int = 200,
        ttlMillis: Long = DEFAULT_TTL_MILLIS,
        etag: String? = null,
    ): Boolean

    fun putBatch(entries: List<CachePutEntry>): Int {
        var written = 0
        for (entry in entries) {
            if (put(
                    accountLogin = entry.accountLogin,
                    resourceKey = entry.resourceKey,
                    payload = entry.payload,
                    statusCode = entry.statusCode,
                    ttlMillis = entry.ttlMillis,
                    etag = entry.etag,
                )
            ) {
                written++
            }
        }
        return written
    }

    fun updateTimestamp(
        accountLogin: String,
        resourceKey: String,
        revalidatedAtMillis: Long,
        ttlMillis: Long = DEFAULT_TTL_MILLIS,
        etag: String? = null,
    ): Boolean

    fun remove(
        accountLogin: String,
        resourceKey: String,
    ): Boolean = false

    fun clear(accountLogin: String): Boolean

    fun clearAll(): Boolean

    companion object {
        const val DEFAULT_TTL_MILLIS = 24 * 60 * 60 * 1000L // 24 hours
        const val MAX_ENTRIES_PER_ACCOUNT = 300
        const val MAX_PAYLOAD_BYTES = 1024 * 1024 // 1 MB per payload
    }
}

internal fun isCacheableResource(
    resourceKey: String,
    payload: String,
): Boolean {
    val normalizedKey = resourceKey.trim().lowercase(Locale.ROOT)
    if (normalizedKey.contains("/login") ||
        normalizedKey.contains("/oauth") ||
        normalizedKey.contains("/device") ||
        normalizedKey.contains("/authorizations") ||
        normalizedKey.contains("/tokens")
    ) {
        return false
    }
    if (normalizedKey.contains("/actions/jobs/") && normalizedKey.contains("/logs")) {
        return false
    }
    if (normalizedKey.contains("/actions/runs/") && normalizedKey.contains("/logs")) {
        return false
    }
    if (payload.contains("\"access_token\"") ||
        payload.contains("\"refresh_token\"") ||
        payload.contains("\"client_secret\"")
    ) {
        return false
    }
    if (payload.length > GitHubCacheStore.MAX_PAYLOAD_BYTES) {
        return false
    }
    return true
}

internal class SQLiteGitHubCacheStore(
    context: Context,
    dbName: String = "controlegithub_cache.db",
    private val nowMillis: () -> Long = System::currentTimeMillis,
) : SQLiteOpenHelper(context.applicationContext ?: context, dbName, null, DATABASE_VERSION),
    GitHubCacheStore {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS response_cache (
                account_login TEXT NOT NULL,
                resource_key TEXT NOT NULL,
                payload TEXT NOT NULL,
                status_code INTEGER NOT NULL,
                created_at INTEGER NOT NULL,
                expires_at INTEGER NOT NULL,
                etag TEXT,
                PRIMARY KEY (account_login, resource_key)
            )
            """.trimIndent(),
        )
        db.execSQL(CREATE_IDX_ACCOUNT_SQL)
        db.execSQL(CREATE_IDX_ACCOUNT_EXPIRES_SQL)
        db.execSQL(CREATE_IDX_ACCOUNT_CREATED_SQL)
    }

    override fun onUpgrade(
        db: SQLiteDatabase,
        oldVersion: Int,
        newVersion: Int,
    ) {
        if (oldVersion < 2) {
            try {
                db.execSQL("ALTER TABLE response_cache ADD COLUMN etag TEXT")
            } catch (_: Exception) {
                db.execSQL("DROP TABLE IF EXISTS response_cache")
                onCreate(db)
                return
            }
        }
        if (oldVersion < 3) {
            db.execSQL(CREATE_IDX_ACCOUNT_EXPIRES_SQL)
            db.execSQL(CREATE_IDX_ACCOUNT_CREATED_SQL)
        }
    }

    override fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse? {
        val cleanAccount = accountLogin.trim().lowercase(Locale.ROOT)
        val cleanKey = resourceKey.trim()
        val now = nowMillis()
        return try {
            val cursor =
                readableDatabase.query(
                    TABLE_NAME,
                    arrayOf(COL_ACCOUNT, COL_KEY, COL_PAYLOAD, COL_STATUS, COL_CREATED, COL_EXPIRES, COL_ETAG),
                    "$COL_ACCOUNT = ? AND $COL_KEY = ? AND $COL_EXPIRES > ?",
                    arrayOf(cleanAccount, cleanKey, now.toString()),
                    null,
                    null,
                    null,
                )
            cursor.use {
                if (it.moveToFirst()) {
                    CachedResponse(
                        accountLogin = it.getString(0),
                        resourceKey = it.getString(1),
                        payload = it.getString(2),
                        statusCode = it.getInt(3),
                        createdAtMillis = it.getLong(4),
                        expiresAtMillis = it.getLong(5),
                        etag = it.getString(6),
                    )
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    override fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int,
        ttlMillis: Long,
        etag: String?,
    ): Boolean =
        putBatch(
            listOf(
                CachePutEntry(
                    accountLogin = accountLogin,
                    resourceKey = resourceKey,
                    payload = payload,
                    statusCode = statusCode,
                    ttlMillis = ttlMillis,
                    etag = etag,
                ),
            ),
        ) > 0

    override fun putBatch(entries: List<CachePutEntry>): Int {
        if (entries.isEmpty()) return 0
        val cacheableEntries =
            entries.mapNotNull { entry ->
                val cleanAccount = entry.accountLogin.trim().lowercase(Locale.ROOT)
                val cleanKey = entry.resourceKey.trim()
                if (!isCacheableResource(cleanKey, entry.payload)) {
                    null
                } else {
                    entry.copy(accountLogin = cleanAccount, resourceKey = cleanKey)
                }
            }
        if (cacheableEntries.isEmpty()) return 0

        val accounts = cacheableEntries.mapTo(mutableSetOf()) { it.accountLogin }
        return AccountCacheWriteBarrier.withOpenAccounts(accounts) { openAccounts ->
            val acceptedEntries = cacheableEntries.filter { it.accountLogin in openAccounts }
            if (acceptedEntries.isEmpty()) return@withOpenAccounts 0

            val now = nowMillis()
            val affectedAccounts = LinkedHashSet<String>()
            try {
                val db = writableDatabase
                db.beginTransaction()
                var written = 0
                try {
                    for (entry in acceptedEntries) {
                        val values =
                            ContentValues().apply {
                                put(COL_ACCOUNT, entry.accountLogin)
                                put(COL_KEY, entry.resourceKey)
                                put(COL_PAYLOAD, entry.payload)
                                put(COL_STATUS, entry.statusCode)
                                put(COL_CREATED, now)
                                put(COL_EXPIRES, now + entry.ttlMillis)
                                put(COL_ETAG, entry.etag)
                            }
                        db.insertWithOnConflict(TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_REPLACE)
                        affectedAccounts.add(entry.accountLogin)
                        written++
                    }
                    for (account in affectedAccounts) {
                        pruneAccount(db, account)
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                written
            } catch (_: Exception) {
                0
            }
        }
    }

    override fun updateTimestamp(
        accountLogin: String,
        resourceKey: String,
        revalidatedAtMillis: Long,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        val cleanAccount = accountLogin.trim().lowercase(Locale.ROOT)
        val cleanKey = resourceKey.trim()
        val expires = revalidatedAtMillis + ttlMillis
        return AccountCacheWriteBarrier.withOpenAccounts(setOf(cleanAccount)) { openAccounts ->
            if (cleanAccount !in openAccounts) return@withOpenAccounts false
            try {
                val values =
                    ContentValues().apply {
                        put(COL_CREATED, revalidatedAtMillis)
                        put(COL_EXPIRES, expires)
                        if (etag != null) put(COL_ETAG, etag)
                    }
                writableDatabase.update(
                    TABLE_NAME,
                    values,
                    "$COL_ACCOUNT = ? AND $COL_KEY = ?",
                    arrayOf(cleanAccount, cleanKey),
                ) > 0
            } catch (_: Exception) {
                false
            }
        }
    }

    override fun remove(
        accountLogin: String,
        resourceKey: String,
    ): Boolean {
        val cleanAccount = accountLogin.trim().lowercase(Locale.ROOT)
        val cleanKey = resourceKey.trim()
        return try {
            writableDatabase.delete(
                TABLE_NAME,
                "$COL_ACCOUNT = ? AND $COL_KEY = ?",
                arrayOf(cleanAccount, cleanKey),
            ) > 0
        } catch (_: Exception) {
            false
        }
    }

    override fun clear(accountLogin: String): Boolean {
        val cleanAccount = accountLogin.trim().lowercase(Locale.ROOT)
        return try {
            writableDatabase.delete(TABLE_NAME, "$COL_ACCOUNT = ?", arrayOf(cleanAccount))
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun clearAll(): Boolean =
        try {
            writableDatabase.delete(TABLE_NAME, null, null)
            true
        } catch (_: Exception) {
            false
        }

    private fun pruneAccount(
        db: SQLiteDatabase,
        accountLogin: String,
    ) {
        try {
            val now = nowMillis()
            db.delete(TABLE_NAME, "$COL_ACCOUNT = ? AND $COL_EXPIRES <= ?", arrayOf(accountLogin, now.toString()))
            db.execSQL(
                """
                DELETE FROM $TABLE_NAME WHERE $COL_ACCOUNT = ? AND $COL_KEY NOT IN (
                    SELECT $COL_KEY FROM $TABLE_NAME WHERE $COL_ACCOUNT = ?
                    ORDER BY $COL_CREATED DESC LIMIT ?
                )
                """.trimIndent(),
                arrayOf(accountLogin, accountLogin, GitHubCacheStore.MAX_ENTRIES_PER_ACCOUNT.toString()),
            )
        } catch (_: Exception) {
            // best-effort pruning
        }
    }

    internal companion object {
        const val DATABASE_VERSION = 3
        const val TABLE_NAME = "response_cache"
        const val COL_ACCOUNT = "account_login"
        const val COL_KEY = "resource_key"
        const val COL_PAYLOAD = "payload"
        const val COL_STATUS = "status_code"
        const val COL_CREATED = "created_at"
        const val COL_EXPIRES = "expires_at"
        const val COL_ETAG = "etag"
        const val IDX_ACCOUNT = "idx_cache_account"
        const val IDX_ACCOUNT_EXPIRES = "idx_cache_account_expires"
        const val IDX_ACCOUNT_CREATED = "idx_cache_account_created"
        const val CREATE_IDX_ACCOUNT_SQL =
            "CREATE INDEX IF NOT EXISTS $IDX_ACCOUNT ON $TABLE_NAME ($COL_ACCOUNT)"
        const val CREATE_IDX_ACCOUNT_EXPIRES_SQL =
            "CREATE INDEX IF NOT EXISTS $IDX_ACCOUNT_EXPIRES ON $TABLE_NAME ($COL_ACCOUNT, $COL_EXPIRES)"
        const val CREATE_IDX_ACCOUNT_CREATED_SQL =
            "CREATE INDEX IF NOT EXISTS $IDX_ACCOUNT_CREATED ON $TABLE_NAME ($COL_ACCOUNT, $COL_CREATED)"
    }
}

internal val LocalOfflineReconnect = staticCompositionLocalOf<(() -> Unit)?> { null }

private const val MILLIS_PER_MINUTE = 60_000L
private const val MILLIS_PER_HOUR = 3_600_000L
private const val MILLIS_PER_DAY = 86_400_000L

internal fun formatOfflineCacheSummary(
    cachedAtMillis: Long?,
    locale: Locale,
    nowMillis: Long = System.currentTimeMillis(),
): String {
    if (cachedAtMillis == null || cachedAtMillis <= 0L) {
        return "Modo offline · Dados salvos localmente · Reconecta automaticamente"
    }
    val elapsedMillis = (nowMillis - cachedAtMillis).coerceAtLeast(0L)
    val ageLabel =
        when {
            elapsedMillis < MILLIS_PER_MINUTE -> "agora"
            elapsedMillis < MILLIS_PER_HOUR -> "há ${elapsedMillis / MILLIS_PER_MINUTE} min"
            elapsedMillis < MILLIS_PER_DAY -> "há ${elapsedMillis / MILLIS_PER_HOUR} h"
            else -> SimpleDateFormat("dd/MM/yyyy HH:mm", locale).format(Date(cachedAtMillis))
        }
    return "Modo offline · Dados salvos $ageLabel · Reconecta automaticamente"
}

/** O selo de leitura salva, abrindo e recolhendo com a lista. */
@Composable
internal fun OfflineCacheNotice(
    isOffline: Boolean,
    cachedAtMillis: Long?,
) = NoticeSlot(rememberOfflineNotice(isOffline, cachedAtMillis)) { OfflineCacheBadge(it.cachedAtMillis) }

/** Quando a leitura mostrada foi salva; nulo se não há registro. */
internal data class OfflineSince(
    val cachedAtMillis: Long?,
)

@Composable
internal fun rememberOfflineNotice(
    isOffline: Boolean,
    cachedAtMillis: Long?,
): NoticeState<OfflineSince> = rememberNotice(OfflineSince(cachedAtMillis).takeIf { isOffline })

@Composable
internal fun OfflineCacheBadge(
    cachedAtMillis: Long?,
    modifier: Modifier = Modifier,
    message: String? = null,
    onReconnect: (() -> Unit)? = LocalOfflineReconnect.current,
) {
    val locale = LocalConfiguration.current.locales[0]
    val bannerText = message ?: formatOfflineCacheSummary(cachedAtMillis, locale)
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("cache-offline-indicator")
                .then(if (onReconnect == null) Modifier.politeLiveRegion() else Modifier),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = "Modo offline",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = bannerText,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier =
                    Modifier
                        .weight(1f)
                        .then(if (onReconnect != null) Modifier.politeLiveRegion() else Modifier),
            )
            if (onReconnect != null) {
                TextButton(
                    onClick = onReconnect,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.minTouchTargetHeight().testTag("offline_reconnect_button"),
                ) {
                    Text(
                        text = "Reconectar",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
