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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

private const val SIGN_IN_COPY_FEEDBACK_DURATION_MS = 2_500L

@Composable
internal fun GitHubSignIn(
    onConnected: suspend (GitHubSession) -> Boolean,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    val controller = remember(context) { AppSessionRuntime.get(context).deviceSignIn }
    val uiState by controller.state.collectAsState()
    SideEffect { controller.attachCallback(onConnected) }

    GitHubSignInContent(
        uiState = uiState,
        enabled = enabled,
        onStart = { controller.start(onConnected) },
        onCancel = { controller.cancel() },
        onCopyCode = { code -> copyTextToClipboard(context, "Código de autorização", code) },
    )
}

@Composable
internal fun GitHubSignInContent(
    uiState: DeviceSignInUiState,
    enabled: Boolean = true,
    onStart: () -> Unit = {},
    onCancel: () -> Unit = {},
    onCopyCode: (String) -> Boolean = { false },
) {
    val context = LocalContext.current
    val authorization = uiState.authorization
    val connecting = uiState.connecting
    val message = uiState.message
    var copyFeedback by remember(authorization?.userCode) { mutableStateOf<String?>(null) }
    var copyFeedbackVersion by remember(authorization?.userCode) { mutableIntStateOf(0) }

    LaunchedEffect(authorization?.userCode, copyFeedbackVersion) {
        if (copyFeedbackVersion > 0 && copyFeedback != null) {
            delay(SIGN_IN_COPY_FEEDBACK_DURATION_MS)
            copyFeedback = null
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = onStart,
            enabled = !connecting && enabled,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Text("Conectar ao GitHub", fontWeight = FontWeight.Bold)
        }

        ExpandingNotice(authorization) { device ->
            DeviceAuthorizationSection(
                device = device,
                copyFeedback = copyFeedback,
                onCopyCode = {
                    val copied = onCopyCode(device.userCode)
                    copyFeedback = if (copied) "Código copiado" else "Não foi possível copiar o código."
                    copyFeedbackVersion++
                },
                onOpenGitHub = { openExternalUriSafely(context, device.verificationUri) },
            )
        }
        SignInStatusSection(
            connecting = connecting,
            message = message,
            onCancel = onCancel,
        )
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun SignInStatusSection(
    connecting: Boolean,
    message: String?,
    onCancel: () -> Unit,
) {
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
            Text(
                message.orEmpty(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedButton(
            onClick = onCancel,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .minTouchTargetHeight()
                    .testTag("github_signin_cancel_button"),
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
}

@Composable
private fun DeviceAuthorizationSection(
    device: DeviceAuthorization,
    copyFeedback: String?,
    onCopyCode: () -> Unit,
    onOpenGitHub: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Código de autorização", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Column {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    device.userCode,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(
                    onClick = onCopyCode,
                    modifier = Modifier.minTouchTarget().testTag("github_signin_copy_button"),
                ) { Text("Copiar") }
            }
            ExpandingNotice(copyFeedback) { feedback ->
                Text(
                    text = feedback,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier =
                        Modifier
                            .padding(top = 10.dp)
                            .politeLiveRegion()
                            .testTag("github_signin_copy_feedback"),
                )
            }
        }
        OutlinedButton(
            onClick = onOpenGitHub,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .minTouchTargetHeight()
                    .testTag("github_signin_open_github_button"),
        ) {
            Text("Abrir GitHub")
        }
    }
}
