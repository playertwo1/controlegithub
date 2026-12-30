package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class MergeQueueTest {
    private val ready = QueueReading(QueueReadingState.READY, "Pronto", "Todas as regras passaram.")
    private val red = QueueReading(QueueReadingState.STOPPED, "Parado", "Falhou: build.")
    private val unknown = QueueReading(QueueReadingState.UNKNOWN, "Não foi possível confirmar", "A leitura falhou.")

    @Suppress("LongParameterList")
    private fun pull(
        number: Int,
        day: Int? = number,
        base: String = "main",
        head: String? = "b$number",
        repository: String = "acme/app",
    ) = QueueCandidate(
        repository = repository,
        number = number,
        createdAt = day?.let { Instant.parse("2026-12-01T00:00:00Z").plusSeconds(it * 86_400L) },
        baseBranch = base,
        stackBranch = head,
    )

    private fun numbers(queue: MergeQueue) = queue.slots.map { it.candidate.number }

    private fun positions(
        queue: MergeQueue,
        trusted: Boolean = true,
        vararg readings: Pair<Int, QueueReading>,
    ) = resolveMergeQueue(queue, readings.associate { (number, reading) -> "acme/app/$number" to reading }, trusted)
        .associate { it.slot.candidate.number to it.position }

    @Test
    fun `mais antigo primeiro, empate pelo numero e data ausente no fim`() {
        val pulls = listOf(pull(9, day = 2), pull(3, day = 5), pull(7, day = 2), pull(1, day = null))

        assertEquals(listOf(7, 9, 3, 1), numbers(buildMergeQueues(pulls).single()))
        repeat(20) { seed ->
            val shuffled = pulls.shuffled(java.util.Random(seed.toLong()))
            assertEquals(buildMergeQueues(pulls), buildMergeQueues(shuffled))
        }
    }

    @Test
    fun `cada repositorio e base tem a sua fila`() {
        val queues =
            buildMergeQueues(listOf(pull(1), pull(2, base = "release"), pull(1, repository = "acme/docs"), pull(3)))

        assertEquals(
            listOf("acme/app main", "acme/app release", "acme/docs main"),
            queues.map { "${it.repository} ${it.baseBranch}" },
        )
        assertEquals(listOf(1, 3), numbers(queues.first()))
    }

    @Test
    fun `empilhado entra na base final logo depois do anterior e espera por ele`() {
        val pulls = listOf(pull(1, base = "b2"), pull(2, day = 3), pull(3, day = 4), pull(4, base = "b1"))
        val queue = buildMergeQueues(pulls).single()

        assertEquals(listOf(2, 1, 4, 3), numbers(queue))
        val entries = resolveMergeQueue(queue, pulls.associate { it.id to ready }, trusted = true)
        assertEquals("Espera o #2.", entries[1].message)
        assertEquals("Espera o #1.", entries[2].message)
        assertEquals(QueuePosition.NEXT, entries[0].position)
    }

    @Test
    fun `ciclo bloqueia os envolvidos e quem depende deles`() {
        val pulls = listOf(pull(1, base = "b2"), pull(2, base = "b1"), pull(3, base = "b2"), pull(4))
        val entries =
            buildMergeQueues(pulls).flatMap { queue ->
                resolveMergeQueue(queue, pulls.associate { it.id to ready }, trusted = true)
            }

        assertEquals(4, entries.size)
        assertEquals(listOf(4), entries.filter { it.position == QueuePosition.NEXT }.map { it.slot.candidate.number })
        assertTrue(entries.filter { it.slot.candidate.number != 4 }.all { it.position == QueuePosition.STOPPED })
    }

    @Test
    fun `branch de fork ou padrao nao cria dependencia`() {
        val queue = buildMergeQueues(listOf(pull(1, base = "release", head = null), pull(2)))

        assertTrue(queue.flatMap(MergeQueue::slots).all { it.waitsFor == null && !it.inCycle })
    }

    @Test
    fun `vermelho nao trava o verde seguinte`() {
        val queue = buildMergeQueues(listOf(pull(1), pull(2), pull(3))).single()
        val entries =
            resolveMergeQueue(
                queue,
                mapOf("acme/app/1" to red, "acme/app/2" to ready, "acme/app/3" to ready),
                trusted = true,
            )

        assertEquals(
            listOf(QueuePosition.STOPPED, QueuePosition.NEXT, QueuePosition.QUEUED),
            entries.map(QueueEntry::position),
        )
        assertEquals("Falhou: build.", entries.first().message)
    }

    @Test
    fun `ninguem e proximo enquanto um anterior ainda esta em leitura`() {
        val queue = buildMergeQueues(listOf(pull(1), pull(2))).single()

        assertEquals(
            mapOf(1 to QueuePosition.READING, 2 to QueuePosition.QUEUED),
            positions(queue, readings = arrayOf(2 to ready)),
        )
    }

    @Test
    fun `leitura que falhou nao cede o lugar ao seguinte`() {
        val queue = buildMergeQueues(listOf(pull(1), pull(2))).single()

        assertEquals(
            mapOf(1 to QueuePosition.STOPPED, 2 to QueuePosition.QUEUED),
            positions(queue, readings = arrayOf(1 to unknown, 2 to ready)),
        )
    }

    @Test
    fun `atualizar a branch so aparece quando falta a base e a leitura vale`() {
        val behind = red.copy(canUpdateBranch = true)
        val queue = buildMergeQueues(listOf(pull(1), pull(2))).single()
        val readings = mapOf("acme/app/1" to behind, "acme/app/2" to red)

        fun offered(trusted: Boolean) = resolveMergeQueue(queue, readings, trusted).map(QueueEntry::canUpdateBranch)
        assertEquals(listOf(true, false), offered(trusted = true))
        assertEquals(listOf(false, false), offered(trusted = false))
    }

    @Test
    fun `leitura vira situacao da fila sem competir com o github`() {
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
    fun `sem leitura confiavel ninguem e proximo`() {
        val queue = buildMergeQueues(listOf(pull(1), pull(2))).single()

        assertEquals(
            setOf(QueuePosition.QUEUED),
            positions(queue, trusted = false, 1 to ready, 2 to ready).values.toSet(),
        )
    }
}
