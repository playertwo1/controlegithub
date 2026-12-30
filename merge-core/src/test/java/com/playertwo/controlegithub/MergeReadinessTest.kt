package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeReadinessTest {
    private val build = MergeCheck("build", MergeCheckState.PASSED, appId = 1)
    private val ready =
        MergeReading(
            isOpen = true,
            isDraft = false,
            conflict = MergeConflictState.NONE,
            gitHubState = GitHubMergeState.CLEAN,
            review = MergeReviewState.APPROVED,
            checks = listOf(build),
            requiredChecks = listOf(RequiredMergeCheck("build", appId = 1)),
            behindBy = 0,
        )

    @Test
    fun `pr verde revisado e atualizado fica pronto`() {
        val verdict = evaluateMergeReadiness(ready)

        assertEquals(MergeConclusion.READY, verdict.conclusion)
        assertEquals(MergeRule.entries, verdict.rules.map(MergeRuleResult::rule))
        assertTrue(verdict.problems.isEmpty())
        assertFalse(verdict.blockedByGitHub)
    }

    @Test
    fun `check obrigatorio que nao passou aparece pelo nome`() {
        val cases =
            mapOf(
                "ausente" to emptyList(),
                "pendente" to listOf(build.copy(state = MergeCheckState.PENDING)),
                "vermelho" to listOf(build.copy(state = MergeCheckState.FAILED)),
                "pulado" to listOf(build.copy(state = MergeCheckState.SKIPPED)),
                "de outro emissor" to listOf(build.copy(appId = 2)),
                "repetido com uma falha" to listOf(build, build.copy(state = MergeCheckState.FAILED)),
            )
        cases.forEach { (name, checks) ->
            val verdict = evaluateMergeReadiness(ready.copy(checks = checks))
            assertFalse(name, verdict.isReady)
            val rule = verdict.problems.first { it.rule == MergeRule.REQUIRED_CHECKS }
            assertTrue("$name: ${rule.message}", "build" in rule.message)
        }
    }

    @Test
    fun `pr sem nenhum check conclui sem checks e pode seguir com aviso`() {
        val verdict = evaluateMergeReadiness(ready.copy(checks = emptyList(), requiredChecks = emptyList()))

        assertEquals(MergeConclusion.NO_CHECKS, verdict.conclusion)
        assertFalse(verdict.blockedByGitHub)
    }

    @Test
    fun `leitura incompleta nunca confirma`() {
        val cases =
            listOf(
                ready.copy(conflict = MergeConflictState.UNKNOWN),
                ready.copy(gitHubState = GitHubMergeState.UNKNOWN),
                ready.copy(review = null),
                ready.copy(checks = null),
                ready.copy(requiredChecks = null),
                ready.copy(behindBy = null),
            )
        cases.forEach { reading ->
            val verdict = evaluateMergeReadiness(reading)
            assertEquals("$reading", MergeConclusion.UNCONFIRMED, verdict.conclusion)
            assertFalse("$reading", verdict.blockedByGitHub)
        }
    }

    @Test
    fun `bloqueio do github sem regra conhecida nao vira pronto`() {
        val verdict =
            evaluateMergeReadiness(
                ready.copy(requiredChecks = emptyList(), gitHubState = GitHubMergeState.BLOCKED),
            )

        assertEquals(MergeConclusion.UNCONFIRMED, verdict.conclusion)
        assertEquals(MergeReason.UNEXPLAINED_BLOCK, verdict.main?.reason)
        assertTrue(verdict.blockedByGitHub)
    }

    @Test
    fun `bloqueio do github aparece junto de um problema que nao o explica`() {
        val pendingOther = listOf(build, MergeCheck("lint", MergeCheckState.PENDING))
        val blocked = ready.copy(gitHubState = GitHubMergeState.BLOCKED)

        val unexplained = evaluateMergeReadiness(blocked.copy(checks = pendingOther)).problems
        assertEquals(
            listOf(MergeReason.UNEXPLAINED_BLOCK, MergeReason.CHECK_PENDING),
            unexplained.map(MergeRuleResult::reason),
        )
        val explained = evaluateMergeReadiness(blocked.copy(review = MergeReviewState.REQUIRED)).problems
        assertEquals(listOf(MergeReason.REVIEW_REQUIRED), explained.map(MergeRuleResult::reason))
    }

    @Test
    fun `varios problemas aparecem na ordem e o primeiro e o principal`() {
        val verdict =
            evaluateMergeReadiness(
                ready.copy(
                    isDraft = true,
                    review = MergeReviewState.CHANGES_REQUESTED,
                    conflict = MergeConflictState.CONFLICTING,
                    behindBy = 3,
                    checks = listOf(build.copy(state = MergeCheckState.FAILED)),
                ),
            )

        assertEquals(MergeReason.DRAFT, verdict.main?.reason)
        assertEquals(
            MergeRule.entries - setOf(MergeRule.OPEN, MergeRule.COMPLETE_READING, MergeRule.OTHER_CHECKS),
            verdict.problems.map(MergeRuleResult::rule),
        )
    }

    @Test
    fun `atraso conta os commits mesmo quando o github diz clean`() {
        val verdict = evaluateMergeReadiness(ready.copy(behindBy = 4))

        assertEquals(MergeReason.BEHIND, verdict.main?.reason)
        assertTrue("4 commits" in verdict.main?.message.orEmpty())
        assertFalse(verdict.blockedByGitHub)
    }

    private fun <T> List<MergeReading>.vary(
        values: List<T>,
        change: MergeReading.(T) -> MergeReading,
    ) = flatMap { reading -> values.map { reading.change(it) } }

    private fun allReadings(): List<MergeReading> {
        val oneCheck = MergeCheckState.entries.map { listOf(build.copy(state = it)) }
        val twoChecks = MergeCheckState.entries.map { listOf(build, MergeCheck("lint", it)) }
        return listOf(ready)
            .vary(listOf(true, false)) { copy(isOpen = it) }
            .vary(listOf(true, false)) { copy(isDraft = it) }
            .vary(MergeConflictState.entries) { copy(conflict = it) }
            .vary(GitHubMergeState.entries) { copy(gitHubState = it) }
            .vary(MergeReviewState.entries + null) { copy(review = it) }
            .vary(listOf(null, 0, 1)) { copy(behindBy = it) }
            .vary(listOf(null, emptyList<MergeCheck>()) + oneCheck + twoChecks) { copy(checks = it) }
            .vary(listOf(null, emptyList(), ready.requiredChecks)) { copy(requiredChecks = it) }
    }

    private fun looksSafe(reading: MergeReading): Boolean {
        val badChecks = setOf(MergeCheckState.FAILED, MergeCheckState.PENDING)
        return listOf(
            reading.isOpen && !reading.isDraft,
            reading.conflict == MergeConflictState.NONE,
            reading.behindBy == 0,
            reading.gitHubState in setOf(GitHubMergeState.CLEAN, GitHubMergeState.HAS_HOOKS),
            reading.review in setOf(MergeReviewState.APPROVED, MergeReviewState.NOT_REQUIRED),
            reading.requiredChecks != null,
            build in reading.checks.orEmpty(),
            reading.checks.orEmpty().none { it.state in badChecks },
        ).all { it }
    }

    @Test
    fun `em nenhuma combinacao uma regra que nao passou vira pronto`() {
        val readings = allReadings()
        assertEquals(43_200, readings.size)
        readings.forEach { reading ->
            val verdict = evaluateMergeReadiness(reading)
            assertEquals("$reading", verdict.rules.all { it.outcome == MergeRuleOutcome.PASSED }, verdict.isReady)
            assertEquals("$reading", looksSafe(reading), verdict.isReady)
        }
    }
}
