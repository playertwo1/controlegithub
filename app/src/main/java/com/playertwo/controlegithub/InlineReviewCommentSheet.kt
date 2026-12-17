package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal sealed interface InlineReviewCommentTarget {
    val path: String
    val line: Int?
    val side: PullRequestDiffSide

    val title: String
        get() =
            when (this) {
                is NewLineComment -> "Comentar na linha $line"
                is ThreadReply -> line?.let { "Responder na linha $it" } ?: "Responder ao comentário"
            }

    val subtitle: String
        get() {
            val lineSuffix =
                line
                    ?.let { lineNumber ->
                        val sign = if (side == PullRequestDiffSide.RIGHT) "+" else "-"
                        " · ${side.label} ($sign$lineNumber)"
                    }.orEmpty()
            return "$path$lineSuffix"
        }

    val draftKeySuffix: String
        get() =
            when (this) {
                is NewLineComment -> "inline-$path-${side.apiValue}-$line"
                is ThreadReply -> "reply-${thread.rootCommentId}"
            }

    data class NewLineComment(
        override val path: String,
        override val line: Int,
        override val side: PullRequestDiffSide,
    ) : InlineReviewCommentTarget

    data class ThreadReply(
        val thread: PullRequestInlineThread,
    ) : InlineReviewCommentTarget {
        override val path: String get() = thread.path
        override val line: Int? get() = thread.line ?: thread.originalLine
        override val side: PullRequestDiffSide get() = thread.side
    }
}

internal data class InlineReviewCommentComposerState(
    val target: InlineReviewCommentTarget,
    val bodyText: String,
    val submitting: Boolean,
    val fieldError: String?,
    val submitError: String?,
    val draftKey: String,
    val mentionLogins: List<String>,
    val mentionsLoading: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InlineReviewCommentSheet(
    state: InlineReviewCommentComposerState,
    onBodyChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val isReply = state.target is InlineReviewCommentTarget.ThreadReply

    ModalBottomSheet(
        onDismissRequest = { if (!state.submitting) onDismiss() },
        sheetState = sheetState,
        modifier = Modifier.testTag("pr_inline_comment_sheet"),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            InlineComposerHeader(target = state.target)
            MarkdownEditor(
                value = state.bodyText,
                onValueChange = onBodyChange,
                label = if (isReply) "Escreva uma resposta…" else "Escreva um comentário…",
                placeholder =
                    if (isReply) "Responda a este comentário" else "Sugira uma melhoria ou faça uma pergunta",
                fieldTag = "pr_inline_comment_input",
                isError = state.fieldError != null,
                supportingText = state.fieldError,
                enabled = !state.submitting,
                minLines = 3,
                maxLines = 6,
                draftKey = state.draftKey,
                mentionLogins = state.mentionLogins,
                mentionsLoading = state.mentionsLoading,
            )
            if (state.submitError != null) {
                AccessibleStatusBanner(
                    text = state.submitError,
                    isError = true,
                    modifier = Modifier.testTag("pr_inline_comment_error"),
                )
            }
            InlineComposerActions(
                isReply = isReply,
                submitting = state.submitting,
                onCancel = onDismiss,
                onSubmit = onSubmit,
            )
        }
    }
}

@Composable
private fun InlineComposerHeader(target: InlineReviewCommentTarget) {
    val replyAuthor =
        (target as? InlineReviewCommentTarget.ThreadReply)
            ?.thread
            ?.comments
            ?.firstOrNull()
            ?.author
    Text(
        text = target.title,
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.testTag("pr_inline_comment_title"),
    )
    Text(
        text = target.subtitle,
        fontSize = 12.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("pr_inline_comment_subtitle"),
    )
    if (replyAuthor != null) {
        Text(
            text = "Respondendo a @$replyAuthor",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InlineComposerActions(
    isReply: Boolean,
    submitting: Boolean,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onCancel,
            enabled = !submitting,
            modifier = Modifier.testTag("pr_inline_comment_cancel"),
        ) {
            Text("Cancelar")
        }
        Spacer(Modifier.width(12.dp))
        Button(
            onClick = onSubmit,
            enabled = !submitting,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.testTag("pr_inline_comment_submit"),
        ) {
            if (submitting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp).testTag("pr_inline_comment_progress"),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                Text(if (isReply) "Responder" else "Comentar")
            }
        }
    }
}
