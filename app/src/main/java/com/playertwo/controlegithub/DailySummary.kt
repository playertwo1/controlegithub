package com.playertwo.controlegithub

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal enum class DailySummaryDataSource(
    val label: String,
) {
    ONLINE("Ao vivo do GitHub"),
    CACHED("Cache local"),
    PARTIAL("Cobertura parcial"),
}

internal enum class DailySummarySourceStatus {
    LIVE,
    CACHED,
    UNAVAILABLE,
    NO_REPOSITORIES,
}

internal data class DailySummaryMetrics(
    val totalNotifications: Int,
    val unreadNotifications: Int,
    val reviewRequests: Int,
    val mentions: Int,
    val successfulWorkflows: Int,
    val failedWorkflows: Int,
    val activeIssues: Int,
    val notificationsStatus: DailySummarySourceStatus = DailySummarySourceStatus.LIVE,
    val workflowsStatus: DailySummarySourceStatus = DailySummarySourceStatus.LIVE,
    val issuesStatus: DailySummarySourceStatus = DailySummarySourceStatus.LIVE,
    val monitoredCiRepositories: Int = 0,
)

internal data class DailySummaryItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val timestamp: Instant,
)

internal data class DailySummary(
    val windowStart: Instant,
    val windowEnd: Instant,
    val zoneId: ZoneId,
    val metrics: DailySummaryMetrics,
    val items: List<DailySummaryItem>,
    val dataSource: DailySummaryDataSource,
    val cachedAtMillis: Long? = null,
    val notificationsStatus: DailySummarySourceStatus = metrics.notificationsStatus,
    val workflowsStatus: DailySummarySourceStatus = metrics.workflowsStatus,
    val issuesStatus: DailySummarySourceStatus = metrics.issuesStatus,
    val monitoredCiRepositories: Int = metrics.monitoredCiRepositories,
)

internal fun formatDailySummaryCiScope(
    status: DailySummarySourceStatus,
    monitoredRepositories: Int,
): String? =
    when {
        status == DailySummarySourceStatus.UNAVAILABLE -> "CI indisponível no momento"
        status == DailySummarySourceStatus.NO_REPOSITORIES -> "CI sem repositórios ativos no período"
        monitoredRepositories == 1 -> "CI em 1 repositório ativo"
        monitoredRepositories > 1 -> "CI em $monitoredRepositories repositórios ativos"
        else -> null
    }

internal fun buildDailySummary(
    notifications: List<GitHubNotification> = emptyList(),
    workflowRuns: List<GitHubWorkflowRun> = emptyList(),
    issues: List<GitHubIssue> = emptyList(),
    windowStart: Instant,
    windowEnd: Instant,
    zoneId: ZoneId = ZoneId.systemDefault(),
    isOfflineCache: Boolean = false,
    cachedAtMillis: Long? = null,
    hasPartialFailure: Boolean = false,
    notificationsStatus: DailySummarySourceStatus? = null,
    workflowsStatus: DailySummarySourceStatus? = null,
    issuesStatus: DailySummarySourceStatus? = null,
    monitoredCiRepositories: Int = 0,
    hasPartialCiCoverage: Boolean = false,
): DailySummary {
    val defaultStatus = if (isOfflineCache) DailySummarySourceStatus.CACHED else DailySummarySourceStatus.LIVE
    val resolvedNotificationsStatus = notificationsStatus ?: defaultStatus
    val resolvedWorkflowsStatus = workflowsStatus ?: defaultStatus
    val resolvedIssuesStatus = issuesStatus ?: defaultStatus
    val resolvedMonitoredCiRepositories = monitoredCiRepositories.coerceAtLeast(0)

    val uniqueNotifications =
        if (resolvedNotificationsStatus == DailySummarySourceStatus.UNAVAILABLE) {
            emptyList()
        } else {
            notifications
                .distinctBy { it.id }
                .filter { it.updatedAt != null && it.updatedAt in windowStart..windowEnd }
        }

    val uniqueWorkflowRuns =
        if (resolvedWorkflowsStatus == DailySummarySourceStatus.UNAVAILABLE) {
            emptyList()
        } else {
            workflowRuns
                .distinctBy { it.id }
                .filter { it.createdAt != null && it.createdAt in windowStart..windowEnd }
        }

    val uniqueIssues =
        if (resolvedIssuesStatus == DailySummarySourceStatus.UNAVAILABLE) {
            emptyList()
        } else {
            issues
                .distinctBy { it.identity }
                .filter { it.updatedAt != null && it.updatedAt in windowStart..windowEnd }
        }

    val unread = uniqueNotifications.count { it.unread }
    val reviewRequests = uniqueNotifications.count { it.reason.equals("review_requested", ignoreCase = true) }
    val mentions =
        uniqueNotifications.count {
            it.reason.equals("mention", ignoreCase = true) || it.reason.equals("team_mention", ignoreCase = true)
        }
    val successWorkflows = uniqueWorkflowRuns.count { it.conclusion.equals("success", ignoreCase = true) }
    val failWorkflows =
        uniqueWorkflowRuns.count {
            it.conclusion.equals("failure", ignoreCase = true) || it.conclusion.equals("timed_out", ignoreCase = true)
        }
    val activeIssues = uniqueIssues.size

    val metrics =
        DailySummaryMetrics(
            totalNotifications = uniqueNotifications.size,
            unreadNotifications = unread,
            reviewRequests = reviewRequests,
            mentions = mentions,
            successfulWorkflows = successWorkflows,
            failedWorkflows = failWorkflows,
            activeIssues = activeIssues,
            notificationsStatus = resolvedNotificationsStatus,
            workflowsStatus = resolvedWorkflowsStatus,
            issuesStatus = resolvedIssuesStatus,
            monitoredCiRepositories = resolvedMonitoredCiRepositories,
        )

    val items =
        buildList {
            uniqueNotifications.forEach { n ->
                add(
                    DailySummaryItem(
                        id = "notif_${n.id}",
                        title = n.title ?: "Sem título",
                        subtitle = "${n.repositoryFullName} · ${n.reason}",
                        category = "Notificação",
                        timestamp = n.updatedAt ?: windowStart,
                    ),
                )
            }
            uniqueWorkflowRuns.forEach { run ->
                add(
                    DailySummaryItem(
                        id = "run_${run.id}",
                        title = run.workflowName ?: "Execução #${run.runNumber}",
                        subtitle = "Execução #${run.runNumber} · ${run.conclusion ?: run.status}",
                        category = "CI/CD",
                        timestamp = run.createdAt ?: windowStart,
                    ),
                )
            }
            uniqueIssues.forEach { issue ->
                add(
                    DailySummaryItem(
                        id = "issue_${issue.identity}",
                        title = issue.title,
                        subtitle = "${issue.repository} · #${issue.number}",
                        category = "Issue",
                        timestamp = issue.updatedAt ?: windowStart,
                    ),
                )
            }
        }.sortedByDescending { it.timestamp }

    val domainStatuses = listOf(resolvedNotificationsStatus, resolvedWorkflowsStatus, resolvedIssuesStatus)
    val dataSource =
        when {
            hasPartialFailure || hasPartialCiCoverage || domainStatuses.any { it == DailySummarySourceStatus.UNAVAILABLE } -> {
                DailySummaryDataSource.PARTIAL
            }

            isOfflineCache || domainStatuses.any { it == DailySummarySourceStatus.CACHED } -> {
                DailySummaryDataSource.CACHED
            }

            else -> {
                DailySummaryDataSource.ONLINE
            }
        }

    return DailySummary(
        windowStart = windowStart,
        windowEnd = windowEnd,
        zoneId = zoneId,
        metrics = metrics,
        items = items,
        dataSource = dataSource,
        cachedAtMillis = cachedAtMillis,
        notificationsStatus = resolvedNotificationsStatus,
        workflowsStatus = resolvedWorkflowsStatus,
        issuesStatus = resolvedIssuesStatus,
        monitoredCiRepositories = resolvedMonitoredCiRepositories,
    )
}

internal fun exportDailySummaryToMarkdown(summary: DailySummary): String {
    val dateFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(summary.zoneId)
    val startStr = dateFormatter.format(summary.windowStart)
    val endStr = dateFormatter.format(summary.windowEnd)
    val zoneStr = summary.zoneId.id

    val cacheNote =
        when (summary.dataSource) {
            DailySummaryDataSource.ONLINE -> {
                "Fonte: Dados ao vivo do GitHub"
            }

            DailySummaryDataSource.CACHED -> {
                val cacheDate =
                    summary.cachedAtMillis?.let {
                        dateFormatter.format(Instant.ofEpochMilli(it))
                    } ?: "Data não disponível"
                "Fonte: Cache local (atualizado em $cacheDate)"
            }

            DailySummaryDataSource.PARTIAL -> {
                "Fonte: Cobertura parcial (algumas fontes offline ou indisponíveis)"
            }
        }

    val ciScopeNote = formatDailySummaryCiScope(summary.workflowsStatus, summary.monitoredCiRepositories)
    val notificationsUnavailable = summary.notificationsStatus == DailySummarySourceStatus.UNAVAILABLE
    val workflowsUnavailable = summary.workflowsStatus == DailySummarySourceStatus.UNAVAILABLE
    val issuesUnavailable = summary.issuesStatus == DailySummarySourceStatus.UNAVAILABLE

    fun metricValue(
        unavailable: Boolean,
        value: Int,
    ): String = if (unavailable) "Indisponível" else value.toString()

    return buildString {
        appendLine("# Resumo Diário de Atividades")
        appendLine()
        appendLine("- **Período:** $startStr até $endStr")
        appendLine("- **Fuso horário:** $zoneStr")
        appendLine("- **$cacheNote**")
        if (ciScopeNote != null) {
            appendLine("- **Cobertura de CI:** $ciScopeNote")
        }
        appendLine()
        appendLine("## Métricas Consolidadas")
        appendLine()
        appendLine("| Métrica | Total |")
        appendLine("| :--- | :---: |")
        appendLine("| Notificações recebidas | ${metricValue(notificationsUnavailable, summary.metrics.totalNotifications)} |")
        appendLine("| Notificações não lidas | ${metricValue(notificationsUnavailable, summary.metrics.unreadNotifications)} |")
        appendLine("| Solicitações de revisão (PR) | ${metricValue(notificationsUnavailable, summary.metrics.reviewRequests)} |")
        appendLine("| Menções diretas / time | ${metricValue(notificationsUnavailable, summary.metrics.mentions)} |")
        appendLine("| Workflows de CI com sucesso | ${metricValue(workflowsUnavailable, summary.metrics.successfulWorkflows)} |")
        appendLine("| Workflows de CI com falha | ${metricValue(workflowsUnavailable, summary.metrics.failedWorkflows)} |")
        appendLine("| Issues ativas no período | ${metricValue(issuesUnavailable, summary.metrics.activeIssues)} |")
        appendLine()
        if (summary.items.isNotEmpty()) {
            appendLine("## Principais Eventos")
            appendLine()
            summary.items.take(20).forEach { item ->
                val time = dateFormatter.format(item.timestamp)
                appendLine("- `[$time]` **[${item.category}]** ${item.title} — *${item.subtitle}*")
            }
        }
    }
}
