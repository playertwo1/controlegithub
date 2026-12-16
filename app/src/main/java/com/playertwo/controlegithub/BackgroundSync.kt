package com.playertwo.controlegithub

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

internal class SyncPreferences(
    context: Context,
) {
    private val dataStore = context.applicationContext.preferencesDataStore

    val syncEnabled: Flow<Boolean> =
        dataStore.data.map { preferences ->
            preferences[KEY_SYNC_ENABLED] ?: true
        }

    val syncWifiOnly: Flow<Boolean> =
        dataStore.data.map { preferences ->
            preferences[KEY_SYNC_WIFI_ONLY] ?: false
        }

    val syncRequiresBatteryNotLow: Flow<Boolean> =
        dataStore.data.map { preferences ->
            preferences[KEY_SYNC_BATTERY_NOT_LOW] ?: true
        }

    val syncIntervalMinutes: Flow<Long> =
        dataStore.data.map { preferences ->
            preferences[KEY_SYNC_INTERVAL_MINUTES] ?: 15L
        }

    suspend fun setSyncEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_SYNC_ENABLED] = enabled }
    }

    suspend fun setSyncWifiOnly(wifiOnly: Boolean) {
        dataStore.edit { it[KEY_SYNC_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setSyncRequiresBatteryNotLow(requiresBatteryNotLow: Boolean) {
        dataStore.edit { it[KEY_SYNC_BATTERY_NOT_LOW] = requiresBatteryNotLow }
    }

    suspend fun setSyncIntervalMinutes(minutes: Long) {
        dataStore.edit { it[KEY_SYNC_INTERVAL_MINUTES] = maxOf(15L, minutes) }
    }

    companion object {
        private val KEY_SYNC_ENABLED = booleanPreferencesKey("sync_enabled")
        private val KEY_SYNC_WIFI_ONLY = booleanPreferencesKey("sync_wifi_only")
        private val KEY_SYNC_BATTERY_NOT_LOW = booleanPreferencesKey("sync_requires_battery_not_low")
        private val KEY_SYNC_INTERVAL_MINUTES = longPreferencesKey("sync_interval_minutes")
    }
}

internal object SyncScheduler {
    const val JOB_ID = 2026
    const val MIN_INTERVAL_MINUTES = 15L

    fun calculatePeriodMillis(intervalMinutes: Long): Long = maxOf(intervalMinutes, MIN_INTERVAL_MINUTES) * 60 * 1000L

    fun resolveRequiredNetworkType(wifiOnly: Boolean): Int = if (wifiOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY

    fun buildJobInfo(
        context: Context,
        enabled: Boolean,
        intervalMinutes: Long,
        wifiOnly: Boolean,
        requiresBatteryNotLow: Boolean,
    ): JobInfo? {
        if (!enabled) return null
        val component = ComponentName(context, BackgroundSyncJobService::class.java)
        val periodMillis = calculatePeriodMillis(intervalMinutes)
        val networkType = resolveRequiredNetworkType(wifiOnly)

        return JobInfo
            .Builder(JOB_ID, component)
            .setPeriodic(periodMillis)
            .setRequiredNetworkType(networkType)
            .setRequiresBatteryNotLow(requiresBatteryNotLow)
            .setPersisted(false)
            .build()
    }

    fun schedule(
        context: Context,
        enabled: Boolean,
        intervalMinutes: Long,
        wifiOnly: Boolean,
        requiresBatteryNotLow: Boolean,
    ): Boolean {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return false
        if (!enabled) {
            scheduler.cancel(JOB_ID)
            return true
        }
        val jobInfo = buildJobInfo(context, enabled, intervalMinutes, wifiOnly, requiresBatteryNotLow) ?: return false
        return scheduler.schedule(jobInfo) == JobScheduler.RESULT_SUCCESS
    }

    suspend fun schedule(
        context: Context,
        preferences: SyncPreferences = SyncPreferences(context),
    ): Boolean {
        val enabled = preferences.syncEnabled.first()
        val interval = preferences.syncIntervalMinutes.first()
        val wifiOnly = preferences.syncWifiOnly.first()
        val batteryNotLow = preferences.syncRequiresBatteryNotLow.first()
        return schedule(context, enabled, interval, wifiOnly, batteryNotLow)
    }

    fun cancel(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
        scheduler?.cancel(JOB_ID)
    }

    fun isScheduled(context: Context): Boolean {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return false
        return scheduler.allPendingJobs.any { it.id == JOB_ID }
    }
}

class BackgroundSyncJobService : JobService() {
    @Volatile
    private var jobScope: CoroutineScope? = null

    @Volatile
    private var activeCall: GitHubHttpCall? = null

    @Volatile
    private var isStopped: Boolean = false

    @Volatile
    internal var activeJob: Job? = null

    internal var sessionStoreFactory: (Context) -> SessionCredentialStore = { SecureSessionStore(it) }
    internal var cacheStoreFactory: (Context) -> SQLiteGitHubCacheStore = { SQLiteGitHubCacheStore(it) }
    internal var httpClientFactory: () -> GitHubHttpClient = { GitHubHttpClient() }
    internal var finishJobCallback: ((JobParameters?, Boolean) -> Unit)? = null

    internal fun attachContextForTest(context: Context) {
        attachBaseContext(context)
    }

    override fun onStartJob(params: JobParameters?): Boolean {
        isStopped = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        jobScope = scope
        activeJob =
            scope.launch {
                var cacheStore: SQLiteGitHubCacheStore? = null
                try {
                    val sessionStore = sessionStoreFactory(applicationContext)
                    val credentials = sessionStore.load()
                    val userLogin = credentials?.userLogin
                    if (credentials == null || userLogin == null) {
                        return@launch
                    }
                    val expiresAt = credentials.accessExpiresAtMillis
                    if (expiresAt != null && System.currentTimeMillis() >= expiresAt) {
                        return@launch
                    }
                    if (isStopped) {
                        return@launch
                    }
                    val store = cacheStoreFactory(applicationContext)
                    cacheStore = store
                    executeSync(store, credentials, userLogin)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Silently handle exceptions in background to prevent process crash
                } finally {
                    activeCall = null
                    cacheStore?.close()
                    if (!isStopped) {
                        notifyJobFinished(params, false)
                    }
                }
            }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        isStopped = true
        activeCall?.cancel()
        activeCall = null
        jobScope?.cancel()
        jobScope = null
        return false // Don't force reschedule if cancelled by OS
    }

    private suspend fun executeSync(
        cacheStore: SQLiteGitHubCacheStore,
        credentials: SessionCredentials,
        userLogin: String,
    ) {
        val client = httpClientFactory()
        val cached = cacheStore.get(userLogin, "/notifications")
        val call =
            client.get(
                path = "/notifications",
                accessToken = credentials.accessToken,
                ifNoneMatch = cached?.etag,
            )
        activeCall = call
        if (isStopped) {
            call.cancel()
            return
        }
        val response = call.execute()
        if (isStopped) {
            return
        }

        when (response) {
            is GitHubHttpResult.Success -> {
                if (response.statusCode == HTTP_NOT_MODIFIED) {
                    cacheStore.updateTimestamp(
                        accountLogin = userLogin,
                        resourceKey = "/notifications",
                        revalidatedAtMillis = System.currentTimeMillis(),
                        etag = response.headers.etag ?: cached?.etag,
                    )
                } else {
                    cacheStore.put(
                        accountLogin = userLogin,
                        resourceKey = "/notifications",
                        payload = response.body,
                        statusCode = response.statusCode,
                        etag = response.headers.etag,
                    )
                    if (response.body.isNotBlank()) {
                        dispatchAlerts(response.body)
                    }
                }
            }

            else -> {
                Unit
            }
        }
    }

    private suspend fun dispatchAlerts(responseBody: String) {
        try {
            val notifications = parseGitHubNotifications(responseBody)
            val alertPrefs = AlertPreferences(applicationContext)
            val alertsEnabled = alertPrefs.alertsEnabled.first()
            if (alertsEnabled) {
                val notifiedIds = alertPrefs.notifiedThreadIds.first()
                val mentionsOnly = alertPrefs.alertMentionsOnly.first()
                val candidates = filterAlertCandidates(notifications, notifiedIds, mentionsOnly)
                if (candidates.isNotEmpty()) {
                    LocalNotificationManager.notifyNewEvents(applicationContext, candidates)
                    alertPrefs.markNotified(candidates.map { it.id }.toSet())
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Non-fatal if alert dispatch fails
        }
    }

    private fun notifyJobFinished(
        params: JobParameters?,
        wantsReschedule: Boolean,
    ) {
        val callback = finishJobCallback
        if (callback != null) {
            callback(params, wantsReschedule)
        } else {
            jobFinished(params, wantsReschedule)
        }
    }

    private companion object {
        const val HTTP_NOT_MODIFIED = 304
    }
}
