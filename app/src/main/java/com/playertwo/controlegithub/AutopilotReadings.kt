package com.playertwo.controlegithub

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Erros que se repetiriam em todos os PRs seguintes: a leitura da fila para no primeiro. */
private val stoppingErrors =
    setOf(
        GitHubHttpError.UNAUTHORIZED,
        GitHubHttpError.RATE_LIMITED,
        GitHubHttpError.NETWORK,
        GitHubHttpError.TIMEOUT,
        GitHubHttpError.SERVER,
    )

/** Cada PR custa pelo menos três consultas; os demais seguem como "ainda não verificadas". */
private const val MAX_EXPLAINED = 30

internal const val BRANCH_UPDATE_MESSAGE = "Atualização pedida ao GitHub. Atualize a tela para ver o commit novo."

/** Leitura das regras dos PRs da fila, um de cada vez e só com a aba aberta. Não escreve no GitHub. */
@Stable
internal class AutopilotReadings(
    private val loader: MergeReadinessLoader,
    private val session: GitHubSession,
    /** Branches que o GitHub aceitou atualizar: até o commit mudar, a leitura ainda é a do antigo. */
    private val branchUpdates: Map<String, BranchUpdate> = emptyMap(),
    private val onUnauthorized: () -> Unit,
) {
    private val phases = mutableStateMapOf<String, MergeReadingPhase>()
    private var source by mutableStateOf<Pair<PullDashboardSnapshot, Boolean>?>(null)

    var failure by mutableStateOf<MergeReadingPhase.Failed?>(null)
        private set

    val readings: Map<String, QueueReading>
        get() = phases.keys.mapNotNull { id -> readingOf(id)?.let { id to it } }.toMap()

    fun snapshotOf(id: String): MergeReadinessSnapshot? = (phases[id] as? MergeReadingPhase.Loaded)?.snapshot

    private fun readingOf(id: String): QueueReading? {
        val snapshot = snapshotOf(id)
        val update = branchUpdates[id]
        val isWaiting =
            snapshot != null &&
                update != null &&
                snapshot.headSha == update.oldHeadSha &&
                snapshot.fetchedAt < update.waitUntil
        return if (isWaiting) {
            QueueReading(QueueReadingState.STOPPED, CI_RUNNING_LABEL, BRANCH_UPDATE_MESSAGE)
        } else {
            phases[id]?.queueReading()
        }
    }

    /** As leituras guardadas são deste painel; as de um painel anterior não valem para o novo. */
    fun isFor(
        snapshot: PullDashboardSnapshot,
        isOffline: Boolean,
    ): Boolean = source?.let { (read, offline) -> read === snapshot && offline == isOffline } == true

    /** Uma leitura nova do painel ([snapshot]) descarta as anteriores; a mesma leitura aproveita o que já veio. */
    suspend fun read(
        snapshot: PullDashboardSnapshot,
        queues: List<MergeQueue>,
        isOffline: Boolean,
    ) {
        if (!isFor(snapshot, isOffline)) {
            phases.clear()
            source = snapshot to isOffline
        }
        failure = null
        val pulls = snapshot.items.associateBy { it.pullRequest.identity }
        val afterNext = mutableListOf<PullDashboardItem>()
        for (queue in queues) {
            val items = queue.slots.filter { it.waitsFor == null }.mapNotNull { pulls[it.candidate.id] }
            val upToNext = items.takeWhile { failure == null && readAndPass(it.pullRequest, isOffline) }
            afterNext += items.drop(upToNext.size + 1)
        }
        // Depois do próximo de cada fila, só falta explicar os que o painel já mostra parados.
        afterNext
            .filter { it.status != PullDashboardStatus.READY || isOffline }
            .take(MAX_EXPLAINED)
            .forEach { if (failure == null) readAndPass(it.pullRequest, isOffline) }
    }

    /** Verdadeiro quando o PR está parado e a vez passa para o seguinte. */
    private suspend fun readAndPass(
        pullRequest: GitHubPullRequest,
        isOffline: Boolean,
    ): Boolean {
        val id = pullRequest.identity
        if (phases[id] !is MergeReadingPhase.Loaded) {
            val state = MergeReadingState()
            state.refresh(loader, session, pullRequest, isOffline, onUnauthorized)
            phases[id] = state.phase
            failure = (state.phase as? MergeReadingPhase.Failed)?.takeIf { it.error in stoppingErrors }
        }
        return readingOf(id)?.state == QueueReadingState.STOPPED
    }
}
