package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val queueTimeFormat = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

/** Os dois lados do Painel de PRs. */
internal enum class PullDashboardSide(
    val label: String,
) {
    PANEL("Painel"),
    AUTOPILOT("Autopilot"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PullDashboardSidePicker(
    selected: PullDashboardSide,
    onSelect: (PullDashboardSide) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PullDashboardSide.entries.forEach { side ->
            FilterChip(
                selected = side == selected,
                onClick = { onSelect(side) },
                label = { Text(side.label) },
                modifier = Modifier.minTouchTargetHeight().testTag("pull_dashboard_side_${side.name.lowercase()}"),
            )
        }
    }
}

/** O que a aba mostra agora. */
internal data class AutopilotView(
    val snapshot: PullDashboardSnapshot,
    val queues: List<MergeQueue>,
    val entries: Map<MergeQueue, List<QueueEntry>>,
    val failure: MergeReadingPhase.Failed?,
)

/** Lê as regras dos PRs da fila enquanto a aba está aberta e monta o que ela mostra. */
@Composable
internal fun rememberAutopilotView(
    state: PullDashboardState,
    repository: String?,
    readings: AutopilotReadings?,
    isOffline: Boolean,
    isActive: Boolean,
): AutopilotView? {
    val snapshot = state.snapshot ?: return null
    val queues = remember(snapshot, repository) { snapshot.mergeQueues(repository) }
    if (readings != null) {
        LaunchedEffect(readings, snapshot, queues, isOffline, state.loading, isActive) {
            if (!state.loading && isActive) readings.read(snapshot, queues, isOffline)
        }
    }
    // Uma leitura em andamento, salva ou parcial não serve para dizer quem é o próximo.
    val isCurrent = !isOffline && !state.loading && !state.fromCache && state.failure == null
    val isComplete = !snapshot.isPartial && snapshot.hasAllBranches && readings?.failure == null
    val read = readings?.takeIf { it.isFor(snapshot, isOffline) }?.readings.orEmpty()
    return AutopilotView(
        snapshot = snapshot,
        queues = queues,
        entries = queues.associateWith { resolveMergeQueue(it, read, trusted = isCurrent && isComplete) },
        failure = readings?.failure,
    )
}

internal fun LazyListScope.autopilotQueues(
    view: AutopilotView,
    actions: PullDashboardActions,
    repositoryPicker: @Composable () -> Unit,
) {
    item(key = "autopilot:intro") { AutopilotIntro(view, actions.onRefresh, repositoryPicker) }
    val pulls = view.snapshot.items.associateBy { it.pullRequest.identity }
    view.queues.forEach { queue ->
        val queueKey = "autopilot:${queue.repository}:${queue.baseBranch}"
        item(key = queueKey) { AutopilotQueueHeader(queue) }
        items(view.entries.getValue(queue), key = { "$queueKey:${it.slot.candidate.number}" }) { entry ->
            val pullRequest = pulls.getValue(entry.slot.candidate.id).pullRequest
            AutopilotQueueCard(
                title = pullRequest.title,
                entry = entry,
                onShowReasons = { actions.onShowReasons(pullRequest) },
                onAct = { actions.onQueueAction(pullRequest, entry) },
                onClick = { actions.onOpenPullRequest(pullRequest) },
            )
        }
    }
}

@Composable
private fun AutopilotIntro(
    view: AutopilotView,
    onRetry: () -> Unit,
    repositoryPicker: @Composable () -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    val readAt = queueTimeFormat.format(view.snapshot.fetchedAt.atZone(ZoneId.systemDefault()))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        AccessibleSectionHeading("Fila de integração", fontSize = 20.sp)
        Text(
            "Você aprova um PR por vez, e a fila é lida de novo depois de cada um. Os outros da mesma base " +
                "ficam atrasados: é preciso atualizar a branch e esperar uma CI nova, o que pode levar dezenas de " +
                "minutos.",
            color = secondary,
            fontSize = 13.sp,
        )
        Text("Leitura de $readAt", color = secondary, fontSize = 13.sp, modifier = Modifier.testTag("autopilot_time"))
        if (!view.snapshot.hasAllBranches) {
            Text(
                "Falta a branch de alguns PRs. Atualize para completar a fila.",
                color = secondary,
                fontSize = 13.sp,
                modifier = Modifier.politeLiveRegion(),
            )
        }
        if (view.snapshot.items.isEmpty()) {
            Text(
                "Nenhum PR aberto para colocar na fila.",
                modifier = Modifier.politeLiveRegion().testTag("autopilot_empty"),
            )
        } else {
            repositoryPicker()
            if (view.queues.isEmpty() && view.snapshot.hasAllBranches) {
                Text(
                    "Nenhum PR aberto neste repositório.",
                    color = secondary,
                    fontSize = 13.sp,
                    modifier = Modifier.politeLiveRegion(),
                )
            }
        }
        view.failure?.let { failure ->
            GitHubErrorBanner(
                message = failure.error.userMessage,
                retryAtEpochMillis = failure.retryAtEpochMillis,
                retryEnabled = true,
                onRetry = onRetry,
                retryButtonTag = "autopilot_retry",
            )
        }
    }
}

@Composable
private fun AutopilotQueueHeader(queue: MergeQueue) {
    val count = queue.slots.size
    Column(Modifier.fillMaxWidth().testTag("autopilot_queue_${queue.repository}:${queue.baseBranch}")) {
        AccessibleSectionHeading(queue.repository.substringAfter('/'), fontSize = 17.sp)
        Text(
            "Base ${queue.baseBranch} · $count ${if (count == 1) "PR" else "PRs"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun QueuePosition.color(): Color =
    when (this) {
        QueuePosition.NEXT -> LocalDiffColors.current.additionGutterForeground
        QueuePosition.STOPPED -> LocalDiffColors.current.deletionGutterForeground
        QueuePosition.READING -> MaterialTheme.colorScheme.primary
        QueuePosition.QUEUED, QueuePosition.WAITING -> MaterialTheme.colorScheme.onSurfaceVariant
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutopilotQueueCard(
    title: String,
    entry: QueueEntry,
    onShowReasons: () -> Unit,
    onAct: () -> Unit,
    onClick: () -> Unit,
) {
    val id = entry.slot.candidate.id
    AccessibleClickableCard(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 1.dp,
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag("autopilot_card_$id"),
    ) {
        Text(title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text("#${entry.slot.candidate.number}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            PullDashboardBadge(entry.label, entry.position.color())
        }
        Text(entry.message, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        if (entry.position == QueuePosition.NEXT) {
            Button(
                onClick = onAct,
                modifier = Modifier.minTouchTargetHeight().testTag("autopilot_merge_$id"),
            ) { Text("Integrar") }
        } else if (entry.canUpdateBranch) {
            OutlinedButton(
                onClick = onAct,
                modifier = Modifier.minTouchTargetHeight().testTag("autopilot_update_$id"),
            ) {
                Text("Atualizar branch")
            }
        }
        TextButton(
            onClick = onShowReasons,
            modifier = Modifier.minTouchTargetHeight().testTag("autopilot_reasons_$id"),
        ) {
            Text(if (entry.position == QueuePosition.STOPPED) "Por que parou" else "Ver regras")
        }
    }
}
