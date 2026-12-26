package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun GitHubSignIn(
    onConnected: suspend (GitHubSession) -> Boolean,
    enabled: Boolean = true,
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val controller = remember(context) { AppSessionRuntime.get(context).deviceSignIn }
    val uiState by controller.state.collectAsState()
    SideEffect { controller.attachCallback(onConnected) }
    val authorization = uiState.authorization
    val connecting = uiState.connecting
    val message = uiState.message

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = { controller.start(onConnected) },
            enabled = !connecting && enabled,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Text("Conectar ao GitHub", fontWeight = FontWeight.Bold)
        }

        authorization?.let { device ->
            Text("Código de autorização", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(device.userCode, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(device.userCode)) }) { Text("Copiar") }
            }
            OutlinedButton(onClick = { openExternalUriSafely(context, device.verificationUri) }, modifier = Modifier.fillMaxWidth()) {
                Text("Abrir GitHub")
            }
        }
        if (connecting) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier =
                    Modifier
                        .padding(vertical = 4.dp)
                        .politeLiveRegion()
                        .testTag("github_signin_status"),
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp)
                Text(message.orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, modifier = Modifier.weight(1f))
            }
            OutlinedButton(
                onClick = { controller.cancel() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Cancelar autorização") }
        } else {
            message?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier =
                        Modifier
                            .politeLiveRegion()
                            .testTag("github_signin_status"),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
    }
}
