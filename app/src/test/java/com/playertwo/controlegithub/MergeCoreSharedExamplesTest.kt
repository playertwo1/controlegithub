package com.playertwo.controlegithub

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class MergeCoreSharedExamplesTest {
    @Test
    fun `app le os mesmos exemplos compartilhados do nucleo`() {
        exampleNames.forEach { name ->
            val example = readExample(name)
            val expected = example.getJSONObject("expected")
            val snapshot =
                parseMergeReadiness(example.getJSONObject("payload").toString(), Instant.EPOCH)!!
            val candidates = example.getJSONArray("candidates").candidates()

            assertEquals(name, expected.getString("conclusion"), snapshot.verdict.conclusion.name)
            assertEquals(
                name,
                expected.getJSONArray("reasonCodes").strings(),
                snapshot.verdict.problems.mapNotNull { it.reason?.code },
            )
            val queues = buildMergeQueues(candidates)
            assertEquals(
                name,
                expected.getJSONArray("queueOrder").ints(),
                queues.flatMap { queue -> queue.slots.map { it.candidate.number } },
            )
            val readings = candidates.associate { it.id to snapshot }
            val entries =
                queues.flatMap { queue ->
                    resolveMergeQueue(queue, readings.mapValues { (_, value) -> queueReading(value) }, trusted = true)
                }
            assertEquals(name, expected.getJSONArray("queuePositions").strings(), entries.map { it.position.name })
        }
    }

    private fun readExample(name: String): JSONObject =
        javaClass
            .getResourceAsStream("/$name.json")!!
            .bufferedReader()
            .use { JSONObject(it.readText()) }

    private fun org.json.JSONArray.strings(): List<String> = (0 until length()).map { getString(it) }

    private fun org.json.JSONArray.ints(): List<Int> = (0 until length()).map { getInt(it) }

    private fun org.json.JSONArray.candidates(): List<QueueCandidate> =
        (0 until length()).map { index ->
            val candidate = getJSONObject(index)
            QueueCandidate(
                repository = "acme/app",
                number = candidate.getInt("number"),
                createdAt = Instant.EPOCH.plusSeconds(candidate.getLong("createdAtEpochDay") * 86_400L),
                baseBranch = candidate.getString("baseBranch"),
                stackBranch = candidate.getString("stackBranch"),
            )
        }

    private companion object {
        val exampleNames =
            listOf(
                "pronto",
                "check-pendente",
                "falha-obrigatoria",
                "conflito",
                "atrasado",
                "leitura-parcial",
                "ciclo-e-pilha",
            )
    }
}
