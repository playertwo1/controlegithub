package com.playertwo.controlegithub

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun CodeFileActionBar(
    htmlUrl: String?,
    onCopyContent: () -> Unit,
    onCopyLink: (() -> Unit)?,
    onShareLink: (() -> Unit)?,
    onOpenInGitHub: (() -> Unit)?,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().testTag("code_file_action_bar"),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            CodeFileActionButton(
                label = "Copiar",
                contentDescription = "Copiar conteúdo do arquivo",
                icon = AppIcons.ContentCopy,
                testTag = "code_file_copy_button",
                onClick = onCopyContent,
            )
            if (htmlUrl != null && onShareLink != null) {
                CodeFileActionButton(
                    label = "Compartilhar",
                    contentDescription = "Compartilhar link no GitHub",
                    icon = Icons.Outlined.Share,
                    testTag = "code_file_share_button",
                    onClick = onShareLink,
                )
            }
            if (htmlUrl != null && onCopyLink != null) {
                CodeFileActionButton(
                    label = "Copiar link",
                    contentDescription = "Copiar link do GitHub",
                    icon = AppIcons.Link,
                    testTag = "code_file_copy_link_button",
                    onClick = onCopyLink,
                )
            }
            if (htmlUrl != null && onOpenInGitHub != null) {
                CodeFileActionButton(
                    label = "Abrir no GitHub",
                    contentDescription = "Abrir no GitHub",
                    icon = AppIcons.OpenInNew,
                    testTag = "code_file_open_github_button",
                    onClick = onOpenInGitHub,
                )
            }
        }
    }
}

@Composable
private fun CodeFileActionButton(
    label: String,
    contentDescription: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        modifier =
            Modifier
                .minTouchTarget()
                .semantics { this.contentDescription = contentDescription }
                .testTag(testTag),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(text = label, maxLines = 1)
    }
}

internal fun copyTextToClipboard(
    context: Context,
    label: String,
    text: String,
): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    return try {
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    } catch (_: RuntimeException) {
        // Arquivos grandes podem exceder o limite do Binder (TransactionTooLargeException).
        false
    }
}

internal fun shareCodeFileUrlSafely(
    context: Context,
    url: String,
    chooserTitle: String = "Compartilhar link",
): Boolean {
    val validUrl = validateCodeHtmlUrl(url) ?: return false
    return try {
        val sendIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, validUrl)
            }
        context.startActivity(Intent.createChooser(sendIntent, chooserTitle))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
