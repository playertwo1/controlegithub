package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class PullRequestInsightsTest {
    private val now = Instant.parse("2026-12-17T12:00:00Z")

    @Test fun ageIsFormattedInPortuguese() {
        assertNull(formatPullRequestAge(null, now))
        assertEquals("há 5 min", formatPullRequestAge(now.minusSeconds(5 * 60), now))
        assertEquals("há 3 h", formatPullRequestAge(now.minusSeconds(3 * 3600), now))
        assertEquals("há 1 dia", formatPullRequestAge(now.minusSeconds(24 * 3600), now))
        assertEquals("há 12 dias", formatPullRequestAge(now.minusSeconds(12 * 24 * 3600L), now))
        assertEquals("há 2 meses", formatPullRequestAge(now.minusSeconds(65 * 24 * 3600L), now))
        assertEquals("há 1 ano", formatPullRequestAge(now.minusSeconds(400 * 24 * 3600L), now))
    }

    @Test fun summaryQueryUsesAliasesAndSkipsInvalidNames() {
        val query = buildRepositoryPullSummaryQuery(listOf("acme/app", "bad name/x", "acme/lib"))
        assertEquals(true, query.contains("r0:repository(owner:\"acme\",name:\"app\")"))
        assertEquals(true, query.contains("r1:repository(owner:\"acme\",name:\"lib\")"))
        assertEquals(false, query.contains("bad name"))
    }

    @Test fun summaryCountsGreenAndNeedsReview() {
        val json =
            """{"data":{"r0":{"nameWithOwner":"acme/app","pullRequests":{"totalCount":4,"nodes":[
            {"isDraft":false,"mergeable":"MERGEABLE","reviewDecision":null,"commits":{"nodes":[{"commit":{"statusCheckRollup":{"state":"SUCCESS"}}}]}},
            {"isDraft":false,"mergeable":"MERGEABLE","reviewDecision":null,"commits":{"nodes":[{"commit":{"statusCheckRollup":{"state":"FAILURE"}}}]}},
            {"isDraft":true,"mergeable":"MERGEABLE","reviewDecision":null,"commits":{"nodes":[{"commit":{"statusCheckRollup":null}}]}},
            {"isDraft":false,"mergeable":"CONFLICTING","reviewDecision":null,"commits":{"nodes":[]}}
            ]}},"r1":null}}"""
        val result = parseRepositoryPullSummaries(json, listOf("acme/App", "acme/gone"))
        val summary = result.getValue("acme/app")
        assertEquals(4, summary.open)
        assertEquals(1, summary.green)
        assertEquals(3, summary.needsReview)
        assertEquals(1, result.size)
    }

    @Test fun ciVerdictPrioritizesFailureThenPending() {
        fun check(
            status: String,
            conclusion: String?,
        ) = GitHubPullRequestCheck(1, "ci", status, conclusion, null, null)
        assertEquals(PullRequestCiVerdict.GREEN, resolvePullRequestCiVerdict(listOf(check("completed", "success")), "success"))
        assertEquals(PullRequestCiVerdict.FAILING, resolvePullRequestCiVerdict(listOf(check("completed", "failure")), null))
        assertEquals(PullRequestCiVerdict.PENDING, resolvePullRequestCiVerdict(listOf(check("in_progress", null)), null))
        assertEquals(PullRequestCiVerdict.NONE, resolvePullRequestCiVerdict(emptyList(), null))
    }

    @Test fun browserUrlIsBuiltOnlyForValidRepositories() {
        assertEquals("https://github.com/acme/app/pull/7", githubPullRequestBrowserUrl("acme/app", 7))
        assertNull(githubPullRequestBrowserUrl("acme/../x", 7))
        assertNull(githubPullRequestBrowserUrl("acme/app", 0))
    }
}
