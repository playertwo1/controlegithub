package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Aviso antes de um merge arriscado. A marcação vive só enquanto o aviso está aberto: cancelar, tocar fora,
 * voltar ou girar a tela a desfaz.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MergeRiskDialog(
    risks: List<MergeRisk>,
    onOpenBrowser: () -> Unit,
    onProceed: () -> Unit,
    onDismiss: () -> Unit,
) {
    BasicAlertDialog(onDismissRequest = onDismiss, modifier = Modifier.testTag("merge_risk_dialog")) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            MergeRiskContent(risks, onOpenBrowser, onProceed, onDismiss)
        }
    }
}

/** Tudo rola junto: com fonte grande ou tela deitada, nenhum risco nem botão fica fora de alcance. */
@Composable
internal fun MergeRiskContent(
    risks: List<MergeRisk>,
    onOpenBrowser: () -> Unit,
    onProceed: () -> Unit,
    onCancel: () -> Unit,
) {
    var understood by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(AppIcons.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
        Text(
            "Este merge é arriscado",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.accessibleHeading(),
        )
        risks.forEach { risk ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag("merge_risk_item")) {
                Text(risk.title, fontWeight = FontWeight.SemiBold)
                Text(risk.message, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (risks.any(MergeRisk::isBehind)) {
            TextButton(onClick = onOpenBrowser, modifier = Modifier.testTag("merge_risk_browser")) {
                Text("Abrir no navegador")
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .minTouchTargetHeight()
                    .toggleable(value = understood, role = Role.Checkbox, onValueChange = { understood = it })
                    .testTag("merge_risk_understood"),
        ) {
            Checkbox(checked = understood, onCheckedChange = null)
            Text("Entendo o risco")
        }
        Button(onClick = onCancel, modifier = Modifier.fillMaxWidth().testTag("merge_risk_cancel")) {
            Text("Cancelar")
        }
        OutlinedButton(
            onClick = onProceed,
            enabled = understood,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth().testTag("merge_risk_proceed"),
        ) { Text("Mesclar mesmo assim") }
    }
}
