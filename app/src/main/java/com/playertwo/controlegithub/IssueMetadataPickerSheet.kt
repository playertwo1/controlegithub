package com.playertwo.controlegithub

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class IssueMetadataPickerKind {
    LABELS,
    ASSIGNEES,
}

internal data class IssueMetadataPickerOption(
    val key: String,
    val primaryText: String,
    val secondaryText: String? = null,
    val colorArgb: Long? = null,
)

internal data class IssueMetadataPickerSheetModel(
    val title: String,
    val searchPlaceholder: String,
    val emptyRepositoryMessage: String,
    val testTagPrefix: String,
    val options: List<IssueMetadataPickerOption>,
    val selectedKeys: List<String>,
    val loading: Boolean,
    val errorMessage: String?,
)

internal class RepositoryIssueMetadataController(
    private val client: GitHubHttpClient,
    private val accessToken: String,
    private val repository: String,
    private val scope: CoroutineScope,
    private val onUnauthorized: () -> Unit,
) {
    var labels by mutableStateOf<List<GitHubRepositoryLabel>>(emptyList())
        private set
    var labelsLoaded by mutableStateOf(false)
        private set
    var labelsLoading by mutableStateOf(false)
        private set
    var labelsError by mutableStateOf<String?>(null)
        private set

    var assignees by mutableStateOf<List<GitHubRepositoryAssignee>>(emptyList())
        private set
    var assigneesLoaded by mutableStateOf(false)
        private set
    var assigneesLoading by mutableStateOf(false)
        private set
    var assigneesError by mutableStateOf<String?>(null)
        private set

    private var activeLabelPager: GitHubRepositoryLabelPager? = null
    private var activeAssigneePager: GitHubRepositoryAssigneePager? = null

    fun ensureLoaded(kind: IssueMetadataPickerKind) {
        when (kind) {
            IssueMetadataPickerKind.LABELS -> if (!labelsLoaded && !labelsLoading) reloadLabels()
            IssueMetadataPickerKind.ASSIGNEES -> if (!assigneesLoaded && !assigneesLoading) reloadAssignees()
        }
    }

    fun reload(kind: IssueMetadataPickerKind) {
        when (kind) {
            IssueMetadataPickerKind.LABELS -> reloadLabels()
            IssueMetadataPickerKind.ASSIGNEES -> reloadAssignees()
        }
    }

    fun cancelAll() {
        activeLabelPager?.cancel()
        activeLabelPager = null
        activeAssigneePager?.cancel()
        activeAssigneePager = null
    }

    private fun reloadLabels() {
        activeLabelPager?.cancel()
        val pager =
            runCatching { GitHubRepositoryLabelPager(client, accessToken, repository) }.getOrElse {
                labelsError = "Não foi possível carregar os rótulos do repositório."
                return
            }
        activeLabelPager = pager
        labelsLoading = true
        labelsError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { pager.loadAll() }
            withContext(Dispatchers.Main.immediate) {
                if (activeLabelPager === pager) activeLabelPager = null
                labelsLoading = false
                when (result) {
                    is IssueMetadataLoadResult.Loaded -> {
                        labels = result.items
                        labelsLoaded = true
                    }

                    is IssueMetadataLoadResult.Failed -> {
                        if (result.error == GitHubHttpError.UNAUTHORIZED) onUnauthorized()
                        if (result.error != GitHubHttpError.CANCELLED) {
                            labelsError = result.message
                        }
                    }
                }
            }
        }
    }

    private fun reloadAssignees() {
        activeAssigneePager?.cancel()
        val pager =
            runCatching { GitHubRepositoryAssigneePager(client, accessToken, repository) }.getOrElse {
                assigneesError = "Não foi possível carregar os responsáveis do repositório."
                return
            }
        activeAssigneePager = pager
        assigneesLoading = true
        assigneesError = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { pager.loadAll() }
            withContext(Dispatchers.Main.immediate) {
                if (activeAssigneePager === pager) activeAssigneePager = null
                assigneesLoading = false
                when (result) {
                    is IssueMetadataLoadResult.Loaded -> {
                        assignees = result.items
                        assigneesLoaded = true
                    }

                    is IssueMetadataLoadResult.Failed -> {
                        if (result.error == GitHubHttpError.UNAUTHORIZED) onUnauthorized()
                        if (result.error != GitHubHttpError.CANCELLED) {
                            assigneesError = result.message
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun rememberRepositoryIssueMetadataController(
    client: GitHubHttpClient,
    accessToken: String,
    repository: String,
    onUnauthorized: () -> Unit,
): RepositoryIssueMetadataController {
    val scope = rememberCoroutineScope()
    val controller =
        remember(client, accessToken, repository) {
            RepositoryIssueMetadataController(
                client = client,
                accessToken = accessToken,
                repository = repository,
                scope = scope,
                onUnauthorized = onUnauthorized,
            )
        }
    DisposableEffect(controller) {
        onDispose { controller.cancelAll() }
    }
    return controller
}

@Suppress("LongParameterList")
@Composable
internal fun IssueMetadataSection(
    selectedLabels: List<String>,
    selectedAssignees: List<String>,
    availableLabels: List<GitHubRepositoryLabel>,
    enabled: Boolean,
    testTagPrefix: String,
    labelsError: String?,
    assigneesError: String?,
    onOpenPicker: (IssueMetadataPickerKind) -> Unit,
    onRemoveLabel: (String) -> Unit,
    onRemoveAssignee: (String) -> Unit,
    onRetryMetadata: (IssueMetadataPickerKind) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MetadataChipGroup(
            title = "Rótulos",
            emptyHint = "Nenhum rótulo selecionado",
            actionLabel = if (selectedLabels.isEmpty()) "Selecionar" else "Editar",
            actionTag = "${testTagPrefix}_labels_picker_button",
            items = selectedLabels,
            enabled = enabled,
            errorMessage = labelsError,
            retryTag = "${testTagPrefix}_labels_inline_retry",
            onAction = { onOpenPicker(IssueMetadataPickerKind.LABELS) },
            onRetry = { onRetryMetadata(IssueMetadataPickerKind.LABELS) },
            chipContent = { label ->
                val colorArgb =
                    availableLabels
                        .firstOrNull { it.name.equals(label, ignoreCase = true) }
                        ?.let { parseLabelColorArgb(it.colorHex) }
                MetadataRemovableChip(
                    text = label,
                    removeContentDescription = "Remover rótulo $label",
                    testTag = "${testTagPrefix}_label_chip_$label",
                    enabled = enabled,
                    colorArgb = colorArgb,
                    onRemove = { onRemoveLabel(label) },
                )
            },
        )
        MetadataChipGroup(
            title = "Responsáveis",
            emptyHint = "Nenhum responsável selecionado",
            actionLabel = if (selectedAssignees.isEmpty()) "Selecionar" else "Editar",
            actionTag = "${testTagPrefix}_assignees_picker_button",
            items = selectedAssignees,
            enabled = enabled,
            errorMessage = assigneesError,
            retryTag = "${testTagPrefix}_assignees_inline_retry",
            onAction = { onOpenPicker(IssueMetadataPickerKind.ASSIGNEES) },
            onRetry = { onRetryMetadata(IssueMetadataPickerKind.ASSIGNEES) },
            chipContent = { login ->
                MetadataRemovableChip(
                    text = "@$login",
                    removeContentDescription = "Remover responsável @$login",
                    testTag = "${testTagPrefix}_assignee_chip_$login",
                    enabled = enabled,
                    colorArgb = null,
                    onRemove = { onRemoveAssignee(login) },
                )
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("LongParameterList")
@Composable
private fun MetadataChipGroup(
    title: String,
    emptyHint: String,
    actionLabel: String,
    actionTag: String,
    items: List<String>,
    enabled: Boolean,
    errorMessage: String?,
    retryTag: String,
    onAction: () -> Unit,
    onRetry: () -> Unit,
    chipContent: @Composable (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.accessibleHeading(),
            )
            TextButton(
                onClick = onAction,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag(actionTag),
            ) {
                Text(actionLabel)
            }
        }
        if (items.isEmpty()) {
            Text(
                text = emptyHint,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items.forEach { item -> chipContent(item) }
            }
        }
        if (errorMessage != null) {
            AccessibleErrorBanner(
                message = errorMessage,
                retryEnabled = enabled,
                retryTestTag = retryTag,
                onRetry = onRetry,
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun MetadataRemovableChip(
    text: String,
    removeContentDescription: String,
    testTag: String,
    enabled: Boolean,
    colorArgb: Long?,
    onRemove: () -> Unit,
) {
    InputChip(
        selected = true,
        onClick = onRemove,
        enabled = enabled,
        label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon =
            colorArgb?.let { argb ->
                {
                    Box(
                        modifier =
                            Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    )
                }
            },
        trailingIcon = {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = removeContentDescription,
                modifier = Modifier.size(16.dp),
            )
        },
        modifier =
            Modifier
                .minTouchTargetHeight()
                .testTag(testTag),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun IssueMetadataPickerSheet(
    model: IssueMetadataPickerSheetModel,
    onToggleOption: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by rememberSaveable(model.testTagPrefix) { mutableStateOf("") }
    val filteredOptions =
        remember(model.options, searchQuery) {
            val trimmed = searchQuery.trim().removePrefix("@").trim()
            if (trimmed.isEmpty()) {
                model.options
            } else {
                model.options.filter { option ->
                    option.primaryText.contains(trimmed, ignoreCase = true) ||
                        option.secondaryText?.contains(trimmed, ignoreCase = true) == true
                }
            }
        }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("${model.testTagPrefix}_sheet"),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = model.title,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.accessibleHeading().testTag("${model.testTagPrefix}_title"),
            )
            PickerSheetSearchField(
                query = searchQuery,
                placeholder = model.searchPlaceholder,
                testTag = "${model.testTagPrefix}_search_input",
                onQueryChange = { searchQuery = it },
            )
            PickerSheetBody(
                model = model,
                searchQuery = searchQuery,
                filteredOptions = filteredOptions,
                onToggleOption = onToggleOption,
                onRetry = onRetry,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PickerSheetFooter(
                selectedCount = model.selectedKeys.size,
                doneTestTag = "${model.testTagPrefix}_done_button",
                onDone = onDismiss,
            )
        }
    }
}

@Composable
private fun PickerSheetSearchField(
    query: String,
    placeholder: String,
    testTag: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = { Text(placeholder) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon =
            if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Limpar busca")
                    }
                }
            } else {
                null
            },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag(testTag),
    )
}

@Composable
private fun PickerSheetFooter(
    selectedCount: Int,
    doneTestTag: String,
    onDone: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val summaryText =
            when (selectedCount) {
                0 -> "Nenhum selecionado"
                1 -> "1 selecionado"
                else -> "$selectedCount selecionados"
            }
        Text(
            text = summaryText,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onDone,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.minTouchTargetHeight().testTag(doneTestTag),
        ) {
            Text("Concluir")
        }
    }
}

@Composable
private fun PickerSheetBody(
    model: IssueMetadataPickerSheetModel,
    searchQuery: String,
    filteredOptions: List<IssueMetadataPickerOption>,
    onToggleOption: (String) -> Unit,
    onRetry: () -> Unit,
) {
    when {
        model.loading -> {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp).testTag("${model.testTagPrefix}_loading"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text("Carregando…", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        model.errorMessage != null -> {
            AccessibleErrorBanner(
                message = model.errorMessage,
                retryTestTag = "${model.testTagPrefix}_retry_button",
                onRetry = onRetry,
            )
        }

        model.options.isEmpty() -> {
            Text(
                text = model.emptyRepositoryMessage,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag("${model.testTagPrefix}_empty"),
            )
        }

        filteredOptions.isEmpty() -> {
            val noResultsTag = "${model.testTagPrefix}_no_results"
            Text(
                text = "Nenhum resultado para \"${searchQuery.trim()}\".",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).testTag(noResultsTag),
            )
        }

        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(items = filteredOptions, key = { it.key }) { option ->
                    val checked = model.selectedKeys.any { it.equals(option.key, ignoreCase = true) }
                    PickerOptionRow(
                        option = option,
                        checked = checked,
                        testTag = "${model.testTagPrefix}_option_${option.key}",
                        onToggle = { onToggleOption(option.key) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerOptionRow(
    option: IssueMetadataPickerOption,
    checked: Boolean,
    testTag: String,
    onToggle: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .minTouchTargetHeight()
                .toggleable(
                    value = checked,
                    role = Role.Checkbox,
                    onValueChange = { onToggle() },
                ).padding(horizontal = 4.dp, vertical = 6.dp)
                .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        option.colorArgb?.let { argb ->
            Box(
                modifier =
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color(argb))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = option.primaryText,
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            option.secondaryText?.let { description ->
                Text(
                    text = description,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

internal fun buildIssueMetadataPickerSheetModel(
    kind: IssueMetadataPickerKind,
    controller: RepositoryIssueMetadataController,
    selectedLabels: List<String>,
    selectedAssignees: List<String>,
    testTagPrefix: String,
): IssueMetadataPickerSheetModel =
    when (kind) {
        IssueMetadataPickerKind.LABELS -> {
            IssueMetadataPickerSheetModel(
                title = "Selecionar rótulos",
                searchPlaceholder = "Filtrar rótulos…",
                emptyRepositoryMessage = "Nenhum rótulo disponível neste repositório.",
                testTagPrefix = "${testTagPrefix}_labels_picker",
                options =
                    controller.labels.map { label ->
                        IssueMetadataPickerOption(
                            key = label.name,
                            primaryText = label.name,
                            secondaryText = label.description,
                            colorArgb = parseLabelColorArgb(label.colorHex) ?: DEFAULT_LABEL_SWATCH_ARGB,
                        )
                    },
                selectedKeys = selectedLabels,
                loading = controller.labelsLoading,
                errorMessage = controller.labelsError,
            )
        }

        IssueMetadataPickerKind.ASSIGNEES -> {
            IssueMetadataPickerSheetModel(
                title = "Selecionar responsáveis",
                searchPlaceholder = "Filtrar responsáveis…",
                emptyRepositoryMessage = "Nenhum responsável disponível neste repositório.",
                testTagPrefix = "${testTagPrefix}_assignees_picker",
                options =
                    controller.assignees.map { assignee ->
                        IssueMetadataPickerOption(
                            key = assignee.login,
                            primaryText = "@${assignee.login}",
                        )
                    },
                selectedKeys = selectedAssignees,
                loading = controller.assigneesLoading,
                errorMessage = controller.assigneesError,
            )
        }
    }

private const val DEFAULT_LABEL_SWATCH_ARGB = 0xFF6E7781L
