package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class GitHubNotificationDestinationTest {
    @Test
    fun issueAndPullRequestKeepTheirSpecificDestination() {
        assertEquals(
            GitHubNotificationDestination.Issue("acme/app", 12),
            notificationDestination(notification(type = "Issue")),
        )
        assertEquals(
            GitHubNotificationDestination.PullRequest("acme/app", 12),
            notificationDestination(
                notification(
                    type = "PullRequest",
                    url = "https://api.github.com/repos/acme/app/pulls/12",
                ),
            ),
        )
    }

    @Test
    fun releaseWithTrustedMatchingUrlResolvesExactReleaseId() {
        val largeId = 3_000_000_042L
        val item =
            notification(
                type = "Release",
                repository = "Acme/App",
                url = "https://api.github.com/repos/acme/app/releases/$largeId",
            )
        assertEquals(
            GitHubNotificationDestination.Release("Acme/App", largeId),
            notificationDestination(item),
        )
        assertNull(releaseDestinationFallbackReason(item))
    }

    @Test
    fun releaseFallbackReasonExplainsMissingUntrustedAndDivergentTargets() {
        val missingUrl = notification(type = "Release", url = null)
        assertEquals(GitHubNotificationDestination.Repository("acme/app"), notificationDestination(missingUrl))
        assertTrue(releaseDestinationFallbackReason(missingUrl).orEmpty().contains("identificador"))

        val untrustedUrl = notification(type = "Release", url = "https://evil.example/repos/acme/app/releases/1")
        assertEquals(GitHubNotificationDestination.Repository("acme/app"), notificationDestination(untrustedUrl))
        assertTrue(releaseDestinationFallbackReason(untrustedUrl).orEmpty().contains("confiável"))

        val divergentRepo =
            notification(
                type = "Release",
                repository = "other-owner/other-repo",
                url = "https://api.github.com/repos/captured/name/releases/1",
            )
        assertEquals(GitHubNotificationDestination.Repository("other-owner/other-repo"), notificationDestination(divergentRepo))
        assertTrue(releaseDestinationFallbackReason(divergentRepo).orEmpty().contains("outro repositório"))
    }

    @Test
    fun releaseUnknownAndMissingTypesOpenOnlyAValidRepository() {
        listOf("Release", "CheckSuite", null).forEach { type ->
            assertEquals(
                type,
                GitHubNotificationDestination.Repository("other-owner/other-repo"),
                notificationDestination(
                    notification(
                        type = type,
                        repository = "other-owner/other-repo",
                        url = "https://api.github.com/repos/captured/name/releases/1",
                    ),
                ),
            )
        }
    }

    @Test
    fun invalidRepositoryIdentityDoesNotNavigate() {
        assertEquals(
            GitHubNotificationDestination.Unavailable,
            notificationDestination(notification(type = "Release", repositoryId = 0)),
        )
        assertEquals(
            GitHubNotificationDestination.Unavailable,
            notificationDestination(notification(type = "Release", repository = "not a repo")),
        )
        assertEquals(
            GitHubNotificationDestination.Unavailable,
            notificationDestination(notification(type = "Release", repository = "only-owner")),
        )
    }

    @Test
    fun invalidIssueUrlStaysUnavailableInsteadOfFallingBackToTheRepository() {
        assertEquals(
            GitHubNotificationDestination.Unavailable,
            notificationDestination(notification(url = "https://example.com/repos/acme/app/issues/12")),
        )
    }

    @Test
    fun notificationRepositoryResolvesForAnyTypeWithValidRepositoryIdentity() {
        listOf("Issue", "PullRequest", "Release", "CheckSuite", null).forEach { type ->
            val repo =
                notificationRepository(
                    notification(
                        type = type,
                        repository = "acme/app",
                        repositoryId = 42,
                        url = "https://example.com/invalid",
                    ),
                )
            assertNotNull(type, repo)
            assertEquals(42L, repo?.id)
            assertEquals("acme", repo?.owner)
            assertEquals("app", repo?.name)
            assertEquals("acme/app", repo?.fullName)
        }
        assertNull(notificationRepository(notification(repositoryId = 0)))
        assertNull(notificationRepository(notification(repository = "invalid repo")))
        assertNull(notificationRepository(notification(repository = "only-owner")))
    }

    private fun notification(
        type: String? = "Issue",
        repository: String = "acme/app",
        repositoryId: Long = 7,
        url: String? = "https://api.github.com/repos/acme/app/issues/12",
    ) = GitHubNotification(
        id = "thread-1",
        unread = true,
        reason = "assign",
        title = "Fixture",
        subjectType = type,
        repositoryId = repositoryId,
        repositoryFullName = repository,
        updatedAt = Instant.parse("2026-10-01T12:00:00Z"),
        subjectApiUrl = url,
    )
}
