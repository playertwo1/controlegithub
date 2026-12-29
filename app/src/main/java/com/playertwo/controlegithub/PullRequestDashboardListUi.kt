package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant

private const val ALL_REPOSITORIES_LABEL = "Todos os repositórios"

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PullDashboardFilters(
    overview: PullDashboardOverview,
    categoryCounts: PullDashboardOverview,
    filter: PullDashboardFilter,
    visibleCount: Int,
    onFilterChange: (PullDashboardFilter) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AccessibleSectionHeading("Pull requests")
        PullDashboardSearch(filter.query) { onFilterChange(filter.copy(query = it)) }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PullDashboardRepositoryPicker(overview, filter, onFilterChange)
            PullDashboardPicker(
                selected = filter.sort,
                options = PullDashboardSort.entries,
                label = PullDashboardSort::label,
                tag = "pull_dashboard_sort_picker",
            ) { onFilterChange(filter.copy(sort = it)) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PullDashboardCategory.entries
                .filter { it == PullDashboardCategory.ALL || it == filter.category || it.count(categoryCounts) > 0 }
                .forEach { category ->
                    FilterChip(
                        selected = filter.category == category,
                        onClick = { onFilterChange(filter.copy(category = category)) },
                        label = { Text("${category.label} ${category.count(categoryCounts)}") },
                        modifier = Modifier.testTag("pull_dashboard_chip_${category.name.lowercase()}"),
                    )
                }
        }
        Text(
            "Mostrando $visibleCount de ${overview.total} PRs",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            modifier = Modifier.politeLiveRegion(),
        )
    }
}

/** O mesmo filtro vale para os dois lados do painel. */
@Composable
internal fun PullDashboardRepositoryPicker(
    overview: PullDashboardOverview,
    filter: PullDashboardFilter,
    onFilterChange: (PullDashboardFilter) -> Unit,
) = PullDashboardPicker(
    selected = filter.repository,
    options = listOf(null) + overview.repositories.map(PullDashboardRepository::fullName),
    label = { it?.substringAfter('/') ?: ALL_REPOSITORIES_LABEL },
    tag = "pull_dashboard_repository_picker",
) { onFilterChange(filter.copy(repository = it)) }

@Composable
private fun PullDashboardSearch(
    query: String,
    onQueryChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text("Buscar pull requests") },
        placeholder = { Text("Título, número ou repositório") },
        singleLine = true,
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Outlined.Close, contentDescription = "Limpar busca")
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth().testTag("pull_dashboard_search"),
    )
}

@Composable
internal fun <T> PullDashboardPicker(
    selected: T,
    options: List<T>,
    label: (T) -> String,
    tag: String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(
            onClick = { expanded = true },
            contentPadding = PaddingValues(start = 16.dp, end = 10.dp),
            modifier = Modifier.minTouchTargetHeight().expandableState(expanded).testTag(tag),
        ) {
            Text(label(selected))
            Icon(Icons.Outlined.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(label(option)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PullDashboardGroupHeader(
    repository: String,
    pullCount: Int,
) {
    val context = LocalContext.current
    val url = githubRepositoryBrowserUrl(repository)?.let { "$it/pulls" }
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        AccessibleSectionHeading(
            "${repository.substringAfter('/')} · $pullCount",
            fontSize = 17.sp,
        )
        if (url != null) {
            TextButton(
                onClick = { openExternalUriSafely(context, url) },
                modifier = Modifier.minTouchTargetHeight(),
            ) {
                Text("Ver no GitHub")
            }
        }
    }
}

private fun PullDashboardItem.originLine(now: Instant): String =
    listOfNotNull(
        formatPullRequestAge(pullRequest.createdAt, now)?.let { "Aberto $it" },
        pullRequest.author?.let { "por @$it" },
    ).joinToString(" ")

private fun PullDashboardItem.changeLine(now: Instant): String =
    listOfNotNull(
        formatPullRequestAge(pullRequest.updatedAt, now)?.let { "Atualizado $it" },
        "+$additions −$deletions em $changedFiles ${if (changedFiles == 1) "arquivo" else "arquivos"}",
    ).joinToString(" · ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PullDashboardCard(
    item: PullDashboardItem,
    now: Instant,
    onShowReasons: () -> Unit,
    onClick: () -> Unit,
) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    AccessibleClickableCard(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 1.dp,
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.testTag("pull_dashboard_card_${item.pullRequest.identity}"),
    ) {
        Text(item.pullRequest.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text("#${item.pullRequest.number}", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            PullDashboardBadge(item.status.badge, item.status.color())
            item.blockers().forEach { PullDashboardBadge(it, secondary) }
            if (item.checks.total > 0) {
                Text("checks ${item.checks.passed}/${item.checks.total}", color = secondary, fontSize = 13.sp)
            }
        }
        item.originLine(now).takeIf(String::isNotEmpty)?.let { Text(it, color = secondary, fontSize = 13.sp) }
        Text(item.changeLine(now), color = secondary, fontSize = 13.sp)
        TextButton(
            onClick = onShowReasons,
            modifier = Modifier.testTag("pull_dashboard_reasons_${item.pullRequest.identity}"),
        ) {
            Text(if (item.status == PullDashboardStatus.READY) "Ver regras" else "Por que parou")
        }
    }
}
