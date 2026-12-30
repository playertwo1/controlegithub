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
import androidx.compose.runtime.key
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
    editLabels: List<String>,
    editAssignees: List<String>,
): Boolean =
    editTitle != detail.issue.title ||
        editBody != detail.body.orEmpty() ||
        editLabels != detail.issue.labels ||
        editAssignees != detail.issue.assignees

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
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
    cacheStore: GitHubCacheStore? = null,
    isActive: Boolean = true,
) {
    var refreshVersion by remember(issue.identity, session.accessToken) { mutableIntStateOf(0) }
    val loader =
        remember(client, session.accessToken, issue.identity, refreshVersion, cacheStore, session.user.login) {
            GitHubIssueDetailLoader(
                client = client,
                accessToken = session.accessToken,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
            )
        }
    val pager =
        remember(client, session.accessToken, issue.identity, refreshVersion, cacheStore, session.user.login) {
            GitHubIssueCommentPager(
                client = client,
                accessToken = session.accessToken,
                issue = issue,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
            )
        }
    val offlineReconnect = LocalOfflineReconnect.current
    var detail by remember(issue.identity, session.accessToken) { mutableStateOf<GitHubIssueDetailResult?>(null) }
    var loadingDetail by remember(issue.identity, session.accessToken) { mutableStateOf(false) }
    val commentsState =
        rememberPagedListState(
            pager = pager,
            stateKey = Triple(issue.identity, session.accessToken, refreshVersion),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubIssueCommentPager::cancel,
        )
    val comments = commentsState.items
    val commentsLoaded = commentsState.loaded
    val hasMoreComments = commentsState.hasNext
    val loadingComments = commentsState.loading
    val commentsError = commentsState.errorMessage
    val commentsRetryAt = commentsState.retryAt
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
    val commentReactionCache = remember(issue.identity, session.accessToken, refreshVersion) { CommentReactionCache() }
    var userReactionsByComment by remember(issue.identity, session.accessToken, refreshVersion) {
        mutableStateOf<Map<Long, Set<ReactionType>>>(emptyMap())
    }
    // Só o que foi enviado daqui entra com movimento; o que veio na leitura já estava na conversa.
    var sentCommentIds by remember(issue.identity, session.accessToken, refreshVersion) {
        mutableStateOf<Set<Long>>(emptySet())
    }

    var editingIssue by rememberSaveable(issue.identity) { mutableStateOf(false) }
    var editTitle by rememberSaveable(issue.identity) { mutableStateOf("") }
    var editBody by rememberSaveable(issue.identity) { mutableStateOf("") }
    var editLabels by rememberSaveable(issue.identity, stateSaver = StringListSaver) {
        mutableStateOf(emptyList())
    }
    var editAssignees by rememberSaveable(issue.identity, stateSaver = StringListSaver) {
        mutableStateOf(emptyList())
    }
    var activeEditPicker by rememberSaveable(issue.identity) { mutableStateOf<IssueMetadataPickerKind?>(null) }
    var editSubmitting by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var editTitleError by remember { mutableStateOf<String?>(null) }
    var showDiscardEditDialog by rememberSaveable(issue.identity) { mutableStateOf(false) }
    val metadataController =
        rememberRepositoryIssueMetadataController(
            client = client,
            accessToken = session.accessToken,
            repository = issue.repository,
            onUnauthorized = ::reportSessionExpiredOnce,
        )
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

    fun exitEditMode() {
        showDiscardEditDialog = false
        activeEditPicker = null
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
    LaunchedEffect(editingIssue, activeEditPicker, metadataController) {
        if (editingIssue) {
            activeEditPicker?.let(metadataController::ensureLoaded)
        }
    }
    LaunchedEffect(loader, issue.identity, refreshVersion, isOffline) {
        loadingDetail = true
        val loaded = withContext(Dispatchers.IO) { loader.load(issue) }
        withContext(Dispatchers.Main.immediate) {
            detail = loaded
            loadingDetail = false
        }
    }
    LaunchedEffect(pager, refreshVersion) {
        commentsState.loadNext()
    }
    LaunchedEffect(detail, commentsError) {
        val expired =
            (detail as? GitHubIssueDetailResult.Failed)?.error == GitHubHttpError.UNAUTHORIZED ||
                commentsError == GitHubHttpError.UNAUTHORIZED.userMessage
        if (expired) reportSessionExpiredOnce()
    }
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

        val current = detail
        val isFallbackOffline =
            current is GitHubIssueDetailResult.Failed &&
                current.error != GitHubHttpError.UNAUTHORIZED &&
                (isOffline || session.isOffline)
        val effectiveOffline =
            isOffline ||
                (current is GitHubIssueDetailResult.Loaded && current.isOfflineCache) ||
                isFallbackOffline
        val displayedDetail =
            when {
                current is GitHubIssueDetailResult.Loaded -> current.detail
                isFallbackOffline -> GitHubIssueDetail(issue = issue, body = null)
                else -> null
            }
        val displayedCachedAt = (current as? GitHubIssueDetailResult.Loaded)?.cachedAtMillis

        when {
            current == null -> {
                if (loadingDetail) LoadingIssueDetail()
            }

            current is GitHubIssueDetailResult.Removed -> {
                AccessibleStatusBanner(
                    text = "Esta issue foi removida do GitHub.",
                    isError = true,
                )
            }

            current is GitHubIssueDetailResult.Unavailable -> {
                Text("Esta issue não está disponível para sua conta.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            current is GitHubIssueDetailResult.Failed && !isFallbackOffline -> {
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

            displayedDetail != null -> {
                if (effectiveOffline) {
                    OfflineCacheBadge(
                        cachedAtMillis = displayedCachedAt,
                        message =
                            if (isFallbackOffline) {
                                "Modo offline · Exibindo resumo salvo em memória · Reconecta automaticamente"
                            } else {
                                null
                            },
                        onReconnect = {
                            offlineReconnect?.invoke()
                            refreshVersion++
                        },
                    )
                }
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
                    IssueMetadataSection(
                        selectedLabels = editLabels,
                        selectedAssignees = editAssignees,
                        availableLabels = metadataController.labels,
                        enabled = !editSubmitting,
                        testTagPrefix = "issue_edit",
                        labelsError = metadataController.labelsError,
                        assigneesError = metadataController.assigneesError,
                        onOpenPicker = { kind ->
                            metadataController.ensureLoaded(kind)
                            activeEditPicker = kind
                        },
                        onRemoveLabel = { label -> editLabels = toggleMetadataSelection(editLabels, label) },
                        onRemoveAssignee = { login ->
                            editAssignees = toggleMetadataSelection(editAssignees, login)
                        },
                        onRetryMetadata = { kind -> metadataController.reload(kind) },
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
                                val labelsToSave = editLabels
                                val assigneesToSave = editAssignees
                                scope.launch {
                                    val result =
                                        withContext(Dispatchers.IO) {
                                            editGitHubIssue(
                                                client = client,
                                                accessToken = session.accessToken,
                                                currentIssue = displayedDetail.issue,
                                                title = trimmed,
                                                body = editBody.trim().takeIf(String::isNotBlank),
                                                labels = labelsToSave,
                                                assignees = assigneesToSave,
                                                isOffline = effectiveOffline,
                                            )
                                        }
                                    when (result) {
                                        is EditIssueResult.Success -> {
                                            deleteMarkdownDraft(drafts, editDraftKey)
                                            withContext(Dispatchers.Main.immediate) {
                                                detail = GitHubIssueDetailResult.Loaded(result.detail)
                                                editingIssue = false
                                                editSubmitting = false
                                            }
                                        }

                                        EditIssueResult.EmptyTitle -> {
                                            withContext(Dispatchers.Main.immediate) {
                                                editTitleError = "O título da issue não pode ficar em branco."
                                                editSubmitting = false
                                            }
                                        }

                                        EditIssueResult.Offline -> {
                                            withContext(Dispatchers.Main.immediate) {
                                                editError = "Não é possível editar issues no modo offline."
                                                editSubmitting = false
                                            }
                                        }

                                        is EditIssueResult.Failure -> {
                                            withContext(Dispatchers.Main.immediate) {
                                                editSubmitting = false
                                                if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                                    reportSessionExpiredOnce()
                                                }
                                                if (result.statusCode == 403) {
                                                    editError = "Você não tem permissão para editar esta issue."
                                                } else if (result.statusCode == ISSUE_HTTP_UNPROCESSABLE_ENTITY) {
                                                    editError =
                                                        "Não foi possível validar as alterações da issue " +
                                                        "(verifique rótulos e responsáveis selecionados)."
                                                } else {
                                                    editError = result.error.userMessage
                                                }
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
                    activeEditPicker?.let { kind ->
                        IssueMetadataPickerSheet(
                            model =
                                buildIssueMetadataPickerSheetModel(
                                    kind = kind,
                                    controller = metadataController,
                                    selectedLabels = editLabels,
                                    selectedAssignees = editAssignees,
                                    testTagPrefix = "issue_edit",
                                ),
                            onToggleOption = { key ->
                                when (kind) {
                                    IssueMetadataPickerKind.LABELS -> {
                                        editLabels = toggleMetadataSelection(editLabels, key)
                                    }

                                    IssueMetadataPickerKind.ASSIGNEES -> {
                                        editAssignees = toggleMetadataSelection(editAssignees, key)
                                    }
                                }
                            },
                            onRetry = { metadataController.reload(kind) },
                            onDismiss = { activeEditPicker = null },
                        )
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
                                displayedDetail.issue.title,
                                fontSize = 26.sp,
                                lineHeight = 32.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.accessibleHeading(),
                            )
                        }
                        if (!effectiveOffline) {
                            TextButton(
                                onClick = {
                                    editTitle = displayedDetail.issue.title
                                    editBody = displayedDetail.body.orEmpty()
                                    editLabels = displayedDetail.issue.labels
                                    editAssignees = displayedDetail.issue.assignees
                                    activeEditPicker = null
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
                        val issueIsOpen = displayedDetail.issue.state == GitHubIssueState.OPEN
                        val issueStateLabel = if (issueIsOpen) "Aberta" else "Fechada"
                        Text(
                            "${displayedDetail.issue.repository} · #${displayedDetail.issue.number} · $issueStateLabel",
                            color =
                                if (issueIsOpen) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!effectiveOffline) {
                            val isOpen = displayedDetail.issue.state == GitHubIssueState.OPEN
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
                                val issueRef =
                                    "#${displayedDetail.issue.number} em ${displayedDetail.issue.repository}"
                                val dialogBody =
                                    if (closing) {
                                        "Deseja fechar a issue $issueRef? Você poderá reabri-la depois."
                                    } else {
                                        "Deseja reabrir a issue $issueRef?"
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
                                                                currentIssue = displayedDetail.issue,
                                                                newState = targetStateToConfirm,
                                                                isOffline = effectiveOffline,
                                                            )
                                                        }
                                                    withContext(Dispatchers.Main.immediate) {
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
                        "Por ${displayedDetail.issue.author
                            ?.let { "@$it" } ?: "autor indisponível"}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val assigneesText =
                        if (displayedDetail.issue.assignees
                                .isNotEmpty()
                        ) {
                            "Responsáveis: " +
                                displayedDetail.issue.assignees
                                    .joinToString(", ") { "@$it" }
                        } else {
                            "Sem responsáveis"
                        }
                    Text(assigneesText, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("issue_assignees_text"))
                    val labelsText =
                        if (displayedDetail.issue.labels
                                .isNotEmpty()
                        ) {
                            "Rótulos: " +
                                displayedDetail.issue.labels
                                    .joinToString(" · ")
                        } else {
                            "Sem rótulos"
                        }
                    Text(labelsText, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.testTag("issue_labels_text"))
                    AccessibleSectionHeading("Descrição")
                    val fallbackBodyText =
                        if (isFallbackOffline) {
                            "Descrição indisponível no modo offline sem cache salvo."
                        } else {
                            "Sem descrição."
                        }
                    GitHubMarkdownContent(displayedDetail.body?.takeIf(String::isNotBlank) ?: fallbackBodyText)
                }

                AccessibleSectionHeading("Comentários")
                if (!commentsLoaded && loadingComments) LoadingIssueDetail("Carregando comentários…")
                if (commentsLoaded && comments.isEmpty() && commentsError == null) {
                    Text("Esta issue ainda não tem comentários.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (isFallbackOffline && comments.isEmpty() && !loadingComments) {
                    Text(
                        "Comentários indisponíveis no modo offline sem cache salvo.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val commentActionContext =
                    CommentActionContext(
                        client = client,
                        accessToken = session.accessToken,
                        repository = displayedDetail.issue.repository,
                        currentUserLogin = session.user.login,
                        isOffline = effectiveOffline,
                        reactionCache = commentReactionCache,
                        mentionLogins = mentions.logins,
                        mentionsLoading = mentions.loading,
                        onSessionExpired = ::reportSessionExpiredOnce,
                    )
                comments.forEach { comment ->
                    key(comment.id) {
                        ArrivingItem(isNew = comment.id in sentCommentIds) {
                            IssueCommentCard(
                                comment = comment,
                                userReactions = userReactionsByComment[comment.id].orEmpty(),
                                actionContext = commentActionContext,
                                onCommentUpdated = { updated ->
                                    commentsState.updateItems { items ->
                                        items.map { item ->
                                            if (item.id == comment.id) {
                                                item.copy(body = updated.body, reactions = updated.reactions)
                                            } else {
                                                item
                                            }
                                        }
                                    }
                                },
                                onCommentDeleted = {
                                    commentsState.updateItems { items -> items.filterNot { it.id == comment.id } }
                                    userReactionsByComment = userReactionsByComment - comment.id
                                },
                                onReactionsChanged = { reactions, userReactions ->
                                    commentsState.updateItems { items ->
                                        items.map { if (it.id == comment.id) it.copy(reactions = reactions) else it }
                                    }
                                    userReactionsByComment = userReactionsByComment + (comment.id to userReactions)
                                },
                            )
                        }
                    }
                }
                commentsError?.let { message ->
                    GitHubErrorBanner(
                        message = message,
                        retryAtEpochMillis = commentsRetryAt,
                        retryEnabled = !loadingComments,
                        retryButtonTag = "issue-comments-retry",
                        onRetry = { scope.launch { commentsState.loadNext() } },
                    )
                }
                if (hasMoreComments && commentsError == null) {
                    PagedLoadMoreButton(
                        label = "Carregar mais comentários",
                        loading = loadingComments,
                        onClick = { scope.launch { commentsState.loadNext() } },
                    )
                }

                if (effectiveOffline) {
                    AccessibleStatusBanner(
                        text = "Modo offline: Conexão necessária para comentar ou editar issues.",
                        isError = true,
                        modifier = Modifier.testTag("issue_comment_offline_banner"),
                        actionLabel = if (offlineReconnect != null) "Reconectar" else null,
                        onAction =
                            offlineReconnect?.let { reconnect ->
                                {
                                    reconnect()
                                    refreshVersion++
                                }
                            },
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
                                                repository = displayedDetail.issue.repository,
                                                issueNumber = displayedDetail.issue.number,
                                                body = trimmed,
                                                isOffline = effectiveOffline,
                                            )
                                        }
                                    when (result) {
                                        is CreateIssueCommentResult.Success -> {
                                            deleteMarkdownDraft(drafts, commentDraftKey)
                                            withContext(Dispatchers.Main.immediate) {
                                                sentCommentIds = sentCommentIds + result.comment.id
                                                commentsState.updateItems { it + result.comment }
                                                newCommentText = ""
                                                commentSubmitting = false
                                            }
                                        }

                                        CreateIssueCommentResult.EmptyBody -> {
                                            withContext(Dispatchers.Main.immediate) {
                                                commentFieldError = "O comentário não pode ficar em branco."
                                                commentSubmitting = false
                                            }
                                        }

                                        CreateIssueCommentResult.Offline -> {
                                            withContext(Dispatchers.Main.immediate) {
                                                commentError = "Não é possível comentar no modo offline."
                                                commentSubmitting = false
                                            }
                                        }

                                        is CreateIssueCommentResult.Failure -> {
                                            withContext(Dispatchers.Main.immediate) {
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

@Suppress("LongParameterList")
@Composable
private fun IssueCommentCard(
    comment: GitHubIssueComment,
    userReactions: Set<ReactionType>,
    actionContext: CommentActionContext,
    onCommentUpdated: (GitHubIssueComment) -> Unit,
    onCommentDeleted: () -> Unit,
    onReactionsChanged: (CommentReactionCounts, Set<ReactionType>) -> Unit,
) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            CommentActionsAndReactions(
                comment =
                    CommentCardState(
                        commentId = comment.id,
                        author = comment.author,
                        body = comment.body,
                        reactions = comment.reactions,
                        userReactions = userReactions,
                    ),
                context = actionContext,
                onCommentUpdated = onCommentUpdated,
                onCommentDeleted = onCommentDeleted,
                onReactionsChanged = onReactionsChanged,
                headerSubtitle =
                    comment.createdAt?.let { instant ->
                        {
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
                    },
            )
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
