package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal data class DailySummaryLoadResult(
    val summary: DailySummary?,
    val unauthorized: Boolean = false,
)

internal class DailySummaryLoader(
    private val client: GitHubHttpClient,
    private val cacheStore: GitHubCacheStore? = null,
    private val recentRepositoriesStore: RecentRepositoriesStore? = null,
    private val nowProvider: () -> Instant = Instant::now,
    private val zoneIdProvider: () -> ZoneId = ZoneId::systemDefault,
    private val maxCiRepositories: Int = MAX_CI_REPOSITORIES,
    private val freshnessTtlMillis: Long = DEFAULT_FRESHNESS_TTL_MILLIS
) {
    private data class DomainFetchResult<T>(
        val items: List<T>,
        val status: DailySummarySourceStatus,
        val cachedAtMillis: Long? = null,
        val pendingCachePut: CachePutEntry? = null
    )

    private data class RepoIdentifier(
        val owner: String,
        val name: String,
    ) {
        val normalizedKey: String get() = "${owner.lowercase(Locale.ROOT)}/${name.lowercase(Locale.ROOT)}"

        fun workflowRunsPath(): String = "/repos/${encodeDailySummarySegment(owner)}/${encodeDailySummarySegment(name)}/actions/runs?per_page=$WORKFLOW_RUNS_PER_PAGE"
    }

    suspend fun load(
        session: GitHubSession,
        forceRefresh: Boolean = false
    ): DailySummaryLoadResult = withContext(Dispatchers.IO) {
        val now = nowProvider()
        val nowMillis = now.toEpochMilli()
        val windowStart = now.minusSeconds(SUMMARY_WINDOW_SECONDS)
        val windowEnd = now
        val zone = zoneIdProvider()
        val unauthorizedDetected = AtomicBoolean(false)

            val notificationsPath = GitHubNotificationPager.FIRST_PAGE_PATH
            val issuesPath = githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL)

        coroutineScope {
            val notificationsDeferred = async {
                fetchEndpoint(
                    accountLogin = session.user.login,
                    accessToken = session.accessToken,
                    path = notificationsPath,
                    fallbackCacheKeys = listOf("/notifications"),
                    nowMillis = nowMillis,
                    forceRefresh = forceRefresh,
                    unauthorizedDetected = unauthorizedDetected,
                    parse = ::parseGitHubNotifications
                )
            }
            val issuesDeferred = async {
                fetchEndpoint(
                    accountLogin = session.user.login,
                    accessToken = session.accessToken,
                    path = issuesPath,
                    fallbackCacheKeys = emptyList(),
                    nowMillis = nowMillis,
                    forceRefresh = forceRefresh,
                    unauthorizedDetected = unauthorizedDetected,
                    parse = { parseGitHubIssues(it) }
                )
            }
            val recentReposDeferred = async {
                try {
                    recentRepositoriesStore?.load(session.user.login).orEmpty()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            }

            val notificationsResult = notificationsDeferred.await()
            val recentRepos = recentReposDeferred.await()

            val targetRepos = if (unauthorizedDetected.get()) {
                emptyList()
            } else {
                selectCiRepositories(
                    recentRepositories = recentRepos,
                    notifications = notificationsResult.items,
                    windowStart = windowStart,
                    windowEnd = windowEnd,
                    limit = maxCiRepositories.coerceAtLeast(0)
                )
            }

            val workflowResults = if (unauthorizedDetected.get() || targetRepos.isEmpty()) {
                emptyList()
            } else {
                targetRepos.map { repo ->
                    async {
                        fetchEndpoint(
                            accountLogin = session.user.login,
                            accessToken = session.accessToken,
                            path = repo.workflowRunsPath(),
                            fallbackCacheKeys = emptyList(),
                            nowMillis = nowMillis,
                            forceRefresh = forceRefresh,
                            unauthorizedDetected = unauthorizedDetected,
                            parse = ::parseGitHubNotifications,
                        )
                    }
                val issuesDeferred =
                    async {
                        fetchEndpoint(
                            accountLogin = session.user.login,
                            accessToken = session.accessToken,
                            path = issuesPath,
                            fallbackCacheKeys = emptyList(),
                            unauthorizedDetected = unauthorizedDetected,
                            parse = { parseGitHubIssues(it) },
                        )
                    }
                val recentReposDeferred =
                    async {
                        try {
                            recentRepositoriesStore?.load(session.user.login).orEmpty()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }

                val notificationsResult = notificationsDeferred.await()
                val recentRepos = recentReposDeferred.await()

                val targetRepos =
                    if (unauthorizedDetected.get()) {
                        emptyList()
                    } else {
                        selectCiRepositories(
                            recentRepositories = recentRepos,
                            notifications = notificationsResult.items,
                            windowStart = windowStart,
                            windowEnd = windowEnd,
                            limit = maxCiRepositories.coerceAtLeast(0),
                        )
                    }

                val workflowResults =
                    if (unauthorizedDetected.get() || targetRepos.isEmpty()) {
                        emptyList()
                    } else {
                        targetRepos
                            .map { repo ->
                                async {
                                    fetchEndpoint(
                                        accountLogin = session.user.login,
                                        accessToken = session.accessToken,
                                        path = repo.workflowRunsPath(),
                                        fallbackCacheKeys = emptyList(),
                                        unauthorizedDetected = unauthorizedDetected,
                                        parse = ::parseGitHubWorkflowRuns,
                                    )
                                }
                            }.awaitAll()
                    }

                val issuesResult = issuesDeferred.await()

                if (unauthorizedDetected.get()) {
                    return@coroutineScope DailySummaryLoadResult(summary = null, unauthorized = true)
                }

                val allWorkflowRuns = workflowResults.flatMap { it.items }
                val liveCiRepos = workflowResults.count { it.status == DailySummarySourceStatus.LIVE }
                val cachedCiRepos = workflowResults.count { it.status == DailySummarySourceStatus.CACHED }
                val unavailableCiRepos = workflowResults.count { it.status == DailySummarySourceStatus.UNAVAILABLE }

                val workflowsStatus =
                    when {
                        targetRepos.isEmpty() -> DailySummarySourceStatus.NO_REPOSITORIES
                        liveCiRepos + cachedCiRepos == 0 -> DailySummarySourceStatus.UNAVAILABLE
                        cachedCiRepos > 0 && unavailableCiRepos == 0 -> DailySummarySourceStatus.CACHED
                        liveCiRepos > 0 -> DailySummarySourceStatus.LIVE
                        else -> DailySummarySourceStatus.CACHED
                    }
                val monitoredCiRepositories = liveCiRepos + cachedCiRepos
                val hasPartialCiCoverage = unavailableCiRepos > 0

                val cachedTimestamps =
                    buildList {
                        notificationsResult.cachedAtMillis?.let(::add)
                        issuesResult.cachedAtMillis?.let(::add)
                        workflowResults.mapNotNull { it.cachedAtMillis }.forEach(::add)
                    }

                val summary =
                    buildDailySummary(
                        notifications = notificationsResult.items,
                        workflowRuns = allWorkflowRuns,
                        issues = issuesResult.items,
                        windowStart = windowStart,
                        windowEnd = windowEnd,
                        zoneId = zone,
                        isOfflineCache = session.isOffline,
                        cachedAtMillis = cachedTimestamps.minOrNull(),
                        notificationsStatus = notificationsResult.status,
                        workflowsStatus = workflowsStatus,
                        issuesStatus = issuesResult.status,
                        monitoredCiRepositories = monitoredCiRepositories,
                        hasPartialCiCoverage = hasPartialCiCoverage,
                    )
                DailySummaryLoadResult(summary = summary, unauthorized = false)
            }

            val issuesResult = issuesDeferred.await()

            if (unauthorizedDetected.get()) {
                return@coroutineScope DailySummaryLoadResult(summary = null, unauthorized = true)
            }

            val pendingCachePuts = buildList {
                notificationsResult.pendingCachePut?.let(::add)
                issuesResult.pendingCachePut?.let(::add)
                workflowResults.mapNotNull { it.pendingCachePut }.forEach(::add)
            }
            if (pendingCachePuts.isNotEmpty()) {
                cacheStore?.putBatch(pendingCachePuts)
            }

            val allWorkflowRuns = workflowResults.flatMap { it.items }
            val liveCiRepos = workflowResults.count { it.status == DailySummarySourceStatus.LIVE }
            val cachedCiRepos = workflowResults.count { it.status == DailySummarySourceStatus.CACHED }
            val unavailableCiRepos = workflowResults.count { it.status == DailySummarySourceStatus.UNAVAILABLE }

            val workflowsStatus = when {
                targetRepos.isEmpty() -> DailySummarySourceStatus.NO_REPOSITORIES
                liveCiRepos + cachedCiRepos == 0 -> DailySummarySourceStatus.UNAVAILABLE
                cachedCiRepos > 0 && unavailableCiRepos == 0 -> DailySummarySourceStatus.CACHED
                liveCiRepos > 0 -> DailySummarySourceStatus.LIVE
                else -> DailySummarySourceStatus.CACHED
            }
            val monitoredCiRepositories = liveCiRepos + cachedCiRepos
            val hasPartialCiCoverage = unavailableCiRepos > 0

            val cachedTimestamps = buildList {
                notificationsResult.cachedAtMillis?.let(::add)
                issuesResult.cachedAtMillis?.let(::add)
                workflowResults.mapNotNull { it.cachedAtMillis }.forEach(::add)
            }

            val summary = buildDailySummary(
                notifications = notificationsResult.items,
                workflowRuns = allWorkflowRuns,
                issues = issuesResult.items,
                windowStart = windowStart,
                windowEnd = windowEnd,
                zoneId = zone,
                isOfflineCache = session.isOffline,
                cachedAtMillis = cachedTimestamps.minOrNull(),
                notificationsStatus = notificationsResult.status,
                workflowsStatus = workflowsStatus,
                issuesStatus = issuesResult.status,
                monitoredCiRepositories = monitoredCiRepositories,
                hasPartialCiCoverage = hasPartialCiCoverage
            )
            DailySummaryLoadResult(summary = summary, unauthorized = false)
        }

    private suspend fun <T> fetchEndpoint(
        accountLogin: String,
        accessToken: String,
        path: String,
        fallbackCacheKeys: List<String>,
        nowMillis: Long,
        forceRefresh: Boolean,
        unauthorizedDetected: AtomicBoolean,
        parse: (String) -> List<T>,
    ): DomainFetchResult<T> {
        if (unauthorizedDetected.get()) {
            return DomainFetchResult(emptyList(), DailySummarySourceStatus.UNAVAILABLE)
        }
        val cacheKeys = listOf(path) + fallbackCacheKeys
        val primaryCached = cacheStore?.get(accountLogin, path)
        if (!forceRefresh && primaryCached != null && isFresh(primaryCached, nowMillis)) {
            val parsed = runCatching { parse(primaryCached.payload) }.getOrNull()
            if (parsed != null) {
                return DomainFetchResult(
                    items = parsed,
                    status = DailySummarySourceStatus.CACHED,
                    cachedAtMillis = primaryCached.createdAtMillis
                )
            }
        }
        return try {
            val response = client.get(path, accessToken, ifNoneMatch = primaryCached?.etag).await()
            handleNetworkResponse(
                accountLogin = accountLogin,
                accessToken = accessToken,
                path = path,
                cacheKeys = cacheKeys,
                primaryCached = primaryCached,
                nowMillis = nowMillis,
                response = response,
                unauthorizedDetected = unauthorizedDetected,
                parse = parse,
                allowUnconditionalRetry = true
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            readFromCache(accountLogin, cacheKeys, parse)
        }
    }

    private suspend fun <T> handleNetworkResponse(
        accountLogin: String,
        accessToken: String,
        path: String,
        cacheKeys: List<String>,
        primaryCached: CachedResponse?,
        nowMillis: Long,
        response: GitHubHttpResult,
        unauthorizedDetected: AtomicBoolean,
        parse: (String) -> List<T>,
        allowUnconditionalRetry: Boolean
    ): DomainFetchResult<T> = when (response) {
        is GitHubHttpResult.Success -> {
            if (response.statusCode == 304) {
                val parsedCached = primaryCached?.let { cached ->
                    runCatching { parse(cached.payload) }.getOrNull()
                }
                if (primaryCached != null && parsedCached != null) {
                    val updatedEtag = response.headers.etag ?: primaryCached.etag
                    cacheStore?.updateTimestamp(
                        accountLogin = accountLogin,
                        resourceKey = path,
                        revalidatedAtMillis = nowMillis,
                        etag = updatedEtag
                    )
                    DomainFetchResult(parsedCached, DailySummarySourceStatus.LIVE)
                } else if (allowUnconditionalRetry) {
                    val freshResponse = client.get(path, accessToken, ifNoneMatch = null).await()
                    handleNetworkResponse(
                        accountLogin = accountLogin,
                        accessToken = accessToken,
                        path = path,
                        cacheKeys = cacheKeys,
                        primaryCached = primaryCached,
                        nowMillis = nowMillis,
                        response = freshResponse,
                        unauthorizedDetected = unauthorizedDetected,
                        parse = parse,
                        allowUnconditionalRetry = false
                    )
                } else {
                    readFromCache(accountLogin, cacheKeys, parse)
                }
            } else {
                val parsed = parse(response.body)
                DomainFetchResult(
                    items = parsed,
                    status = DailySummarySourceStatus.LIVE,
                    pendingCachePut = CachePutEntry(
                        accountLogin = accountLogin,
                        resourceKey = path,
                        payload = response.body,
                        statusCode = response.statusCode,
                        etag = response.headers.etag,
                    )
                )
            }
        }
        is GitHubHttpResult.Failure -> {
            if (response.error == GitHubHttpError.UNAUTHORIZED) {
                unauthorizedDetected.set(true)
                DomainFetchResult(emptyList(), DailySummarySourceStatus.UNAVAILABLE)
            } else {
                readFromCache(accountLogin, cacheKeys, parse)
            }
        }
    }

    private fun isFresh(cached: CachedResponse, nowMillis: Long): Boolean {
        if (freshnessTtlMillis <= 0L) return false
        val ageMillis = nowMillis - cached.createdAtMillis
        return ageMillis in 0 until freshnessTtlMillis
    }

    private fun <T> readFromCache(
        accountLogin: String,
        keys: List<String>,
        parse: (String) -> List<T>,
    ): DomainFetchResult<T> {
        val store = cacheStore ?: return DomainFetchResult(emptyList(), DailySummarySourceStatus.UNAVAILABLE)
        for (key in keys) {
            val cached = store.get(accountLogin, key) ?: continue
            val parsed = runCatching { parse(cached.payload) }.getOrNull() ?: continue
            return DomainFetchResult(
                items = parsed,
                status = DailySummarySourceStatus.CACHED,
                cachedAtMillis = cached.createdAtMillis,
            )
        }
        return DomainFetchResult(emptyList(), DailySummarySourceStatus.UNAVAILABLE)
    }

    private fun selectCiRepositories(
        recentRepositories: List<RecentRepositoryEntry>,
        notifications: List<GitHubNotification>,
        windowStart: Instant,
        windowEnd: Instant,
        limit: Int,
    ): List<RepoIdentifier> {
        if (limit <= 0) return emptyList()
        val seen = LinkedHashSet<String>()
        val selected = ArrayList<RepoIdentifier>(limit)

        fun tryAdd(
            owner: String,
            name: String,
        ) {
            if (selected.size >= limit) return
            val repo = parseRepoIdentifier(owner, name) ?: return
            if (seen.add(repo.normalizedKey)) {
                selected.add(repo)
            }
        }

        recentRepositories.forEach { entry ->
            tryAdd(entry.owner, entry.name)
        }
        notifications
            .asSequence()
            .filter { it.updatedAt != null && it.updatedAt in windowStart..windowEnd }
            .forEach { notification ->
                val parts = notification.repositoryFullName.split('/')
                if (parts.size == 2) {
                    tryAdd(parts[0], parts[1])
                }
            }

        return selected
    }

    private fun parseRepoIdentifier(
        owner: String,
        name: String,
    ): RepoIdentifier? {
        val cleanOwner = owner.trim()
        val cleanName = name.trim()
        if (cleanOwner.isBlank() || cleanName.isBlank()) return null
        if (cleanOwner == "." || cleanOwner == ".." || cleanName == "." || cleanName == "..") return null
        if (cleanOwner.contains('/') || cleanName.contains('/')) return null
        if (cleanOwner.any(Char::isWhitespace) || cleanName.any(Char::isWhitespace)) return null
        return RepoIdentifier(cleanOwner, cleanName)
    }

    internal companion object {
        const val MAX_CI_REPOSITORIES = 5
        const val WORKFLOW_RUNS_PER_PAGE = 20
        const val DEFAULT_FRESHNESS_TTL_MILLIS = 2 * 60 * 1000L
        private const val SUMMARY_WINDOW_SECONDS = 86_400L
    }
}

private fun encodeDailySummarySegment(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
