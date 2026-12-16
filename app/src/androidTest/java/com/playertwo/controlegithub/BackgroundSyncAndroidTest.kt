package com.playertwo.controlegithub

import android.app.job.JobInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class BackgroundSyncAndroidTest {
    private lateinit var context: Context
    private lateinit var syncPreferences: SyncPreferences

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        syncPreferences = SyncPreferences(context)
        SyncScheduler.cancel(context)
    }

    @After
    fun tearDown() {
        SyncScheduler.cancel(context)
    }

    @Test
    fun testBuildJobInfo_wifiOnlyAndBatteryConstraints() {
        val jobInfo =
            SyncScheduler.buildJobInfo(
                context = context,
                enabled = true,
                intervalMinutes = 30L,
                wifiOnly = true,
                requiresBatteryNotLow = true,
            )
        assertNotNull(jobInfo)
        jobInfo?.let {
            assertEquals(SyncScheduler.JOB_ID, it.id)
            assertTrue(it.isPeriodic)
            assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, it.networkType)
            assertTrue(it.isRequireBatteryNotLow)
            assertEquals(30 * 60 * 1000L, it.intervalMillis)
        }
    }

    @Test
    fun testBuildJobInfo_anyNetworkAndDisabled() {
        val jobInfoAny =
            SyncScheduler.buildJobInfo(
                context = context,
                enabled = true,
                intervalMinutes = 15L,
                wifiOnly = false,
                requiresBatteryNotLow = false,
            )
        assertNotNull(jobInfoAny)
        jobInfoAny?.let {
            assertEquals(JobInfo.NETWORK_TYPE_ANY, it.networkType)
            assertFalse(it.isRequireBatteryNotLow)
        }

        val jobInfoDisabled =
            SyncScheduler.buildJobInfo(
                context = context,
                enabled = false,
                intervalMinutes = 15L,
                wifiOnly = false,
                requiresBatteryNotLow = true,
            )
        assertNull(jobInfoDisabled)
    }

    @Test
    fun testScheduleAndCancel() {
        assertFalse(SyncScheduler.isScheduled(context))

        val scheduled =
            SyncScheduler.schedule(
                context = context,
                enabled = true,
                intervalMinutes = 15L,
                wifiOnly = false,
                requiresBatteryNotLow = true,
            )
        assertTrue(scheduled)
        assertTrue(SyncScheduler.isScheduled(context))

        SyncScheduler.cancel(context)
        assertFalse(SyncScheduler.isScheduled(context))
    }

    @Test
    fun testScheduleDisabledCancelsJob() {
        SyncScheduler.schedule(
            context = context,
            enabled = true,
            intervalMinutes = 15L,
            wifiOnly = false,
            requiresBatteryNotLow = true,
        )
        assertTrue(SyncScheduler.isScheduled(context))

        val scheduled =
            SyncScheduler.schedule(
                context = context,
                enabled = false,
                intervalMinutes = 15L,
                wifiOnly = false,
                requiresBatteryNotLow = true,
            )
        assertTrue(scheduled)
        assertFalse(SyncScheduler.isScheduled(context))
    }

    @Test
    fun testSyncPreferencesPersistence() =
        runBlocking {
            syncPreferences.setSyncEnabled(false)
            assertEquals(false, syncPreferences.syncEnabled.first())

            syncPreferences.setSyncWifiOnly(true)
            assertEquals(true, syncPreferences.syncWifiOnly.first())

            syncPreferences.setSyncRequiresBatteryNotLow(false)
            assertEquals(false, syncPreferences.syncRequiresBatteryNotLow.first())

            syncPreferences.setSyncIntervalMinutes(45L)
            assertEquals(45L, syncPreferences.syncIntervalMinutes.first())

            // Reset
            syncPreferences.setSyncEnabled(true)
            syncPreferences.setSyncWifiOnly(false)
            syncPreferences.setSyncRequiresBatteryNotLow(true)
            syncPreferences.setSyncIntervalMinutes(15L)
        }

    @Test
    fun testScheduleWithPreferencesReflectsConfiguredSettings() =
        runBlocking {
            // Configure preferences to disabled
            syncPreferences.setSyncEnabled(false)
            val scheduledDisabled = SyncScheduler.schedule(context, syncPreferences)
            assertTrue(scheduledDisabled)
            assertFalse(SyncScheduler.isScheduled(context))

            // Configure preferences to enabled, 60 minutes, wifi only
            syncPreferences.setSyncEnabled(true)
            syncPreferences.setSyncIntervalMinutes(60L)
            syncPreferences.setSyncWifiOnly(true)
            syncPreferences.setSyncRequiresBatteryNotLow(true)

            val scheduledEnabled = SyncScheduler.schedule(context, syncPreferences)
            assertTrue(scheduledEnabled)
            assertTrue(SyncScheduler.isScheduled(context))

            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as android.app.job.JobScheduler
            val pendingJob = scheduler.allPendingJobs.firstOrNull { it.id == SyncScheduler.JOB_ID }
            assertNotNull(pendingJob)
            pendingJob?.let {
                assertTrue(it.isPeriodic)
                assertEquals(60 * 60 * 1000L, it.intervalMillis)
                assertEquals(JobInfo.NETWORK_TYPE_UNMETERED, it.networkType)
                assertTrue(it.isRequireBatteryNotLow)
            }

            // Reset
            SyncScheduler.cancel(context)
            syncPreferences.setSyncEnabled(true)
            syncPreferences.setSyncWifiOnly(false)
            syncPreferences.setSyncRequiresBatteryNotLow(true)
            syncPreferences.setSyncIntervalMinutes(15L)
        }

    @Test
    fun onStopJob_cancelsActiveCallClosesCacheStoreAndSkipsJobFinished() =
        runBlocking {
            val dbName = "test_bg_sync_stop.db"
            context.deleteDatabase(dbName)
            val requestReceived = CountDownLatch(1)
            val releaseServer = CountDownLatch(1)
            val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val serverThread =
                thread(isDaemon = true) {
                    try {
                        serverSocket.accept().use { socket ->
                            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                            reader.readLine()
                            requestReceived.countDown()
                            releaseServer.await(10, TimeUnit.SECONDS)
                        }
                    } catch (_: Exception) {
                        // Socket closed during teardown
                    }
                }

            val createdStore = AtomicReference<SQLiteGitHubCacheStore?>(null)
            val finishCalls = AtomicInteger(0)
            val service =
                BackgroundSyncJobService().apply {
                    attachContextForTest(context)
                    sessionStoreFactory = {
                        fakeSessionStore(
                            SessionCredentials(
                                accessToken = "gho_test_token",
                                userLogin = "octocat",
                            ),
                        )
                    }
                    cacheStoreFactory = { ctx ->
                        SQLiteGitHubCacheStore(ctx, dbName = dbName).also { createdStore.set(it) }
                    }
                    httpClientFactory = {
                        GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:${serverSocket.localPort}/"))
                    }
                    finishJobCallback = { _, _ -> finishCalls.incrementAndGet() }
                }

            try {
                assertTrue(service.onStartJob(null))
                assertTrue("Expected in-flight HTTP request", requestReceived.await(5, TimeUnit.SECONDS))

                val store = createdStore.get()
                assertNotNull(store)
                val db = store!!.readableDatabase
                assertTrue(db.isOpen)

                assertFalse(service.onStopJob(null))
                withTimeout(5_000L) {
                    service.activeJob?.join()
                }

                assertFalse("Cache store database handle should be closed", db.isOpen)
                assertEquals("jobFinished should be skipped after onStopJob", 0, finishCalls.get())
            } finally {
                releaseServer.countDown()
                serverSocket.close()
                serverThread.join(2_000L)
                createdStore.get()?.close()
                context.deleteDatabase(dbName)
            }
        }

    @Test
    fun onStartJob_normalCompletionClosesCacheStoreAndCallsJobFinishedOnce() =
        runBlocking {
            val dbName = "test_bg_sync_complete.db"
            context.deleteDatabase(dbName)
            val serverSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val serverThread =
                thread(isDaemon = true) {
                    try {
                        serverSocket.accept().use { socket ->
                            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.isEmpty()) break
                            }
                            val response = "HTTP/1.1 304 Not Modified\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            socket.getOutputStream().write(response.toByteArray(Charsets.UTF_8))
                            socket.getOutputStream().flush()
                        }
                    } catch (_: Exception) {
                        // Ignore teardown socket errors
                    }
                }

            val createdStore = AtomicReference<SQLiteGitHubCacheStore?>(null)
            val finishCalls = AtomicInteger(0)
            val service =
                BackgroundSyncJobService().apply {
                    attachContextForTest(context)
                    sessionStoreFactory = {
                        fakeSessionStore(
                            SessionCredentials(
                                accessToken = "gho_test_token",
                                userLogin = "octocat",
                            ),
                        )
                    }
                    cacheStoreFactory = { ctx ->
                        SQLiteGitHubCacheStore(ctx, dbName = dbName).also { createdStore.set(it) }
                    }
                    httpClientFactory = {
                        GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:${serverSocket.localPort}/"))
                    }
                    finishJobCallback = { _, wantsReschedule ->
                        assertFalse(wantsReschedule)
                        finishCalls.incrementAndGet()
                    }
                }

            try {
                assertTrue(service.onStartJob(null))
                withTimeout(5_000L) {
                    service.activeJob?.join()
                }

                val store = createdStore.get()
                assertNotNull(store)
                assertEquals(1, finishCalls.get())
            } finally {
                serverSocket.close()
                serverThread.join(2_000L)
                createdStore.get()?.close()
                context.deleteDatabase(dbName)
            }
        }

    @Test
    fun onStartJob_missingCredentialsCallsJobFinishedOnceWithoutOpeningCache() =
        runBlocking {
            val cacheOpened = AtomicInteger(0)
            val finishCalls = AtomicInteger(0)
            val service =
                BackgroundSyncJobService().apply {
                    attachContextForTest(context)
                    sessionStoreFactory = { fakeSessionStore(null) }
                    cacheStoreFactory = { ctx ->
                        cacheOpened.incrementAndGet()
                        SQLiteGitHubCacheStore(ctx, dbName = "test_bg_sync_unused.db")
                    }
                    finishJobCallback = { _, wantsReschedule ->
                        assertFalse(wantsReschedule)
                        finishCalls.incrementAndGet()
                    }
                }

            assertTrue(service.onStartJob(null))
            withTimeout(5_000L) {
                service.activeJob?.join()
            }

            assertEquals(0, cacheOpened.get())
            assertEquals(1, finishCalls.get())
        }

    private fun fakeSessionStore(credentials: SessionCredentials?): SessionCredentialStore =
        object : SessionCredentialStore {
            override suspend fun save(credentials: SessionCredentials) = Unit

            override suspend fun load(): SessionCredentials? = credentials

            override suspend fun clear() = Unit
        }
}
