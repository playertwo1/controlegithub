package com.playertwo.controlegithub

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import java.time.Instant

internal val MarkdownRouteStackSaver: Saver<List<GitHubMarkdownDestination>, Any> =
    listSaver(
        save = { stack ->
            buildList(stack.size * 4) {
                stack.forEach { destination ->
                    when (destination) {
                        is GitHubMarkdownDestination.Repository -> {
                            add("R")
                            add(destination.owner)
                            add(destination.repository)
                            add(-1)
                        }

                        is GitHubMarkdownDestination.Issue -> {
                            add("I")
                            add(destination.owner)
                            add(destination.repository)
                            add(destination.number)
                        }

                        is GitHubMarkdownDestination.PullRequest -> {
                            add("P")
                            add(destination.owner)
                            add(destination.repository)
                            add(destination.number)
                        }
                    }
                }
            }
        },
        restore = { saved ->
            if (saved.size % 4 != 0) return@listSaver emptyList()
            buildList(saved.size / 4) {
                var index = 0
                while (index + 3 < saved.size) {
                    val type = saved[index] as? String
                    val owner = saved[index + 1] as? String
                    val repository = saved[index + 2] as? String
                    val number = saved[index + 3] as? Int
                    if (type != null && owner != null && repository != null && number != null) {
                        when (type) {
                            "R" -> add(GitHubMarkdownDestination.Repository(owner, repository))
                            "I" -> add(GitHubMarkdownDestination.Issue(owner, repository, number))
                            "P" -> add(GitHubMarkdownDestination.PullRequest(owner, repository, number))
                        }
                    }
                    index += 4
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
