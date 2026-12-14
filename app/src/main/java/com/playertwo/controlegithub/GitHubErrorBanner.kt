package com.playertwo.controlegithub

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import java.util.Date

internal fun formatLocalRetryTime(
    context: Context,
    retryAtEpochMillis: Long,
): String = DateFormat.getTimeFormat(context).format(Date(retryAtEpochMillis))

internal fun formatRateLimitRetryHint(formattedTime: String): String = "Tente novamente após $formattedTime."

@Composable
internal fun GitHubErrorBanner(
    message: String,
    retryAtEpochMillis: Long? = null,
    retryEnabled: Boolean = true,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryButtonTag: String? = null,
) {
    val context = LocalContext.current
    val retryDetail =
        retryAtEpochMillis?.let { deadline ->
            val safeTime =
                remember(context, deadline) {
                    formatLocalRetryTime(context, deadline)
                }
            formatRateLimitRetryHint(safeTime)
        }
    AccessibleErrorBanner(
        message = message,
        modifier = modifier,
        detail = retryDetail,
        retryEnabled = retryEnabled,
        retryTestTag = retryButtonTag,
        onRetry = onRetry,
    )
}
