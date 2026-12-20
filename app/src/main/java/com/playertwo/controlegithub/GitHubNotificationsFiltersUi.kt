package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal fun activeNotificationFilterCount(
    readFilter: NotificationReadFilter,
    typeFilter: NotificationTypeFilter,
    reasonFilter: NotificationReasonFilter,
): Int {
    var count = 0
    if (readFilter != NotificationReadFilter.ALL) count++
    if (typeFilter != NotificationTypeFilter.ALL) count++
    if (reasonFilter != NotificationReasonFilter.ALL) count++
    return count
}

internal fun notificationActiveFilterSummaryLabel(activeCount: Int): String =
    if (activeCount == 1) {
        "1 filtro ativo"
    } else {
        "$activeCount filtros ativos"
    }

internal fun notificationFilteredEmptyPaginationHint(loadedCount: Int): String =
    if (loadedCount == 1) {
        "Os filtros consideram apenas a notificação carregada até agora. " +
            "Você pode carregar mais páginas abaixo."
    } else {
        "Os filtros consideram apenas as $loadedCount notificações carregadas até agora. " +
            "Você pode carregar mais páginas abaixo."
    }

@Composable
internal fun NotificationActiveFilterSummaryRow(
    activeFilterCount: Int,
    onClearFilters: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("notifications-active-filters-summary"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = notificationActiveFilterSummaryLabel(activeFilterCount),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
        TextButton(
            onClick = onClearFilters,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier =
                Modifier
                    .minTouchTargetHeight()
                    .testTag("notifications-clear-filters"),
        ) {
            Text("Limpar filtros", fontSize = 13.sp)
        }
    }
}

@Composable
internal fun NotificationFilteredEmptyState(
    loadedCount: Int,
    hasNext: Boolean,
    onClearFilters: () -> Unit,
) {
    Surface(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("notifications-filtered-empty"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Nenhuma notificação encontrada com estes filtros.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (hasNext) {
                Text(
                    notificationFilteredEmptyPaginationHint(loadedCount),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.testTag("notifications-empty-pagination-hint"),
                )
            }
            OutlinedButton(
                onClick = onClearFilters,
                modifier =
                    Modifier
                        .minTouchTargetHeight()
                        .testTag("notifications-empty-clear-filters"),
            ) {
                Text("Limpar filtros")
            }
        }
    }
}
