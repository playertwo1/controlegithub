package com.playertwo.controlegithub

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

internal sealed interface QueueMergeStep {
    data object Approving : QueueMergeStep

    data object Working : QueueMergeStep

    data class Finished(
        val outcome: QueueMergeOutcome,
    ) : QueueMergeStep
}

/** Pedido de atualização aceito pelo GitHub, que troca o commit da branch um pouco depois. */
internal data class BranchUpdate(
    val oldHeadSha: String,
    val waitUntil: Instant,
)

/** Depois disso, se o commit não mudou, a atualização não aconteceu e o PR volta a mostrar a situação real. */
private val updateWait: Duration = Duration.ofMinutes(2)

/**
 * Uma escrita por vez na conta. Vive fora da tela ([QueueMergeStates]): girar o aparelho ou sair do painel não
 * esquece um merge já enviado, que o GitHub continuaria processando.
 */
@Suppress("TooManyFunctions")
@Stable
internal class QueueMergeState(
    private val scope: CoroutineScope,
) {
    private var merger: QueueMerger? = null
    private var onUnauthorized: () -> Unit = {}

    var approval by mutableStateOf<QueueApproval?>(null)
        private set
    var step by mutableStateOf<QueueMergeStep>(QueueMergeStep.Approving)
        private set

    /** PR cuja atualização de branch espera confirmação ou resposta. */
    var updating by mutableStateOf<Pair<GitHubPullRequest, MergeReadinessSnapshot>?>(null)
        private set
    var updateRunning by mutableStateOf(false)
        private set
    var updateError by mutableStateOf<String?>(null)
        private set

    /** Muda depois de cada escrita: o que estava na fila ficou velho e precisa ser relido. */
    var changes by mutableIntStateOf(0)
        private set

    private val updated = mutableStateMapOf<String, BranchUpdate>()
    val branchUpdates: Map<String, BranchUpdate> get() = updated

    val isBusy get() = step == QueueMergeStep.Working || updateRunning

    fun attach(
        merger: QueueMerger,
        onUnauthorized: () -> Unit,
    ) {
        this.merger = merger
        this.onUnauthorized = onUnauthorized
    }

    /** A tela saiu. O pedido em andamento e o resultado dele ficam; uma aprovação não confirmada, não. */
    fun detach(merger: QueueMerger) {
        if (this.merger !== merger) return
        this.merger = null
        onUnauthorized = {}
        if (step == QueueMergeStep.Approving) approval = null
        closeUpdate()
    }

    fun open(
        pullRequest: GitHubPullRequest,
        snapshot: MergeReadinessSnapshot,
    ) {
        if (isBusy) return
        val method = snapshot.methods.firstOrNull() ?: PullRequestMergeMethod.MERGE
        approval = QueueApproval(pullRequest, snapshot, method)
        step = QueueMergeStep.Approving
    }

    fun choose(method: PullRequestMergeMethod) {
        if (step == QueueMergeStep.Approving) approval = approval?.copy(method = method)
    }

    fun integrate() {
        val approved = approval ?: return
        if (step == QueueMergeStep.Approving) run { it.integrate(approved) { merger != null } }
    }

    fun check() {
        val pullRequest = approval?.pullRequest ?: return
        if (step == QueueMergeStep.Finished(QueueMergeOutcome.Unconfirmed)) run { it.confirm(pullRequest) }
    }

    fun close() {
        if (step == QueueMergeStep.Working) return
        approval = null
        step = QueueMergeStep.Approving
    }

    private fun run(action: suspend (QueueMerger) -> QueueMergeOutcome) {
        val current = merger ?: return
        step = QueueMergeStep.Working
        scope.launch {
            val outcome = action(current)
            step = QueueMergeStep.Finished(outcome)
            changes++
            reportUnauthorized(current, (outcome as? QueueMergeOutcome.Stopped)?.error)
        }
    }

    /** A sessão pode ter sido renovada enquanto o pedido antigo corria: um 401 dele não encerra a nova. */
    private fun reportUnauthorized(
        used: QueueMerger,
        error: GitHubHttpError?,
    ) {
        if (error == GitHubHttpError.UNAUTHORIZED && used === merger) onUnauthorized()
    }

    fun askUpdate(
        pullRequest: GitHubPullRequest,
        snapshot: MergeReadinessSnapshot,
    ) {
        if (isBusy) return
        updateError = null
        updating = pullRequest to snapshot
    }

    fun updateBranch() {
        val current = merger ?: return
        val (pullRequest, snapshot) = updating?.takeUnless { isBusy } ?: return
        updateRunning = true
        scope.launch {
            val stopped = current.updateBranch(pullRequest, snapshot.headSha)
            updateRunning = false
            updateError = stopped?.message
            if (stopped == null) {
                updating = null
                updated[pullRequest.identity] = BranchUpdate(snapshot.headSha, Instant.now() + updateWait)
            }
            changes++
            reportUnauthorized(current, stopped?.error)
        }
    }

    fun closeUpdate() {
        if (updateRunning) return
        updating = null
        updateError = null
    }
}

/** Guarda a operação de cada conta enquanto o processo viver. Usado só pela thread principal. */
internal object QueueMergeStates {
    private class Entry(
        val client: GitHubHttpClient,
        val login: String,
        val state: QueueMergeState,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val entries = mutableListOf<Entry>()

    fun of(
        client: GitHubHttpClient,
        login: String,
    ): QueueMergeState {
        entries.firstOrNull { it.client === client && it.login == login }?.let { return it.state }
        entries.removeAll { !it.state.isBusy }
        return QueueMergeState(scope).also { entries += Entry(client, login, it) }
    }
}
