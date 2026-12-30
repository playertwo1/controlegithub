package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

internal val PullDashboardFilterSaver: Saver<PullDashboardFilter, Any> =
    listSaver(
        save = { listOf(it.category.name, it.repository, it.query, it.sort.name) },
        restore = { saved ->
            val default = PullDashboardFilter()
            PullDashboardFilter(
                category = PullDashboardCategory.entries.firstOrNull { it.name == saved[0] } ?: default.category,
                repository = saved[1],
                query = saved[2].orEmpty(),
                sort = PullDashboardSort.entries.firstOrNull { it.name == saved.last() } ?: default.sort,
            )
        },
    )

@Stable
internal class PullDashboardState {
    var snapshot by mutableStateOf<PullDashboardSnapshot?>(null)
    var fromCache by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var progress by mutableStateOf<Pair<Int, Int>?>(null)
    var failure by mutableStateOf<PullDashboardLoadResult.Failed?>(null)

    // Uma leitura cancelada termina antes de a próxima começar, para não apagar o estado dela.
    private val refreshLock = Mutex()

    val hasNotice: Boolean get() = loading || failure != null || snapshot?.isPartial == true

    suspend fun refresh(
        loader: PullRequestDashboardLoader,
        session: GitHubSession,
        onSessionExpired: () -> Unit,
    ) = refreshLock.withLock {
        loading = true
        progress = null
        try {
            if (snapshot == null) {
                snapshot = loader.cached(session.user.login)
                fromCache = snapshot != null
            }
            if (session.isOffline) return@withLock
            when (val result = loader.load(session) { loaded, total -> progress = loaded to total }) {
                is PullDashboardLoadResult.Loaded -> {
                    snapshot = result.snapshot
                    fromCache = false
                    failure = null
                }

                is PullDashboardLoadResult.Failed -> {
                    failure = result
                    if (result.error == GitHubHttpError.UNAUTHORIZED) onSessionExpired()
                }
            }
        } finally {
            loading = false
        }
    }
}

/** Painel dos PRs abertos nos repositórios da conta: situação geral, por repositório e lista filtrável. */
@Suppress("LongParameterList", "LongMethod")
@Composable
internal fun PullRequestDashboardScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession,
    onBack: () -> Unit,
    onOpenPullRequest: (GitHubPullRequest) -> Unit,
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    cacheStore: GitHubCacheStore? = null,
    isActive: Boolean = true,
) {
    val state = remember(client, session.accessToken) { PullDashboardState() }
    val loader = remember(client, cacheStore) { PullRequestDashboardLoader(client, cacheStore) }
    var refreshVersion by remember { mutableIntStateOf(0) }
    var reasonsFor by rememberSaveable(session.user.login) { mutableStateOf<String?>(null) }
    val queueMerge = rememberQueueMerge(client, cacheStore, session) { onSessionExpired(session) }
    LaunchedEffect(state, loader, session.isOffline, refreshVersion, queueMerge.changes) {
        state.refresh(loader, session) { onSessionExpired(session) }
    }
    BackHandler(enabled = isActive, onBack = onBack)
    val readings =
        remember(client, cacheStore, session) {
            val loader = MergeReadinessLoader(client, cacheStore)
            AutopilotReadings(loader, session, queueMerge.branchUpdates) { onSessionExpired(session) }
        }
    PullRequestDashboardContent(
        modifier = modifier,
        readings = readings,
        isActive = isActive,
        login = session.user.login,
        state = state,
        isOffline = session.isOffline,
        actions =
            PullDashboardActions(
                onBack = onBack,
                onAppearance = onAppearance,
                onRefresh = { refreshVersion++ },
                onOpenPullRequest = onOpenPullRequest,
                onShowReasons = { reasonsFor = it.identity },
                onQueueAction = { pullRequest, entry ->
                    readings.snapshotOf(pullRequest.identity)?.let { read ->
                        if (entry.position == QueuePosition.NEXT) {
                            queueMerge.open(pullRequest, read)
                        } else {
                            queueMerge.askUpdate(pullRequest, read)
                        }
                    }
                },
            ),
    )
    QueueMergeDialogs(queueMerge)
    val explained =
        state.snapshot
            ?.items
            ?.firstOrNull { it.pullRequest.identity == reasonsFor }
            ?.pullRequest
    if (explained != null) {
        MergeReasonHost(
            client = client,
            cacheStore = cacheStore,
            session = session,
            pullRequest = explained,
            onOpenPullRequest = {
                reasonsFor = null
                onOpenPullRequest(explained)
            },
            onSessionExpired = { onSessionExpired(session) },
            onDismiss = { reasonsFor = null },
        )
    }
}

/** Liga a tela à operação da conta, que continua existindo quando a tela é recriada. */
@Composable
private fun rememberQueueMerge(
    client: GitHubHttpClient,
    cacheStore: GitHubCacheStore?,
    session: GitHubSession,
    onUnauthorized: () -> Unit,
): QueueMergeState {
    val state = remember(client, session.user.login) { QueueMergeStates.of(client, session.user.login) }
    val merger =
        remember(client, cacheStore, session) {
            QueueMerger(client, MergeReadinessLoader(client, cacheStore), session)
        }
    val expired by rememberUpdatedState(onUnauthorized)
    DisposableEffect(state, merger) {
        state.attach(merger) { expired() }
        onDispose { state.detach(merger) }
    }
    return state
}

internal data class PullDashboardActions(
    val onBack: () -> Unit,
    val onAppearance: () -> Unit,
    val onRefresh: () -> Unit,
    val onOpenPullRequest: (GitHubPullRequest) -> Unit,
    val onShowReasons: (GitHubPullRequest) -> Unit,
    /** Integrar o próximo ou atualizar a branch, conforme a situação mostrada. */
    val onQueueAction: (GitHubPullRequest, QueueEntry) -> Unit = { _, _ -> },
)

private enum class PullDashboardSection { HEADER, STATUS, SUMMARY, ATTENTION, REPOSITORIES, FILTERS }

private fun pullDashboardSections(
    overview: PullDashboardOverview?,
    showStatus: Boolean,
): List<PullDashboardSection> =
    buildList {
        add(PullDashboardSection.HEADER)
        if (showStatus) add(PullDashboardSection.STATUS)
        if (overview == null) return@buildList
        add(PullDashboardSection.SUMMARY)
        if (overview.ciBottleneck != null || overview.unvalidated.isNotEmpty()) add(PullDashboardSection.ATTENTION)
        if (overview.total > 0) {
            add(PullDashboardSection.REPOSITORIES)
            add(PullDashboardSection.FILTERS)
        }
    }

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun PullRequestDashboardContent(
    modifier: Modifier,
    login: String,
    state: PullDashboardState,
    isOffline: Boolean,
    actions: PullDashboardActions,
    readings: AutopilotReadings? = null,
    isActive: Boolean = true,
) {
    var side by rememberSaveable(login) { mutableStateOf(PullDashboardSide.PANEL) }
    var filter by rememberSaveable(login, stateSaver = PullDashboardFilterSaver) {
        mutableStateOf(PullDashboardFilter())
    }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val snapshot = state.snapshot
    val fetchedAt = snapshot?.fetchedAt
    val now = remember(snapshot) { Instant.now() }
    val overview = remember(snapshot) { snapshot?.let { buildPullDashboardOverview(it.items) } }
    val categoryCounts =
        remember(snapshot, filter) { pullDashboardCategoryCounts(snapshot?.items.orEmpty(), filter) }
    val visible = remember(snapshot, filter) { snapshot?.let { filterPullDashboard(it.items, filter) }.orEmpty() }
    val showAutopilot = side == PullDashboardSide.AUTOPILOT
    val autopilot =
        if (showAutopilot) {
            rememberAutopilotView(state, filter.repository, readings, isOffline, isActive)
        } else {
            null
        }
    val status = rememberNotice(state.status(isOffline))
    var hasGrownBars by rememberSaveable(login) { mutableStateOf(false) }
    val sections = pullDashboardSections(overview.takeUnless { showAutopilot }, showStatus = status.isPresent)
    val filterAndShowList: (PullDashboardFilter) -> Unit = { updated ->
        filter = updated
        scope.launch { listState.animateScrollToItem(sections.indexOf(PullDashboardSection.FILTERS).coerceAtLeast(0)) }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize().imePadding().testTag("pull_dashboard_list"),
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(sections, key = { it.name }) { section ->
            when (section) {
                PullDashboardSection.HEADER -> {
                    PullDashboardHeader(login, state.loading || isOffline, actions, side) { side = it }
                }

                PullDashboardSection.STATUS -> {
                    NoticeSlot(status) { PullDashboardStatusArea(it, actions.onRefresh) }
                }

                PullDashboardSection.SUMMARY -> {
                    PullDashboardSummary(overview!!, fetchedAt, filter, filterAndShowList)
                }

                PullDashboardSection.ATTENTION -> {
                    PullDashboardAttention(overview!!, filter, filterAndShowList)
                }

                PullDashboardSection.REPOSITORIES -> {
                    val growth = grownOnce(hasGrownBars) { hasGrownBars = true }
                    PullDashboardRepositories(overview!!, filter, filterAndShowList, growth)
                }

                PullDashboardSection.FILTERS -> {
                    PullDashboardFilters(overview!!, categoryCounts, filter, visible.size) { filter = it }
                }
            }
        }
        if (autopilot != null) {
            autopilotQueues(autopilot, actions) { PullDashboardRepositoryPicker(overview!!, filter) { filter = it } }
        }
        if (PullDashboardSection.FILTERS in sections) {
            pullDashboardList(visible, now, actions) {
                filter = PullDashboardFilter(sort = filter.sort)
            }
        }
    }
}

private fun LazyListScope.pullDashboardList(
    visible: List<PullDashboardItem>,
    now: Instant,
    actions: PullDashboardActions,
    onClearFilters: () -> Unit,
) {
    if (visible.isEmpty()) {
        item(key = "empty") {
            WorkListEmptyState(
                hasActiveFilters = true,
                defaultMessage = "",
                filteredMessage = "Nenhum pull request corresponde à busca ou aos filtros ativos.",
                onClearFilters = onClearFilters,
                tagPrefix = "pull_dashboard",
            )
        }
    }
    visible.groupBy { it.pullRequest.repository }.forEach { (repository, pulls) ->
        item(key = "repository:$repository") { PullDashboardGroupHeader(repository, pulls.size) }
        items(pulls, key = { it.pullRequest.identity }) { item ->
            PullDashboardCard(
                item = item,
                now = now,
                onShowReasons = { actions.onShowReasons(item.pullRequest) },
                onClick = { actions.onOpenPullRequest(item.pullRequest) },
            )
        }
    }
}

@Composable
private fun PullDashboardHeader(
    login: String,
    refreshBlocked: Boolean,
    actions: PullDashboardActions,
    side: PullDashboardSide,
    onSideChange: (PullDashboardSide) -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = actions.onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Voltar")
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = actions.onAppearance) {
                Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
            }
            IconButton(onClick = actions.onRefresh, enabled = !refreshBlocked) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar painel de pull requests")
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Painel de PRs", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.accessibleHeading())
        Text("Repositórios de @$login", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        PullDashboardSidePicker(side, onSideChange)
    }
}

private fun PullDashboardSnapshot.partialMessage(): String? =
    when {
        hasErrors -> {
            "Leitura parcial: o GitHub devolveu erros e a situação de alguns PRs pode estar incompleta."
        }

        isPartial -> {
            "Leitura parcial: ${items.size} de $totalCount PRs foram entregues pelo GitHub."
        }

        else -> {
            null
        }
    }

/** O que a área de situação mostra, copiado para não mudar enquanto ela recolhe. */
private data class PullDashboardStatusView(
    val isOffline: Boolean,
    val isLoading: Boolean,
    val progress: Pair<Int, Int>?,
    val isFromCache: Boolean,
    val fetchedAt: Instant?,
    val partialMessage: String?,
    val failure: PullDashboardLoadResult.Failed?,
)

private fun PullDashboardState.status(isOffline: Boolean): PullDashboardStatusView? =
    if (isOffline || hasNotice) {
        PullDashboardStatusView(
            isOffline = isOffline,
            isLoading = loading,
            progress = progress,
            isFromCache = fromCache,
            fetchedAt = snapshot?.fetchedAt,
            partialMessage = snapshot?.partialMessage(),
            failure = failure,
        )
    } else {
        null
    }

@Composable
private fun PullDashboardStatusArea(
    status: PullDashboardStatusView,
    onRetry: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            status.isLoading -> {
                PullDashboardProgress(status.progress)
            }

            status.isOffline && status.fetchedAt != null -> {
                OfflineCacheBadge(status.fetchedAt.toEpochMilli())
            }

            status.isFromCache && status.fetchedAt != null -> {
                Text(
                    "Não foi possível atualizar. Mostrando a última leitura salva.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.politeLiveRegion(),
                )
            }

            status.isOffline -> {
                Text(
                    "Sem conexão e nenhum painel salvo neste aparelho.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.politeLiveRegion(),
                )
            }
        }
        status.partialMessage?.let { message ->
            Text(
                message,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                modifier = Modifier.politeLiveRegion(),
            )
        }
        status.failure?.let { failure ->
            GitHubErrorBanner(
                message = failure.error.userMessage,
                retryAtEpochMillis = failure.retryAtEpochMillis,
                retryEnabled = !status.isLoading && !status.isOffline,
                onRetry = onRetry,
                retryButtonTag = "pull_dashboard_retry",
            )
        }
    }
}

@Composable
private fun PullDashboardProgress(progress: Pair<Int, Int>?) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.politeLiveRegion(),
    ) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(
            progress?.let { (loaded, total) -> "Carregando $loaded de $total pull requests…" }
                ?: "Carregando pull requests…",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
