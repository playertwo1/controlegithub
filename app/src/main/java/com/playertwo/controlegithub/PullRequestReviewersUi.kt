package com.playertwo.controlegithub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PullRequestReviewersSection(
    reviewers: List<String>,
    canManage: Boolean,
    mutationInFlight: Boolean,
    onManageClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccessibleSectionHeading("Revisores")
            if (canManage) {
                TextButton(
                    onClick = onManageClick,
                    enabled = !mutationInFlight,
                    modifier = Modifier.testTag("pr_reviewers_button"),
                ) {
                    Text("Revisores")
                }
            }
        }
        if (reviewers.isEmpty()) {
            Text(
                "Nenhum revisor solicitado.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pr_reviewers_empty"),
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("pr_reviewers_chips"),
            ) {
                reviewers.forEach { login ->
                    AssistChip(
                        onClick = { if (canManage && !mutationInFlight) onManageClick() },
                        label = { Text("@$login") },
                        modifier = Modifier.testTag("pr_reviewer_chip_$login"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullRequestReviewersPickerSheet(
    state: PullRequestReviewersPickerState,
    onSave: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selected by remember(state.initialSelected) {
        mutableStateOf(state.initialSelected.map { it.lowercase(Locale.ROOT) }.toSet())
    }
    val filtered =
        remember(state.candidates, query) {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) {
                state.candidates
            } else {
                state.candidates.filter { it.contains(trimmed, ignoreCase = true) }
            }
        }

    ModalBottomSheet(
        onDismissRequest = { if (!state.submitting) onDismiss() },
        modifier = Modifier.testTag("pr_reviewers_sheet"),
    ) {
        PullRequestReviewersPickerContent(
            state = state,
            query = query,
            filtered = filtered,
            selected = selected,
            actions =
                ReviewerPickerContentActions(
                    onQueryChange = { query = it },
                    onToggle = { login ->
                        val key = login.lowercase(Locale.ROOT)
                        selected = if (key in selected) selected - key else selected + key
                    },
                    onCancel = onDismiss,
                    onSave = {
                        val chosen = state.candidates.filter { it.lowercase(Locale.ROOT) in selected }
                        onSave(chosen)
                    },
                ),
        )
    }
}

private data class ReviewerPickerContentActions(
    val onQueryChange: (String) -> Unit,
    val onToggle: (String) -> Unit,
    val onCancel: () -> Unit,
    val onSave: () -> Unit,
)

@Composable
private fun PullRequestReviewersPickerContent(
    state: PullRequestReviewersPickerState,
    query: String,
    filtered: List<String>,
    selected: Set<String>,
    actions: ReviewerPickerContentActions,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Revisores", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = query,
            onValueChange = actions.onQueryChange,
            label = { Text("Buscar colaborador") },
            placeholder = { Text("Digite um login…") },
            singleLine = true,
            enabled = !state.submitting,
            modifier = Modifier.fillMaxWidth().testTag("pr_reviewers_search_input"),
        )
        if (state.loadingCandidates) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("Carregando colaboradores…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (state.collaboratorsUnavailable) {
            Text(
                "Não foi possível listar todos os colaboradores do repositório.",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ReviewerCandidateList(
            candidates = filtered,
            selectedKeys = selected,
            enabled = !state.submitting,
            onToggle = actions.onToggle,
        )
        if (state.errorMessage != null) {
            AccessibleStatusBanner(
                text = state.errorMessage,
                isError = true,
                modifier = Modifier.testTag("pr_reviewers_error"),
            )
        }
        ReviewerPickerActions(
            submitting = state.submitting,
            onCancel = actions.onCancel,
            onSave = actions.onSave,
        )
    }
}

@Composable
private fun ReviewerCandidateList(
    candidates: List<String>,
    selectedKeys: Set<String>,
    enabled: Boolean,
    onToggle: (String) -> Unit,
) {
    if (candidates.isEmpty()) {
        Text(
            "Nenhum colaborador encontrado.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            items(candidates, key = { it.lowercase(Locale.ROOT) }) { login ->
                val isChecked = login.lowercase(Locale.ROOT) in selectedKeys
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = enabled) { onToggle(login) }
                            .padding(vertical = 4.dp)
                            .testTag("pr_reviewer_option_$login"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = isChecked,
                        onCheckedChange = { if (enabled) onToggle(login) },
                        enabled = enabled,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("@$login", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun ReviewerPickerActions(
    submitting: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onCancel,
            enabled = !submitting,
            modifier = Modifier.testTag("pr_reviewers_cancel_button"),
        ) {
            Text("Cancelar")
        }
        Button(
            onClick = onSave,
            enabled = !submitting,
            modifier = Modifier.testTag("pr_reviewers_save_button"),
        ) {
            if (submitting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp).testTag("pr_reviewers_progress"),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(6.dp))
                Text("Salvando…")
            } else {
                Text("Salvar")
            }
        }
    }
}
