package com.playertwo.controlegithub

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.format.DateTimeParseException

private const val ACTIONS_HTTP_CREATED = 201
private const val ACTIONS_HTTP_ACCEPTED = 202
private const val ACTIONS_HTTP_NO_CONTENT = 204
private const val ACTIONS_HTTP_UNAUTHORIZED = 401
private const val ACTIONS_HTTP_FORBIDDEN = 403
private const val ACTIONS_HTTP_NOT_FOUND = 404
private const val ACTIONS_HTTP_CONFLICT = 409
private const val ACTIONS_HTTP_UNPROCESSABLE_ENTITY = 422

private val ACTIVE_WORKFLOW_RUN_STATUSES = setOf("queued", "requested", "waiting", "pending", "in_progress")
private val RERUN_FAILED_CONCLUSIONS = setOf("failure", "timed_out", "cancelled")

internal enum class GitHubWorkflowRunAction {
    RERUN_FAILED_JOBS,
    RERUN_ALL_JOBS,
    CANCEL,
}

internal sealed interface GitHubActionRunMutationResult {
    data class Success(
        val statusCode: Int,
    ) : GitHubActionRunMutationResult

    data object Offline : GitHubActionRunMutationResult

    data class Failure(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubActionRunMutationResult
}

internal sealed interface GitHubWorkflowRunResult {
    data class Loaded(
        val run: GitHubWorkflowRun,
    ) : GitHubWorkflowRunResult

    data class Failed(
        val error: GitHubHttpError,
        val statusCode: Int? = null,
        val retryAtEpochMillis: Long? = null,
    ) : GitHubWorkflowRunResult
}

internal data class GitHubWorkflow(
    val id: Long,
    val name: String,
    val path: String,
    val state: String,
)

internal data class GitHubWorkflowRun(
    val id: Long,
    val workflowId: Long,
    val workflowName: String?,
    val runNumber: Long,
    val event: String,
    val status: String,
    val conclusion: String?,
    val branch: String?,
    val createdAt: Instant?,
)

internal data class GitHubActionJob(
    val id: Long,
    val runId: Long,
    val name: String,
    val status: String,
    val conclusion: String?,
)

internal fun parseGitHubWorkflows(json: String): List<GitHubWorkflow> =
    parseActionsCollection(json, "workflows") { item ->
        GitHubWorkflow(
            id = item.requiredPositiveLong("id"),
            name = item.requiredSafeText("name"),
            path = item.requiredSafeText("path"),
            state = item.requiredSafeCode("state"),
        )
    }

internal fun parseGitHubWorkflowRuns(json: String): List<GitHubWorkflowRun> {
    val mapper = ::parseGitHubWorkflowRunObject
    return parseActionsCollection(json, "workflow_runs", mapper)
}

internal fun parseGitHubWorkflowRun(json: String): GitHubWorkflowRun = parseGitHubWorkflowRunObject(JSONObject(json))

private fun parseGitHubWorkflowRunObject(item: JSONObject): GitHubWorkflowRun {
    val createdAt =
        item.optionalSafeText("created_at")?.let { value ->
            try {
                Instant.parse(value)
            } catch (_: DateTimeParseException) {
                null
            }
        }
    return GitHubWorkflowRun(
        id = item.requiredPositiveLong("id"),
        workflowId = item.requiredPositiveLong("workflow_id"),
        workflowName = item.optionalSafeText("name"),
        runNumber = item.requiredPositiveLong("run_number"),
        event = item.requiredSafeCode("event"),
        status = item.requiredSafeCode("status"),
        conclusion = item.optionalSafeCode("conclusion"),
        branch = item.optionalSafeText("head_branch"),
        createdAt = createdAt,
    )
}

internal fun parseGitHubActionJobs(json: String): List<GitHubActionJob> =
    parseActionsCollection(json, "jobs") { item ->
        GitHubActionJob(
            id = item.requiredPositiveLong("id"),
            runId = item.requiredPositiveLong("run_id"),
            name = item.requiredSafeText("name"),
            status = item.requiredSafeCode("status"),
            conclusion = item.optionalSafeCode("conclusion"),
        )
    }

private inline fun <T> parseActionsCollection(
    json: String,
    key: String,
    map: (JSONObject) -> T,
): List<T> {
    val items =
        JSONObject(json).opt(key) as? JSONArray
            ?: throw IOException("Resposta de Actions inválida")
    return List(items.length()) { index -> map(items.getJSONObject(index)) }
}

private fun JSONObject.requiredPositiveLong(key: String): Long = optionalPositiveLong(key) ?: throw IOException("Resposta de Actions inválida")

private fun JSONObject.optionalPositiveLong(key: String): Long? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> {
            null
        }

        is Number -> {
            value.toLong().takeIf { it > 0 && value.toDouble() == it.toDouble() }
                ?: throw IOException("Resposta de Actions inválida")
        }

        else -> {
            throw IOException("Resposta de Actions inválida")
        }
    }

private fun JSONObject.requiredSafeText(key: String): String =
    optionalSafeText(key)?.takeIf(String::isNotBlank)
        ?: throw IOException("Resposta de Actions inválida")

private fun JSONObject.optionalSafeText(key: String): String? =
    when (val value = opt(key)) {
        null, JSONObject.NULL -> {
            null
        }

        is String -> {
            value
                .filterNot(Char::isISOControl)
                .trim()
                .take(200)
                .takeIf(String::isNotEmpty)
        }

        else -> {
            throw IOException("Resposta de Actions inválida")
        }
    }

private fun JSONObject.requiredSafeCode(key: String): String =
    optionalSafeCode(key)?.takeIf(String::isNotBlank)
        ?: throw IOException("Resposta de Actions inválida")

private fun JSONObject.optionalSafeCode(key: String): String? =
    optionalSafeText(key)?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,80}")) }
        ?: if (isNull(key)) null else throw IOException("Resposta de Actions inválida")

internal class GitHubActionsRepository(
    private val client: GitHubHttpClient,
    private val accessToken: String,
    private val repository: GitHubRepository,
) {
    fun workflows(): GitHubPaginator<GitHubWorkflow> =
        pager(
            "${actionsRepositoryRoute(repository)}/actions/workflows?per_page=50",
            ::parseGitHubWorkflows,
            { it.id.toString() },
        )

    fun runs(workflowId: Long? = null): GitHubPaginator<GitHubWorkflowRun> {
        require(workflowId == null || workflowId > 0)
        val route =
            if (workflowId == null) {
                "${actionsRepositoryRoute(repository)}/actions/runs"
            } else {
                "${actionsRepositoryRoute(repository)}/actions/workflows/$workflowId/runs"
            }
        val decode: (String) -> List<GitHubWorkflowRun> = { json ->
            parseGitHubWorkflowRuns(json).also { runs ->
                require(workflowId == null || runs.all { it.workflowId == workflowId })
            }
        }
        return pager("$route?per_page=50", decode, { it.id.toString() })
    }

    fun jobs(runId: Long): GitHubPaginator<GitHubActionJob> {
        require(runId > 0)
        return pager(
            "${actionsRepositoryRoute(repository)}/actions/runs/$runId/jobs?filter=latest&per_page=50",
            { json -> parseGitHubActionJobs(json).also { jobs -> require(jobs.all { it.runId == runId }) } },
            { it.id.toString() },
        )
    }

    fun getRun(runId: Long): GitHubWorkflowRunResult {
        require(runId > 0)
        val path = "${actionsRepositoryRoute(repository)}/actions/runs/$runId"
        return when (val result = client.get(path, accessToken = accessToken).execute()) {
            is GitHubHttpResult.Success -> {
                try {
                    val run = parseGitHubWorkflowRun(result.body)
                    require(run.id == runId)
                    GitHubWorkflowRunResult.Loaded(run)
                } catch (_: IOException) {
                    GitHubWorkflowRunResult.Failed(GitHubHttpError.UNEXPECTED, result.statusCode)
                } catch (_: JSONException) {
                    GitHubWorkflowRunResult.Failed(GitHubHttpError.UNEXPECTED, result.statusCode)
                } catch (_: IllegalArgumentException) {
                    GitHubWorkflowRunResult.Failed(GitHubHttpError.UNEXPECTED, result.statusCode)
                }
            }

            is GitHubHttpResult.Failure -> {
                GitHubWorkflowRunResult.Failed(result.error, result.statusCode, result.retryAtEpochMillis)
            }
        }
    }

    fun rerunFailedJobs(
        runId: Long,
        isOffline: Boolean = false,
    ): GitHubActionRunMutationResult = mutateRun(runId, "rerun-failed-jobs", isOffline)

    fun rerunAllJobs(
        runId: Long,
        isOffline: Boolean = false,
    ): GitHubActionRunMutationResult = mutateRun(runId, "rerun", isOffline)

    fun cancelRun(
        runId: Long,
        isOffline: Boolean = false,
    ): GitHubActionRunMutationResult = mutateRun(runId, "cancel", isOffline)

    fun dispatchWorkflow(
        workflowId: Long,
        ref: String,
        inputs: Map<String, String> = emptyMap(),
        isOffline: Boolean = false,
    ): GitHubActionRunMutationResult {
        require(workflowId > 0)
        val trimmedRef = ref.trim()
        require(trimmedRef.isNotEmpty())
        if (isOffline) return GitHubActionRunMutationResult.Offline
        val path = "${actionsRepositoryRoute(repository)}/actions/workflows/$workflowId/dispatches"
        val json = JSONObject().put("ref", trimmedRef)
        if (inputs.isNotEmpty()) {
            val inputsJson = JSONObject()
            inputs.forEach { (key, value) ->
                if (key.isNotBlank()) inputsJson.put(key.trim(), value)
            }
            if (inputsJson.length() > 0) {
                json.put("inputs", inputsJson)
            }
        }
        val payload = json.toString()
        return when (val result = client.post(path, accessToken = accessToken, jsonBody = payload).execute()) {
            is GitHubHttpResult.Success -> {
                if (
                    result.statusCode == ACTIONS_HTTP_NO_CONTENT ||
                    result.statusCode == ACTIONS_HTTP_CREATED ||
                    result.statusCode == ACTIONS_HTTP_ACCEPTED
                ) {
                    GitHubActionRunMutationResult.Success(result.statusCode)
                } else {
                    GitHubActionRunMutationResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
                }
            }

            is GitHubHttpResult.Failure -> {
                GitHubActionRunMutationResult.Failure(result.error, result.statusCode, result.retryAtEpochMillis)
            }
        }
    }

    private fun mutateRun(
        runId: Long,
        actionSuffix: String,
        isOffline: Boolean,
    ): GitHubActionRunMutationResult {
        require(runId > 0)
        if (isOffline) return GitHubActionRunMutationResult.Offline
        val path = "${actionsRepositoryRoute(repository)}/actions/runs/$runId/$actionSuffix"
        return when (val result = client.post(path, accessToken = accessToken).execute()) {
            is GitHubHttpResult.Success -> {
                if (result.statusCode == ACTIONS_HTTP_CREATED || result.statusCode == ACTIONS_HTTP_ACCEPTED) {
                    GitHubActionRunMutationResult.Success(result.statusCode)
                } else {
                    GitHubActionRunMutationResult.Failure(GitHubHttpError.UNEXPECTED, result.statusCode)
                }
            }

            is GitHubHttpResult.Failure -> {
                GitHubActionRunMutationResult.Failure(result.error, result.statusCode, result.retryAtEpochMillis)
            }
        }
    }

    private fun <T> pager(
        path: String,
        decode: (String) -> List<T>,
        key: (T) -> String,
    ) = GitHubPaginator(client, path, accessToken, decode, key)
}

private fun actionsRepositoryRoute(repository: GitHubRepository): String {
    val owner = encodeActionsPathSegment(repository.owner)
    val name = encodeActionsPathSegment(repository.name)
    return "/repos/$owner/$name"
}

private fun encodeActionsPathSegment(value: String): String {
    val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    return encoded.replace("+", "%20")
}

internal const val WORKFLOW_RUN_MUTATION_OFFLINE_MESSAGE =
    "Modo offline: conecte-se à internet para gerenciar execuções do GitHub Actions."

internal const val WORKFLOW_DISPATCH_OFFLINE_MESSAGE =
    "Modo offline: conecte-se à internet para executar workflows do GitHub Actions."

internal fun canDispatchWorkflow(workflow: GitHubWorkflow): Boolean = workflow.state.equals("active", ignoreCase = true)

internal fun canDispatchWorkflow(
    workflow: GitHubWorkflow,
    inspection: WorkflowDispatchInspection,
): Boolean =
    canDispatchWorkflow(workflow) &&
        (inspection is WorkflowDispatchInspection.Supported || inspection is WorkflowDispatchInspection.Unavailable)

internal fun workflowDispatchSuccessMessage(ref: String): String = "Execução do workflow solicitada em $ref."

internal fun workflowDispatchErrorMessage(
    error: GitHubHttpError,
    statusCode: Int?,
): String {
    if (error == GitHubHttpError.RATE_LIMITED) return error.userMessage
    return when (statusCode) {
        ACTIONS_HTTP_UNAUTHORIZED -> {
            GitHubHttpError.UNAUTHORIZED.userMessage
        }

        ACTIONS_HTTP_FORBIDDEN -> {
            "Você não tem permissão para executar workflows do GitHub Actions neste repositório."
        }

        ACTIONS_HTTP_NOT_FOUND -> {
            "Workflow ou referência não encontrados neste repositório."
        }

        ACTIONS_HTTP_UNPROCESSABLE_ENTITY -> {
            "Este workflow não aceita execução manual (workflow_dispatch) ou exige parâmetros de entrada."
        }

        else -> {
            error.userMessage
        }
    }
}

internal fun canCancelWorkflowRun(run: GitHubWorkflowRun): Boolean {
    val normalizedStatus = run.status.lowercase()
    return normalizedStatus in ACTIVE_WORKFLOW_RUN_STATUSES
}

internal fun canRerunAllJobs(run: GitHubWorkflowRun): Boolean = run.status.equals("completed", ignoreCase = true)

internal fun canRerunFailedJobs(run: GitHubWorkflowRun): Boolean {
    val conclusion = run.conclusion?.lowercase()
    return canRerunAllJobs(run) && conclusion in RERUN_FAILED_CONCLUSIONS
}

internal fun availableWorkflowRunActions(run: GitHubWorkflowRun): List<GitHubWorkflowRunAction> =
    when {
        canCancelWorkflowRun(run) -> {
            listOf(GitHubWorkflowRunAction.CANCEL)
        }

        canRerunFailedJobs(run) -> {
            listOf(GitHubWorkflowRunAction.RERUN_FAILED_JOBS, GitHubWorkflowRunAction.RERUN_ALL_JOBS)
        }

        canRerunAllJobs(run) -> {
            listOf(GitHubWorkflowRunAction.RERUN_ALL_JOBS)
        }

        else -> {
            emptyList()
        }
    }

internal fun workflowRunMutationSuccessMessage(action: GitHubWorkflowRunAction): String =
    when (action) {
        GitHubWorkflowRunAction.RERUN_FAILED_JOBS -> "Reexecução dos jobs com falha solicitada."
        GitHubWorkflowRunAction.RERUN_ALL_JOBS -> "Reexecução de todos os jobs solicitada."
        GitHubWorkflowRunAction.CANCEL -> "Cancelamento da execução solicitado."
    }

internal fun workflowRunMutationErrorMessage(
    action: GitHubWorkflowRunAction,
    error: GitHubHttpError,
    statusCode: Int?,
): String {
    if (error == GitHubHttpError.RATE_LIMITED) return error.userMessage
    return when (statusCode) {
        ACTIONS_HTTP_UNAUTHORIZED -> {
            GitHubHttpError.UNAUTHORIZED.userMessage
        }

        ACTIONS_HTTP_FORBIDDEN -> {
            "Você não tem permissão para gerenciar execuções do GitHub Actions neste repositório."
        }

        ACTIONS_HTTP_NOT_FOUND -> {
            "Esta execução não foi encontrada ou não está disponível para sua conta."
        }

        ACTIONS_HTTP_CONFLICT -> {
            when (action) {
                GitHubWorkflowRunAction.CANCEL -> {
                    "Não foi possível cancelar esta execução porque ela já foi concluída " +
                        "ou não pode ser interrompida no estado atual."
                }

                GitHubWorkflowRunAction.RERUN_FAILED_JOBS -> {
                    "Não foi possível reexecutar os jobs com falha no estado atual desta execução."
                }

                GitHubWorkflowRunAction.RERUN_ALL_JOBS -> {
                    "Não foi possível reexecutar esta execução no estado atual."
                }
            }
        }

        else -> {
            error.userMessage
        }
    }
}

internal fun workflowEventLabel(event: String): String =
    when (event.lowercase()) {
        "push" -> "Push"
        "pull_request" -> "Pull request"
        "pull_request_target" -> "Pull request (destino)"
        "workflow_dispatch" -> "Execução manual"
        "workflow_call" -> "Chamada de workflow"
        "workflow_run" -> "Após outro workflow"
        "schedule" -> "Agendado"
        "release" -> "Release"
        "issues" -> "Issue"
        "issue_comment" -> "Comentário em issue"
        "pull_request_review" -> "Revisão de pull request"
        "merge_group" -> "Fila de merge"
        "repository_dispatch" -> "Disparo externo"
        "create" -> "Criação de branch ou tag"
        "delete" -> "Remoção de branch ou tag"
        "deployment", "deployment_status" -> "Implantação"
        else -> "Outro evento"
    }

internal fun workflowStateLabel(state: String): String =
    when (state.lowercase()) {
        "active" -> "Ativo"
        "disabled_manually" -> "Desativado manualmente"
        "disabled_inactivity" -> "Desativado por inatividade"
        else -> "Estado desconhecido"
    }

internal fun workflowRunStatusLabel(status: String): String =
    when (status.lowercase()) {
        "queued", "requested", "waiting", "pending" -> "Na fila"
        "in_progress" -> "Em andamento"
        "cancelling" -> "Cancelando"
        "completed" -> "Concluída"
        else -> "Estado desconhecido"
    }

internal fun workflowConclusionLabel(
    conclusion: String?,
    status: String? = null,
): String =
    when (conclusion?.lowercase()) {
        null -> if (status.equals("completed", ignoreCase = true)) "Conclusão não informada" else "Aguardando conclusão"
        "success" -> "Sucesso"
        "failure" -> "Falhou"
        "neutral" -> "Neutro"
        "cancelled" -> "Cancelada"
        "skipped" -> "Ignorada"
        "timed_out" -> "Tempo esgotado"
        "action_required" -> "Ação necessária"
        "stale" -> "Desatualizada"
        "startup_failure" -> "Falha ao iniciar"
        else -> "Conclusão desconhecida"
    }

internal fun actionJobStatusLabel(status: String): String =
    when (status.lowercase()) {
        "queued", "waiting", "pending" -> "Na fila"
        "in_progress" -> "Em andamento"
        "completed" -> "Concluído"
        else -> "Estado desconhecido"
    }
