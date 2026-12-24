package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GitHubCacheTest {
    @Test
    fun cacheWriteBarrierClosesReopensAndNormalizesAccounts() {
        AccountCacheWriteBarrier.reopen(" Alice ")

        assertTrue(AccountCacheWriteBarrier.withOpenAccounts(setOf("ALICE")) { "alice" in it })
        AccountCacheWriteBarrier.closeAndRun(" ALIce ") {}
        assertFalse(AccountCacheWriteBarrier.withOpenAccounts(setOf("alice")) { "alice" in it })
        assertTrue(AccountCacheWriteBarrier.withOpenAccounts(setOf("bob")) { "bob" in it })

        AccountCacheWriteBarrier.reopen(" Alice ")
        assertTrue(AccountCacheWriteBarrier.withOpenAccounts(setOf("ALICE")) { "alice" in it })
    }

    @Test
    fun closingWaitsForInFlightWriteThenClearsItUnderTheSameLock() {
        AccountCacheWriteBarrier.reopen("alice")
        val writeStarted = CountDownLatch(1)
        val allowWriteFinish = CountDownLatch(1)
        val closeStarted = CountDownLatch(1)
        val closeFinished = CountDownLatch(1)
        var hasData = false

        val writer =
            Thread {
                AccountCacheWriteBarrier.withOpenAccounts(setOf("alice")) { openAccounts ->
                    if ("alice" in openAccounts) {
                        writeStarted.countDown()
                        check(allowWriteFinish.await(5, TimeUnit.SECONDS))
                        hasData = true
                    }
                }
            }
        writer.start()
        assertTrue(writeStarted.await(5, TimeUnit.SECONDS))

        val closer =
            Thread {
                closeStarted.countDown()
                AccountCacheWriteBarrier.closeAndRun("alice") {
                    hasData = false
                }
                closeFinished.countDown()
            }
        closer.start()
        assertTrue(closeStarted.await(5, TimeUnit.SECONDS))
        allowWriteFinish.countDown()

        assertTrue(closeFinished.await(5, TimeUnit.SECONDS))
        writer.join(5_000)
        closer.join(5_000)
        assertFalse(hasData)
        assertTrue(AccountCacheWriteBarrier.isClosed("alice"))
    }

    @Test
    fun rejectsSensitiveOAuthAndAuthRoutes() {
        val payload = """[{"id": 1, "name": "repo"}]"""

        assertFalse(isCacheableResource("/login/oauth/authorize", payload))
        assertFalse(isCacheableResource("/login/oauth/access_token", payload))
        assertFalse(isCacheableResource("/oauth/token", payload))
        assertFalse(isCacheableResource("/user/authorizations", payload))
        assertFalse(isCacheableResource("/authorizations/123", payload))
        assertFalse(isCacheableResource("/tokens", payload))
        assertFalse(isCacheableResource("/login/device/code", payload))
    }

    @Test
    fun rejectsActionsRawLogs() {
        val payload = "raw log content"

        assertFalse(isCacheableResource("/repos/octocat/hello-world/actions/jobs/12345/logs", payload))
        assertFalse(isCacheableResource("/repos/octocat/hello-world/actions/runs/67890/logs", payload))
    }

    @Test
    fun rejectsPayloadsContainingCredentialsOrSecrets() {
        val tokenPayload = """{"access_token": "gho_secret123", "token_type": "bearer"}"""
        val refreshPayload = """{"refresh_token": "ghr_secret456"}"""
        val secretPayload = """{"client_secret": "my_super_secret"}"""

        assertFalse(isCacheableResource("/user/repos", tokenPayload))
        assertFalse(isCacheableResource("/user/repos", refreshPayload))
        assertFalse(isCacheableResource("/user/repos", secretPayload))
    }

    @Test
    fun rejectsPayloadExceedingSizeLimit() {
        val hugePayload = "x".repeat(GitHubCacheStore.MAX_PAYLOAD_BYTES + 1)
        assertFalse(isCacheableResource("/user/repos", hugePayload))
    }

    @Test
    fun acceptsStandardReadRoutes() {
        val normalPayload = """[{"id": 42, "name": "controlegithub"}]"""

        assertTrue(isCacheableResource("/user/repos?per_page=100", normalPayload))
        assertTrue(isCacheableResource("/search/issues?q=state%3Aopen", normalPayload))
        assertTrue(isCacheableResource("/notifications?all=true", normalPayload))
        assertTrue(isCacheableResource("/repos/octocat/hello-world/pulls/1", normalPayload))
    }

    @Test
    fun cachedResponseModelIntegrity() {
        val item =
            CachedResponse(
                accountLogin = "octocat",
                resourceKey = "/user/repos",
                payload = "[]",
                statusCode = 200,
                createdAtMillis = 1000L,
                expiresAtMillis = 2000L,
            )

        assertEquals("octocat", item.accountLogin)
        assertEquals("/user/repos", item.resourceKey)
        assertEquals("[]", item.payload)
        assertEquals(200, item.statusCode)
        assertEquals(1000L, item.createdAtMillis)
        assertEquals(2000L, item.expiresAtMillis)
    }

    @Test
    fun schemaVersionIsThreeWithCompositeIndexes() {
        assertEquals(3, SQLiteGitHubCacheStore.DATABASE_VERSION)
        assertTrue(SQLiteGitHubCacheStore.CREATE_IDX_ACCOUNT_EXPIRES_SQL.contains("(account_login, expires_at)"))
        assertTrue(SQLiteGitHubCacheStore.CREATE_IDX_ACCOUNT_CREATED_SQL.contains("(account_login, created_at)"))
    }

    @Test
    fun defaultPutBatchDelegatesAndFiltersNonCacheableEntries() {
        val writtenKeys = mutableListOf<String>()
        val store =
            object : GitHubCacheStore {
                override fun get(
                    accountLogin: String,
                    resourceKey: String,
                ): CachedResponse? = null

                override fun put(
                    accountLogin: String,
                    resourceKey: String,
                    payload: String,
                    statusCode: Int,
                    ttlMillis: Long,
                    etag: String?,
                ): Boolean {
                    if (!isCacheableResource(resourceKey, payload)) return false
                    writtenKeys += resourceKey
                    return true
                }

                override fun updateTimestamp(
                    accountLogin: String,
                    resourceKey: String,
                    revalidatedAtMillis: Long,
                    ttlMillis: Long,
                    etag: String?,
                ): Boolean = false

                override fun clear(accountLogin: String): Boolean = true

                override fun clearAll(): Boolean = true
            }

        val count =
            store.putBatch(
                listOf(
                    CachePutEntry("octocat", "/notifications", "[]", etag = "\"e1\""),
                    CachePutEntry("octocat", "/oauth/token", """{"access_token":"secret"}"""),
                    CachePutEntry("octocat", "/issues", "[]", etag = "\"e2\""),
                ),
            )

        assertEquals(2, count)
        assertEquals(listOf("/notifications", "/issues"), writtenKeys)
    }
}
