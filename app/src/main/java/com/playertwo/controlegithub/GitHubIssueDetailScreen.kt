package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal fun hasUnsavedIssueEditChanges(
    detail: GitHubIssueDetail,
    editTitle: String,
    editBody: String,
    editLabels: String,
    editAssignees: String,
): Boolean =
    editTitle != detail.issue.title ||
        editBody != detail.body.orEmpty() ||
        editLabels != detail.issue.labels.joinToString(", ") ||
        editAssignees != detail.issue.assignees.joinToString(", ")

@Composable
internal fun GitHubIssueDetailScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession,
    issue: GitHubIssue,
    onBack: () -> Unit,
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    isOffline: Boolean = session.isOffline,
    isActive: Boolean = true,
) {
    var refreshVersion by remember(issue.identity, session.accessToken) { mutableIntStateOf(0) }
    val loader =
        remember(client, session.accessToken, issue.identity, refreshVersion) {
            GitHubIssueDetailLoader(client, session.accessToken)
        }
    val pager =
        remember(client, session.accessToken, issue.identity, refreshVersion) {
            GitHubIssueCommentPager(client, session.accessToken, issue)
        }
    var detail by remember(issue.identity, session.accessToken) { mutableStateOf<GitHubIssueDetailResult?>(null) }
    var loadingDetail by remember(issue.identity, session.accessToken) { mutableStateOf(false) }
    var comments by remember(issue.identity, session.accessToken, refreshVersion) { mutableStateOf(emptyList<GitHubIssueComment>()) }
    var commentsLoaded by remember(issue.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var hasMoreComments by remember(issue.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var loadingComments by remember(issue.identity, session.accessToken, refreshVersion) { mutableStateOf(false) }
    var commentsError by remember(issue.identity, session.accessToken, refreshVersion) { mutableStateOf<String?>(null) }
    var commentsRetryAt by remember(issue.identity, session.accessToken, refreshVersion) { mutableStateOf<Long?>(null) }
    val sessionExpiryReported = remember(issue.identity, session.accessToken) { AtomicBoolean(false) }

    fun reportSessionExpiredOnce() {
        if (sessionExpiryReported.compareAndSet(false, true)) {
            onSessionExpired(session)
        }
    }
    val scope = rememberCoroutineScope()

    var newCommentText by rememberSaveable(issue.identity) { mutableStateOf("") }
    var commentSubmitting by remember { mutableStateOf(false) }
    var commentError by remember { mutableStateOf<String?>(null) }
    var commentFieldError by remember { mutableStateOf<String?>(null) }

    var editingIssue by rememberSaveable(issue.identity) { mutableStateOf(false) }
    var editTitle by rememberSaveable(issue.identity) { mutableStateOf("") }
    var editBody by rememberSaveable(issue.identity) { mutableStateOf("") }
    var editLabels by rememberSaveable(issue.identity) { mutableStateOf("") }
    var editAssignees by rememberSaveable(issue.identity) { mutableStateOf("") }
    var editSubmitting by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var editTitleError by remember { mutableStateOf<String?>(null) }
    var showDiscardEditDialog by rememberSaveable(issue.identity) { mutableStateOf(false) }
    val drafts = LocalMarkdownDraftStore.current
    val commentDraftKey = markdownDraftKey(session.user.login, issue.repository, "issue-${issue.number}-comment")
    val editDraftKey = markdownDraftKey(session.user.login, issue.repository, "issue-${issue.number}-edit")
    val mentionParticipants =
        buildList {
            issue.author?.let(::add)
            addAll(issue.assignees)
            addAll(comments.mapNotNull(GitHubIssueComment::author))
            (detail as? GitHubIssueDetailResult.Loaded)?.detail?.issue?.let { loaded ->
                loaded.author?.let(::add)
                addAll(loaded.assignees)
            }
        }
    val mentions =
        rememberMentionLogins(
            client = client,
            accessToken = session.accessToken,
            accountLogin = session.user.login,
            repository = issue.repository,
            participants = mentionParticipants,
            enabled = !isOffline,
            onUnauthorized = ::reportSessionExpiredOnce,
        )

    var stateChanging by remember { mutableStateOf(false) }
    var stateChangeError by remember { mutableStateOf<String?>(null) }
    var pendingStateChange by rememberSaveable(issue.identity) { mutableStateOf<GitHubIssueState?>(null) }

    suspend fun loadComments() {
        if (loadingComments || (commentsLoaded && !hasMoreComments && commentsError == null)) return
        loadingComments = true
        commentsError = null
        commentsRetryAt = null
        try {
            when (val result = withContext(Dispatchers.IO) { pager.loadNext() }) {
                is GitHubPageResult.Loaded -> {
                    comments = result.items
                    hasMoreComments = result.hasNext
                    commentsLoaded = true
                }

                is GitHubPageResult.RateLimited -> {
                    comments = result.items
                    commentsRetryAt = result.retryAtEpochMillis
                    commentsError = GitHubHttpError.RATE_LIMITED.userMessage
                }

                is GitHubPageResult.Failed -> {
                    comments = result.items
                    commentsError = result.message
                }
            }
        } finally {
            loadingComments = false
        }
    }

    fun exitEditMode() {
        showDiscardEditDialog = false
        scope.launch {
            deleteMarkdownDraft(drafts, editDraftKey)
            editingIssue = false
            editError = null
            editTitleError = null
        }
    }

    fun requestExitEditMode() {
        val loadedDetail = (detail as? GitHubIssueDetailResult.Loaded)?.detail
        if (
            loadedDetail != null &&
            hasUnsavedIssueEditChanges(
                detail = loadedDetail,
                editTitle = editTitle,
                editBody = editBody,
                editLabels = editLabels,
                editAssignees = editAssignees,
            )
        ) {
            showDiscardEditDialog = true
        } else {
            exitEditMode()
        }
    }

    val handleBack: () -> Unit = {
        if (!commentSubmitting && !editSubmitting && !stateChanging) {
            if (editingIssue) {
                requestExitEditMode()
            } else {
                onBack()
            }
        }
    }

    BackHandler(enabled = isActive, onBack = handleBack)
    LaunchedEffect(loader, issue.identity, refreshVersion) {
        loadingDetail = true
        detail = withContext(Dispatchers.IO) { loader.load(issue) }
        loadingDetail = false
    }
    LaunchedEffect(detail, pager, refreshVersion) {
        if (detail is GitHubIssueDetailResult.Loaded && !commentsLoaded) loadComments()
    }
    LaunchedEffect(detail, commentsError) {
        val expired =
            (detail as? GitHubIssueDetailResult.Failed)?.error == GitHubHttpError.UNAUTHORIZED ||
                commentsError == GitHubHttpError.UNAUTHORIZED.userMessage
        if (expired) reportSessionExpiredOnce()
    }
    DisposableEffect(pager) { onDispose { pager.cancel() } }
    DisposableEffect(loader) { onDispose { loader.cancel() } }

    ResponsiveScreenColumn(
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = handleBack, enabled = !commentSubmitting && !editSubmitting && !stateChanging) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Voltar às issues")
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onAppearance, enabled = !commentSubmitting && !editSubmitting && !stateChanging) {
                Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
            }
            IconButton(onClick = {
                refreshVersion++
                detail = null
            }, enabled = !loadingDetail && !commentSubmitting && !editSubmitting && !stateChanging) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar issue")
            }
        }

        when (val current = detail) {
            null -> {
                if (loadingDetail) LoadingIssueDetail()
            }

            GitHubIssueDetailResult.Removed -> {
                AccessibleStatusBanner(
                    text = "Esta issue foi removida do GitHub.",
                    isError = true,
                )
            }

            GitHubIssueDetailResult.Unavailable -> {
                Text("Esta issue não está disponível para sua conta.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            is GitHubIssueDetailResult.Failed -> {
                GitHubErrorBanner(
                    message = current.error.userMessage,
                    retryAtEpochMillis = current.retryAtEpochMillis,
                    retryEnabled = !loadingDetail,
                    onRetry = {
                        refreshVersion++
                        detail = null
                    },
                )
            }

            is GitHubIssueDetailResult.Loaded -> {
                if (editingIssue) {
                    Text(
                        "Editar issue",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.accessibleHeading(),
                    )
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = {
                            editTitle = it
                            if (editTitleError != null && it.isNotBlank()) editTitleError = null
                        },
                        label = { Text("Título *") },
                        isError = editTitleError != null,
                        supportingText = editTitleError?.let { error -> { Text(error, color = MaterialTheme.colorScheme.error) } },
                        enabled = !editSubmitting,
                        modifier = Modifier.fillMaxWidth().testTag("issue_edit_title_input"),
                    )
                    MarkdownEditor(
                        value = editBody,
                        onValueChange = { editBody = it },
                        label = "Descrição (opcional)",
                        fieldTag = "issue_edit_body_input",
                        enabled = !editSubmitting,
                        draftKey = editDraftKey,
                        mentionLogins = mentions.logins,
                        mentionsLoading = mentions.loading,
                    )
                    OutlinedTextField(
                        value = editLabels,
                        onValueChange = { editLabels = it },
                        label = { Text("Rótulos (separados por vírgula)") },
                        enabled = !editSubmitting,
                        modifier = Modifier.fillMaxWidth().testTag("issue_edit_labels_input"),
                    )
                    OutlinedTextField(
                        value = editAssignees,
                        onValueChange = { editAssignees = it },
                        label = { Text("Responsáveis (logins separados por vírgula)") },
                        enabled = !editSubmitting,
                        modifier = Modifier.fillMaxWidth().testTag("issue_edit_assignees_input"),
                    )
                    if (editError != null) {
                        AccessibleStatusBanner(
                            text = editError.orEmpty(),
                            isError = true,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = ::requestExitEditMode,
                            enabled = !editSubmitting,
                            modifier = Modifier.testTag("issue_edit_cancel_button"),
                        ) {
                            Text("Cancelar")
                        }
                        Button(
                            onClick = {
                                val trimmed = editTitle.trim()
                                if (trimmed.isEmpty()) {
                                    editTitleError = "O título da issue não pode ficar em branco."
                                    return@Button
                                }
                                editTitleError = null
                                editError = null
                                editSubmitting = true
                                val parsedLabels = editLabels.split(',').map(String::trim).filter(String::isNotEmpty)
                                val parsedAssignees = editAssignees.split(',').map(String::trim).filter(String::isNotEmpty)
                                scope.launch {
                                    val result =
                                        withContext(Dispatchers.IO) {
                                            editGitHubIssue(
                                                client = client,
                                                accessToken = session.accessToken,
                                                currentIssue = current.detail.issue,
                                                title = trimmed,
                                                body = editBody.trim().takeIf(String::isNotBlank),
                                                labels = parsedLabels,
                                                assignees = parsedAssignees,
                                                isOffline = isOffline,
                                            )
                                        }
                                    when (result) {
                                        is EditIssueResult.Success -> {
                                            deleteMarkdownDraft(drafts, editDraftKey)
                                            detail = GitHubIssueDetailResult.Loaded(result.detail)
                                            editingIssue = false
                                            editSubmitting = false
                                        }

                                        EditIssueResult.EmptyTitle -> {
                                            editTitleError = "O título da issue não pode ficar em branco."
                                            editSubmitting = false
                                        }

                                        EditIssueResult.Offline -> {
                                            editError = "Não é possível editar issues no modo offline."
                                            editSubmitting = false
                                        }

                                        is EditIssueResult.Failure -> {
                                            editSubmitting = false
                                            if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                reportSessionExpiredOnce()
                                            }
                                            if (result.statusCode == 403) {
                                                editError = "Você não tem permissão para editar esta issue."
                                            } else {
                                                editError = result.error.userMessage
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !editSubmitting,
                            modifier = Modifier.testTag("issue_edit_save_button"),
                        ) {
                            if (editSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp).testTag("issue_edit_progress"),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.size(8.dp))
                                Text("Salvando…")
                            } else {
                                Text("Salvar alterações")
                            }
                        }
                    }
                    if (showDiscardEditDialog) {
                        AlertDialog(
                            onDismissRequest = { showDiscardEditDialog = false },
                            title = { Text("Descartar alterações?") },
                            text = { Text("As alterações não salvas desta issue serão descartadas.") },
                            confirmButton = {
                                Button(
                                    onClick = ::exitEditMode,
                                    modifier = Modifier.testTag("issue_edit_discard_confirm_button"),
                                ) {
                                    Text("Descartar")
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    onClick = { showDiscardEditDialog = false },
                                    modifier = Modifier.testTag("issue_edit_discard_cancel_button"),
                                ) {
                                    Text("Continuar editando")
                                }
                            },
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                current.detail.issue.title,
                                fontSize = 26.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.accessibleHeading(),
                            )
                        }
                        if (!isOffline) {
                            TextButton(
                                onClick = {
                                    editTitle = current.detail.issue.title
                                    editBody = current.detail.body.orEmpty()
                                    editLabels =
                                        current.detail.issue.labels
                                            .joinToString(", ")
                                    editAssignees =
                                        current.detail.issue.assignees
                                            .joinToString(", ")
                                    editError = null
                                    editTitleError = null
                                    editingIssue = true
                                },
                                modifier = Modifier.testTag("issue_edit_button"),
                            ) {
                                Text("Editar")
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${current.detail.issue.repository} · #${current.detail.issue.number} · ${if (current.detail.issue.state == GitHubIssueState.OPEN) "Aberta" else "Fechada"}",
                            color = if (current.detail.issue.state == GitHubIssueState.OPEN) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!isOffline) {
                            val isOpen = current.detail.issue.state == GitHubIssueState.OPEN
                            val actionText = if (isOpen) "Fechar issue" else "Reabrir issue"
                            val targetState = if (isOpen) GitHubIssueState.CLOSED else GitHubIssueState.OPEN
                            Button(
                                onClick = {
                                    pendingStateChange = targetState
                                },
                                enabled = !stateChanging && !commentSubmitting && !editSubmitting,
                                modifier = Modifier.testTag(if (isOpen) "issue_close_button" else "issue_reopen_button"),
                            ) {
                                if (stateChanging) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp).testTag("issue_state_progress"),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                    Spacer(Modifier.size(6.dp))
                                    Text("Atualizando…")
                                } else {
                                    Text(actionText)
                                }
                            }
                            val targetStateToConfirm = pendingStateChange
                            if (targetStateToConfirm != null) {
                                val closing = targetStateToConfirm == GitHubIssueState.CLOSED
                                val dialogTitle = if (closing) "Fechar issue?" else "Reabrir issue?"
                                val dialogBody =
                                    if (closing) {
                                        "Deseja fechar a issue #${current.detail.issue.number} em ${current.detail.issue.repository}? Você poderá reabri-la depois."
                                    } else {
                                        "Deseja reabrir a issue #${current.detail.issue.number} em ${current.detail.issue.repository}?"
                                    }
                                val confirmLabel = if (closing) "Fechar issue" else "Reabrir issue"
                                AlertDialog(
                                    onDismissRequest = { pendingStateChange = null },
                                    title = { Text(dialogTitle) },
                                    text = { Text(dialogBody) },
                                    confirmButton = {
                                        Button(
                                            onClick = {
                                                pendingStateChange = null
                                                stateChanging = true
                                                stateChangeError = null
                                                scope.launch {
                                                    val result =
                                                        withContext(Dispatchers.IO) {
                                                            updateIssueState(
                                                                client = client,
                                                                accessToken = session.accessToken,
                                                                currentIssue = current.detail.issue,
                                                                newState = targetStateToConfirm,
                                                                isOffline = isOffline,
                                                            )
                                                        }
                                                    stateChanging = false
                                                    when (result) {
                                                        is MutateIssueStateResult.Success -> {
                                                            detail = GitHubIssueDetailResult.Loaded(result.detail)
                                                        }

                                                        is MutateIssueStateResult.Failure -> {
                                                            if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                                reportSessionExpiredOnce()
                                                            }
                                                            stateChangeError =
                                                                if (result.statusCode == 403) {
                                                                    "Você não tem permissão para alterar o estado desta issue."
                                                                } else {
                                                                    result.error.userMessage
                                                                }
                                                        }

                                                        MutateIssueStateResult.Offline -> {
                                                            stateChangeError = "Não é possível alterar o estado da issue no modo offline."
                                                        }
                                                    }
                                                }
                                            },
                                            modifier = Modifier.testTag("issue_state_confirm_button"),
                                        ) {
                                            Text(confirmLabel)
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(
                                            onClick = { pendingStateChange = null },
                                            modifier = Modifier.testTag("issue_state_dismiss_button"),
                                        ) {
                                            Text("Cancelar")
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (stateChangeError != null) {
                        AccessibleStatusBanner(
                            text = stateChangeError.orEmpty(),
                            isError = true,
                        )
                    }
                    Text(
                        "Por ${current.detail.issue.author
                            ?.let { "@$it" } ?: "autor indisponível"}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val assigneesText =
                        if (current.detail.issue.assignees
                                .isNotEmpty()
                        ) {
                            "Responsáveis: " +
                                current.detail.issue.assignees
                                    .joinToString(", ") { "@$it" }
                        } else {
                            "Sem responsáveis"
                        }
                    Text(assigneesText, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("issue_assignees_text"))
                    val labelsText =
                        if (current.detail.issue.labels
                                .isNotEmpty()
                        ) {
                            "Rótulos: " +
                                current.detail.issue.labels
                                    .joinToString(" · ")
                        } else {
                            "Sem rótulos"
                        }
                    Text(labelsText, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.testTag("issue_labels_text"))
                    AccessibleSectionHeading("Descrição")
                    GitHubMarkdownContent(current.detail.body?.takeIf(String::isNotBlank) ?: "Sem descrição.")
                }

                AccessibleSectionHeading("Comentários")
                if (!commentsLoaded && loadingComments) LoadingIssueDetail("Carregando comentários…")
                if (commentsLoaded && comments.isEmpty() && commentsError == null) {
                    Text("Esta issue ainda não tem comentários.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                comments.forEach { comment -> IssueCommentCard(comment) }
                commentsError?.let { message ->
                    GitHubErrorBanner(
                        message = message,
                        retryAtEpochMillis = commentsRetryAt,
                        retryEnabled = !loadingComments,
                        retryButtonTag = "issue-comments-retry",
                        onRetry = { scope.launch { loadComments() } },
                    )
                }
                if (hasMoreComments && commentsError == null) {
                    TextButton(
                        onClick = { scope.launch { loadComments() } },
                        enabled = !loadingComments,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (loadingComments) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                        } else {
                            Text("Carregar mais comentários")
                        }
                    }
                }

                if (isOffline) {
                    AccessibleStatusBanner(
                        text = "Modo offline: Conexão necessária para comentar ou editar issues.",
                        isError = true,
                    )
                } else {
                    AccessibleSectionHeading("Novo comentário", fontSize = 18.sp)
                    MarkdownEditor(
                        value = newCommentText,
                        onValueChange = {
                            newCommentText = it
                            if (commentFieldError != null && it.isNotBlank()) commentFieldError = null
                        },
                        label = "Escreva um comentário…",
                        placeholder = "Deixe sua resposta ou atualização",
                        fieldTag = "issue_comment_input",
                        isError = commentFieldError != null,
                        supportingText = commentFieldError,
                        enabled = !commentSubmitting,
                        minLines = 3,
                        draftKey = commentDraftKey,
                        mentionLogins = mentions.logins,
                        mentionsLoading = mentions.loading,
                    )
                    if (commentError != null) {
                        AccessibleStatusBanner(
                            text = commentError.orEmpty(),
                            isError = true,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Button(
                            onClick = {
                                val trimmed = newCommentText.trim()
                                if (trimmed.isEmpty()) {
                                    commentFieldError = "O comentário não pode ficar em branco."
                                    return@Button
                                }
                                commentFieldError = null
                                commentError = null
                                commentSubmitting = true
                                scope.launch {
                                    val result =
                                        withContext(Dispatchers.IO) {
                                            createIssueComment(
                                                client = client,
                                                accessToken = session.accessToken,
                                                repository = current.detail.issue.repository,
                                                issueNumber = current.detail.issue.number,
                                                body = trimmed,
                                                isOffline = isOffline,
                                            )
                                        }
                                    when (result) {
                                        is CreateIssueCommentResult.Success -> {
                                            deleteMarkdownDraft(drafts, commentDraftKey)
                                            comments = comments + result.comment
                                            newCommentText = ""
                                            commentSubmitting = false
                                        }

                                        CreateIssueCommentResult.EmptyBody -> {
                                            commentFieldError = "O comentário não pode ficar em branco."
                                            commentSubmitting = false
                                        }

                                        CreateIssueCommentResult.Offline -> {
                                            commentError = "Não é possível comentar no modo offline."
                                            commentSubmitting = false
                                        }

                                        is CreateIssueCommentResult.Failure -> {
                                            commentSubmitting = false
                                            if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                reportSessionExpiredOnce()
                                            }
                                            if (result.statusCode == 403) {
                                                commentError = "Você não tem permissão para comentar nesta issue."
                                            } else {
                                                commentError = result.error.userMessage
                                            }
                                        }
                                    }
                                }
                            },
                            enabled = !commentSubmitting,
                            modifier = Modifier.testTag("issue_comment_submit_button"),
                        ) {
                            if (commentSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp).testTag("issue_comment_progress"),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(Modifier.size(8.dp))
                                Text("Enviando…")
                            } else {
                                Text("Comentar")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IssueCommentCard(comment: GitHubIssueComment) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(comment.author?.let { "@$it" } ?: "Autor indisponível", fontWeight = FontWeight.SemiBold)
            comment.createdAt?.let { instant ->
                Text(
                    DateTimeFormatter
                        .ofLocalizedDateTime(FormatStyle.MEDIUM)
                        .withLocale(Locale.forLanguageTag("pt-BR"))
                        .withZone(ZoneId.systemDefault())
                        .format(instant),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
            GitHubMarkdownContent(comment.body?.takeIf(String::isNotBlank) ?: "Comentário sem texto.")
        }
    }
}

@Composable
private fun LoadingIssueDetail(label: String = "Carregando issue do GitHub…") {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator()
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
