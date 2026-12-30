package com.playertwo.controlegithub

import java.time.Instant
import java.util.Locale

/*
 * Ordem da fila de integração. Sem rede, sem Android e sem Compose, como `MergeReadiness.kt`: o worker do PC
 * (C35) usa o mesmo código.
 */

internal data class QueueCandidate(
    val repository: String,
    val number: Int,
    val createdAt: Instant?,
    val baseBranch: String,
    /** Branch de que outro PR pode depender; nula quando vem de um fork ou é a padrão do repositório. */
    val stackBranch: String?,
) {
    /** Igual a `GitHubPullRequest.identity`. */
    val id: String get() = "${repository.lowercase(Locale.ROOT)}/$number"
}

internal data class QueueSlot(
    val candidate: QueueCandidate,
    /** PR aberto de que este depende, quando empilhado. */
    val waitsFor: Int? = null,
    /** Depende de PRs que dependem uns dos outros: não há ordem possível. */
    val inCycle: Boolean = false,
)

/** Uma fila por repositório e base final. */
internal data class MergeQueue(
    val repository: String,
    val baseBranch: String,
    val slots: List<QueueSlot>,
)

private val queueOrder =
    compareBy<QueueCandidate, Instant?>(nullsLast()) { it.createdAt }.thenBy(QueueCandidate::number)

internal fun buildMergeQueues(candidates: List<QueueCandidate>): List<MergeQueue> =
    candidates
        .distinctBy(QueueCandidate::id)
        .groupBy(QueueCandidate::repository)
        .toSortedMap(String.CASE_INSENSITIVE_ORDER.thenBy { it })
        .flatMap { (repository, pulls) -> repositoryQueues(repository, pulls.sortedWith(queueOrder)) }

private fun repositoryQueues(
    repository: String,
    pulls: List<QueueCandidate>,
): List<MergeQueue> {
    val byHead = pulls.filter { it.stackBranch != null }.groupBy(QueueCandidate::stackBranch)
    // Dois PRs podem sair da mesma branch para bases diferentes: vale o mais antigo.
    val parents = pulls.associateWith { pull -> byHead[pull.baseBranch]?.firstOrNull() }
    val children = pulls.filter { parents[it] != null }.groupBy { parents.getValue(it) }
    val slots = mutableListOf<Pair<String, QueueSlot>>()

    fun place(
        root: QueueCandidate,
        pull: QueueCandidate,
    ) {
        slots += root.baseBranch to QueueSlot(pull, waitsFor = parents[pull]?.number)
        children[pull].orEmpty().forEach { place(root, it) }
    }
    pulls.filter { parents[it] == null }.forEach { place(it, it) }

    // Quem não foi alcançado a partir de uma base final está num ciclo ou depende de um.
    val placed = slots.map { it.second.candidate }.toSet()
    pulls.filterNot(placed::contains).forEach {
        slots += it.baseBranch to QueueSlot(it, waitsFor = parents[it]?.number, inCycle = true)
    }
    return slots
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
        .map { (base, queue) -> MergeQueue(repository, base, queue) }
}

internal const val CI_RUNNING_LABEL = "CI rodando"

internal enum class QueueReadingState { READY, STOPPED, UNKNOWN }

/** O que a leitura das regras (C33.2) disse sobre um PR da fila. */
internal data class QueueReading(
    val state: QueueReadingState,
    val label: String,
    val message: String,
    /** O que falta inclui trazer a base para a branch, e nada impede isso. */
    val canUpdateBranch: Boolean = false,
)

private val updateBlockers =
    setOf(MergeReason.CLOSED, MergeReason.CONFLICT, MergeReason.CONFLICT_UNKNOWN, MergeReason.INCOMPLETE)

private fun MergeVerdict.canUpdateBranch(): Boolean {
    val reasons = problems.mapNotNull(MergeRuleResult::reason)
    return MergeReason.BEHIND in reasons && reasons.none(updateBlockers::contains)
}

private val runningReasons = setOf(MergeReason.CHECK_PENDING, MergeReason.REQUIRED_CHECK_PENDING)

private fun MergeVerdict.isRunningChecks(): Boolean = main?.reason in runningReasons

internal fun MergeReadingPhase.queueReading(): QueueReading? {
    val summary = summarizeMerge(this)
    val verdict =
        when (this) {
            is MergeReadingPhase.Loaded -> snapshot.verdict
            is MergeReadingPhase.Offline -> cached?.verdict
            else -> null
        }
    val hasKnownProblem =
        verdict != null &&
            (verdict.blockedByGitHub || verdict.problems.any { it.outcome != MergeRuleOutcome.UNKNOWN })
    val state =
        when {
            verdict?.isReady == true -> QueueReadingState.READY
            hasKnownProblem -> QueueReadingState.STOPPED
            else -> QueueReadingState.UNKNOWN
        }
    val automation = (this as? MergeReadingPhase.Loaded)?.snapshot?.automation
    return when {
        summary.conclusion == null -> {
            null
        }

        automation != null -> {
            QueueReading(QueueReadingState.STOPPED, "Com o GitHub", automation.message)
        }

        else -> {
            val label = if (verdict?.isRunningChecks() == true) CI_RUNNING_LABEL else summary.conclusion.label
            QueueReading(state, label, summary.message, verdict?.canUpdateBranch() == true)
        }
    }
}

internal enum class QueuePosition { NEXT, QUEUED, WAITING, STOPPED, READING }

internal data class QueueEntry(
    val slot: QueueSlot,
    val position: QueuePosition,
    val label: String,
    val message: String,
    val canUpdateBranch: Boolean = false,
)

/**
 * Situação de cada PR da fila. [readings] traz o que já foi lido; ausente quer dizer que ainda não foi.
 * Com [trusted] falso (leitura parcial, salva ou sem conexão), ninguém é "Próximo".
 */
internal fun resolveMergeQueue(
    queue: MergeQueue,
    readings: Map<String, QueueReading>,
    trusted: Boolean,
): List<QueueEntry> {
    // Um anterior sem resposta pode ser o próximo: ninguém ocupa o lugar dele.
    var placeTaken = !trusted
    return queue.slots.map { slot ->
        val reading = readings[slot.candidate.id]
        val canBeNext = !placeTaken
        if (slot.waitsFor == null && reading?.state != QueueReadingState.STOPPED) placeTaken = true
        resolveSlot(slot, reading, canBeNext, trusted)
    }
}

private fun resolveSlot(
    slot: QueueSlot,
    reading: QueueReading?,
    canBeNext: Boolean,
    trusted: Boolean,
): QueueEntry =
    when {
        slot.inCycle -> {
            val message = "Depende do #${slot.waitsFor}, e as dependências formam um ciclo."
            QueueEntry(slot, QueuePosition.STOPPED, "Parado", message)
        }

        slot.waitsFor != null -> {
            QueueEntry(slot, QueuePosition.WAITING, "Aguardando", "Espera o #${slot.waitsFor}.")
        }

        reading == null && canBeNext -> {
            QueueEntry(slot, QueuePosition.READING, "Verificando", "Verificando as regras do merge…")
        }

        reading == null -> {
            QueueEntry(slot, QueuePosition.QUEUED, "Na fila", "Regras ainda não verificadas.")
        }

        reading.state != QueueReadingState.READY -> {
            val canUpdate = trusted && reading.canUpdateBranch
            QueueEntry(slot, QueuePosition.STOPPED, reading.label, reading.message, canUpdate)
        }

        canBeNext -> {
            QueueEntry(slot, QueuePosition.NEXT, "Próximo", reading.message)
        }

        else -> {
            val message = if (trusted) reading.message else "Estava pronto na leitura mostrada."
            QueueEntry(slot, QueuePosition.QUEUED, "Na fila", message)
        }
    }
