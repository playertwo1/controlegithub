package com.playertwo.controlegithub

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import java.time.Instant

internal sealed interface AppRoute {
    data class RepositoryDetail(
        val repository: GitHubRepository,
        val isOffline: Boolean = false,
        val backContentDescription: String = "Voltar aos repositórios",
    ) : AppRoute

    data class RepositoryActions(
        val repository: GitHubRepository,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class RepositoryCreateIssue(
        val repositoryFullName: String,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class RepositoryWork(
        val repository: GitHubRepository,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class RepositoryCodeBrowser(
        val owner: String,
        val name: String,
        val defaultBranch: String?,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class RepositoryCommits(
        val owner: String,
        val name: String,
        val defaultBranch: String?,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class RepositoryCommitDetail(
        val owner: String,
        val name: String,
        val sha: String,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class RepositoryReleases(
        val repository: GitHubRepository,
        val initialReleaseId: Long? = null,
        val initialReleaseFallbackMessage: String? = null,
    ) : AppRoute

    data class IssueDetail(
        val issue: GitHubIssue,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class PullRequestDetail(
        val pullRequest: GitHubPullRequest,
        val isOffline: Boolean = false,
    ) : AppRoute

    data class NotificationDetail(
        val notification: GitHubNotification,
        val isOffline: Boolean = false,
    ) : AppRoute
}

internal interface AppNavigator {
    fun push(route: AppRoute)

    fun pop()

    fun replaceTop(route: AppRoute)
}

internal val LocalAppNavigator = staticCompositionLocalOf<AppNavigator?> { null }

internal fun pushAppRoute(
    stack: List<AppRoute>,
    route: AppRoute,
): List<AppRoute> = stack + route

internal fun popAppRoute(stack: List<AppRoute>): List<AppRoute> = if (stack.isEmpty()) stack else stack.dropLast(1)

internal fun replaceTopAppRoute(
    stack: List<AppRoute>,
    route: AppRoute,
): List<AppRoute> = if (stack.isEmpty()) listOf(route) else stack.dropLast(1) + route

internal fun GitHubMarkdownDestination.toAppRoute(isOffline: Boolean = false): AppRoute =
    when (this) {
        is GitHubMarkdownDestination.Repository -> {
            AppRoute.RepositoryDetail(
                repository =
                    GitHubRepository(
                        id = UNRESOLVED_GITHUB_REPOSITORY_ID,
                        name = repository,
                        fullName = "$owner/$repository",
                        owner = owner,
                        isPrivate = false,
                        description = null,
                        language = null,
                        stars = 0,
                    ),
                isOffline = isOffline,
            )
        }

        is GitHubMarkdownDestination.Issue -> {
            AppRoute.IssueDetail(
                issue =
                    GitHubIssue(
                        number = number,
                        title = "Issue do GitHub",
                        state = GitHubIssueState.OPEN,
                        repository = "$owner/$repository",
                        author = null,
                        assignees = emptyList(),
                        labels = emptyList(),
                        updatedAt = null,
                    ),
                isOffline = isOffline,
            )
        }

        is GitHubMarkdownDestination.PullRequest -> {
            AppRoute.PullRequestDetail(
                pullRequest =
                    GitHubPullRequest(
                        number = number,
                        title = "Pull request do GitHub",
                        state = GitHubPullRequestState.OPEN,
                        repository = "$owner/$repository",
                        author = null,
                        labels = emptyList(),
                        updatedAt = null,
                    ),
                isOffline = isOffline,
            )
        }
    }

internal fun AppRoute.matchesMarkdownDestination(destination: GitHubMarkdownDestination): Boolean =
    when (destination) {
        is GitHubMarkdownDestination.Repository -> {
            this is AppRoute.RepositoryDetail &&
                repository.owner.equals(destination.owner, ignoreCase = true) &&
                repository.name.equals(destination.repository, ignoreCase = true)
        }

        is GitHubMarkdownDestination.Issue -> {
            this is AppRoute.IssueDetail &&
                issue.repository.equals("${destination.owner}/${destination.repository}", ignoreCase = true) &&
                issue.number == destination.number
        }

        is GitHubMarkdownDestination.PullRequest -> {
            this is AppRoute.PullRequestDetail &&
                pullRequest.repository.equals("${destination.owner}/${destination.repository}", ignoreCase = true) &&
                pullRequest.number == destination.number
        }
    }

/** Reuses an existing markdown destination or appends one until MAX_GITHUB_MARKDOWN_ROUTE_DEPTH is reached. */
internal fun appendMarkdownAppRoute(
    stack: List<AppRoute>,
    destination: GitHubMarkdownDestination,
    isOffline: Boolean = false,
): List<AppRoute>? {
    val existingIndex = stack.indexOfFirst { it.matchesMarkdownDestination(destination) }
    if (existingIndex >= 0) return stack.take(existingIndex + 1)
    if (stack.size >= MAX_GITHUB_MARKDOWN_ROUTE_DEPTH) return null
    return stack + destination.toAppRoute(isOffline = isOffline)
}

internal fun shouldShowFloatingBottomBar(
    started: Boolean,
    appearanceOpen: Boolean,
    hasRoutes: Boolean,
    keyboardOpen: Boolean,
): Boolean = started && !appearanceOpen && !hasRoutes && !keyboardOpen

internal fun shouldClearRoutesOnSessionChange(
    previousLogin: String?,
    previousToken: String?,
    currentLogin: String?,
    currentToken: String?,
): Boolean {
    val loginChanged = previousLogin != currentLogin
    val tokenChanged = previousToken != null && previousToken != currentToken
    val loggedOut = currentLogin == null || currentToken == null
    return loginChanged || tokenChanged || (loggedOut && (previousLogin != null || previousToken != null))
}

private const val ROUTE_REPO_DETAIL = "REPO_DETAIL"
private const val ROUTE_REPO_ACTIONS = "REPO_ACTIONS"
private const val ROUTE_REPO_CREATE_ISSUE = "REPO_CREATE_ISSUE"
private const val ROUTE_REPO_WORK = "REPO_WORK"
private const val ROUTE_REPO_CODE = "REPO_CODE"
private const val ROUTE_REPO_COMMITS = "REPO_COMMITS"
private const val ROUTE_REPO_COMMIT_DETAIL = "REPO_COMMIT_DETAIL"
private const val ROUTE_REPO_RELEASES = "REPO_RELEASES"
private const val COMMIT_ROUTE_FIELD_COUNT = 4
private const val ROUTE_ISSUE_DETAIL = "ISSUE_DETAIL"
private const val ROUTE_PR_DETAIL = "PR_DETAIL"
private const val ROUTE_NOTIFICATION_DETAIL = "NOTIFICATION_DETAIL"

private fun MutableList<Any?>.encodeRepository(repo: GitHubRepository) {
    add(repo.id)
    add(repo.name)
    add(repo.fullName)
    add(repo.owner)
    add(repo.isPrivate)
    add(repo.description)
    add(repo.language)
    add(repo.stars)
    add(repo.pushedAt?.toEpochMilli())
    add(repo.archived)
    add(repo.openIssues)
    add(repo.sizeKb)
    add(repo.confirmedEmpty)
}

private fun decodeRepository(
    saved: List<Any?>,
    offset: Int,
): GitHubRepository? {
    if (offset + 13 > saved.size) return null
    val id = saved[offset] as? Long ?: return null
    val name = saved[offset + 1] as? String ?: return null
    val fullName = saved[offset + 2] as? String ?: return null
    val owner = saved[offset + 3] as? String ?: return null
    val isPrivate = saved[offset + 4] as? Boolean ?: return null
    val description = saved[offset + 5] as? String
    val language = saved[offset + 6] as? String
    val stars = saved[offset + 7] as? Int ?: return null
    val pushedAtMillis = saved[offset + 8] as? Long
    val archived = saved[offset + 9] as? Boolean ?: false
    val openIssues = saved[offset + 10] as? Int
    val sizeKb = saved[offset + 11] as? Long
    val confirmedEmpty = saved[offset + 12] as? Boolean ?: false
    return GitHubRepository(
        id = id,
        name = name,
        fullName = fullName,
        owner = owner,
        isPrivate = isPrivate,
        description = description,
        language = language,
        stars = stars,
        pushedAt = pushedAtMillis?.let(Instant::ofEpochMilli),
        archived = archived,
        openIssues = openIssues,
        sizeKb = sizeKb,
        confirmedEmpty = confirmedEmpty,
    )
}

private fun MutableList<Any?>.encodeIssue(issue: GitHubIssue) {
    add(issue.number)
    add(issue.title)
    add(issue.state.name)
    add(issue.repository)
    add(issue.author)
    add(ArrayList(issue.assignees))
    add(ArrayList(issue.labels))
    add(issue.updatedAt?.toEpochMilli())
}

private fun decodeIssue(
    saved: List<Any?>,
    offset: Int,
): GitHubIssue? {
    if (offset + 8 > saved.size) return null
    val number = saved[offset] as? Int ?: return null
    val title = saved[offset + 1] as? String ?: return null
    val stateName = saved[offset + 2] as? String ?: return null
    val state = runCatching { GitHubIssueState.valueOf(stateName) }.getOrNull() ?: return null
    val repository = saved[offset + 3] as? String ?: return null
    val author = saved[offset + 4] as? String
    val assignees = (saved[offset + 5] as? List<*>)?.filterIsInstance<String>().orEmpty()
    val labels = (saved[offset + 6] as? List<*>)?.filterIsInstance<String>().orEmpty()
    val updatedAtMillis = saved[offset + 7] as? Long
    return GitHubIssue(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = author,
        assignees = assignees,
        labels = labels,
        updatedAt = updatedAtMillis?.let(Instant::ofEpochMilli),
    )
}

private fun MutableList<Any?>.encodePullRequest(pr: GitHubPullRequest) {
    add(pr.number)
    add(pr.title)
    add(pr.state.name)
    add(pr.repository)
    add(pr.author)
    add(ArrayList(pr.labels))
    add(pr.updatedAt?.toEpochMilli())
}

private fun decodePullRequest(
    saved: List<Any?>,
    offset: Int,
): GitHubPullRequest? {
    if (offset + 7 > saved.size) return null
    val number = saved[offset] as? Int ?: return null
    val title = saved[offset + 1] as? String ?: return null
    val stateName = saved[offset + 2] as? String ?: return null
    val state = runCatching { GitHubPullRequestState.valueOf(stateName) }.getOrNull() ?: return null
    val repository = saved[offset + 3] as? String ?: return null
    val author = saved[offset + 4] as? String
    val labels = (saved[offset + 5] as? List<*>)?.filterIsInstance<String>().orEmpty()
    val updatedAtMillis = saved[offset + 6] as? Long
    return GitHubPullRequest(
        number = number,
        title = title,
        state = state,
        repository = repository,
        author = author,
        labels = labels,
        updatedAt = updatedAtMillis?.let(Instant::ofEpochMilli),
    )
}

private fun MutableList<Any?>.encodeNotification(notification: GitHubNotification) {
    add(notification.id)
    add(notification.unread)
    add(notification.reason)
    add(notification.title)
    add(notification.subjectType)
    add(notification.repositoryId)
    add(notification.repositoryFullName)
    add(notification.updatedAt?.toEpochMilli())
    add(notification.subjectApiUrl)
}

private fun decodeNotification(
    saved: List<Any?>,
    offset: Int,
): GitHubNotification? {
    if (offset + 9 > saved.size) return null
    val id = saved[offset] as? String ?: return null
    val unread = saved[offset + 1] as? Boolean ?: return null
    val reason = saved[offset + 2] as? String ?: return null
    val title = saved[offset + 3] as? String
    val subjectType = saved[offset + 4] as? String
    val repositoryId = saved[offset + 5] as? Long ?: return null
    val repositoryFullName = saved[offset + 6] as? String ?: return null
    val updatedAtMillis = saved[offset + 7] as? Long
    val subjectApiUrl = saved[offset + 8] as? String
    return GitHubNotification(
        id = id,
        unread = unread,
        reason = reason,
        title = title,
        subjectType = subjectType,
        repositoryId = repositoryId,
        repositoryFullName = repositoryFullName,
        updatedAt = updatedAtMillis?.let(Instant::ofEpochMilli),
        subjectApiUrl = subjectApiUrl,
    )
}

internal val AppRouteStackSaver: Saver<List<AppRoute>, Any> =
    listSaver(
        save = { stack ->
            buildList {
                stack.forEach { route ->
                    when (route) {
                        is AppRoute.RepositoryDetail -> {
                            add(ROUTE_REPO_DETAIL)
                            encodeRepository(route.repository)
                            add(route.isOffline)
                            add(route.backContentDescription)
                        }

                        is AppRoute.RepositoryActions -> {
                            add(ROUTE_REPO_ACTIONS)
                            encodeRepository(route.repository)
                            add(route.isOffline)
                        }

                        is AppRoute.RepositoryCreateIssue -> {
                            add(ROUTE_REPO_CREATE_ISSUE)
                            add(route.repositoryFullName)
                            add(route.isOffline)
                        }

                        is AppRoute.RepositoryWork -> {
                            add(ROUTE_REPO_WORK)
                            encodeRepository(route.repository)
                            add(route.isOffline)
                        }

                        is AppRoute.RepositoryCodeBrowser -> {
                            add(ROUTE_REPO_CODE)
                            add(route.owner)
                            add(route.name)
                            add(route.defaultBranch)
                            add(route.isOffline)
                        }

                        is AppRoute.RepositoryCommits -> {
                            add(ROUTE_REPO_COMMITS)
                            add(route.owner)
                            add(route.name)
                            add(route.defaultBranch)
                            add(route.isOffline)
                        }

                        is AppRoute.RepositoryCommitDetail -> {
                            add(ROUTE_REPO_COMMIT_DETAIL)
                            add(route.owner)
                            add(route.name)
                            add(route.sha)
                            add(route.isOffline)
                        }

                        is AppRoute.RepositoryReleases -> {
                            add(ROUTE_REPO_RELEASES)
                            encodeRepository(route.repository)
                            add(route.initialReleaseId)
                            add(route.initialReleaseFallbackMessage)
                        }

                        is AppRoute.IssueDetail -> {
                            add(ROUTE_ISSUE_DETAIL)
                            encodeIssue(route.issue)
                            add(route.isOffline)
                        }

                        is AppRoute.PullRequestDetail -> {
                            add(ROUTE_PR_DETAIL)
                            encodePullRequest(route.pullRequest)
                            add(route.isOffline)
                        }

                        is AppRoute.NotificationDetail -> {
                            add(ROUTE_NOTIFICATION_DETAIL)
                            encodeNotification(route.notification)
                            add(route.isOffline)
                        }
                    }
                }
            }
        },
        restore = { saved ->
            buildList {
                var index = 0
                while (index < saved.size) {
                    val type = saved[index] as? String ?: return@listSaver emptyList()
                    index++
                    when (type) {
                        ROUTE_REPO_DETAIL -> {
                            if (index + 15 > saved.size) return@listSaver emptyList()
                            val repo = decodeRepository(saved, index) ?: return@listSaver emptyList()
                            val isOffline = saved[index + 13] as? Boolean ?: false
                            val backDesc = saved[index + 14] as? String ?: "Voltar aos repositórios"
                            add(AppRoute.RepositoryDetail(repo, isOffline, backDesc))
                            index += 15
                        }

                        ROUTE_REPO_ACTIONS -> {
                            if (index + 14 > saved.size) return@listSaver emptyList()
                            val repo = decodeRepository(saved, index) ?: return@listSaver emptyList()
                            val isOffline = saved[index + 13] as? Boolean ?: return@listSaver emptyList()
                            add(AppRoute.RepositoryActions(repo, isOffline = isOffline))
                            index += 14
                        }

                        ROUTE_REPO_CREATE_ISSUE -> {
                            if (index + 2 > saved.size) return@listSaver emptyList()
                            val fullName = saved[index] as? String ?: return@listSaver emptyList()
                            val isOffline = saved[index + 1] as? Boolean ?: false
                            add(AppRoute.RepositoryCreateIssue(fullName, isOffline))
                            index += 2
                        }

                        ROUTE_REPO_WORK -> {
                            if (index + 14 > saved.size) return@listSaver emptyList()
                            val repo = decodeRepository(saved, index) ?: return@listSaver emptyList()
                            val isOffline = saved[index + 13] as? Boolean ?: false
                            add(AppRoute.RepositoryWork(repo, isOffline))
                            index += 14
                        }

                        ROUTE_REPO_CODE -> {
                            if (index + 4 > saved.size) return@listSaver emptyList()
                            val owner = saved[index] as? String ?: return@listSaver emptyList()
                            val name = saved[index + 1] as? String ?: return@listSaver emptyList()
                            val defaultBranch = saved[index + 2] as? String
                            val isOffline = saved[index + 3] as? Boolean ?: false
                            add(AppRoute.RepositoryCodeBrowser(owner, name, defaultBranch, isOffline))
                            index += 4
                        }

                        ROUTE_REPO_COMMITS -> {
                            if (index + COMMIT_ROUTE_FIELD_COUNT > saved.size) return@listSaver emptyList()
                            val owner = saved[index] as? String ?: return@listSaver emptyList()
                            val name = saved[index + 1] as? String ?: return@listSaver emptyList()
                            val defaultBranch = saved[index + 2] as? String
                            val isOffline = saved[index + 3] as? Boolean ?: false
                            add(AppRoute.RepositoryCommits(owner, name, defaultBranch, isOffline))
                            index += COMMIT_ROUTE_FIELD_COUNT
                        }

                        ROUTE_REPO_COMMIT_DETAIL -> {
                            if (index + COMMIT_ROUTE_FIELD_COUNT > saved.size) return@listSaver emptyList()
                            val owner = saved[index] as? String ?: return@listSaver emptyList()
                            val name = saved[index + 1] as? String ?: return@listSaver emptyList()
                            val sha = saved[index + 2] as? String ?: return@listSaver emptyList()
                            val isOffline = saved[index + 3] as? Boolean ?: false
                            add(AppRoute.RepositoryCommitDetail(owner, name, sha, isOffline))
                            index += COMMIT_ROUTE_FIELD_COUNT
                        }

                        ROUTE_REPO_RELEASES -> {
                            if (index + 15 > saved.size) return@listSaver emptyList()
                            val repo = decodeRepository(saved, index) ?: return@listSaver emptyList()
                            val releaseId = saved[index + 13] as? Long
                            val fallbackMessage = saved[index + 14] as? String
                            add(AppRoute.RepositoryReleases(repo, releaseId, fallbackMessage))
                            index += 15
                        }

                        ROUTE_ISSUE_DETAIL -> {
                            if (index + 9 > saved.size) return@listSaver emptyList()
                            val issue = decodeIssue(saved, index) ?: return@listSaver emptyList()
                            val isOffline = saved[index + 8] as? Boolean ?: false
                            add(AppRoute.IssueDetail(issue, isOffline))
                            index += 9
                        }

                        ROUTE_PR_DETAIL -> {
                            if (index + 8 > saved.size) return@listSaver emptyList()
                            val pr = decodePullRequest(saved, index) ?: return@listSaver emptyList()
                            val isOffline = saved[index + 7] as? Boolean ?: false
                            add(AppRoute.PullRequestDetail(pr, isOffline))
                            index += 8
                        }

                        ROUTE_NOTIFICATION_DETAIL -> {
                            if (index + 10 > saved.size) return@listSaver emptyList()
                            val notification = decodeNotification(saved, index) ?: return@listSaver emptyList()
                            val isOffline = saved[index + 9] as? Boolean ?: false
                            add(AppRoute.NotificationDetail(notification, isOffline))
                            index += 10
                        }

                        else -> {
                            return@listSaver emptyList()
                        }
                    }
                }
            }
        },
    )

internal val GitHubRepositorySaver: Saver<GitHubRepository?, Any> =
    listSaver(
        save = { repo ->
            if (repo == null) {
                emptyList()
            } else {
                listOf(
                    repo.id,
                    repo.name,
                    repo.fullName,
                    repo.owner,
                    repo.isPrivate,
                    repo.description,
                    repo.language,
                    repo.stars,
                    repo.pushedAt?.toEpochMilli(),
                    repo.archived,
                    repo.openIssues,
                    repo.sizeKb,
                    repo.confirmedEmpty,
                )
            }
        },
        restore = { saved ->
            if (saved.size < 13) return@listSaver null
            val id = saved[0] as? Long ?: return@listSaver null
            val name = saved[1] as? String ?: return@listSaver null
            val fullName = saved[2] as? String ?: return@listSaver null
            val owner = saved[3] as? String ?: return@listSaver null
            val isPrivate = saved[4] as? Boolean ?: return@listSaver null
            val description = saved[5] as? String
            val language = saved[6] as? String
            val stars = saved[7] as? Int ?: return@listSaver null
            val pushedAtMillis = saved[8] as? Long
            val archived = saved[9] as? Boolean ?: false
            val openIssues = saved[10] as? Int
            val sizeKb = saved[11] as? Long
            val confirmedEmpty = saved[12] as? Boolean ?: false
            GitHubRepository(
                id = id,
                name = name,
                fullName = fullName,
                owner = owner,
                isPrivate = isPrivate,
                description = description,
                language = language,
                stars = stars,
                pushedAt = pushedAtMillis?.let(Instant::ofEpochMilli),
                archived = archived,
                openIssues = openIssues,
                sizeKb = sizeKb,
                confirmedEmpty = confirmedEmpty,
            )
        },
    )

internal val GitHubIssueSaver: Saver<GitHubIssue?, Any> =
    listSaver(
        save = { issue ->
            if (issue == null) {
                emptyList()
            } else {
                listOf(
                    issue.number,
                    issue.title,
                    issue.state.name,
                    issue.repository,
                    issue.author,
                    ArrayList(issue.assignees),
                    ArrayList(issue.labels),
                    issue.updatedAt?.toEpochMilli(),
                )
            }
        },
        restore = { saved ->
            if (saved.size < 8) return@listSaver null
            val number = saved[0] as? Int ?: return@listSaver null
            val title = saved[1] as? String ?: return@listSaver null
            val stateName = saved[2] as? String ?: return@listSaver null
            val state = runCatching { GitHubIssueState.valueOf(stateName) }.getOrNull() ?: return@listSaver null
            val repository = saved[3] as? String ?: return@listSaver null
            val author = saved[4] as? String
            val assignees = (saved[5] as? List<*>)?.filterIsInstance<String>().orEmpty()
            val labels = (saved[6] as? List<*>)?.filterIsInstance<String>().orEmpty()
            val updatedAtMillis = saved[7] as? Long
            GitHubIssue(
                number = number,
                title = title,
                state = state,
                repository = repository,
                author = author,
                assignees = assignees,
                labels = labels,
                updatedAt = updatedAtMillis?.let(Instant::ofEpochMilli),
            )
        },
    )

internal val GitHubPullRequestSaver: Saver<GitHubPullRequest?, Any> =
    listSaver(
        save = { pr ->
            if (pr == null) {
                emptyList()
            } else {
                listOf(
                    pr.number,
                    pr.title,
                    pr.state.name,
                    pr.repository,
                    pr.author,
                    ArrayList(pr.labels),
                    pr.updatedAt?.toEpochMilli(),
                    pr.createdAt?.toEpochMilli(),
                )
            }
        },
        restore = { saved ->
            if (saved.size < 7) return@listSaver null
            val number = saved[0] as? Int ?: return@listSaver null
            val title = saved[1] as? String ?: return@listSaver null
            val stateName = saved[2] as? String ?: return@listSaver null
            val state = runCatching { GitHubPullRequestState.valueOf(stateName) }.getOrNull() ?: return@listSaver null
            val repository = saved[3] as? String ?: return@listSaver null
            val author = saved[4] as? String
            val labels = (saved[5] as? List<*>)?.filterIsInstance<String>().orEmpty()
            val updatedAtMillis = saved[6] as? Long
            GitHubPullRequest(
                number = number,
                title = title,
                state = state,
                repository = repository,
                author = author,
                labels = labels,
                updatedAt = updatedAtMillis?.let(Instant::ofEpochMilli),
                createdAt = (saved.getOrNull(7) as? Long)?.let(Instant::ofEpochMilli),
            )
        },
    )

internal val GitHubNotificationSaver: Saver<GitHubNotification?, Any> =
    listSaver(
        save = { notification ->
            if (notification == null) {
                emptyList()
            } else {
                listOf(
                    notification.id,
                    notification.unread,
                    notification.reason,
                    notification.title,
                    notification.subjectType,
                    notification.repositoryId,
                    notification.repositoryFullName,
                    notification.updatedAt?.toEpochMilli(),
                    notification.subjectApiUrl,
                )
            }
        },
        restore = { saved ->
            if (saved.size < 9) return@listSaver null
            val id = saved[0] as? String ?: return@listSaver null
            val unread = saved[1] as? Boolean ?: return@listSaver null
            val reason = saved[2] as? String ?: return@listSaver null
            val title = saved[3] as? String
            val subjectType = saved[4] as? String
            val repositoryId = saved[5] as? Long ?: return@listSaver null
            val repositoryFullName = saved[6] as? String ?: return@listSaver null
            val updatedAtMillis = saved[7] as? Long
            val subjectApiUrl = saved[8] as? String
            GitHubNotification(
                id = id,
                unread = unread,
                reason = reason,
                title = title,
                subjectType = subjectType,
                repositoryId = repositoryId,
                repositoryFullName = repositoryFullName,
                updatedAt = updatedAtMillis?.let(Instant::ofEpochMilli),
                subjectApiUrl = subjectApiUrl,
            )
        },
    )

internal val GitHubWorkflowSaver: Saver<GitHubWorkflow?, Any> =
    listSaver(
        save = { workflow ->
            if (workflow == null) {
                emptyList()
            } else {
                listOf(workflow.id, workflow.name, workflow.path, workflow.state)
            }
        },
        restore = { saved ->
            if (saved.size < 4) return@listSaver null
            val id = saved[0] as? Long ?: return@listSaver null
            val name = saved[1] as? String ?: return@listSaver null
            val path = saved[2] as? String ?: return@listSaver null
            val state = saved[3] as? String ?: return@listSaver null
            GitHubWorkflow(id = id, name = name, path = path, state = state)
        },
    )

internal val GitHubWorkflowRunSaver: Saver<GitHubWorkflowRun?, Any> =
    listSaver(
        save = { run ->
            if (run == null) {
                emptyList()
            } else {
                listOf(
                    run.id,
                    run.workflowId,
                    run.workflowName,
                    run.runNumber,
                    run.event,
                    run.status,
                    run.conclusion,
                    run.branch,
                    run.createdAt?.toEpochMilli(),
                )
            }
        },
        restore = { saved ->
            if (saved.size < 9) return@listSaver null
            val id = saved[0] as? Long ?: return@listSaver null
            val workflowId = saved[1] as? Long ?: return@listSaver null
            val workflowName = saved[2] as? String
            val runNumber = saved[3] as? Long ?: return@listSaver null
            val event = saved[4] as? String ?: return@listSaver null
            val status = saved[5] as? String ?: return@listSaver null
            val conclusion = saved[6] as? String
            val branch = saved[7] as? String
            val createdAtMillis = saved[8] as? Long
            GitHubWorkflowRun(
                id = id,
                workflowId = workflowId,
                workflowName = workflowName,
                runNumber = runNumber,
                event = event,
                status = status,
                conclusion = conclusion,
                branch = branch,
                createdAt = createdAtMillis?.let(Instant::ofEpochMilli),
            )
        },
    )

internal val GitHubActionJobSaver: Saver<GitHubActionJob?, Any> =
    listSaver(
        save = { job ->
            if (job == null) {
                emptyList()
            } else {
                listOf(job.id, job.runId, job.name, job.status, job.conclusion)
            }
        },
        restore = { saved ->
            if (saved.size < 5) return@listSaver null
            val id = saved[0] as? Long ?: return@listSaver null
            val runId = saved[1] as? Long ?: return@listSaver null
            val name = saved[2] as? String ?: return@listSaver null
            val status = saved[3] as? String ?: return@listSaver null
            val conclusion = saved[4] as? String
            GitHubActionJob(
                id = id,
                runId = runId,
                name = name,
                status = status,
                conclusion = conclusion,
            )
        },
    )

@Composable
internal fun ClearRecentRepositoriesConfirmationDialog(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Limpar histórico?") },
        text = { Text("Deseja limpar o histórico de repositórios visitados recentemente?") },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("confirm_clear_recent_repositories_button"),
            ) {
                Text("Limpar histórico")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dismiss_clear_recent_repositories_button"),
            ) {
                Text("Cancelar")
            }
        },
    )
}
