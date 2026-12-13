package com.playertwo.controlegithub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val MinTouchTargetSize = 48.dp

internal const val ACCESSIBILITY_STATE_EXPANDED = "Expandido"
internal const val ACCESSIBILITY_STATE_COLLAPSED = "Recolhido"

internal fun expandableStateLabel(expanded: Boolean): String =
    if (expanded) ACCESSIBILITY_STATE_EXPANDED else ACCESSIBILITY_STATE_COLLAPSED

internal fun Modifier.minTouchTarget(): Modifier =
    defaultMinSize(minWidth = MinTouchTargetSize, minHeight = MinTouchTargetSize)

internal fun Modifier.minTouchTargetHeight(): Modifier =
    heightIn(min = MinTouchTargetSize)

internal fun Modifier.accessibleHeading(): Modifier =
    semantics { heading() }

internal fun Modifier.politeLiveRegion(): Modifier =
    semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }

internal fun Modifier.expandableState(expanded: Boolean): Modifier =
    semantics { stateDescription = expandableStateLabel(expanded) }

internal fun Modifier.expandableButton(expanded: Boolean, onClick: () -> Unit): Modifier =
    expandableState(expanded).clickable(role = Role.Button, onClick = onClick)

internal fun Modifier.accessibleModeToggle(selected: Boolean): Modifier =
    minTouchTargetHeight().semantics { this.selected = selected }

@Composable
internal fun AccessibleStatusBanner(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    leadingIcon: ImageVector? = null
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        modifier = modifier
            .fillMaxWidth()
            .politeLiveRegion()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = text,
                color = contentColor,
                fontSize = 13.sp,
                fontWeight = if (isError) FontWeight.Normal else FontWeight.Medium
            )
        }
    }
}

@Composable
internal fun RecentRepositoriesSection(
    entries: List<RecentRepositoryEntry>,
    onClearHistory: () -> Unit,
    onSelectEntry: (RecentRepositoryEntry) -> Unit,
    modifier: Modifier = Modifier,
    useCardContainer: Boolean = false
) {
    if (entries.isEmpty()) return

    val content: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (useCardContainer) Modifier.padding(16.dp) else Modifier),
            verticalArrangement = Arrangement.spacedBy(if (useCardContainer) 8.dp else 4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Visitados recentemente", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                TextButton(
                    onClick = onClearHistory,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .minTouchTargetHeight()
                        .testTag("clear_recent_repositories_button")
                ) {
                    Text("Limpar histórico", fontSize = 12.sp)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                entries.forEach { entry ->
                    FilterChip(
                        selected = false,
                        onClick = { onSelectEntry(entry) },
                        label = { Text("↺ ${entry.fullName}", fontSize = 12.sp) },
                        modifier = Modifier.testTag("recent_repo_chip_${entry.fullName}")
                    )
                }
            }
        }
    }

    if (useCardContainer) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.fillMaxWidth()
        ) {
            content()
        }
    } else {
        Box(modifier = modifier.fillMaxWidth()) {
            content()
        }
    }
}
