package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun hasUnsavedCreateIssueDraft(
    title: String,
    body: String,
    labels: List<String> = emptyList(),
    assignees: List<String> = emptyList(),
): Boolean = title.isNotEmpty() || body.isNotEmpty() || labels.isNotEmpty() || assignees.isNotEmpty()

@Composable
internal fun GitHubCreateIssueScreen(
    modifier: Modifier = Modifier,
    client: GitHubHttpClient,
    accessToken: String,
    repositoryFullName: String,
    accountLogin: String? = null,
    isOffline: Boolean = false,
    onIssueCreated: (GitHubIssue) -> Unit,
    onCancel: () -> Unit,
    onSessionExpired: () -> Unit,
    isActive: Boolean = true,
) {
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var selectedLabels by rememberSaveable(repositoryFullName, stateSaver = StringListSaver) {
        mutableStateOf(emptyList())
    }
    var selectedAssignees by rememberSaveable(repositoryFullName, stateSaver = StringListSaver) {
        mutableStateOf(emptyList())
    }
    var activePicker by rememberSaveable(repositoryFullName) { mutableStateOf<IssueMetadataPickerKind?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var titleError by remember { mutableStateOf<String?>(null) }
    var showDiscardDialog by rememberSaveable(repositoryFullName) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val metadataController =
        rememberRepositoryIssueMetadataController(
            client = client,
            accessToken = accessToken,
            repository = repositoryFullName,
            onUnauthorized = onSessionExpired,
        )
    val drafts = LocalMarkdownDraftStore.current
    val draftKey = accountLogin?.let { markdownDraftKey(it, repositoryFullName, "issue-new") }
    val titleDraftKey = accountLogin?.let { markdownDraftKey(it, repositoryFullName, "issue-new-title") }
    var titleRestored by rememberSaveable(titleDraftKey) { mutableStateOf(drafts == null || titleDraftKey == null) }
    var titleUserEdited by rememberSaveable(titleDraftKey) { mutableStateOf(false) }
    var draftRestoredNotice by rememberSaveable(draftKey, titleDraftKey) { mutableStateOf(false) }
    val mentions =
        rememberMentionLogins(
            client = client,
            accessToken = accessToken,
            accountLogin = accountLogin.orEmpty(),
            repository = repositoryFullName,
            participants = emptyList(),
            enabled = !isOffline && !accountLogin.isNullOrBlank(),
            onUnauthorized = onSessionExpired,
        )

    DisposableEffect(drafts, titleDraftKey) {
        onDispose {
            flushMarkdownDraft(scope, drafts, titleDraftKey)
        }
    }

    LaunchedEffect(activePicker, metadataController) {
        activePicker?.let(metadataController::ensureLoaded)
    }

    LaunchedEffect(titleDraftKey) {
        if (titleRestored || titleUserEdited) {
            titleRestored = true
            return@LaunchedEffect
        }
        if (drafts != null && titleDraftKey != null) {
            val savedTitle = drafts.load(titleDraftKey)
            if (!titleUserEdited && !savedTitle.isNullOrEmpty() && title.isEmpty()) {
                title = savedTitle
                draftRestoredNotice = true
            }
        }
        titleRestored = true
    }

    suspend fun clearAllDrafts() {
        deleteMarkdownDraft(drafts, titleDraftKey)
        deleteMarkdownDraft(drafts, draftKey)
    }

    fun confirmDiscardAndExit() {
        showDiscardDialog = false
        scope.launch {
            clearAllDrafts()
            onCancel()
        }
    }

    fun requestCancel() {
        if (submitting) return
        if (hasUnsavedCreateIssueDraft(title, body, selectedLabels, selectedAssignees)) {
            showDiscardDialog = true
        } else {
            confirmDiscardAndExit()
        }
    }

    BackHandler(enabled = isActive && !submitting, onBack = ::requestCancel)

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .imePadding(),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = ::requestCancel, enabled = !submitting) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Cancelar criação de issue",
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = AppIcons.Book,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = repositoryFullName,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }

        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                text = "Nova issue",
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.accessibleHeading(),
            )

            if (isOffline) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Modo offline: Conexão necessária para abrir issues. A submissão foi desabilitada.",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }

            if (draftRestoredNotice) {
                AccessibleStatusBanner(
                    text = "Rascunho restaurado",
                    modifier = Modifier.testTag("create_issue_draft_restored_banner"),
                    actions = {
                        TextButton(
                            onClick = {
                                titleUserEdited = true
                                draftRestoredNotice = false
                                title = ""
                                body = ""
                                selectedLabels = emptyList()
                                selectedAssignees = emptyList()
                                titleError = null
                                scope.launch { clearAllDrafts() }
                            },
                            enabled = !submitting,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier =
                                Modifier
                                    .minTouchTargetHeight()
                                    .testTag("create_issue_draft_restored_discard_button"),
                        ) {
                            Text("Descartar")
                        }
                    },
                )
            }

            OutlinedTextField(
                value = title,
                onValueChange = {
                    titleUserEdited = true
                    draftRestoredNotice = false
                    title = it
                    persistMarkdownDraft(scope, drafts, titleDraftKey, it)
                    if (titleError != null && it.isNotBlank()) {
                        titleError = null
                    }
                },
                label = { Text("Título *") },
                placeholder = { Text("Resumo objetivo do problema ou tarefa") },
                isError = titleError != null,
                supportingText =
                    titleError?.let { error ->
                        { Text(text = error, color = MaterialTheme.colorScheme.error) }
                    },
                singleLine = true,
                enabled = !submitting && !isOffline,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag("create_issue_title_input"),
            )

            MarkdownEditor(
                value = body,
                onValueChange = { body = it },
                label = "Descrição (opcional)",
                placeholder = "Descreva contexto, passos para reproduzir ou detalhes adicionais",
                fieldTag = "create_issue_body_input",
                minLines = 8,
                enabled = !submitting && !isOffline,
                draftKey = draftKey,
                mentionLogins = mentions.logins,
                mentionsLoading = mentions.loading,
                showRestoredNotice = false,
                onDraftRestored = { draftRestoredNotice = true },
            )

            IssueMetadataSection(
                selectedLabels = selectedLabels,
                selectedAssignees = selectedAssignees,
                availableLabels = metadataController.labels,
                enabled = !submitting && !isOffline,
                testTagPrefix = "create_issue",
                labelsError = metadataController.labelsError,
                assigneesError = metadataController.assigneesError,
                onOpenPicker = { kind ->
                    metadataController.ensureLoaded(kind)
                    activePicker = kind
                },
                onRemoveLabel = { label -> selectedLabels = toggleMetadataSelection(selectedLabels, label) },
                onRemoveAssignee = { login ->
                    selectedAssignees = toggleMetadataSelection(selectedAssignees, login)
                },
                onRetryMetadata = { kind -> metadataController.reload(kind) },
            )

            if (errorMessage != null) {
                AccessibleStatusBanner(
                    text = errorMessage.orEmpty(),
                    isError = true,
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = ::requestCancel,
                        enabled = !submitting,
                        modifier = Modifier.testTag("create_issue_cancel_button"),
                    ) {
                        Text("Cancelar")
                    }

                    Button(
                        onClick = {
                            if (isOffline) {
                                errorMessage = "Não é possível criar issues no modo offline."
                                return@Button
                            }
                            val trimmedTitle = title.trim()
                            if (trimmedTitle.isEmpty()) {
                                titleError = "O título da issue não pode ficar em branco."
                                return@Button
                            }
                            titleError = null
                            errorMessage = null
                            submitting = true

                            scope.launch {
                                val result =
                                    withContext(Dispatchers.IO) {
                                        createGitHubIssue(
                                            client = client,
                                            accessToken = accessToken,
                                            repository = repositoryFullName,
                                            title = trimmedTitle,
                                            body = body.takeIf(String::isNotBlank),
                                            labels = selectedLabels,
                                            assignees = selectedAssignees,
                                            isOffline = isOffline,
                                        )
                                    }

                                when (result) {
                                    is CreateIssueResult.Success -> {
                                        clearAllDrafts()
                                        submitting = false
                                        onIssueCreated(result.issue)
                                    }

                                    CreateIssueResult.EmptyTitle -> {
                                        titleError = "O título da issue não pode ficar em branco."
                                        submitting = false
                                    }

                                    CreateIssueResult.Offline -> {
                                        errorMessage = "Não é possível criar issues no modo offline."
                                        submitting = false
                                    }

                                    is CreateIssueResult.Failure -> {
                                        submitting = false
                                        if (result.error == GitHubHttpError.UNAUTHORIZED) {
                                            onSessionExpired()
                                        } else if (result.statusCode == 403) {
                                            errorMessage = "Você não tem permissão para abrir issues neste repositório."
                                        } else if (result.statusCode == 404) {
                                            errorMessage = "Repositório não encontrado no GitHub."
                                        } else if (result.statusCode == ISSUE_HTTP_UNPROCESSABLE_ENTITY) {
                                            errorMessage =
                                                "Não foi possível validar os dados da issue " +
                                                "(verifique rótulos e responsáveis selecionados)."
                                        } else {
                                            errorMessage = result.error.userMessage
                                        }
                                    }
                                }
                            }
                        },
                        enabled = !submitting && !isOffline,
                        modifier = Modifier.testTag("create_issue_submit_button"),
                    ) {
                        if (submitting) {
                            CircularProgressIndicator(
                                modifier =
                                    Modifier
                                        .size(18.dp)
                                        .testTag("create_issue_progress"),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text("Criando...")
                        } else {
                            Text("Criar issue")
                        }
                    }
                }
            }
        }
    }

    activePicker?.let { kind ->
        IssueMetadataPickerSheet(
            model =
                buildIssueMetadataPickerSheetModel(
                    kind = kind,
                    controller = metadataController,
                    selectedLabels = selectedLabels,
                    selectedAssignees = selectedAssignees,
                    testTagPrefix = "create_issue",
                ),
            onToggleOption = { key ->
                when (kind) {
                    IssueMetadataPickerKind.LABELS -> {
                        selectedLabels = toggleMetadataSelection(selectedLabels, key)
                    }

                    IssueMetadataPickerKind.ASSIGNEES -> {
                        selectedAssignees = toggleMetadataSelection(selectedAssignees, key)
                    }
                }
            },
            onRetry = { metadataController.reload(kind) },
            onDismiss = { activePicker = null },
        )
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("Descartar rascunho?") },
            text = { Text("As alterações não salvas desta nova issue serão descartadas.") },
            confirmButton = {
                Button(
                    onClick = ::confirmDiscardAndExit,
                    modifier = Modifier.testTag("create_issue_discard_confirm_button"),
                ) {
                    Text("Descartar")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showDiscardDialog = false },
                    modifier = Modifier.testTag("create_issue_discard_cancel_button"),
                ) {
                    Text("Continuar editando")
                }
            },
        )
    }
}
