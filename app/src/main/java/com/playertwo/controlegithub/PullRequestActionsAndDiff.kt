package com.playertwo.controlegithub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

internal data class PullRequestActionUiState(
    val isOffline: Boolean,
    val mutationInFlight: Boolean,
    val mergeSubmitting: Boolean,
    val stateChanging: Boolean,
    val mergeDecision: MergeDecision,
    val actionError: String?,
)

@Composable
internal fun PullRequestHeaderActions(
    detail: GitHubPullRequestDetail,
    uiState: PullRequestActionUiState,
    onMergeClick: () -> Unit,
    onShowReasons: () -> Unit,
    onStateChangeClick: (GitHubPullRequestState) -> Unit,
) {
    if (detail.state == GitHubPullRequestState.MERGED) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (detail.state == GitHubPullRequestState.OPEN) {
            OpenPullRequestActions(uiState, onMergeClick, onShowReasons, onStateChangeClick)
        } else {
            ClosedPullRequestActions(uiState, onStateChangeClick)
        }
        if (uiState.actionError != null) {
            AccessibleStatusBanner(
                text = uiState.actionError,
                isError = true,
                modifier = Modifier.testTag("pr_action_error"),
            )
        }
    }
}

@Composable
private fun OpenPullRequestActions(
    uiState: PullRequestActionUiState,
    onMergeClick: () -> Unit,
    onShowReasons: () -> Unit,
    onStateChangeClick: (GitHubPullRequestState) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("pr_merge_readiness_card"),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OpenPullRequestActionButtons(
                uiState = uiState,
                onMergeClick = onMergeClick,
                onStateChangeClick = onStateChangeClick,
            )
            PullRequestMergeReadinessRow(
                decision = uiState.mergeDecision,
                isOffline = uiState.isOffline,
                onShowReasons = onShowReasons,
            )
        }
    }
}

@Composable
private fun OpenPullRequestActionButtons(
    uiState: PullRequestActionUiState,
    onMergeClick: () -> Unit,
    onStateChangeClick: (GitHubPullRequestState) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(
            onClick = onMergeClick,
            enabled = !uiState.isOffline && !uiState.mutationInFlight && uiState.mergeDecision.canMerge,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).testTag("pr_merge_button"),
        ) {
            if (uiState.mergeSubmitting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp).testTag("pr_merge_progress"),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(6.dp))
                Text("Mesclando…")
            } else {
                Icon(AppIcons.Merge, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Mesclar")
            }
        }
        OutlinedButton(
            onClick = { onStateChangeClick(GitHubPullRequestState.CLOSED) },
            enabled = !uiState.isOffline && !uiState.mutationInFlight,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.weight(1f).testTag("pr_close_button"),
        ) {
            if (uiState.stateChanging) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp).testTag("pr_state_progress"),
                    strokeWidth = 2.dp,
                )
                Spacer(Modifier.width(6.dp))
                Text("Atualizando…")
            } else {
                Text("Fechar PR")
            }
        }
    }
}

@Composable
private fun ClosedPullRequestActions(
    uiState: PullRequestActionUiState,
    onStateChangeClick: (GitHubPullRequestState) -> Unit,
) {
    OutlinedButton(
        onClick = { onStateChangeClick(GitHubPullRequestState.OPEN) },
        enabled = !uiState.isOffline && !uiState.mutationInFlight,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().testTag("pr_reopen_button"),
    ) {
        if (uiState.stateChanging) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp).testTag("pr_state_progress"),
                strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(6.dp))
            Text("Atualizando…")
        } else {
            Text("Reabrir PR")
        }
    }
    if (uiState.isOffline) {
        Text(
            "Modo offline: conexão necessária para reabrir este pull request.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            modifier = Modifier.testTag("pr_actions_offline_notice"),
        )
    }
}

@Composable
private fun PullRequestMergeReadinessRow(
    decision: MergeDecision,
    isOffline: Boolean,
    onShowReasons: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    when {
        isOffline -> {
            val notice = "Modo offline: conexão necessária para mesclar ou alterar o estado do pull request."
            MergeStatusLine("pr_actions_offline_notice", notice, null, scheme.surface, scheme.onSurfaceVariant)
        }

        decision.isBlocked -> {
            val tag = "pr_merge_blocker_status"
            val icon = AppIcons.Warning
            MergeStatusLine(tag, decision.text, icon, scheme.errorContainer, scheme.onErrorContainer)
        }

        else -> {
            val tag = "pr_merge_readiness_status"
            val notReadyIcon = AppIcons.Warning.takeUnless { decision.isLoading }
            val icon = if (decision.isReady) AppIcons.CheckCircle else notReadyIcon
            MergeStatusLine(tag, decision.text, icon, scheme.surface, scheme.onSurfaceVariant)
        }
    }
    TextButton(onClick = onShowReasons, modifier = Modifier.testTag("pr_merge_reasons_button")) {
        Text(if (decision.isReady) "Ver regras" else "Por que parou")
    }
}

private val MergeDecision.text: String
    get() = listOfNotNull(summary.conclusion?.label, summary.message).joinToString(": ")

@Composable
private fun MergeStatusLine(
    tag: String,
    text: String,
    icon: ImageVector?,
    background: Color,
    content: Color,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = background,
        modifier = Modifier.fillMaxWidth().testTag(tag).politeLiveRegion(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            icon?.let { Icon(it, contentDescription = null, tint = content, modifier = Modifier.size(18.dp)) }
            Text(text = text, fontSize = 12.sp, lineHeight = 16.sp, color = content)
        }
    }
}

internal data class PullRequestMergeDialogState(
    val selectedMethod: PullRequestMergeMethod,
    val commitTitle: String,
    val commitMessage: String,
    val canConfirm: Boolean = true,
    /** Veio do aviso de risco: os botões ficam no mesmo lugar, então espera antes de aceitar o toque. */
    val afterRiskWarning: Boolean = false,
)

private const val CONFIRM_GUARD_MILLIS = 700L

@Suppress("LongMethod")
@Composable
internal fun PullRequestMergeDialog(
    detail: GitHubPullRequestDetail,
    dialogState: PullRequestMergeDialogState,
    onStateChange: (PullRequestMergeDialogState) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var armed by remember { mutableStateOf(!dialogState.afterRiskWarning) }
    LaunchedEffect(Unit) {
        delay(CONFIRM_GUARD_MILLIS)
        armed = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mesclar pull request?") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Mesclar #${detail.number} (${detail.headBranch} → ${detail.baseBranch})",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                PullRequestMergeMethod.entries.forEach { method ->
                    PullRequestMergeMethodOption(
                        method = method,
                        selected = dialogState.selectedMethod == method,
                        onSelect = { onStateChange(dialogState.copy(selectedMethod = method)) },
                    )
                }
                if (dialogState.selectedMethod != PullRequestMergeMethod.REBASE) {
                    OutlinedTextField(
                        value = dialogState.commitTitle,
                        onValueChange = { onStateChange(dialogState.copy(commitTitle = it)) },
                        label = { Text("Título do commit (opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("pr_merge_commit_title"),
                    )
                    OutlinedTextField(
                        value = dialogState.commitMessage,
                        onValueChange = { onStateChange(dialogState.copy(commitMessage = it)) },
                        label = { Text("Mensagem do commit (opcional)") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth().testTag("pr_merge_commit_message"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = armed && dialogState.canConfirm,
                modifier = Modifier.testTag("pr_merge_confirm_button"),
            ) {
                Text("Confirmar merge")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pr_merge_dismiss_button"),
            ) {
                Text("Cancelar")
            }
        },
    )
}

@Composable
private fun PullRequestMergeMethodOption(
    method: PullRequestMergeMethod,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier =
            Modifier
                .fillMaxWidth()
                .selectable(
                    selected = selected,
                    onClick = onSelect,
                    role = Role.RadioButton,
                ).padding(vertical = 4.dp)
                .testTag("pr_merge_method_${method.apiValue}"),
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(method.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Text(
                method.description,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
internal fun PullRequestStateConfirmDialog(
    detail: GitHubPullRequestDetail,
    targetState: GitHubPullRequestState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val closing = targetState == GitHubPullRequestState.CLOSED
    val dialogTitle = if (closing) "Fechar pull request?" else "Reabrir pull request?"
    val dialogBody =
        if (closing) {
            "Deseja fechar o pull request #${detail.number} em ${detail.repository}? Você poderá reabri-lo depois."
        } else {
            "Deseja reabrir o pull request #${detail.number} em ${detail.repository}?"
        }
    val confirmLabel = if (closing) "Fechar PR" else "Reabrir PR"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialogTitle) },
        text = { Text(dialogBody) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("pr_state_confirm_button"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pr_state_dismiss_button"),
            ) {
                Text("Cancelar")
            }
        },
    )
}
