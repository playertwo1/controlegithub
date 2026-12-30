package com.playertwo.controlegithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** O que o usuário viu e aprovou. Qualquer diferença na releitura cancela o envio. */
internal data class QueueApproval(
    val pullRequest: GitHubPullRequest,
    val snapshot: MergeReadinessSnapshot,
    val method: PullRequestMergeMethod,
)

internal sealed interface QueueMergeOutcome {
    /** Só depois de o GitHub responder `merged`. */
    data object Merged : QueueMergeOutcome

    /** Nada foi integrado; para tentar de novo é preciso reler a fila e aprovar outra vez. */
    data class Stopped(
        val message: String,
        val error: GitHubHttpError? = null,
    ) : QueueMergeOutcome

    /** O pedido pode ter chegado ao GitHub: só uma nova consulta diz o que aconteceu. */
    data object Unconfirmed : QueueMergeOutcome
}

private const val STILL_OPEN_MESSAGE =
    "O GitHub informou que o PR não foi integrado. Confira a fila e aprove de novo."

private const val APPROVE_AGAIN_MESSAGE = "Para tentar de novo, reveja a fila e aprove outra vez."

/** Respostas em que o GitHub recusou o pedido. Fora delas, o resultado é incerto. */
@Suppress("MagicNumber")
private val refusedStatus = setOf(401, 403, 404, 405, 409, 422, 429)

/** Único ponto da fila que escreve no GitHub. Relê tudo antes de enviar e nunca envia duas vezes sozinho. */
internal class QueueMerger(
    private val client: GitHubHttpClient,
    private val loader: MergeReadinessLoader,
    private val session: GitHubSession,
    private val confirmDelayMillis: Long = 2_000,
) {
    /** [isStillWanted] é consultado logo antes do envio: sair do painel ou da conta durante a releitura desiste. */
    suspend fun integrate(
        approval: QueueApproval,
        isStillWanted: () -> Boolean = { true },
    ): QueueMergeOutcome {
        val pullRequest = approval.pullRequest
        val login = session.user.login
        val current = loader.load(login, session.accessToken, pullRequest.repository, pullRequest.number)
        return when (current) {
            is MergeReadinessResult.Failed -> {
                val message = "Nada foi enviado: não foi possível reler o PR. ${current.error.userMessage}"
                QueueMergeOutcome.Stopped(message, current.error)
            }

            is MergeReadinessResult.Loaded -> {
                val change =
                    changeSince(approval, current.snapshot)
                        ?: "a tela foi fechada antes do envio. Aprove de novo.".takeUnless { isStillWanted() }
                change?.let { QueueMergeOutcome.Stopped("Nada foi enviado: $it") } ?: send(approval)
            }
        }
    }

    private fun changeSince(
        approval: QueueApproval,
        current: MergeReadinessSnapshot,
    ): String? {
        val automation = current.automation
        return when {
            current.headSha != approval.snapshot.headSha -> "chegou um commit novo. Reveja e aprove de novo."
            current.baseBranch != approval.snapshot.baseBranch -> "o destino mudou para ${current.baseBranch}."
            automation != null -> automation.message
            !current.verdict.isReady -> current.verdict.main?.message ?: "o PR não está mais pronto."
            else -> null
        }
    }

    private suspend fun send(approval: QueueApproval): QueueMergeOutcome {
        val pullRequest = approval.pullRequest
        val request =
            PullRequestMergeRequest(
                repository = pullRequest.repository,
                pullNumber = pullRequest.number,
                mergeMethod = approval.method,
                headSha = approval.snapshot.headSha,
            )
        return when (
            val result = withContext(Dispatchers.IO) { mergePullRequest(client, session.accessToken, request) }
        ) {
            is MergePullRequestResult.Success -> {
                QueueMergeOutcome.Merged
            }

            is MergePullRequestResult.Failure -> {
                val refused = result.statusCode in refusedStatus || result.error == GitHubHttpError.RATE_LIMITED
                if (refused) {
                    val message = mergePullRequestErrorMessage(result.error, result.statusCode)
                    QueueMergeOutcome.Stopped("$message $APPROVE_AGAIN_MESSAGE", result.error)
                } else {
                    confirm(pullRequest)
                }
            }

            MergePullRequestResult.MissingHeadSha, MergePullRequestResult.Offline -> {
                QueueMergeOutcome.Stopped("Nada foi enviado: falta o commit ou a conexão.")
            }
        }
    }

    /** Pergunta ao GitHub o que aconteceu. Espera e repete uma vez, porque o merge pode estar terminando. */
    suspend fun confirm(pullRequest: GitHubPullRequest): QueueMergeOutcome {
        val first = isMerged(pullRequest)
        val merged =
            if (first == true) {
                true
            } else {
                delay(confirmDelayMillis)
                isMerged(pullRequest)
            }
        return when (merged) {
            true -> QueueMergeOutcome.Merged
            false -> QueueMergeOutcome.Stopped(STILL_OPEN_MESSAGE)
            null -> QueueMergeOutcome.Unconfirmed
        }
    }

    private suspend fun isMerged(pullRequest: GitHubPullRequest): Boolean? {
        val path = GitHubPullRequestLoader.detailPath(pullRequest)
        val response = client.get(path, session.accessToken).await() as? GitHubHttpResult.Success ?: return null
        return try {
            JSONObject(response.body).opt("merged") as? Boolean
        } catch (_: JSONException) {
            null
        }
    }

    /** Traz a base para a branch do PR com um commit de merge. Nulo quando o GitHub aceitou o pedido. */
    suspend fun updateBranch(
        pullRequest: GitHubPullRequest,
        headSha: String,
    ): QueueMergeOutcome.Stopped? {
        val path = "${GitHubPullRequestLoader.detailPath(pullRequest)}/update-branch"
        val body = JSONObject().put("expected_head_sha", headSha).toString()
        return when (val response = client.put(path, session.accessToken, body).await()) {
            is GitHubHttpResult.Success -> {
                null
            }

            is GitHubHttpResult.Failure -> {
                val message =
                    when (response.statusCode.takeUnless { response.error == GitHubHttpError.RATE_LIMITED }) {
                        HTTP_FORBIDDEN -> "Você não tem permissão para atualizar a branch deste PR."
                        HTTP_UNPROCESSABLE -> "O GitHub recusou: a branch mudou, tem conflito ou já está em dia."
                        else -> "Não foi possível confirmar a atualização da branch. ${response.error.userMessage}"
                    }
                QueueMergeOutcome.Stopped(message, response.error)
            }
        }
    }

    private companion object {
        const val HTTP_FORBIDDEN = 403
        const val HTTP_UNPROCESSABLE = 422
    }
}
