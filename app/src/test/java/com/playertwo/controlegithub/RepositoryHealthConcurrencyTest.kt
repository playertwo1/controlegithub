package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class RepositoryHealthConcurrencyTest {
    private fun emptyCandidate(id: Long) =
        GitHubRepository(
            id = id,
            name = "empty-$id",
            fullName = "me/empty-$id",
            owner = "me",
            isPrivate = false,
            description = null,
            language = null,
            stars = 0,
            sizeKb = 0L,
        )

    @Test
    fun checkEmptyRepositoryCandidatesBoundsConcurrencyAcrossBatch() =
        runBlocking {
            val candidates = (1L..MAX_EMPTY_CANDIDATE_CHECKS_PER_BATCH.toLong()).map(::emptyCandidate)
            val fullBatchStarted = CountDownLatch(EMPTY_CANDIDATE_PROBE_CONCURRENCY)
            val inFlight = AtomicInteger(0)
            val maxInFlight = AtomicInteger(0)

            val results =
                withContext(Dispatchers.IO) {
                    checkEmptyRepositoryCandidates(
                        repositories = candidates,
                        existingResults = emptyMap(),
                    ) { candidate ->
                        val current = inFlight.incrementAndGet()
                        maxInFlight.accumulateAndGet(current, Math::max)
                        try {
                            fullBatchStarted.countDown()
                            assertTrue(
                                "Expected $EMPTY_CANDIDATE_PROBE_CONCURRENCY concurrent probes",
                                fullBatchStarted.await(2, TimeUnit.SECONDS),
                            )
                            Thread.sleep(30L)
                            val status =
                                if (candidate.id % 2L == 0L) {
                                    RepositoryEmptyStatus.EMPTY
                                } else {
                                    RepositoryEmptyStatus.NOT_EMPTY
                                }
                            RepositoryEmptyProbeResult(status)
                        } finally {
                            inFlight.decrementAndGet()
                        }
                    }
                }

            assertEquals(EMPTY_CANDIDATE_PROBE_CONCURRENCY, maxInFlight.get())
            assertEquals(MAX_EMPTY_CANDIDATE_CHECKS_PER_BATCH, results.size)
            for (candidate in candidates) {
                val expected =
                    if (candidate.id % 2L == 0L) {
                        RepositoryEmptyStatus.EMPTY
                    } else {
                        RepositoryEmptyStatus.NOT_EMPTY
                    }
                assertEquals(expected, results[candidate.id])
            }
        }

    @Test
    fun checkEmptyRepositoryCandidatesIsolatesSingleRepoErrors() =
        runBlocking {
            val candidates = listOf(1L, 2L, 3L, 4L).map(::emptyCandidate)
            val results =
                withContext(Dispatchers.IO) {
                    checkEmptyRepositoryCandidates(
                        repositories = candidates,
                        existingResults = emptyMap(),
                    ) { candidate ->
                        when (candidate.id) {
                            2L -> error("single repo probe failed")
                            1L, 3L -> RepositoryEmptyProbeResult(RepositoryEmptyStatus.EMPTY)
                            else -> RepositoryEmptyProbeResult(RepositoryEmptyStatus.NOT_EMPTY)
                        }
                    }
                }

            assertEquals(RepositoryEmptyStatus.EMPTY, results[1L])
            assertEquals(RepositoryEmptyStatus.UNCONFIRMED, results[2L])
            assertEquals(RepositoryEmptyStatus.EMPTY, results[3L])
            assertEquals(RepositoryEmptyStatus.NOT_EMPTY, results[4L])
        }

    @Test
    fun checkEmptyRepositoryCandidatesPropagatesCancellationException() =
        runBlocking {
            val candidates = listOf(1L, 2L).map(::emptyCandidate)
            try {
                withContext(Dispatchers.IO) {
                    checkEmptyRepositoryCandidates(
                        repositories = candidates,
                        existingResults = emptyMap(),
                    ) { candidate ->
                        if (candidate.id == 1L) throw CancellationException("screen closed")
                        RepositoryEmptyProbeResult(RepositoryEmptyStatus.EMPTY)
                    }
                }
                fail("Expected CancellationException to propagate")
            } catch (cancelled: CancellationException) {
                assertEquals("screen closed", cancelled.message)
            }
        }
}
