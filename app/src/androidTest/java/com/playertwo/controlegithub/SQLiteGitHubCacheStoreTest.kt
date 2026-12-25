package com.playertwo.controlegithub

import android.content.Context
import android.content.ContextWrapper
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

@RunWith(AndroidJUnit4::class)
class SQLiteGitHubCacheStoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbName = "test_controlegithub_cache.db"
    private val clock = AtomicLong(1_000_000L)
    private lateinit var store: SQLiteGitHubCacheStore

    @Before
    fun setUp() {
        context.deleteDatabase(dbName)
        store = SQLiteGitHubCacheStore(context, dbName = dbName, nowMillis = { clock.get() })
    }

    @After
    fun tearDown() {
        store.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun putAndGet_storesAndRetrievesPayload() {
        val payload = """[{"id": 1, "name": "repo-one"}]"""
        val saved = store.put("alice", "/user/repos?page=1", payload, statusCode = 200, ttlMillis = 10_000L)
        assertTrue(saved)

        val retrieved = store.get("alice", "/user/repos?page=1")
        assertNotNull(retrieved)
        assertEquals("alice", retrieved?.accountLogin)
        assertEquals("/user/repos?page=1", retrieved?.resourceKey)
        assertEquals(payload, retrieved?.payload)
        assertEquals(200, retrieved?.statusCode)
        assertEquals(1_000_000L, retrieved?.createdAtMillis)
        assertEquals(1_010_000L, retrieved?.expiresAtMillis)
    }

    @Test
    fun get_expiredEntry_returnsNull() {
        store.put("alice", "/user/repos?page=1", "[]", statusCode = 200, ttlMillis = 5_000L)

        // Advance clock past expiration
        clock.set(1_006_000L)

        val retrieved = store.get("alice", "/user/repos?page=1")
        assertNull(retrieved)
    }

    @Test
    fun accountIsolation_userBCannotAccessUserAEntries() {
        val aliceData = """[{"name": "alice-private-repo"}]"""
        val bobData = """[{"name": "bob-repo"}]"""

        store.put("alice", "/user/repos", aliceData)
        store.put("bob", "/user/repos", bobData)

        val aliceCached = store.get("alice", "/user/repos")
        val bobCached = store.get("bob", "/user/repos")

        assertEquals(aliceData, aliceCached?.payload)
        assertEquals(bobData, bobCached?.payload)

        // Querying with non-existent or other accounts returns null
        assertNull(store.get("charlie", "/user/repos"))
    }

    @Test
    fun clearAccount_removesOnlyTargetAccountData() {
        store.put("alice", "/user/repos", "[1]")
        store.put("bob", "/user/repos", "[2]")

        store.clear("alice")

        assertNull(store.get("alice", "/user/repos"))
        assertNotNull(store.get("bob", "/user/repos"))
    }

    @Test
    fun closedAccount_rejectsLateWritesUntilReopened() {
        store.put("alice", "/user/repos", "[1]")
        try {
            AccountCacheWriteBarrier.closeAndRun("Alice") {}
            // Com a linha ainda presente: sem a barreira, a atualização devolveria true.
            assertFalse(store.updateTimestamp("alice", "/user/repos", clock.get()))
            store.clear("alice")

            assertFalse(store.put("alice", "/user/repos", "[1]"))
            val written =
                store.putBatch(
                    listOf(
                        CachePutEntry("alice", "/user/repos", "[1]"),
                        CachePutEntry("bob", "/user/repos", "[2]"),
                    ),
                )
            assertEquals(1, written)
            assertNull(store.get("alice", "/user/repos"))
            assertNotNull(store.get("bob", "/user/repos"))
        } finally {
            AccountCacheWriteBarrier.reopen("alice")
        }
        assertTrue(store.put("alice", "/user/repos", "[1]"))
    }

    @Test
    fun clearAll_removesAllEntries() {
        store.put("alice", "/user/repos", "[1]")
        store.put("bob", "/user/repos", "[2]")

        store.clearAll()

        assertNull(store.get("alice", "/user/repos"))
        assertNull(store.get("bob", "/user/repos"))
    }

    @Test
    fun pruneAccount_capsEntriesAtMaximumLimit() {
        // Insert more than MAX_ENTRIES_PER_ACCOUNT (300)
        for (i in 1..310) {
            clock.addAndGet(100L)
            store.put("alice", "/resource/$i", """{"item": $i}""")
        }

        // Oldest entries 1..10 should have been pruned
        assertNull(store.get("alice", "/resource/1"))
        assertNull(store.get("alice", "/resource/10"))

        // Latest entries 300..310 must be preserved
        assertNotNull(store.get("alice", "/resource/300"))
        assertNotNull(store.get("alice", "/resource/310"))
    }

    @Test
    fun sensitiveEndpointsAndTokens_areRejectedByPut() {
        val tokenPayload = """{"token": "secret", "access_token": "ghp_123456"}"""
        val rejected1 = store.put("alice", "/user/repos", tokenPayload)
        assertFalse(rejected1)
        assertNull(store.get("alice", "/user/repos"))

        val loginKeyRejected = store.put("alice", "/login/oauth/access_token", "{}")
        assertFalse(loginKeyRejected)

        val actionsLogRejected = store.put("alice", "/repos/o/r/actions/jobs/1/logs", "some log")
        assertFalse(actionsLogRejected)
    }

    @Test
    fun putWithEtag_and_updateTimestamp_preservesEtagAndUpdatesExpiration() {
        store.put("alice", "/user/repos", "[1]", etag = "\"etag_1\"", ttlMillis = 10_000L)
        val initial = store.get("alice", "/user/repos")
        assertEquals("\"etag_1\"", initial?.etag)
        assertEquals(1_000_000L, initial?.createdAtMillis)

        clock.set(1_005_000L)
        val updated = store.updateTimestamp("alice", "/user/repos", revalidatedAtMillis = 1_005_000L, etag = "\"etag_2\"")
        assertTrue(updated)

        val retrieved = store.get("alice", "/user/repos")
        assertNotNull(retrieved)
        assertEquals("\"etag_2\"", retrieved?.etag)
        assertEquals(1_005_000L, retrieved?.createdAtMillis)
        assertEquals(1_005_000L + GitHubCacheStore.DEFAULT_TTL_MILLIS, retrieved?.expiresAtMillis)
        assertEquals("[1]", retrieved?.payload)
    }

    @Test
    fun putBatch_storesCacheableEntriesAndRejectsSensitiveEntries() {
        val entries =
            listOf(
                CachePutEntry("alice", "/notifications?all=true&per_page=50", "[]", etag = "\"n1\""),
                CachePutEntry("alice", "/issues?filter=all&state=all&pulls=false&per_page=50", "[]", etag = "\"i1\""),
                CachePutEntry("alice", "/repos/alice/r1/actions/runs?per_page=20", """{"workflow_runs":[]}""", etag = "\"r1\""),
                CachePutEntry("alice", "/oauth/token", """{"access_token":"secret"}"""),
            )

        val written = store.putBatch(entries)
        assertEquals(3, written)
        assertEquals("\"n1\"", store.get("alice", "/notifications?all=true&per_page=50")?.etag)
        assertEquals("\"i1\"", store.get("alice", "/issues?filter=all&state=all&pulls=false&per_page=50")?.etag)
        assertEquals("\"r1\"", store.get("alice", "/repos/alice/r1/actions/runs?per_page=20")?.etag)
        assertNull(store.get("alice", "/oauth/token"))
    }

    @Test
    fun upgradeFromVersion2ToVersion3_createsCompositeIndexesAndPreservesData() {
        val upgradeDbName = "test_controlegithub_cache_v2_upgrade.db"
        context.deleteDatabase(upgradeDbName)
        try {
            val v2Helper =
                object : android.database.sqlite.SQLiteOpenHelper(context, upgradeDbName, null, 2) {
                    override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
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
                        db.execSQL("CREATE INDEX IF NOT EXISTS idx_cache_account ON response_cache (account_login)")
                        db.execSQL(
                            "INSERT INTO response_cache VALUES ('alice', '/user', '{\"login\":\"alice\"}', 200, 1000000, 2000000, '\"v2\"')",
                        )
                    }

                    override fun onUpgrade(
                        db: android.database.sqlite.SQLiteDatabase,
                        oldVersion: Int,
                        newVersion: Int,
                    ) = Unit
                }
            v2Helper.writableDatabase.close()
            v2Helper.close()

            val upgradedStore = SQLiteGitHubCacheStore(context, dbName = upgradeDbName, nowMillis = { 1_500_000L })
            try {
                val preserved = upgradedStore.get("alice", "/user")
                assertNotNull(preserved)
                assertEquals("\"v2\"", preserved?.etag)

                val indexes = mutableSetOf<String>()
                upgradedStore.readableDatabase.rawQuery("PRAGMA index_list('response_cache')", null).use { cursor ->
                    while (cursor.moveToNext()) {
                        indexes.add(cursor.getString(1))
                    }
                }
                assertTrue(indexes.contains(SQLiteGitHubCacheStore.IDX_ACCOUNT_EXPIRES))
                assertTrue(indexes.contains(SQLiteGitHubCacheStore.IDX_ACCOUNT_CREATED))
            } finally {
                upgradedStore.close()
            }
        } finally {
            context.deleteDatabase(upgradeDbName)
        }
    }

    @Test
    fun usesApplicationContextInsteadOfRawContext() {
        val isolatedDbName = "test_controlegithub_cache_app_ctx.db"
        context.deleteDatabase(isolatedDbName)
        val usedAppContext = AtomicBoolean(false)
        val usedRawContext = AtomicBoolean(false)

        val appContextWrapper =
            object : ContextWrapper(context) {
                override fun getDatabasePath(name: String?): File {
                    usedAppContext.set(true)
                    return super.getDatabasePath(name)
                }

                override fun openOrCreateDatabase(
                    name: String?,
                    mode: Int,
                    factory: SQLiteDatabase.CursorFactory?,
                    errorHandler: DatabaseErrorHandler?,
                ): SQLiteDatabase {
                    usedAppContext.set(true)
                    return super.openOrCreateDatabase(name, mode, factory, errorHandler)
                }
            }

        val activityLikeContext =
            object : ContextWrapper(context) {
                override fun getApplicationContext(): Context = appContextWrapper

                override fun getDatabasePath(name: String?): File {
                    usedRawContext.set(true)
                    return super.getDatabasePath(name)
                }

                override fun openOrCreateDatabase(
                    name: String?,
                    mode: Int,
                    factory: SQLiteDatabase.CursorFactory?,
                    errorHandler: DatabaseErrorHandler?,
                ): SQLiteDatabase {
                    usedRawContext.set(true)
                    return super.openOrCreateDatabase(name, mode, factory, errorHandler)
                }
            }

        val scopedStore = SQLiteGitHubCacheStore(activityLikeContext, dbName = isolatedDbName)
        try {
            assertTrue(scopedStore.put("alice", "/user/repos", "[]"))
            assertTrue(usedAppContext.get())
            assertFalse(usedRawContext.get())
        } finally {
            scopedStore.close()
            context.deleteDatabase(isolatedDbName)
        }
    }

    @Test
    fun close_releasesDatabaseHandleAndIsIdempotent() {
        assertTrue(store.put("alice", "/user/repos", "[]"))
        val db = store.readableDatabase
        assertTrue(db.isOpen)

        store.close()
        assertFalse(db.isOpen)

        // Calling close() again should remain safe and idempotent
        store.close()
        assertFalse(db.isOpen)
    }
}
