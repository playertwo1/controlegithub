package com.playertwo.controlegithub

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

internal enum class NotificationReadFilter(
    val label: String,
) {
    ALL("Todas"),
    UNREAD("Não lidas"),
    READ("Lidas"),
}

internal enum class NotificationTypeFilter(
    val label: String,
) {
    ALL("Todos"),
    ISSUE("Issue"),
    PULL_REQUEST("Pull request"),
    REPOSITORY("Repositório"),
    OTHER("Outro"),
}

internal enum class NotificationReasonFilter(
    val label: String,
) {
    ALL("Todos os motivos"),
    REVIEW_REQUESTED("Revisão solicitada"),
    MENTIONS("Menções"),
    ASSIGNED("Atribuída"),
    CI("CI"),
    AUTHOR("Autor"),
    OTHER("Outros"),
}

private val PRIMARY_NOTIFICATION_REASONS =
    setOf(
        "review_requested",
        "mention",
        "team_mention",
        "assign",
        "ci_activity",
        "author",
    )

internal fun matchesNotificationReason(
    filter: NotificationReasonFilter,
    reason: String,
): Boolean {
    val normalized = reason.trim().lowercase(Locale.ROOT)
    return when (filter) {
        NotificationReasonFilter.ALL -> true
        NotificationReasonFilter.REVIEW_REQUESTED -> normalized == "review_requested"
        NotificationReasonFilter.MENTIONS -> normalized == "mention" || normalized == "team_mention"
        NotificationReasonFilter.ASSIGNED -> normalized == "assign"
        NotificationReasonFilter.CI -> normalized == "ci_activity"
        NotificationReasonFilter.AUTHOR -> normalized == "author"
        NotificationReasonFilter.OTHER -> normalized !in PRIMARY_NOTIFICATION_REASONS
    }
}

internal fun filterNotifications(
    notifications: List<GitHubNotification>,
    readFilter: NotificationReadFilter,
    typeFilter: NotificationTypeFilter,
    reasonFilter: NotificationReasonFilter,
    justReadIds: Set<String> = emptySet(),
): List<GitHubNotification> =
    notifications.filter { notification ->
        val matchesRead =
            when (readFilter) {
                NotificationReadFilter.ALL -> true
                NotificationReadFilter.UNREAD -> notification.unread || notification.id in justReadIds
                NotificationReadFilter.READ -> !notification.unread
            }
        val matchesType =
            when (typeFilter) {
                NotificationTypeFilter.ALL -> {
                    true
                }

                NotificationTypeFilter.ISSUE -> {
                    notification.subjectType == "Issue"
                }

                NotificationTypeFilter.PULL_REQUEST -> {
                    notification.subjectType == "PullRequest"
                }

                NotificationTypeFilter.REPOSITORY -> {
                    notification.subjectType == "Repository" || notification.subjectType == null
                }

                NotificationTypeFilter.OTHER -> {
                    notification.subjectType !in setOf(null, "Issue", "PullRequest", "Repository")
                }
            }
        matchesRead && matchesType && matchesNotificationReason(reasonFilter, notification.reason)
    }

internal fun restoreNotificationAt(
    current: List<GitHubNotification>,
    item: GitHubNotification,
    index: Int,
): List<GitHubNotification> {
    if (current.any { it.id == item.id }) return current
    val targetIndex = index.coerceIn(0, current.size)
    return current.toMutableList().apply { add(targetIndex, item) }
}

internal class NotificationCardOverflowActions(
    val onOpenDetails: () -> Unit,
    val onOpenRepository: () -> Unit,
    val onOpenReleases: () -> Unit,
)

internal class NotificationCardActions(
    val onClick: () -> Unit,
    val onMarkAsRead: () -> Unit,
    val onMarkAsDone: () -> Unit,
    val onMute: () -> Unit,
    val overflow: NotificationCardOverflowActions,
)

@Composable
internal fun NotificationCardTriageRow(
    notification: GitHubNotification,
    actions: NotificationCardActions,
    isOffline: Boolean,
    isBusy: Boolean,
) {
    val hasValidRepository = notificationRepository(notification) != null
    val triageEnabled = !isOffline && !isBusy
    val titleLabel = notification.title ?: notification.repositoryFullName

    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NotificationCardInlineButtons(
            notification = notification,
            actions = actions,
            triageEnabled = triageEnabled,
            isBusy = isBusy,
            modifier = Modifier.weight(1f),
        )
        NotificationCardOverflowMenu(
            notificationId = notification.id,
            titleLabel = titleLabel,
            hasValidRepository = hasValidRepository,
            actions = actions.overflow,
        )
    }
}

@Composable
private fun NotificationCardInlineButtons(
    notification: GitHubNotification,
    actions: NotificationCardActions,
    triageEnabled: Boolean,
    isBusy: Boolean,
    modifier: Modifier = Modifier,
) {
    val titleLabel = notification.title ?: notification.repositoryFullName
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isBusy) {
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier =
                    Modifier
                        .padding(horizontal = 8.dp)
                        .size(16.dp)
                        .testTag("notification-card-busy-${notification.id}"),
            )
        }
        if (notification.unread) {
            TriageActionButton(
                label = "Marcar como lida",
                contentDesc = "Marcar $titleLabel como lida",
                enabled = triageEnabled,
                testTag = "notification-card-mark-read-${notification.id}",
                onClick = actions.onMarkAsRead,
            )
        }
        TriageActionButton(
            label = "Concluir",
            contentDesc = "Concluir $titleLabel",
            enabled = triageEnabled,
            testTag = "notification-card-done-${notification.id}",
            onClick = actions.onMarkAsDone,
        )
        TriageActionButton(
            label = "Silenciar",
            contentDesc = "Silenciar $titleLabel",
            enabled = triageEnabled,
            testTag = "notification-card-mute-${notification.id}",
            onClick = actions.onMute,
        )
    }
}

@Composable
private fun TriageActionButton(
    label: String,
    contentDesc: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        modifier =
            Modifier
                .minTouchTargetHeight()
                .semantics { contentDescription = contentDesc }
                .testTag(testTag),
    ) {
        Text(label, fontSize = 13.sp)
    }
}

@Composable
private fun NotificationCardOverflowMenu(
    notificationId: String,
    titleLabel: String,
    hasValidRepository: Boolean,
    actions: NotificationCardOverflowActions,
) {
    var expanded by remember(notificationId) { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { expanded = true },
            modifier =
                Modifier
                    .minTouchTarget()
                    .testTag("notification-card-more-$notificationId"),
        ) {
            Icon(
                Icons.Outlined.MoreVert,
                contentDescription = "Mais opções para $titleLabel",
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text("Detalhes") },
                onClick = {
                    expanded = false
                    actions.onOpenDetails()
                },
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("notification-card-details-$notificationId"),
            )
            if (hasValidRepository) {
                DropdownMenuItem(
                    text = { Text("Abrir repositório") },
                    onClick = {
                        expanded = false
                        actions.onOpenRepository()
                    },
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("notification-card-open-repo-$notificationId"),
                )
                DropdownMenuItem(
                    text = { Text("Releases e APKs") },
                    onClick = {
                        expanded = false
                        actions.onOpenReleases()
                    },
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("notification-card-open-releases-$notificationId"),
                )
            }
        }
    }
}

@Composable
internal fun MarkAllReadConfirmationDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Marcar todas como lidas?") },
        text = { Text("Todas as notificações não lidas serão marcadas como lidas no GitHub.") },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("notifications-mark-all-confirm"),
            ) {
                Text("Marcar todas")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("notifications-mark-all-cancel"),
            ) {
                Text("Cancelar")
            }
        },
    )
}
