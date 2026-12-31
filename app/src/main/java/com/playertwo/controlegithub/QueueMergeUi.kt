package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private const val SHORT_SHA = 7

@Composable
internal fun QueueMergeDialogs(state: QueueMergeState) {
    state.approval?.let { approval ->
        Dialog(
            onDismissRequest = state::close,
            properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
        ) {
            BackHandler(enabled = state.step == QueueMergeStep.Working) { }
            Surface(Modifier.fillMaxSize().testTag("queue_merge"), color = MaterialTheme.colorScheme.background) {
                QueueMergeContent(
                    approval = approval,
                    step = state.step,
                    actions = QueueMergeActions(state::choose, state::integrate, state::check, state::close),
                )
            }
        }
    }
    state.updating?.let { (pullRequest, _) ->
        UpdateBranchDialog(
            number = pullRequest.number,
            isRunning = state.updateRunning,
            error = state.updateError,
            onConfirm = state::updateBranch,
            onDismiss = state::closeUpdate,
        )
    }
}

internal data class QueueMergeActions(
    val onChooseMethod: (PullRequestMergeMethod) -> Unit,
    val onIntegrate: () -> Unit,
    val onCheck: () -> Unit,
    val onClose: () -> Unit,
)

@Composable
internal fun QueueMergeContent(
    approval: QueueApproval,
    step: QueueMergeStep,
    actions: QueueMergeActions,
) {
    val snapshot = approval.snapshot
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Integrar PR", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.accessibleHeading())
        QueueMergeCard {
            Text(approval.pullRequest.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            QueueMergeDetail("#${approval.pullRequest.number} em ${approval.pullRequest.repository}")
        }
        QueueMergeCard {
            QueueMergeDetail("Commit testado")
            QueueMergeCode(snapshot.headSha.take(SHORT_SHA))
            QueueMergeDetail("Entra em")
            QueueMergeCode(snapshot.baseBranch)
        }
        QueueMergeCard {
            val checks = snapshot.reading.checks.orEmpty()
            val passed = checks.count { it.state == MergeCheckState.PASSED || it.state == MergeCheckState.SKIPPED }
            Text("$passed de ${checks.size} checks", fontWeight = FontWeight.SemiBold)
            QueueMergeDetail("Antes de enviar, o app lê tudo de novo. Se algo mudou, nada é integrado.")
        }
        when (step) {
            QueueMergeStep.Approving -> QueueMergeApproval(approval, actions)
            QueueMergeStep.Working -> QueueMergeWorking()
            is QueueMergeStep.Finished -> QueueMergeResult(step.outcome, snapshot.baseBranch, actions)
        }
    }
}

@Composable
private fun QueueMergeCard(content: @Composable () -> Unit) {
    val background = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), color = background) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { content() }
    }
}

@Composable
private fun QueueMergeDetail(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
}

@Composable
private fun QueueMergeCode(text: String) {
    Text(text, color = MaterialTheme.colorScheme.primary, fontFamily = FontFamily.Monospace)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueueMergeApproval(
    approval: QueueApproval,
    actions: QueueMergeActions,
) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val methods = approval.snapshot.methods.ifEmpty { PullRequestMergeMethod.entries }
    if (methods.size > 1) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            methods.forEach { method ->
                FilterChip(
                    selected = method == approval.method,
                    onClick = { actions.onChooseMethod(method) },
                    label = { Text(method.label) },
                    modifier = Modifier.minTouchTargetHeight().testTag("queue_merge_method_${method.apiValue}"),
                )
            }
        }
    }
    QueueMergeDetail(approval.method.description)
    HoldToMergeButton(
        onHeld = actions.onIntegrate,
        onAccessibleClick = { confirming = true },
        modifier = Modifier.testTag("queue_merge_hold"),
    )
    OutlinedButton(
        onClick = actions.onClose,
        modifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag("queue_merge_cancel"),
    ) {
        Text("Agora não")
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Integrar #${approval.pullRequest.number}?") },
            text = { Text("O PR entra em ${approval.snapshot.baseBranch}. O app não desfaz isso.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        actions.onIntegrate()
                    },
                    modifier = Modifier.testTag("queue_merge_dialog_confirm"),
                ) { Text("Integrar") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun QueueMergeWorking() {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().politeLiveRegion().testTag("queue_merge_working"),
    ) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        Text("Conferindo com o GitHub…")
    }
}

@Composable
private fun QueueMergeResult(
    outcome: QueueMergeOutcome,
    baseBranch: String,
    actions: QueueMergeActions,
) {
    val message =
        when (outcome) {
            QueueMergeOutcome.Merged -> {
                "Integrado em $baseBranch"
            }

            is QueueMergeOutcome.Stopped -> {
                outcome.message
            }

            QueueMergeOutcome.Unconfirmed -> {
                "Não dá para saber se o PR foi integrado: a resposta do GitHub não chegou. " +
                    "Confira antes de tentar de novo."
            }
        }
    val color =
        when (outcome) {
            QueueMergeOutcome.Merged -> LocalDiffColors.current.additionGutterForeground
            else -> MaterialTheme.colorScheme.tertiary
        }
    Text(
        message,
        color = color,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.politeLiveRegion().testTag("queue_merge_result"),
    )
    if (outcome == QueueMergeOutcome.Unconfirmed) {
        Button(
            onClick = actions.onCheck,
            modifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag("queue_merge_check"),
        ) {
            Text("Conferir no GitHub")
        }
    }
    OutlinedButton(
        onClick = actions.onClose,
        modifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag("queue_merge_close"),
    ) {
        Text("Voltar à fila")
    }
}

@Composable
private fun UpdateBranchDialog(
    number: Int,
    isRunning: Boolean,
    error: String?,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("queue_update"),
        title = { Text("Atualizar a branch do #$number?") },
        text = {
            Text(
                error
                    ?: (
                        "O GitHub cria um commit de merge na branch do PR e a CI roda de novo, " +
                            "o que pode levar dezenas de minutos. Depois disso é preciso aprovar outra vez."
                    ),
                modifier = Modifier.politeLiveRegion(),
            )
        },
        confirmButton = {
            if (error == null) {
                TextButton(
                    onClick = onConfirm,
                    enabled = !isRunning,
                    modifier = Modifier.testTag("queue_update_confirm"),
                ) { Text(if (isRunning) "Atualizando…" else "Atualizar branch") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isRunning) { Text(if (error == null) "Cancelar" else "Fechar") }
        },
    )
}
