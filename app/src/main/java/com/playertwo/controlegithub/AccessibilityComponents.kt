package com.playertwo.controlegithub

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val MinTouchTargetSize = 48.dp

internal const val ACCESSIBILITY_STATE_EXPANDED = "Expandido"
internal const val ACCESSIBILITY_STATE_COLLAPSED = "Recolhido"

internal fun expandableStateLabel(expanded: Boolean): String = if (expanded) ACCESSIBILITY_STATE_EXPANDED else ACCESSIBILITY_STATE_COLLAPSED

internal fun Modifier.minTouchTarget(): Modifier = defaultMinSize(minWidth = MinTouchTargetSize, minHeight = MinTouchTargetSize)

internal fun Modifier.minTouchTargetHeight(): Modifier = heightIn(min = MinTouchTargetSize)

internal fun Modifier.accessibleHeading(): Modifier = semantics { heading() }

internal fun Modifier.politeLiveRegion(): Modifier = semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }

internal fun Modifier.expandableState(expanded: Boolean): Modifier = semantics { stateDescription = expandableStateLabel(expanded) }

internal fun Modifier.expandableButton(
    expanded: Boolean,
    onClick: () -> Unit,
): Modifier = expandableState(expanded).clickable(role = Role.Button, onClick = onClick)

internal fun Modifier.accessibleModeToggle(selected: Boolean): Modifier = minTouchTargetHeight().semantics { this.selected = selected }

@Suppress("LongParameterList")
@Composable
internal fun AccessibleStatusBanner(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    leadingIcon: ImageVector? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    actionLabel: String? = null,
    actionTestTag: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val containerColor =
        if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val contentColor =
        if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
    val hasAction = !actionLabel.isNullOrBlank() && onAction != null
    val hasInteractiveAction = actions != null || hasAction

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (hasInteractiveAction) Modifier else Modifier.politeLiveRegion()),
    ) {
        Row(
            modifier =
                Modifier.padding(
                    horizontal = 14.dp,
                    vertical = if (!hasInteractiveAction) 12.dp else 6.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            leadingIcon?.let { icon ->
                Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
            }
            Text(
                text = text,
                color = contentColor,
                fontSize = 13.sp,
                fontWeight = if (isError) FontWeight.Normal else FontWeight.Medium,
                modifier =
                    if (hasInteractiveAction) {
                        Modifier
                            .weight(1f)
                            .politeLiveRegion()
                    } else {
                        Modifier
                    },
            )
            if (actions != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    content = actions,
                )
            }
            if (hasAction) {
                StatusBannerActionButton(
                    label = actionLabel!!,
                    testTag = actionTestTag,
                    color = if (isError) contentColor else MaterialTheme.colorScheme.primary,
                    onClick = onAction!!,
                )
            }
        }
    }
}

@Composable
private fun StatusBannerActionButton(
    label: String,
    testTag: String?,
    color: Color,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        modifier =
            Modifier
                .minTouchTargetHeight()
                .then(testTag?.let(Modifier::testTag) ?: Modifier),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
    }
}

@Composable
internal fun AccessibleScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    backContentDescription: String = "Voltar",
    titleFontSize: TextUnit = 22.sp,
    titleStyle: TextStyle? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = backContentDescription)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            if (titleStyle != null) {
                Text(
                    text = title,
                    style = titleStyle,
                    modifier = Modifier.accessibleHeading(),
                )
            } else {
                Text(
                    text = title,
                    fontSize = titleFontSize,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.accessibleHeading(),
                )
            }
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
        }
        actions()
    }
}

@Composable
internal fun AccessibleSectionHeading(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 20.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    color: Color = Color.Unspecified,
) {
    Text(
        text = text,
        fontSize = fontSize,
        fontWeight = fontWeight,
        color = color,
        modifier = modifier.accessibleHeading(),
    )
}

@Composable
internal fun AccessibleClickableCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    shape: Shape = RoundedCornerShape(18.dp),
    color: Color = MaterialTheme.colorScheme.surface,
    tonalElevation: Dp = 0.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(6.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier =
            modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onClick)
                    } else {
                        Modifier
                    },
                ),
        shape = shape,
        color = color,
        tonalElevation = tonalElevation,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
            verticalArrangement = verticalArrangement,
            content = content,
        )
    }
}

internal data class BreadcrumbSegment(
    val label: String,
    val onClick: () -> Unit,
    val testTag: String? = null,
)

@Composable
internal fun AccessibleBreadcrumbBar(
    segments: List<BreadcrumbSegment>,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        segments.forEachIndexed { index, segment ->
            if (index > 0) {
                Text(
                    text = "/",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 2.dp),
                )
            }
            val isCurrent = index == segments.lastIndex
            TextButton(
                onClick = segment.onClick,
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .semantics { selected = isCurrent }
                        .then(segment.testTag?.let(Modifier::testTag) ?: Modifier),
            ) {
                Text(
                    text = segment.label,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
internal fun AccessibleErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    retryLabel: String = "Tentar novamente",
    retryEnabled: Boolean = true,
    retryTestTag: String? = null,
    bannerModifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AccessibleStatusBanner(
            text = message,
            isError = true,
            modifier = bannerModifier,
        )
        if (!detail.isNullOrBlank()) {
            Text(
                text = detail,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                modifier = Modifier.politeLiveRegion(),
            )
        }
        if (onRetry != null) {
            TextButton(
                onClick = onRetry,
                enabled = retryEnabled,
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .then(retryTestTag?.let(Modifier::testTag) ?: Modifier),
            ) {
                Text(retryLabel)
            }
        }
    }
}

@Composable
internal fun RecentRepositoriesSection(
    entries: List<RecentRepositoryEntry>,
    onClearHistory: () -> Unit,
    onSelectEntry: (RecentRepositoryEntry) -> Unit,
    modifier: Modifier = Modifier,
    useCardContainer: Boolean = false,
) {
    if (entries.isEmpty()) return

    val content: @Composable () -> Unit = {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .then(if (useCardContainer) Modifier.padding(16.dp) else Modifier),
            verticalArrangement = Arrangement.spacedBy(if (useCardContainer) 8.dp else 4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Visitados recentemente", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                TextButton(
                    onClick = onClearHistory,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("clear_recent_repositories_button"),
                ) {
                    Text("Limpar histórico", fontSize = 12.sp)
                }
            }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                entries.forEach { entry ->
                    FilterChip(
                        selected = false,
                        onClick = { onSelectEntry(entry) },
                        label = { Text("↺ ${entry.fullName}", fontSize = 12.sp) },
                        modifier = Modifier.testTag("recent_repo_chip_${entry.fullName}"),
                    )
                }
            }
        }
    }

    if (useCardContainer) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = modifier.fillMaxWidth(),
        ) {
            content()
        }
    } else {
        Box(modifier = modifier.fillMaxWidth()) {
            content()
        }
    }
}
