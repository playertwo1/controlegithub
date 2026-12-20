package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class PullRequestEditUiState(
    val title: String,
    val body: String,
    val titleError: String?,
    val submitError: String?,
    val submitting: Boolean,
    val showDiscardDialog: Boolean,
    val draftKey: String,
    val mentionLogins: List<String>,
    val mentionsLoading: Boolean,
)

internal data class PullRequestEditCallbacks(
    val onTitleChange: (String) -> Unit,
    val onBodyChange: (String) -> Unit,
    val onCancelClick: () -> Unit,
    val onSaveClick: () -> Unit,
    val onDiscardConfirm: () -> Unit,
    val onDiscardDismiss: () -> Unit,
)

internal data class PullRequestReviewersPickerState(
    val candidates: List<String>,
    val initialSelected: List<String>,
    val loadingCandidates: Boolean,
    val collaboratorsUnavailable: Boolean,
    val submitting: Boolean,
    val errorMessage: String?,
)

@Composable
internal fun PullRequestDraftReadyButton(
    uiState: PullRequestActionUiState,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = !uiState.mutationInFlight,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().testTag("pr_ready_for_review_button"),
    ) {
        if (uiState.draftToggling) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp).testTag("pr_draft_progress"),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(Modifier.width(6.dp))
            Text("Atualizando…")
        } else {
            Text("Pronto para revisão")
        }
    }
}

@Composable
internal fun PullRequestDraftBadge(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = modifier.testTag("pr_draft_badge"),
    ) {
        Text(
            text = "Rascunho",
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun PullRequestEditSection(
    state: PullRequestEditUiState,
    callbacks: PullRequestEditCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Editar pull request",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.accessibleHeading(),
        )
        OutlinedTextField(
            value = state.title,
            onValueChange = callbacks.onTitleChange,
            label = { Text("Título *") },
            isError = state.titleError != null,
            supportingText =
                state.titleError?.let { error ->
                    { Text(error, color = MaterialTheme.colorScheme.error) }
                },
            enabled = !state.submitting,
            modifier = Modifier.fillMaxWidth().testTag("pr_edit_title_input"),
        )
        MarkdownEditor(
            value = state.body,
            onValueChange = callbacks.onBodyChange,
            label = "Descrição (opcional)",
            fieldTag = "pr_edit_body_input",
            enabled = !state.submitting,
            draftKey = state.draftKey,
            mentionLogins = state.mentionLogins,
            mentionsLoading = state.mentionsLoading,
        )
        if (state.submitError != null) {
            AccessibleStatusBanner(
                text = state.submitError,
                isError = true,
                modifier = Modifier.testTag("pr_edit_error"),
            )
        }
        PullRequestEditActionRow(
            submitting = state.submitting,
            onCancelClick = callbacks.onCancelClick,
            onSaveClick = callbacks.onSaveClick,
        )
    }
    if (state.showDiscardDialog) {
        PullRequestDiscardEditDialog(
            onConfirm = callbacks.onDiscardConfirm,
            onDismiss = callbacks.onDiscardDismiss,
        )
    }
}

@Composable
private fun PullRequestDiscardEditDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Descartar alterações?") },
        text = { Text("As alterações não salvas deste pull request serão descartadas.") },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("pr_edit_discard_confirm_button"),
            ) {
                Text("Descartar")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pr_edit_discard_cancel_button"),
            ) {
                Text("Continuar editando")
            }
        },
    )
}

@Composable
private fun PullRequestEditActionRow(
    submitting: Boolean,
    onCancelClick: () -> Unit,
    onSaveClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onCancelClick,
            enabled = !submitting,
            modifier = Modifier.testTag("pr_edit_cancel_button"),
        ) {
            Text("Cancelar")
        }
        Button(
            onClick = onSaveClick,
            enabled = !submitting,
            modifier = Modifier.testTag("pr_edit_save_button"),
        ) {
            if (submitting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp).testTag("pr_edit_progress"),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.size(8.dp))
                Text("Salvando…")
            } else {
                Text("Salvar alterações")
            }
        }
    }
}

@Composable
internal fun PullRequestDraftConfirmDialog(
    detail: GitHubPullRequestDetail,
    markReady: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = if (markReady) "Marcar como pronto para revisão?" else "Converter em rascunho?"
    val body =
        if (markReady) {
            "O pull request #${detail.number} deixará de ser rascunho e ficará disponível para revisão e merge."
        } else {
            "O pull request #${detail.number} voltará ao modo rascunho e não poderá ser mesclado até ficar pronto."
        }
    val confirmLabel = if (markReady) "Pronto para revisão" else "Converter em rascunho"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("pr_draft_confirm_button"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pr_draft_dismiss_button"),
            ) {
                Text("Cancelar")
            }
        },
    )
}
