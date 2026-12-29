package com.playertwo.controlegithub

import java.time.Instant
import java.util.Locale

/** Situação exclusiva de um PR aberto: a soma das situações sempre fecha com o total do painel. */
internal enum class PullDashboardStatus(
    val label: String,
    val badge: String,
) {
    READY("Prontos", "Pronto p/ merge"),
    FAILING("Falhando", "Falhando"),
    PENDING("Em andamento", "CI em andamento"),
    NO_CHECKS("Sem checks", "Sem checks"),
    BLOCKED("Verdes com pendência", "Verde com pendência"),
}

internal enum class PullDashboardMergeState {
    MERGEABLE,
    CONFLICTING,
    UNKNOWN,
}

internal data class PullDashboardChecks(
    val state: String?,
    val passed: Int = 0,
    val total: Int = 0,
)

/** Ausente em leituras salvas por versões anteriores do app. */
internal data class PullDashboardBranches(
    val base: String,
    /** Branch de que outro PR pode depender; nula quando vem de um fork ou é a padrão do repositório. */
    val stack: String?,
)

internal data class PullDashboardItem(
    val pullRequest: GitHubPullRequest,
    val isDraft: Boolean,
    val mergeState: PullDashboardMergeState,
    val gitHubState: GitHubMergeState,
    val reviewDecision: String?,
    val checks: PullDashboardChecks,
    val additions: Int,
    val deletions: Int,
    val changedFiles: Int,
    val branches: PullDashboardBranches? = null,
) {
    val status: PullDashboardStatus =
        when (checks.state) {
            null -> PullDashboardStatus.NO_CHECKS
            "SUCCESS" -> if (blockers().isEmpty()) PullDashboardStatus.READY else PullDashboardStatus.BLOCKED
            "PENDING", "EXPECTED" -> PullDashboardStatus.PENDING
            else -> PullDashboardStatus.FAILING
        }

    /** Motivos, além da CI, que impedem o merge. */
    fun blockers(): List<String> =
        buildList {
            if (isDraft) add("Rascunho")
            when (mergeState) {
                PullDashboardMergeState.MERGEABLE -> Unit
                PullDashboardMergeState.CONFLICTING -> add("Com conflito")
                PullDashboardMergeState.UNKNOWN -> add("Conflito ainda não verificado")
            }
            when (reviewDecision) {
                "CHANGES_REQUESTED" -> add("Mudanças solicitadas")
                "REVIEW_REQUIRED" -> add("Aguardando revisão")
            }
            when (gitHubState) {
                GitHubMergeState.CLEAN, GitHubMergeState.HAS_HOOKS -> Unit

                GitHubMergeState.BEHIND -> add("Branch atrasada")

                GitHubMergeState.UNSTABLE -> add("Check sem passar")

                GitHubMergeState.BLOCKED -> if (isEmpty()) add("Bloqueado pelo GitHub")

                // Rascunho e conflito já aparecem acima; o resto é situação que o GitHub não confirmou.
                else -> if (isEmpty()) add("Situação não confirmada")
            }
        }
}

private fun PullDashboardItem.queueCandidate(): QueueCandidate? =
    branches?.let {
        QueueCandidate(pullRequest.repository, pullRequest.number, pullRequest.createdAt, it.base, it.stack)
    }

internal data class PullDashboardSnapshot(
    val items: List<PullDashboardItem>,
    val totalCount: Int,
    val fetchedAt: Instant,
    /** O GitHub respondeu com dados e erros: campos ausentes podem não refletir a situação real. */
    val hasErrors: Boolean = false,
) {
    val isPartial: Boolean get() = hasErrors || items.size < totalCount

    /** Sem a base de todos os PRs, a ordem mostrada pode mudar. */
    val hasAllBranches: Boolean get() = items.all { it.branches != null }

    fun mergeQueues(repository: String? = null): List<MergeQueue> =
        buildMergeQueues(
            items
                .filter { repository == null || it.pullRequest.repository == repository }
                .mapNotNull(PullDashboardItem::queueCandidate),
        )
}

internal data class PullDashboardRepository(
    val fullName: String,
    val counts: Map<PullDashboardStatus, Int>,
) {
    val total: Int = counts.values.sum()

    fun count(status: PullDashboardStatus): Int = counts[status] ?: 0
}

internal data class PullDashboardOverview(
    val total: Int,
    val drafts: Int,
    val counts: Map<PullDashboardStatus, Int>,
    val repositories: List<PullDashboardRepository>,
) {
    /** Repositório com mais PRs falhando, quando há mais de um. */
    val ciBottleneck: PullDashboardRepository? =
        repositories
            .filter { it.count(PullDashboardStatus.FAILING) > 1 }
            .maxByOrNull { it.count(PullDashboardStatus.FAILING) }

    /** Repositórios em que nenhum PR aberto rodou CI: ausência de falha ali não significa validado. */
    val unvalidated: List<PullDashboardRepository> =
        repositories.filter { it.total > 1 && it.count(PullDashboardStatus.NO_CHECKS) == it.total }

    fun count(status: PullDashboardStatus): Int = counts[status] ?: 0
}

internal fun buildPullDashboardOverview(items: List<PullDashboardItem>): PullDashboardOverview =
    PullDashboardOverview(
        total = items.size,
        drafts = items.count(PullDashboardItem::isDraft),
        counts = items.groupingBy(PullDashboardItem::status).eachCount(),
        repositories =
            items
                .groupBy { it.pullRequest.repository }
                .map { (name, pulls) ->
                    PullDashboardRepository(name, pulls.groupingBy(PullDashboardItem::status).eachCount())
                }.sortedWith(
                    compareByDescending(PullDashboardRepository::total)
                        .thenBy { it.fullName.lowercase(Locale.ROOT) },
                ),
    )

/** Filtro da lista. Rascunho é um recorte à parte: um rascunho também tem uma situação de CI. */
internal enum class PullDashboardCategory(
    val label: String,
    val status: PullDashboardStatus? = null,
) {
    ALL("Todos"),
    READY("Prontos", PullDashboardStatus.READY),
    FAILING("Falhando", PullDashboardStatus.FAILING),
    PENDING("Em andamento", PullDashboardStatus.PENDING),
    NO_CHECKS("Sem checks", PullDashboardStatus.NO_CHECKS),
    BLOCKED("Verdes com pendência", PullDashboardStatus.BLOCKED),
    DRAFTS("Rascunhos"),
    ;

    fun matches(item: PullDashboardItem): Boolean =
        when (this) {
            ALL -> true
            DRAFTS -> item.isDraft
            else -> item.status == status
        }

    fun count(overview: PullDashboardOverview): Int =
        when (this) {
            ALL -> overview.total
            DRAFTS -> overview.drafts
            else -> status?.let(overview::count) ?: 0
        }
}

internal enum class PullDashboardSort(
    val label: String,
) {
    UPDATED("Atualizados primeiro"),
    NEWEST("Mais novos primeiro"),
    OLDEST("Mais antigos primeiro"),
}

internal data class PullDashboardFilter(
    val category: PullDashboardCategory = PullDashboardCategory.ALL,
    val repository: String? = null,
    val query: String = "",
    val sort: PullDashboardSort = PullDashboardSort.UPDATED,
) {
    val isActive: Boolean get() = category != PullDashboardCategory.ALL || repository != null || query.isNotBlank()
}

private fun PullDashboardItem.matchesQuery(query: String): Boolean {
    val term = query.trim()
    if (term.isEmpty()) return true
    val number = term.removePrefix("#").toIntOrNull()
    return (number != null && pullRequest.number == number) ||
        pullRequest.title.contains(term, ignoreCase = true) ||
        pullRequest.repository.contains(term, ignoreCase = true)
}

/** Contagens por situação dentro da busca e do repositório escolhidos, para os chips baterem com a lista. */
internal fun pullDashboardCategoryCounts(
    items: List<PullDashboardItem>,
    filter: PullDashboardFilter,
): PullDashboardOverview {
    val anyCategory = filter.copy(category = PullDashboardCategory.ALL)
    return buildPullDashboardOverview(filterPullDashboard(items, anyCategory))
}

internal fun filterPullDashboard(
    items: List<PullDashboardItem>,
    filter: PullDashboardFilter,
): List<PullDashboardItem> {
    val matching =
        items.filter { item ->
            filter.category.matches(item) &&
                (filter.repository == null || item.pullRequest.repository == filter.repository) &&
                item.matchesQuery(filter.query)
        }
    return when (filter.sort) {
        PullDashboardSort.UPDATED -> matching.sortedByDescending { it.pullRequest.updatedAt ?: Instant.MIN }
        PullDashboardSort.NEWEST -> matching.sortedByDescending { it.pullRequest.createdAt ?: Instant.MIN }
        PullDashboardSort.OLDEST -> matching.sortedBy { it.pullRequest.createdAt ?: Instant.MAX }
    }
}
