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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant

private const val TARGET_TYPE_NEW = "new"
private const val TARGET_TYPE_REPLY = "reply"
private const val NEW_LINE_PAYLOAD_SIZE = 4
private const val THREAD_HEADER_SIZE = 8
private const val COMMENT_FIELD_COUNT = 10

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

internal val InlineReviewCommentTargetSaver: Saver<InlineReviewCommentTarget?, Any> =
    listSaver(
        save = { target ->
            when (target) {
                null -> {
                    emptyList()
                }

                is InlineReviewCommentTarget.NewLineComment -> {
                    listOf(TARGET_TYPE_NEW, target.path, target.line, target.side.apiValue)
                }

                is InlineReviewCommentTarget.ThreadReply -> {
                    buildList<Any?> {
                        val thread = target.thread
                        add(TARGET_TYPE_REPLY)
                        add(thread.rootCommentId)
                        add(thread.path)
                        add(thread.line)
                        add(thread.originalLine)
                        add(thread.side.apiValue)
                        add(thread.isOutdated)
                        add(thread.comments.size)
                        thread.comments.forEach { encodeInlineReviewComment(this, it) }
                    }
                }
            }
        },
        restore = { saved ->
            when (saved.firstOrNull() as? String) {
                TARGET_TYPE_NEW -> restoreNewLineComment(saved)
                TARGET_TYPE_REPLY -> restoreThreadReply(saved)
                else -> null
            }
        },
    )

private fun encodeInlineReviewComment(
    out: MutableList<Any?>,
    comment: GitHubPullRequestReviewComment,
) {
    out.add(comment.id)
    out.add(comment.path)
    out.add(comment.line)
    out.add(comment.originalLine)
    out.add(comment.side.apiValue)
    out.add(comment.body)
    out.add(comment.author)
    out.add(comment.createdAt?.toEpochMilli())
    out.add(comment.inReplyToId)
    out.add(comment.commitId)
}

private fun restoreNewLineComment(saved: List<Any?>): InlineReviewCommentTarget.NewLineComment? {
    if (saved.size < NEW_LINE_PAYLOAD_SIZE) return null
    var cursor = 1
    val path = saved[cursor++] as? String
    val line = saved[cursor++] as? Int
    val sideApi = saved[cursor] as? String
    return if (path != null && line != null && sideApi != null) {
        InlineReviewCommentTarget.NewLineComment(
            path = path,
            line = line,
            side = PullRequestDiffSide.fromApiValue(sideApi),
        )
    } else {
        null
    }
}

private fun restoreThreadReply(saved: List<Any?>): InlineReviewCommentTarget.ThreadReply? {
    if (saved.size < THREAD_HEADER_SIZE) return null
    var cursor = 1
    val rootCommentId = saved[cursor++] as? Long
    val path = saved[cursor++] as? String
    val line = saved[cursor++] as? Int
    val originalLine = saved[cursor++] as? Int
    val sideApi = saved[cursor++] as? String
    val isOutdated = saved[cursor++] as? Boolean
    val commentCount = saved[cursor++] as? Int
    val hasValidHeader =
        rootCommentId != null &&
            path != null &&
            sideApi != null &&
            isOutdated != null &&
            commentCount != null &&
            commentCount >= 0 &&
            saved.size >= THREAD_HEADER_SIZE + commentCount * COMMENT_FIELD_COUNT
    val comments = if (hasValidHeader) decodeInlineReviewComments(saved, cursor, commentCount) else null
    return if (hasValidHeader && comments != null) {
        InlineReviewCommentTarget.ThreadReply(
            PullRequestInlineThread(
                rootCommentId = rootCommentId,
                path = path,
                line = line,
                originalLine = originalLine,
                side = PullRequestDiffSide.fromApiValue(sideApi),
                isOutdated = isOutdated,
                comments = comments,
            ),
        )
    } else {
        null
    }
}

private fun decodeInlineReviewComments(
    saved: List<Any?>,
    startIndex: Int,
    count: Int,
): List<GitHubPullRequestReviewComment>? {
    val result = ArrayList<GitHubPullRequestReviewComment>(count)
    var cursor = startIndex
    var valid = true
    repeat(count) {
        val id = saved[cursor++] as? Long
        val path = saved[cursor++] as? String
        val line = saved[cursor++] as? Int
        val originalLine = saved[cursor++] as? Int
        val sideApi = saved[cursor++] as? String
        val body = saved[cursor++] as? String
        val author = saved[cursor++] as? String
        val createdAtMillis = saved[cursor++] as? Long
        val inReplyToId = saved[cursor++] as? Long
        val commitId = saved[cursor++] as? String
        if (id != null && path != null && sideApi != null) {
            result.add(
                GitHubPullRequestReviewComment(
                    id = id,
                    path = path,
                    line = line,
                    originalLine = originalLine,
                    side = PullRequestDiffSide.fromApiValue(sideApi),
                    body = body,
                    author = author,
                    createdAt = createdAtMillis?.let(Instant::ofEpochMilli),
                    inReplyToId = inReplyToId,
                    commitId = commitId,
                ),
            )
        } else {
            valid = false
        }
    }
    return if (valid) result else null
}

internal fun shouldConfirmInlineCommentDiscard(
    bodyText: String,
    submitting: Boolean,
): Boolean = !submitting && bodyText.isNotBlank()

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
    var showDiscardDialog by rememberSaveable(state.target.draftKeySuffix) { mutableStateOf(false) }
    val hasUnsavedDraft = state.bodyText.isNotBlank()

    fun requestDismiss() {
        if (state.submitting) return
        if (shouldConfirmInlineCommentDiscard(state.bodyText, state.submitting)) {
            showDiscardDialog = true
        } else {
            showDiscardDialog = false
            onDismiss()
        }
    }

    val currentHasUnsavedDraft by rememberUpdatedState(hasUnsavedDraft)
    val currentSubmitting by rememberUpdatedState(state.submitting)
    val currentRequestDismiss by rememberUpdatedState(::requestDismiss)
    val sheetState =
        rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { targetValue ->
                if (targetValue != SheetValue.Hidden) {
                    true
                } else {
                    if (!currentSubmitting && currentHasUnsavedDraft) currentRequestDismiss()
                    !currentSubmitting && !currentHasUnsavedDraft
                }
            },
        )
    val isReply = state.target is InlineReviewCommentTarget.ThreadReply

    ModalBottomSheet(
        onDismissRequest = ::requestDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("pr_inline_comment_sheet"),
    ) {
        InlineComposerSheetContent(
            state = state,
            isReply = isReply,
            onBodyChange = onBodyChange,
            onCancel = ::requestDismiss,
            onSubmit = onSubmit,
        )
    }

    if (showDiscardDialog) {
        InlineCommentDiscardDialog(
            onDismiss = { showDiscardDialog = false },
            onConfirm = {
                showDiscardDialog = false
                onDismiss()
            },
        )
    }
}

@Composable
private fun InlineComposerSheetContent(
    state: InlineReviewCommentComposerState,
    isReply: Boolean,
    onBodyChange: (String) -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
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
            onCancel = onCancel,
            onSubmit = onSubmit,
        )
    }
}

@Composable
private fun InlineCommentDiscardDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("pr_inline_comment_discard_dialog"),
        title = { Text("Descartar comentário?") },
        text = { Text("O rascunho não enviado deste comentário será descartado.") },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("pr_inline_comment_discard_confirm"),
            ) {
                Text("Descartar")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("pr_inline_comment_discard_cancel"),
            ) {
                Text("Continuar editando")
            }
        },
    )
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
        modifier = Modifier.accessibleHeading().testTag("pr_inline_comment_title"),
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
