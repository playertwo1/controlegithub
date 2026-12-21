package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_COMMIT_PATCH_LENGTH = 20_000
private const val DETAIL_SHORT_SHA_LENGTH = 7

internal data class GitHubCommitDetailTarget(
    val owner: String,
    val name: String,
    val sha: String,
    val isOffline: Boolean = false,
    val isActive: Boolean = true,
)

internal data class GitHubCommitDetailCallbacks(
    val onBack: () -> Unit,
    val onSessionExpired: () -> Unit,
    val onOpenParent: ((String) -> Unit)? = null,
)

@Composable
internal fun GitHubCommitDetailScreen(
    client: GitHubHttpClient,
    accessToken: String,
    target: GitHubCommitDetailTarget,
    callbacks: GitHubCommitDetailCallbacks,
    modifier: Modifier = Modifier,
) {
    val appNavigator = LocalAppNavigator.current
    val offlineReconnect = LocalOfflineReconnect.current
    var result by remember(target.owner, target.name, target.sha) {
        mutableStateOf<GitHubCommitDetailResult?>(null)
    }
    var loading by remember(target.owner, target.name, target.sha) { mutableStateOf(false) }
    var refreshVersion by remember(target.owner, target.name, target.sha) { mutableIntStateOf(0) }

    BackHandler(enabled = target.isActive, onBack = callbacks.onBack)

    LaunchedEffect(target.owner, target.name, target.sha, accessToken, target.isOffline, refreshVersion) {
        if (target.isOffline) return@LaunchedEffect
        loading = true
        val loaded =
            withContext(Dispatchers.IO) {
                loadGitHubCommitDetail(client, accessToken, target.owner, target.name, target.sha)
            }
        loading = false
        if (loaded is GitHubCommitDetailResult.Unauthorized) {
            callbacks.onSessionExpired()
        } else {
            result = loaded
        }
    }

    val openParent = rememberCommitParentOpener(target, callbacks, appNavigator)

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AccessibleScreenHeader(
            title = "Commit",
            subtitle = "${target.owner}/${target.name} · ${target.sha.take(DETAIL_SHORT_SHA_LENGTH)}",
            onBack = callbacks.onBack,
            backContentDescription = "Voltar aos commits",
        ) {
            IconButton(onClick = { refreshVersion++ }, enabled = !loading && !target.isOffline) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar commit")
            }
        }
        CommitDetailBody(
            state = CommitDetailBodyState(result = result, loading = loading, isOffline = target.isOffline),
            onReconnect = offlineReconnect,
            onRetry = { refreshVersion++ },
            onOpenParent = openParent,
        )
    }
}

private data class CommitDetailBodyState(
    val result: GitHubCommitDetailResult?,
    val loading: Boolean,
    val isOffline: Boolean,
)

private fun rememberCommitParentOpener(
    target: GitHubCommitDetailTarget,
    callbacks: GitHubCommitDetailCallbacks,
    appNavigator: AppNavigator?,
): (String) -> Unit =
    { parentSha ->
        when {
            callbacks.onOpenParent != null -> {
                callbacks.onOpenParent.invoke(parentSha)
            }

            appNavigator != null -> {
                appNavigator.push(
                    AppRoute.RepositoryCommitDetail(
                        owner = target.owner,
                        name = target.name,
                        sha = parentSha,
                        isOffline = target.isOffline,
                    ),
                )
            }
        }
    }

@Composable
private fun CommitDetailBody(
    state: CommitDetailBodyState,
    onReconnect: (() -> Unit)?,
    onRetry: () -> Unit,
    onOpenParent: (String) -> Unit,
) {
    val result = state.result
    when {
        state.isOffline -> {
            AccessibleStatusBanner(
                text = "Modo offline: conexão necessária para carregar os detalhes do commit.",
                isError = true,
                actionLabel = if (onReconnect != null) "Reconectar" else null,
                actionTestTag = "offline_reconnect_button",
                onAction = onReconnect,
                modifier = Modifier.testTag("commit_detail_offline_banner"),
            )
        }

        state.loading && result == null -> {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text("Carregando detalhes do commit…")
            }
        }

        result is GitHubCommitDetailResult.RateLimited -> {
            GitHubErrorBanner(
                message = GitHubHttpError.RATE_LIMITED.userMessage,
                retryAtEpochMillis = result.retryAtEpochMillis,
                retryEnabled = !state.loading,
                onRetry = onRetry,
                modifier = Modifier.testTag("commit_detail_error_banner"),
                retryButtonTag = "commit_detail_retry_button",
            )
        }

        result is GitHubCommitDetailResult.Failed -> {
            GitHubErrorBanner(
                message = result.message,
                retryEnabled = !state.loading,
                onRetry = onRetry,
                modifier = Modifier.testTag("commit_detail_error_banner"),
                retryButtonTag = "commit_detail_retry_button",
            )
        }

        result is GitHubCommitDetailResult.Loaded -> {
            CommitDetailLoadedList(
                detail = result.detail,
                onOpenParent = onOpenParent,
            )
        }
    }
}

@Composable
private fun CommitDetailLoadedList(
    detail: GitHubCommitDetail,
    onOpenParent: (String) -> Unit,
) {
    var expandedFiles by remember(detail.sha) { mutableStateOf(emptySet<String>()) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("commit_detail_list"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "commit_header") {
            CommitHeaderCard(detail = detail, onOpenParent = onOpenParent)
        }
        item(key = "commit_stats") {
            CommitStatsCard(detail = detail)
        }
        if (detail.files.isEmpty()) {
            item(key = "commit_no_files") {
                Text(
                    text = "Nenhum arquivo alterado neste commit.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("commit_detail_no_files"),
                )
            }
        } else {
            item(key = "commit_files_heading") {
                AccessibleSectionHeading("Arquivos alterados", fontSize = 18.sp)
            }
            items(detail.files, key = { it.filename }) { file ->
                val expanded = file.filename in expandedFiles
                CommitFileCard(
                    file = file,
                    expanded = expanded,
                    onToggle = {
                        expandedFiles =
                            if (expanded) expandedFiles - file.filename else expandedFiles + file.filename
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommitHeaderCard(
    detail: GitHubCommitDetail,
    onOpenParent: (String) -> Unit,
) {
    val relativeTime = remember(detail.committedAt) { formatCommitRelativeTime(detail.committedAt) }
    val authorLine =
        if (relativeTime != null) "${detail.displayAuthor} · $relativeTime" else detail.displayAuthor
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().testTag("commit_detail_header_card"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = detail.headline,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.testTag("commit_detail_headline"),
            )
            detail.messageBody?.let { body ->
                Text(
                    text = body,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    modifier = Modifier.testTag("commit_detail_body"),
                )
            }
            Text(
                text = authorLine,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Text(
                        text = detail.shortSha,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                if (detail.verification?.verified == true) {
                    CommitVerifiedBadge(modifier = Modifier.testTag("commit_detail_verified_badge"))
                }
            }
            if (detail.parents.isNotEmpty()) {
                CommitParentLinks(parents = detail.parents, onOpenParent = onOpenParent)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommitParentLinks(
    parents: List<GitHubCommitParent>,
    onOpenParent: (String) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = if (parents.size == 1) "Commit pai:" else "Commits pais:",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.CenterVertically),
        )
        parents.forEach { parent ->
            TextButton(
                onClick = { onOpenParent(parent.sha) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.minTouchTargetHeight().testTag("commit_parent_${parent.shortSha}"),
            ) {
                Text(parent.shortSha, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CommitStatsCard(detail: GitHubCommitDetail) {
    val fileCount = detail.files.size
    val fileLabel = if (fileCount == 1) "1 arquivo alterado" else "$fileCount arquivos alterados"
    val additions = detail.stats?.additions ?: detail.files.sumOf { it.additions }
    val deletions = detail.stats?.deletions ?: detail.files.sumOf { it.deletions }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().testTag("commit_stats_summary"),
    ) {
        Text(
            text = "$fileLabel · +$additions · −$deletions",
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

@Composable
private fun CommitFileCard(
    file: GitHubCommitFile,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val visiblePatch = file.patch?.take(MAX_COMMIT_PATCH_LENGTH).orEmpty()
    val truncated = (file.patch?.length ?: 0) > MAX_COMMIT_PATCH_LENGTH
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().testTag("commit_file_${file.filename}"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .minTouchTargetHeight()
                        .expandableButton(expanded = expanded, onClick = onToggle),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = file.filename,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                )
                file.previousFilename?.let { previous ->
                    Text(
                        text = "Renomeado de $previous",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "${commitFileStatusLabel(file.status)} · +${file.additions} · −${file.deletions}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                if (!expanded) {
                    Text(
                        text =
                            if (file.patch.isNullOrEmpty()) {
                                "Toque para ver os detalhes do diff."
                            } else {
                                "Toque para abrir o diff."
                            },
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 13.sp,
                    )
                }
            }
            if (expanded) {
                CommitFileDiffBody(
                    hasPatch = !file.patch.isNullOrEmpty(),
                    visiblePatch = visiblePatch,
                    truncated = truncated,
                )
            }
        }
    }
}

@Composable
private fun CommitFileDiffBody(
    hasPatch: Boolean,
    visiblePatch: String,
    truncated: Boolean,
) {
    if (!hasPatch) {
        Text(
            text = "Diff não fornecido pelo GitHub (arquivo binário ou trecho indisponível/truncado).",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("commit_file_unavailable_diff"),
        )
    } else {
        UnifiedDiffBlock(patch = visiblePatch)
        if (truncated) {
            Text(
                text = "Trecho cortado localmente após 20.000 caracteres.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("commit_file_truncated_notice"),
            )
        }
    }
}

@Composable
internal fun CommitVerifiedBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier,
    ) {
        Text(
            text = "Verificado",
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}
