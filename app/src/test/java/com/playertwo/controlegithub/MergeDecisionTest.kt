package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MergeDecisionTest {
    private val sha = "a".repeat(40)
    private val ready =
        MergeReading(
            isOpen = true,
            isDraft = false,
            conflict = MergeConflictState.NONE,
            gitHubState = GitHubMergeState.CLEAN,
            review = MergeReviewState.NOT_REQUIRED,
            checks = listOf(MergeCheck("build", MergeCheckState.PASSED)),
            requiredChecks = emptyList(),
            behindBy = 0,
        )
    private val failed = MergeReadingPhase.Failed(GitHubHttpError.SERVER, null, null)

    private fun detail(
        draft: Boolean = false,
        mergeable: Boolean? = true,
        mergeableState: String? = "clean",
    ) = GitHubPullRequestDetail(
        number = 42,
        title = "PR",
        state = GitHubPullRequestState.OPEN,
        repository = "playertwo1/controlegithub",
        author = "playertwo1",
        body = null,
        labels = emptyList(),
        headRepository = "playertwo1/controlegithub",
        headBranch = "feature",
        headSha = sha,
        baseRepository = "playertwo1/controlegithub",
        baseBranch = "main",
        draft = draft,
        mergeable = mergeable,
        mergeableState = mergeableState,
    )

    private fun loaded(
        reading: MergeReading,
        headSha: String = sha,
    ) = MergeReadingPhase.Loaded(MergeReadinessSnapshot(headSha, "main", reading, Instant.EPOCH))

    @Test
    fun `pr pronto mescla sem aviso`() {
        val decision = decideMerge(detail(), loaded(ready))

        assertTrue(decision.isReady)
        assertTrue(decision.risks.isEmpty())
    }

    @Test
    fun `sem checks e atrasado seguem com os dois riscos`() {
        val decision = decideMerge(detail(), loaded(ready.copy(checks = emptyList(), behindBy = 2)))

        assertTrue(decision.canMerge)
        assertFalse(decision.isReady)
        assertEquals(listOf("Branch atrasada", "Sem checks"), decision.risks.map(MergeRisk::title))
        assertTrue(decision.risks.first().isBehind)
        assertTrue("2 commits" in decision.risks.first().message)
    }

    @Test
    fun `o que o github nao aceita continua bloqueado`() {
        val blocked =
            listOf(
                ready.copy(isDraft = true),
                ready.copy(conflict = MergeConflictState.CONFLICTING),
                ready.copy(gitHubState = GitHubMergeState.BLOCKED),
            )
        blocked.forEach { reading ->
            val decision = decideMerge(detail(), loaded(reading))
            assertFalse("$reading", decision.canMerge)
            assertTrue("$reading", decision.isBlocked)
        }
    }

    @Test
    fun `carregando espera e sem conexao nao mescla`() {
        val loading = decideMerge(detail(), MergeReadingPhase.Loading)
        val offline = decideMerge(detail(), MergeReadingPhase.Offline(null))

        assertFalse(loading.canMerge)
        assertTrue(loading.isLoading)
        assertFalse(offline.canMerge)
        assertFalse(offline.isLoading)
    }

    @Test
    fun `leitura que falhou avisa mas respeita bloqueio ja conhecido`() {
        val unread = decideMerge(detail(mergeableState = "behind"), failed)
        assertTrue(unread.canMerge)
        assertEquals(MergeConclusion.UNCONFIRMED, unread.summary.conclusion)
        assertEquals(listOf("Não foi possível confirmar"), unread.risks.map(MergeRisk::title))

        val blocked =
            listOf(
                detail(draft = true),
                detail(mergeable = false),
                detail(mergeable = null, mergeableState = "dirty"),
                detail(mergeableState = "blocked"),
            )
        blocked.forEach { assertFalse("$it", decideMerge(it, failed).canMerge) }
    }

    @Test
    fun `commit diferente do lido exige atualizar`() {
        listOf(
            decideMerge(detail(), loaded(ready, headSha = "b".repeat(40))),
            decideMerge(detail(), loaded(ready), headChanged = true),
        ).forEach { decision ->
            assertFalse(decision.canMerge)
            assertNull(decision.key)
            assertTrue("commit novo" in decision.summary.message)
        }
    }

    @Test
    fun `confirmacao deixa de valer quando os riscos mudam`() {
        val clean = decideMerge(detail(), loaded(ready)).key
        val behind = decideMerge(detail(), loaded(ready.copy(behindBy = 1))).key

        fun failing(name: String): String? {
            val checks = listOf(MergeCheck(name, MergeCheckState.FAILED))
            return decideMerge(detail(), loaded(ready.copy(checks = checks))).key
        }

        assertNotEquals(clean, behind)
        assertNotEquals(behind, decideMerge(detail(), loaded(ready.copy(behindBy = 40))).key)
        assertNotEquals(failing("lint"), failing("security"))
        assertNotEquals(behind, decideMerge(detail(), failed).key)
    }

    @Test
    fun `leitura parcial nao repete a mesma falta nos riscos`() {
        val decision = decideMerge(detail(), loaded(ready.copy(behindBy = null)))

        assertEquals(1, decision.risks.size)
        assertEquals("Não foi possível comparar com a branch de destino.", decision.risks.single().message)
    }

    @Test
    fun `resumo da folha e do detalhe e o mesmo`() {
        val readings =
            listOf(ready, ready.copy(checks = emptyList()), ready.copy(isDraft = true), ready.copy(review = null))
        readings.forEach { reading ->
            assertEquals(summarizeMerge(loaded(reading)), decideMerge(detail(), loaded(reading)).summary)
        }
    }
}
