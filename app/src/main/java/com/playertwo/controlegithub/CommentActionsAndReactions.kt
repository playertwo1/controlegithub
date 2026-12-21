package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HTTP_FORBIDDEN = 403

internal data class CommentActionContext(
    val client: GitHubHttpClient,
    val accessToken: String,
    val repository: String,
    val currentUserLogin: String,
    val isOffline: Boolean,
    val reactionCache: CommentReactionCache,
    val mentionLogins: List<String> = emptyList(),
    val mentionsLoading: Boolean = false,
    val onSessionExpired: () -> Unit = {},
)

internal data class CommentCardState(
    val commentId: Long,
    val author: String?,
    val body: String?,
    val reactions: CommentReactionCounts,
    val userReactions: Set<ReactionType>,
)

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun CommentActionsAndReactions(
    comment: CommentCardState,
    context: CommentActionContext,
    onCommentUpdated: (GitHubIssueComment) -> Unit,
    onCommentDeleted: () -> Unit,
    onReactionsChanged: (CommentReactionCounts, Set<ReactionType>) -> Unit,
    headerSubtitle: (@Composable () -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val drafts = LocalMarkdownDraftStore.current
    val editDraftKey = commentEditDraftKey(context.currentUserLogin, context.repository, comment.commentId)
    val canManage = !context.isOffline && canEditOrDeleteComment(comment.author, context.currentUserLogin)

    var showEditSheet by remember(comment.commentId) { mutableStateOf(false) }
    var showDiscardEditDialog by remember(comment.commentId) { mutableStateOf(false) }
    var editBodyText by remember(comment.commentId) { mutableStateOf(comment.body.orEmpty()) }
    var editSubmitting by remember(comment.commentId) { mutableStateOf(false) }
    var editFieldError by remember(comment.commentId) { mutableStateOf<String?>(null) }
    var editError by remember(comment.commentId) { mutableStateOf<String?>(null) }
    val hasUnsavedEditChanges = hasUnsavedCommentEditChanges(comment.body, editBodyText)

    var showDeleteDialog by remember(comment.commentId) { mutableStateOf(false) }
    var deleteSubmitting by remember(comment.commentId) { mutableStateOf(false) }

    var togglingReaction by remember(comment.commentId) { mutableStateOf<ReactionType?>(null) }
    var actionError by remember(comment.commentId) { mutableStateOf<String?>(null) }

    val isBusy = togglingReaction != null || editSubmitting || deleteSubmitting

    fun onToggleReaction(type: ReactionType) {
        if (context.isOffline || isBusy) return
        togglingReaction = type
        actionError = null
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    toggleIssueCommentReaction(
                        client = context.client,
                        accessToken = context.accessToken,
                        repository = context.repository,
                        commentId = comment.commentId,
                        currentUserLogin = context.currentUserLogin,
                        reaction = type,
                        currentCounts = comment.reactions,
                        cache = context.reactionCache,
                        isOffline = context.isOffline,
                    )
                }
            withContext(Dispatchers.Main.immediate) {
                togglingReaction = null
                actionError =
                    handleReactionToggleResult(
                        result = result,
                        onSessionExpired = context.onSessionExpired,
                        onReactionsChanged = onReactionsChanged,
                    )
            }
        }
    }

    fun onSaveEdit() {
        val trimmed = editBodyText.trim()
        if (trimmed.isEmpty()) {
            editFieldError = "O comentário não pode ficar em branco."
            return
        }
        editFieldError = null
        editError = null
        editSubmitting = true
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    updateIssueComment(
                        client = context.client,
                        accessToken = context.accessToken,
                        repository = context.repository,
                        commentId = comment.commentId,
                        body = trimmed,
                        isOffline = context.isOffline,
                    )
                }
            withContext(Dispatchers.Main.immediate) {
                editSubmitting = false
                val outcome = handleEditCommentResult(result, context.onSessionExpired)
                if (outcome.updated != null) {
                    deleteMarkdownDraft(drafts, editDraftKey)
                    showDiscardEditDialog = false
                    showEditSheet = false
                    onCommentUpdated(outcome.updated)
                } else {
                    editFieldError = outcome.fieldError
                    editError = outcome.submitError
                }
            }
        }
    }

    fun dismissEditSheet() {
        showDiscardEditDialog = false
        scope.launch {
            deleteMarkdownDraft(drafts, editDraftKey)
            showEditSheet = false
            editFieldError = null
            editError = null
        }
    }

    fun requestDismissEditSheet() {
        if (editSubmitting) return
        if (hasUnsavedEditChanges) {
            showDiscardEditDialog = true
        } else {
            dismissEditSheet()
        }
    }

    fun onConfirmDelete() {
        if (deleteSubmitting) return
        deleteSubmitting = true
        actionError = null
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    deleteIssueComment(
                        client = context.client,
                        accessToken = context.accessToken,
                        repository = context.repository,
                        commentId = comment.commentId,
                        isOffline = context.isOffline,
                    )
                }
            withContext(Dispatchers.Main.immediate) {
                deleteSubmitting = false
                showDeleteDialog = false
                if (result is DeleteCommentResult.Success) {
                    onCommentDeleted()
                } else {
                    actionError = deleteErrorMessage(result, context.onSessionExpired)
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CommentHeaderRow(
            commentId = comment.commentId,
            author = comment.author,
            canManage = canManage,
            actionsEnabled = !editSubmitting && !deleteSubmitting,
            headerSubtitle = headerSubtitle,
            onEditClick = {
                editBodyText = comment.body.orEmpty()
                editFieldError = null
                editError = null
                showDiscardEditDialog = false
                showEditSheet = true
            },
            onDeleteClick = {
                actionError = null
                showDeleteDialog = true
            },
        )
        GitHubMarkdownContent(comment.body?.takeIf(String::isNotBlank) ?: "Comentário sem texto.")
        CommentReactionsRow(
            commentId = comment.commentId,
            reactions = comment.reactions,
            userReactions = comment.userReactions,
            isOffline = context.isOffline,
            busy = isBusy,
            onToggleReaction = ::onToggleReaction,
        )
        if (actionError != null) {
            AccessibleStatusBanner(
                text = actionError.orEmpty(),
                isError = true,
                modifier = Modifier.testTag("comment_action_error_${comment.commentId}"),
            )
        }
    }

    if (showEditSheet) {
        CommentEditBottomSheet(
            state =
                CommentEditSheetState(
                    commentId = comment.commentId,
                    bodyText = editBodyText,
                    draftKey = editDraftKey,
                    hasUnsavedChanges = hasUnsavedEditChanges,
                    submitting = editSubmitting,
                    fieldError = editFieldError,
                    submitError = editError,
                    mentionLogins = context.mentionLogins,
                    mentionsLoading = context.mentionsLoading,
                ),
            onBodyChange = {
                editBodyText = it
                if (editFieldError != null && it.isNotBlank()) editFieldError = null
            },
            onDismiss = ::requestDismissEditSheet,
            onSave = ::onSaveEdit,
        )
    }

    if (showDiscardEditDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardEditDialog = false },
            modifier = Modifier.testTag("comment_edit_discard_dialog"),
            title = { Text("Descartar alterações?") },
            text = { Text("As alterações não salvas deste comentário serão descartadas.") },
            confirmButton = {
                Button(
                    onClick = ::dismissEditSheet,
                    modifier = Modifier.testTag("comment_edit_discard_confirm"),
                ) {
                    Text("Descartar")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDiscardEditDialog = false },
                    modifier = Modifier.testTag("comment_edit_discard_cancel"),
                ) {
                    Text("Continuar editando")
                }
            },
        )
    }

    if (showDeleteDialog) {
        CommentDeleteConfirmationDialog(
            submitting = deleteSubmitting,
            onDismiss = { if (!deleteSubmitting) showDeleteDialog = false },
            onConfirm = ::onConfirmDelete,
        )
    }
}

private data class EditCommentUiOutcome(
    val updated: GitHubIssueComment? = null,
    val fieldError: String? = null,
    val submitError: String? = null,
)

private fun handleEditCommentResult(
    result: UpdateCommentResult,
    onSessionExpired: () -> Unit,
): EditCommentUiOutcome =
    when (result) {
        is UpdateCommentResult.Success -> {
            EditCommentUiOutcome(updated = result.comment)
        }

        UpdateCommentResult.EmptyBody -> {
            EditCommentUiOutcome(fieldError = "O comentário não pode ficar em branco.")
        }

        UpdateCommentResult.Offline -> {
            EditCommentUiOutcome(submitError = "Não é possível editar comentários no modo offline.")
        }

        is UpdateCommentResult.Failure -> {
            if (result.error == GitHubHttpError.UNAUTHORIZED) onSessionExpired()
            val message =
                if (result.statusCode == HTTP_FORBIDDEN) {
                    "Você não tem permissão para editar este comentário."
                } else {
                    result.error.userMessage
                }
            EditCommentUiOutcome(submitError = message)
        }
    }

private fun deleteErrorMessage(
    result: DeleteCommentResult,
    onSessionExpired: () -> Unit,
): String? =
    when (result) {
        DeleteCommentResult.Success -> {
            null
        }

        DeleteCommentResult.Offline -> {
            "Não é possível excluir comentários no modo offline."
        }

        is DeleteCommentResult.Failure -> {
            if (result.error == GitHubHttpError.UNAUTHORIZED) onSessionExpired()
            if (result.statusCode == HTTP_FORBIDDEN) {
                "Você não tem permissão para excluir este comentário."
            } else {
                result.error.userMessage
            }
        }
    }

private fun handleReactionToggleResult(
    result: ToggleCommentReactionResult,
    onSessionExpired: () -> Unit,
    onReactionsChanged: (CommentReactionCounts, Set<ReactionType>) -> Unit,
): String? =
    when (result) {
        is ToggleCommentReactionResult.Success -> {
            onReactionsChanged(result.reactions, result.userReactions)
            null
        }

        ToggleCommentReactionResult.Offline -> {
            "Não é possível reagir no modo offline."
        }

        is ToggleCommentReactionResult.Failure -> {
            if (result.error == GitHubHttpError.UNAUTHORIZED) onSessionExpired()
            if (result.statusCode == HTTP_FORBIDDEN) {
                "Você não tem permissão para reagir a este comentário."
            } else {
                result.error.userMessage
            }
        }
    }

@Suppress("LongParameterList")
@Composable
private fun CommentHeaderRow(
    commentId: Long,
    author: String?,
    canManage: Boolean,
    actionsEnabled: Boolean,
    headerSubtitle: (@Composable () -> Unit)?,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    var menuExpanded by remember(commentId) { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(author?.let { "@$it" } ?: "Autor indisponível", fontWeight = FontWeight.SemiBold)
            headerSubtitle?.invoke()
        }
        if (canManage) {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    enabled = actionsEnabled,
                    modifier = Modifier.testTag("comment_menu_$commentId"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "Ações do comentário",
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("Editar") },
                        onClick = {
                            menuExpanded = false
                            onEditClick()
                        },
                        modifier = Modifier.testTag("comment_edit_action_$commentId"),
                    )
                    DropdownMenuItem(
                        text = { Text("Excluir", color = MaterialTheme.colorScheme.error) },
                        onClick = {
                            menuExpanded = false
                            onDeleteClick()
                        },
                        modifier = Modifier.testTag("comment_delete_action_$commentId"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList")
@Composable
private fun CommentReactionsRow(
    commentId: Long,
    reactions: CommentReactionCounts,
    userReactions: Set<ReactionType>,
    isOffline: Boolean,
    busy: Boolean,
    onToggleReaction: (ReactionType) -> Unit,
) {
    val nonZero = reactions.nonZeroEntries()
    if (nonZero.isEmpty() && isOffline) return

    var pickerExpanded by remember(commentId) { mutableStateOf(false) }

    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag("comment_reactions_row_$commentId"),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        nonZero.forEach { (type, count) ->
            FilterChip(
                selected = type in userReactions,
                onClick = { onToggleReaction(type) },
                enabled = !isOffline && !busy,
                label = { Text("${type.emoji} $count") },
                modifier =
                    Modifier
                        .testTag("comment_reaction_chip_${commentId}_${type.apiValue}")
                        .semantics { contentDescription = "${type.label}: $count" },
            )
        }
        if (!isOffline) {
            Box {
                AssistChip(
                    onClick = { pickerExpanded = true },
                    enabled = !busy,
                    label = { Text("+") },
                    modifier =
                        Modifier
                            .testTag("comment_reaction_add_$commentId")
                            .semantics { contentDescription = "Adicionar reação" },
                )
                DropdownMenu(
                    expanded = pickerExpanded,
                    onDismissRequest = { pickerExpanded = false },
                    modifier = Modifier.testTag("comment_reaction_picker_$commentId"),
                ) {
                    ReactionType.entries.forEach { type ->
                        DropdownMenuItem(
                            text = { Text("${type.emoji} ${type.label}") },
                            onClick = {
                                pickerExpanded = false
                                onToggleReaction(type)
                            },
                            modifier = Modifier.testTag("comment_reaction_option_${commentId}_${type.apiValue}"),
                        )
                    }
                }
            }
        }
    }
}

private data class CommentEditSheetState(
    val commentId: Long,
    val bodyText: String,
    val draftKey: String,
    val hasUnsavedChanges: Boolean,
    val submitting: Boolean,
    val fieldError: String?,
    val submitError: String?,
    val mentionLogins: List<String>,
    val mentionsLoading: Boolean,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommentEditBottomSheet(
    state: CommentEditSheetState,
    onBodyChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val latestState by rememberUpdatedState(state)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val sheetState =
        rememberModalBottomSheetState(skipPartiallyExpanded = true) { target ->
            val block = target == SheetValue.Hidden && (latestState.submitting || latestState.hasUnsavedChanges)
            if (block && !latestState.submitting) latestOnDismiss()
            !block
        }

    ModalBottomSheet(
        onDismissRequest = { if (!state.submitting) onDismiss() },
        sheetState = sheetState,
        modifier = Modifier.testTag("comment_edit_sheet"),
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
            Text(
                text = "Editar comentário",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.accessibleHeading().testTag("comment_edit_title"),
            )
            MarkdownEditor(
                value = state.bodyText,
                onValueChange = onBodyChange,
                label = "Comentário",
                placeholder = "Atualize seu comentário",
                fieldTag = "comment_edit_input",
                isError = state.fieldError != null,
                supportingText = state.fieldError,
                enabled = !state.submitting,
                minLines = 3,
                maxLines = 8,
                draftKey = state.draftKey,
                mentionLogins = state.mentionLogins,
                mentionsLoading = state.mentionsLoading,
                draftRecoveryMessage = "Rascunho salvo encontrado para este comentário",
            )
            if (state.submitError != null) {
                AccessibleStatusBanner(
                    text = state.submitError,
                    isError = true,
                    modifier = Modifier.testTag("comment_edit_error_${state.commentId}"),
                )
            }
            CommentEditSheetActions(state.submitting, onDismiss, onSave)
        }
    }
}

@Composable
private fun CommentEditSheetActions(
    submitting: Boolean,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onDismiss,
            enabled = !submitting,
            modifier = Modifier.testTag("comment_edit_cancel"),
        ) {
            Text("Cancelar")
        }
        Spacer(Modifier.width(12.dp))
        Button(
            onClick = onSave,
            enabled = !submitting,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.testTag("comment_edit_save"),
        ) {
            if (submitting) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp).testTag("comment_edit_progress"),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
                Spacer(Modifier.width(8.dp))
                Text("Salvando…")
            } else {
                Text("Salvar")
            }
        }
    }
}

@Composable
internal fun commentDeleteConfirmButtonColors(): ButtonColors =
    ButtonDefaults.buttonColors(
        containerColor = MaterialTheme.colorScheme.error,
        contentColor = MaterialTheme.colorScheme.onError,
    )

@Composable
private fun CommentDeleteConfirmationDialog(
    submitting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        modifier = Modifier.testTag("comment_delete_dialog"),
        title = { Text("Excluir comentário?") },
        text = { Text("Esta ação não pode ser desfeita.") },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !submitting,
                colors = commentDeleteConfirmButtonColors(),
                modifier = Modifier.testTag("comment_delete_confirm"),
            ) {
                if (submitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp).testTag("comment_delete_progress"),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onError,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Excluindo…")
                } else {
                    Text("Excluir")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !submitting,
                modifier = Modifier.testTag("comment_delete_cancel"),
            ) {
                Text("Cancelar")
            }
        },
    )
}
