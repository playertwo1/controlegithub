package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal suspend fun runCancellableIgnoringFailure(block: suspend () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Best-effort cleanup: isolate non-cancellation errors so remaining stores still clear.
    }
}

internal class SessionCleanup(
    private val cacheStore: GitHubCacheStore,
    private val draftStore: MarkdownDraftStore,
    private val recentRepositoriesStore: RecentRepositoriesStore,
    private val kanbanStore: KanbanStore,
    private val favoritesStore: RepositoryFavoritesStore,
    private val favoriteOperations: Mutex,
) {
    suspend fun clearOnSessionExpired(
        login: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        draftWriter: MarkdownDraftWriter = markdownDraftWriter,
    ) {
        withContext(ioDispatcher) {
            runCancellableIgnoringFailure {
                AccountCacheWriteBarrier.closeAndRun(login) { cacheStore.clear(login) }
            }
            runCancellableIgnoringFailure { draftWriter.clearAccount(draftStore, login) }
            clearRecentRepositoriesBeforeLogout(login, recentRepositoriesStore)
            clearKanbanBeforeLogout(login, kanbanStore)
            runCancellableIgnoringFailure {
                favoriteOperations.withLock {
                    clearFavoritesBeforeLogout(login, favoritesStore)
                }
            }
        }
    }

    suspend fun clearAfterLogout(
        login: String,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        draftWriter: MarkdownDraftWriter = markdownDraftWriter,
    ) {
        withContext(ioDispatcher) {
            runCancellableIgnoringFailure {
                AccountCacheWriteBarrier.closeAndRun(login) { cacheStore.clear(login) }
            }
            runCancellableIgnoringFailure { draftWriter.clearAccount(draftStore, login) }
            clearKanbanBeforeLogout(login, kanbanStore)
            clearRecentRepositoriesBeforeLogout(login, recentRepositoriesStore)
        }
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
                store = favoritesStore,
                operations = favoriteOperations,
                logout = logout,
            )
        if (result == FavoriteLogoutResult.LOGGED_OUT) {
            cancelBackgroundWork()
            clearAfterLogout(
                login = login,
                ioDispatcher = ioDispatcher,
                draftWriter = draftWriter,
            )
        }
        return result
    }
}
