package com.playertwo.controlegithub.worker

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

internal enum class WorkerErrorCode(
    val code: String,
    val fatalInLoop: Boolean,
    val safeMessage: String,
) {
    INVALID_ARGS(
        code = "invalid_args",
        fatalInLoop = true,
        safeMessage = "Uso: token salvar | token apagar | observar [--uma-vez] | fila",
    ),
    INSTANCE_ALREADY_RUNNING(
        code = "instance_locked",
        fatalInLoop = true,
        safeMessage = "Já existe uma instância observadora ativa.",
    ),
    INVALID_CONFIG(
        code = "invalid_config",
        fatalInLoop = true,
        safeMessage = "Configuração inválida em config.json.",
    ),
    MISSING_CONSOLE(
        code = "missing_console",
        fatalInLoop = true,
        safeMessage = "Não há console seguro; o token não foi lido.",
    ),
    EMPTY_TOKEN(
        code = "empty_token",
        fatalInLoop = true,
        safeMessage = "Token vazio.",
    ),
    VAULT_UNAVAILABLE(
        code = "vault_unavailable",
        fatalInLoop = true,
        safeMessage = "Gerenciador de Credenciais disponível apenas no Windows.",
    ),
    VAULT_MISSING_TOKEN(
        code = "missing_token",
        fatalInLoop = true,
        safeMessage = "Token ausente no Gerenciador de Credenciais do Windows.",
    ),
    VAULT_WRITE_FAILED(
        code = "vault_write_failed",
        fatalInLoop = true,
        safeMessage = "Falha ao salvar no Gerenciador de Credenciais do Windows.",
    ),
    UNAUTHORIZED(
        code = "http_401",
        fatalInLoop = true,
        safeMessage = "Token não autorizado (HTTP 401).",
    ),
    FORBIDDEN(
        code = "http_403",
        fatalInLoop = false,
        safeMessage = "Permissão negada ou acesso restrito (HTTP 403).",
    ),
    RATE_LIMITED(
        code = "rate_limited",
        fatalInLoop = false,
        safeMessage = "Limite de requisições do GitHub atingido.",
    ),
    HTTP_ERROR(
        code = "http_error",
        fatalInLoop = false,
        safeMessage = "Falha HTTP ao consultar o GitHub.",
    ),
    NETWORK_ERROR(
        code = "network_error",
        fatalInLoop = false,
        safeMessage = "Falha de conexão ou tempo limite ao consultar o GitHub.",
    ),
    REPO_NOT_PUBLIC(
        code = "repo_not_public",
        fatalInLoop = false,
        safeMessage = "Repositório não público ou sem permissão.",
    ),
    INCOMPLETE_READING(
        code = "incomplete_reading",
        fatalInLoop = false,
        safeMessage = "Leitura incompleta; a última fila completa foi preservada.",
    ),
    INVALID_RESPONSE(
        code = "invalid_response",
        fatalInLoop = false,
        safeMessage = "Resposta inesperada ou inválida do GitHub.",
    ),
    UNSAFE_REQUEST(
        code = "unsafe_request",
        fatalInLoop = false,
        safeMessage = "Requisição recusada pela barreira de segurança.",
    ),
}

internal class WorkerException(
    val errorCode: WorkerErrorCode,
    val detailCode: String? = null,
    val retryAtMillis: Long? = null,
    cause: Throwable? = null,
) : RuntimeException(errorCode.safeMessage, cause) {
    fun formatSafeMessage(): String {
        val codeTag = detailCode ?: errorCode.code
        val retryPart = retryAtMillis?.let { " Próxima tentativa em ${Instant.ofEpochMilli(it)}." }.orEmpty()
        return "[$codeTag] ${errorCode.safeMessage}$retryPart"
    }
}

internal fun workerGuard(
    condition: Boolean,
    errorCode: WorkerErrorCode = WorkerErrorCode.UNSAFE_REQUEST,
    detailCode: String? = null,
    retryAtMillis: Long? = null,
) {
    if (!condition) {
        throw WorkerException(errorCode = errorCode, detailCode = detailCode, retryAtMillis = retryAtMillis)
    }
}

internal fun failIfHardHttpError(response: HttpResult) {
    val status = response.status
    val isRateLimitOrServer =
        status == HTTP_UNAUTHORIZED ||
            status == HTTP_TOO_MANY_REQUESTS ||
            status >= HTTP_SERVER_ERROR_MIN ||
            (status == HTTP_FORBIDDEN && response.retryAtMillis != null)
    if (isRateLimitOrServer) requireOk(response)
}

internal fun requireOk(response: HttpResult) {
    if (response.status == HTTP_OK) return
    val exception =
        when (response.status) {
            HTTP_UNAUTHORIZED -> {
                WorkerException(WorkerErrorCode.UNAUTHORIZED)
            }

            HTTP_FORBIDDEN -> {
                val code =
                    if (response.retryAtMillis != null) {
                        WorkerErrorCode.RATE_LIMITED
                    } else {
                        WorkerErrorCode.FORBIDDEN
                    }
                WorkerException(code, detailCode = "http_403", retryAtMillis = response.retryAtMillis)
            }

            HTTP_TOO_MANY_REQUESTS -> {
                WorkerException(
                    WorkerErrorCode.RATE_LIMITED,
                    detailCode = "http_429",
                    retryAtMillis = response.retryAtMillis,
                )
            }

            else -> {
                WorkerException(
                    WorkerErrorCode.HTTP_ERROR,
                    detailCode = "http_${response.status}",
                    retryAtMillis = response.retryAtMillis,
                )
            }
        }
    throw exception
}

internal fun parseJsonObject(body: String): JSONObject =
    try {
        JSONObject(body)
    } catch (error: JSONException) {
        throw WorkerException(WorkerErrorCode.INVALID_RESPONSE, cause = error)
    }

internal fun parseJsonArray(body: String): JSONArray =
    try {
        JSONArray(body)
    } catch (error: JSONException) {
        throw WorkerException(WorkerErrorCode.INVALID_RESPONSE, cause = error)
    }
