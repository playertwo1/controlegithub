package com.playertwo.controlegithub

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.util.Date

internal fun formatLocalRetryTime(context: Context, retryAtEpochMillis: Long): String =
    DateFormat.getTimeFormat(context).format(Date(retryAtEpochMillis))

internal fun formatRateLimitRetryHint(formattedTime: String): String =
    "Tente novamente após $formattedTime."

@Composable
internal fun GitHubErrorBanner(
    message: String,
    retryAtEpochMillis: Long? = null,
    retryEnabled: Boolean = true,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryButtonTag: String? = null
) {
    val context = LocalContext.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(message, color = MaterialTheme.colorScheme.error)
        retryAtEpochMillis?.let { deadline ->
            val safeTime = remember(context, deadline) {
                formatLocalRetryTime(context, deadline)
            }
            Text(
                formatRateLimitRetryHint(safeTime),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(
            onClick = onRetry,
            enabled = retryEnabled,
            modifier = if (retryButtonTag != null) Modifier.testTag(retryButtonTag) else Modifier
        ) {
            Text("Tentar novamente")
        }
    }
}
