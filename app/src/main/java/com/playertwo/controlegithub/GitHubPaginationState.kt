package com.playertwo.controlegithub

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private const val GITHUB_SEARCH_RESULT_CAP = 1_000

internal sealed interface PagedFetchResult<out T> {
    data class Loaded<T>(
        val items: List<T>,
        val hasNext: Boolean,
        val isOfflineCache: Boolean = false,
        val cachedAtMillis: Long? = null,
        val limited: Boolean = false,
        val incomplete: Boolean = false,
    ) : PagedFetchResult<T>

    data class RateLimited<T>(
        val items: List<T>,
        val retryAtEpochMillis: Long,
        val incomplete: Boolean = false,
    ) : PagedFetchResult<T>

    data class Failed<T>(
        val items: List<T>,
        val message: String,
        val error: GitHubHttpError? = null,
        val incomplete: Boolean = false,
    ) : PagedFetchResult<T>
}

internal fun <T> GitHubPageResult<T>.toPagedFetchResult(): PagedFetchResult<T> =
    when (this) {
        is GitHubPageResult.Loaded -> {
            PagedFetchResult.Loaded(
                items = items,
                hasNext = hasNext,
                isOfflineCache = isOfflineCache,
                cachedAtMillis = cachedAtMillis,
            )
        }

        is GitHubPageResult.RateLimited -> {
            PagedFetchResult.RateLimited(
                items = items,
                retryAtEpochMillis = retryAtEpochMillis,
            )
        }

        is GitHubPageResult.Failed -> {
            PagedFetchResult.Failed(
                items = items,
                message = message,
                error = error,
            )
        }
    }

internal fun GitHubPullRequestPageResult.toPagedFetchResult(): PagedFetchResult<GitHubPullRequest> =
    when (this) {
        is GitHubPullRequestPageResult.Loaded -> {
            PagedFetchResult.Loaded(
                items = page.items,
                hasNext = page.hasNext,
                isOfflineCache = page.isOfflineCache,
                cachedAtMillis = page.cachedAtMillis,
                incomplete = page.incomplete || page.totalCount >= GITHUB_SEARCH_RESULT_CAP,
            )
        }

        is GitHubPullRequestPageResult.RateLimited -> {
            PagedFetchResult.RateLimited(
                items = page.items,
                retryAtEpochMillis = retryAtEpochMillis,
                incomplete = page.incomplete || page.totalCount >= GITHUB_SEARCH_RESULT_CAP,
            )
        }

        is GitHubPullRequestPageResult.Failed -> {
            PagedFetchResult.Failed(
                items = page.items,
                message = message,
                error = error,
                incomplete = page.incomplete || page.totalCount >= GITHUB_SEARCH_RESULT_CAP,
            )
        }
    }

internal fun GitHubPullRequestFilesPageResult.toPagedFetchResult(): PagedFetchResult<GitHubPullRequestFile> =
    when (this) {
        is GitHubPullRequestFilesPageResult.Loaded -> {
            PagedFetchResult.Loaded(
                items = page.files,
                hasNext = page.hasNext,
                limited = page.limited,
            )
        }

        is GitHubPullRequestFilesPageResult.RateLimited -> {
            PagedFetchResult.RateLimited(
                items = items,
                retryAtEpochMillis = retryAtEpochMillis,
            )
        }

        is GitHubPullRequestFilesPageResult.Failed -> {
            PagedFetchResult.Failed(
                items = items,
                message = message,
                error = error,
            )
        }
    }

internal fun <T> GitHubLimitedPageResult<T>.toPagedFetchResult(): PagedFetchResult<T> =
    when (this) {
        is GitHubLimitedPageResult.Loaded -> {
            PagedFetchResult.Loaded(
                items = page.items,
                hasNext = page.hasNext,
                limited = page.limited,
            )
        }

        is GitHubLimitedPageResult.RateLimited -> {
            PagedFetchResult.RateLimited(
                items = items,
                retryAtEpochMillis = retryAtEpochMillis,
            )
        }

        is GitHubLimitedPageResult.Failed -> {
            PagedFetchResult.Failed(
                items = items,
                message = message,
                error = error,
            )
        }
    }

internal data class PagedListConfig<P : Any>(
    val preserveItemsOnError: Boolean = false,
    val preserveItemsAcrossPagerReset: Boolean = false,
    val markLoadedOnError: Boolean = false,
    val unauthorizedOnceKey: Any? = null,
    val hooks: PagedListHooks<P> = PagedListHooks(),
)

internal data class PagedListHooks<P : Any>(
    val mapErrorMessage: (GitHubHttpError?, String) -> String? = { _, message -> message },
    val onUnauthorized: () -> Unit = {},
    val onLoaded: (P) -> Unit = {},
)

internal data class PagedListDispatchers(
    val io: CoroutineDispatcher = Dispatchers.IO,
    val state: CoroutineDispatcher = Dispatchers.Main.immediate,
)

internal class PagedListState<P : Any, T>(
    private var loadPage: (P) -> PagedFetchResult<T>,
    private var cancelPager: (P) -> Unit,
    private var config: PagedListConfig<P> = PagedListConfig(),
    private val dispatchers: PagedListDispatchers = PagedListDispatchers(),
) {
    var items by mutableStateOf(emptyList<T>())
        private set
    var hasNext by mutableStateOf(false)
        private set
    var loaded by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var retryAt by mutableStateOf<Long?>(null)
        private set
    var isOfflineCache by mutableStateOf(false)
        private set
    var cachedAtMillis by mutableStateOf<Long?>(null)
        private set
    var limited by mutableStateOf(false)
        private set
    var incomplete by mutableStateOf(false)
        private set
    var retryPending by mutableStateOf(false)
        private set

    internal var activePager: P? = null
        private set
    private var reportedUnauthorizedKey: Any? = null

    private val isExhausted: Boolean
        get() = loaded && !hasNext && errorMessage == null

    internal fun updateConfiguration(
        loadPage: (P) -> PagedFetchResult<T>,
        cancelPager: (P) -> Unit,
        config: PagedListConfig<P>,
    ) {
        this.loadPage = loadPage
        this.cancelPager = cancelPager
        this.config = config
    }

    internal fun attachPager(pager: P?) {
        if (activePager === pager) return
        activePager = pager
        clearPerPagerState(clearItems = !config.preserveItemsAcrossPagerReset)
    }

    fun reset(newPager: P? = activePager) {
        val previous = activePager
        if (previous != null && previous !== newPager) {
            cancelPager(previous)
        }
        activePager = newPager
        clearPerPagerState(clearItems = true)
    }

    fun updateItems(transform: (List<T>) -> List<T>) {
        items = transform(items)
    }

    fun cancel() {
        activePager?.let(cancelPager)
    }

    suspend fun loadInitialIfNeeded() {
        if (!loaded && !loading && errorMessage == null) {
            loadNext()
        }
    }

    suspend fun loadNext() {
        val targetPager = activePager ?: return
        if (loading || isExhausted) return
        loading = true
        errorMessage = null
        retryAt = null
        try {
            val result = withContext(dispatchers.io) { loadPage(targetPager) }
            withContext(dispatchers.state) {
                if (activePager !== targetPager) return@withContext
                applyResult(result, targetPager)
            }
        } finally {
            // NonCancellable: se o efeito for cancelado, o flag `loading` ainda precisa ser liberado.
            withContext(NonCancellable + dispatchers.state) {
                if (activePager === targetPager) {
                    loading = false
                }
            }
        }
    }

    private fun clearPerPagerState(clearItems: Boolean) {
        hasNext = false
        loaded = false
        loading = false
        errorMessage = null
        retryAt = null
        limited = false
        incomplete = false
        retryPending = false
        if (clearItems) {
            items = emptyList()
            isOfflineCache = false
            cachedAtMillis = null
        }
    }

    private fun applyResult(
        result: PagedFetchResult<T>,
        targetPager: P,
    ) {
        when (result) {
            is PagedFetchResult.Loaded -> {
                items = result.items
                hasNext = result.hasNext
                loaded = true
                isOfflineCache = result.isOfflineCache
                cachedAtMillis = result.cachedAtMillis
                limited = result.limited
                incomplete = result.incomplete
                retryPending = false
                config.hooks.onLoaded(targetPager)
            }

            is PagedFetchResult.RateLimited -> {
                if (!config.preserveItemsOnError || result.items.isNotEmpty() || items.isEmpty()) {
                    items = result.items
                }
                if (config.markLoadedOnError) loaded = true
                incomplete = result.incomplete
                retryPending = true
                retryAt = result.retryAtEpochMillis
                errorMessage = GitHubHttpError.RATE_LIMITED.userMessage
            }

            is PagedFetchResult.Failed -> {
                if (!config.preserveItemsOnError || result.items.isNotEmpty() || items.isEmpty()) {
                    items = result.items
                }
                if (config.markLoadedOnError) loaded = true
                incomplete = result.incomplete
                errorMessage = config.hooks.mapErrorMessage(result.error, result.message)
                if (result.error == GitHubHttpError.UNAUTHORIZED) {
                    retryPending = false
                    reportUnauthorizedIfNeeded()
                } else {
                    retryPending = true
                }
            }
        }
    }

    private fun reportUnauthorizedIfNeeded() {
        val onceKey = config.unauthorizedOnceKey
        if (onceKey != null) {
            if (reportedUnauthorizedKey == onceKey) return
            reportedUnauthorizedKey = onceKey
        }
        config.hooks.onUnauthorized()
    }
}

@Composable
internal fun <P : Any, T> rememberPagedListState(
    pager: P?,
    loadPage: (P) -> PagedFetchResult<T>,
    cancelPager: (P) -> Unit,
    stateKey: Any? = pager,
    config: PagedListConfig<P> = PagedListConfig(),
): PagedListState<P, T> {
    val state =
        remember(stateKey) {
            PagedListState(
                loadPage = loadPage,
                cancelPager = cancelPager,
                config = config,
            ).also { it.attachPager(pager) }
        }
    state.updateConfiguration(loadPage, cancelPager, config)
    state.attachPager(pager)
    DisposableEffect(pager) {
        onDispose { pager?.let(cancelPager) }
    }
    return state
}

@Composable
internal fun PagedLoadMoreButton(
    label: String,
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        onClick = onClick,
        enabled = !loading,
        modifier = modifier.fillMaxWidth(),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
            )
        } else {
            Text(label)
        }
    }
}
