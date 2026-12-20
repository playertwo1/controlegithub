package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun GitHubPullRequestsScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession?,
    sessionRestoring: Boolean,
    sessionStorageError: Boolean,
    onConnected: suspend (GitHubSession) -> Boolean,
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    onShowIssues: () -> Unit,
    onShowKanban: () -> Unit = {},
    cacheStore: GitHubCacheStore? = null,
) {
    var selectedFilter by rememberSaveable(session?.user?.login) { mutableStateOf(GitHubPullRequestFilter.OPEN) }
    var workFilter by rememberSaveable(session?.user?.login, stateSaver = WorkListFilterSaver) {
        mutableStateOf(WorkListFilter())
    }
    val (searchSubmitVersion, triggerSearchSubmit) = rememberSearchSubmitTrigger()
    val effectiveFilter = rememberDebouncedWorkFilter(workFilter, searchSubmitVersion)
    val pagerFilter = if (session?.isOffline == true) WorkListFilter() else effectiveFilter
    var refreshVersion by rememberSaveable(session?.user?.login) { mutableIntStateOf(0) }
    val pager =
        remember(client, session?.accessToken, selectedFilter, pagerFilter, refreshVersion, cacheStore) {
            session?.let {
                GitHubPullRequestPager(
                    client = client,
                    accessToken = it.accessToken,
                    filter = selectedFilter,
                    cacheStore = cacheStore,
                    accountLogin = it.user.login,
                    workFilter = pagerFilter,
                )
            }
        }
    val scope = rememberCoroutineScope()
    val pullRequestsState =
        rememberPagedListState(
            pager = pager,
            stateKey = Triple(client, session?.user?.login, selectedFilter),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestPager::cancel,
            config =
                PagedListConfig(
                    preserveItemsOnError = true,
                    preserveItemsAcrossPagerReset = true,
                    hooks = PagedListHooks(onUnauthorized = { session?.let(onSessionExpired) }),
                ),
        )
    val pullRequests = pullRequestsState.items
    val visiblePullRequests =
        remember(pullRequests, effectiveFilter, session?.isOffline) {
            if (session?.isOffline == true) filterPullRequestsLocally(pullRequests, effectiveFilter) else pullRequests
        }
    var knownLabels by remember(session?.user?.login) { mutableStateOf(emptyList<String>()) }
    var knownAuthors by remember(session?.user?.login) {
        mutableStateOf(listOfNotNull(session?.user?.login))
    }
    LaunchedEffect(pullRequests, session?.user?.login) {
        knownLabels = mergeDistinctSortedLabels(knownLabels, pullRequests.flatMap(GitHubPullRequest::labels))
        knownAuthors =
            mergeDistinctSortedAuthors(
                knownAuthors,
                pullRequests.mapNotNull(GitHubPullRequest::author) + listOfNotNull(session?.user?.login),
            )
    }
    val hasNext = pullRequestsState.hasNext
    val loaded = pullRequestsState.loaded
    val loading = pullRequestsState.loading
    val isOfflineCache = pullRequestsState.isOfflineCache
    val cachedAtMillis = pullRequestsState.cachedAtMillis
    val errorMessage = pullRequestsState.errorMessage
    val retryAt = pullRequestsState.retryAt
    val incomplete = pullRequestsState.incomplete
    var selectedPullRequest by rememberSaveable(stateSaver = GitHubPullRequestSaver) {
        mutableStateOf<GitHubPullRequest?>(null)
    }
    var selectedPullRequestAccountLogin by rememberSaveable { mutableStateOf(session?.user?.login) }
    LaunchedEffect(session?.user?.login, sessionRestoring) {
        if (!sessionRestoring) {
            val currentLogin = session?.user?.login
            if (selectedPullRequestAccountLogin != currentLogin) {
                selectedPullRequest = null
                selectedPullRequestAccountLogin = currentLogin
            }
        }
    }
    val listState = rememberLazyListState()

    LaunchedEffect(pager, sessionRestoring) {
        if (pager != null && !sessionRestoring) pullRequestsState.loadNext()
    }

    val appNavigator = LocalAppNavigator.current
    val selected =
        if (appNavigator == null) {
            selectedPullRequest.takeIf { selectedPullRequestAccountLogin == session?.user?.login }
        } else {
            null
        }
    if (selected != null && session != null) {
        GitHubPullRequestDetailScreen(
            modifier = modifier,
            client = client,
            session = session,
            pullRequest = selected,
            onBack = { selectedPullRequest = null },
            onSessionExpired = onSessionExpired,
            onAppearance = onAppearance,
            isOffline = isOfflineCache || session.isOffline,
            cacheStore = cacheStore,
        )
        return
    }

    LazyColumn(
        modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "pull-requests-header") {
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
                FilterChip(selected = false, onClick = onShowIssues, label = { Text("Issues") })
                FilterChip(selected = true, onClick = {}, label = { Text("Pull requests") })
                if (session != null) {
                    FilterChip(
                        selected = false,
                        onClick = onShowKanban,
                        label = { Text("Quadro") },
                        modifier = Modifier.testTag("filter_chip_kanban"),
                    )
                }
            }
        }
        when {
            sessionRestoring -> {
                item(key = "pull-requests-restoring") {
                    LoadingPullRequests("Restaurando sessão segura…")
                }
            }

            session == null -> {
                item(key = "pull-requests-sign-in") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Conecte sua conta GitHub para consultar pull requests que envolvem você.",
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
                item(key = "pull-requests-account") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Pull requests do GitHub", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                            Text("@${session.user.login} · Envolvem você", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                        }
                        IconButton(onClick = { refreshVersion++ }, enabled = !loading) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar pull requests")
                        }
                    }
                }
                item(key = "pull-requests-offline-cache") {
                    if (isOfflineCache) {
                        OfflineCacheBadge(cachedAtMillis)
                    }
                }
                item(key = "pull-requests-state-filter") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Estado", fontWeight = FontWeight.SemiBold)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GitHubPullRequestFilter.entries.forEach { choice ->
                                FilterChip(
                                    selected = selectedFilter == choice,
                                    onClick = { selectedFilter = choice },
                                    label = { Text(choice.label) },
                                )
                            }
                        }
                    }
                }
                item(key = "pull-requests-search-filter") {
                    WorkListSearchFilterBar(
                        filter = workFilter,
                        onFilterChange = { workFilter = it },
                        onSubmitSearch = triggerSearchSubmit,
                        searchLabel = "Buscar pull requests",
                        searchPlaceholder = "Título, número ou termo",
                        availableLabels = knownLabels,
                        availableAuthors = knownAuthors,
                        tagPrefix = "pulls",
                    )
                }
                if (incomplete) {
                    item(key = "pull-requests-incomplete") {
                        Text(
                            "A busca do GitHub retornou resultados parciais ou atingiu o limite de 1.000 itens.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item(key = "pull-requests-loading") {
                    if (loading && visiblePullRequests.isEmpty()) LoadingPullRequests("Carregando pull requests…")
                }
                item(key = "pull-requests-error") {
                    errorMessage?.let { message ->
                        GitHubErrorBanner(
                            message = message,
                            retryAtEpochMillis = retryAt,
                            retryEnabled = !loading,
                            onRetry = { scope.launch { pullRequestsState.loadNext() } },
                        )
                    }
                }
                item(key = "pull-requests-empty") {
                    if (loaded && visiblePullRequests.isEmpty() && errorMessage == null) {
                        WorkListEmptyState(
                            hasActiveFilters = workFilter.hasActiveFilters,
                            defaultMessage = "Nenhum pull request encontrado com este filtro.",
                            filteredMessage = "Nenhum pull request corresponde à busca ou aos filtros ativos.",
                            onClearFilters = { workFilter = workFilter.cleared() },
                            tagPrefix = "pulls",
                        )
                    }
                }
                items(visiblePullRequests, key = GitHubPullRequest::identity) { pullRequest ->
                    PullRequestCard(pullRequest) {
                        if (appNavigator != null) {
                            appNavigator.push(
                                AppRoute.PullRequestDetail(
                                    pullRequest = pullRequest,
                                    isOffline = isOfflineCache || session.isOffline,
                                ),
                            )
                        } else {
                            selectedPullRequest = pullRequest
                        }
                    }
                }
                item(key = "pull-requests-more") {
                    if (hasNext && errorMessage == null) {
                        TextButton(onClick = { scope.launch { pullRequestsState.loadNext() } }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
                            if (loading) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Text("Carregar mais pull requests")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PullRequestCard(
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
        Text("${pullRequest.repository} · #${pullRequest.number}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        Text(
            "${pullRequest.state.label} · ${pullRequest.author?.let { "por @$it" } ?: "autor indisponível"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        if (pullRequest.labels.isNotEmpty()) {
            Text(pullRequest.labels.joinToString(" · "), color = MaterialTheme.colorScheme.secondary, fontSize = 12.sp)
        }
    }
}

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun GitHubPullRequestDetailScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession,
    pullRequest: GitHubPullRequest,
    onBack: () -> Unit,
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    isOffline: Boolean = session.isOffline,
    isActive: Boolean = true,
    cacheStore: GitHubCacheStore? = null,
) {
    val onReconnect = LocalOfflineReconnect.current
    var refreshVersion by remember(pullRequest.identity, session.accessToken) { mutableIntStateOf(0) }
    val loader =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, cacheStore, session.user.login) {
            GitHubPullRequestLoader(
                client = client,
                accessToken = session.accessToken,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
            )
        }
    val commentsPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, cacheStore, session.user.login) {
            GitHubPullRequestCommentPager(
                client = client,
                accessToken = session.accessToken,
                pullRequest = pullRequest,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
            )
        }
    val reviewsPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, cacheStore, session.user.login) {
            GitHubPullRequestReviewPager(
                client = client,
                accessToken = session.accessToken,
                pullRequest = pullRequest,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
            )
        }
    val reviewCommentsPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, cacheStore, session.user.login) {
            GitHubPullRequestReviewCommentPager(
                client = client,
                accessToken = session.accessToken,
                pullRequest = pullRequest,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
            )
        }
    var detail by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<GitHubPullRequestDetailResult?>(null) }
    val detailOffline = (detail as? GitHubPullRequestDetailResult.Loaded)?.isOfflineCache == true
    val effectiveOffline = isOffline || session.isOffline || detailOffline
    var loadingDetail by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var sessionExpiryReported by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }

    fun reportSessionExpiredOnce() {
        if (!sessionExpiryReported) {
            sessionExpiryReported = true
            onSessionExpired(session)
        }
    }

    val commentsState =
        rememberPagedListState(
            pager = commentsPager,
            stateKey = Triple(pullRequest.identity, session.accessToken, refreshVersion),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestCommentPager::cancel,
            config = PagedListConfig(hooks = PagedListHooks(onUnauthorized = ::reportSessionExpiredOnce)),
        )
    val comments = commentsState.items
    val commentsLoaded = commentsState.loaded
    val hasMoreComments = commentsState.hasNext
    val loadingComments = commentsState.loading
    val commentsError = commentsState.errorMessage
    val commentsRetryAt = commentsState.retryAt
    var newCommentText by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var commentSubmitting by remember { mutableStateOf(false) }
    var commentError by remember { mutableStateOf<String?>(null) }
    var commentFieldError by remember { mutableStateOf<String?>(null) }
    val drafts = LocalMarkdownDraftStore.current
    val commentDraftKey = markdownDraftKey(session.user.login, pullRequest.repository, "pr-${pullRequest.number}-comment")
    val reviewDraftKey = markdownDraftKey(session.user.login, pullRequest.repository, "pr-${pullRequest.number}-review")
    val editDraftKey = markdownDraftKey(session.user.login, pullRequest.repository, "pr-${pullRequest.number}-edit")
    val reviewCommentsState =
        rememberPagedListState(
            pager = reviewCommentsPager,
            stateKey = Triple(pullRequest.identity, session.accessToken, refreshVersion),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestReviewCommentPager::cancel,
            config = PagedListConfig(hooks = PagedListHooks(onUnauthorized = ::reportSessionExpiredOnce)),
        )
    val reviewComments = reviewCommentsState.items
    val hasMoreReviewComments = reviewCommentsState.hasNext
    val loadingReviewComments = reviewCommentsState.loading
    val reviewCommentsError = reviewCommentsState.errorMessage
    val reviewCommentsRetryAt = reviewCommentsState.retryAt
    val fileThreadsByPath = remember(reviewComments) { groupPullRequestReviewCommentThreads(reviewComments) }
    var inlineComposerTarget by remember(pullRequest.identity, session.accessToken, refreshVersion) {
        mutableStateOf<InlineReviewCommentTarget?>(null)
    }
    var inlineBodyText by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf("") }
    var inlineSubmitting by remember { mutableStateOf(false) }
    var inlineFieldError by remember { mutableStateOf<String?>(null) }
    var inlineSubmitError by remember { mutableStateOf<String?>(null) }
    var inlineOfflineNotice by remember(pullRequest.identity, session.accessToken, refreshVersion) {
        mutableStateOf<String?>(null)
    }
    val mentionParticipants =
        buildList {
            pullRequest.author?.let(::add)
            addAll(comments.mapNotNull(GitHubPullRequestComment::author))
            addAll(reviewComments.mapNotNull(GitHubPullRequestReviewComment::author))
        }
    val mentions =
        rememberMentionLogins(
            client = client,
            accessToken = session.accessToken,
            accountLogin = session.user.login,
            repository = pullRequest.repository,
            participants = mentionParticipants,
            enabled = !effectiveOffline,
            onUnauthorized = { onSessionExpired(session) },
        )
    val reviewsState =
        rememberPagedListState(
            pager = reviewsPager,
            stateKey = Triple(pullRequest.identity, session.accessToken, refreshVersion),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestReviewPager::cancel,
            config = PagedListConfig(hooks = PagedListHooks(onUnauthorized = ::reportSessionExpiredOnce)),
        )
    val reviews = reviewsState.items
    val reviewsLoaded = reviewsState.loaded
    val hasMoreReviews = reviewsState.hasNext
    val loadingReviews = reviewsState.loading
    val reviewsError = reviewsState.errorMessage
    val reviewsRetryAt = reviewsState.retryAt
    val initialIsAuthor = session.user.login.equals(pullRequest.author, ignoreCase = true)
    var reviewEvent by rememberSaveable(pullRequest.identity, session.user.login, refreshVersion) {
        mutableStateOf(if (initialIsAuthor) PullRequestReviewEvent.COMMENT else PullRequestReviewEvent.APPROVE)
    }
    var reviewBodyText by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var reviewSubmitting by remember { mutableStateOf(false) }
    var reviewError by remember { mutableStateOf<String?>(null) }
    var reviewFieldError by remember { mutableStateOf<String?>(null) }
    var mergeSubmitting by remember { mutableStateOf(false) }
    var stateChanging by remember { mutableStateOf(false) }
    var showMergeDialog by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf(false) }
    var selectedMergeMethod by rememberSaveable(pullRequest.identity, session.accessToken) {
        mutableStateOf(PullRequestMergeMethod.MERGE)
    }
    var mergeCommitTitle by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var mergeCommitMessage by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var pendingStateChange by rememberSaveable(pullRequest.identity, session.accessToken) {
        mutableStateOf<GitHubPullRequestState?>(null)
    }
    var prActionError by remember(pullRequest.identity, session.accessToken, refreshVersion) {
        mutableStateOf<String?>(null)
    }
    var editingPr by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf(false) }
    var editTitle by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var editBody by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var editSubmitting by remember { mutableStateOf(false) }
    var editTitleError by remember { mutableStateOf<String?>(null) }
    var editError by remember { mutableStateOf<String?>(null) }
    var showDiscardEditDialog by remember { mutableStateOf(false) }
    var draftToggling by remember { mutableStateOf(false) }
    var pendingDraftMarkReady by rememberSaveable(pullRequest.identity, session.accessToken) {
        mutableStateOf<Boolean?>(null)
    }
    var showReviewersPicker by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf(false) }
    var reviewersSubmitting by remember { mutableStateOf(false) }
    var reviewersError by remember { mutableStateOf<String?>(null) }
    var collaborators by remember(pullRequest.repository, session.accessToken) {
        mutableStateOf<List<String>>(emptyList())
    }
    var loadingCollaborators by remember(pullRequest.repository, session.accessToken) { mutableStateOf(false) }
    var collaboratorsUnavailable by remember(pullRequest.repository, session.accessToken) { mutableStateOf(false) }
    val prMutationInFlight =
        commentSubmitting ||
            reviewSubmitting ||
            mergeSubmitting ||
            stateChanging ||
            inlineSubmitting ||
            editSubmitting ||
            draftToggling ||
            reviewersSubmitting
    val commentReactionCache =
        remember(pullRequest.identity, session.accessToken, refreshVersion) { CommentReactionCache() }
    var userReactionsByComment by remember(pullRequest.identity, session.accessToken, refreshVersion) {
        mutableStateOf<Map<Long, Set<ReactionType>>>(emptyMap())
    }
    val scope = rememberCoroutineScope()

    fun exitEditMode() {
        editingPr = false
        showDiscardEditDialog = false
        editTitleError = null
        editError = null
        scope.launch { deleteMarkdownDraft(drafts, editDraftKey) }
    }

    fun requestExitEditMode() {
        val currentLoaded = (detail as? GitHubPullRequestDetailResult.Loaded)?.detail
        val modified =
            currentLoaded != null &&
                (editTitle != currentLoaded.title || editBody != currentLoaded.body.orEmpty())
        if (modified) {
            showDiscardEditDialog = true
        } else {
            exitEditMode()
        }
    }
    val filesPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion) {
            GitHubPullRequestFilesPager(client, session.accessToken, pullRequest)
        }
    val headSha = (detail as? GitHubPullRequestDetailResult.Loaded)?.detail?.headSha?.takeIf(String::isNotBlank)
    val checkPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, headSha) {
            headSha?.let { GitHubPullRequestCheckPager(client, session.accessToken, pullRequest, it) }
        }
    val statusPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, headSha) {
            headSha?.let { GitHubCommitStatusPager(client, session.accessToken, pullRequest, it) }
        }
    val filesState =
        rememberPagedListState(
            pager = filesPager,
            stateKey = Triple(pullRequest.identity, session.accessToken, refreshVersion),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestFilesPager::cancel,
            config = PagedListConfig(hooks = PagedListHooks(onUnauthorized = ::reportSessionExpiredOnce)),
        )
    val files = filesState.items
    val filesLoaded = filesState.loaded
    val hasMoreFiles = filesState.hasNext
    val filesLimited = filesState.limited
    val loadingFiles = filesState.loading
    val filesError = filesState.errorMessage
    val filesRetryAt = filesState.retryAt
    var expandedFiles by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(emptySet<String>()) }
    val checksState =
        rememberPagedListState(
            pager = checkPager,
            stateKey = Triple(pullRequest.identity, session.accessToken, refreshVersion),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPullRequestCheckPager::cancel,
            config = PagedListConfig(hooks = PagedListHooks(onUnauthorized = ::reportSessionExpiredOnce)),
        )
    val checks = checksState.items
    val checksLoaded = checksState.loaded
    val hasMoreChecks = checksState.hasNext
    val checksLimited = checksState.limited
    val loadingChecks = checksState.loading
    val checksError = checksState.errorMessage
    val checksRetryAt = checksState.retryAt
    var combinedStatus by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }
    val statusesState =
        rememberPagedListState(
            pager = statusPager,
            stateKey = Triple(pullRequest.identity, session.accessToken, refreshVersion),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubCommitStatusPager::cancel,
            config =
                PagedListConfig(
                    hooks =
                        PagedListHooks(
                            onUnauthorized = ::reportSessionExpiredOnce,
                            onLoaded = { combinedStatus = it.summaryState },
                        ),
                ),
        )
    val statuses = statusesState.items
    val statusLoaded = statusesState.loaded
    val hasMoreStatuses = statusesState.hasNext
    val statusesLimited = statusesState.limited
    val loadingStatuses = statusesState.loading
    val statusesError = statusesState.errorMessage
    val statusesRetryAt = statusesState.retryAt

    BackHandler(enabled = isActive, onBack = {
        if (prMutationInFlight) return@BackHandler
        if (editingPr) {
            requestExitEditMode()
            return@BackHandler
        }
        onBack()
    })
    LaunchedEffect(showReviewersPicker, pullRequest.repository, session.accessToken, effectiveOffline) {
        if (!showReviewersPicker || effectiveOffline) return@LaunchedEffect
        loadingCollaborators = true
        collaboratorsUnavailable = false
        val lookup =
            withContext(Dispatchers.IO) {
                lookupCollaborators(client, session.accessToken, pullRequest.repository)
            }
        withContext(Dispatchers.Main.immediate) {
            loadingCollaborators = false
            when (lookup) {
                is CollaboratorLookup.Found -> {
                    collaborators = lookup.logins
                }

                CollaboratorLookup.Unauthorized -> {
                    reportSessionExpiredOnce()
                    collaboratorsUnavailable = true
                }

                CollaboratorLookup.Unavailable -> {
                    collaboratorsUnavailable = true
                }
            }
        }
    }
    LaunchedEffect(loader, pullRequest.identity, refreshVersion, isOffline, session.isOffline) {
        loadingDetail = true
        val result = withContext(Dispatchers.IO) { loader.load(pullRequest) }
        val shouldFallbackOffline =
            result is GitHubPullRequestDetailResult.Failed &&
                result.error != GitHubHttpError.UNAUTHORIZED &&
                (isOffline || session.isOffline)
        val resolved =
            if (shouldFallbackOffline) {
                GitHubPullRequestDetailResult.Loaded(
                    detail = pullRequest.toFallbackDetail(),
                    isOfflineCache = true,
                    cachedAtMillis = null,
                )
            } else {
                result
            }
        withContext(Dispatchers.Main.immediate) {
            detail = resolved
            if ((resolved as? GitHubPullRequestDetailResult.Failed)?.error == GitHubHttpError.UNAUTHORIZED) {
                reportSessionExpiredOnce()
            }
            loadingDetail = false
        }
    }
    LaunchedEffect(
        pullRequest.repository,
        pullRequest.number,
        refreshVersion,
        commentsPager,
        reviewsPager,
        reviewCommentsPager,
        filesPager,
    ) {
        launch { commentsState.loadInitialIfNeeded() }
        launch { reviewsState.loadInitialIfNeeded() }
        launch { reviewCommentsState.loadInitialIfNeeded() }
        launch { filesState.loadInitialIfNeeded() }
    }
    LaunchedEffect(headSha, checkPager, statusPager) {
        if (headSha != null) {
            launch { checksState.loadInitialIfNeeded() }
            launch { statusesState.loadInitialIfNeeded() }
        }
    }
    DisposableEffect(loader) { onDispose { loader.cancel() } }

    LazyColumn(
        modifier =
            modifier
                .fillMaxSize()
                .imePadding()
                .testTag("pr_detail_list"),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "pr_top_bar") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { if (editingPr) requestExitEditMode() else onBack() },
                    enabled = !prMutationInFlight,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Voltar aos pull requests")
                }
                Spacer(Modifier.weight(1f))
                githubPullRequestBrowserUrl(pullRequest.repository, pullRequest.number)?.let { browserUrl ->
                    val browserContext = LocalContext.current
                    TextButton(
                        onClick = { openExternalUriSafely(browserContext, browserUrl) },
                        modifier = Modifier.testTag("pr_open_in_browser_button"),
                    ) {
                        Text("Abrir no navegador")
                    }
                }
                IconButton(onClick = onAppearance, enabled = !prMutationInFlight) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
                }
                IconButton(onClick = {
                    refreshVersion++
                    detail = null
                }, enabled = !loadingDetail && !prMutationInFlight) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar pull request")
                }
            }
        }
        when (val current = detail) {
            null -> {
                if (loadingDetail) {
                    item(key = "pr_loading") { LoadingPullRequests("Carregando pull request…") }
                }
            }

            GitHubPullRequestDetailResult.Unavailable -> {
                item(key = "pr_unavailable") {
                    Text("Esta pull request não está disponível para sua conta.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            is GitHubPullRequestDetailResult.Failed -> {
                item(key = "pr_failed") {
                    GitHubErrorBanner(
                        message = current.error.userMessage,
                        retryAtEpochMillis = current.retryAtEpochMillis,
                        retryEnabled = !loadingDetail,
                        onRetry = {
                            refreshVersion++
                            detail = null
                        },
                    )
                }
            }

            is GitHubPullRequestDetailResult.Loaded -> {
                val value = current.detail
                if (current.isOfflineCache || effectiveOffline) {
                    item(key = "pr_offline_cache") {
                        OfflineCacheBadge(current.cachedAtMillis)
                    }
                }
                item(key = "pr_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (editingPr) {
                            PullRequestEditSection(
                                state =
                                    PullRequestEditUiState(
                                        title = editTitle,
                                        body = editBody,
                                        titleError = editTitleError,
                                        submitError = editError,
                                        submitting = editSubmitting,
                                        showDiscardDialog = showDiscardEditDialog,
                                        draftKey = editDraftKey,
                                        mentionLogins = mentions.logins,
                                        mentionsLoading = mentions.loading,
                                    ),
                                callbacks =
                                    PullRequestEditCallbacks(
                                        onTitleChange = {
                                            editTitle = it
                                            if (editTitleError != null && it.isNotBlank()) editTitleError = null
                                        },
                                        onBodyChange = { editBody = it },
                                        onCancelClick = ::requestExitEditMode,
                                        onDiscardConfirm = ::exitEditMode,
                                        onDiscardDismiss = { showDiscardEditDialog = false },
                                        onSaveClick = {
                                            val trimmed = editTitle.trim()
                                            if (trimmed.isEmpty()) {
                                                editTitleError = "O título do pull request não pode ficar em branco."
                                                return@PullRequestEditCallbacks
                                            }
                                            editTitleError = null
                                            editError = null
                                            editSubmitting = true
                                            scope.launch {
                                                val result =
                                                    withContext(Dispatchers.IO) {
                                                        editPullRequest(
                                                            client = client,
                                                            accessToken = session.accessToken,
                                                            request =
                                                                EditPullRequestRequest(
                                                                    repository = value.repository,
                                                                    pullNumber = value.number,
                                                                    title = trimmed,
                                                                    body = editBody.trim(),
                                                                ),
                                                            isOffline = effectiveOffline,
                                                        )
                                                    }
                                                withContext(Dispatchers.Main.immediate) {
                                                    editSubmitting = false
                                                    when (result) {
                                                        is EditPullRequestResult.Success -> {
                                                            scope.launch { deleteMarkdownDraft(drafts, editDraftKey) }
                                                            detail = GitHubPullRequestDetailResult.Loaded(result.detail)
                                                            editingPr = false
                                                        }

                                                        EditPullRequestResult.EmptyTitle -> {
                                                            editTitleError =
                                                                "O título do pull request não pode ficar em branco."
                                                        }

                                                        EditPullRequestResult.Offline -> {
                                                            editError =
                                                                "Não é possível editar pull requests no modo offline."
                                                        }

                                                        is EditPullRequestResult.Failure -> {
                                                            editError =
                                                                editPullRequestErrorMessage(
                                                                    result.error,
                                                                    result.statusCode,
                                                                )
                                                            if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                                reportSessionExpiredOnce()
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                    ),
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    value.title,
                                    fontSize = 26.sp,
                                    lineHeight = 32.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.weight(1f).accessibleHeading(),
                                )
                                if (!effectiveOffline) {
                                    TextButton(
                                        onClick = {
                                            editTitle = value.title
                                            editBody = value.body.orEmpty()
                                            editTitleError = null
                                            editError = null
                                            editingPr = true
                                        },
                                        enabled = !prMutationInFlight,
                                        modifier = Modifier.testTag("pr_edit_button"),
                                    ) {
                                        Text("Editar")
                                    }
                                }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    "${value.repository} · #${value.number} · ${value.state.label}",
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                if (value.draft) {
                                    PullRequestDraftBadge()
                                }
                            }
                            Text(
                                "Por ${value.author?.let { "@$it" } ?: "autor indisponível"}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (value.labels.isNotEmpty()) {
                                Text(value.labels.joinToString(" · "), color = MaterialTheme.colorScheme.secondary)
                            }
                            if (value.state == GitHubPullRequestState.OPEN) {
                                val ciLoaded = checksLoaded && statusLoaded
                                if (!ciLoaded) {
                                    Text(
                                        "Verificando CI…",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("pr_ci_verdict"),
                                    )
                                } else {
                                    val verdict = resolvePullRequestCiVerdict(checks, combinedStatus)
                                    Text(
                                        when (verdict) {
                                            PullRequestCiVerdict.GREEN -> "✓ ${verdict.label}"
                                            PullRequestCiVerdict.FAILING -> "✗ ${verdict.label}"
                                            PullRequestCiVerdict.PENDING -> "… ${verdict.label}"
                                            PullRequestCiVerdict.NONE -> verdict.label
                                        },
                                        fontWeight = FontWeight.SemiBold,
                                        color =
                                            when (verdict) {
                                                PullRequestCiVerdict.GREEN -> MaterialTheme.colorScheme.primary
                                                PullRequestCiVerdict.FAILING -> MaterialTheme.colorScheme.error
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        modifier = Modifier.testTag("pr_ci_verdict"),
                                    )
                                }
                            }
                            PullRequestReviewersSection(
                                reviewers = value.requestedReviewers,
                                canManage = !effectiveOffline && value.state == GitHubPullRequestState.OPEN,
                                mutationInFlight = prMutationInFlight,
                                onManageClick = {
                                    reviewersError = null
                                    showReviewersPicker = true
                                },
                            )
                            if (showReviewersPicker) {
                                val candidates =
                                    buildReviewerCandidates(
                                        collaborators = collaborators,
                                        currentReviewers = value.requestedReviewers,
                                        participants = mentionParticipants,
                                        author = value.author,
                                    )
                                PullRequestReviewersPickerSheet(
                                    state =
                                        PullRequestReviewersPickerState(
                                            candidates = candidates,
                                            initialSelected = value.requestedReviewers,
                                            loadingCandidates = loadingCollaborators,
                                            collaboratorsUnavailable = collaboratorsUnavailable,
                                            submitting = reviewersSubmitting,
                                            errorMessage = reviewersError,
                                        ),
                                    onDismiss = {
                                        showReviewersPicker = false
                                        reviewersError = null
                                    },
                                    onSave = { selectedReviewers ->
                                        reviewersSubmitting = true
                                        reviewersError = null
                                        scope.launch {
                                            val result =
                                                withContext(Dispatchers.IO) {
                                                    updatePullRequestReviewers(
                                                        client = client,
                                                        accessToken = session.accessToken,
                                                        request =
                                                            UpdatePullRequestReviewersRequest(
                                                                repository = value.repository,
                                                                pullNumber = value.number,
                                                                currentReviewers = value.requestedReviewers,
                                                                selectedReviewers = selectedReviewers,
                                                            ),
                                                        isOffline = effectiveOffline,
                                                    )
                                                }
                                            withContext(Dispatchers.Main.immediate) {
                                                reviewersSubmitting = false
                                                when (result) {
                                                    is UpdatePullRequestReviewersResult.Success -> {
                                                        detail = GitHubPullRequestDetailResult.Loaded(result.detail)
                                                        showReviewersPicker = false
                                                    }

                                                    UpdatePullRequestReviewersResult.NoChanges -> {
                                                        showReviewersPicker = false
                                                    }

                                                    UpdatePullRequestReviewersResult.Offline -> {
                                                        reviewersError =
                                                            "Não é possível alterar revisores no modo offline."
                                                    }

                                                    is UpdatePullRequestReviewersResult.Failure -> {
                                                        reviewersError =
                                                            updatePullRequestReviewersErrorMessage(
                                                                result.error,
                                                                result.statusCode,
                                                            )
                                                        if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                            reportSessionExpiredOnce()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                            PullRequestHeaderActions(
                                detail = value,
                                uiState =
                                    PullRequestActionUiState(
                                        isOffline = effectiveOffline,
                                        mutationInFlight = prMutationInFlight,
                                        mergeSubmitting = mergeSubmitting,
                                        stateChanging = stateChanging,
                                        combinedStatus = combinedStatus,
                                        actionError = prActionError,
                                        draftToggling = draftToggling,
                                    ),
                                onMergeClick = {
                                    prActionError = null
                                    showMergeDialog = true
                                },
                                onStateChangeClick = { targetState ->
                                    prActionError = null
                                    pendingStateChange = targetState
                                },
                                onDraftToggleClick = { markReady ->
                                    prActionError = null
                                    pendingDraftMarkReady = markReady
                                },
                            )
                            val draftTargetToConfirm = pendingDraftMarkReady
                            if (draftTargetToConfirm != null && value.state == GitHubPullRequestState.OPEN) {
                                PullRequestDraftConfirmDialog(
                                    detail = value,
                                    markReady = draftTargetToConfirm,
                                    onDismiss = { pendingDraftMarkReady = null },
                                    onConfirm = {
                                        pendingDraftMarkReady = null
                                        if (effectiveOffline) {
                                            prActionError =
                                                "Não é possível alterar o status de rascunho no modo offline."
                                            return@PullRequestDraftConfirmDialog
                                        }
                                        draftToggling = true
                                        prActionError = null
                                        scope.launch {
                                            val result =
                                                withContext(Dispatchers.IO) {
                                                    togglePullRequestDraft(
                                                        client = client,
                                                        accessToken = session.accessToken,
                                                        request =
                                                            PullRequestDraftToggleRequest(
                                                                repository = value.repository,
                                                                pullNumber = value.number,
                                                                nodeId = value.nodeId,
                                                                markReady = draftTargetToConfirm,
                                                            ),
                                                        currentDetail = value,
                                                        isOffline = effectiveOffline,
                                                    )
                                                }
                                            withContext(Dispatchers.Main.immediate) {
                                                draftToggling = false
                                                when (result) {
                                                    is PullRequestDraftToggleResult.Success -> {
                                                        detail = GitHubPullRequestDetailResult.Loaded(result.detail)
                                                    }

                                                    PullRequestDraftToggleResult.MissingNodeId -> {
                                                        prActionError =
                                                            "Não foi possível identificar este pull request. " +
                                                            "Atualize e tente novamente."
                                                    }

                                                    PullRequestDraftToggleResult.Offline -> {
                                                        prActionError =
                                                            "Não é possível alterar o status de rascunho " +
                                                            "no modo offline."
                                                    }

                                                    is PullRequestDraftToggleResult.Failure -> {
                                                        prActionError =
                                                            togglePullRequestDraftErrorMessage(
                                                                result.error,
                                                                result.statusCode,
                                                            )
                                                        if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                            reportSessionExpiredOnce()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                            if (showMergeDialog && value.state == GitHubPullRequestState.OPEN) {
                                PullRequestMergeDialog(
                                    detail = value,
                                    dialogState =
                                        PullRequestMergeDialogState(
                                            selectedMethod = selectedMergeMethod,
                                            commitTitle = mergeCommitTitle,
                                            commitMessage = mergeCommitMessage,
                                        ),
                                    onStateChange = { updated ->
                                        selectedMergeMethod = updated.selectedMethod
                                        mergeCommitTitle = updated.commitTitle
                                        mergeCommitMessage = updated.commitMessage
                                    },
                                    onDismiss = { showMergeDialog = false },
                                    onConfirm = {
                                        showMergeDialog = false
                                        if (effectiveOffline) {
                                            prActionError = "Não é possível mesclar no modo offline."
                                            return@PullRequestMergeDialog
                                        }
                                        mergeSubmitting = true
                                        prActionError = null
                                        val method = selectedMergeMethod
                                        val titleArg =
                                            if (method == PullRequestMergeMethod.REBASE) null else mergeCommitTitle
                                        val messageArg =
                                            if (method == PullRequestMergeMethod.REBASE) null else mergeCommitMessage
                                        scope.launch {
                                            val result =
                                                withContext(Dispatchers.IO) {
                                                    mergePullRequest(
                                                        client = client,
                                                        accessToken = session.accessToken,
                                                        request =
                                                            PullRequestMergeRequest(
                                                                repository = value.repository,
                                                                pullNumber = value.number,
                                                                mergeMethod = method,
                                                                headSha = value.headSha,
                                                                commitTitle = titleArg,
                                                                commitMessage = messageArg,
                                                            ),
                                                        isOffline = effectiveOffline,
                                                    )
                                                }
                                            withContext(Dispatchers.Main.immediate) {
                                                mergeSubmitting = false
                                                when (result) {
                                                    is MergePullRequestResult.Success -> {
                                                        detail =
                                                            GitHubPullRequestDetailResult.Loaded(
                                                                value.copy(
                                                                    state = GitHubPullRequestState.MERGED,
                                                                    mergeable = false,
                                                                ),
                                                            )
                                                        mergeCommitTitle = ""
                                                        mergeCommitMessage = ""
                                                    }

                                                    MergePullRequestResult.Offline -> {
                                                        prActionError = "Não é possível mesclar no modo offline."
                                                    }

                                                    is MergePullRequestResult.Failure -> {
                                                        prActionError =
                                                            mergePullRequestErrorMessage(
                                                                result.error,
                                                                result.statusCode,
                                                            )
                                                        if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                            reportSessionExpiredOnce()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                            val targetStateToConfirm = pendingStateChange
                            if (targetStateToConfirm != null) {
                                PullRequestStateConfirmDialog(
                                    detail = value,
                                    targetState = targetStateToConfirm,
                                    onDismiss = { pendingStateChange = null },
                                    onConfirm = {
                                        pendingStateChange = null
                                        if (effectiveOffline) {
                                            prActionError =
                                                "Não é possível alterar o estado do pull request no modo offline."
                                            return@PullRequestStateConfirmDialog
                                        }
                                        stateChanging = true
                                        prActionError = null
                                        scope.launch {
                                            val result =
                                                withContext(Dispatchers.IO) {
                                                    updatePullRequestState(
                                                        client = client,
                                                        accessToken = session.accessToken,
                                                        request =
                                                            PullRequestStateUpdateRequest(
                                                                repository = value.repository,
                                                                pullNumber = value.number,
                                                                newState = targetStateToConfirm,
                                                            ),
                                                        isOffline = effectiveOffline,
                                                    )
                                                }
                                            withContext(Dispatchers.Main.immediate) {
                                                stateChanging = false
                                                when (result) {
                                                    is MutatePullRequestStateResult.Success -> {
                                                        detail = GitHubPullRequestDetailResult.Loaded(result.detail)
                                                    }

                                                    MutatePullRequestStateResult.Offline -> {
                                                        prActionError =
                                                            "Não é possível alterar o estado do pull request " +
                                                            "no modo offline."
                                                    }

                                                    is MutatePullRequestStateResult.Failure -> {
                                                        prActionError =
                                                            updatePullRequestStateErrorMessage(
                                                                result.error,
                                                                result.statusCode,
                                                            )
                                                        if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                            reportSessionExpiredOnce()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                )
                            }
                            AccessibleSectionHeading("Origem")
                            Text(
                                "${value.headRepository ?: "repositório indisponível"}:${value.headBranch}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            AccessibleSectionHeading("Destino")
                            Text(
                                "${value.baseRepository}:${value.baseBranch}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            AccessibleSectionHeading("Descrição")
                            GitHubMarkdownContent(value.body?.takeIf(String::isNotBlank) ?: "Sem descrição.")
                        }
                    }
                }
                item(key = "pr_files_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccessibleSectionHeading("Arquivos alterados · ${files.size}")
                        if (inlineOfflineNotice != null) {
                            AccessibleStatusBanner(
                                text = inlineOfflineNotice.orEmpty(),
                                isError = true,
                                modifier = Modifier.testTag("pr_inline_offline_notice"),
                                actionLabel = if (onReconnect != null) "Reconectar" else null,
                                actionTestTag = "offline_reconnect_button",
                                onAction = onReconnect,
                            )
                        }
                        if (!filesLoaded && loadingFiles) LoadingPullRequests("Carregando arquivos…")
                        if (filesLoaded && files.isEmpty() && filesError == null) Text("Este pull request não informa arquivos alterados.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(files, key = { index, file -> "pr_file_${file.filename}_$index" }) { _, file ->
                    val selectedAnchor =
                        (inlineComposerTarget as? InlineReviewCommentTarget.NewLineComment)
                            ?.takeIf { it.path == file.filename }
                            ?.let { DiffLineAnchor(it.line, it.side) }
                    PullRequestFileCard(
                        file = file,
                        expanded = expandedFiles.contains(file.filename),
                        onToggle = {
                            expandedFiles =
                                if (expandedFiles.contains(file.filename)) {
                                    expandedFiles - file.filename
                                } else {
                                    expandedFiles + file.filename
                                }
                        },
                        inlineState =
                            PullRequestFileInlineState(
                                fileThreads = fileThreadsByPath[file.filename],
                                selectedAnchor = selectedAnchor,
                                onLineClick = { anchor ->
                                    if (effectiveOffline) {
                                        inlineOfflineNotice =
                                            "Modo offline: conexão necessária para comentar no diff."
                                    } else {
                                        inlineOfflineNotice = null
                                        inlineBodyText = ""
                                        inlineFieldError = null
                                        inlineSubmitError = null
                                        inlineComposerTarget =
                                            InlineReviewCommentTarget.NewLineComment(
                                                path = file.filename,
                                                line = anchor.line,
                                                side = anchor.side,
                                            )
                                    }
                                },
                                onReplyClick = { thread ->
                                    if (effectiveOffline) {
                                        inlineOfflineNotice =
                                            "Modo offline: conexão necessária para responder comentários no diff."
                                    } else {
                                        inlineOfflineNotice = null
                                        inlineBodyText = ""
                                        inlineFieldError = null
                                        inlineSubmitError = null
                                        inlineComposerTarget = InlineReviewCommentTarget.ThreadReply(thread)
                                    }
                                },
                            ),
                    )
                }
                if (filesLimited) {
                    item(key = "pr_files_limited") {
                        Text("O GitHub limitou a lista de arquivos exibida a 3.000 itens.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                filesError?.let { error ->
                    item(key = "pr_files_error") {
                        PullRequestLoadError(error, loadingFiles, filesRetryAt) {
                            scope.launch { filesState.loadNext() }
                        }
                    }
                }
                if (hasMoreFiles && filesError == null) {
                    item(key = "pr_files_more") {
                        PagedLoadMoreButton(
                            label = "Carregar mais arquivos",
                            loading = loadingFiles,
                            onClick = { scope.launch { filesState.loadNext() } },
                        )
                    }
                }
                reviewCommentsError?.let { error ->
                    item(key = "pr_review_comments_error") {
                        PullRequestLoadError(error, loadingReviewComments, reviewCommentsRetryAt) {
                            scope.launch { reviewCommentsState.loadNext() }
                        }
                    }
                }
                if (hasMoreReviewComments && reviewCommentsError == null) {
                    item(key = "pr_review_comments_more") {
                        PagedLoadMoreButton(
                            label = "Carregar mais comentários no diff",
                            loading = loadingReviewComments,
                            onClick = { scope.launch { reviewCommentsState.loadNext() } },
                        )
                    }
                }
                item(key = "pr_checks_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccessibleSectionHeading("Verificações do commit")
                        if (!checksLoaded && loadingChecks) LoadingPullRequests("Carregando verificações…")
                        if (checksLoaded && checks.isEmpty() && checksError == null) Text("Nenhuma verificação informada neste repositório e commit.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(checks, key = { index, check -> "pr_check_${check.id}_$index" }) { _, check ->
                    PullRequestCheckCard(check)
                }
                checksError?.let { error ->
                    item(key = "pr_checks_error") {
                        PullRequestLoadError(error, loadingChecks, checksRetryAt) {
                            scope.launch { checksState.loadNext() }
                        }
                    }
                }
                if (hasMoreChecks && checksError == null) {
                    item(key = "pr_checks_more") {
                        PagedLoadMoreButton(
                            label = "Carregar mais verificações",
                            loading = loadingChecks,
                            onClick = { scope.launch { checksState.loadNext() } },
                        )
                    }
                }
                if (checksLimited) {
                    item(key = "pr_checks_limited") {
                        Text("A lista de verificações foi limitada a 10.000 itens.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item(key = "pr_statuses_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccessibleSectionHeading("Status do commit")
                        combinedStatus?.takeIf { statuses.isNotEmpty() || checks.isNotEmpty() }?.let {
                            Text("Resultado combinado: ${commitStateLabel(it)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!statusLoaded && loadingStatuses) LoadingPullRequests("Carregando status…")
                        if (statusLoaded && statuses.isEmpty() && statusesError == null) Text("Nenhum status informado neste repositório e commit.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(statuses, key = { index, status -> "pr_status_${status.id}_$index" }) { _, status ->
                    PullRequestCommitStatusCard(status)
                }
                statusesError?.let { error ->
                    item(key = "pr_statuses_error") {
                        PullRequestLoadError(error, loadingStatuses, statusesRetryAt, "pull-request-statuses-retry") {
                            scope.launch { statusesState.loadNext() }
                        }
                    }
                }
                if (hasMoreStatuses && statusesError == null) {
                    item(key = "pr_statuses_more") {
                        PagedLoadMoreButton(
                            label = "Carregar mais status",
                            loading = loadingStatuses,
                            onClick = { scope.launch { statusesState.loadNext() } },
                        )
                    }
                }
                if (statusesLimited) {
                    item(key = "pr_statuses_limited") {
                        Text("A lista de status foi limitada a 10.000 itens.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item(key = "pr_comments_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccessibleSectionHeading("Comentários")
                        if (!commentsLoaded && loadingComments) LoadingPullRequests("Carregando comentários…")
                        if (commentsLoaded && comments.isEmpty() && commentsError == null) Text("Esta pull request ainda não tem comentários.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                val commentActionContext =
                    CommentActionContext(
                        client = client,
                        accessToken = session.accessToken,
                        repository = value.repository,
                        currentUserLogin = session.user.login,
                        isOffline = effectiveOffline,
                        reactionCache = commentReactionCache,
                        mentionLogins = mentions.logins,
                        mentionsLoading = mentions.loading,
                        onSessionExpired = ::reportSessionExpiredOnce,
                    )
                itemsIndexed(comments, key = { _, comment -> "pr_comment_${comment.id}" }) { _, comment ->
                    PullRequestCommentCard(
                        comment = comment,
                        userReactions = userReactionsByComment[comment.id].orEmpty(),
                        actionContext = commentActionContext,
                        onCommentUpdated = { updated ->
                            commentsState.updateItems { items ->
                                items.map { item ->
                                    if (item.id == comment.id) {
                                        item.copy(body = updated.body, reactions = updated.reactions)
                                    } else {
                                        item
                                    }
                                }
                            }
                        },
                        onCommentDeleted = {
                            commentsState.updateItems { items -> items.filterNot { it.id == comment.id } }
                            userReactionsByComment = userReactionsByComment - comment.id
                        },
                        onReactionsChanged = { reactions, userReactions ->
                            commentsState.updateItems { items ->
                                items.map { if (it.id == comment.id) it.copy(reactions = reactions) else it }
                            }
                            userReactionsByComment = userReactionsByComment + (comment.id to userReactions)
                        },
                    )
                }
                commentsError?.let { message ->
                    item(key = "pr_comments_error") {
                        PullRequestLoadError(message, loadingComments, commentsRetryAt) {
                            scope.launch { commentsState.loadNext() }
                        }
                    }
                }
                if (hasMoreComments && commentsError == null) {
                    item(key = "pr_comments_more") {
                        PagedLoadMoreButton(
                            label = "Carregar mais comentários",
                            loading = loadingComments,
                            onClick = { scope.launch { commentsState.loadNext() } },
                        )
                    }
                }

                if (effectiveOffline) {
                    item(key = "pr_comment_offline") {
                        AccessibleStatusBanner(
                            text = "Modo offline: Conexão necessária para comentar em pull requests.",
                            isError = true,
                            modifier = Modifier.testTag("pr_comment_offline_banner"),
                            actionLabel = if (onReconnect != null) "Reconectar" else null,
                            actionTestTag = "offline_reconnect_button",
                            onAction = onReconnect,
                        )
                    }
                } else {
                    item(key = "pr_comment_editor") {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            AccessibleSectionHeading("Novo comentário", fontSize = 18.sp)
                            MarkdownEditor(
                                value = newCommentText,
                                onValueChange = {
                                    newCommentText = it
                                    if (commentFieldError != null && it.isNotBlank()) commentFieldError = null
                                },
                                label = "Escreva um comentário…",
                                placeholder = "Deixe sua resposta ou atualização",
                                fieldTag = "pr_comment_input",
                                isError = commentFieldError != null,
                                supportingText = commentFieldError,
                                enabled = !effectiveOffline && !prMutationInFlight,
                                minLines = 3,
                                draftKey = commentDraftKey,
                                mentionLogins = mentions.logins,
                                mentionsLoading = mentions.loading,
                            )
                        }
                    }
                    if (commentError != null) {
                        item(key = "pr_comment_error") {
                            AccessibleStatusBanner(
                                text = commentError.orEmpty(),
                                isError = true,
                                modifier = Modifier.testTag("pr_comment_error"),
                            )
                        }
                    }
                    item(key = "pr_comment_submit") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Button(
                                onClick = {
                                    if (prMutationInFlight) return@Button
                                    val trimmed = newCommentText.trim()
                                    if (trimmed.isEmpty()) {
                                        commentFieldError = "O comentário não pode ficar em branco."
                                        return@Button
                                    }
                                    if (effectiveOffline) {
                                        commentError = "Não é possível comentar no modo offline."
                                        return@Button
                                    }
                                    commentFieldError = null
                                    commentError = null
                                    commentSubmitting = true
                                    scope.launch {
                                        val result =
                                            withContext(Dispatchers.IO) {
                                                createPullRequestComment(
                                                    client = client,
                                                    accessToken = session.accessToken,
                                                    repository = value.repository,
                                                    pullNumber = value.number,
                                                    body = trimmed,
                                                    isOffline = effectiveOffline,
                                                )
                                            }
                                        when (result) {
                                            is CreatePullRequestCommentResult.Success -> {
                                                deleteMarkdownDraft(drafts, commentDraftKey)
                                                commentsState.updateItems { it + result.comment }
                                                newCommentText = ""
                                                commentSubmitting = false
                                            }

                                            CreatePullRequestCommentResult.EmptyBody -> {
                                                commentFieldError = "O comentário não pode ficar em branco."
                                                commentSubmitting = false
                                            }

                                            CreatePullRequestCommentResult.Offline -> {
                                                commentError = "Não é possível comentar no modo offline."
                                                commentSubmitting = false
                                            }

                                            is CreatePullRequestCommentResult.Failure -> {
                                                commentSubmitting = false
                                                if (result.statusCode == 403) {
                                                    commentError = "Você não tem permissão para comentar neste pull request."
                                                } else {
                                                    commentError = result.error.userMessage
                                                }
                                                if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                    reportSessionExpiredOnce()
                                                }
                                            }
                                        }
                                    }
                                },
                                enabled = !effectiveOffline && !prMutationInFlight,
                                modifier = Modifier.testTag("pr_comment_submit_button"),
                            ) {
                                if (commentSubmitting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp).testTag("pr_comment_progress"),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                } else {
                                    Text("Comentar")
                                }
                            }
                        }
                    }
                }
                item(key = "pr_reviews_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccessibleSectionHeading("Revisões")
                        if (!reviewsLoaded && loadingReviews) LoadingPullRequests("Carregando revisões…")
                        if (reviewsLoaded && reviews.isEmpty() && reviewsError == null) Text("Esta pull request ainda não tem revisões.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(reviews, key = { index, review -> "pr_review_${review.id}_$index" }) { _, review ->
                    PullRequestReviewCard(review)
                }
                reviewsError?.let { message ->
                    item(key = "pr_reviews_error") {
                        PullRequestLoadError(message, loadingReviews, reviewsRetryAt) {
                            scope.launch { reviewsState.loadNext() }
                        }
                    }
                }
                if (hasMoreReviews && reviewsError == null) {
                    item(key = "pr_reviews_more") {
                        PagedLoadMoreButton(
                            label = "Carregar mais revisões",
                            loading = loadingReviews,
                            onClick = { scope.launch { reviewsState.loadNext() } },
                        )
                    }
                }

                item(key = "pr_review_editor") {
                    val isAuthor = session.user.login.equals(value.author, ignoreCase = true)
                    LaunchedEffect(isAuthor) {
                        if (isAuthor && reviewEvent != PullRequestReviewEvent.COMMENT) {
                            reviewEvent = PullRequestReviewEvent.COMMENT
                        }
                    }
                    if (effectiveOffline) {
                        AccessibleStatusBanner(
                            text = "Modo offline: Conexão necessária para enviar revisões de pull request.",
                            isError = true,
                            modifier = Modifier.testTag("pr_review_offline_banner"),
                            actionLabel = if (onReconnect != null) "Reconectar" else null,
                            actionTestTag = "offline_reconnect_button",
                            onAction = onReconnect,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            AccessibleSectionHeading("Nova revisão", fontSize = 18.sp)
                            if (isAuthor) {
                                AccessibleStatusBanner(
                                    text = "Você é o autor deste pull request. O GitHub permite apenas pareceres de comentário para o próprio autor.",
                                    isError = false,
                                    modifier = Modifier.testTag("pr_review_author_warning"),
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("pr_review_event_selector")) {
                                PullRequestReviewEvent.entries.forEach { eventChoice ->
                                    val forbiddenForAuthor = isAuthor && eventChoice != PullRequestReviewEvent.COMMENT
                                    FilterChip(
                                        selected = reviewEvent == eventChoice,
                                        onClick = {
                                            if (!effectiveOffline && !prMutationInFlight && !forbiddenForAuthor) {
                                                reviewEvent = eventChoice
                                                reviewFieldError = null
                                                reviewError = null
                                            }
                                        },
                                        label = { Text(eventChoice.label) },
                                        enabled = !effectiveOffline && !prMutationInFlight && !forbiddenForAuthor,
                                        modifier = Modifier.testTag("pr_review_event_${eventChoice.name.lowercase()}"),
                                    )
                                }
                            }
                            MarkdownEditor(
                                value = reviewBodyText,
                                onValueChange = {
                                    reviewBodyText = it
                                    if (reviewFieldError != null && it.isNotBlank()) reviewFieldError = null
                                },
                                label =
                                    if (reviewEvent == PullRequestReviewEvent.REQUEST_CHANGES) {
                                        "Justificativa das alterações (obrigatório)…"
                                    } else {
                                        "Parecer da revisão (opcional)…"
                                    },
                                placeholder =
                                    if (reviewEvent == PullRequestReviewEvent.REQUEST_CHANGES) {
                                        "Explique as mudanças necessárias para aprovação"
                                    } else {
                                        "Deixe considerações sobre o código revisado"
                                    },
                                fieldTag = "pr_review_input",
                                isError = reviewFieldError != null,
                                supportingText = reviewFieldError,
                                enabled = !effectiveOffline && !prMutationInFlight,
                                minLines = 3,
                                maxLines = 8,
                                draftKey = reviewDraftKey,
                                mentionLogins = mentions.logins,
                                mentionsLoading = mentions.loading,
                            )
                            if (reviewError != null) {
                                AccessibleStatusBanner(
                                    text = reviewError.orEmpty(),
                                    isError = true,
                                    modifier = Modifier.testTag("pr_review_error"),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                Button(
                                    onClick = {
                                        if (prMutationInFlight) return@Button
                                        val trimmed = reviewBodyText.trim()
                                        if (reviewEvent == PullRequestReviewEvent.REQUEST_CHANGES && trimmed.isEmpty()) {
                                            reviewFieldError = "É obrigatório justificar as alterações solicitadas."
                                            return@Button
                                        }
                                        if (effectiveOffline) {
                                            reviewError = "Não é possível enviar revisão no modo offline."
                                            return@Button
                                        }
                                        if (isAuthor && reviewEvent != PullRequestReviewEvent.COMMENT) {
                                            reviewError = "Você não pode aprovar ou solicitar alterações no seu próprio pull request."
                                            return@Button
                                        }
                                        reviewFieldError = null
                                        reviewError = null
                                        reviewSubmitting = true
                                        scope.launch {
                                            val result =
                                                withContext(Dispatchers.IO) {
                                                    submitPullRequestReview(
                                                        client = client,
                                                        accessToken = session.accessToken,
                                                        repository = value.repository,
                                                        pullNumber = value.number,
                                                        event = reviewEvent,
                                                        body = trimmed.takeIf(String::isNotBlank),
                                                        commitId = value.headSha,
                                                        isOffline = effectiveOffline,
                                                    )
                                                }
                                            when (result) {
                                                is SubmitPullRequestReviewResult.Success -> {
                                                    deleteMarkdownDraft(drafts, reviewDraftKey)
                                                    reviewsState.updateItems { it + result.review }
                                                    reviewBodyText = ""
                                                    reviewSubmitting = false
                                                }

                                                SubmitPullRequestReviewResult.EmptyChangesBody -> {
                                                    reviewFieldError = "É obrigatório justificar as alterações solicitadas."
                                                    reviewSubmitting = false
                                                }

                                                SubmitPullRequestReviewResult.SelfReviewForbidden -> {
                                                    reviewError = "Você não pode aprovar ou solicitar alterações no seu próprio pull request."
                                                    reviewSubmitting = false
                                                }

                                                SubmitPullRequestReviewResult.Offline -> {
                                                    reviewError = "Não é possível enviar revisão no modo offline."
                                                    reviewSubmitting = false
                                                }

                                                is SubmitPullRequestReviewResult.Failure -> {
                                                    reviewSubmitting = false
                                                    if (result.statusCode == 403) {
                                                        reviewError = "Você não tem permissão para enviar revisões neste pull request."
                                                    } else {
                                                        reviewError = result.error.userMessage
                                                    }
                                                    if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                        reportSessionExpiredOnce()
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    enabled = !effectiveOffline && !prMutationInFlight,
                                    modifier = Modifier.testTag("pr_review_submit_button"),
                                ) {
                                    if (reviewSubmitting) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp).testTag("pr_review_progress"),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else {
                                        Text("Enviar revisão")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val activeInlineTarget = inlineComposerTarget
    val loadedDetail = (detail as? GitHubPullRequestDetailResult.Loaded)?.detail
    if (activeInlineTarget != null && loadedDetail != null) {
        val inlineDraftKey =
            markdownDraftKey(
                account = session.user.login,
                repository = loadedDetail.repository,
                item = "pr-${loadedDetail.number}-${activeInlineTarget.draftKeySuffix}",
            )
        InlineReviewCommentSheet(
            state =
                InlineReviewCommentComposerState(
                    target = activeInlineTarget,
                    bodyText = inlineBodyText,
                    submitting = inlineSubmitting,
                    fieldError = inlineFieldError,
                    submitError = inlineSubmitError,
                    draftKey = inlineDraftKey,
                    mentionLogins = mentions.logins,
                    mentionsLoading = mentions.loading,
                ),
            onBodyChange = {
                inlineBodyText = it
                if (inlineFieldError != null && it.isNotBlank()) inlineFieldError = null
            },
            onDismiss = {
                inlineComposerTarget = null
                inlineFieldError = null
                inlineSubmitError = null
            },
            onSubmit = {
                if (inlineSubmitting) return@InlineReviewCommentSheet
                val trimmed = inlineBodyText.trim()
                if (trimmed.isEmpty()) {
                    inlineFieldError = "O comentário não pode ficar em branco."
                    return@InlineReviewCommentSheet
                }
                if (effectiveOffline) {
                    inlineSubmitError = "Não é possível comentar no modo offline."
                    return@InlineReviewCommentSheet
                }
                inlineFieldError = null
                inlineSubmitError = null
                inlineSubmitting = true
                scope.launch {
                    val result =
                        withContext(Dispatchers.IO) {
                            when (activeInlineTarget) {
                                is InlineReviewCommentTarget.NewLineComment -> {
                                    createPullRequestReviewComment(
                                        client = client,
                                        accessToken = session.accessToken,
                                        request =
                                            CreatePullRequestReviewCommentRequest(
                                                repository = loadedDetail.repository,
                                                pullNumber = loadedDetail.number,
                                                body = trimmed,
                                                commitId = loadedDetail.headSha,
                                                path = activeInlineTarget.path,
                                                line = activeInlineTarget.line,
                                                side = activeInlineTarget.side,
                                            ),
                                        isOffline = effectiveOffline,
                                    )
                                }

                                is InlineReviewCommentTarget.ThreadReply -> {
                                    replyToPullRequestReviewComment(
                                        client = client,
                                        accessToken = session.accessToken,
                                        request =
                                            ReplyToPullRequestReviewCommentRequest(
                                                repository = loadedDetail.repository,
                                                pullNumber = loadedDetail.number,
                                                commentId = activeInlineTarget.thread.rootCommentId,
                                                body = trimmed,
                                            ),
                                        isOffline = effectiveOffline,
                                    )
                                }
                            }
                        }
                    withContext(Dispatchers.Main.immediate) {
                        inlineSubmitting = false
                        when (result) {
                            is PullRequestReviewCommentMutationResult.Success -> {
                                deleteMarkdownDraft(drafts, inlineDraftKey)
                                reviewCommentsState.updateItems { current ->
                                    if (current.any { it.id == result.comment.id }) {
                                        current
                                    } else {
                                        current + result.comment
                                    }
                                }
                                inlineBodyText = ""
                                inlineComposerTarget = null
                            }

                            PullRequestReviewCommentMutationResult.EmptyBody -> {
                                inlineFieldError = "O comentário não pode ficar em branco."
                            }

                            PullRequestReviewCommentMutationResult.Offline -> {
                                inlineSubmitError = "Não é possível comentar no modo offline."
                            }

                            is PullRequestReviewCommentMutationResult.Failure -> {
                                inlineSubmitError =
                                    pullRequestReviewCommentErrorMessage(result.error, result.statusCode)
                                if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                    reportSessionExpiredOnce()
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun PullRequestCommentCard(
    comment: GitHubPullRequestComment,
    userReactions: Set<ReactionType>,
    actionContext: CommentActionContext,
    onCommentUpdated: (GitHubIssueComment) -> Unit,
    onCommentDeleted: () -> Unit,
    onReactionsChanged: (CommentReactionCounts, Set<ReactionType>) -> Unit,
) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            CommentActionsAndReactions(
                comment =
                    CommentCardState(
                        commentId = comment.id,
                        author = comment.author,
                        body = comment.body,
                        reactions = comment.reactions,
                        userReactions = userReactions,
                    ),
                context = actionContext,
                onCommentUpdated = onCommentUpdated,
                onCommentDeleted = onCommentDeleted,
                onReactionsChanged = onReactionsChanged,
            )
        }
    }
}

@Composable
private fun PullRequestReviewCard(review: GitHubPullRequestReview) {
    val label =
        if (review.state == "PENDING" && review.submittedAt == null) {
            "Revisão pendente"
        } else {
            when (review.state) {
                "APPROVED" -> "Aprovou"
                "CHANGES_REQUESTED" -> "Solicitou alterações"
                "DISMISSED" -> "Revisão dispensada"
                "PENDING" -> "Revisão pendente"
                else -> "Comentou"
            }
        }
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$label · ${review.author?.let { "@$it" } ?: "autor indisponível"}", fontWeight = FontWeight.SemiBold)
            review.submittedAt?.let { submittedAt ->
                val date = DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault()).format(submittedAt)
                Text("Enviada em $date", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            }
            review.body?.takeIf(String::isNotBlank)?.let { GitHubMarkdownContent(it) }
        }
    }
}

internal data class PullRequestFileInlineState(
    val fileThreads: PullRequestFileThreads? = null,
    val selectedAnchor: DiffLineAnchor? = null,
    val onLineClick: ((DiffLineAnchor) -> Unit)? = null,
    val onReplyClick: ((PullRequestInlineThread) -> Unit)? = null,
)

@Composable
internal fun PullRequestFileCard(
    file: GitHubPullRequestFile,
    expanded: Boolean,
    onToggle: () -> Unit,
    inlineState: PullRequestFileInlineState = PullRequestFileInlineState(),
) {
    val visiblePatch = file.patch?.take(MAX_VISIBLE_PATCH_LENGTH).orEmpty()
    val visibleLines = remember(visiblePatch) { UnifiedDiffParser.parse(visiblePatch) }
    val partitionedThreads =
        remember(inlineState.fileThreads, visibleLines) {
            partitionFileThreadsForDiff(inlineState.fileThreads, visibleLines)
        }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PullRequestFileCardHeader(
                file = file,
                expanded = expanded,
                threadCount = inlineState.fileThreads?.totalThreadCount ?: 0,
                onToggle = onToggle,
            )
            if (expanded) {
                PullRequestFileDiffBody(
                    file = file,
                    visiblePatch = visiblePatch,
                    partitionedThreads = partitionedThreads,
                    inlineState = inlineState,
                )
            }
        }
    }
}

@Composable
private fun PullRequestFileCardHeader(
    file: GitHubPullRequestFile,
    expanded: Boolean,
    threadCount: Int,
    onToggle: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().expandableButton(expanded = expanded, onClick = onToggle),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(file.filename, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                Text(
                    "${fileStatusLabel(file.status)} · +${file.additions} · −${file.deletions}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (threadCount > 0) {
                PullRequestFileThreadCountBadge(
                    threadCount = threadCount,
                    modifier = Modifier.testTag("pr_file_thread_count_${file.filename}"),
                )
            }
        }
        if (!expanded) {
            Text(
                "Toque para ${if (file.patch.isNullOrEmpty()) "ver os detalhes do diff" else "abrir o diff"}.",
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun PullRequestFileDiffBody(
    file: GitHubPullRequestFile,
    visiblePatch: String,
    partitionedThreads: PartitionedFileThreads,
    inlineState: PullRequestFileInlineState,
) {
    var outdatedExpanded by remember(file.filename) { mutableStateOf(false) }
    if (file.patch.isNullOrEmpty()) {
        Text(
            "Diff não fornecido pelo GitHub (arquivo binário ou trecho indisponível/truncado).",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        val truncated = file.patch.length > MAX_VISIBLE_PATCH_LENGTH
        UnifiedDiffBlock(
            patch = visiblePatch,
            inlineState =
                UnifiedDiffInlineState(
                    threadsByAnchor = partitionedThreads.visibleByAnchor,
                    selectedAnchor = inlineState.selectedAnchor,
                    onLineClick = inlineState.onLineClick,
                    onReplyClick = inlineState.onReplyClick,
                ),
        )
        if (truncated) {
            Text(
                text = "Trecho cortado localmente após 20.000 caracteres.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (partitionedThreads.outdatedOrUnmapped.isNotEmpty()) {
        OutdatedInlineThreadsSection(
            threads = partitionedThreads.outdatedOrUnmapped,
            expanded = outdatedExpanded,
            onToggle = { outdatedExpanded = !outdatedExpanded },
            onReplyClick = inlineState.onReplyClick,
        )
    }
}

@Composable
private fun PullRequestFileThreadCountBadge(
    threadCount: Int,
    modifier: Modifier = Modifier,
) {
    val label = if (threadCount == 1) "1 comentário" else "$threadCount comentários"
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

private fun outdatedThreadContextLabel(thread: PullRequestInlineThread): String =
    when {
        thread.isOutdated && thread.originalLine != null -> "Linha original ${thread.originalLine} · Desatualizado"
        thread.isOutdated -> "Comentário desatualizado"
        thread.line != null -> "Linha ${thread.line} · Fora do trecho exibido"
        else -> "Fora do trecho exibido"
    }

@Composable
private fun OutdatedInlineThreadsSection(
    threads: List<PullRequestInlineThread>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onReplyClick: ((PullRequestInlineThread) -> Unit)?,
) {
    val diffColors = LocalDiffColors.current
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .expandableButton(expanded = expanded, onClick = onToggle)
                    .minTouchTargetHeight()
                    .testTag("pr_file_outdated_toggle"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Comentários desatualizados (${threads.size})",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (expanded) "Ocultar" else "Mostrar",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (expanded) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier.fillMaxWidth().testTag("pr_file_outdated_list"),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    threads.forEach { thread ->
                        InlineReviewThreadCard(
                            thread = thread,
                            diffColors = diffColors,
                            onReplyClick = onReplyClick,
                            contextLabel = outdatedThreadContextLabel(thread),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PullRequestCheckCard(check: GitHubPullRequestCheck) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(check.name, fontWeight = FontWeight.SemiBold)
            Text(check.conclusion?.let(::checkConclusionLabel) ?: checkStatusLabel(check.status), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PullRequestCommitStatusCard(status: GitHubCommitStatus) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(status.context, fontWeight = FontWeight.SemiBold)
            Text("${commitStateLabel(status.state)}${status.description?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun fileStatusLabel(state: String) =
    when (state) {
        "added" -> "Adicionado"
        "removed" -> "Removido"
        "modified" -> "Alterado"
        "renamed" -> "Renomeado"
        "copied" -> "Copiado"
        "changed" -> "Alterado"
        "unchanged" -> "Sem alterações"
        else -> "Estado indisponível"
    }

private fun checkStatusLabel(state: String) =
    when (state) {
        "queued" -> "Na fila"
        "in_progress" -> "Em andamento"
        "completed" -> "Concluído"
        else -> "Estado indisponível"
    }

private fun checkConclusionLabel(state: String) =
    when (state) {
        "success" -> "Sucesso"
        "failure" -> "Falhou"
        "neutral" -> "Neutro"
        "cancelled" -> "Cancelado"
        "skipped" -> "Ignorado"
        "timed_out" -> "Tempo esgotado"
        "action_required" -> "Ação necessária"
        "stale" -> "Desatualizado"
        "startup_failure" -> "Falha ao iniciar"
        else -> "Conclusão indisponível"
    }

private fun commitStateLabel(state: String) =
    when (state) {
        "success" -> "Sucesso"
        "failure" -> "Falha"
        "error" -> "Erro"
        "pending" -> "Pendente"
        else -> "Estado indisponível"
    }

private const val MAX_VISIBLE_PATCH_LENGTH = 20_000

@Composable
private fun PullRequestLoadError(
    message: String,
    loading: Boolean,
    retryAtEpochMillis: Long? = null,
    retryTestTag: String? = null,
    onRetry: () -> Unit,
) {
    GitHubErrorBanner(
        message = message,
        retryAtEpochMillis = retryAtEpochMillis,
        retryEnabled = !loading,
        retryButtonTag = retryTestTag,
        onRetry = onRetry,
    )
}

@Composable
private fun LoadingPullRequests(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
