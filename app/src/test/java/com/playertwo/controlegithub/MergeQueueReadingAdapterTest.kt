package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MergeQueueReadingAdapterTest {
    @Test
    fun `leitura da tela vira situacao da fila sem competir com o github`() {
        val base =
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

        fun reading(
            reading: MergeReading,
            automation: GitHubMergeAutomation? = null,
        ): QueueReading {
            val snapshot = MergeReadinessSnapshot("a", "main", reading, Instant.EPOCH, automation = automation)
            return MergeReadingPhase.Loaded(snapshot).queueReading()!!
        }

        assertEquals(QueueReadingState.READY, reading(base).state)
        GitHubMergeAutomation.entries.forEach { automation ->
            val withGitHub = reading(base, automation)
            assertEquals(QueueReadingState.STOPPED, withGitHub.state)
            assertEquals(automation.message, withGitHub.message)
        }
        val running = reading(base.copy(checks = listOf(MergeCheck("build", MergeCheckState.PENDING))))
        assertEquals(CI_RUNNING_LABEL, running.label)
        val behind = base.copy(behindBy = 2, gitHubState = GitHubMergeState.BEHIND)
        assertTrue(reading(behind).canUpdateBranch)
        assertFalse(reading(behind.copy(conflict = MergeConflictState.CONFLICTING)).canUpdateBranch)
        assertFalse(reading(base).canUpdateBranch)
    }

    @Test
    fun `estado de tela sem snapshot nao inventa leitura pronta`() {
        assertEquals(null, MergeReadingPhase.Loading.queueReading())
        val offline = MergeReadingPhase.Offline(null).queueReading()!!
        assertEquals(QueueReadingState.UNKNOWN, offline.state)
        assertEquals("Sem conexão e sem leitura salva.", offline.message)
        val cachedAutomation =
            MergeReadinessSnapshot(
                "a",
                "main",
                MergeReading(
                    isOpen = true,
                    isDraft = false,
                    conflict = MergeConflictState.NONE,
                    gitHubState = GitHubMergeState.CLEAN,
                    review = MergeReviewState.NOT_REQUIRED,
                    checks = listOf(MergeCheck("build", MergeCheckState.PASSED)),
                    requiredChecks = emptyList(),
                    behindBy = 0,
                ),
                Instant.EPOCH,
                automation = GitHubMergeAutomation.AUTO_MERGE,
            )
        assertEquals(QueueReadingState.READY, MergeReadingPhase.Offline(cachedAutomation).queueReading()?.state)
        val failed = MergeReadingPhase.Failed(GitHubHttpError.UNEXPECTED, null, null).queueReading()!!
        assertEquals(QueueReadingState.UNKNOWN, failed.state)
        assertEquals("A leitura das regras falhou.", failed.message)
    }
}
