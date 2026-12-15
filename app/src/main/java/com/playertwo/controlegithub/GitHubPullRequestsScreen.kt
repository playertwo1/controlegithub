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
    var refreshVersion by rememberSaveable(session?.user?.login) { mutableIntStateOf(0) }
    val pager =
        remember(client, session?.accessToken, selectedFilter, refreshVersion, cacheStore) {
            session?.let {
                GitHubPullRequestPager(
                    client = client,
                    accessToken = it.accessToken,
                    filter = selectedFilter,
                    cacheStore = cacheStore,
                    accountLogin = it.user.login,
                )
            }
        }
    val scope = rememberCoroutineScope()
    var pullRequests by remember(client, session?.user?.login, selectedFilter) { mutableStateOf(emptyList<GitHubPullRequest>()) }
    var hasNext by remember(pager) { mutableStateOf(false) }
    var loaded by remember(pager) { mutableStateOf(false) }
    var loading by remember(pager) { mutableStateOf(false) }
    var isOfflineCache by remember(client, session?.user?.login, selectedFilter) { mutableStateOf(false) }
    var cachedAtMillis by remember(client, session?.user?.login, selectedFilter) { mutableStateOf<Long?>(null) }
    var errorMessage by remember(pager) { mutableStateOf<String?>(null) }
    var retryAt by remember(pager) { mutableStateOf<Long?>(null) }
    var incomplete by remember(pager) { mutableStateOf(false) }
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

    suspend fun loadNextPage() {
        val activePager = pager ?: return
        if (loading || (loaded && !hasNext && errorMessage == null)) return
        loading = true
        errorMessage = null
        retryAt = null
        try {
            val result = withContext(Dispatchers.IO) { activePager.loadNext() }
            withContext(Dispatchers.Main.immediate) {
                when (result) {
                    is GitHubPullRequestPageResult.Loaded -> {
                        pullRequests = result.page.items
                        hasNext = result.page.hasNext
                        incomplete = result.page.incomplete || result.page.totalCount >= 1_000
                        loaded = true
                        isOfflineCache = result.page.isOfflineCache
                        cachedAtMillis = result.page.cachedAtMillis
                    }

                    is GitHubPullRequestPageResult.RateLimited -> {
                        if (result.page.items.isNotEmpty() || pullRequests.isEmpty()) {
                            pullRequests = result.page.items
                        }
                        incomplete = result.page.incomplete || result.page.totalCount >= 1_000
                        retryAt = result.retryAtEpochMillis
                        errorMessage = GitHubHttpError.RATE_LIMITED.userMessage
                    }

                    is GitHubPullRequestPageResult.Failed -> {
                        if (result.page.items.isNotEmpty() || pullRequests.isEmpty()) {
                            pullRequests = result.page.items
                        }
                        incomplete = result.page.incomplete || result.page.totalCount >= 1_000
                        errorMessage = result.message
                        if (result.error == GitHubHttpError.UNAUTHORIZED && session != null) onSessionExpired(session)
                    }
                }
            }
        } finally {
            withContext(Dispatchers.Main.immediate) { loading = false }
        }
    }

    LaunchedEffect(pager, sessionRestoring) {
        if (pager != null && !sessionRestoring) loadNextPage()
    }
    DisposableEffect(pager) { onDispose { pager?.cancel() } }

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
                if (incomplete) {
                    item(key = "pull-requests-incomplete") {
                        Text(
                            "A busca do GitHub retornou resultados parciais ou atingiu o limite de 1.000 itens.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                item(key = "pull-requests-loading") {
                    if (loading && pullRequests.isEmpty()) LoadingPullRequests("Carregando pull requests…")
                }
                item(key = "pull-requests-error") {
                    errorMessage?.let { message ->
                        GitHubErrorBanner(
                            message = message,
                            retryAtEpochMillis = retryAt,
                            retryEnabled = !loading,
                            onRetry = { scope.launch { loadNextPage() } },
                        )
                    }
                }
                item(key = "pull-requests-empty") {
                    if (loaded && pullRequests.isEmpty() && errorMessage == null) {
                        Text("Nenhum pull request encontrado com este filtro.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(pullRequests, key = GitHubPullRequest::identity) { pullRequest ->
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
                        TextButton(onClick = { scope.launch { loadNextPage() } }, enabled = !loading, modifier = Modifier.fillMaxWidth()) {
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
) {
    var refreshVersion by remember(pullRequest.identity, session.accessToken) { mutableIntStateOf(0) }
    val loader =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion) {
            GitHubPullRequestLoader(client, session.accessToken)
        }
    val commentsPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion) {
            GitHubPullRequestCommentPager(client, session.accessToken, pullRequest)
        }
    val reviewsPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion) {
            GitHubPullRequestReviewPager(client, session.accessToken, pullRequest)
        }
    var detail by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<GitHubPullRequestDetailResult?>(null) }
    var loadingDetail by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var comments by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(emptyList<GitHubPullRequestComment>()) }
    var commentsLoaded by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var hasMoreComments by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var loadingComments by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var commentsError by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }
    var commentsRetryAt by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<Long?>(null) }
    var newCommentText by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var commentSubmitting by remember { mutableStateOf(false) }
    var commentError by remember { mutableStateOf<String?>(null) }
    var commentFieldError by remember { mutableStateOf<String?>(null) }
    val drafts = LocalMarkdownDraftStore.current
    val commentDraftKey = markdownDraftKey(session.user.login, pullRequest.repository, "pr-${pullRequest.number}-comment")
    val reviewDraftKey = markdownDraftKey(session.user.login, pullRequest.repository, "pr-${pullRequest.number}-review")
    val mentionParticipants =
        buildList {
            pullRequest.author?.let(::add)
            addAll(comments.mapNotNull(GitHubPullRequestComment::author))
        }
    val mentions =
        rememberMentionLogins(
            client = client,
            accessToken = session.accessToken,
            accountLogin = session.user.login,
            repository = pullRequest.repository,
            participants = mentionParticipants,
            enabled = !isOffline,
            onUnauthorized = { onSessionExpired(session) },
        )
    var reviews by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(emptyList<GitHubPullRequestReview>()) }
    var reviewsLoaded by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var hasMoreReviews by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var loadingReviews by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var reviewsError by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }
    var reviewsRetryAt by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<Long?>(null) }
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
    var showMergeDialog by remember { mutableStateOf(false) }
    var selectedMergeMethod by rememberSaveable(pullRequest.identity, session.accessToken) {
        mutableStateOf(PullRequestMergeMethod.MERGE)
    }
    var mergeCommitTitle by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var mergeCommitMessage by rememberSaveable(pullRequest.identity, session.accessToken) { mutableStateOf("") }
    var pendingStateChange by remember { mutableStateOf<GitHubPullRequestState?>(null) }
    var prActionError by remember(pullRequest.identity, session.accessToken, refreshVersion) {
        mutableStateOf<String?>(null)
    }
    val prMutationInFlight = commentSubmitting || reviewSubmitting || mergeSubmitting || stateChanging
    var sessionExpiryReported by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val filesPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion) {
            GitHubPullRequestFilesPager(client, session.accessToken, pullRequest)
        }
    val headSha = (detail as? GitHubPullRequestDetailResult.Loaded)?.detail?.headSha
    val checkPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, headSha) {
            headSha?.let { GitHubPullRequestCheckPager(client, session.accessToken, pullRequest, it) }
        }
    val statusPager =
        remember(client, session.accessToken, pullRequest.identity, refreshVersion, headSha) {
            headSha?.let { GitHubCommitStatusPager(client, session.accessToken, pullRequest, it) }
        }
    var files by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(emptyList<GitHubPullRequestFile>()) }
    var filesLoaded by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var hasMoreFiles by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var filesLimited by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var loadingFiles by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var filesError by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }
    var filesRetryAt by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<Long?>(null) }
    var expandedFiles by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(emptySet<String>()) }
    var checks by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(emptyList<GitHubPullRequestCheck>()) }
    var checksLoaded by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var hasMoreChecks by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var checksLimited by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var loadingChecks by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var checksError by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }
    var checksRetryAt by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<Long?>(null) }
    var statuses by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(emptyList<GitHubCommitStatus>()) }
    var statusLoaded by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var hasMoreStatuses by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var statusesLimited by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var loadingStatuses by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var statusesError by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }
    var statusesRetryAt by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<Long?>(null) }
    var combinedStatus by remember(pullRequest.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }

    fun reportSessionExpiredOnce() {
        if (!sessionExpiryReported) {
            sessionExpiryReported = true
            onSessionExpired(session)
        }
    }

    suspend fun loadComments() {
        if (loadingComments || (commentsLoaded && !hasMoreComments && commentsError == null)) return
        loadingComments = true
        commentsError = null
        commentsRetryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { commentsPager.loadNext() }) {
                is GitHubPageResult.Loaded -> {
                    comments = result.items
                    hasMoreComments = result.hasNext
                    commentsLoaded = true
                }

                is GitHubPageResult.RateLimited -> {
                    comments = result.items
                    commentsRetryAt = result.retryAtEpochMillis
                    commentsError = GitHubHttpError.RATE_LIMITED.userMessage
                }

                is GitHubPageResult.Failed -> {
                    comments = result.items
                    commentsError = result.message
                    if (result.error == GitHubHttpError.UNAUTHORIZED) reportSessionExpiredOnce()
                }
            }
        } finally {
            loadingComments = false
        }
    }

    suspend fun loadReviews() {
        if (loadingReviews || (reviewsLoaded && !hasMoreReviews && reviewsError == null)) return
        loadingReviews = true
        reviewsError = null
        reviewsRetryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { reviewsPager.loadNext() }) {
                is GitHubPageResult.Loaded -> {
                    reviews = result.items
                    hasMoreReviews = result.hasNext
                    reviewsLoaded = true
                }

                is GitHubPageResult.RateLimited -> {
                    reviews = result.items
                    reviewsRetryAt = result.retryAtEpochMillis
                    reviewsError = GitHubHttpError.RATE_LIMITED.userMessage
                }

                is GitHubPageResult.Failed -> {
                    reviews = result.items
                    reviewsError = result.message
                    if (result.error == GitHubHttpError.UNAUTHORIZED) reportSessionExpiredOnce()
                }
            }
        } finally {
            loadingReviews = false
        }
    }

    suspend fun loadFiles() {
        if (loadingFiles || (filesLoaded && !hasMoreFiles && filesError == null)) return
        loadingFiles = true
        filesError = null
        filesRetryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { filesPager.loadNext() }) {
                is GitHubPullRequestFilesPageResult.Loaded -> {
                    files = result.page.files
                    hasMoreFiles = result.page.hasNext
                    filesLimited = result.page.limited
                    filesLoaded = true
                }

                is GitHubPullRequestFilesPageResult.RateLimited -> {
                    files = result.items
                    filesRetryAt = result.retryAtEpochMillis
                    filesError = GitHubHttpError.RATE_LIMITED.userMessage
                }

                is GitHubPullRequestFilesPageResult.Failed -> {
                    files = result.items
                    filesError = result.message
                    if (result.error == GitHubHttpError.UNAUTHORIZED) reportSessionExpiredOnce()
                }
            }
        } finally {
            loadingFiles = false
        }
    }

    suspend fun loadChecks() {
        val pager = checkPager ?: return
        if (loadingChecks || (checksLoaded && !hasMoreChecks && checksError == null)) return
        loadingChecks = true
        checksError = null
        checksRetryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { pager.loadNext() }) {
                is GitHubLimitedPageResult.Loaded -> {
                    checks = result.page.items
                    hasMoreChecks = result.page.hasNext
                    checksLimited = result.page.limited
                    checksLoaded = true
                }

                is GitHubLimitedPageResult.RateLimited -> {
                    checks = result.items
                    checksRetryAt = result.retryAtEpochMillis
                    checksError = GitHubHttpError.RATE_LIMITED.userMessage
                }

                is GitHubLimitedPageResult.Failed -> {
                    checks = result.items
                    checksError = result.message
                    if (result.error == GitHubHttpError.UNAUTHORIZED) reportSessionExpiredOnce()
                }
            }
        } finally {
            loadingChecks = false
        }
    }

    suspend fun loadStatuses() {
        val pager = statusPager ?: return
        if (loadingStatuses || (statusLoaded && !hasMoreStatuses && statusesError == null)) return
        loadingStatuses = true
        statusesError = null
        statusesRetryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { pager.loadNext() }) {
                is GitHubLimitedPageResult.Loaded -> {
                    statuses = result.page.items
                    hasMoreStatuses = result.page.hasNext
                    statusesLimited = result.page.limited
                    statusLoaded = true
                    combinedStatus = pager.summaryState
                }

                is GitHubLimitedPageResult.RateLimited -> {
                    statuses = result.items
                    statusesRetryAt = result.retryAtEpochMillis
                    statusesError = GitHubHttpError.RATE_LIMITED.userMessage
                }

                is GitHubLimitedPageResult.Failed -> {
                    statuses = result.items
                    statusesError = result.message
                    if (result.error == GitHubHttpError.UNAUTHORIZED) reportSessionExpiredOnce()
                }
            }
        } finally {
            loadingStatuses = false
        }
    }

    BackHandler(enabled = isActive, onBack = {
        if (prMutationInFlight) return@BackHandler
        onBack()
    })
    LaunchedEffect(loader, pullRequest.identity, refreshVersion) {
        loadingDetail = true
        val result = withContext(Dispatchers.IO) { loader.load(pullRequest) }
        detail = result
        if ((result as? GitHubPullRequestDetailResult.Failed)?.error == GitHubHttpError.UNAUTHORIZED) {
            reportSessionExpiredOnce()
        }
        loadingDetail = false
    }
    LaunchedEffect(detail, commentsPager, reviewsPager) {
        if (detail is GitHubPullRequestDetailResult.Loaded) {
            launch { loadComments() }
            launch { loadReviews() }
            launch { loadFiles() }
            launch { loadChecks() }
            launch { loadStatuses() }
        }
    }
    DisposableEffect(filesPager) { onDispose { filesPager.cancel() } }
    DisposableEffect(checkPager) { onDispose { checkPager?.cancel() } }
    DisposableEffect(statusPager) { onDispose { statusPager?.cancel() } }
    DisposableEffect(commentsPager) { onDispose { commentsPager.cancel() } }
    DisposableEffect(reviewsPager) { onDispose { reviewsPager.cancel() } }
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
                IconButton(onClick = onBack, enabled = !prMutationInFlight) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Voltar aos pull requests")
                }
                Spacer(Modifier.weight(1f))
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
                item(key = "pr_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            value.title,
                            fontSize = 26.sp,
                            lineHeight = 32.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.accessibleHeading(),
                        )
                        Text("${value.repository} · #${value.number} · ${value.state.label}", color = MaterialTheme.colorScheme.primary)
                        Text("Por ${value.author?.let { "@$it" } ?: "autor indisponível"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (value.labels.isNotEmpty()) Text(value.labels.joinToString(" · "), color = MaterialTheme.colorScheme.secondary)
                        PullRequestHeaderActions(
                            detail = value,
                            uiState =
                                PullRequestActionUiState(
                                    isOffline = isOffline,
                                    mutationInFlight = prMutationInFlight,
                                    mergeSubmitting = mergeSubmitting,
                                    stateChanging = stateChanging,
                                    combinedStatus = combinedStatus,
                                    actionError = prActionError,
                                ),
                            onMergeClick = {
                                prActionError = null
                                showMergeDialog = true
                            },
                            onStateChangeClick = { targetState ->
                                prActionError = null
                                pendingStateChange = targetState
                            },
                        )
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
                                    if (isOffline) {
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
                                                    isOffline = isOffline,
                                                )
                                            }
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
                                                    mergePullRequestErrorMessage(result.error, result.statusCode)
                                                if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                    reportSessionExpiredOnce()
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
                                    if (isOffline) {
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
                                                    isOffline = isOffline,
                                                )
                                            }
                                        stateChanging = false
                                        when (result) {
                                            is MutatePullRequestStateResult.Success -> {
                                                detail = GitHubPullRequestDetailResult.Loaded(result.detail)
                                            }

                                            MutatePullRequestStateResult.Offline -> {
                                                prActionError =
                                                    "Não é possível alterar o estado do pull request no modo offline."
                                            }

                                            is MutatePullRequestStateResult.Failure -> {
                                                prActionError =
                                                    updatePullRequestStateErrorMessage(result.error, result.statusCode)
                                                if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                    reportSessionExpiredOnce()
                                                }
                                            }
                                        }
                                    }
                                },
                            )
                        }
                        AccessibleSectionHeading("Origem")
                        Text("${value.headRepository ?: "repositório indisponível"}:${value.headBranch}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AccessibleSectionHeading("Destino")
                        Text("${value.baseRepository}:${value.baseBranch}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        AccessibleSectionHeading("Descrição")
                        GitHubMarkdownContent(value.body?.takeIf(String::isNotBlank) ?: "Sem descrição.")
                    }
                }
                item(key = "pr_files_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccessibleSectionHeading("Arquivos alterados · ${files.size}")
                        if (!filesLoaded && loadingFiles) LoadingPullRequests("Carregando arquivos…")
                        if (filesLoaded && files.isEmpty() && filesError == null) Text("Este pull request não informa arquivos alterados.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(files, key = { index, file -> "pr_file_${file.filename}_$index" }) { _, file ->
                    PullRequestFileCard(file, expandedFiles.contains(file.filename)) {
                        expandedFiles = if (expandedFiles.contains(file.filename)) expandedFiles - file.filename else expandedFiles + file.filename
                    }
                }
                if (filesLimited) {
                    item(key = "pr_files_limited") {
                        Text("O GitHub limitou a lista de arquivos exibida a 3.000 itens.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                filesError?.let { error ->
                    item(key = "pr_files_error") {
                        PullRequestLoadError(error, loadingFiles, filesRetryAt) { scope.launch { loadFiles() } }
                    }
                }
                if (hasMoreFiles && filesError == null) {
                    item(key = "pr_files_more") {
                        TextButton(onClick = { scope.launch { loadFiles() } }, enabled = !loadingFiles, modifier = Modifier.fillMaxWidth()) {
                            if (loadingFiles) CircularProgressIndicator(strokeWidth = 2.dp) else Text("Carregar mais arquivos")
                        }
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
                        PullRequestLoadError(error, loadingChecks, checksRetryAt) { scope.launch { loadChecks() } }
                    }
                }
                if (hasMoreChecks && checksError == null) {
                    item(key = "pr_checks_more") {
                        TextButton(onClick = { scope.launch { loadChecks() } }, enabled = !loadingChecks) { Text("Carregar mais verificações") }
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
                        PullRequestLoadError(error, loadingStatuses, statusesRetryAt, "pull-request-statuses-retry") { scope.launch { loadStatuses() } }
                    }
                }
                if (hasMoreStatuses && statusesError == null) {
                    item(key = "pr_statuses_more") {
                        TextButton(onClick = { scope.launch { loadStatuses() } }, enabled = !loadingStatuses) { Text("Carregar mais status") }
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
                itemsIndexed(comments, key = { index, comment -> "pr_comment_${comment.id}_$index" }) { _, comment ->
                    PullRequestCommentCard(comment)
                }
                commentsError?.let { message ->
                    item(key = "pr_comments_error") {
                        PullRequestLoadError(message, loadingComments, commentsRetryAt) { scope.launch { loadComments() } }
                    }
                }
                if (hasMoreComments && commentsError == null) {
                    item(key = "pr_comments_more") {
                        TextButton(onClick = { scope.launch { loadComments() } }, enabled = !loadingComments, modifier = Modifier.fillMaxWidth()) {
                            if (loadingComments) CircularProgressIndicator(strokeWidth = 2.dp) else Text("Carregar mais comentários")
                        }
                    }
                }

                if (isOffline) {
                    item(key = "pr_comment_offline") {
                        AccessibleStatusBanner(
                            text = "Modo offline: Conexão necessária para comentar em pull requests.",
                            isError = true,
                            modifier = Modifier.testTag("pr_comment_offline_banner"),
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
                                enabled = !commentSubmitting,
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
                                    val trimmed = newCommentText.trim()
                                    if (trimmed.isEmpty()) {
                                        commentFieldError = "O comentário não pode ficar em branco."
                                        return@Button
                                    }
                                    if (isOffline) {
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
                                                    isOffline = isOffline,
                                                )
                                            }
                                        when (result) {
                                            is CreatePullRequestCommentResult.Success -> {
                                                deleteMarkdownDraft(drafts, commentDraftKey)
                                                comments = comments + result.comment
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
                                enabled = !commentSubmitting,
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
                        PullRequestLoadError(message, loadingReviews, reviewsRetryAt) { scope.launch { loadReviews() } }
                    }
                }
                if (hasMoreReviews && reviewsError == null) {
                    item(key = "pr_reviews_more") {
                        TextButton(onClick = { scope.launch { loadReviews() } }, enabled = !loadingReviews, modifier = Modifier.fillMaxWidth()) {
                            if (loadingReviews) CircularProgressIndicator(strokeWidth = 2.dp) else Text("Carregar mais revisões")
                        }
                    }
                }

                item(key = "pr_review_editor") {
                    val isAuthor = session.user.login.equals(value.author, ignoreCase = true)
                    LaunchedEffect(isAuthor) {
                        if (isAuthor && reviewEvent != PullRequestReviewEvent.COMMENT) {
                            reviewEvent = PullRequestReviewEvent.COMMENT
                        }
                    }
                    if (isOffline) {
                        AccessibleStatusBanner(
                            text = "Modo offline: Conexão necessária para enviar revisões de pull request.",
                            isError = true,
                            modifier = Modifier.testTag("pr_review_offline_banner"),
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
                                            if (!reviewSubmitting && !forbiddenForAuthor) {
                                                reviewEvent = eventChoice
                                                reviewFieldError = null
                                                reviewError = null
                                            }
                                        },
                                        label = { Text(eventChoice.label) },
                                        enabled = !reviewSubmitting && !forbiddenForAuthor,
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
                                enabled = !reviewSubmitting,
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
                                        if (reviewSubmitting) return@Button
                                        val trimmed = reviewBodyText.trim()
                                        if (reviewEvent == PullRequestReviewEvent.REQUEST_CHANGES && trimmed.isEmpty()) {
                                            reviewFieldError = "É obrigatório justificar as alterações solicitadas."
                                            return@Button
                                        }
                                        if (isOffline) {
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
                                                        isOffline = isOffline,
                                                    )
                                                }
                                            when (result) {
                                                is SubmitPullRequestReviewResult.Success -> {
                                                    deleteMarkdownDraft(drafts, reviewDraftKey)
                                                    reviews = reviews + result.review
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
                                    enabled = !reviewSubmitting,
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
}

@Composable
private fun PullRequestCommentCard(comment: GitHubPullRequestComment) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(comment.author?.let { "@$it" } ?: "Autor indisponível", fontWeight = FontWeight.SemiBold)
            GitHubMarkdownContent(comment.body?.takeIf(String::isNotBlank) ?: "Comentário sem texto.")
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

@Composable
internal fun PullRequestFileCard(
    file: GitHubPullRequestFile,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().expandableButton(expanded = expanded, onClick = onToggle),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(file.filename, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
            Text("${fileStatusLabel(file.status)} · +${file.additions} · −${file.deletions}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (expanded) {
                if (file.patch.isNullOrEmpty()) {
                    Text("Diff não fornecido pelo GitHub (arquivo binário ou trecho indisponível/truncado).", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    val truncated = file.patch.length > MAX_VISIBLE_PATCH_LENGTH
                    UnifiedDiffBlock(patch = file.patch.take(MAX_VISIBLE_PATCH_LENGTH))
                    if (truncated) Text("Trecho cortado localmente após 20.000 caracteres.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                Text("Toque para ${if (file.patch.isNullOrEmpty()) "ver os detalhes do diff" else "abrir o diff"}.", color = MaterialTheme.colorScheme.primary)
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
