package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
internal fun rememberDebouncedWorkFilter(
    filter: WorkListFilter,
    immediateSubmitVersion: Int,
    debounceMillis: Long = WORK_LIST_SEARCH_DEBOUNCE_MILLIS,
): WorkListFilter {
    var debouncedQuery by rememberSaveable { mutableStateOf(filter.query) }
    LaunchedEffect(filter.query) {
        if (filter.query.isBlank()) {
            debouncedQuery = ""
        } else {
            delay(debounceMillis)
            debouncedQuery = filter.query
        }
    }
    LaunchedEffect(immediateSubmitVersion) {
        if (immediateSubmitVersion > 0) {
            debouncedQuery = filter.query
        }
    }
    return remember(debouncedQuery, filter.label, filter.author, filter.sort) {
        filter.copy(query = debouncedQuery)
    }
}

@Suppress("LongParameterList", "LongMethod")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WorkListSearchFilterBar(
    filter: WorkListFilter,
    onFilterChange: (WorkListFilter) -> Unit,
    onSubmitSearch: () -> Unit,
    searchLabel: String,
    searchPlaceholder: String,
    availableLabels: List<String>,
    availableAuthors: List<String>,
    tagPrefix: String,
    modifier: Modifier = Modifier,
    showAuthorFilter: Boolean = true,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    var showLabelDialog by rememberSaveable(tagPrefix) { mutableStateOf(false) }
    var showAuthorDialog by rememberSaveable(tagPrefix) { mutableStateOf(false) }
    var showSortDialog by rememberSaveable(tagPrefix) { mutableStateOf(false) }
    val displayFilter = if (showAuthorFilter) filter else filter.copy(author = null)

    LaunchedEffect(showAuthorFilter) {
        if (!showAuthorFilter) {
            showAuthorDialog = false
        }
    }

    if (showLabelDialog) {
        WorkListValuePickerDialog(
            title = "Filtrar por rótulo",
            fieldLabel = "Nome do rótulo",
            fieldPlaceholder = "Ex.: bug, enhancement",
            initialValue = filter.normalizedLabel.orEmpty(),
            suggestions = availableLabels,
            suggestionPrefix = "",
            tagPrefix = "${tagPrefix}_label_dialog",
            onDismiss = { showLabelDialog = false },
            onConfirm = { chosen ->
                showLabelDialog = false
                onFilterChange(filter.copy(label = chosen.trim().takeIf(String::isNotBlank)))
            },
        )
    }

    if (showAuthorFilter && showAuthorDialog) {
        WorkListValuePickerDialog(
            title = "Filtrar por autor",
            fieldLabel = "Usuário do GitHub",
            fieldPlaceholder = "Ex.: octocat",
            initialValue = filter.normalizedAuthor.orEmpty(),
            suggestions = availableAuthors,
            suggestionPrefix = "@",
            tagPrefix = "${tagPrefix}_author_dialog",
            onDismiss = { showAuthorDialog = false },
            onConfirm = { chosen ->
                showAuthorDialog = false
                onFilterChange(filter.copy(author = sanitizeAuthorLogin(chosen)))
            },
        )
    }

    if (showSortDialog) {
        WorkListSortPickerDialog(
            selectedSort = filter.sort,
            tagPrefix = "${tagPrefix}_sort_dialog",
            onDismiss = { showSortDialog = false },
            onSelect = { chosen ->
                showSortDialog = false
                onFilterChange(filter.copy(sort = chosen))
            },
        )
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = filter.query,
            onValueChange = { updated -> onFilterChange(filter.copy(query = updated)) },
            label = { Text(searchLabel) },
            placeholder = { Text(searchPlaceholder) },
            singleLine = true,
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                )
            },
            trailingIcon = {
                if (filter.query.isNotEmpty()) {
                    IconButton(
                        onClick = { onFilterChange(filter.copy(query = "")) },
                        modifier =
                            Modifier
                                .minTouchTarget()
                                .testTag("${tagPrefix}_search_clear"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Limpar busca",
                        )
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions =
                KeyboardActions(
                    onSearch = {
                        keyboardController?.hide()
                        onSubmitSearch()
                    },
                ),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("${tagPrefix}_search_input"),
        )

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val activeLabel = filter.normalizedLabel
            FilterChip(
                selected = activeLabel != null,
                onClick = { showLabelDialog = true },
                label = {
                    Text(if (activeLabel != null) "Rótulo: $activeLabel" else "Rótulo")
                },
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("${tagPrefix}_filter_label"),
            )

            if (showAuthorFilter) {
                val activeAuthor = filter.normalizedAuthor
                FilterChip(
                    selected = activeAuthor != null,
                    onClick = { showAuthorDialog = true },
                    label = {
                        Text(if (activeAuthor != null) "Autor: @$activeAuthor" else "Autor")
                    },
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("${tagPrefix}_filter_author"),
                )
            }

            val isCustomSort = filter.sort != WorkItemSort.DEFAULT
            FilterChip(
                selected = isCustomSort,
                onClick = { showSortDialog = true },
                label = {
                    Text(if (isCustomSort) "Ordenar: ${filter.sort.label}" else "Ordenar")
                },
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("${tagPrefix}_filter_sort"),
            )
        }

        if (displayFilter.hasActiveFilters) {
            ActiveWorkFilterChipsRow(
                filter = displayFilter,
                onFilterChange = onFilterChange,
                tagPrefix = tagPrefix,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveWorkFilterChipsRow(
    filter: WorkListFilter,
    onFilterChange: (WorkListFilter) -> Unit,
    tagPrefix: String,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.testTag("${tagPrefix}_active_filters_row"),
    ) {
        val activeQuery = filter.normalizedQuery
        if (activeQuery.isNotEmpty()) {
            RemovableFilterChip(
                label = "Busca: $activeQuery",
                removeDescription = "Remover filtro de busca $activeQuery",
                tag = "${tagPrefix}_active_query",
                onRemove = { onFilterChange(filter.copy(query = "")) },
            )
        }
        val activeLabel = filter.normalizedLabel
        if (activeLabel != null) {
            RemovableFilterChip(
                label = "Rótulo: $activeLabel",
                removeDescription = "Remover filtro de rótulo $activeLabel",
                tag = "${tagPrefix}_active_label",
                onRemove = { onFilterChange(filter.copy(label = null)) },
            )
        }
        val activeAuthor = filter.normalizedAuthor
        if (activeAuthor != null) {
            RemovableFilterChip(
                label = "Autor: @$activeAuthor",
                removeDescription = "Remover filtro de autor @$activeAuthor",
                tag = "${tagPrefix}_active_author",
                onRemove = { onFilterChange(filter.copy(author = null)) },
            )
        }
        if (filter.sort != WorkItemSort.DEFAULT) {
            RemovableFilterChip(
                label = "Ordem: ${filter.sort.label}",
                removeDescription = "Remover ordenação ${filter.sort.label}",
                tag = "${tagPrefix}_active_sort",
                onRemove = { onFilterChange(filter.copy(sort = WorkItemSort.DEFAULT)) },
            )
        }
        TextButton(
            onClick = { onFilterChange(filter.cleared()) },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier =
                Modifier
                    .minTouchTargetHeight()
                    .testTag("${tagPrefix}_clear_all_filters"),
        ) {
            Text("Limpar filtros", fontSize = 13.sp)
        }
    }
}

@Composable
private fun RemovableFilterChip(
    label: String,
    removeDescription: String,
    tag: String,
    onRemove: () -> Unit,
) {
    InputChip(
        selected = true,
        onClick = onRemove,
        label = { Text(label, fontSize = 12.sp) },
        trailingIcon = {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        modifier =
            Modifier
                .minTouchTargetHeight()
                .semantics { contentDescription = removeDescription }
                .testTag(tag),
    )
}

@Suppress("LongParameterList", "LongMethod")
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkListValuePickerDialog(
    title: String,
    fieldLabel: String,
    fieldPlaceholder: String,
    initialValue: String,
    suggestions: List<String>,
    suggestionPrefix: String,
    tagPrefix: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var draft by rememberSaveable(tagPrefix, initialValue) { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    label = { Text(fieldLabel) },
                    placeholder = { Text(fieldPlaceholder) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { onConfirm(draft) }),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .testTag("${tagPrefix}_input"),
                )
                if (suggestions.isNotEmpty()) {
                    Text(
                        "Sugestões",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        suggestions.forEach { option ->
                            val isSelected = draft.trim().removePrefix("@").equals(option, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = { onConfirm(option) },
                                label = { Text("$suggestionPrefix$option") },
                                modifier =
                                    Modifier
                                        .minTouchTargetHeight()
                                        .testTag("${tagPrefix}_option_$option"),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(draft) },
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("${tagPrefix}_apply"),
            ) {
                Text("Aplicar")
            }
        },
        dismissButton = {
            if (initialValue.isNotBlank()) {
                TextButton(
                    onClick = { onConfirm("") },
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("${tagPrefix}_clear"),
                ) {
                    Text("Limpar")
                }
            } else {
                TextButton(
                    onClick = onDismiss,
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("${tagPrefix}_cancel"),
                ) {
                    Text("Cancelar")
                }
            }
        },
    )
}

@Composable
private fun WorkListSortPickerDialog(
    selectedSort: WorkItemSort,
    tagPrefix: String,
    onDismiss: () -> Unit,
    onSelect: (WorkItemSort) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ordenar por") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WorkItemSort.entries.forEach { option ->
                    val isSelected = option == selectedSort
                    OutlinedButton(
                        onClick = { onSelect(option) },
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .minTouchTargetHeight()
                                .testTag("${tagPrefix}_${option.name.lowercase()}"),
                    ) {
                        Text(if (isSelected) "${option.label} (atual)" else option.label)
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.minTouchTargetHeight(),
            ) {
                Text("Cancelar")
            }
        },
    )
}

@Suppress("LongParameterList")
@Composable
internal fun WorkListEmptyState(
    hasActiveFilters: Boolean,
    defaultMessage: String,
    filteredMessage: String,
    onClearFilters: () -> Unit,
    tagPrefix: String,
    modifier: Modifier = Modifier,
) {
    if (hasActiveFilters) {
        Column(
            modifier = modifier.fillMaxWidth().testTag("${tagPrefix}_filtered_empty"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                filteredMessage,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onClearFilters,
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("${tagPrefix}_empty_clear_filters"),
            ) {
                Text("Limpar filtros")
            }
        }
    } else {
        Text(
            defaultMessage,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
    }
}

@Composable
internal fun rememberSearchSubmitTrigger(): Pair<Int, () -> Unit> {
    var version by remember { mutableIntStateOf(0) }
    return version to { version++ }
}
