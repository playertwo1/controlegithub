package com.playertwo.controlegithub

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class NavigationStateSaversTest {
    private val bundlePrimitiveScope =
        SaverScope { value ->
            value is String ||
                value is Int ||
                value is Long ||
                value is Boolean ||
                (value is ArrayList<*> && value.all { it is String })
        }

    private fun <T> roundTrip(
        saver: Saver<T, Any>,
        value: T,
    ): T? {
        val saved = with(saver) { bundlePrimitiveScope.save(value) }
        if (saved != null) {
            assertTrue("Saved payload should be a List of Bundle-safe values", saved is List<*>)
            (saved as List<*>).forEach { element ->
                if (element != null) {
                    assertTrue(
                        "Element $element (${element::class.java.name}) must be Bundle-safe",
                        bundlePrimitiveScope.canBeSaved(element),
                    )
                }
            }
        }
        return saved?.let { saver.restore(it) }
    }

    @Test
    fun gitHubRepositorySaverRoundTripsFullAndNull() {
        val repo =
            GitHubRepository(
                id = 123456L,
                name = "controlegithub",
                fullName = "playertwo1/controlegithub",
                owner = "playertwo1",
                isPrivate = true,
                description = "App Android",
                language = "Kotlin",
                stars = 12,
                pushedAt = Instant.ofEpochMilli(1_730_000_000_000L),
                archived = false,
                openIssues = 4,
                sizeKb = 512L,
                confirmedEmpty = false,
            )
        assertEquals(repo, roundTrip(GitHubRepositorySaver, repo))
        assertNull(roundTrip(GitHubRepositorySaver, null))
    }

    @Test
    fun gitHubIssueSaverRoundTripsFullAndNull() {
        val issue =
            GitHubIssue(
                number = 42,
                title = "Corrigir perda de estado",
                state = GitHubIssueState.OPEN,
                repository = "playertwo1/controlegithub",
                author = "playertwo1",
                assignees = listOf("alice", "bob"),
                labels = listOf("bug", "ux"),
                updatedAt = Instant.ofEpochMilli(1_730_000_000_000L),
            )
        assertEquals(issue, roundTrip(GitHubIssueSaver, issue))
        assertNull(roundTrip(GitHubIssueSaver, null))
    }

    @Test
    fun gitHubPullRequestSaverRoundTripsFullAndNull() {
        val pr =
            GitHubPullRequest(
                number = 27,
                title = "Persistir estado de navegação",
                state = GitHubPullRequestState.OPEN,
                repository = "playertwo1/controlegithub",
                author = "playertwo1",
                labels = listOf("ready"),
                updatedAt = Instant.ofEpochMilli(1_730_000_000_000L),
            )
        assertEquals(pr, roundTrip(GitHubPullRequestSaver, pr))
        assertNull(roundTrip(GitHubPullRequestSaver, null))
    }

    @Test
    fun gitHubNotificationSaverRoundTripsFullAndNull() {
        val notification =
            GitHubNotification(
                id = "thread-900",
                unread = true,
                reason = "mention",
                title = "Revisar PR #27",
                subjectType = "PullRequest",
                repositoryId = 999L,
                repositoryFullName = "playertwo1/controlegithub",
                updatedAt = Instant.ofEpochMilli(1_730_000_000_000L),
                subjectApiUrl = "https://api.github.com/repos/playertwo1/controlegithub/pulls/27",
            )
        assertEquals(notification, roundTrip(GitHubNotificationSaver, notification))
        assertNull(roundTrip(GitHubNotificationSaver, null))
    }

    @Test
    fun gitHubActionsSaversRoundTripWorkflowRunAndJob() {
        val workflow =
            GitHubWorkflow(
                id = 10L,
                name = "Android checks",
                path = ".github/workflows/android.yml",
                state = "active",
            )
        val run =
            GitHubWorkflowRun(
                id = 20L,
                workflowId = 10L,
                workflowName = "Android checks",
                runNumber = 142L,
                event = "pull_request",
                status = "completed",
                conclusion = "success",
                branch = "main",
                createdAt = Instant.ofEpochMilli(1_730_000_000_000L),
            )
        val job =
            GitHubActionJob(
                id = 30L,
                runId = 20L,
                name = "build",
                status = "completed",
                conclusion = "success",
            )
        assertEquals(workflow, roundTrip(GitHubWorkflowSaver, workflow))
        assertNull(roundTrip(GitHubWorkflowSaver, null))
        assertEquals(run, roundTrip(GitHubWorkflowRunSaver, run))
        assertNull(roundTrip(GitHubWorkflowRunSaver, null))
        assertEquals(job, roundTrip(GitHubActionJobSaver, job))
        assertNull(roundTrip(GitHubActionJobSaver, null))
    }

    @Test
    fun appRouteStackSaverRoundTripsAllNineRouteVariantsAndEmptyList() {
        val repo =
            GitHubRepository(
                id = 123456L,
                name = "controlegithub",
                fullName = "playertwo1/controlegithub",
                owner = "playertwo1",
                isPrivate = true,
                description = "App Android",
                language = "Kotlin",
                stars = 12,
                pushedAt = Instant.ofEpochMilli(1_730_000_000_000L),
                archived = false,
                openIssues = 4,
                sizeKb = 512L,
                confirmedEmpty = false,
            )
        val issue =
            GitHubIssue(
                number = 42,
                title = "Hoist routes",
                state = GitHubIssueState.OPEN,
                repository = "playertwo1/controlegithub",
                author = "playertwo1",
                assignees = listOf("alice"),
                labels = listOf("navigation"),
                updatedAt = Instant.ofEpochMilli(1_730_000_000_000L),
            )
        val pr =
            GitHubPullRequest(
                number = 27,
                title = "Unified root back stack",
                state = GitHubPullRequestState.OPEN,
                repository = "playertwo1/controlegithub",
                author = "playertwo1",
                labels = listOf("ready"),
                updatedAt = Instant.ofEpochMilli(1_730_000_000_000L),
            )
        val notification =
            GitHubNotification(
                id = "thread-900",
                unread = true,
                reason = "mention",
                title = "Revisar PR #27",
                subjectType = "PullRequest",
                repositoryId = 999L,
                repositoryFullName = "playertwo1/controlegithub",
                updatedAt = Instant.ofEpochMilli(1_730_000_000_000L),
                subjectApiUrl = "https://api.github.com/repos/playertwo1/controlegithub/pulls/27",
            )
        val stack =
            listOf(
                AppRoute.RepositoryDetail(repo, isOffline = true, backContentDescription = "Voltar aos avisos"),
                AppRoute.RepositoryActions(repo, defaultBranch = "main"),
                AppRoute.RepositoryCreateIssue("playertwo1/controlegithub", isOffline = false),
                AppRoute.RepositoryWork(repo, isOffline = true),
                AppRoute.RepositoryCodeBrowser("playertwo1", "controlegithub", "main", isOffline = false),
                AppRoute.RepositoryReleases(repo, initialReleaseId = 77L, initialReleaseFallbackMessage = "Fallback"),
                AppRoute.IssueDetail(issue, isOffline = true),
                AppRoute.PullRequestDetail(pr, isOffline = false),
                AppRoute.NotificationDetail(notification, isOffline = true),
                AppRoute.PullRequestDashboard,
                AppRoute.PullRequestDetail(pr, isOffline = true),
            )
        assertEquals(stack, roundTrip(AppRouteStackSaver, stack))
        assertNull(with(AppRouteStackSaver) { bundlePrimitiveScope.save(emptyList()) })
        assertEquals(emptyList<AppRoute>(), AppRouteStackSaver.restore(emptyList<Any>()))
    }

    @Test
    fun gitHubMarkdownDialogSaversRoundTripAndRejectMalformedPayloads() {
        val link = GitHubMarkdownLinkTarget.External(url = "https://example.com/docs", host = "example.com")
        val preview = link to "Diagrama de arquitetura"

        assertEquals(link, roundTrip(GitHubMarkdownExternalLinkSaver, link))
        assertNull(roundTrip(GitHubMarkdownExternalLinkSaver, null))
        assertNull(GitHubMarkdownExternalLinkSaver.restore(listOf("only-url")))

        assertEquals(preview, roundTrip(GitHubMarkdownImagePreviewSaver, preview))
        assertNull(roundTrip(GitHubMarkdownImagePreviewSaver, null))
        assertNull(GitHubMarkdownImagePreviewSaver.restore(listOf("https://example.com/img.png", "example.com")))
    }

    @Test
    fun dispatchInputValuesSaverRoundTripsAndMergesDefaults() {
        val inputs =
            listOf(
                WorkflowDispatchInput(
                    name = "tag_name",
                    description = "Release tag",
                    required = true,
                    type = WorkflowDispatchInputType.STRING,
                    defaultValue = "v1.0.0",
                ),
                WorkflowDispatchInput(
                    name = "dry_run",
                    description = "Dry run mode",
                    required = false,
                    type = WorkflowDispatchInputType.BOOLEAN,
                    defaultValue = "false",
                ),
                WorkflowDispatchInput(
                    name = "env",
                    description = "Target environment",
                    required = false,
                    type = WorkflowDispatchInputType.CHOICE,
                    defaultValue = null,
                    options = listOf("staging", "prod"),
                ),
            )

        assertEquals(
            mapOf("tag_name" to "v1.0.0", "dry_run" to "false", "env" to "staging"),
            defaultDispatchInputValues(inputs),
        )

        val edited = mapOf("tag_name" to "", "dry_run" to "true", "stale_key" to "drop-me")
        val restored = roundTrip(DispatchInputValuesSaver, edited)
        assertEquals(edited, restored)

        assertEquals(
            mapOf("tag_name" to "", "dry_run" to "true", "env" to "staging"),
            mergeDispatchInputValues(restored.orEmpty(), inputs),
        )
    }
}
