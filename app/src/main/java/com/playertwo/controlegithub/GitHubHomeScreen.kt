package com.playertwo.controlegithub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicBoolean

internal sealed interface GitHubProfileLoadResult {
    data class Loaded(
        val profile: GitHubAccountProfile,
        val isOfflineCache: Boolean = false,
        val cachedAtMillis: Long? = null,
    ) : GitHubProfileLoadResult

    data object Unauthorized : GitHubProfileLoadResult

    data class Failed(
        val message: String,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubProfileLoadResult
}

internal class GitHubProfileLoader(
    private val client: GitHubHttpClient,
    private val cacheStore: GitHubCacheStore? = null,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    suspend fun load(session: GitHubSession): GitHubProfileLoadResult =
        withContext(Dispatchers.IO) {
            val cached = cacheStore?.get(session.user.login, USER_PROFILE_PATH)
            try {
                val response = client.get(USER_PROFILE_PATH, session.accessToken, ifNoneMatch = cached?.etag).await()
                handleResponse(session, cached, response, allowUnconditionalRetry = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                GitHubProfileLoadResult.Failed(INVALID_PROFILE_MESSAGE)
            }
        }

    /** Última leitura guardada, para mostrar enquanto a atual não chega. */
    suspend fun cached(session: GitHubSession): GitHubAccountProfile? =
        withContext(Dispatchers.IO) {
            cacheStore?.get(session.user.login, USER_PROFILE_PATH)?.let { entry ->
                runCatching { GitHubAccountProfile.parse(entry.payload, session.user.login) }.getOrNull()
            }
        }

    private suspend fun handleResponse(
        session: GitHubSession,
        cached: CachedResponse?,
        response: GitHubHttpResult,
        allowUnconditionalRetry: Boolean,
    ): GitHubProfileLoadResult =
        when (response) {
            is GitHubHttpResult.Success -> {
                if (response.statusCode == 304) {
                    val cachedProfile =
                        cached?.let { entry ->
                            runCatching { GitHubAccountProfile.parse(entry.payload, session.user.login) }.getOrNull()
                        }
                    if (cached != null && cachedProfile != null) {
                        val updatedEtag = response.headers.etag ?: cached.etag
                        cacheStore?.updateTimestamp(
                            accountLogin = session.user.login,
                            resourceKey = USER_PROFILE_PATH,
                            revalidatedAtMillis = nowMillis(),
                            etag = updatedEtag,
                        )
                        GitHubProfileLoadResult.Loaded(cachedProfile)
                    } else if (allowUnconditionalRetry) {
                        val freshResponse = client.get(USER_PROFILE_PATH, session.accessToken, ifNoneMatch = null).await()
                        handleResponse(session, cached, freshResponse, allowUnconditionalRetry = false)
                    } else {
                        GitHubProfileLoadResult.Failed(INVALID_PROFILE_MESSAGE)
                    }
                } else {
                    val parsed = GitHubAccountProfile.parse(response.body, session.user.login)
                    cacheStore?.put(
                        accountLogin = session.user.login,
                        resourceKey = USER_PROFILE_PATH,
                        payload = response.body,
                        statusCode = response.statusCode,
                        etag = response.headers.etag,
                    )
                    GitHubProfileLoadResult.Loaded(parsed)
                }
            }

            is GitHubHttpResult.Failure -> {
                if (response.error == GitHubHttpError.UNAUTHORIZED) {
                    GitHubProfileLoadResult.Unauthorized
                } else {
                    val cachedProfile =
                        cached?.let { entry ->
                            runCatching { GitHubAccountProfile.parse(entry.payload, session.user.login) }.getOrNull()
                        }
                    if (cached != null && cachedProfile != null) {
                        GitHubProfileLoadResult.Loaded(
                            profile = cachedProfile,
                            isOfflineCache = true,
                            cachedAtMillis = cached.createdAtMillis,
                        )
                    } else {
                        GitHubProfileLoadResult.Failed(response.error.userMessage, response.retryAtEpochMillis)
                    }
                }
            }
        }

    internal companion object {
        const val USER_PROFILE_PATH = "/user"
        const val INVALID_PROFILE_MESSAGE = "A resposta do perfil do GitHub é inválida. Tente novamente."
    }
}

internal class GitHubHomeState(
    initialLogin: String? = null,
    initialAccessToken: String? = null,
    initialProfile: GitHubAccountProfile? = null,
    initialIsOffline: Boolean = false,
) {
    var sessionLogin: String? by mutableStateOf(initialLogin)
    var sessionAccessToken: String? by mutableStateOf(initialAccessToken)
    var sessionOffline: Boolean by mutableStateOf(initialIsOffline)
    var profile: GitHubAccountProfile? by mutableStateOf(initialProfile)
    var profileLoaded: Boolean by mutableStateOf(initialProfile != null)
    var profileLoading: Boolean by mutableStateOf(false)
    var profileOfflineCache: Boolean by mutableStateOf(false)
    var profileCachedAtMillis: Long? by mutableStateOf(null)
    var profileError: String? by mutableStateOf(null)
    var profileErrorRetryAt: Long? by mutableStateOf(null)
    var summary: DailySummary? by mutableStateOf(null)
    var summaryLoaded: Boolean by mutableStateOf(false)
    var summaryUnavailable: Boolean by mutableStateOf(false)
    var recentRepositories: List<RecentRepositoryEntry> by mutableStateOf(emptyList())
    var recentRepositoriesLoaded: Boolean by mutableStateOf(false)
    var unauthorized: Boolean by mutableStateOf(false)
    var refreshVersion: Int by mutableIntStateOf(0)
    var handledProfileRefreshVersion: Int by mutableIntStateOf(0)
    var handledSummaryRefreshVersion: Int by mutableIntStateOf(0)
    var handledRecentRefreshVersion: Int by mutableIntStateOf(0)
    var summaryRefreshVersion: Int by mutableIntStateOf(0)
    var handledSummaryRetryVersion: Int by mutableIntStateOf(0)
    private var sessionExpiryReported = AtomicBoolean(false)

    fun syncSession(session: GitHubSession?) {
        val nextLogin = session?.user?.login
        val nextToken = session?.accessToken
        val nextOffline = session?.isOffline == true
        if (sessionLogin != nextLogin || sessionAccessToken != nextToken) {
            reset(session)
        } else {
            val promotedOnline = sessionOffline && session != null && !nextOffline
            sessionOffline = nextOffline
            val shouldApplyInitialProfile =
                session?.initialProfile != null && (!nextOffline || (!profileLoaded && profile == null))
            if (shouldApplyInitialProfile) {
                profile = session?.initialProfile
                profileLoaded = true
                profileOfflineCache = false
                profileCachedAtMillis = null
                profileError = null
            }
            if (promotedOnline) {
                summaryLoaded = false
                recentRepositoriesLoaded = false
            }
        }
    }

    fun reset(session: GitHubSession? = null) {
        sessionLogin = session?.user?.login
        sessionAccessToken = session?.accessToken
        sessionOffline = session?.isOffline == true
        profile = session?.initialProfile
        profileLoaded = session?.initialProfile != null
        profileLoading = false
        profileOfflineCache = false
        profileCachedAtMillis = null
        profileError = null
        profileErrorRetryAt = null
        summary = null
        summaryLoaded = false
        summaryUnavailable = false
        recentRepositories = emptyList()
        recentRepositoriesLoaded = false
        unauthorized = false
        refreshVersion = 0
        handledProfileRefreshVersion = 0
        handledSummaryRefreshVersion = 0
        handledRecentRefreshVersion = 0
        summaryRefreshVersion = 0
        handledSummaryRetryVersion = 0
        sessionExpiryReported = AtomicBoolean(false)
    }

    /** Primeira leitura ainda sem nada para mostrar, nem guardado nem falha. */
    val isWaitingForProfile: Boolean
        get() = profile == null && profileError == null && !unauthorized

    val isWaitingForSummary: Boolean
        get() = summary == null && !summaryUnavailable && !unauthorized

    fun shouldLoadProfile(): Boolean = !profileLoaded || refreshVersion != handledProfileRefreshVersion

    fun isForcedProfileRefresh(): Boolean = refreshVersion != handledProfileRefreshVersion

    fun shouldLoadSummary(): Boolean = !summaryLoaded || isForcedSummaryRefresh()

    fun isForcedSummaryRefresh(): Boolean =
        refreshVersion != handledSummaryRefreshVersion ||
            summaryRefreshVersion != handledSummaryRetryVersion

    fun shouldLoadRecentRepositories(): Boolean = !recentRepositoriesLoaded || refreshVersion != handledRecentRefreshVersion

    fun markSessionExpiredOnce(): Boolean {
        unauthorized = true
        return sessionExpiryReported.compareAndSet(false, true)
    }
}

@Composable
internal fun GitHubHomeScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession,
    sessionRestoring: Boolean,
    onOpenRepositories: () -> Unit,
    onSessionExpired: (GitHubSession) -> Unit,
    onLogout: () -> Unit,
    onAppearance: () -> Unit,
    cacheStore: GitHubCacheStore? = null,
    providedSummary: DailySummary? = null,
    homeState: GitHubHomeState =
        remember(session.user.login, session.accessToken) {
            GitHubHomeState(
                initialLogin = session.user.login,
                initialAccessToken = session.accessToken,
                initialProfile = session.initialProfile,
            )
        },
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val markdownNavigator = LocalGitHubMarkdownNavigator.current
    val recentStore =
        LocalRecentRepositoriesStore.current ?: remember(context) {
            DataStoreRecentRepositoriesStore(context)
        }
    LaunchedEffect(homeState, session.user.login, session.accessToken, session.initialProfile) {
        homeState.syncSession(session)
    }

    fun notifySessionExpiredOnce() {
        if (homeState.markSessionExpiredOnce()) {
            onSessionExpired(session)
        }
    }

    LaunchedEffect(homeState, recentStore, session.user.login, homeState.refreshVersion, sessionRestoring) {
        if (sessionRestoring) return@LaunchedEffect
        homeState.syncSession(session)
        val targetRefresh = homeState.refreshVersion
        recentStore
            .observe(session.user.login)
            .flowOn(Dispatchers.IO)
            .catch { emit(emptyList()) }
            .collect { entries ->
                homeState.recentRepositories = entries
                homeState.recentRepositoriesLoaded = true
                homeState.handledRecentRefreshVersion = targetRefresh
            }
    }

    LaunchedEffect(
        homeState,
        client,
        cacheStore,
        session.accessToken,
        session.isOffline,
        homeState.refreshVersion,
        sessionRestoring,
    ) {
        if (sessionRestoring) return@LaunchedEffect
        homeState.syncSession(session)
        if (homeState.unauthorized || !homeState.shouldLoadProfile()) return@LaunchedEffect
        val targetRefresh = homeState.refreshVersion
        homeState.profileLoading = true
        homeState.profileError = null
        homeState.profileErrorRetryAt = null
        try {
            val loader = GitHubProfileLoader(client = client, cacheStore = cacheStore)
            val savedProfile = if (homeState.profile == null) loader.cached(session) else null
            if (savedProfile != null) homeState.profile = savedProfile
            when (val result = loader.load(session)) {
                is GitHubProfileLoadResult.Loaded -> {
                    homeState.profile = result.profile
                    homeState.profileLoaded = true
                    homeState.profileErrorRetryAt = null
                    homeState.profileOfflineCache = result.isOfflineCache
                    homeState.profileCachedAtMillis = result.cachedAtMillis
                    homeState.handledProfileRefreshVersion = targetRefresh
                }

                GitHubProfileLoadResult.Unauthorized -> {
                    homeState.profile = null
                    homeState.profileLoaded = false
                    homeState.profileErrorRetryAt = null
                    homeState.profileOfflineCache = false
                    homeState.profileCachedAtMillis = null
                    homeState.handledProfileRefreshVersion = targetRefresh
                    notifySessionExpiredOnce()
                }

                is GitHubProfileLoadResult.Failed -> {
                    if (savedProfile != null) homeState.profileOfflineCache = true
                    homeState.profileError = result.message
                    homeState.profileErrorRetryAt = result.retryAtEpochMillis
                    homeState.handledProfileRefreshVersion = targetRefresh
                }
            }
        } finally {
            homeState.profileLoading = false
        }
    }

    LaunchedEffect(
        homeState,
        client,
        cacheStore,
        recentStore,
        session.accessToken,
        homeState.refreshVersion,
        homeState.summaryRefreshVersion,
        sessionRestoring,
        providedSummary,
    ) {
        if (providedSummary != null) {
            return@LaunchedEffect
        }
        if (sessionRestoring) return@LaunchedEffect
        homeState.syncSession(session)
        if (homeState.unauthorized || !homeState.shouldLoadSummary()) return@LaunchedEffect
        val targetRefresh = homeState.refreshVersion
        val targetSummaryRetry = homeState.summaryRefreshVersion
        val forceRefresh = homeState.isForcedSummaryRefresh()
        val loader =
            DailySummaryLoader(
                client = client,
                cacheStore = cacheStore,
                recentRepositoriesStore = recentStore,
            )
        if (homeState.summary == null) homeState.summary = loader.cached(session)
        val result = loader.load(session, forceRefresh = forceRefresh)
        if (result.unauthorized) {
            homeState.handledSummaryRefreshVersion = targetRefresh
            homeState.handledSummaryRetryVersion = targetSummaryRetry
            notifySessionExpiredOnce()
        } else {
            homeState.summaryUnavailable = result.summary == null
            if (result.summary != null) {
                homeState.summary = result.summary
                homeState.summaryLoaded = true
            }
            homeState.handledSummaryRefreshVersion = targetRefresh
            homeState.handledSummaryRetryVersion = targetSummaryRetry
        }
    }

    val profile = homeState.profile
    val loading = homeState.profileLoading
    val error = homeState.profileError
    val errorRetryAt = homeState.profileErrorRetryAt
    val summary = providedSummary ?: homeState.summary
    val recentRepositories = homeState.recentRepositories

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "CONTROLE / GITHUB",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                letterSpacing = 2.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onAppearance) { Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Seu centro de comando", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.accessibleHeading())
                Text("Perfil da conta no GitHub", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            IconButton(onClick = { homeState.refreshVersion++ }, enabled = !loading && !sessionRestoring) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar perfil")
            }
        }
        val offlineReconnect = LocalOfflineReconnect.current
        val offlineSince =
            OfflineSince(homeState.profileCachedAtMillis).takeIf { session.isOffline || homeState.profileOfflineCache }
        Column {
            Text("Sessão: @${session.user.login}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            ExpandingNotice(offlineSince) { since ->
                OfflineCacheBadge(
                    cachedAtMillis = since.cachedAtMillis,
                    modifier = Modifier.padding(top = homeSpacing),
                    onReconnect = {
                        offlineReconnect?.invoke()
                        homeState.refreshVersion++
                    },
                )
            }
        }

        val waitingForProfile = homeState.isWaitingForProfile
        if (profile != null || waitingForProfile) {
            HomeProfile(
                profile = profile ?: blankProfile(session.user.login),
                isLoading = waitingForProfile,
                onLogout = onLogout,
            )
        }

        val waitingForSummary = summary == null && homeState.isWaitingForSummary
        if (summary != null || waitingForSummary) {
            LoadingBlock(isLoading = waitingForSummary, order = HOME_SUMMARY_ORDER) {
                DailySummaryCard(
                    summary = summary ?: remember { blankSummary() },
                    onRetry = { homeState.summaryRefreshVersion++ },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        Column {
            ExpandingNotice("Atualizando perfil…".takeIf { loading && profile != null }) {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = homeSpacing),
                )
            }
            ExpandingNotice(retryNotice(error, errorRetryAt)) { failure ->
                GitHubErrorBanner(
                    message = failure.message,
                    retryAtEpochMillis = failure.retryAtEpochMillis,
                    retryEnabled = !loading,
                    retryButtonTag = "home_profile_retry_button",
                    onRetry = { homeState.refreshVersion++ },
                    modifier = Modifier.padding(bottom = homeSpacing),
                )
            }
            HomeRepositoriesCard(onOpenRepositories)
        }
        val appNavigator = LocalAppNavigator.current
        if (appNavigator != null) {
            HomePullRequestDashboardCard { appNavigator.push(AppRoute.PullRequestDashboard) }
        }
        var confirmClearHistory by rememberSaveable(session.user.login) { mutableStateOf(false) }
        RecentRepositoriesSection(
            entries = recentRepositories,
            onClearHistory = { confirmClearHistory = true },
            onSelectEntry = { entry ->
                if (appNavigator != null) {
                    appNavigator.push(
                        AppRoute.RepositoryDetail(
                            repository = entry.toGitHubRepository(),
                            isOffline = session.isOffline,
                        ),
                    )
                } else {
                    markdownNavigator?.invoke(GitHubMarkdownDestination.Repository(entry.owner, entry.name))
                }
            },
            modifier = Modifier.testTag("home_recent_repositories_section"),
            useCardContainer = true,
        )
        if (confirmClearHistory) {
            ClearRecentRepositoriesConfirmationDialog(
                onDismiss = { confirmClearHistory = false },
                onConfirm = {
                    confirmClearHistory = false
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { recentStore.clear(session.user.login) } }
                        homeState.recentRepositories = emptyList()
                    }
                },
            )
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun HomeRepositoriesCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(AppIcons.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("Seus repositórios", fontWeight = FontWeight.SemiBold)
                Text("Abrir a lista real da conta", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
            Text("›", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

private val homeSpacing = 18.dp

/** Perfil, duas contagens e seguidores entram antes do resumo. */
private const val HOME_SUMMARY_ORDER = 4

/** Dados neutros, só para medir o espaço: nunca são desenhados nem lidos. */
private fun blankProfile(login: String) = GitHubAccountProfile(login, "", null, 0, 0, 0)

private fun blankSummary() =
    buildDailySummary(
        windowStart = Instant.EPOCH,
        windowEnd = Instant.EPOCH,
        workflowsStatus = DailySummarySourceStatus.NO_REPOSITORIES,
    )

@Composable
private fun ColumnScope.HomeProfile(
    profile: GitHubAccountProfile,
    isLoading: Boolean,
    onLogout: () -> Unit,
) {
    LoadingBlock(isLoading, order = 0, announcement = "Carregando perfil do GitHub…") {
        HomeProfileCard(profile, onLogout)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LoadingBlock(isLoading, order = 1, modifier = Modifier.weight(1f)) {
            AccountMetric(profile.publicRepositories, "Repositórios públicos", Modifier.fillMaxWidth())
        }
        LoadingBlock(isLoading, order = 2, modifier = Modifier.weight(1f)) {
            AccountMetric(
                profile.ownedPrivateRepositories,
                "Repositórios privados próprios",
                Modifier.fillMaxWidth(),
            )
        }
    }
    LoadingBlock(isLoading, order = HOME_SUMMARY_ORDER - 1) {
        AccountMetric(profile.followers, "Seguidores", Modifier.fillMaxWidth())
    }
    Text(
        "As contagens refletem o resumo da sua conta no GitHub. Repositórios compartilhados por colaboração ou " +
            "organização podem não estar incluídos.",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    )
}

@Composable
private fun HomeProfileCard(
    profile: GitHubAccountProfile,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "PERFIL DO GITHUB",
                color = MaterialTheme.colorScheme.primary,
                fontSize = 11.sp,
                letterSpacing = 1.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(profile.displayName ?: "@${profile.login}", fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("@${profile.login}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(
                onClick = { openExternalUriSafely(context, profile.profileUrl) },
                contentPadding = PaddingValues(0.dp),
            ) {
                Text("Abrir perfil no GitHub")
            }
            Text("Origem: Perfil do GitHub", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = onLogout, contentPadding = PaddingValues(0.dp)) { Text("Sair da conta") }
        }
    }
}

@Composable
private fun HomePullRequestDashboardCard(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("home_pull_dashboard"),
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text("Painel de PRs", fontWeight = FontWeight.SemiBold)
                Text(
                    "Situação dos PRs abertos nos seus repositórios",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
            Text("›", fontSize = 24.sp, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun DailySummaryCard(
    summary: DailySummary,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    val dateFormatter =
        remember(summary.zoneId) {
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(summary.zoneId)
        }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.testTag("daily_summary_card"),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "RESUMO DIÁRIO",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 11.sp,
                    letterSpacing = 1.sp,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color =
                        when (summary.dataSource) {
                            DailySummaryDataSource.ONLINE -> MaterialTheme.colorScheme.primaryContainer
                            DailySummaryDataSource.CACHED -> MaterialTheme.colorScheme.secondaryContainer
                            DailySummaryDataSource.PARTIAL -> MaterialTheme.colorScheme.errorContainer
                        },
                ) {
                    Text(
                        summary.dataSource.label,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color =
                            when (summary.dataSource) {
                                DailySummaryDataSource.ONLINE -> MaterialTheme.colorScheme.onPrimaryContainer
                                DailySummaryDataSource.CACHED -> MaterialTheme.colorScheme.onSecondaryContainer
                                DailySummaryDataSource.PARTIAL -> MaterialTheme.colorScheme.onErrorContainer
                            },
                        modifier =
                            Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("daily_summary_source"),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Período: ${dateFormatter.format(summary.windowStart)} até ${dateFormatter.format(summary.windowEnd)}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("daily_summary_period"),
                )
                Text(
                    "Fuso horário: ${summary.zoneId.id}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("daily_summary_timezone"),
                )
                if (summary.dataSource == DailySummaryDataSource.CACHED && summary.cachedAtMillis != null) {
                    Text(
                        "Cache atualizado em: ${dateFormatter.format(Instant.ofEpochMilli(summary.cachedAtMillis))}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("daily_summary_cached_timestamp"),
                    )
                }
            }

            val notificationsUnavailable = summary.notificationsStatus == DailySummarySourceStatus.UNAVAILABLE
            val workflowsUnavailable = summary.workflowsStatus == DailySummarySourceStatus.UNAVAILABLE
            val issuesUnavailable = summary.issuesStatus == DailySummarySourceStatus.UNAVAILABLE

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                DailyMetricBox(
                    title = "Notificações",
                    count = if (notificationsUnavailable) "—" else "${summary.metrics.totalNotifications}",
                    detail = if (notificationsUnavailable) "indisponível" else "${summary.metrics.unreadNotifications} não lidas",
                    modifier =
                        Modifier
                            .weight(1f)
                            .testTag("daily_summary_metric_notifications"),
                )
                DailyMetricBox(
                    title = "Revisões PR",
                    count = if (notificationsUnavailable) "—" else "${summary.metrics.reviewRequests}",
                    detail = if (notificationsUnavailable) "indisponível" else "solicitações",
                    modifier =
                        Modifier
                            .weight(1f)
                            .testTag("daily_summary_metric_reviews"),
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                DailyMetricBox(
                    title = "CI / Workflows",
                    count = if (workflowsUnavailable) "—" else "${summary.metrics.successfulWorkflows} / ${summary.metrics.failedWorkflows}",
                    detail = if (workflowsUnavailable) "indisponível" else "sucesso / falha",
                    modifier =
                        Modifier
                            .weight(1f)
                            .testTag("daily_summary_metric_workflows"),
                )
                DailyMetricBox(
                    title = "Issues ativas",
                    count = if (issuesUnavailable) "—" else "${summary.metrics.activeIssues}",
                    detail = if (issuesUnavailable) "indisponível" else "no período",
                    modifier =
                        Modifier
                            .weight(1f)
                            .testTag("daily_summary_metric_issues"),
                )
            }

            val ciScopeNote =
                formatDailySummaryCiScope(
                    status = summary.workflowsStatus,
                    monitoredRepositories = summary.monitoredCiRepositories,
                )
            val showRetry = summary.dataSource == DailySummaryDataSource.PARTIAL && onRetry != null
            if (ciScopeNote != null || showRetry) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (ciScopeNote != null) {
                        Text(
                            ciScopeNote,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .testTag("daily_summary_ci_scope"),
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    if (showRetry) {
                        TextButton(
                            onClick = onRetry!!,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.testTag("daily_summary_retry_button"),
                        ) {
                            Text("Tentar novamente")
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = {
                    val markdown = exportDailySummaryToMarkdown(summary)
                    clipboardManager.setText(AnnotatedString(markdown))
                    copied = true
                },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("daily_summary_export_button"),
            ) {
                Text("Exportar Markdown")
            }

            if (copied) {
                AccessibleStatusBanner(
                    text = "Resumo copiado em formato Markdown!",
                    leadingIcon = Icons.Outlined.CheckCircle,
                    modifier = Modifier.testTag("daily_summary_export_feedback"),
                )
            }
        }
    }
}

@Composable
private fun DailyMetricBox(
    title: String,
    count: String,
    detail: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(count, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            Text(detail, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AccountMetric(
    value: Long?,
    label: String,
    modifier: Modifier,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.semantics(mergeDescendants = true) { contentDescription = "$label: ${value ?: "Indisponível"}" },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(value?.toString() ?: "Indisponível", fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}
