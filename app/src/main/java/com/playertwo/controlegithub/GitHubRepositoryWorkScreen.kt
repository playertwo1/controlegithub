package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class RepositoryWorkTab(
    val label: String,
    val tag: String,
) {
    ISSUES("Issues", "repo_work_tab_issues"),
    PULL_REQUESTS("Pull requests", "repo_work_tab_pulls"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GitHubRepositoryWorkScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession,
    repository: GitHubRepository,
    cacheStore: GitHubCacheStore? = null,
    isOffline: Boolean = session.isOffline,
    onBack: () -> Unit,
    onCreateIssue: (() -> Unit)? = null,
    onIssueCreated: (GitHubIssue) -> Unit = {},
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    isActive: Boolean = true,
    externalRefreshVersion: Int = 0,
) {
    var selectedTab by rememberSaveable(repository.id, session.accessToken) {
        mutableStateOf(RepositoryWorkTab.PULL_REQUESTS)
    }
    var selectedState by rememberSaveable(repository.id, session.accessToken) {
        mutableStateOf(GitHubIssueState.OPEN)
    }
    var workFilter by rememberSaveable(repository.id, session.accessToken, stateSaver = WorkListFilterSaver) {
        mutableStateOf(WorkListFilter())
    }
    val (searchSubmitVersion, triggerSearchSubmit) = rememberSearchSubmitTrigger()
    val effectiveFilter = rememberDebouncedWorkFilter(workFilter, searchSubmitVersion)
    val pagerFilter = if (isOffline) WorkListFilter() else effectiveFilter
    var refreshVersion by rememberSaveable(repository.id, session.accessToken) {
        mutableIntStateOf(0)
    }

    val issuesPager =
        remember(
            client,
            session.accessToken,
            repository.fullName,
            selectedState,
            pagerFilter,
            refreshVersion,
            externalRefreshVersion,
            cacheStore,
        ) {
            GitHubRepositoryIssuePager(
                client = client,
                accessToken = session.accessToken,
                repository = repository.fullName,
                state = selectedState,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
                workFilter = pagerFilter,
            )
        }

    val pullState = selectedState.toPullRequestState()
    val pullsPager =
        remember(
            client,
            session.accessToken,
            repository.fullName,
            pullState,
            pagerFilter,
            refreshVersion,
            externalRefreshVersion,
            cacheStore,
        ) {
            GitHubRepositoryPullRequestPager(
                client = client,
                accessToken = session.accessToken,
                repository = repository.fullName,
                state = pullState,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
                workFilter = pagerFilter,
            )
        }

    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val issuesState =
        rememberPagedListState(
            pager = issuesPager,
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubRepositoryIssuePager::cancel,
            config =
                PagedListConfig(
                    preserveItemsOnError = true,
                    hooks = PagedListHooks(onUnauthorized = { onSessionExpired(session) }),
                ),
        )
    val issues = issuesState.items
    val issuesHasNext = issuesState.hasNext
    val issuesLoaded = issuesState.loaded
    val issuesLoading = issuesState.loading
    val issuesOfflineCache = issuesState.isOfflineCache
    val issuesCachedAtMillis = issuesState.cachedAtMillis
    val issuesError = issuesState.errorMessage
    val issuesRetryAt = issuesState.retryAt

    val pullsState =
        rememberPagedListState(
            pager = pullsPager,
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubRepositoryPullRequestPager::cancel,
            config =
                PagedListConfig(
                    preserveItemsOnError = true,
                    hooks = PagedListHooks(onUnauthorized = { onSessionExpired(session) }),
                ),
        )
    val pullRequests = pullsState.items
    val pullsHasNext = pullsState.hasNext
    val pullsLoaded = pullsState.loaded
    val pullsLoading = pullsState.loading
    val pullsOfflineCache = pullsState.isOfflineCache
    val pullsCachedAtMillis = pullsState.cachedAtMillis
    val pullsError = pullsState.errorMessage
    val pullsRetryAt = pullsState.retryAt

    val visibleIssues =
        remember(issues, effectiveFilter, isOffline) {
            if (isOffline) filterIssuesLocally(issues, effectiveFilter) else issues
        }
    val visiblePullRequests =
        remember(pullRequests, effectiveFilter, isOffline) {
            if (isOffline) filterPullRequestsLocally(pullRequests, effectiveFilter) else pullRequests
        }
    var knownLabels by remember(repository.id, session.accessToken) { mutableStateOf(emptyList<String>()) }
    var knownAuthors by remember(repository.id, session.accessToken) {
        mutableStateOf(listOf(session.user.login))
    }
    LaunchedEffect(issues, pullRequests, session.user.login) {
        knownLabels =
            mergeDistinctSortedLabels(
                knownLabels,
                issues.flatMap(GitHubIssue::labels) + pullRequests.flatMap(GitHubPullRequest::labels),
            )
        knownAuthors =
            mergeDistinctSortedAuthors(
                knownAuthors,
                issues.mapNotNull(GitHubIssue::author) +
                    pullRequests.mapNotNull(GitHubPullRequest::author) +
                    listOf(session.user.login),
            )
    }

    val appNavigator = LocalAppNavigator.current
    var selectedIssue by rememberSaveable(repository.id, session.accessToken, stateSaver = GitHubIssueSaver) {
        mutableStateOf<GitHubIssue?>(null)
    }
    var selectedPullRequest by rememberSaveable(repository.id, session.accessToken, stateSaver = GitHubPullRequestSaver) {
        mutableStateOf<GitHubPullRequest?>(null)
    }
    var createIssueOpen by rememberSaveable(repository.id, session.accessToken) {
        mutableStateOf(false)
    }
    var createdIssueBanner by rememberSaveable(repository.id, session.accessToken, stateSaver = GitHubIssueSaver) {
        mutableStateOf<GitHubIssue?>(null)
    }

    LaunchedEffect(selectedTab, issuesPager, pullsPager) {
        when (selectedTab) {
            RepositoryWorkTab.ISSUES -> if (!issuesLoaded) issuesState.loadNext()
            RepositoryWorkTab.PULL_REQUESTS -> if (!pullsLoaded) pullsState.loadNext()
        }
    }

    if (createIssueOpen) {
        GitHubCreateIssueScreen(
            modifier = modifier,
            client = client,
            accessToken = session.accessToken,
            repositoryFullName = repository.fullName,
            accountLogin = session.user.login,
            isOffline = isOffline,
            onIssueCreated = { created ->
                createIssueOpen = false
                createdIssueBanner = created
                refreshVersion++
                onIssueCreated(created)
            },
            onCancel = { createIssueOpen = false },
            onSessionExpired = { onSessionExpired(session) },
            isActive = isActive,
        )
        return
    }
    val currentIssue = if (appNavigator == null) selectedIssue else null
    val currentPullRequest = if (appNavigator == null) selectedPullRequest else null
    if (currentIssue != null || currentPullRequest != null) {
        if (currentIssue != null) {
            GitHubIssueDetailScreen(
                modifier = modifier,
                client = client,
                session = session,
                issue = currentIssue,
                onBack = { selectedIssue = null },
                onSessionExpired = onSessionExpired,
                onAppearance = onAppearance,
                isOffline = isOffline || issuesOfflineCache,
                isActive = isActive,
                cacheStore = cacheStore,
            )
        } else if (currentPullRequest != null) {
            GitHubPullRequestDetailScreen(
                modifier = modifier,
                client = client,
                session = session,
                pullRequest = currentPullRequest,
                onBack = { selectedPullRequest = null },
                onSessionExpired = onSessionExpired,
                onAppearance = onAppearance,
                isOffline = isOffline || pullsOfflineCache,
                isActive = isActive,
                cacheStore = cacheStore,
            )
        }
        return
    }

    BackHandler(enabled = isActive, onBack = onBack)

    val activeLoading =
        when (selectedTab) {
            RepositoryWorkTab.ISSUES -> issuesLoading
            RepositoryWorkTab.PULL_REQUESTS -> pullsLoading
        }
    val activeOfflineCache =
        when (selectedTab) {
            RepositoryWorkTab.ISSUES -> issuesOfflineCache
            RepositoryWorkTab.PULL_REQUESTS -> pullsOfflineCache
        }
    val activeCachedAtMillis =
        when (selectedTab) {
            RepositoryWorkTab.ISSUES -> issuesCachedAtMillis
            RepositoryWorkTab.PULL_REQUESTS -> pullsCachedAtMillis
        }
    val activeError =
        when (selectedTab) {
            RepositoryWorkTab.ISSUES -> issuesError
            RepositoryWorkTab.PULL_REQUESTS -> pullsError
        }
    val activeRetryAt =
        when (selectedTab) {
            RepositoryWorkTab.ISSUES -> issuesRetryAt
            RepositoryWorkTab.PULL_REQUESTS -> pullsRetryAt
        }

    val offlineNotice = rememberOfflineNotice(activeOfflineCache, activeCachedAtMillis)
    val errorNotice = rememberNotice(retryNotice(activeError, activeRetryAt))

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "repo-work-top-bar") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Voltar ao repositório",
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        if (onCreateIssue != null) {
                            onCreateIssue()
                        } else {
                            createIssueOpen = true
                        }
                    },
                    modifier = Modifier.testTag("repo_work_new_issue_button"),
                ) {
                    Text("Nova issue")
                }
                IconButton(onClick = onAppearance) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = "Configurações de aparência",
                    )
                }
                IconButton(onClick = { refreshVersion++ }, enabled = !activeLoading) {
                    Icon(
                        Icons.Outlined.Refresh,
                        contentDescription = "Atualizar demandas do repositório",
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                repository.fullName,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.accessibleHeading(),
            )
            Text(
                "Issues e Pull Requests do repositório",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        item(key = "repo-work-tabs") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RepositoryWorkTab.entries.forEach { tab ->
                    FilterChip(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag(tab.tag),
                    )
                }
            }
        }

        item(key = "repo-work-state-filter") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AccessibleSectionHeading("Estado", fontSize = 16.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GitHubIssueState.entries.forEach { choice ->
                        FilterChip(
                            selected = selectedState == choice,
                            onClick = { selectedState = choice },
                            label = { Text(choice.label) },
                            modifier = Modifier.testTag(choice.workStateTestTag()),
                        )
                    }
                }
            }
        }

        item(key = "repo-work-search-filter") {
            WorkListSearchFilterBar(
                filter = workFilter,
                onFilterChange = { workFilter = it },
                onSubmitSearch = triggerSearchSubmit,
                searchLabel =
                    when (selectedTab) {
                        RepositoryWorkTab.ISSUES -> "Buscar issues"
                        RepositoryWorkTab.PULL_REQUESTS -> "Buscar pull requests"
                    },
                searchPlaceholder = "Título, número ou termo",
                availableLabels = knownLabels,
                availableAuthors = knownAuthors,
                tagPrefix = "repo_work",
            )
        }

        val createdIssue = createdIssueBanner
        if (createdIssue != null) {
            item(key = "repo-work-created-issue") {
                AccessibleStatusBanner(
                    text = "Issue #${createdIssue.number} criada",
                    modifier = Modifier.testTag("repo_work_created_issue_banner"),
                    actions = {
                        TextButton(
                            onClick = {
                                createdIssueBanner = null
                                if (appNavigator != null) {
                                    appNavigator.push(
                                        AppRoute.IssueDetail(
                                            issue = createdIssue,
                                            isOffline = isOffline || issuesOfflineCache,
                                        ),
                                    )
                                } else {
                                    selectedIssue = createdIssue
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier =
                                Modifier
                                    .minTouchTargetHeight()
                                    .testTag("repo_work_created_issue_open_button"),
                        ) {
                            Text("Abrir issue")
                        }
                    },
                )
            }
        }

        if (offlineNotice.isPresent) {
            item(key = "repo-work-offline-cache") {
                NoticeSlot(offlineNotice) { OfflineCacheBadge(it.cachedAtMillis) }
            }
        }

        if (errorNotice.isPresent) {
            item(key = "repo-work-error") {
                NoticeSlot(errorNotice) { failure ->
                    GitHubErrorBanner(
                        message = failure.message,
                        retryAtEpochMillis = failure.retryAtEpochMillis,
                        retryEnabled = !activeLoading,
                        onRetry = {
                            scope.launch {
                                when (selectedTab) {
                                    RepositoryWorkTab.ISSUES -> issuesState.loadNext()
                                    RepositoryWorkTab.PULL_REQUESTS -> pullsState.loadNext()
                                }
                            }
                        },
                    )
                }
            }
        }

        when (selectedTab) {
            RepositoryWorkTab.ISSUES -> {
                if (issuesLoading && visibleIssues.isEmpty()) {
                    item(key = "repo-issues-loading") {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                "Carregando issues do repositório…",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (issuesLoaded && visibleIssues.isEmpty() && issuesError == null) {
                    item(key = "repo-issues-empty") {
                        Box(itemMotion(canSlide = !offlineNotice.isMoving && !errorNotice.isMoving)) {
                            WorkListEmptyState(
                                hasActiveFilters = workFilter.hasActiveFilters,
                                defaultMessage =
                                    "Nenhuma issue encontrada neste repositório para o filtro selecionado.",
                                filteredMessage =
                                    "Nenhuma issue deste repositório corresponde à busca ou aos filtros ativos.",
                                onClearFilters = { workFilter = workFilter.cleared() },
                                tagPrefix = "repo_work_issues",
                            )
                        }
                    }
                }
                items(visibleIssues, key = GitHubIssue::identity) { issue ->
                    RepositoryIssueCard(
                        issue = issue,
                        modifier = itemMotion(canSlide = !offlineNotice.isMoving && !errorNotice.isMoving),
                        onClick = {
                            if (appNavigator != null) {
                                appNavigator.push(
                                    AppRoute.IssueDetail(
                                        issue = issue,
                                        isOffline = isOffline || issuesOfflineCache,
                                    ),
                                )
                            } else {
                                selectedIssue = issue
                            }
                        },
                    )
                }
                if (issuesHasNext && issuesError == null) {
                    item(key = "repo-issues-more") {
                        TextButton(
                            onClick = { scope.launch { issuesState.loadNext() } },
                            enabled = !issuesLoading,
                            modifier =
                                itemMotion(canSlide = !offlineNotice.isMoving && !errorNotice.isMoving).fillMaxWidth(),
                        ) {
                            if (issuesLoading) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Carregar mais")
                            }
                        }
                    }
                }
            }

            RepositoryWorkTab.PULL_REQUESTS -> {
                if (pullsLoading && visiblePullRequests.isEmpty()) {
                    item(key = "repo-pulls-loading") {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                            )
                            Text(
                                "Carregando pull requests do repositório…",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (pullsLoaded && visiblePullRequests.isEmpty() && pullsError == null) {
                    item(key = "repo-pulls-empty") {
                        WorkListEmptyState(
                            hasActiveFilters = workFilter.hasActiveFilters,
                            defaultMessage =
                                "Nenhum pull request encontrado neste repositório para o filtro selecionado.",
                            filteredMessage =
                                "Nenhum pull request deste repositório corresponde à busca ou aos filtros ativos.",
                            onClearFilters = { workFilter = workFilter.cleared() },
                            tagPrefix = "repo_work_pulls",
                        )
                    }
                }
                items(visiblePullRequests, key = GitHubPullRequest::identity) { pullRequest ->
                    RepositoryPullRequestCard(
                        pullRequest = pullRequest,
                        onClick = {
                            if (appNavigator != null) {
                                appNavigator.push(
                                    AppRoute.PullRequestDetail(
                                        pullRequest = pullRequest,
                                        isOffline = isOffline || pullsOfflineCache,
                                    ),
                                )
                            } else {
                                selectedPullRequest = pullRequest
                            }
                        },
                    )
                }
                if (pullsHasNext && pullsError == null) {
                    item(key = "repo-pulls-more") {
                        TextButton(
                            onClick = { scope.launch { pullsState.loadNext() } },
                            enabled = !pullsLoading,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (pullsLoading) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Carregar mais")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepositoryIssueCard(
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
        Text(
            "${issue.repository} · #${issue.number}",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 13.sp,
        )
        Text(
            "${if (issue.state == GitHubIssueState.OPEN) "Aberta" else "Fechada"} · ${issue.author?.let { "por @$it" } ?: "autor indisponível"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        if (issue.assignees.isNotEmpty()) {
            Text(
                "Responsáveis: ${issue.assignees.joinToString { "@$it" }}",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
        if (issue.labels.isNotEmpty()) {
            Text(
                issue.labels.joinToString(" · "),
                color = MaterialTheme.colorScheme.secondary,
                fontSize = 12.sp,
            )
        }
        issue.updatedAt?.let {
            val date =
                DateTimeFormatter
                    .ofPattern("dd/MM/yyyy")
                    .withZone(ZoneId.systemDefault())
                    .format(it)
            Text(
                "Atualizada em $date",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun RepositoryPullRequestCard(
    pullRequest: GitHubPullRequest,
    onClick: () -> Unit,
) {
    AccessibleClickableCard(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(pullRequest.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Text(
            "${pullRequest.repository} · #${pullRequest.number}",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 13.sp,
        )
        Text(
            "${pullRequest.state.label} · ${pullRequest.author?.let { "por @$it" } ?: "autor indisponível"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        formatPullRequestAge(pullRequest.createdAt)?.let { age ->
            Text(
                "Criado $age",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.testTag("repo_pull_age"),
            )
        }
        if (pullRequest.labels.isNotEmpty()) {
            Text(
                pullRequest.labels.joinToString(" · "),
                color = MaterialTheme.colorScheme.secondary,
                fontSize = 12.sp,
            )
        }
    }
}

private fun GitHubIssueState.toPullRequestState(): GitHubRepositoryPullRequestState =
    when (this) {
        GitHubIssueState.OPEN -> GitHubRepositoryPullRequestState.OPEN
        GitHubIssueState.CLOSED -> GitHubRepositoryPullRequestState.CLOSED
        GitHubIssueState.ALL -> GitHubRepositoryPullRequestState.ALL
    }

private fun GitHubIssueState.workStateTestTag(): String =
    when (this) {
        GitHubIssueState.OPEN -> "repo_work_state_open"
        GitHubIssueState.CLOSED -> "repo_work_state_closed"
        GitHubIssueState.ALL -> "repo_work_state_all"
    }
