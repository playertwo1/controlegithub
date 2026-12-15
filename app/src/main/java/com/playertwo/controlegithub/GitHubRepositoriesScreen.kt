package com.playertwo.controlegithub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Composable
internal fun GitHubRepositoriesScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession?,
    sessionRestoring: Boolean,
    sessionStorageError: Boolean,
    sessionExpired: Boolean,
    onConnected: suspend (GitHubSession) -> Boolean,
    onSessionExpired: (GitHubSession) -> Unit,
    onLogout: () -> Unit,
    onAppearance: () -> Unit,
    favoritesStore: RepositoryFavoritesStore? = null,
    favoriteCleanupError: Boolean = false,
    favoriteOperations: Mutex = remember { Mutex() },
    cacheStore: GitHubCacheStore? = null,
    gridPreferences: RepositoryGridPreferences? = null,
) {
    val accountLogin = session?.user?.login
    val accessToken = session?.accessToken
    var refreshVersion by remember(accessToken) { mutableIntStateOf(0) }
    val pager =
        remember(client, accessToken, refreshVersion, cacheStore) {
            session?.let {
                GitHubRepositoryPager(
                    client = client,
                    accessToken = it.accessToken,
                    cacheStore = cacheStore,
                    accountLogin = it.user.login,
                )
            }
        }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val favoriteStore =
        remember(context, favoritesStore) {
            favoritesStore ?: DataStoreRepositoryFavoritesStore(context)
        }
    val recentStore =
        LocalRecentRepositoriesStore.current ?: remember(context) {
            DataStoreRecentRepositoriesStore(context)
        }
    val activeGridPreferences =
        remember(context, gridPreferences) {
            gridPreferences ?: RepositoryGridPreferences(context)
        }
    val loadedGridColumns by activeGridPreferences.columns.collectAsState(initial = null)
    var gridColumnsSaveError by remember(activeGridPreferences) { mutableStateOf(false) }

    fun setGridColumns(columns: Int) {
        val normalized = normalizeRepositoryGridColumns(columns)
        scope.launch {
            try {
                activeGridPreferences.setColumns(normalized)
                gridColumnsSaveError = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                gridColumnsSaveError = true
            }
        }
    }
    var recentRepositories by remember(accountLogin) { mutableStateOf(emptyList<RecentRepositoryEntry>()) }
    var repositories by remember(client, accountLogin) { mutableStateOf(emptyList<GitHubRepository>()) }
    var emptyProbeResults by remember(client, accountLogin) {
        mutableStateOf<Map<Long, RepositoryEmptyStatus>>(emptyMap())
    }
    var hasNext by remember(pager) { mutableStateOf(false) }
    var loaded by remember(pager) { mutableStateOf(false) }
    var loading by remember(pager) { mutableStateOf(false) }
    var retryPending by remember(pager) { mutableStateOf(false) }
    var isOfflineCache by remember(client, accountLogin) { mutableStateOf(false) }
    var cachedAtMillis by remember(client, accountLogin) { mutableStateOf<Long?>(null) }
    var errorMessage by remember(pager) { mutableStateOf<String?>(null) }
    var retryAt by remember(pager) { mutableStateOf<Long?>(null) }
    var selectedRepository by rememberSaveable(stateSaver = GitHubRepositorySaver) {
        mutableStateOf<GitHubRepository?>(null)
    }
    var selectedRepositoryAccountLogin by rememberSaveable { mutableStateOf(accountLogin) }
    LaunchedEffect(accountLogin, sessionRestoring) {
        if (!sessionRestoring) {
            if (selectedRepositoryAccountLogin != accountLogin) {
                selectedRepository = null
                selectedRepositoryAccountLogin = accountLogin
            }
        }
    }
    var confirmClearRecentHistory by rememberSaveable { mutableStateOf(false) }
    var searchQuery by remember(client, accountLogin) { mutableStateOf("") }
    var visibilityFilter by rememberSaveable(accountLogin) { mutableStateOf(RepositoryVisibilityFilter.ALL) }
    var languageFilter by rememberSaveable(accountLogin) { mutableStateOf<String?>(null) }
    var healthFilter by rememberSaveable(accountLogin) { mutableStateOf<RepositoryHealthStatus?>(null) }
    var sortOrder by rememberSaveable(accountLogin) { mutableStateOf(RepositorySort.RECENT) }
    var advancedFiltersExpanded by rememberSaveable(accountLogin) { mutableStateOf(false) }
    var favoriteIds by remember(client, accountLogin) { mutableStateOf<Set<Long>?>(null) }
    var favoritesLoadError by remember(client, accountLogin) { mutableStateOf(false) }
    var favoritesWriteError by remember(client, accountLogin) { mutableStateOf(false) }
    var favoritesSaving by remember(client, accountLogin) { mutableStateOf(false) }
    var favoritesOnly by rememberSaveable(accountLogin) { mutableStateOf(false) }
    var favoritesRetry by remember(client, accountLogin) { mutableIntStateOf(0) }
    var globalSearchMode by remember(client, accountLogin) { mutableStateOf(false) }
    var globalQuery by remember(client, accountLogin) { mutableStateOf("") }
    var globalTrendingPeriod by remember(client, accountLogin) { mutableStateOf(GitHubTrendingPeriod.DAY) }
    var globalPager by remember(client, accessToken) { mutableStateOf<GitHubGlobalRepositorySearchPager?>(null) }
    var globalResults by remember(client, accountLogin) { mutableStateOf(emptyList<GitHubRepository>()) }
    var globalHasNext by remember(client, accountLogin) { mutableStateOf(false) }
    var globalLoaded by remember(client, accountLogin) { mutableStateOf(false) }
    var globalLoading by remember(client, accountLogin) { mutableStateOf(false) }
    var globalRetryPending by remember(client, accountLogin) { mutableStateOf(false) }
    var globalErrorMessage by remember(client, accountLogin) { mutableStateOf<String?>(null) }
    var globalRetryAt by remember(client, accountLogin) { mutableStateOf<Long?>(null) }
    LaunchedEffect(recentStore, accountLogin, selectedRepository) {
        if (accountLogin == null) {
            recentRepositories = emptyList()
        } else if (selectedRepository == null) {
            recentRepositories =
                withContext(Dispatchers.IO) {
                    runCatching { recentStore.load(accountLogin) }.getOrDefault(emptyList())
                }
        }
    }
    LaunchedEffect(favoriteStore, accountLogin, favoritesRetry) {
        if (accountLogin == null) {
            favoriteIds = null
            favoritesLoadError = false
        } else {
            favoriteIds = null
            favoritesLoadError = false
            try {
                favoriteIds = withContext(Dispatchers.IO) { favoriteStore.load(accountLogin) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                favoriteIds = null
                favoritesLoadError = true
                favoritesOnly = false
            }
        }
    }
    LaunchedEffect(repositories, accessToken, session?.isOffline, isOfflineCache, refreshVersion) {
        val activeSession = session ?: return@LaunchedEffect
        if (activeSession.isOffline || isOfflineCache) return@LaunchedEffect
        val existing = emptyProbeResults
        if (repositories.none { it.isEmptyCandidate && it.id !in existing }) return@LaunchedEffect
        var activeCall: GitHubHttpCall? = null
        try {
            val updated =
                withContext(Dispatchers.IO) {
                    checkEmptyRepositoryCandidates(
                        repositories = repositories,
                        existingResults = existing,
                        isCancelled = { !coroutineContext.isActive },
                    ) { candidate ->
                        confirmRepositoryEmpty(
                            client = client,
                            accessToken = activeSession.accessToken,
                            owner = candidate.owner,
                            name = candidate.name,
                            onCallCreated = { activeCall = it },
                        )
                    }
                }
            if (updated != existing) emptyProbeResults = updated
        } finally {
            activeCall?.cancel()
        }
    }
    val resolvedRepositories =
        remember(repositories, emptyProbeResults) {
            repositories.map { repository ->
                val confirmed =
                    repository.isEmptyCandidate &&
                        emptyProbeResults[repository.id] == RepositoryEmptyStatus.EMPTY
                if (confirmed == repository.confirmedEmpty) repository else repository.copy(confirmedEmpty = confirmed)
            }
        }
    val availableLanguages =
        remember(resolvedRepositories) {
            resolvedRepositories
                .mapNotNull(GitHubRepository::language)
                .distinctBy { it.lowercase(Locale.ROOT) }
                .sortedBy { it.lowercase(Locale.ROOT) }
        }
    val visibleRepositories =
        remember(
            resolvedRepositories,
            searchQuery,
            visibilityFilter,
            languageFilter,
            favoriteIds,
            favoritesOnly,
            healthFilter,
            sortOrder,
        ) {
            val filtered =
                filterGitHubRepositories(
                    resolvedRepositories,
                    searchQuery,
                    visibilityFilter,
                    languageFilter,
                    favoriteIds.orEmpty(),
                    favoritesOnly && favoriteIds != null,
                )
            sortGitHubRepositories(filterByHealth(filtered, healthFilter), sortOrder)
        }
    val activeFilterCount =
        listOf(
            visibilityFilter != RepositoryVisibilityFilter.ALL,
            languageFilter != null,
            favoritesOnly,
            healthFilter != null,
        ).count { it }

    fun clearFilters() {
        visibilityFilter = RepositoryVisibilityFilter.ALL
        languageFilter = null
        favoritesOnly = false
        healthFilter = null
    }

    fun setFavorite(
        repository: GitHubRepository,
        favorite: Boolean,
    ) {
        val login = accountLogin ?: return
        if (favoriteIds == null || favoritesSaving) return
        scope.launch {
            favoritesSaving = true
            favoritesWriteError = false
            try {
                val updated =
                    withContext(Dispatchers.IO) {
                        favoriteOperations.withLock {
                            favoriteStore.setFavorite(login, repository.id, favorite)
                        }
                    }
                if (accountLogin == login) favoriteIds = updated
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (accountLogin == login) favoritesWriteError = true
            } finally {
                if (accountLogin == login) favoritesSaving = false
            }
        }
    }

    suspend fun loadNextPage() {
        val activePager = pager ?: return
        if (loading) return
        loading = true
        errorMessage = null
        retryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { activePager.loadNext() }) {
                is GitHubPageResult.Loaded -> {
                    repositories = result.items
                    hasNext = result.hasNext
                    loaded = true
                    retryPending = false
                    isOfflineCache = result.isOfflineCache
                    cachedAtMillis = result.cachedAtMillis
                }

                is GitHubPageResult.RateLimited -> {
                    if (result.items.isNotEmpty() || repositories.isEmpty()) {
                        repositories = result.items
                    }
                    retryPending = true
                    retryAt = result.retryAtEpochMillis
                    errorMessage = GitHubHttpError.RATE_LIMITED.userMessage
                }

                is GitHubPageResult.Failed -> {
                    if (result.items.isNotEmpty() || repositories.isEmpty()) {
                        repositories = result.items
                    }
                    if (result.error == GitHubHttpError.UNAUTHORIZED && session != null) {
                        retryPending = false
                        onSessionExpired(session)
                    } else {
                        retryPending = true
                        errorMessage = result.message
                    }
                }
            }
        } finally {
            loading = false
        }
    }

    suspend fun loadNextGlobalPage(activePager: GitHubGlobalRepositorySearchPager? = globalPager) {
        val targetPager = activePager ?: return
        if (globalLoading) return
        globalLoading = true
        globalErrorMessage = null
        globalRetryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { targetPager.loadNext() }) {
                is GitHubPageResult.Loaded -> {
                    if (globalPager === targetPager) {
                        globalResults = result.items
                        globalHasNext = result.hasNext
                        globalLoaded = true
                        globalRetryPending = false
                    }
                }

                is GitHubPageResult.RateLimited -> {
                    if (globalPager === targetPager) {
                        if (result.items.isNotEmpty() || globalResults.isEmpty()) {
                            globalResults = result.items
                        }
                        globalRetryPending = true
                        globalRetryAt = result.retryAtEpochMillis
                        globalErrorMessage = GitHubHttpError.RATE_LIMITED.userMessage
                    }
                }

                is GitHubPageResult.Failed -> {
                    if (globalPager === targetPager) {
                        if (result.items.isNotEmpty() || globalResults.isEmpty()) {
                            globalResults = result.items
                        }
                        if (result.error == GitHubHttpError.UNAUTHORIZED && session != null) {
                            globalRetryPending = false
                            onSessionExpired(session)
                        } else {
                            globalRetryPending = true
                            globalErrorMessage = result.message
                        }
                    }
                }
            }
        } finally {
            if (globalPager === targetPager) {
                globalLoading = false
            }
        }
    }

    fun submitGlobalSearch(period: GitHubTrendingPeriod = globalTrendingPeriod) {
        val activeSession = session ?: return
        val trimmed = globalQuery.trim()
        if (globalLoading || activeSession.isOffline) return
        globalPager?.cancel()
        val newPager =
            GitHubGlobalRepositorySearchPager(
                client = client,
                accessToken = activeSession.accessToken,
                query = githubTrendingRepositoryQuery(trimmed, period),
            )
        globalPager = newPager
        globalResults = emptyList()
        globalHasNext = false
        globalLoaded = false
        globalRetryPending = false
        globalErrorMessage = null
        globalRetryAt = null
        scope.launch {
            loadNextGlobalPage(newPager)
        }
    }

    LaunchedEffect(pager) {
        if (pager != null) loadNextPage()
    }
    DisposableEffect(pager) {
        onDispose { pager?.cancel() }
    }
    DisposableEffect(globalPager) {
        onDispose { globalPager?.cancel() }
    }

    val appNavigator = LocalAppNavigator.current
    val openRepositoryDetail: (GitHubRepository) -> Unit = { repository ->
        if (appNavigator != null && session != null) {
            appNavigator.push(
                AppRoute.RepositoryDetail(
                    repository = repository,
                    isOffline = isOfflineCache || session.isOffline
                )
            )
        } else {
            selectedRepository = repository
        }
    }

    // O efeito acima só limpa depois da composição; isto impede um quadro com a seleção de outra conta.
    val openRepository = if (appNavigator == null) {
        selectedRepository.takeIf { selectedRepositoryAccountLogin == accountLogin }
    } else null
    if (openRepository != null && session != null) {
        GitHubRepositoryDetailScreen(
            modifier = modifier,
            client = client,
            session = session,
            repository = openRepository,
            onBack = { selectedRepository = null },
            onSessionExpired = onSessionExpired,
            onAppearance = onAppearance,
            isOffline = isOfflineCache || session.isOffline,
            cacheStore = cacheStore,
        )
    } else if (loadedGridColumns == null) {
        Column(modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "CONTROLE / GITHUB",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onAppearance) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
                }
            }
            Spacer(Modifier.height(22.dp))
            Text("Seus repositórios", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        }
    } else {
        val gridColumns = loadedGridColumns!!
        val fullSpan: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
        val horizontalPadding =
            when (gridColumns) {
                3 -> 12.dp
                2 -> 16.dp
                else -> 24.dp
            }
        val itemSpacing =
            when (gridColumns) {
                3 -> 8.dp
                2 -> 12.dp
                else -> 16.dp
            }
        LazyVerticalGrid(
            columns = GridCells.Fixed(gridColumns),
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(if (gridColumns == 3) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            item(span = fullSpan) {
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "CONTROLE / GITHUB",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            letterSpacing = 2.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = globalQuery,
                            onValueChange = { globalQuery = it },
                            modifier = Modifier.fillMaxWidth().testTag("global_search_input"),
                            label = { Text("Buscar no GitHub público") },
                            placeholder = { Text("Ex.: owner/repo, compose, linux") },
                            singleLine = true,
                            trailingIcon = {
                                if (globalQuery.isNotEmpty()) {
                                    IconButton(onClick = { globalQuery = "" }) {
                                        Icon(Icons.Outlined.Close, contentDescription = "Limpar busca global")
                                    }
                                }
                            }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            GitHubTrendingPeriod.entries.forEach { period ->
                                FilterChip(
                                    selected = globalTrendingPeriod == period,
                                    onClick = {
                                        globalTrendingPeriod = period
                                        if (globalLoaded) submitGlobalSearch(period)
                                    },
                                    label = { Text(period.label) },
                                    modifier = Modifier.testTag("global_trending_${period.name.lowercase()}_chip")
                                )
                            }
                        }
                        Text(
                            "Atualizados no período, ordenados por estrelas totais.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                        if (session.isOffline) {
                            AccessibleStatusBanner(
                                text = "Modo offline: Conexão necessária para pesquisar repositórios no GitHub.",
                                isError = true,
                                modifier = Modifier.testTag("global_search_offline_banner")
                            )
                        }
                        Button(
                            onClick = ::submitGlobalSearch,
                            enabled = !globalLoading && !session.isOffline,
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("global_search_submit_button"),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(if (globalQuery.isBlank()) "Ver destaques" else "Pesquisar")
                        }
                        if (globalResults.isNotEmpty()) {
                            RepositoryGridColumnsRow(
                                selectedColumns = gridColumns,
                                saveError = gridColumnsSaveError,
                                onSelectColumns = ::setGridColumns
                            )
                        }
                    }
                }

                if (globalLoading && globalResults.isEmpty()) {
                    item(span = fullSpan) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Pesquisando repositórios no GitHub…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                globalErrorMessage?.let { message ->
                    item(span = fullSpan) {
                        GitHubErrorBanner(
                            message = message,
                            retryAtEpochMillis = globalRetryAt,
                            retryEnabled = !globalLoading,
                            onRetry = { scope.launch { loadNextGlobalPage() } }
                        )
                    }
                }

                if (globalLoaded && globalResults.isEmpty() && globalErrorMessage == null) {
                    item(span = fullSpan) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Nenhum repositório público encontrado para a busca.", fontWeight = FontWeight.SemiBold)
                            Text("Tente outro termo, nome de repositório ou organização.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                items(globalResults, key = GitHubRepository::id) { repository ->
                    GitHubRepositoryCard(
                        repository = repository,
                        isFavorite = repository.id in favoriteIds.orEmpty(),
                        favoriteEnabled = favoriteIds != null && !favoritesSaving,
                        onFavoriteClick = { setFavorite(repository, repository.id !in favoriteIds.orEmpty()) },
                        onClick = { openRepositoryDetail(repository) },
                        columns = gridColumns,
                        showOwnerInCompact = true
                    )
                }

                if (globalLoaded && globalHasNext) {
                    item(span = fullSpan) {
                        Button(
                            onClick = { scope.launch { loadNextGlobalPage() } },
                            enabled = !globalLoading && !globalRetryPending,
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            if (globalLoading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text("Carregar mais")
                        }
                    }
                }
            } else {
                if (isOfflineCache) {
                item(span = fullSpan) {
                    OfflineCacheBadge(cachedAtMillis)
                }
            }

            if (recentRepositories.isNotEmpty()) {
                item(key = "recent_repositories_section", span = fullSpan) {
                    RecentRepositoriesSection(
                        entries = recentRepositories,
                        onClearHistory = {
                            if (accountLogin != null) confirmClearRecentHistory = true
                        },
                        onSelectEntry = { entry ->
                            val target = repositories.firstOrNull {
                                it.fullName.equals(entry.fullName, ignoreCase = true)
                            } ?: entry.toGitHubRepository()
                            openRepositoryDetail(target)
                        },
                        modifier = Modifier.testTag("recent_repositories_section")
                    )
                    if (confirmClearRecentHistory) {
                        ClearRecentRepositoriesConfirmationDialog(
                            onDismiss = { confirmClearRecentHistory = false },
                            onConfirm = {
                                confirmClearRecentHistory = false
                                val login = accountLogin ?: return@ClearRecentRepositoriesConfirmationDialog
                                scope.launch {
                                    withContext(Dispatchers.IO) { runCatching { recentStore.clear(login) } }
                                    recentRepositories = emptyList()
                                }
                            }
                        )
                    }
                }
            }

            if (favoriteCleanupError) {
                item(span = fullSpan) { Text("Não foi possível apagar ou restaurar favoritos. Tente sair novamente.", color = MaterialTheme.colorScheme.error) }
            }
            if (sessionStorageError) {
                item(span = fullSpan) { Text("Não foi possível encerrar a sessão segura. Tente sair novamente.", color = MaterialTheme.colorScheme.error) }
            }

            if (loading && repositories.isEmpty()) {
                item(span = fullSpan) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Restaurando sessão segura…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else if (session == null) {
                item(span = fullSpan) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            if (sessionExpired) {
                                "Sua sessão expirou. Conecte-se novamente para carregar seus repositórios."
                            } else {
                                "Conecte sua conta GitHub para ver os repositórios que ela pode acessar."
                            },
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (sessionStorageError) {
                            Text("O armazenamento seguro informou uma falha ao encerrar a sessão.", color = MaterialTheme.colorScheme.error)
                        }
                        GitHubSignIn(onConnected)
                    }
                }
            } else {
                item(span = fullSpan) {
                    GitHubErrorBanner(
                        message = message,
                        retryAtEpochMillis = retryAt,
                        retryEnabled = !loading,
                        onRetry = { scope.launch { loadNextPage() } }
                    )
                }
            }

            if (loaded && repositories.isEmpty() && errorMessage == null) {
                item(span = fullSpan) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(AppIcons.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                        Text("Nenhum repositório acessível", fontWeight = FontWeight.SemiBold)
                        Text("A lista da conta está vazia ou não há repositórios concedidos a este app.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(
                            onClick = {
                                emptyProbeResults = emptyMap()
                                refreshVersion++
                            },
                            enabled = !loading,
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar repositórios")
                        }
                    }
                }

                item(span = fullSpan) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !globalSearchMode,
                            onClick = { globalSearchMode = false },
                            label = { Text("Meus repositórios") },
                            modifier = Modifier.testTag("my_repos_mode_chip"),
                        )
                        FilterChip(
                            selected = globalSearchMode,
                            onClick = { globalSearchMode = true },
                            label = { Text("Explorar GitHub") },
                            modifier = Modifier.testTag("global_search_mode_chip"),
                        )
                    }
                }

                if (globalSearchMode) {
                    item(span = fullSpan) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Pesquise repositórios públicos de qualquer pessoa ou organização no GitHub.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp,
                            )
                            OutlinedTextField(
                                value = globalQuery,
                                onValueChange = { globalQuery = it },
                                modifier = Modifier.fillMaxWidth().testTag("global_search_input"),
                                label = { Text("Buscar no GitHub público") },
                                placeholder = { Text("Ex.: owner/repo, compose, linux") },
                                singleLine = true,
                                trailingIcon = {
                                    if (globalQuery.isNotEmpty()) {
                                        IconButton(onClick = { globalQuery = "" }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "Limpar busca global")
                                        }
                                    }
                                },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                GitHubTrendingPeriod.entries.forEach { period ->
                                    FilterChip(
                                        selected = globalTrendingPeriod == period,
                                        onClick = {
                                            globalTrendingPeriod = period
                                            if (globalLoaded) submitGlobalSearch(period)
                                        },
                                        label = { Text(period.label) },
                                        modifier = Modifier.testTag("global_trending_${period.name.lowercase()}_chip"),
                                    )
                                }
                            }
                            Text(
                                "Atualizados no período, ordenados por estrelas totais.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 12.sp,
                            )
                            Button(
                                onClick = ::submitGlobalSearch,
                                enabled = !globalLoading && !session.isOffline,
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("global_search_submit_button"),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(if (globalQuery.isBlank()) "Ver destaques" else "Pesquisar")
                            }
                            if (globalResults.isNotEmpty()) {
                                RepositoryGridColumnsRow(
                                    selectedColumns = gridColumns,
                                    saveError = gridColumnsSaveError,
                                    onSelectColumns = ::setGridColumns,
                                )
                            }
                        }
                    }

                    if (globalLoading && globalResults.isEmpty()) {
                        item(span = fullSpan) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Pesquisando repositórios no GitHub…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    globalErrorMessage?.let { message ->
                        item(span = fullSpan) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(message, color = MaterialTheme.colorScheme.error)
                                globalRetryAt?.let { deadline ->
                                    val safeTime =
                                        android.text.format.DateFormat
                                            .getTimeFormat(LocalContext.current)
                                            .format(Date(deadline))
                                    Text("Tente novamente após $safeTime.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                                }
                                TextButton(onClick = { scope.launch { loadNextGlobalPage() } }, enabled = !globalLoading) {
                                    Text("Tentar novamente")
                                }
                            }
                        }
                    }

                    if (globalLoaded && globalResults.isEmpty() && globalErrorMessage == null) {
                        item(span = fullSpan) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Nenhum repositório público encontrado para a busca.", fontWeight = FontWeight.SemiBold)
                                Text("Tente outro termo, nome de repositório ou organização.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    items(globalResults, key = GitHubRepository::id) { repository ->
                        GitHubRepositoryCard(
                            repository = repository,
                            isFavorite = repository.id in favoriteIds.orEmpty(),
                            favoriteEnabled = favoriteIds != null && !favoritesSaving,
                            onFavoriteClick = { setFavorite(repository, repository.id !in favoriteIds.orEmpty()) },
                            onClick = { selectedRepository = repository },
                            columns = gridColumns,
                            showOwnerInCompact = true,
                        )
                    }

                    if (globalLoaded && globalHasNext) {
                        item(span = fullSpan) {
                            Button(
                                onClick = { scope.launch { loadNextGlobalPage() } },
                                enabled = !globalLoading && !globalRetryPending,
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                if (globalLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Carregar mais")
                                }
                            }
                        }
                    }
                } else {
                    if (isOfflineCache) {
                        item(span = fullSpan) {
                            OfflineCacheBadge(cachedAtMillis)
                        }
                    }

                    if (recentRepositories.isNotEmpty()) {
                        item(key = "recent_repositories_section", span = fullSpan) {
                            RecentRepositoriesSection(
                                entries = recentRepositories,
                                onClearHistory = {
                                    if (accountLogin != null) confirmClearRecentHistory = true
                                },
                                onSelectEntry = { entry ->
                                    selectedRepository = repositories.firstOrNull {
                                        it.fullName.equals(entry.fullName, ignoreCase = true)
                                    } ?: entry.toGitHubRepository()
                                },
                                modifier = Modifier.testTag("recent_repositories_section"),
                            )
                            if (confirmClearRecentHistory) {
                                ClearRecentRepositoriesConfirmationDialog(
                                    onDismiss = { confirmClearRecentHistory = false },
                                    onConfirm = {
                                        confirmClearRecentHistory = false
                                        val login = accountLogin ?: return@ClearRecentRepositoriesConfirmationDialog
                                        scope.launch {
                                            withContext(Dispatchers.IO) { runCatching { recentStore.clear(login) } }
                                            recentRepositories = emptyList()
                                        }
                                    },
                                )
                            }
                        }
                    }

                    if (favoriteCleanupError) {
                        item(span = fullSpan) { Text("Não foi possível apagar ou restaurar favoritos. Tente sair novamente.", color = MaterialTheme.colorScheme.error) }
                    }
                    if (sessionStorageError) {
                        item(span = fullSpan) { Text("Não foi possível encerrar a sessão segura. Tente sair novamente.", color = MaterialTheme.colorScheme.error) }
                    }

                    if (loading && repositories.isEmpty()) {
                        item(span = fullSpan) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Carregando repositórios…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }

                    if (loaded && repositories.isNotEmpty()) {
                        item(span = fullSpan) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    modifier = Modifier.fillMaxWidth(),
                                    label = { Text("Buscar repositórios") },
                                    placeholder = { Text("Nome, proprietário ou linguagem") },
                                    singleLine = true,
                                    trailingIcon = {
                                        if (searchQuery.isNotEmpty()) {
                                            IconButton(onClick = { searchQuery = "" }) {
                                                Icon(Icons.Outlined.Close, contentDescription = "Limpar busca")
                                            }
                                        }
                                    },
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RepositorySortMenu(sortOrder, { sortOrder = it }, Modifier.weight(1f))
                                    val filtersLabel = if (activeFilterCount > 0) "Filtros ($activeFilterCount)" else "Filtros"
                                    TextButton(
                                        modifier =
                                            Modifier
                                                .minTouchTargetHeight()
                                                .expandableState(advancedFiltersExpanded)
                                                .testTag("my_repo_filters"),
                                        onClick = { advancedFiltersExpanded = !advancedFiltersExpanded },
                                    ) { Text(filtersLabel) }
                                }
                                when {
                                    favoritesLoadError -> {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text("Não foi possível carregar favoritos", color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                                            TextButton(onClick = { favoritesRetry++ }) { Text("Tentar novamente") }
                                        }
                                    }

                                    favoritesWriteError -> {
                                        Text("Não foi possível salvar o favorito", color = MaterialTheme.colorScheme.error)
                                    }

                                    advancedFiltersExpanded && favoriteIds == null -> {
                                        Text(
                                            "Carregando favoritos…",
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                                if (hasNext && !advancedFiltersExpanded) {
                                    Text(
                                        "Ordem dos ${repositories.size} repositórios carregados.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                    )
                                }
                                if (advancedFiltersExpanded) {
                                    Text(
                                        "Filtros aplicados aos ${repositories.size} repositórios carregados.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 12.sp,
                                    )
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        FilterChip(
                                            selected = visibilityFilter == RepositoryVisibilityFilter.ALL,
                                            onClick = { visibilityFilter = RepositoryVisibilityFilter.ALL },
                                            label = { Text("Todos") },
                                        )
                                        FilterChip(
                                            selected = visibilityFilter == RepositoryVisibilityFilter.PUBLIC,
                                            onClick = { visibilityFilter = RepositoryVisibilityFilter.PUBLIC },
                                            label = { Text("Públicos") },
                                        )
                                        FilterChip(
                                            selected = visibilityFilter == RepositoryVisibilityFilter.PRIVATE,
                                            onClick = { visibilityFilter = RepositoryVisibilityFilter.PRIVATE },
                                            label = { Text("Privados") },
                                        )
                                        FilterChip(
                                            selected = favoritesOnly,
                                            onClick = { favoritesOnly = !favoritesOnly },
                                            enabled = favoriteIds != null && !favoritesSaving,
                                            label = { Text("Favoritos") },
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        FilterChip(
                                            selected = languageFilter == null,
                                            onClick = { languageFilter = null },
                                            label = { Text("Todas as linguagens") },
                                        )
                                        availableLanguages.forEach { language ->
                                            FilterChip(
                                                selected = languageFilter.equals(language, ignoreCase = true),
                                                onClick = {
                                                    languageFilter = if (languageFilter.equals(language, ignoreCase = true)) null else language
                                                },
                                                label = { Text(language) },
                                            )
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        FilterChip(
                                            selected = healthFilter == null,
                                            onClick = { healthFilter = null },
                                            label = { Text("Qualquer saúde") },
                                        )
                                        RepositoryHealthStatus.entries.forEach { status ->
                                            FilterChip(
                                                selected = healthFilter == status,
                                                onClick = { healthFilter = if (healthFilter == status) null else status },
                                                label = { Text(status.label) },
                                            )
                                        }
                                    }
                                    RepositoryGridColumnsRow(
                                        selectedColumns = gridColumns,
                                        saveError = gridColumnsSaveError,
                                        onSelectColumns = ::setGridColumns,
                                    )
                                    if (activeFilterCount > 0) {
                                        TextButton(onClick = ::clearFilters) { Text("Limpar filtros") }
                                    }
                                }
                            }
                        }
                    }

                    errorMessage?.let { message ->
                        item(span = fullSpan) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(message, color = MaterialTheme.colorScheme.error)
                                retryAt?.let { deadline ->
                                    val safeTime =
                                        android.text.format.DateFormat
                                            .getTimeFormat(androidx.compose.ui.platform.LocalContext.current)
                                            .format(Date(deadline))
                                    Text("Tente novamente após $safeTime.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                                }
                                TextButton(onClick = { scope.launch { loadNextPage() } }, enabled = !loading) {
                                    Text("Tentar novamente")
                                }
                            }
                        }
                    }

                    if (loaded && repositories.isEmpty() && errorMessage == null) {
                        item(span = fullSpan) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Outlined.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                                Text("Nenhum repositório acessível", fontWeight = FontWeight.SemiBold)
                                Text("A lista da conta está vazia ou não há repositórios concedidos a este app.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                TextButton(
                                    onClick = {
                                        emptyProbeResults = emptyMap()
                                        refreshVersion++
                                    },
                                    enabled = !loading,
                                ) { Text("Atualizar") }
                            }
                        }
                    }

                    if (loaded && repositories.isNotEmpty() && visibleRepositories.isEmpty()) {
                        item(span = fullSpan) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Nenhum repositório corresponde aos critérios", fontWeight = FontWeight.SemiBold)
                                Text("Os critérios consideram apenas os repositórios carregados.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (activeFilterCount > 0 && !advancedFiltersExpanded) {
                                    TextButton(onClick = ::clearFilters) { Text("Limpar filtros") }
                                }
                            }
                        }
                    }

                    items(visibleRepositories, key = GitHubRepository::id) { repository ->
                        GitHubRepositoryCard(
                            repository = repository,
                            isFavorite = repository.id in favoriteIds.orEmpty(),
                            favoriteEnabled = favoriteIds != null && !favoritesSaving,
                            onFavoriteClick = { setFavorite(repository, repository.id !in favoriteIds.orEmpty()) },
                            onClick = { selectedRepository = repository },
                            columns = gridColumns,
                            highlightPoorHealth = true,
                        )
                    }

                    if (loaded && hasNext) {
                        item(span = fullSpan) {
                            Button(
                                onClick = { scope.launch { loadNextPage() } },
                                enabled = !loading && !retryPending,
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                shape = RoundedCornerShape(16.dp),
                            ) {
                                if (loading) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Carregar mais")
                                }
                            }
                        }
                    } else if (retryPending && repositories.isNotEmpty() && errorMessage == null) {
                        item(span = fullSpan) {
                            TextButton(onClick = { scope.launch { loadNextPage() } }, enabled = !loading) {
                                Text("Tentar carregar a próxima página")
                            }
                        }
                    }
                }
            }

            items(visibleRepositories, key = GitHubRepository::id) { repository ->
                GitHubRepositoryCard(
                    repository = repository,
                    isFavorite = repository.id in favoriteIds.orEmpty(),
                    favoriteEnabled = favoriteIds != null && !favoritesSaving,
                    onFavoriteClick = { setFavorite(repository, repository.id !in favoriteIds.orEmpty()) },
                    onClick = { openRepositoryDetail(repository) },
                    columns = gridColumns,
                    highlightPoorHealth = true
                )
            }

            if (loaded && hasNext) {
                item(span = fullSpan) {
                    Button(
                        onClick = { scope.launch { loadNextPage() } },
                        enabled = !loading && !retryPending,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        if (loading) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        else Text("Carregar mais")
                    }
                }
            } else if (retryPending && repositories.isNotEmpty() && errorMessage == null) {
                item(span = fullSpan) {
                    TextButton(onClick = { scope.launch { loadNextPage() } }, enabled = !loading) {
                        Text("Tentar carregar a próxima página")
                    }
                }
            }
            }
        }
        }
    }
}

@Composable
private fun RepositorySortMenu(
    current: RepositorySort,
    onSelect: (RepositorySort) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        TextButton(
            modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { stateDescription = if (expanded) "Expandido" else "Recolhido" }
                    .testTag("my_repo_sort"),
            onClick = { expanded = true },
        ) {
            Text("Ordem: ${current.label}", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            RepositorySort.entries.forEach { option ->
                val isSelected = current == option
                DropdownMenuItem(
                    text = { Text(option.label) },
                    trailingIcon =
                        if (isSelected) {
                            { Icon(Icons.Outlined.Check, contentDescription = null) }
                        } else {
                            null
                        },
                    modifier = Modifier.semantics { selected = isSelected },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun RepositoryGridColumnsRow(
    selectedColumns: Int,
    saveError: Boolean,
    onSelectColumns: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Por linha:", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            REPOSITORY_GRID_COLUMN_OPTIONS.forEach { count ->
                val description = if (count == 1) "1 repositório por linha" else "$count repositórios por linha"
                FilterChip(
                    selected = selectedColumns == count,
                    onClick = { onSelectColumns(count) },
                    label = {
                        Box(
                            modifier = Modifier.defaultMinSize(minWidth = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("$count", textAlign = TextAlign.Center)
                        }
                    },
                    modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp)
                            .testTag("repo_grid_columns_$count")
                            .semantics { contentDescription = description },
                )
            }
        }
        if (saveError) {
            Text(
                "Não foi possível salvar a escolha de colunas.",
                color = MaterialTheme.colorScheme.error,
                fontSize = 12.sp,
            )
        }
    }
}

internal val PoorHealthBorderKey = SemanticsPropertyKey<Boolean>("PoorHealthBorder")

@Composable
private fun GitHubRepositoryCard(
    repository: GitHubRepository,
    isFavorite: Boolean,
    favoriteEnabled: Boolean,
    onFavoriteClick: () -> Unit,
    onClick: () -> Unit,
    columns: Int = DEFAULT_REPOSITORY_GRID_COLUMNS,
    showOwnerInCompact: Boolean = false,
    highlightPoorHealth: Boolean = false,
) {
    val favoriteDescription = if (isFavorite) {
        "Remover ${repository.fullName} dos favoritos"
    } else {
        "Adicionar ${repository.fullName} aos favoritos"
    }
    val favoriteIcon = if (isFavorite) Icons.Filled.Star else AppIcons.StarBorder
    val cornerRadius = when (columns) {
        3 -> 14.dp
        2 -> 16.dp
        else -> 20.dp
    }
    val healthStatus = repository.health.status
    val poorHealth =
        healthStatus == RepositoryHealthStatus.EMPTY ||
            healthStatus == RepositoryHealthStatus.STALE || healthStatus == RepositoryHealthStatus.ABANDONED
    val showsPoorHealthBorder = highlightPoorHealth && poorHealth
    Surface(
        shape = RoundedCornerShape(cornerRadius),
        border = if (showsPoorHealthBorder) BorderStroke(1.dp, MaterialTheme.colorScheme.error) else null,
        color = MaterialTheme.colorScheme.surface,
        modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics { this[PoorHealthBorderKey] = showsPoorHealthBorder }
                .testTag("repo_card_${repository.id}")
                .clickable(role = Role.Button, onClick = onClick),
    ) {
        when (columns) {
            3 -> {
                Column(
                    Modifier.padding(start = 10.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        repository.name,
                        fontSize = 13.sp,
                        lineHeight = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(end = 6.dp),
                    )
                    if (showOwnerInCompact) {
                        Text(
                            repository.owner,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp,
                            lineHeight = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(end = 6.dp),
                        )
                    }
                    Text(
                        repository.health.compactSummary,
                        color = repository.health.status.color(),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(end = 6.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "★ ${repository.stars}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                repository.language ?: if (repository.isPrivate) "Privado" else "Público",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = onFavoriteClick, enabled = favoriteEnabled) {
                            Icon(
                                imageVector = favoriteIcon,
                                contentDescription = favoriteDescription,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            2 -> {
                Column(
                    Modifier.padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                repository.name,
                                fontSize = 15.sp,
                                lineHeight = 19.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                repository.owner,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = onFavoriteClick, enabled = favoriteEnabled) {
                            Icon(
                                imageVector = favoriteIcon,
                                contentDescription = favoriteDescription,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Text(
                        repository.health.compactSummary,
                        color = repository.health.status.color(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    val meta =
                        buildString {
                            append(if (repository.isPrivate) "Privado" else "Público")
                            repository.language?.let { append(" · ").append(it) }
                            append(" · ★ ").append(repository.stars)
                        }
                    Text(
                        meta,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    repository.description?.takeIf(String::isNotBlank)?.let { description ->
                        Text(
                            description,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(end = 6.dp),
                        )
                    }
                }
            }

            else -> {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(repository.fullName, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        IconButton(onClick = onFavoriteClick, enabled = favoriteEnabled) {
                            Icon(
                                imageVector = favoriteIcon,
                                contentDescription = favoriteDescription,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (repository.isPrivate) "Privado" else "Público",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        repository.language?.let { language ->
                            Text("  ·  $language", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        Text("  ·  ★ ${repository.stars}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Text(
                        repository.health.summary,
                        color = repository.health.status.color(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    repository.description?.takeIf(String::isNotBlank)?.let { description ->
                        Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 19.sp)
                    }
                }
            }
        }
    }
}
