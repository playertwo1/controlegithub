package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

internal data class GitHubCommitsTarget(
    val owner: String,
    val name: String,
    val defaultBranch: String?,
    val isOffline: Boolean = false,
    val isActive: Boolean = true,
    val cacheStore: GitHubCacheStore? = null,
    val accountLogin: String? = null,
)

internal data class GitHubCommitsCallbacks(
    val onBack: () -> Unit,
    val onSessionExpired: () -> Unit,
    val onOpenCommit: ((String) -> Unit)? = null,
)

@Composable
internal fun GitHubCommitsScreen(
    client: GitHubHttpClient,
    accessToken: String,
    target: GitHubCommitsTarget,
    callbacks: GitHubCommitsCallbacks,
    modifier: Modifier = Modifier,
) {
    val appNavigator = LocalAppNavigator.current
    var inlineCommitStack by rememberSaveable(target.owner, target.name, target.defaultBranch) {
        mutableStateOf(emptyList<String>())
    }
    val topInlineSha = inlineCommitStack.lastOrNull()
    if (topInlineSha != null) {
        GitHubCommitDetailScreen(
            client = client,
            accessToken = accessToken,
            target =
                GitHubCommitDetailTarget(
                    owner = target.owner,
                    name = target.name,
                    sha = topInlineSha,
                    isOffline = target.isOffline,
                    isActive = target.isActive,
                ),
            callbacks =
                GitHubCommitDetailCallbacks(
                    onBack = { inlineCommitStack = inlineCommitStack.dropLast(1) },
                    onSessionExpired = callbacks.onSessionExpired,
                    onOpenParent = { parentSha -> inlineCommitStack = inlineCommitStack + parentSha },
                ),
            modifier = modifier,
        )
        return
    }

    val openCommit: (String) -> Unit = { sha ->
        when {
            callbacks.onOpenCommit != null -> {
                callbacks.onOpenCommit.invoke(sha)
            }

            appNavigator != null -> {
                appNavigator.push(
                    AppRoute.RepositoryCommitDetail(
                        owner = target.owner,
                        name = target.name,
                        sha = sha,
                        isOffline = target.isOffline,
                    ),
                )
            }

            else -> {
                inlineCommitStack = listOf(sha)
            }
        }
    }

    CommitsListScaffold(
        client = client,
        accessToken = accessToken,
        target = target,
        callbacks = callbacks.copy(onOpenCommit = openCommit),
        modifier = modifier,
    )
}

private data class CommitsRefState(
    val selectedRef: String?,
    val refs: List<String>,
    val refLoadFailed: Boolean,
    val onOpenPicker: () -> Unit,
    val onRetryRefs: () -> Unit,
)

@Composable
private fun CommitsListScaffold(
    client: GitHubHttpClient,
    accessToken: String,
    target: GitHubCommitsTarget,
    callbacks: GitHubCommitsCallbacks,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val refKey = listOf(target.owner, target.name, target.defaultBranch)
    var selectedRef by rememberSaveable(refKey) { mutableStateOf(target.defaultBranch) }
    var refs by remember(refKey) { mutableStateOf(listOfNotNull(target.defaultBranch)) }
    var refLoadFailed by remember(refKey) { mutableStateOf(false) }
    var refRetry by remember(refKey) { mutableIntStateOf(0) }
    var choosingRef by remember { mutableStateOf(false) }
    var refreshVersion by remember(target.owner, target.name, selectedRef) { mutableIntStateOf(0) }

    val (pager, pagedState) =
        rememberCommitsPagedState(client, accessToken, target, selectedRef, refreshVersion, callbacks.onSessionExpired)

    BackHandler(enabled = target.isActive, onBack = callbacks.onBack)
    CommitsEffects(
        client = client,
        accessToken = accessToken,
        target = target,
        pager = pager,
        pagedState = pagedState,
        refRetry = refRetry,
        onSessionExpired = callbacks.onSessionExpired,
        onRefsLoaded = { loaded ->
            refLoadFailed = loaded.partialFailure
            refs = loaded.refs
        },
    )
    CommitsScaffoldContent(
        target = target,
        refState = CommitsRefState(selectedRef, refs, refLoadFailed, { choosingRef = true }, { refRetry++ }),
        pagedState = pagedState,
        callbacks = callbacks,
        onRefresh = { refreshVersion++ },
        onRetryPage = { scope.launch { pagedState.loadNext() } },
        modifier = modifier,
    )
    if (choosingRef) {
        CommitRefPickerDialog(
            refs = refs,
            onSelect = { chosen ->
                choosingRef = false
                if (chosen != selectedRef) selectedRef = chosen
            },
            onDismiss = { choosingRef = false },
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun rememberCommitsPagedState(
    client: GitHubHttpClient,
    accessToken: String,
    target: GitHubCommitsTarget,
    selectedRef: String?,
    refreshVersion: Int,
    onSessionExpired: () -> Unit,
): Pair<GitHubCommitsPager, PagedListState<GitHubCommitsPager, GitHubCommitSummary>> {
    val pager =
        remember(client, accessToken, target, selectedRef, refreshVersion) {
            GitHubCommitsPager(
                client = client,
                accessToken = accessToken,
                query = GitHubCommitsQuery(target.owner, target.name, selectedRef),
                cacheStore = target.cacheStore,
                accountLogin = target.accountLogin,
            )
        }
    val pagedState =
        rememberPagedListState(
            pager = pager,
            loadPage = { it.loadNext() },
            cancelPager = { it.cancel() },
            stateKey = listOf(target.owner, target.name, selectedRef, refreshVersion),
            config =
                PagedListConfig(
                    preserveItemsOnError = true,
                    unauthorizedOnceKey = accessToken,
                    hooks = PagedListHooks(onUnauthorized = onSessionExpired),
                ),
        )
    return pager to pagedState
}

@Suppress("LongParameterList")
@Composable
private fun CommitsEffects(
    client: GitHubHttpClient,
    accessToken: String,
    target: GitHubCommitsTarget,
    pager: GitHubCommitsPager,
    pagedState: PagedListState<GitHubCommitsPager, GitHubCommitSummary>,
    refRetry: Int,
    onSessionExpired: () -> Unit,
    onRefsLoaded: (CodeRefsLoad.Loaded) -> Unit,
) {
    LaunchedEffect(target.owner, target.name, target.defaultBranch, accessToken, target.isOffline, refRetry) {
        val baseRef = target.defaultBranch?.takeIf(String::isNotBlank)
        if (!target.isOffline && baseRef != null) {
            when (val loaded = loadRepositoryRefs(client, accessToken, target.owner, target.name, baseRef)) {
                CodeRefsLoad.Unauthorized -> onSessionExpired()
                is CodeRefsLoad.Loaded -> onRefsLoaded(loaded)
            }
        }
    }
    LaunchedEffect(pager, target.isOffline) {
        if (!target.isOffline) {
            pagedState.loadInitialIfNeeded()
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun CommitsScaffoldContent(
    target: GitHubCommitsTarget,
    refState: CommitsRefState,
    pagedState: PagedListState<GitHubCommitsPager, GitHubCommitSummary>,
    callbacks: GitHubCommitsCallbacks,
    onRefresh: () -> Unit,
    onRetryPage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val offlineReconnect = LocalOfflineReconnect.current
    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AccessibleScreenHeader(
            title = "Commits",
            subtitle = "${target.owner}/${target.name}",
            onBack = callbacks.onBack,
            backContentDescription = "Voltar ao repositório",
        ) {
            TextButton(
                onClick = refState.onOpenPicker,
                enabled = refState.refs.isNotEmpty() && !target.isOffline,
                modifier = Modifier.minTouchTargetHeight().testTag("commits_ref_button"),
            ) {
                Text(refState.selectedRef ?: "Padrão", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onRefresh, enabled = !pagedState.loading && !target.isOffline) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar commits")
            }
        }
        if (!target.isOffline && refState.refLoadFailed) {
            AccessibleStatusBanner(
                text = "Não foi possível carregar branches e tags.",
                isError = true,
                actionLabel = "Tentar novamente",
                actionTestTag = "commits_refs_retry_button",
                onAction = refState.onRetryRefs,
                modifier = Modifier.testTag("commits_refs_error_banner"),
            )
        }
        CommitsBody(
            state = pagedState,
            isOffline = target.isOffline,
            onReconnect = offlineReconnect,
            onRetry = onRetryPage,
            onOpenCommit = callbacks.onOpenCommit ?: {},
        )
    }
}

@Composable
private fun CommitsBody(
    state: PagedListState<GitHubCommitsPager, GitHubCommitSummary>,
    isOffline: Boolean,
    onReconnect: (() -> Unit)?,
    onRetry: () -> Unit,
    onOpenCommit: (String) -> Unit,
) {
    when {
        isOffline -> {
            AccessibleStatusBanner(
                text = "Modo offline: conexão necessária para carregar os commits.",
                isError = true,
                actionLabel = if (onReconnect != null) "Reconectar" else null,
                actionTestTag = "offline_reconnect_button",
                onAction = onReconnect,
                modifier = Modifier.testTag("commits_offline_banner"),
            )
        }

        state.loading && state.items.isEmpty() -> {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text("Carregando commits…")
            }
        }

        state.errorMessage != null && state.items.isEmpty() -> {
            GitHubErrorBanner(
                message = state.errorMessage.orEmpty(),
                retryAtEpochMillis = state.retryAt,
                retryEnabled = !state.loading,
                onRetry = onRetry,
                modifier = Modifier.testTag("commits_error_banner"),
                retryButtonTag = "commits_retry_button",
            )
        }

        state.loaded && state.items.isEmpty() -> {
            AccessibleStatusBanner(
                text = "Este repositório ainda não tem commits nesta branch.",
                modifier = Modifier.testTag("commits_empty_state"),
            )
        }

        else -> {
            CommitsList(
                state = state,
                onReconnect = onReconnect,
                onRetry = onRetry,
                onOpenCommit = onOpenCommit,
            )
        }
    }
}

@Composable
private fun CommitsList(
    state: PagedListState<GitHubCommitsPager, GitHubCommitSummary>,
    onReconnect: (() -> Unit)?,
    onRetry: () -> Unit,
    onOpenCommit: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("commits_list"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        if (state.isOfflineCache) {
            item(key = "commits_offline_cache_badge") {
                OfflineCacheBadge(
                    cachedAtMillis = state.cachedAtMillis,
                    onReconnect = onReconnect,
                )
            }
        }
        items(state.items, key = { it.sha }) { commit ->
            CommitSummaryCard(
                commit = commit,
                onClick = { onOpenCommit(commit.sha) },
            )
        }
        if (state.errorMessage != null) {
            item(key = "commits_inline_error") {
                GitHubErrorBanner(
                    message = state.errorMessage.orEmpty(),
                    retryAtEpochMillis = state.retryAt,
                    retryEnabled = !state.loading,
                    onRetry = onRetry,
                    modifier = Modifier.testTag("commits_error_banner"),
                    retryButtonTag = "commits_retry_button",
                )
            }
        }
        if (state.hasNext) {
            item(key = "commits_load_more") {
                PagedLoadMoreButton(
                    label = "Carregar mais commits",
                    loading = state.loading,
                    onClick = onRetry,
                    modifier = Modifier.minTouchTargetHeight().testTag("commits_load_more_button"),
                )
            }
        }
    }
}

@Composable
private fun CommitSummaryCard(
    commit: GitHubCommitSummary,
    onClick: () -> Unit,
) {
    val relativeTime = remember(commit.committedAt) { formatCommitRelativeTime(commit.committedAt) }
    val subtitle =
        if (relativeTime != null) "${commit.displayAuthor} · $relativeTime" else commit.displayAuthor
    AccessibleClickableCard(
        onClick = onClick,
        modifier = Modifier.testTag("commit_row_${commit.shortSha}"),
    ) {
        Text(
            text = commit.headline,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
            ) {
                Text(
                    text = commit.shortSha,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (commit.verification?.verified == true) {
                CommitVerifiedBadge(modifier = Modifier.testTag("commit_verified_badge_${commit.shortSha}"))
            }
        }
    }
}

@Composable
private fun CommitRefPickerDialog(
    refs: List<String>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Branch ou tag") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                refs.forEach { item ->
                    TextButton(
                        onClick = { onSelect(item) },
                        modifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag("commits_ref_$item"),
                    ) {
                        Text(item)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Fechar") }
        },
    )
}
