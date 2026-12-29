package com.playertwo.controlegithub

/** Em que pé está a leitura das regras de um PR na tela. */
internal sealed interface MergeReadingPhase {
    data object Loading : MergeReadingPhase

    data class Loaded(
        val snapshot: MergeReadinessSnapshot,
    ) : MergeReadingPhase

    /** Sem conexão: no máximo a última leitura salva. */
    data class Offline(
        val cached: MergeReadinessSnapshot?,
    ) : MergeReadingPhase

    data class Failed(
        val error: GitHubHttpError,
        val retryAtEpochMillis: Long?,
        val cached: MergeReadinessSnapshot?,
    ) : MergeReadingPhase
}

/** Conclusão exibida igual no detalhe e na folha. [conclusion] é nula enquanto não há leitura. */
internal data class MergeSummary(
    val conclusion: MergeConclusion?,
    val message: String,
)

internal data class MergeRisk(
    val title: String,
    val message: String,
    val isBehind: Boolean = false,
)

/** O que o botão "Mesclar" do detalhe pode fazer agora. */
internal data class MergeDecision(
    val summary: MergeSummary,
    val canMerge: Boolean,
    val isBlocked: Boolean = false,
    val risks: List<MergeRisk> = emptyList(),
    /** Identifica o commit e os riscos mostrados: se mudar, a confirmação anterior não vale mais. */
    val key: String? = null,
) {
    val isReady: Boolean get() = canMerge && risks.isEmpty()
    val isLoading: Boolean get() = summary.conclusion == null && !isBlocked
}

private const val UNREAD_MESSAGE = "A leitura de checks, base e regras falhou."
private const val NEW_COMMIT_MESSAGE = "Chegou um commit novo. Atualize a tela e reveja antes de mesclar."

private fun MergeVerdict.summary() =
    MergeSummary(
        conclusion = conclusion,
        message = main?.message ?: "Todas as regras passaram.",
    )

internal fun summarizeMerge(phase: MergeReadingPhase): MergeSummary =
    when (phase) {
        MergeReadingPhase.Loading -> {
            MergeSummary(null, "Verificando as regras do merge…")
        }

        is MergeReadingPhase.Loaded -> {
            phase.snapshot.verdict.summary()
        }

        is MergeReadingPhase.Failed -> {
            MergeSummary(MergeConclusion.UNCONFIRMED, "A leitura das regras falhou.")
        }

        is MergeReadingPhase.Offline -> {
            phase.cached?.verdict?.summary()
                ?: MergeSummary(MergeConclusion.UNCONFIRMED, "Sem conexão e sem leitura salva.")
        }
    }

/** Bloqueio já conhecido pelo próprio detalhe, usado quando a leitura das regras falhou. */
private fun detailBlocker(detail: GitHubPullRequestDetail): String? =
    when {
        detail.draft -> "É um rascunho. Marque como pronto para revisão."
        detail.mergeable == false || detail.mergeableState == "dirty" -> "Há conflito com a branch de destino."
        detail.mergeableState == "blocked" -> "O GitHub bloqueia o merge por regras da branch ou revisões pendentes."
        else -> null
    }

private fun MergeVerdict.risks(): List<MergeRisk> {
    val specific = problems.filter { it.rule != MergeRule.COMPLETE_READING }
    // "Leitura incompleta" só entra quando nenhuma outra linha já diz o que faltou.
    val shown = if (specific.any { it.outcome == MergeRuleOutcome.UNKNOWN }) specific else problems
    return shown.map { MergeRisk(it.reason?.title ?: it.rule.label, it.message, it.reason == MergeReason.BEHIND) }
}

private fun decideLoadedMerge(
    detail: GitHubPullRequestDetail,
    snapshot: MergeReadinessSnapshot,
): MergeDecision {
    val verdict = snapshot.verdict
    return when {
        snapshot.headSha != detail.headSha -> {
            newCommitDecision()
        }

        verdict.blockedByGitHub -> {
            MergeDecision(verdict.summary(), canMerge = false, isBlocked = true)
        }

        else -> {
            MergeDecision(
                summary = verdict.summary(),
                canMerge = true,
                risks = verdict.risks(),
                key = (listOf(snapshot.headSha) + verdict.problems.map(MergeRuleResult::message)).joinToString("|"),
            )
        }
    }
}

private fun newCommitDecision(): MergeDecision {
    val summary = MergeSummary(MergeConclusion.UNCONFIRMED, NEW_COMMIT_MESSAGE)
    return MergeDecision(summary, canMerge = false, isBlocked = true)
}

internal fun decideMerge(
    detail: GitHubPullRequestDetail,
    phase: MergeReadingPhase,
    headChanged: Boolean = false,
): MergeDecision {
    val summary = summarizeMerge(phase)
    return when {
        headChanged -> {
            newCommitDecision()
        }

        phase is MergeReadingPhase.Loaded -> {
            decideLoadedMerge(detail, phase.snapshot)
        }

        phase is MergeReadingPhase.Failed -> {
            val blocker = detailBlocker(detail)
            MergeDecision(
                summary = if (blocker == null) summary else summary.copy(message = blocker),
                canMerge = blocker == null,
                isBlocked = blocker != null,
                risks = listOf(MergeRisk(MergeConclusion.UNCONFIRMED.label, UNREAD_MESSAGE)),
                key = "${detail.headSha}|unread",
            )
        }

        else -> {
            MergeDecision(summary, canMerge = false)
        }
    }
}
