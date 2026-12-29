@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

/*
 * Decisão "este PR pode ser integrado?". Sem rede, sem Android e sem Compose: o worker do PC (C35) usa
 * exatamente este código. Dado ausente ou desconhecido nunca vira "Pronto".
 */

internal enum class MergeCheckState { PASSED, SKIPPED, PENDING, FAILED }

internal data class MergeCheck(
    val name: String,
    val state: MergeCheckState,
    val appId: Long? = null,
)

/** Check exigido pela base. [appId] nulo aceita qualquer emissor. */
internal data class RequiredMergeCheck(
    val name: String,
    val appId: Long? = null,
)

internal enum class MergeConflictState { NONE, CONFLICTING, UNKNOWN }

internal enum class MergeReviewState { NOT_REQUIRED, APPROVED, REQUIRED, CHANGES_REQUESTED }

/** Resposta do próprio GitHub sobre o merge (`mergeStateStatus`). */
internal enum class GitHubMergeState { CLEAN, HAS_HOOKS, UNSTABLE, BEHIND, BLOCKED, DIRTY, DRAFT, UNKNOWN }

/** O que foi lido de um PR em um commit. Campo nulo significa que a leitura falhou ou veio incompleta. */
internal data class MergeReading(
    val isOpen: Boolean,
    val isDraft: Boolean,
    val conflict: MergeConflictState,
    val gitHubState: GitHubMergeState,
    val review: MergeReviewState?,
    val checks: List<MergeCheck>?,
    val requiredChecks: List<RequiredMergeCheck>?,
    val behindBy: Int?,
)

internal enum class MergeRule(
    val label: String,
) {
    OPEN("PR aberto"),
    COMPLETE_READING("Leitura completa"),
    NOT_DRAFT("Não é rascunho"),
    REVIEW("Revisão"),
    NO_CONFLICT("Sem conflito"),
    UP_TO_DATE("Base atualizada"),
    REQUIRED_CHECKS("Checks obrigatórios"),
    OTHER_CHECKS("Demais checks"),
}

internal enum class MergeRuleOutcome { PASSED, FAILED, WAITING, UNKNOWN }

/** Códigos estáveis: servem de contrato com o worker e não mudam com o texto da tela. */
internal enum class MergeReason(
    val code: String,
    val title: String,
) {
    CLOSED("closed", "Pull request fechado"),
    INCOMPLETE("incomplete", "Leitura incompleta"),
    CONFLICT_UNKNOWN("conflict_unknown", "Conflito não verificado"),
    RULES_UNREADABLE("rules_unreadable", "Regras não lidas"),
    UNEXPLAINED_BLOCK("unexplained_block", "Bloqueado pelo GitHub"),
    DRAFT("draft", "Rascunho"),
    REVIEW_REQUIRED("review_required", "Falta revisão"),
    CHANGES_REQUESTED("changes_requested", "Mudanças solicitadas"),
    CONFLICT("conflict", "Conflito"),
    BEHIND("behind", "Branch atrasada"),
    REQUIRED_CHECK_FAILED("required_check_failed", "Check obrigatório com falha"),
    REQUIRED_CHECK_MISSING("required_check_missing", "Check obrigatório ausente"),
    REQUIRED_CHECK_PENDING("required_check_pending", "Check obrigatório em andamento"),
    NO_CHECKS("no_checks", "Sem checks"),
    CHECK_FAILED("check_failed", "Check com falha"),
    CHECK_PENDING("check_pending", "Check em andamento"),
}

internal data class MergeRuleResult(
    val rule: MergeRule,
    val outcome: MergeRuleOutcome,
    val message: String,
    val reason: MergeReason? = null,
)

internal enum class MergeConclusion(
    val label: String,
) {
    READY("Pronto"),
    NO_CHECKS("Sem checks"),
    WAITING("Aguardando"),
    STOPPED("Parado"),
    UNCONFIRMED("Não foi possível confirmar"),
}

internal data class MergeVerdict(
    val rules: List<MergeRuleResult>,
    val conclusion: MergeConclusion,
    /** O GitHub não aceita este merge agora. Fora disso, uma pessoa pode seguir depois do aviso. */
    val blockedByGitHub: Boolean,
) {
    val problems: List<MergeRuleResult> = rules.filter { it.outcome != MergeRuleOutcome.PASSED }
    val main: MergeRuleResult? = problems.firstOrNull()
    val isReady: Boolean get() = conclusion == MergeConclusion.READY
}

private fun passed(
    rule: MergeRule,
    message: String,
) = MergeRuleResult(rule, MergeRuleOutcome.PASSED, message)

private fun failed(
    rule: MergeRule,
    reason: MergeReason,
    message: String,
) = MergeRuleResult(rule, MergeRuleOutcome.FAILED, message, reason)

private fun waiting(
    rule: MergeRule,
    reason: MergeReason,
    message: String,
) = MergeRuleResult(rule, MergeRuleOutcome.WAITING, message, reason)

private fun unknown(
    rule: MergeRule,
    reason: MergeReason,
    message: String,
) = MergeRuleResult(rule, MergeRuleOutcome.UNKNOWN, message, reason)

internal fun evaluateMergeReadiness(reading: MergeReading): MergeVerdict {
    val details =
        listOf(
            draftRule(reading),
            reviewRule(reading),
            conflictRule(reading),
            upToDateRule(reading),
            requiredChecksRule(reading),
            otherChecksRule(reading),
        )
    val rules = listOf(openRule(reading), completeReadingRule(reading, details)) + details
    return MergeVerdict(rules, concludeMerge(rules), isBlockedByGitHub(reading))
}

private fun concludeMerge(rules: List<MergeRuleResult>): MergeConclusion {
    val problems = rules.filter { it.outcome != MergeRuleOutcome.PASSED }
    val main = problems.firstOrNull() ?: return MergeConclusion.READY
    return when {
        main.reason == MergeReason.NO_CHECKS -> MergeConclusion.NO_CHECKS
        main.outcome == MergeRuleOutcome.UNKNOWN -> MergeConclusion.UNCONFIRMED
        main.outcome == MergeRuleOutcome.WAITING -> MergeConclusion.WAITING
        else -> MergeConclusion.STOPPED
    }
}

private fun isBlockedByGitHub(reading: MergeReading): Boolean =
    !reading.isOpen ||
        reading.isDraft ||
        reading.conflict == MergeConflictState.CONFLICTING ||
        reading.gitHubState in setOf(GitHubMergeState.BLOCKED, GitHubMergeState.DIRTY, GitHubMergeState.DRAFT)

private fun openRule(reading: MergeReading) =
    if (reading.isOpen) {
        passed(MergeRule.OPEN, "O pull request está aberto.")
    } else {
        failed(MergeRule.OPEN, MergeReason.CLOSED, "O pull request já foi fechado ou integrado.")
    }

/** Regras que explicam um `BLOCKED` do GitHub. As outras podem falhar sem serem o motivo do bloqueio. */
private val blockingRules =
    setOf(MergeRule.NOT_DRAFT, MergeRule.REVIEW, MergeRule.NO_CONFLICT, MergeRule.REQUIRED_CHECKS)

private fun completeReadingRule(
    reading: MergeReading,
    details: List<MergeRuleResult>,
): MergeRuleResult {
    val rule = MergeRule.COMPLETE_READING
    val blockIsExplained = details.any { it.rule in blockingRules && it.outcome != MergeRuleOutcome.PASSED }
    return when {
        reading.checks == null || reading.review == null -> {
            unknown(rule, MergeReason.INCOMPLETE, "Parte dos dados não chegou. Atualize para ler de novo.")
        }

        reading.requiredChecks == null -> {
            unknown(rule, MergeReason.RULES_UNREADABLE, "Não foi possível ler as regras da branch de destino.")
        }

        reading.behindBy == null -> {
            unknown(rule, MergeReason.INCOMPLETE, "Não foi possível comparar com a branch de destino.")
        }

        reading.conflict == MergeConflictState.UNKNOWN || reading.gitHubState == GitHubMergeState.UNKNOWN -> {
            unknown(rule, MergeReason.CONFLICT_UNKNOWN, "O GitHub ainda está calculando se dá para integrar.")
        }

        reading.gitHubState == GitHubMergeState.BLOCKED && !blockIsExplained -> {
            unknown(rule, MergeReason.UNEXPLAINED_BLOCK, "O GitHub bloqueia o merge por outra regra da branch.")
        }

        else -> {
            passed(rule, "Todos os dados foram lidos.")
        }
    }
}

private fun draftRule(reading: MergeReading) =
    if (reading.isDraft || reading.gitHubState == GitHubMergeState.DRAFT) {
        failed(MergeRule.NOT_DRAFT, MergeReason.DRAFT, "É um rascunho. Marque como pronto para revisão.")
    } else {
        passed(MergeRule.NOT_DRAFT, "Pronto para revisão.")
    }

private fun reviewRule(reading: MergeReading): MergeRuleResult {
    val rule = MergeRule.REVIEW
    return when (reading.review) {
        MergeReviewState.NOT_REQUIRED -> passed(rule, "Nenhuma revisão obrigatória.")
        MergeReviewState.APPROVED -> passed(rule, "Revisão aprovada.")
        MergeReviewState.REQUIRED -> waiting(rule, MergeReason.REVIEW_REQUIRED, "Falta uma revisão obrigatória.")
        MergeReviewState.CHANGES_REQUESTED -> failed(rule, MergeReason.CHANGES_REQUESTED, "Revisão pediu mudanças.")
        null -> unknown(rule, MergeReason.INCOMPLETE, "Não foi possível ler as revisões.")
    }
}

private fun conflictRule(reading: MergeReading): MergeRuleResult {
    val rule = MergeRule.NO_CONFLICT
    return when {
        reading.conflict == MergeConflictState.CONFLICTING || reading.gitHubState == GitHubMergeState.DIRTY -> {
            failed(rule, MergeReason.CONFLICT, "Há conflito com a branch de destino.")
        }

        reading.conflict == MergeConflictState.UNKNOWN -> {
            unknown(rule, MergeReason.CONFLICT_UNKNOWN, "Conflitos ainda não verificados.")
        }

        else -> {
            passed(rule, "Nenhum conflito.")
        }
    }
}

private fun upToDateRule(reading: MergeReading): MergeRuleResult {
    val rule = MergeRule.UP_TO_DATE
    val behindBy = reading.behindBy
    return when {
        behindBy != null && behindBy > 0 -> {
            val commits = if (behindBy == 1) "Falta 1 commit" else "Faltam $behindBy commits"
            failed(rule, MergeReason.BEHIND, "$commits da branch de destino.")
        }

        reading.gitHubState == GitHubMergeState.BEHIND -> {
            failed(rule, MergeReason.BEHIND, "A branch está atrasada em relação ao destino.")
        }

        behindBy == null -> {
            unknown(rule, MergeReason.INCOMPLETE, "Não foi possível comparar com a branch de destino.")
        }

        else -> {
            passed(rule, "A branch tem tudo do destino.")
        }
    }
}

private fun List<MergeCheck>.satisfying(required: RequiredMergeCheck): List<MergeCheck> {
    val sameName = filter { it.name == required.name }
    return if (required.appId == null) sameName else sameName.filter { it.appId == required.appId }
}

private fun List<String>.listed() = distinct().joinToString(", ")

private fun Collection<RequiredMergeCheck>.names() = map(RequiredMergeCheck::name).listed()

private fun requiredChecksRule(reading: MergeReading): MergeRuleResult {
    val rule = MergeRule.REQUIRED_CHECKS
    val required = reading.requiredChecks
    val checks = reading.checks
    return when {
        checks == null -> {
            unknown(rule, MergeReason.INCOMPLETE, "Não foi possível ler os checks.")
        }

        required == null -> {
            unknown(rule, MergeReason.RULES_UNREADABLE, "Não foi possível saber quais checks são exigidos.")
        }

        else -> {
            compareRequiredChecks(required, checks)
        }
    }
}

private fun compareRequiredChecks(
    required: List<RequiredMergeCheck>,
    checks: List<MergeCheck>,
): MergeRuleResult {
    val rule = MergeRule.REQUIRED_CHECKS
    val runs = required.associateWith(checks::satisfying)
    // Com execuções repetidas do mesmo check, basta uma ruim para não passar.
    val failing = runs.filterValues { found -> found.any { it.state == MergeCheckState.FAILED } }.keys
    val pending = runs.filterValues { found -> found.any { it.state == MergeCheckState.PENDING } }.keys
    val missing = runs.filterValues { found -> found.none { it.state != MergeCheckState.SKIPPED } }.keys
    return when {
        failing.isNotEmpty() -> {
            failed(rule, MergeReason.REQUIRED_CHECK_FAILED, "Falhou: ${failing.names()}.")
        }

        missing.isNotEmpty() -> {
            failed(rule, MergeReason.REQUIRED_CHECK_MISSING, "Não rodou: ${missing.names()}.")
        }

        pending.isNotEmpty() -> {
            waiting(rule, MergeReason.REQUIRED_CHECK_PENDING, "Em andamento: ${pending.names()}.")
        }

        required.isEmpty() -> {
            passed(rule, "A branch de destino não exige checks.")
        }

        else -> {
            passed(rule, "Aprovados: ${required.names()}.")
        }
    }
}

private val unfinishedStates = setOf(MergeCheckState.FAILED, MergeCheckState.PENDING)

private fun otherChecksRule(reading: MergeReading): MergeRuleResult {
    val rule = MergeRule.OTHER_CHECKS
    val checks = reading.checks ?: return unknown(rule, MergeReason.INCOMPLETE, "Não foi possível ler os checks.")
    val required = reading.requiredChecks.orEmpty()
    val others = checks - required.flatMap(checks::satisfying).toSet()
    val failing = others.filter { it.state == MergeCheckState.FAILED }
    val pending = others.filter { it.state == MergeCheckState.PENDING }
    return when {
        checks.none { it.state != MergeCheckState.SKIPPED } -> {
            failed(rule, MergeReason.NO_CHECKS, "Nenhum check rodou neste commit.")
        }

        failing.isNotEmpty() -> {
            failed(rule, MergeReason.CHECK_FAILED, "Falhou: ${failing.map(MergeCheck::name).listed()}.")
        }

        pending.isNotEmpty() -> {
            waiting(rule, MergeReason.CHECK_PENDING, "Em andamento: ${pending.map(MergeCheck::name).listed()}.")
        }

        reading.gitHubState == GitHubMergeState.UNSTABLE && checks.none { it.state in unfinishedStates } -> {
            failed(rule, MergeReason.CHECK_FAILED, "O GitHub informa um check que não passou.")
        }

        others.isEmpty() -> {
            passed(rule, "Nenhum outro check.")
        }

        else -> {
            passed(rule, "Os demais checks passaram.")
        }
    }
}
