@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun GitHubActionsScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    accessToken: String,
    repository: GitHubRepository,
    onBack: () -> Unit,
    onSessionExpired: () -> Unit,
    isOffline: Boolean = false,
    isActive: Boolean = true,
    initialSelectedRun: GitHubWorkflowRun? = null,
    defaultBranch: String? = null,
) {
    val offlineReconnect = LocalOfflineReconnect.current
    val scope = rememberCoroutineScope()
    var refreshVersion by remember(repository.id, accessToken) { mutableIntStateOf(0) }
    var selectedWorkflow by rememberSaveable(repository.id, repository.fullName, stateSaver = GitHubWorkflowSaver) {
        mutableStateOf<GitHubWorkflow?>(null)
    }
    var selectedRun by rememberSaveable(repository.id, repository.fullName, stateSaver = GitHubWorkflowRunSaver) {
        mutableStateOf(initialSelectedRun)
    }
    var selectedJob by rememberSaveable(repository.id, repository.fullName, stateSaver = GitHubActionJobSaver) {
        mutableStateOf<GitHubActionJob?>(null)
    }
    var allRuns by rememberSaveable(repository.id, repository.fullName) { mutableStateOf(false) }
    var sessionExpiryReported by remember(repository.id, accessToken) { mutableStateOf(false) }
    var activeLoading by remember { mutableStateOf(false) }
    var pendingDialogAction by rememberSaveable(selectedRun?.id) { mutableStateOf<GitHubWorkflowRunAction?>(null) }
    var pendingMutation by remember(selectedRun?.id) { mutableStateOf<GitHubWorkflowRunAction?>(null) }
    var actionFeedback by rememberSaveable(selectedRun?.id) { mutableStateOf<String?>(null) }
    var actionError by rememberSaveable(selectedRun?.id) { mutableStateOf<String?>(null) }
    var showDispatchDialog by rememberSaveable(selectedWorkflow?.id) { mutableStateOf(false) }
    var selectedDispatchRef by rememberSaveable(selectedWorkflow?.id, defaultBranch) {
        mutableStateOf(defaultBranch?.takeIf(String::isNotBlank) ?: "")
    }
    var dispatchingWorkflow by remember(selectedWorkflow?.id) { mutableStateOf(false) }
    var dispatchFeedback by rememberSaveable(selectedWorkflow?.id) { mutableStateOf<String?>(null) }
    var dispatchError by rememberSaveable(selectedWorkflow?.id) { mutableStateOf<String?>(null) }
    var dispatchRefs by remember(repository.id, defaultBranch) {
        mutableStateOf(listOfNotNull(defaultBranch?.takeIf(String::isNotBlank)))
    }
    var dispatchRefsLoading by remember(repository.id) { mutableStateOf(false) }
    var dispatchRefsLoadFailed by remember(repository.id) { mutableStateOf(false) }
    var dispatchRefsRetry by remember(repository.id) { mutableIntStateOf(0) }
    val workflowYamlCache = remember(client, accessToken) { WorkflowDispatchYamlCache() }
    var dispatchInspection by remember(selectedWorkflow?.id, selectedWorkflow?.path, defaultBranch) {
        mutableStateOf<WorkflowDispatchInspection>(WorkflowDispatchInspection.Loading)
    }
    val actions =
        remember(client, accessToken, repository) {
            GitHubActionsRepository(client, accessToken, repository)
        }
    val title =
        when {
            selectedJob != null -> "Logs do job"
            selectedRun != null -> "Execução #${selectedRun!!.runNumber}"
            selectedWorkflow != null -> selectedWorkflow!!.name
            allRuns -> "Todas as execuções"
            else -> "GitHub Actions"
        }

    fun reportSessionExpired() {
        if (!sessionExpiryReported) {
            sessionExpiryReported = true
            onSessionExpired()
        }
    }

    suspend fun refreshSelectedRun(runId: Long) {
        when (val refreshed = withContext(Dispatchers.IO) { actions.getRun(runId) }) {
            is GitHubWorkflowRunResult.Loaded -> {
                if (selectedRun?.id == runId) {
                    selectedRun = refreshed.run
                }
            }

            is GitHubWorkflowRunResult.Failed -> {
                if (refreshed.error == GitHubHttpError.UNAUTHORIZED) {
                    reportSessionExpired()
                }
            }
        }
    }

    fun executeRunAction(
        run: GitHubWorkflowRun,
        action: GitHubWorkflowRunAction,
    ) {
        if (pendingMutation != null) return
        pendingMutation = action
        actionError = null
        actionFeedback = null
        scope.launch {
            try {
                val result =
                    withContext(Dispatchers.IO) {
                        when (action) {
                            GitHubWorkflowRunAction.RERUN_FAILED_JOBS -> {
                                actions.rerunFailedJobs(run.id, isOffline = isOffline)
                            }

                            GitHubWorkflowRunAction.RERUN_ALL_JOBS -> {
                                actions.rerunAllJobs(run.id, isOffline = isOffline)
                            }

                            GitHubWorkflowRunAction.CANCEL -> {
                                actions.cancelRun(run.id, isOffline = isOffline)
                            }
                        }
                    }
                if (selectedRun?.id != run.id) return@launch
                when (result) {
                    is GitHubActionRunMutationResult.Success -> {
                        actionFeedback = workflowRunMutationSuccessMessage(action)
                        refreshSelectedRun(run.id)
                        refreshVersion++
                    }

                    GitHubActionRunMutationResult.Offline -> {
                        actionError = WORKFLOW_RUN_MUTATION_OFFLINE_MESSAGE
                    }

                    is GitHubActionRunMutationResult.Failure -> {
                        actionError = workflowRunMutationErrorMessage(action, result.error, result.statusCode)
                        if (result.error == GitHubHttpError.UNAUTHORIZED) {
                            reportSessionExpired()
                        }
                    }
                }
            } finally {
                if (selectedRun?.id == run.id) {
                    pendingMutation = null
                }
            }
        }
    }

    fun executeWorkflowDispatch(
        workflow: GitHubWorkflow,
        ref: String,
        inputs: Map<String, String> = emptyMap(),
    ) {
        val chosenRef = ref.trim()
        if (dispatchingWorkflow || chosenRef.isEmpty()) return
        dispatchingWorkflow = true
        dispatchError = null
        dispatchFeedback = null
        scope.launch {
            try {
                val result =
                    withContext(Dispatchers.IO) {
                        actions.dispatchWorkflow(workflow.id, chosenRef, inputs = inputs, isOffline = isOffline)
                    }
                if (selectedWorkflow?.id != workflow.id) return@launch
                when (result) {
                    is GitHubActionRunMutationResult.Success -> {
                        dispatchFeedback = workflowDispatchSuccessMessage(chosenRef)
                        refreshVersion++
                    }

                    GitHubActionRunMutationResult.Offline -> {
                        dispatchError = WORKFLOW_DISPATCH_OFFLINE_MESSAGE
                    }

                    is GitHubActionRunMutationResult.Failure -> {
                        dispatchError = workflowDispatchErrorMessage(result.error, result.statusCode)
                        if (result.error == GitHubHttpError.UNAUTHORIZED) {
                            reportSessionExpired()
                        }
                    }
                }
            } finally {
                if (selectedWorkflow?.id == workflow.id) {
                    dispatchingWorkflow = false
                }
            }
        }
    }

    LaunchedEffect(selectedWorkflow?.id, selectedWorkflow?.path, defaultBranch, isOffline) {
        val workflow = selectedWorkflow ?: return@LaunchedEffect
        if (!canDispatchWorkflow(workflow)) return@LaunchedEffect
        val cached = workflowYamlCache.get(repository.owner, repository.name, workflow.path)
        if (cached != null) {
            dispatchInspection = cached
            return@LaunchedEffect
        }
        if (isOffline) {
            dispatchInspection = WorkflowDispatchInspection.Unavailable
            return@LaunchedEffect
        }
        dispatchInspection = WorkflowDispatchInspection.Loading
        val loaded =
            withContext(Dispatchers.IO) {
                loadWorkflowDispatchInspection(
                    client = client,
                    accessToken = accessToken,
                    owner = repository.owner,
                    name = repository.name,
                    workflowPath = workflow.path,
                    defaultBranch = defaultBranch,
                    cache = workflowYamlCache,
                )
            }
        if (selectedWorkflow?.id != workflow.id) return@LaunchedEffect
        when (loaded) {
            WorkflowDispatchInspectionLoad.Unauthorized -> reportSessionExpired()
            is WorkflowDispatchInspectionLoad.Inspected -> dispatchInspection = loaded.inspection
        }
    }

    LaunchedEffect(repository.owner, repository.name, accessToken, isOffline, showDispatchDialog, dispatchRefsRetry) {
        if (!showDispatchDialog || isOffline) {
            dispatchRefsLoading = false
            return@LaunchedEffect
        }
        dispatchRefsLoading = true
        dispatchRefsLoadFailed = false
        try {
            val loaded =
                loadRepositoryRefs(
                    client = client,
                    accessToken = accessToken,
                    owner = repository.owner,
                    name = repository.name,
                    defaultBranch = defaultBranch,
                )
            when (loaded) {
                CodeRefsLoad.Unauthorized -> {
                    reportSessionExpired()
                }

                is CodeRefsLoad.Loaded -> {
                    dispatchRefsLoadFailed = loaded.partialFailure
                    dispatchRefs = loaded.refs
                    if (selectedDispatchRef.isBlank() && loaded.refs.isNotEmpty()) {
                        selectedDispatchRef = loaded.refs.first()
                    }
                }
            }
        } finally {
            dispatchRefsLoading = false
        }
    }

    fun back() {
        when {
            selectedJob != null -> {
                selectedJob = null
            }

            selectedRun != null -> {
                selectedRun = null
            }

            selectedWorkflow != null || allRuns -> {
                selectedWorkflow = null
                allRuns = false
            }

            else -> {
                onBack()
            }
        }
    }

    BackHandler(enabled = isActive, onBack = ::back)
    Column(modifier.fillMaxSize()) {
        AccessibleScreenHeader(
            title = title,
            subtitle = repository.fullName,
            onBack = ::back,
            titleFontSize = 21.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            IconButton(
                onClick = {
                    if (isOffline) {
                        offlineReconnect?.invoke()
                    } else {
                        val currentRun = selectedRun
                        if (currentRun != null && selectedJob == null) {
                            scope.launch { refreshSelectedRun(currentRun.id) }
                        }
                        refreshVersion++
                    }
                },
                enabled =
                    !activeLoading &&
                        pendingMutation == null &&
                        !dispatchingWorkflow &&
                        (!isOffline || offlineReconnect != null),
            ) {
                Icon(Icons.Outlined.Refresh, contentDescription = if (selectedJob != null) "Atualizar logs" else "Atualizar Actions")
            }
        }

        if (isOffline && (selectedRun == null || selectedJob != null)) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AccessibleStatusBanner(
                    text = "Modo offline: Conexão necessária para consultar execuções e logs do GitHub Actions.",
                    isError = false,
                    leadingIcon = Icons.Outlined.Info,
                    actionLabel = if (offlineReconnect != null) "Reconectar" else null,
                    actionTestTag = "actions_offline_reconnect_button",
                    onAction = offlineReconnect,
                    modifier = Modifier.testTag("actions_offline_banner"),
                )
            }
            return
        }

        when {
            selectedJob != null -> {
                val run = selectedRun
                val job = selectedJob!!
                JobLogsContent(
                    client = client,
                    accessToken = accessToken,
                    repository = repository,
                    job = job,
                    refreshVersion = refreshVersion,
                    workflowName = run?.workflowName ?: selectedWorkflow?.name ?: "Workflow",
                    runNumber = run?.runNumber,
                    onLoadingChange = { activeLoading = it },
                    onRetry = { refreshVersion++ },
                    onSessionExpired = ::reportSessionExpired,
                )
            }

            selectedRun != null -> {
                val run = selectedRun!!
                val runHeader: @Composable (Boolean) -> Unit = { isRefreshing ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(run.workflowName ?: selectedWorkflow?.name ?: "Workflow indisponível", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Branch: ${run.branch ?: "Indisponível"} · Evento: ${workflowEventLabel(run.event)}",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("Status: ${workflowRunStatusLabel(run.status)}")
                        Text("Conclusão: ${workflowConclusionLabel(run.conclusion, run.status)}")
                        run.createdAt?.let { Text("Iniciada: ${formatActionsDate(it)}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (isOffline) {
                            AccessibleStatusBanner(
                                text = WORKFLOW_RUN_MUTATION_OFFLINE_MESSAGE,
                                isError = false,
                                leadingIcon = Icons.Outlined.Info,
                                actionLabel = if (offlineReconnect != null) "Reconectar" else null,
                                actionTestTag = "actions_offline_reconnect_button",
                                onAction = offlineReconnect,
                                modifier = Modifier.testTag("actions_offline_banner"),
                            )
                        }
                        WorkflowRunActionControls(
                            run = run,
                            isOffline = isOffline,
                            pendingMutation = pendingMutation,
                            actionFeedback = actionFeedback,
                            actionError = actionError,
                            onActionClick = { pendingDialogAction = it },
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AccessibleSectionHeading("Jobs", fontSize = 18.sp)
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    modifier =
                                        Modifier
                                            .size(16.dp)
                                            .semantics { contentDescription = "Atualizando jobs" }
                                            .testTag("actions_jobs_refreshing"),
                                )
                            }
                        }
                    }
                }
                if (isOffline) {
                    Column(
                        modifier =
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        runHeader(false)
                    }
                } else {
                    val pager = remember(actions, refreshVersion, run.id) { actions.jobs(run.id) }
                    ActionsPagedList(
                        modifier = Modifier.weight(1f),
                        pager = pager,
                        itemKey = { it.id },
                        emptyMessage = "Esta execução ainda não tem jobs disponíveis.",
                        onLoadingChange = { activeLoading = it },
                        onSessionExpired = ::reportSessionExpired,
                        headerContent = runHeader,
                        keepWhileRefreshing = run.id,
                    ) { job ->
                        ActionsCard {
                            Text(job.name, fontWeight = FontWeight.SemiBold)
                            ActionJobOutcome(job)
                            TextButton(onClick = { selectedJob = job }) { Text("Ver logs") }
                        }
                    }
                }
                pendingDialogAction?.let { dialogAction ->
                    WorkflowRunActionConfirmDialog(
                        run = run,
                        repository = repository,
                        action = dialogAction,
                        onConfirm = {
                            pendingDialogAction = null
                            executeRunAction(run, dialogAction)
                        },
                        onDismiss = { pendingDialogAction = null },
                    )
                }
            }

            selectedWorkflow != null || allRuns -> {
                val workflow = selectedWorkflow
                val workflowHeader: (@Composable (Boolean) -> Unit)? =
                    workflow?.let { currentWorkflow ->
                        { _ ->
                            WorkflowRunsHeader(
                                workflow = currentWorkflow,
                                dispatchInspection = dispatchInspection,
                                isOffline = isOffline,
                                isDispatching = dispatchingWorkflow,
                                dispatchFeedback = dispatchFeedback,
                                dispatchError = dispatchError,
                                onRunWorkflowClick = {
                                    if (selectedDispatchRef.isBlank()) {
                                        selectedDispatchRef =
                                            defaultBranch?.takeIf(String::isNotBlank)
                                                ?: dispatchRefs.firstOrNull().orEmpty()
                                    }
                                    showDispatchDialog = true
                                },
                            )
                        }
                    }
                val pager =
                    remember(actions, refreshVersion, selectedWorkflow?.id, allRuns) {
                        actions.runs(selectedWorkflow?.id)
                    }
                ActionsPagedList(
                    modifier = Modifier.weight(1f),
                    pager = pager,
                    itemKey = { it.id },
                    emptyMessage =
                        if (allRuns && selectedWorkflow == null) {
                            "Este repositório ainda não tem execuções do GitHub Actions."
                        } else {
                            "Este workflow ainda não tem execuções."
                        },
                    onLoadingChange = { activeLoading = it },
                    onSessionExpired = ::reportSessionExpired,
                    headerContent = workflowHeader,
                ) { run ->
                    RunCard(run, selectedWorkflow?.name ?: run.workflowName ?: "Workflow", { selectedRun = run })
                }
                if (workflow != null && showDispatchDialog) {
                    val dispatchInputs = (dispatchInspection as? WorkflowDispatchInspection.Supported)?.inputs.orEmpty()
                    WorkflowDispatchDialog(
                        workflow = workflow,
                        repository = repository,
                        refs = dispatchRefs,
                        selectedRef = selectedDispatchRef,
                        dispatchInputs = dispatchInputs,
                        refsLoading = dispatchRefsLoading,
                        refsLoadFailed = dispatchRefsLoadFailed,
                        isOffline = isOffline,
                        isDispatching = dispatchingWorkflow,
                        onSelectRef = { selectedDispatchRef = it },
                        onRetryRefs = { dispatchRefsRetry++ },
                        onConfirm = { effectiveRef, inputValues ->
                            showDispatchDialog = false
                            executeWorkflowDispatch(workflow, effectiveRef, inputValues)
                        },
                        onDismiss = { showDispatchDialog = false },
                    )
                }
            }

            else -> {
                val workflowPager = remember(actions, refreshVersion) { actions.workflows() }
                Column(Modifier.weight(1f)) {
                    Button(
                        onClick = { allRuns = true },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                    ) { Text("Todas as execuções") }
                    ActionsPagedList(
                        modifier = Modifier.weight(1f),
                        pager = workflowPager,
                        itemKey = { it.id },
                        emptyMessage = "Este repositório não tem workflows do GitHub Actions.",
                        onLoadingChange = { activeLoading = it },
                        onSessionExpired = onSessionExpired,
                    ) { workflow ->
                        ActionsCard(onClick = { selectedWorkflow = workflow }) {
                            Text(workflow.name, fontWeight = FontWeight.SemiBold)
                            Text(workflow.path, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                            Text(workflowStateLabel(workflow.state), color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun WorkflowRunsHeader(
    workflow: GitHubWorkflow,
    dispatchInspection: WorkflowDispatchInspection,
    isOffline: Boolean,
    isDispatching: Boolean,
    dispatchFeedback: String?,
    dispatchError: String?,
    onRunWorkflowClick: () -> Unit,
) {
    val isUnsupported = dispatchInspection is WorkflowDispatchInspection.Unsupported
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            "Execuções de ${workflow.name}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (canDispatchWorkflow(workflow)) {
            Button(
                onClick = onRunWorkflowClick,
                enabled = !isOffline && !isDispatching && !isUnsupported,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag("actions_dispatch_workflow_button"),
            ) {
                WorkflowRunActionButtonContent(
                    label = "Executar workflow",
                    submittingLabel = "Executando…",
                    isSubmitting = isDispatching,
                    isPrimary = true,
                )
            }
            if (isUnsupported) {
                Text(
                    text = "Este workflow não possui gatilho manual (workflow_dispatch).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.testTag("actions_dispatch_unsupported_hint"),
                )
            } else if (dispatchInspection is WorkflowDispatchInspection.Unavailable) {
                Text(
                    text = "Não foi possível inspecionar o YAML do workflow; a execução manual ainda pode ser tentada.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.testTag("actions_dispatch_unavailable_note"),
                )
            }
        }
        dispatchFeedback?.let { feedback ->
            AccessibleStatusBanner(
                text = feedback,
                isError = false,
                leadingIcon = Icons.Outlined.Info,
                modifier = Modifier.testTag("actions_dispatch_status_banner"),
            )
        }
        dispatchError?.let { errorMessage ->
            AccessibleStatusBanner(
                text = errorMessage,
                isError = true,
                modifier = Modifier.testTag("actions_dispatch_error_banner"),
            )
        }
    }
}

internal val DispatchInputValuesSaver: Saver<Map<String, String>, Any> =
    mapSaver(
        save = { values -> values.toMap() },
        restore = { restored ->
            restored
                .mapNotNull { (key, value) ->
                    (value as? String)?.let { key to it }
                }.toMap()
        },
    )

internal fun defaultDispatchInputValue(input: WorkflowDispatchInput): String =
    when (input.type) {
        WorkflowDispatchInputType.BOOLEAN -> {
            if (input.defaultValue.equals("true", ignoreCase = true)) "true" else "false"
        }

        WorkflowDispatchInputType.CHOICE -> {
            input.defaultValue ?: input.options.firstOrNull().orEmpty()
        }

        else -> {
            input.defaultValue.orEmpty()
        }
    }

internal fun defaultDispatchInputValues(dispatchInputs: List<WorkflowDispatchInput>): Map<String, String> =
    dispatchInputs.associate { input ->
        input.name to defaultDispatchInputValue(input)
    }

internal fun mergeDispatchInputValues(
    current: Map<String, String>,
    dispatchInputs: List<WorkflowDispatchInput>,
): Map<String, String> =
    dispatchInputs.associate { input ->
        input.name to (current[input.name] ?: defaultDispatchInputValue(input))
    }

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
private fun WorkflowDispatchDialog(
    workflow: GitHubWorkflow,
    repository: GitHubRepository,
    refs: List<String>,
    selectedRef: String,
    dispatchInputs: List<WorkflowDispatchInput>,
    refsLoading: Boolean,
    refsLoadFailed: Boolean,
    isOffline: Boolean,
    isDispatching: Boolean,
    onSelectRef: (String) -> Unit,
    onRetryRefs: () -> Unit,
    onConfirm: (String, Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var refFilter by rememberSaveable(workflow.id) { mutableStateOf("") }
    var customRef by rememberSaveable(workflow.id) { mutableStateOf("") }
    var inputValues by rememberSaveable(workflow.id, stateSaver = DispatchInputValuesSaver) {
        mutableStateOf(defaultDispatchInputValues(dispatchInputs))
    }
    LaunchedEffect(workflow.id, dispatchInputs) {
        if (dispatchInputs.isNotEmpty()) {
            val merged = mergeDispatchInputValues(inputValues, dispatchInputs)
            if (merged != inputValues) {
                inputValues = merged
            }
        }
    }
    val filteredRefs =
        remember(refs, refFilter) {
            val needle = refFilter.trim()
            if (needle.isEmpty()) refs else refs.filter { it.contains(needle, ignoreCase = true) }
        }
    val effectiveRef = customRef.trim().ifEmpty { selectedRef.trim() }
    val missingRequired =
        dispatchInputs.any { input ->
            val currentValue = inputValues[input.name] ?: defaultDispatchInputValue(input)
            input.required && input.type != WorkflowDispatchInputType.BOOLEAN && currentValue.isBlank()
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("actions_dispatch_dialog"),
        title = { Text("Executar workflow") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Selecione a branch ou tag para executar ${workflow.name} em ${repository.fullName}.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (refsLoadFailed) {
                    AccessibleStatusBanner(
                        text = "Não foi possível carregar todas as branches e tags.",
                        isError = true,
                        actionLabel = "Tentar novamente",
                        actionTestTag = "actions_dispatch_refs_retry_button",
                        onAction = onRetryRefs,
                        modifier = Modifier.testTag("actions_dispatch_refs_error_banner"),
                    )
                }
                OutlinedTextField(
                    value = refFilter,
                    onValueChange = { refFilter = it },
                    singleLine = true,
                    label = { Text("Filtrar branches e tags") },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (refFilter.isNotEmpty()) {
                            IconButton(onClick = { refFilter = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = "Limpar filtro de ref")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("actions_dispatch_ref_filter"),
                )
                when {
                    refsLoading && refs.isEmpty() -> {
                        Row(
                            modifier = Modifier.politeLiveRegion(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Carregando branches e tags…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    filteredRefs.isEmpty() -> {
                        val emptyText =
                            if (refs.isEmpty()) {
                                "Nenhuma branch ou tag disponível."
                            } else {
                                "Nenhuma ref corresponde ao filtro."
                            }
                        Text(
                            emptyText,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.politeLiveRegion(),
                        )
                    }

                    else -> {
                        Column(
                            modifier =
                                Modifier
                                    .heightIn(max = 200.dp)
                                    .verticalScroll(rememberScrollState())
                                    .selectableGroup(),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            filteredRefs.forEach { refItem ->
                                val isSelected = customRef.isBlank() && refItem == selectedRef
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .minTouchTargetHeight()
                                            .selectable(
                                                selected = isSelected,
                                                role = Role.RadioButton,
                                                onClick = {
                                                    customRef = ""
                                                    onSelectRef(refItem)
                                                },
                                            ).padding(horizontal = 4.dp)
                                            .testTag("actions_dispatch_ref_$refItem"),
                                ) {
                                    RadioButton(
                                        selected = isSelected,
                                        onClick = null,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = refItem,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = customRef,
                    onValueChange = { customRef = it },
                    singleLine = true,
                    label = { Text("Ou informe outra branch, tag ou SHA") },
                    placeholder = { Text("Ex.: feature/minha-branch") },
                    modifier = Modifier.fillMaxWidth().testTag("actions_dispatch_custom_ref_input"),
                )
                if (dispatchInputs.isNotEmpty()) {
                    Text(
                        "Parâmetros de entrada",
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        modifier = Modifier.accessibleHeading(),
                    )
                    dispatchInputs.forEach { input ->
                        WorkflowDispatchInputField(
                            input = input,
                            value = inputValues[input.name] ?: defaultDispatchInputValue(input),
                            onValueChange = { updated ->
                                inputValues = inputValues + (input.name to updated)
                            },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val payloadInputs =
                        dispatchInputs
                            .mapNotNull { input ->
                                val rawValue = inputValues[input.name] ?: defaultDispatchInputValue(input)
                                if (rawValue.isNotEmpty() || input.type == WorkflowDispatchInputType.BOOLEAN) {
                                    input.name to rawValue
                                } else {
                                    null
                                }
                            }.toMap()
                    onConfirm(effectiveRef, payloadInputs)
                },
                enabled = !isOffline && !isDispatching && effectiveRef.isNotBlank() && !missingRequired,
                modifier = Modifier.minTouchTargetHeight().testTag("actions_dispatch_confirm_button"),
            ) {
                Text("Executar")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minTouchTargetHeight().testTag("actions_dispatch_dismiss_button"),
            ) {
                Text("Cancelar")
            }
        },
    )
}

@Suppress("LongMethod")
@Composable
private fun WorkflowDispatchInputField(
    input: WorkflowDispatchInput,
    value: String,
    onValueChange: (String) -> Unit,
) {
    val labelText = if (input.required) "${input.name} *" else input.name
    when (input.type) {
        WorkflowDispatchInputType.BOOLEAN -> {
            val checked = value.equals("true", ignoreCase = true)
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .minTouchTargetHeight()
                        .toggleable(
                            value = checked,
                            role = Role.Switch,
                            onValueChange = { updated -> onValueChange(if (updated) "true" else "false") },
                        ).testTag("actions_dispatch_input_${input.name}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(labelText, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    input.description?.let { desc ->
                        Text(desc, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                }
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                )
            }
        }

        WorkflowDispatchInputType.CHOICE -> {
            var expanded by remember { mutableStateOf(false) }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(labelText, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                input.description?.let { desc ->
                    Text(desc, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                }
                Box {
                    OutlinedButton(
                        onClick = { expanded = true },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .minTouchTargetHeight()
                                .expandableState(expanded)
                                .testTag("actions_dispatch_input_${input.name}"),
                    ) {
                        Text(value.ifBlank { "Selecionar opção" }, modifier = Modifier.weight(1f))
                        Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        input.options.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option) },
                                onClick = {
                                    expanded = false
                                    onValueChange(option)
                                },
                                modifier = Modifier.testTag("actions_dispatch_choice_${input.name}_$option"),
                            )
                        }
                    }
                }
            }
        }

        else -> {
            val isError = input.required && value.isBlank()
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                isError = isError,
                label = { Text(labelText) },
                supportingText =
                    when {
                        isError -> {
                            { Text("Campo obrigatório") }
                        }

                        input.description != null -> {
                            { Text(input.description) }
                        }

                        else -> {
                            null
                        }
                    },
                modifier = Modifier.fillMaxWidth().testTag("actions_dispatch_input_${input.name}"),
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun WorkflowRunActionControls(
    run: GitHubWorkflowRun,
    isOffline: Boolean,
    pendingMutation: GitHubWorkflowRunAction?,
    actionFeedback: String?,
    actionError: String?,
    onActionClick: (GitHubWorkflowRunAction) -> Unit,
) {
    val availableActions = availableWorkflowRunActions(run)
    if (availableActions.isEmpty() && actionFeedback == null && actionError == null) return

    val controlsEnabled = !isOffline && pendingMutation == null
    val hasRerunFailed = GitHubWorkflowRunAction.RERUN_FAILED_JOBS in availableActions
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        availableActions.forEach { action ->
            WorkflowRunActionButton(
                action = action,
                isPrimary =
                    action == GitHubWorkflowRunAction.RERUN_FAILED_JOBS ||
                        (action == GitHubWorkflowRunAction.RERUN_ALL_JOBS && !hasRerunFailed),
                enabled = controlsEnabled,
                isSubmitting = pendingMutation == action,
                onClick = { onActionClick(action) },
            )
        }
        actionFeedback?.let { feedback ->
            AccessibleStatusBanner(
                text = feedback,
                isError = false,
                leadingIcon = Icons.Outlined.Info,
                modifier = Modifier.testTag("actions_run_action_status_banner"),
            )
        }
        actionError?.let { errorMessage ->
            AccessibleStatusBanner(
                text = errorMessage,
                isError = true,
                modifier = Modifier.testTag("actions_run_action_error_banner"),
            )
        }
    }
}

@Composable
private fun WorkflowRunActionButton(
    action: GitHubWorkflowRunAction,
    isPrimary: Boolean,
    enabled: Boolean,
    isSubmitting: Boolean,
    onClick: () -> Unit,
) {
    val (label, submittingLabel, tag) =
        when (action) {
            GitHubWorkflowRunAction.RERUN_FAILED_JOBS -> {
                Triple("Reexecutar jobs com falha", "Reexecutando…", "actions_rerun_failed_button")
            }

            GitHubWorkflowRunAction.RERUN_ALL_JOBS -> {
                Triple("Reexecutar todos os jobs", "Reexecutando…", "actions_rerun_all_button")
            }

            GitHubWorkflowRunAction.CANCEL -> {
                Triple("Cancelar execução", "Cancelando…", "actions_cancel_run_button")
            }
        }
    val buttonModifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag(tag)
    if (isPrimary) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            modifier = buttonModifier,
        ) {
            WorkflowRunActionButtonContent(label, submittingLabel, isSubmitting, isPrimary = true)
        }
    } else {
        val colors =
            if (action == GitHubWorkflowRunAction.CANCEL) {
                ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            } else {
                ButtonDefaults.outlinedButtonColors()
            }
        OutlinedButton(
            onClick = onClick,
            enabled = enabled,
            shape = RoundedCornerShape(12.dp),
            colors = colors,
            modifier = buttonModifier,
        ) {
            WorkflowRunActionButtonContent(label, submittingLabel, isSubmitting, isPrimary = false)
        }
    }
}

@Composable
private fun WorkflowRunActionButtonContent(
    label: String,
    submittingLabel: String,
    isSubmitting: Boolean,
    isPrimary: Boolean,
) {
    if (isSubmitting) {
        CircularProgressIndicator(
            modifier = Modifier.size(16.dp).testTag("actions_run_action_progress"),
            strokeWidth = 2.dp,
            color = if (isPrimary) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(submittingLabel)
    } else {
        Text(label)
    }
}

@Composable
internal fun workflowRunConfirmButtonColors(action: GitHubWorkflowRunAction): ButtonColors =
    if (action == GitHubWorkflowRunAction.CANCEL) {
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        )
    } else {
        ButtonDefaults.buttonColors()
    }

@Composable
private fun WorkflowRunActionConfirmDialog(
    run: GitHubWorkflowRun,
    repository: GitHubRepository,
    action: GitHubWorkflowRunAction,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dialogTitle =
        when (action) {
            GitHubWorkflowRunAction.RERUN_FAILED_JOBS -> "Reexecutar jobs com falha?"
            GitHubWorkflowRunAction.RERUN_ALL_JOBS -> "Reexecutar todos os jobs?"
            GitHubWorkflowRunAction.CANCEL -> "Cancelar execução?"
        }
    val dialogBody =
        when (action) {
            GitHubWorkflowRunAction.RERUN_FAILED_JOBS -> {
                "Deseja reexecutar apenas os jobs com falha da execução #${run.runNumber} em ${repository.fullName}?"
            }

            GitHubWorkflowRunAction.RERUN_ALL_JOBS -> {
                "Deseja reexecutar todos os jobs da execução #${run.runNumber} em ${repository.fullName}?"
            }

            GitHubWorkflowRunAction.CANCEL -> {
                "Deseja cancelar a execução #${run.runNumber} em ${repository.fullName}? " +
                    "Os jobs em andamento serão interrompidos."
            }
        }
    val confirmLabel =
        when (action) {
            GitHubWorkflowRunAction.RERUN_FAILED_JOBS,
            GitHubWorkflowRunAction.RERUN_ALL_JOBS,
            -> "Reexecutar"

            GitHubWorkflowRunAction.CANCEL -> "Cancelar execução"
        }
    val dismissLabel =
        when (action) {
            GitHubWorkflowRunAction.CANCEL -> "Voltar"
            else -> "Cancelar"
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialogTitle) },
        text = { Text(dialogBody) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = workflowRunConfirmButtonColors(action),
                modifier = Modifier.minTouchTargetHeight().testTag("actions_run_action_confirm_button"),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minTouchTargetHeight().testTag("actions_run_action_dismiss_button"),
            ) {
                Text(dismissLabel)
            }
        },
    )
}

@Composable
private fun RunCard(
    run: GitHubWorkflowRun,
    fallbackWorkflowName: String,
    onClick: () -> Unit,
) {
    ActionsCard(onClick) {
        Text(run.workflowName ?: fallbackWorkflowName, fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("#${run.runNumber}")
            Text(workflowConclusionLabel(run.conclusion, run.status), color = MaterialTheme.colorScheme.primary)
        }
        Text(
            "${workflowRunStatusLabel(run.status)} · ${run.branch ?: "Branch indisponível"} · ${workflowEventLabel(run.event)}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
        )
        run.createdAt?.let { Text(formatActionsDate(it), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) }
    }
}

/**
 * Espera e resultado do job ocupam o mesmo lugar. Só o que está em andamento gira. A frase lida fica no bloco, que
 * não é trocado: por isso a mudança é anunciada uma vez, com o nome do job.
 */
@Composable
internal fun ActionJobOutcome(job: GitHubActionJob) {
    val spoken =
        "${job.name}. Status: ${actionJobStatusLabel(job.status)}. " +
            "Conclusão: ${workflowConclusionLabel(job.conclusion, job.status)}"
    SwapContent(
        target = job.status to job.conclusion,
        modifier =
            Modifier
                .politeLiveRegion()
                .semantics { contentDescription = spoken }
                .testTag("actions_job_${job.id}"),
    ) { (status, conclusion) ->
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Status: ${actionJobStatusLabel(status)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (status.equals("in_progress", ignoreCase = true)) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(14.dp).clearAndSetSemantics { testTag = "actions_job_running" },
                    )
                }
            }
            Text("Conclusão: ${workflowConclusionLabel(conclusion, status)}")
        }
    }
}

/** Itens da última leitura boa: continuam na tela enquanto a nova não chega, e somem se ela falhar. */
private class LastRead<T> {
    var items: List<T> = emptyList()
}

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
private fun <T> ActionsPagedList(
    modifier: Modifier,
    pager: GitHubPaginator<T>,
    itemKey: (T) -> Any,
    emptyMessage: String,
    onLoadingChange: (Boolean) -> Unit,
    onSessionExpired: () -> Unit,
    headerContent: (@Composable (isRefreshing: Boolean) -> Unit)? = null,
    keepWhileRefreshing: Any? = null,
    item: @Composable (T) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val pagedState =
        rememberPagedListState(
            pager = pager,
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubPaginator<T>::cancel,
            config =
                PagedListConfig(
                    markLoadedOnError = true,
                    unauthorizedOnceKey = pager,
                    hooks = PagedListHooks(onUnauthorized = onSessionExpired),
                ),
        )
    val hasNext = pagedState.hasNext
    val loaded = pagedState.loaded
    val loading = pagedState.loading
    val error = pagedState.errorMessage
    val retryAt = pagedState.retryAt
    val isReadDone = loaded && !loading && error == null
    val listKey = keepWhileRefreshing ?: pager
    val listState = remember(listKey) { LazyListState() }
    val lastRead = remember(listKey) { LastRead<T>() }
    val values = if (loaded) pagedState.items else lastRead.items
    SideEffect { if (loaded) lastRead.items = pagedState.items }

    LaunchedEffect(pager) {
        if (lastRead.items.isEmpty()) listState.scrollToItem(0)
        pagedState.loadNext()
    }
    LaunchedEffect(pager, loading) {
        onLoadingChange(loading)
    }
    DisposableEffect(pager) {
        onDispose {
            onLoadingChange(false)
        }
    }

    LazyColumn(
        modifier,
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (headerContent != null) {
            item(key = "actions_list_header") {
                headerContent(loading && !loaded && values.isNotEmpty())
            }
        }
        if (loading && values.isEmpty()) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Carregando dados do GitHub…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (isReadDone && values.isEmpty()) {
            item {
                Text(emptyMessage, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(values, key = itemKey) { value -> item(value) }
        error?.let { message ->
            item {
                GitHubErrorBanner(
                    message = message,
                    retryAtEpochMillis = retryAt,
                    retryEnabled = !loading,
                    onRetry = { scope.launch { pagedState.loadNext() } },
                )
            }
        }
        if (hasNext && error == null) {
            item {
                TextButton(onClick = { scope.launch { pagedState.loadNext() } }, enabled = !loading) {
                    Text(if (loading) "Carregando…" else "Carregar mais")
                }
            }
        }
    }
}

@Composable
private fun ActionsCard(
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    AccessibleClickableCard(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
private fun JobLogsContent(
    client: GitHubHttpClient,
    accessToken: String,
    repository: GitHubRepository,
    job: GitHubActionJob,
    refreshVersion: Int,
    workflowName: String,
    runNumber: Long?,
    onLoadingChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onSessionExpired: () -> Unit,
) {
    val loader =
        remember(client, accessToken, repository, job.id, refreshVersion) {
            GitHubActionJobLogsLoader(client, accessToken, repository)
        }
    var result by remember(loader) { mutableStateOf<GitHubActionJobLogsResult?>(null) }

    LaunchedEffect(loader) {
        onLoadingChange(true)
        try {
            val loaded = withContext(Dispatchers.IO) { loader.load(job.id) }
            result = loaded
            if (loaded is GitHubActionJobLogsResult.Failed && loaded.error == GitHubHttpError.UNAUTHORIZED) {
                onSessionExpired()
            }
        } finally {
            onLoadingChange(false)
        }
    }
    DisposableEffect(loader) {
        onDispose {
            onLoadingChange(false)
            loader.cancel()
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(workflowName, fontWeight = FontWeight.SemiBold)
            if (runNumber != null) Text("Execução #$runNumber", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(job.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            AccessibleStatusBanner(
                text = "Os logs podem conter dados sensíveis. Evite compartilhá-los.",
                isError = false,
                leadingIcon = Icons.Outlined.Info,
            )
        }
        when (val current = result) {
            null -> {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("Carregando logs do GitHub…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            GitHubActionJobLogsResult.Empty -> {
                item {
                    Text("Este job ainda não tem logs.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            is GitHubActionJobLogsResult.Failed -> {
                item {
                    GitHubErrorBanner(
                        message = current.message,
                        retryEnabled = true,
                        onRetry = onRetry,
                    )
                }
            }

            is GitHubActionJobLogsResult.Loaded -> {
                if (current.truncated) {
                    item {
                        AccessibleStatusBanner(
                            text = "Prévia limitada a 1 MiB; o restante dos logs não é exibido.",
                            isError = false,
                            leadingIcon = AppIcons.Description,
                        )
                    }
                }
                item {
                    val chunks = remember(current.text) { splitJobLogPreview(current.text) }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        SelectionContainer {
                            Column(
                                modifier =
                                    Modifier
                                        .horizontalScroll(rememberScrollState())
                                        .padding(12.dp),
                            ) {
                                chunks.forEach { chunk ->
                                    Text(
                                        text = chunk,
                                        style =
                                            MaterialTheme.typography.bodySmall.copy(
                                                fontFamily = FontFamily.Monospace,
                                            ),
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatActionsDate(instant: java.time.Instant): String =
    DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withLocale(Locale.forLanguageTag("pt-BR"))
        .withZone(ZoneId.systemDefault())
        .format(instant)
