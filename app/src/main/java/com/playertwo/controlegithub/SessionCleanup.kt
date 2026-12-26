package com.playertwo.controlegithub

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val defaultCleanupScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

internal suspend fun runCancellableIgnoringFailure(block: suspend () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Best-effort cleanup: isolate non-cancellation errors so remaining stores still clear.
    }
}

internal class SessionCleanupStores(
    val cacheStore: GitHubCacheStore,
    val draftStore: MarkdownDraftStore,
    val recentRepositoriesStore: RecentRepositoriesStore,
    val kanbanStore: KanbanStore,
    val favoritesStore: RepositoryFavoritesStore,
    val favoriteOperations: Mutex,
)

internal class SessionCleanup(
    private val stores: SessionCleanupStores,
    private val cleanupScope: CoroutineScope = defaultCleanupScope,
) {
    constructor(
        cacheStore: GitHubCacheStore,
        draftStore: MarkdownDraftStore,
        recentRepositoriesStore: RecentRepositoriesStore,
        kanbanStore: KanbanStore,
        favoritesStore: RepositoryFavoritesStore,
        favoriteOperations: Mutex,
    ) : this(
        stores =
            SessionCleanupStores(
                cacheStore = cacheStore,
                draftStore = draftStore,
                recentRepositoriesStore = recentRepositoriesStore,
                kanbanStore = kanbanStore,
                favoritesStore = favoritesStore,
                favoriteOperations = favoriteOperations,
            ),
    )

    suspend fun clearOnSessionExpired(
        login: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        draftWriter: MarkdownDraftWriter = markdownDraftWriter,
    ) {
        val job =
            cleanupScope.launch(ioDispatcher) {
                withContext(NonCancellable) {
                    runCancellableIgnoringFailure {
                        AccountCacheWriteBarrier.closeAndRun(login) { stores.cacheStore.clear(login) }
                    }
                    runCancellableIgnoringFailure { draftWriter.clearAccount(stores.draftStore, login) }
                    clearRecentRepositoriesBeforeLogout(login, stores.recentRepositoriesStore)
                    clearKanbanBeforeLogout(login, stores.kanbanStore)
                    runCancellableIgnoringFailure {
                        stores.favoriteOperations.withLock {
                            clearFavoritesBeforeLogout(login, stores.favoritesStore)
                        }
                    }
                }
            }
        job.join()
    }

    suspend fun clearAfterLogout(
        login: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        draftWriter: MarkdownDraftWriter = markdownDraftWriter,
    ) {
        val job =
            cleanupScope.launch(ioDispatcher) {
                withContext(NonCancellable) {
                    clearAfterLogoutStores(login = login, draftWriter = draftWriter)
                }
            }
        job.join()
    }

    suspend fun clearFavoritesAfterLogout(
        login: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) {
        val job =
            cleanupScope.launch(ioDispatcher) {
                withContext(NonCancellable) {
                    runCancellableIgnoringFailure {
                        stores.favoriteOperations.withLock {
                            clearFavoritesBeforeLogout(login, stores.favoritesStore)
                        }
                    }
                }
            }
        job.join()
    }

    suspend fun logoutWithDeferredCleanup(
        login: String,
        logout: suspend () -> Unit,
        cancelBackgroundWork: () -> Unit,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        draftWriter: MarkdownDraftWriter = markdownDraftWriter,
    ): FavoriteLogoutResult {
        val result =
            logoutWithFavoriteCleanup(
                accountLogin = login,
                store = stores.favoritesStore,
                operations = stores.favoriteOperations,
                logout = logout,
            )
        if (result == FavoriteLogoutResult.LOGGED_OUT) {
            val job =
                cleanupScope.launch(ioDispatcher) {
                    withContext(NonCancellable) {
                        runCancellableIgnoringFailure { cancelBackgroundWork() }
                        clearAfterLogoutStores(login = login, draftWriter = draftWriter)
                    }
                }
            job.join()
        }
        return result
    }

    private suspend fun clearAfterLogoutStores(
        login: String,
        draftWriter: MarkdownDraftWriter,
    ) {
        runCancellableIgnoringFailure {
            AccountCacheWriteBarrier.closeAndRun(login) { stores.cacheStore.clear(login) }
        }
        runCancellableIgnoringFailure { draftWriter.clearAccount(stores.draftStore, login) }
        clearKanbanBeforeLogout(login, stores.kanbanStore)
        clearRecentRepositoriesBeforeLogout(login, stores.recentRepositoriesStore)
    }
}

internal data class LogoutOutcome(
    val result: FavoriteLogoutResult,
    val sessionCleared: Boolean,
    val favoriteCleanupError: Boolean,
    val sessionStorageError: Boolean,
)

internal data class SessionCleanupOutcome(
    val sessionStorageError: Boolean,
)

internal class SessionLifecycleCoordinator(
    private val sessionCleanup: SessionCleanup,
    private val logoutSession: suspend () -> Unit,
    private val cancelBackgroundWork: () -> Unit,
    private val cleanupScope: CoroutineScope = defaultCleanupScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val draftWriter: MarkdownDraftWriter = markdownDraftWriter,
) {
    private val stateLock = Any()
    private val executionMutex = Mutex()
    private val executor =
        SessionCleanupExecutor(
            sessionCleanup = sessionCleanup,
            logoutSession = logoutSession,
            cancelBackgroundWork = cancelBackgroundWork,
            ioDispatcher = ioDispatcher,
            draftWriter = draftWriter,
        )
    private var inFlightLogout: Deferred<LogoutOutcome>? = null
    private var inFlightExpiration: Pair<String, Deferred<SessionCleanupOutcome>>? = null
    private var inFlightRetry: Deferred<SessionCleanupOutcome>? = null
    private var completedExpiredToken: String? = null
    private var completedExpiredOutcome: SessionCleanupOutcome? = null
    private var lastClearedToken: String? = null
    private var authGeneration: Long = 0L

    fun onSessionAuthenticated() {
        synchronized(stateLock) {
            authGeneration++
            completedExpiredToken = null
            completedExpiredOutcome = null
            lastClearedToken = null
        }
    }

    suspend fun <T> authenticate(block: suspend () -> T): T =
        executionMutex.withLock {
            withContext(ioDispatcher + NonCancellable) {
                val result = block()
                onSessionAuthenticated()
                result
            }
        }

    suspend fun logout(
        login: String?,
        accessToken: String? = null,
    ): LogoutOutcome {
        val deferred =
            synchronized(stateLock) {
                inFlightLogout ?: startLogoutLocked(login = login, accessToken = accessToken)
            }
        deferred.start()
        return deferred.await()
    }

    suspend fun expireSession(
        login: String,
        accessToken: String,
    ): SessionCleanupOutcome {
        val deferred =
            synchronized(stateLock) {
                val cached =
                    if (completedExpiredToken == accessToken || lastClearedToken == accessToken) {
                        completedExpiredOutcome ?: SessionCleanupOutcome(sessionStorageError = false)
                    } else {
                        null
                    }
                if (cached != null) {
                    CompletableDeferred(cached)
                } else {
                    inFlightExpiration?.takeIf { it.first == accessToken }?.second
                        ?: startExpirationLocked(login = login, accessToken = accessToken)
                }
            }
        deferred.start()
        return deferred.await()
    }

    suspend fun retryCleanup(login: String?): SessionCleanupOutcome {
        val deferred =
            synchronized(stateLock) {
                inFlightRetry ?: startRetryLocked(login = login)
            }
        deferred.start()
        return deferred.await()
    }

    suspend fun awaitPendingCleanup() {
        while (true) {
            val pending: Deferred<*>? =
                synchronized(stateLock) {
                    inFlightLogout ?: inFlightExpiration?.second ?: inFlightRetry
                }
            if (pending == null) break
            pending.join()
        }
    }

    private fun startLogoutLocked(
        login: String?,
        accessToken: String?,
    ): Deferred<LogoutOutcome> {
        val startAuthGeneration = authGeneration
        val created =
            cleanupScope.async(ioDispatcher, start = CoroutineStart.LAZY) {
                executionMutex.withLock {
                    withContext(NonCancellable) {
                        val outcome = executor.performLogout(login)
                        if (outcome.result == FavoriteLogoutResult.LOGGED_OUT && accessToken != null) {
                            synchronized(stateLock) {
                                if (authGeneration == startAuthGeneration) {
                                    lastClearedToken = accessToken
                                }
                            }
                        }
                        outcome
                    }
                }
            }
        inFlightLogout = created
        created.invokeOnCompletion {
            synchronized(stateLock) {
                if (inFlightLogout === created) inFlightLogout = null
            }
        }
        return created
    }

    private fun startExpirationLocked(
        login: String,
        accessToken: String,
    ): Deferred<SessionCleanupOutcome> {
        val startAuthGeneration = authGeneration
        val created =
            cleanupScope.async(ioDispatcher, start = CoroutineStart.LAZY) {
                executionMutex.withLock {
                    withContext(NonCancellable) {
                        executeExpiration(
                            login = login,
                            accessToken = accessToken,
                            startAuthGeneration = startAuthGeneration,
                        )
                    }
                }
            }
        inFlightExpiration = accessToken to created
        created.invokeOnCompletion {
            synchronized(stateLock) {
                if (inFlightExpiration?.second === created) {
                    inFlightExpiration = null
                }
            }
        }
        return created
    }

    private suspend fun executeExpiration(
        login: String,
        accessToken: String,
        startAuthGeneration: Long,
    ): SessionCleanupOutcome {
        val existing =
            synchronized(stateLock) {
                if (completedExpiredToken == accessToken || lastClearedToken == accessToken) {
                    completedExpiredOutcome ?: SessionCleanupOutcome(sessionStorageError = false)
                } else {
                    null
                }
            }
        if (existing != null) return existing

        val outcome = executor.performExpiration(login)
        synchronized(stateLock) {
            if (authGeneration == startAuthGeneration) {
                completedExpiredToken = accessToken
                completedExpiredOutcome = outcome
            }
        }
        return outcome
    }

    private fun startRetryLocked(login: String?): Deferred<SessionCleanupOutcome> {
        val created =
            cleanupScope.async(ioDispatcher, start = CoroutineStart.LAZY) {
                executionMutex.withLock {
                    withContext(NonCancellable) {
                        executor.performRetryCleanup(login)
                    }
                }
            }
        inFlightRetry = created
        created.invokeOnCompletion {
            synchronized(stateLock) {
                if (inFlightRetry === created) inFlightRetry = null
            }
        }
        return created
    }
}

private class SessionCleanupExecutor(
    private val sessionCleanup: SessionCleanup,
    private val logoutSession: suspend () -> Unit,
    private val cancelBackgroundWork: () -> Unit,
    private val ioDispatcher: CoroutineDispatcher,
    private val draftWriter: MarkdownDraftWriter,
) {
    suspend fun performLogout(login: String?): LogoutOutcome {
        val result =
            if (login == null) {
                logoutWithoutLogin()
            } else {
                sessionCleanup.logoutWithDeferredCleanup(
                    login = login,
                    logout = logoutSession,
                    cancelBackgroundWork = cancelBackgroundWork,
                    ioDispatcher = ioDispatcher,
                    draftWriter = draftWriter,
                )
            }
        return toLogoutOutcome(result)
    }

    private suspend fun logoutWithoutLogin(): FavoriteLogoutResult =
        try {
            logoutSession()
            runCancellableIgnoringFailure { cancelBackgroundWork() }
            FavoriteLogoutResult.LOGGED_OUT
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            FavoriteLogoutResult.SESSION_NOT_CLOSED
        }

    private fun toLogoutOutcome(result: FavoriteLogoutResult): LogoutOutcome =
        when (result) {
            FavoriteLogoutResult.LOGGED_OUT -> {
                LogoutOutcome(
                    result = result,
                    sessionCleared = true,
                    favoriteCleanupError = false,
                    sessionStorageError = false,
                )
            }

            FavoriteLogoutResult.FAVORITES_NOT_CLEARED -> {
                LogoutOutcome(
                    result = result,
                    sessionCleared = false,
                    favoriteCleanupError = true,
                    sessionStorageError = false,
                )
            }

            FavoriteLogoutResult.SESSION_NOT_CLOSED -> {
                LogoutOutcome(
                    result = result,
                    sessionCleared = false,
                    favoriteCleanupError = false,
                    sessionStorageError = true,
                )
            }

            FavoriteLogoutResult.RESTORE_FAILED -> {
                LogoutOutcome(
                    result = result,
                    sessionCleared = false,
                    favoriteCleanupError = true,
                    sessionStorageError = true,
                )
            }
        }

    suspend fun performExpiration(login: String): SessionCleanupOutcome {
        runCancellableIgnoringFailure { cancelBackgroundWork() }
        sessionCleanup.clearOnSessionExpired(
            login = login,
            ioDispatcher = ioDispatcher,
            draftWriter = draftWriter,
        )
        val storageError =
            try {
                logoutSession()
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                true
            }
        return SessionCleanupOutcome(sessionStorageError = storageError)
    }

    suspend fun performRetryCleanup(login: String?): SessionCleanupOutcome {
        runCancellableIgnoringFailure { cancelBackgroundWork() }
        val storageError =
            try {
                logoutSession()
                if (!login.isNullOrBlank()) {
                    sessionCleanup.clearFavoritesAfterLogout(
                        login = login,
                        ioDispatcher = ioDispatcher,
                    )
                    sessionCleanup.clearAfterLogout(
                        login = login,
                        ioDispatcher = ioDispatcher,
                        draftWriter = draftWriter,
                    )
                }
                false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                true
            }
        return SessionCleanupOutcome(sessionStorageError = storageError)
    }
}

internal class AppSessionRuntime private constructor(
    context: Context,
) {
    val appContext: Context = context.applicationContext ?: context
    val cleanupScope: CoroutineScope = defaultCleanupScope
    val favoriteOperations: Mutex = Mutex()
    val favoritesStore: DataStoreRepositoryFavoritesStore = DataStoreRepositoryFavoritesStore(appContext)
    val kanbanStore: DataStoreKanbanStore = DataStoreKanbanStore(appContext)
    val recentRepositoriesStore: DataStoreRecentRepositoriesStore = DataStoreRecentRepositoriesStore(appContext)
    val draftStore: DataStoreMarkdownDraftStore = DataStoreMarkdownDraftStore(appContext)
    val cacheStore: SQLiteGitHubCacheStore = SQLiteGitHubCacheStore(appContext)
    val sessionStore: SecureSessionStore = SecureSessionStore(appContext)
    val apiClient: GitHubHttpClient = GitHubHttpClient()
    val sessions: GitHubSessionManager =
        GitHubSessionManager(
            store = sessionStore,
            oauth = GitHubOAuthClient(BuildConfig.GITHUB_OAUTH_CLIENT_ID, apiClient = apiClient),
            cacheStore = cacheStore,
        )
    val deviceSignIn: DeviceSignInController =
        DeviceSignInController(
            scope = cleanupScope,
            clientIdProvider = { BuildConfig.GITHUB_OAUTH_CLIENT_ID },
            clientFactory = { clientId -> GitHubOAuthClient(clientId, apiClient = apiClient) },
            nowMillis = android.os.SystemClock::elapsedRealtime,
        )
    val sessionCleanup: SessionCleanup =
        SessionCleanup(
            stores =
                SessionCleanupStores(
                    cacheStore = cacheStore,
                    draftStore = draftStore,
                    recentRepositoriesStore = recentRepositoriesStore,
                    kanbanStore = kanbanStore,
                    favoritesStore = favoritesStore,
                    favoriteOperations = favoriteOperations,
                ),
            cleanupScope = cleanupScope,
        )
    val coordinator: SessionLifecycleCoordinator =
        SessionLifecycleCoordinator(
            sessionCleanup = sessionCleanup,
            logoutSession = sessions::logout,
            cancelBackgroundWork = ::cancelBackgroundWork,
            cleanupScope = cleanupScope,
        )

    fun cancelBackgroundWork() {
        SyncScheduler.cancel(appContext)
        LocalNotificationManager.cancelAll(appContext)
        cancelReleaseDownloads(appContext)
    }

    companion object {
        @Volatile
        private var instance: AppSessionRuntime? = null

        fun get(context: Context): AppSessionRuntime =
            instance ?: synchronized(this) {
                instance ?: AppSessionRuntime(context).also { instance = it }
            }
    }
}
