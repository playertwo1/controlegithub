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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class PullRequestActionUiState(
    val isOffline: Boolean,
    val mutationInFlight: Boolean,
    val mergeSubmitting: Boolean,
    val stateChanging: Boolean,
    val combinedStatus: String?,
    val actionError: String?,
    val draftToggling: Boolean = false,
)

internal fun isPullRequestMergeBlocked(detail: GitHubPullRequestDetail): Boolean {
    val statusInfo = resolveMergeStatusInfo(detail = detail, combinedStatus = null, isOffline = false)
    return statusInfo.isBlocker
}

@Composable
internal fun PullRequestHeaderActions(
    detail: GitHubPullRequestDetail,
    uiState: PullRequestActionUiState,
    onMergeClick: () -> Unit,
    onStateChangeClick: (GitHubPullRequestState) -> Unit,
    onDraftToggleClick: ((Boolean) -> Unit)? = null,
) {
    if (detail.state == GitHubPullRequestState.MERGED) return

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (detail.state == GitHubPullRequestState.OPEN) {
            OpenPullRequestActions(detail, uiState, onMergeClick, onStateChangeClick, onDraftToggleClick)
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
    detail: GitHubPullRequestDetail,
    uiState: PullRequestActionUiState,
    onMergeClick: () -> Unit,
    onStateChangeClick: (GitHubPullRequestState) -> Unit,
    onDraftToggleClick: ((Boolean) -> Unit)? = null,
) {
    val mergeBlocked = isPullRequestMergeBlocked(detail)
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
                mergeBlocked = mergeBlocked,
                onMergeClick = onMergeClick,
                onStateChangeClick = onStateChangeClick,
            )
            PullRequestMergeReadinessRow(
                detail = detail,
                uiState = uiState,
                onDraftToggleClick = onDraftToggleClick,
            )
            if (!detail.draft && !uiState.isOffline && onDraftToggleClick != null) {
                TextButton(
                    onClick = { onDraftToggleClick(false) },
                    enabled = !uiState.mutationInFlight,
                    modifier = Modifier.testTag("pr_convert_to_draft_button"),
                ) {
                    if (uiState.draftToggling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp).testTag("pr_draft_progress"),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Atualizando…")
                    } else {
                        Text("Converter em rascunho")
                    }
                }
            }
        }
    }
}

@Composable
private fun OpenPullRequestActionButtons(
    uiState: PullRequestActionUiState,
    mergeBlocked: Boolean,
    onMergeClick: () -> Unit,
    onStateChangeClick: (GitHubPullRequestState) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(
            onClick = onMergeClick,
            enabled = !uiState.isOffline && !uiState.mutationInFlight && !mergeBlocked,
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
    detail: GitHubPullRequestDetail,
    uiState: PullRequestActionUiState,
    onDraftToggleClick: ((Boolean) -> Unit)? = null,
) {
    val statusInfo = resolveMergeStatusInfo(detail, uiState.combinedStatus, uiState.isOffline)
    if (statusInfo.isBlocker) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier.fillMaxWidth().testTag(statusInfo.tag),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        AppIcons.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = statusInfo.message,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                if (detail.draft && !uiState.isOffline && onDraftToggleClick != null) {
                    PullRequestDraftReadyButton(uiState = uiState, onClick = { onDraftToggleClick(true) })
                }
            }
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().testTag(statusInfo.tag),
        ) {
            if (statusInfo.isReady) {
                Icon(
                    AppIcons.CheckCircle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = statusInfo.message,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun resolveMergeStatusInfo(
    detail: GitHubPullRequestDetail,
    combinedStatus: String?,
    isOffline: Boolean,
): MergeStatusInfo =
    when {
        isOffline -> {
            MergeStatusInfo(
                message = "Modo offline: conexão necessária para mesclar ou alterar o estado do pull request.",
                isBlocker = false,
                isReady = false,
                tag = "pr_actions_offline_notice",
            )
        }

        detail.draft -> {
            MergeStatusInfo(
                message = "Pull request em rascunho. Marque como pronto para revisão antes de mesclar.",
                isBlocker = true,
                isReady = false,
                tag = "pr_merge_blocker_status",
            )
        }

        detail.mergeable == false || detail.mergeableState == "dirty" -> {
            MergeStatusInfo(
                message = "Há conflitos de merge que precisam ser resolvidos antes de mesclar.",
                isBlocker = true,
                isReady = false,
                tag = "pr_merge_blocker_status",
            )
        }

        detail.mergeableState == "blocked" -> {
            MergeStatusInfo(
                message = "Merge bloqueado por regras da branch ou revisões pendentes.",
                isBlocker = true,
                isReady = false,
                tag = "pr_merge_blocker_status",
            )
        }

        detail.mergeableState == "behind" -> {
            MergeStatusInfo(
                message = "Branch desatualizada em relação à branch de destino.",
                isBlocker = false,
                isReady = false,
                tag = "pr_merge_readiness_status",
            )
        }

        detail.mergeableState == "clean" || detail.mergeable == true -> {
            val suffix = if (combinedStatus == "success") " · Verificações aprovadas" else ""
            MergeStatusInfo(
                message = "Pronto para mesclar$suffix",
                isBlocker = false,
                isReady = true,
                tag = "pr_merge_readiness_status",
            )
        }

        else -> {
            MergeStatusInfo(
                message = "Verificando elegibilidade para merge…",
                isBlocker = false,
                isReady = false,
                tag = "pr_merge_readiness_status",
            )
        }
    }

private data class MergeStatusInfo(
    val message: String,
    val isBlocker: Boolean,
    val isReady: Boolean,
    val tag: String,
)

internal data class PullRequestMergeDialogState(
    val selectedMethod: PullRequestMergeMethod,
    val commitTitle: String,
    val commitMessage: String,
)

@Composable
internal fun PullRequestMergeDialog(
    detail: GitHubPullRequestDetail,
    dialogState: PullRequestMergeDialogState,
    onStateChange: (PullRequestMergeDialogState) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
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
