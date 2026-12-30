package com.playertwo.controlegithub

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val readingTimeFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
private val browserReasons =
    setOf(
        MergeReason.BEHIND,
        MergeReason.CONFLICT,
        MergeReason.DRAFT,
        MergeReason.RULES_UNREADABLE,
        MergeReason.UNEXPLAINED_BLOCK,
    )

@Stable
internal class MergeReadingState {
    var phase by mutableStateOf<MergeReadingPhase>(MergeReadingPhase.Loading)
        private set

    fun reset() {
        phase = MergeReadingPhase.Loading
    }

    suspend fun refresh(
        loader: MergeReadinessLoader,
        session: GitHubSession,
        pullRequest: GitHubPullRequest,
        isOffline: Boolean,
        onUnauthorized: () -> Unit,
    ) {
        reset()
        val login = session.user.login
        val repository = pullRequest.repository
        val number = pullRequest.number
        if (isOffline) {
            phase = MergeReadingPhase.Offline(loader.cached(login, repository, number))
            return
        }
        when (val result = loader.load(login, session.accessToken, repository, number)) {
            is MergeReadinessResult.Loaded -> {
                phase = MergeReadingPhase.Loaded(result.snapshot)
            }

            is MergeReadinessResult.Failed -> {
                val cached = loader.cached(login, repository, number)
                phase = MergeReadingPhase.Failed(result.error, result.retryAtEpochMillis, cached)
                if (result.error == GitHubHttpError.UNAUTHORIZED) onUnauthorized()
            }
        }
    }
}

/** Ações da folha; as nulas não aparecem. */
internal data class MergeReasonActions(
    val onRetry: () -> Unit,
    val onOpenBrowser: () -> Unit,
    val onOpenPullRequest: (() -> Unit)? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MergeReasonSheet(
    pullRequest: GitHubPullRequest,
    phase: MergeReadingPhase,
    summary: MergeSummary,
    actions: MergeReasonActions,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.testTag("merge_reason_sheet"),
    ) {
        MergeReasonContent(pullRequest, phase, summary, actions)
    }
}

@Composable
internal fun MergeReasonContent(
    pullRequest: GitHubPullRequest,
    phase: MergeReadingPhase,
    summary: MergeSummary,
    actions: MergeReasonActions,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val title = if (summary.conclusion == MergeConclusion.READY) "Pronto para integrar" else "Por que parou"
        Text(title, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.accessibleHeading())
        Text(
            "#${pullRequest.number} ${pullRequest.title}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        MergeReasonBody(phase, summary, actions)
    }
}

private val MergeReadingPhase.snapshot: MergeReadinessSnapshot?
    get() =
        when (this) {
            MergeReadingPhase.Loading -> null
            is MergeReadingPhase.Loaded -> snapshot
            is MergeReadingPhase.Offline -> cached
            is MergeReadingPhase.Failed -> cached
        }

@Composable
private fun MergeReasonBody(
    phase: MergeReadingPhase,
    summary: MergeSummary,
    actions: MergeReasonActions,
) {
    if (summary.conclusion == null) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.politeLiveRegion(),
        ) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(summary.message, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val rules =
        phase.snapshot
            ?.verdict
            ?.rules
            .orEmpty()
    // A leitura salva e a nova têm horas diferentes; reler com o mesmo resultado também mostra a avaliação.
    val cascade =
        rememberCascade(
            load = phase.snapshot?.fetchedAt ?: phase::class,
            isReady = true,
            pace = CascadePace(items = rules.size + 1, stepMillis = AppMotion.RULE_MILLIS),
            playsWhenReady = true,
        )
    MergeConclusionCard(
        conclusion = summary.conclusion,
        message = summary.message,
        modifier = Modifier.arriving(cascade, order = rules.size),
    )
    if (phase is MergeReadingPhase.Failed) {
        GitHubErrorBanner(
            message = phase.error.userMessage,
            retryAtEpochMillis = phase.retryAtEpochMillis,
            retryEnabled = true,
            onRetry = actions.onRetry,
            retryButtonTag = "merge_reason_retry",
        )
    }
    phase.snapshot?.let { snapshot ->
        if (snapshot.fromCache) MergeReadingTime(snapshot.fetchedAt)
        val background = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        Surface(shape = RoundedCornerShape(20.dp), color = background) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                rules.forEachIndexed { order, rule ->
                    MergeRuleRow(rule, Modifier.arriving(cascade, order))
                }
            }
        }
    }
    if (phase is MergeReadingPhase.Loaded) MergeReasonButtons(phase.snapshot.verdict, summary, actions)
}

@Composable
private fun MergeReadingTime(fetchedAt: Instant) {
    Text(
        "Última leitura salva: ${readingTimeFormat.format(fetchedAt.atZone(ZoneId.systemDefault()))}",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 13.sp,
        modifier = Modifier.testTag("merge_reason_time"),
    )
}

@Composable
private fun MergeConclusionCard(
    conclusion: MergeConclusion,
    message: String,
    modifier: Modifier = Modifier,
) {
    val color =
        when (conclusion) {
            MergeConclusion.READY -> LocalDiffColors.current.additionGutterForeground
            else -> MaterialTheme.colorScheme.tertiary
        }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, color.copy(alpha = 0.6f)),
        modifier = modifier.fillMaxWidth().testTag("merge_reason_conclusion").politeLiveRegion(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(conclusion.label, color = color, fontWeight = FontWeight.SemiBold)
            Text(message, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp)
        }
    }
}

@Composable
private fun MergeRuleOutcome.color(): Color =
    when (this) {
        MergeRuleOutcome.PASSED -> LocalDiffColors.current.additionGutterForeground
        MergeRuleOutcome.FAILED -> MaterialTheme.colorScheme.error
        MergeRuleOutcome.WAITING, MergeRuleOutcome.UNKNOWN -> MaterialTheme.colorScheme.tertiary
    }

private val MergeRuleOutcome.spoken: String
    get() =
        when (this) {
            MergeRuleOutcome.PASSED -> "Passou"
            MergeRuleOutcome.FAILED -> "Não passou"
            MergeRuleOutcome.WAITING -> "Aguardando"
            MergeRuleOutcome.UNKNOWN -> "Não confirmado"
        }

@Composable
private fun MergeRuleRow(
    result: MergeRuleResult,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .testTag("merge_rule_${result.rule.name.lowercase()}"),
    ) {
        Icon(
            if (result.outcome == MergeRuleOutcome.PASSED) AppIcons.CheckCircle else AppIcons.Warning,
            contentDescription = result.outcome.spoken,
            tint = result.outcome.color(),
            modifier = Modifier.size(20.dp),
        )
        Column {
            Text(result.rule.label, fontWeight = FontWeight.Medium)
            Text(result.message, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        }
    }
}

@Composable
private fun MergeReasonButtons(
    verdict: MergeVerdict,
    summary: MergeSummary,
    actions: MergeReasonActions,
) {
    actions.onOpenPullRequest?.let { open ->
        Button(onClick = open, modifier = Modifier.fillMaxWidth().testTag("merge_reason_open")) {
            Text("Abrir pull request")
        }
    }
    if (verdict.problems.any { it.reason in browserReasons }) {
        OutlinedButton(
            onClick = actions.onOpenBrowser,
            modifier = Modifier.fillMaxWidth().testTag("merge_reason_browser"),
        ) { Text("Abrir no navegador") }
    }
    if (summary.conclusion == MergeConclusion.UNCONFIRMED) {
        TextButton(
            onClick = actions.onRetry,
            modifier = Modifier.fillMaxWidth().testTag("merge_reason_retry"),
        ) { Text("Ler de novo") }
    }
}

internal fun openPullRequestInBrowser(
    context: Context,
    pullRequest: GitHubPullRequest,
) {
    val url = githubPullRequestBrowserUrl(pullRequest.repository, pullRequest.number) ?: return
    openExternalUriSafely(context, url)
}

/** Folha aberta pelo Painel de PRs: lê as regras só do PR escolhido. */
@Suppress("LongParameterList")
@Composable
internal fun MergeReasonHost(
    client: GitHubHttpClient,
    cacheStore: GitHubCacheStore?,
    session: GitHubSession,
    pullRequest: GitHubPullRequest,
    onOpenPullRequest: () -> Unit,
    onSessionExpired: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val loader = remember(client, cacheStore) { MergeReadinessLoader(client, cacheStore) }
    val state = remember(pullRequest.identity, session.accessToken) { MergeReadingState() }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(loader, state, session.isOffline, version) {
        state.refresh(loader, session, pullRequest, session.isOffline, onSessionExpired)
    }
    MergeReasonSheet(
        pullRequest = pullRequest,
        phase = state.phase,
        summary = summarizeMerge(state.phase),
        actions =
            MergeReasonActions(
                onRetry = { version++ },
                onOpenBrowser = { openPullRequestInBrowser(context, pullRequest) },
                onOpenPullRequest = onOpenPullRequest,
            ),
        onDismiss = onDismiss,
    )
}
