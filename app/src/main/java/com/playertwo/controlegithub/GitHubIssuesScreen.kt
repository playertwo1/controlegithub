package com.playertwo.controlegithub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class WorkIssueViewMode {
    LIST,
    KANBAN,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GitHubIssuesScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession?,
    sessionRestoring: Boolean,
    sessionStorageError: Boolean,
    onConnected: suspend (GitHubSession) -> Boolean,
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    onShowPullRequests: () -> Unit = {},
    cacheStore: GitHubCacheStore? = null,
    kanbanStore: KanbanStore? = null,
    initialKanban: Boolean = false,
) {
    val context = LocalContext.current
    val activeKanbanStore =
        remember(kanbanStore, context) {
            kanbanStore ?: DataStoreKanbanStore(context)
        }
    var viewMode by rememberSaveable(session?.user?.login) {
        mutableStateOf(if (initialKanban) WorkIssueViewMode.KANBAN else WorkIssueViewMode.LIST)
    }
    var selectedScope by rememberSaveable(session?.user?.login) { mutableStateOf(GitHubIssueScope.ASSIGNED) }
    var selectedState by rememberSaveable(session?.user?.login) { mutableStateOf(GitHubIssueState.OPEN) }
    var workFilter by rememberSaveable(session?.user?.login, stateSaver = WorkListFilterSaver) {
        mutableStateOf(WorkListFilter())
    }
    val (searchSubmitVersion, triggerSearchSubmit) = rememberSearchSubmitTrigger()
    val effectiveFilter = rememberDebouncedWorkFilter(workFilter, searchSubmitVersion)
    val pagerFilter = if (session?.isOffline == true) WorkListFilter() else effectiveFilter
    var refreshVersion by rememberSaveable(session?.user?.login) { mutableIntStateOf(0) }
    val pager =
        remember(client, session?.accessToken, selectedScope, selectedState, pagerFilter, refreshVersion, cacheStore) {
            session?.let {
                GitHubIssuePager(
                    client = client,
                    accessToken = it.accessToken,
                    scope = selectedScope,
                    state = selectedState,
                    cacheStore = cacheStore,
                    accountLogin = it.user.login,
                    workFilter = pagerFilter,
                )
            }
        }
    val scope = rememberCoroutineScope()
    val issuesState =
        rememberPagedListState(
            pager = pager,
            stateKey = listOf(client, session?.user?.login, selectedScope, selectedState),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubIssuePager::cancel,
            config =
                PagedListConfig(
                    preserveItemsOnError = true,
                    preserveItemsAcrossPagerReset = true,
                    hooks = PagedListHooks(onUnauthorized = { session?.let(onSessionExpired) }),
                ),
        )
    val issues = issuesState.items
    val visibleIssues =
        remember(issues, effectiveFilter, session?.isOffline) {
            if (session?.isOffline == true) filterIssuesLocally(issues, effectiveFilter) else issues
        }
    var knownLabels by remember(session?.user?.login) { mutableStateOf(emptyList<String>()) }
    var knownAuthors by remember(session?.user?.login) {
        mutableStateOf(listOfNotNull(session?.user?.login))
    }
    LaunchedEffect(issues, session?.user?.login) {
        knownLabels = mergeDistinctSortedLabels(knownLabels, issues.flatMap(GitHubIssue::labels))
        knownAuthors =
            mergeDistinctSortedAuthors(
                knownAuthors,
                issues.mapNotNull(GitHubIssue::author) + listOfNotNull(session?.user?.login),
            )
    }
    val hasNext = issuesState.hasNext
    val loaded = issuesState.loaded
    val loading = issuesState.loading
    val isOfflineCache = issuesState.isOfflineCache
    val cachedAtMillis = issuesState.cachedAtMillis
    val errorMessage = issuesState.errorMessage
    val retryAt = issuesState.retryAt
    var openedIssue by rememberSaveable(stateSaver = GitHubIssueSaver) { mutableStateOf<GitHubIssue?>(null) }
    var openedIssueAccountLogin by rememberSaveable { mutableStateOf(session?.user?.login) }
    LaunchedEffect(session?.user?.login, sessionRestoring) {
        if (!sessionRestoring) {
            val currentLogin = session?.user?.login
            if (openedIssueAccountLogin != currentLogin) {
                openedIssue = null
                openedIssueAccountLogin = currentLogin
            }
        }
    }
    var movingIssue by rememberSaveable(session?.user?.login, stateSaver = GitHubIssueSaver) {
        mutableStateOf<GitHubIssue?>(null)
    }
    var kanbanMapping by remember(session?.user?.login) { mutableStateOf(emptyMap<String, KanbanColumn>()) }
    var movedIssue by remember(session?.user?.login) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(session?.user?.login, activeKanbanStore) {
        val login = session?.user?.login
        if (login != null) {
            val mapping = withContext(Dispatchers.IO) { activeKanbanStore.load(login) }
            withContext(Dispatchers.Main.immediate) { kanbanMapping = mapping }
        } else {
            kanbanMapping = emptyMap()
        }
    }

    LaunchedEffect(pager, sessionRestoring) {
        if (pager != null && !sessionRestoring) issuesState.loadNext()
    }

    if (movingIssue != null && session != null) {
        val currentIssue = movingIssue!!
        val currentColumn = resolveKanbanColumn(currentIssue, kanbanMapping)
        AlertDialog(
            onDismissRequest = { movingIssue = null },
            title = { Text("Mover cartão") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Selecione a coluna para #${currentIssue.number} · ${currentIssue.title}:",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    KanbanColumn.entries.forEach { targetColumn ->
                        val isCurrent = targetColumn == currentColumn
                        OutlinedButton(
                            onClick = {
                                val target = targetColumn
                                val issueToMove = currentIssue
                                movingIssue = null
                                scope.launch {
                                    val updated =
                                        withContext(Dispatchers.IO) {
                                            activeKanbanStore.setColumn(
                                                session.user.login,
                                                issueToMove.identity,
                                                target,
                                            )
                                        }
                                    movedIssue = issueToMove.identity
                                    kanbanMapping = updated
                                }
                            },
                            enabled = !isCurrent,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .testTag("kanban_move_target_${targetColumn.name.lowercase(Locale.ROOT)}"),
                        ) {
                            Text(if (isCurrent) "${targetColumn.label} (atual)" else targetColumn.label)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { movingIssue = null }) {
                    Text("Cancelar")
                }
            },
        )
    }

    val appNavigator = LocalAppNavigator.current
    val openIssueDetail: (GitHubIssue) -> Unit = { issue ->
        if (appNavigator != null && session != null) {
            appNavigator.push(
                AppRoute.IssueDetail(
                    issue = issue,
                    isOffline = isOfflineCache || session.isOffline,
                ),
            )
        } else {
            openedIssue = issue
        }
    }

    val visibleIssue =
        if (appNavigator == null) {
            openedIssue.takeIf { openedIssueAccountLogin == session?.user?.login }
        } else {
            null
        }
    if (visibleIssue != null && session != null) {
        GitHubIssueDetailScreen(
            modifier = modifier,
            client = client,
            session = session,
            issue = visibleIssue,
            onBack = { openedIssue = null },
            onSessionExpired = onSessionExpired,
            onAppearance = onAppearance,
            isOffline = isOfflineCache || session.isOffline,
            cacheStore = cacheStore,
        )
    } else if (viewMode == WorkIssueViewMode.KANBAN && session != null) {
        GitHubIssuesKanbanView(
            modifier = modifier,
            session = session,
            issues = visibleIssues,
            selectedScope = selectedScope,
            selectedState = selectedState,
            workFilter = workFilter,
            knownLabels = knownLabels,
            knownAuthors = knownAuthors,
            loading = loading,
            isOfflineCache = isOfflineCache,
            cachedAtMillis = cachedAtMillis,
            errorMessage = errorMessage,
            retryAt = retryAt,
            hasNext = hasNext,
            kanbanMapping = kanbanMapping,
            movedIssue = movedIssue,
            onScopeChange = { selectedScope = it },
            onStateChange = { selectedState = it },
            onFilterChange = { workFilter = it },
            onSubmitSearch = triggerSearchSubmit,
            onRefresh = { refreshVersion++ },
            onRetry = { scope.launch { issuesState.loadNext() } },
            onLoadMore = { scope.launch { issuesState.loadNext() } },
            onAppearance = onAppearance,
            onShowPullRequests = onShowPullRequests,
            onSwitchToList = { viewMode = WorkIssueViewMode.LIST },
            onOpenIssue = openIssueDetail,
            onMoveIssue = { issue -> movingIssue = issue },
        )
    } else {
        val offlineNotice = rememberOfflineNotice(isOfflineCache, cachedAtMillis)
        val errorNotice = rememberNotice(retryNotice(errorMessage, retryAt))
        LazyColumn(
            modifier.fillMaxSize(),
            state = listState,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item(key = "issues-header") {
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
                Text("Seu trabalho", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.accessibleHeading())
            }

            item(key = "work-type-filter") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = viewMode == WorkIssueViewMode.LIST,
                        onClick = { viewMode = WorkIssueViewMode.LIST },
                        label = { Text("Issues") },
                    )
                    FilterChip(
                        selected = false,
                        onClick = onShowPullRequests,
                        label = { Text("Pull requests") },
                    )
                    if (session != null) {
                        FilterChip(
                            selected = viewMode == WorkIssueViewMode.KANBAN,
                            onClick = { viewMode = WorkIssueViewMode.KANBAN },
                            label = { Text("Quadro") },
                            modifier = Modifier.testTag("filter_chip_kanban"),
                        )
                    }
                }
            }

            when {
                sessionRestoring -> {
                    item(key = "issues-restoring") {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Restaurando sessão segura…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                session == null -> {
                    item(key = "issues-sign-in") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "Conecte sua conta GitHub para consultar as issues que ela pode acessar.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (sessionStorageError) {
                                Text("O armazenamento seguro informou uma falha ao encerrar a sessão.", color = MaterialTheme.colorScheme.error)
                            }
                            GitHubSignIn(onConnected)
                        }
                    }
                }

                else -> {
                    item(key = "issues-account") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Issues do GitHub", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                                Text("@${session.user.login}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            }
                            IconButton(onClick = { refreshVersion++ }, enabled = !loading) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar issues")
                            }
                        }
                    }
                    item(key = "issues-offline-cache") {
                        NoticeSlot(offlineNotice) { OfflineCacheBadge(it.cachedAtMillis) }
                    }
                    item(key = "issues-filters") {
                        GitHubIssueFilterGroups(
                            selectedScope = selectedScope,
                            selectedState = selectedState,
                            onScopeChange = { selectedScope = it },
                            onStateChange = { selectedState = it },
                        )
                    }
                    item(key = "issues-search-filter") {
                        WorkListSearchFilterBar(
                            filter = workFilter,
                            onFilterChange = { workFilter = it },
                            onSubmitSearch = triggerSearchSubmit,
                            searchLabel = "Buscar issues",
                            searchPlaceholder = "Título, número ou termo",
                            availableLabels = knownLabels,
                            availableAuthors = knownAuthors,
                            tagPrefix = "issues",
                        )
                    }
                    item(key = "issues-loading") {
                        if (loading && visibleIssues.isEmpty()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text("Carregando issues…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } else {
                            Spacer(Modifier.height(0.dp))
                        }
                    }
                    item(key = "issues-error") {
                        NoticeSlot(errorNotice) { failure ->
                            GitHubErrorBanner(
                                message = failure.message,
                                retryAtEpochMillis = failure.retryAtEpochMillis,
                                retryEnabled = !loading,
                                onRetry = { scope.launch { issuesState.loadNext() } },
                            )
                        }
                    }
                    val canSlide = !offlineNotice.isMoving && !errorNotice.isMoving
                    item(key = "issues-empty") {
                        if (loaded && visibleIssues.isEmpty() && errorMessage == null) {
                            Box(itemMotion(canSlide = canSlide)) {
                                WorkListEmptyState(
                                    hasActiveFilters = workFilter.hasActiveFilters,
                                    defaultMessage = "Nenhuma issue encontrada com estes filtros.",
                                    filteredMessage = "Nenhuma issue corresponde à busca ou aos filtros ativos.",
                                    onClearFilters = { workFilter = workFilter.cleared() },
                                    tagPrefix = "issues",
                                )
                            }
                        } else {
                            Spacer(Modifier.height(0.dp))
                        }
                    }
                    items(visibleIssues, key = GitHubIssue::identity) { issue ->
                        GitHubIssueCard(
                            issue = issue,
                            modifier = itemMotion(canSlide = canSlide),
                            onClick = { openIssueDetail(issue) },
                        )
                    }
                    item(key = "issues-more") {
                        if (hasNext && errorMessage == null) {
                            TextButton(
                                onClick = { scope.launch { issuesState.loadNext() } },
                                enabled = !loading,
                                modifier = itemMotion(canSlide = canSlide).fillMaxWidth(),
                            ) {
                                if (loading) {
                                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Text("Carregar mais issues")
                                }
                            }
                        } else {
                            Spacer(Modifier.height(0.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GitHubIssueFilterGroups(
    selectedScope: GitHubIssueScope,
    selectedState: GitHubIssueState,
    onScopeChange: (GitHubIssueScope) -> Unit,
    onStateChange: (GitHubIssueState) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AccessibleSectionHeading("Participação", fontSize = 16.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GitHubIssueScope.entries.forEach { choice ->
                FilterChip(
                    selected = selectedScope == choice,
                    onClick = { onScopeChange(choice) },
                    label = { Text(choice.label) },
                )
            }
        }
        AccessibleSectionHeading("Estado", fontSize = 16.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GitHubIssueState.entries.forEach { choice ->
                FilterChip(
                    selected = selectedState == choice,
                    onClick = { onStateChange(choice) },
                    label = { Text(choice.label) },
                )
            }
        }
    }
}

internal fun buildKanbanFilterSummary(
    selectedScope: GitHubIssueScope,
    selectedState: GitHubIssueState,
    workFilter: WorkListFilter,
): String {
    val parts =
        buildList {
            add(selectedScope.label)
            add(selectedState.label)
            val activeQuery = workFilter.normalizedQuery
            if (activeQuery.isNotEmpty()) {
                add("Busca: $activeQuery")
            }
            workFilter.normalizedLabel?.let { label ->
                add("Rótulo: $label")
            }
            workFilter.normalizedAuthor?.let { author ->
                add("Autor: @$author")
            }
        }
    return parts.joinToString(" · ")
}

@Composable
private fun KanbanFilterSummaryBar(
    selectedScope: GitHubIssueScope,
    selectedState: GitHubIssueState,
    workFilter: WorkListFilter,
    onClearFilters: () -> Unit,
    onOpenFilters: () -> Unit,
) {
    val summaryText =
        buildAnnotatedString {
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                append("Filtros: ")
            }
            withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)) {
                append(buildKanbanFilterSummary(selectedScope, selectedState, workFilter))
            }
        }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier.fillMaxWidth().testTag("kanban_filter_summary"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = summaryText,
                fontSize = 13.sp,
                maxLines = if (workFilter.hasActiveCriteria) 3 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (workFilter.hasActiveCriteria) {
                TextButton(
                    onClick = onClearFilters,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.minTouchTargetHeight().testTag("kanban_filter_clear_button"),
                ) {
                    Text("Limpar", fontSize = 13.sp)
                }
            }
            OutlinedButton(
                onClick = onOpenFilters,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.minTouchTargetHeight().testTag("kanban_filters_button"),
            ) {
                Icon(AppIcons.FilterList, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Filtros", fontSize = 13.sp)
            }
        }
    }
}

@Suppress("LongParameterList", "LongMethod")
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun GitHubIssuesKanbanView(
    modifier: Modifier,
    session: GitHubSession,
    issues: List<GitHubIssue>,
    selectedScope: GitHubIssueScope,
    selectedState: GitHubIssueState,
    workFilter: WorkListFilter,
    knownLabels: List<String>,
    knownAuthors: List<String>,
    loading: Boolean,
    isOfflineCache: Boolean,
    cachedAtMillis: Long?,
    errorMessage: String?,
    retryAt: Long?,
    hasNext: Boolean,
    kanbanMapping: Map<String, KanbanColumn>,
    movedIssue: String?,
    onScopeChange: (GitHubIssueScope) -> Unit,
    onStateChange: (GitHubIssueState) -> Unit,
    onFilterChange: (WorkListFilter) -> Unit,
    onSubmitSearch: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onAppearance: () -> Unit,
    onShowPullRequests: () -> Unit,
    onSwitchToList: () -> Unit,
    onOpenIssue: (GitHubIssue) -> Unit,
    onMoveIssue: (GitHubIssue) -> Unit,
) {
    var showFilterSheet by rememberSaveable(session.user.login) { mutableStateOf(false) }

    if (showFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            sheetState = sheetState,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    AccessibleSectionHeading("Filtros do quadro", fontSize = 18.sp)
                    TextButton(
                        onClick = { showFilterSheet = false },
                        modifier =
                            Modifier
                                .minTouchTargetHeight()
                                .testTag("kanban_filter_sheet_done"),
                    ) {
                        Text("Concluir")
                    }
                }
                GitHubIssueFilterGroups(
                    selectedScope = selectedScope,
                    selectedState = selectedState,
                    onScopeChange = onScopeChange,
                    onStateChange = onStateChange,
                )
                WorkListSearchFilterBar(
                    filter = workFilter,
                    onFilterChange = onFilterChange,
                    onSubmitSearch = onSubmitSearch,
                    searchLabel = "Buscar issues",
                    searchPlaceholder = "Título, número ou termo",
                    availableLabels = knownLabels,
                    availableAuthors = knownAuthors,
                    tagPrefix = "kanban",
                )
                if (selectedState == GitHubIssueState.OPEN) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("kanban_open_state_hint"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                "Issues fechadas permanecem ocultas de Concluído enquanto Estado estiver em Abertas. Selecione Fechadas ou Todas para exibi-las.",
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(
        modifier =
            modifier
                .fillMaxSize()
                .imePadding(),
    ) {
        val boardHeight = (maxHeight - 380.dp).coerceAtLeast(320.dp)
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                IconButton(onClick = onAppearance) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
                }
            }
            Text(
                "Seu trabalho",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.accessibleHeading(),
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = false,
                    onClick = onSwitchToList,
                    label = { Text("Issues") },
                )
                FilterChip(
                    selected = false,
                    onClick = onShowPullRequests,
                    label = { Text("Pull requests") },
                )
                FilterChip(
                    selected = true,
                    onClick = {},
                    label = { Text("Quadro") },
                    modifier = Modifier.testTag("filter_chip_kanban"),
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Quadro Kanban", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                    Text("@${session.user.login}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                IconButton(onClick = onRefresh, enabled = !loading) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar issues")
                }
            }

            KanbanFilterSummaryBar(
                selectedScope = selectedScope,
                selectedState = selectedState,
                workFilter = workFilter,
                onClearFilters = { onFilterChange(workFilter.cleared()) },
                onOpenFilters = { showFilterSheet = true },
            )

            OfflineCacheNotice(isOfflineCache, cachedAtMillis)

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("kanban_local_banner"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        "Organização local: mover os cartões organiza seu trabalho neste aparelho e não altera o estado da issue no GitHub.",
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (loading && issues.isEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Carregando issues…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            ExpandingNotice(retryNotice(errorMessage, retryAt)) { failure ->
                GitHubErrorBanner(
                    message = failure.message,
                    retryAtEpochMillis = failure.retryAtEpochMillis,
                    retryEnabled = !loading,
                    onRetry = onRetry,
                    modifier = Modifier.testTag("kanban_error_banner"),
                )
            }

            if (errorMessage == null || issues.isNotEmpty()) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(boardHeight)
                            .testTag("kanban_board_row")
                            .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    KanbanColumn.entries.forEach { col ->
                        val columnIssues =
                            issues.filter { issue ->
                                resolveKanbanColumn(issue, kanbanMapping) == col
                            }
                        KanbanColumnCard(
                            column = col,
                            issues = columnIssues,
                            showEmptyState = errorMessage == null && !loading,
                            onOpenIssue = onOpenIssue,
                            onMoveIssue = onMoveIssue,
                            movedIssue = movedIssue,
                            modifier =
                                Modifier
                                    .width(280.dp)
                                    .fillMaxHeight()
                                    .testTag("kanban_column_${col.name.lowercase(Locale.ROOT)}"),
                        )
                    }
                }
            }

            if (hasNext && errorMessage == null) {
                TextButton(
                    onClick = onLoadMore,
                    enabled = !loading,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("kanban_load_more_button"),
                ) {
                    if (loading) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Carregar mais issues")
                    }
                }
            }
        }
    }
}

@Suppress("LongParameterList", "LongMethod")
@Composable
internal fun KanbanColumnCard(
    column: KanbanColumn,
    issues: List<GitHubIssue>,
    showEmptyState: Boolean,
    onOpenIssue: (GitHubIssue) -> Unit,
    onMoveIssue: (GitHubIssue) -> Unit,
    modifier: Modifier = Modifier,
    movedIssue: String? = null,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(12.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                AccessibleSectionHeading(
                    text = column.label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                ) {
                    RollingCount(issues.size.toLong()) { count ->
                        Text(
                            "$count",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            // A lista existe mesmo vazia: sem ela, o primeiro cartão a chegar não teria de onde entrar.
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    state = rememberListStuckToTop(issues.firstOrNull()?.identity),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(issues, key = GitHubIssue::identity) { issue ->
                        KanbanIssueCard(
                            issue = issue,
                            onOpen = { onOpenIssue(issue) },
                            onMove = { onMoveIssue(issue) },
                            modifier = cardMotion(isJustMoved = issue.identity == movedIssue),
                        )
                    }
                }
                if (issues.isEmpty() && showEmptyState) {
                    Text(
                        "Nenhuma issue",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            }
        }
    }
}

@Suppress("LongMethod")
@Composable
private fun KanbanIssueCard(
    issue: GitHubIssue,
    onOpen: () -> Unit,
    onMove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = onOpen)
                        .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)
                        .testTag("kanban_card_${issue.number}"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    issue.title,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${issue.repository} · #${issue.number}",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                )
                Text(
                    "${if (issue.state == GitHubIssueState.OPEN) "Aberta" else "Fechada"} · ${issue.author?.let { "por @$it" } ?: "autor indisponível"}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
                if (issue.labels.isNotEmpty()) {
                    Text(
                        issue.labels.joinToString(" · "),
                        color = MaterialTheme.colorScheme.secondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(
                    onClick = onMove,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("kanban_move_card_${issue.number}"),
                ) {
                    Text("Mover", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun GitHubIssueCard(
    issue: GitHubIssue,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AccessibleClickableCard(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(issue.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Text("${issue.repository} · #${issue.number}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        Text(
            "${if (issue.state == GitHubIssueState.OPEN) "Aberta" else "Fechada"} · ${issue.author?.let { "por @$it" } ?: "autor indisponível"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        if (issue.assignees.isNotEmpty()) {
            Text("Responsáveis: ${issue.assignees.joinToString { "@$it" }}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
        if (issue.labels.isNotEmpty()) {
            Text(issue.labels.joinToString(" · "), color = MaterialTheme.colorScheme.secondary, fontSize = 12.sp)
        }
        issue.updatedAt?.let {
            val date = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault()).format(it)
            Text("Atualizada em $date", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}
