package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.net.HttpURLConnection

internal enum class SignInFailure { DENIED, EXPIRED, INVALID_PROFILE, FAILED }

internal class SignInException(
    val reason: SignInFailure,
) : Exception()

internal data class DeviceSignInUiState(
    val authorization: DeviceAuthorization? = null,
    val connecting: Boolean = false,
    val message: String? = null,
)

internal class DeviceSignInController(
    private val scope: CoroutineScope,
    private val clientIdProvider: () -> String,
    private val clientFactory: (String) -> GitHubOAuthClient = { GitHubOAuthClient(it) },
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val waitMillis: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutableState = MutableStateFlow(DeviceSignInUiState())
    val state: StateFlow<DeviceSignInUiState> = mutableState.asStateFlow()

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var latestOnConnected: (suspend (GitHubSession) -> Boolean)? = null

    fun attachCallback(onConnected: suspend (GitHubSession) -> Boolean) {
        latestOnConnected = onConnected
    }

    fun start(onConnected: suspend (GitHubSession) -> Boolean) {
        latestOnConnected = onConnected
        val clientId = clientIdProvider()
        if (clientId.isBlank()) {
            mutableState.value =
                DeviceSignInUiState(
                    message = "Integração GitHub indisponível · app OAuth não configurado",
                )
            return
        }
        activeJob?.cancel()
        mutableState.value =
            DeviceSignInUiState(
                authorization = null,
                connecting = true,
                message = "Aguardando autorização no GitHub…",
            )
        var launchedJob: Job? = null
        launchedJob =
            scope.launch {
                try {
                    runDeviceSignIn(clientId, onConnected)
                } finally {
                    if (activeJob === launchedJob) {
                        activeJob = null
                        if (mutableState.value.connecting) {
                            mutableState.value = mutableState.value.copy(connecting = false)
                        }
                    }
                }
            }
        activeJob = launchedJob
    }

    private suspend fun runDeviceSignIn(
        clientId: String,
        fallbackOnConnected: suspend (GitHubSession) -> Boolean,
    ) {
        try {
            val client = clientFactory(clientId)
            val session =
                authorizeDeviceFlow(
                    requestCode = { client.requestDeviceCode().await() },
                    poll = { deviceCode, interval -> client.poll(deviceCode, interval).await() },
                    loadProfile = { token -> loadAuthorizedProfile(client, token) },
                    onAuthorization = { device ->
                        mutableState.value =
                            DeviceSignInUiState(
                                authorization = device,
                                connecting = true,
                                message = "Insira o código no GitHub para continuar.",
                            )
                    },
                    nowMillis = nowMillis,
                    waitMillis = waitMillis,
                )
            val callback = latestOnConnected ?: fallbackOnConnected
            mutableState.value =
                if (callback(session)) {
                    DeviceSignInUiState()
                } else {
                    DeviceSignInUiState(
                        message = "Não foi possível salvar a sessão segura. Tente novamente.",
                    )
                }
        } catch (error: SignInException) {
            mutableState.value = DeviceSignInUiState(message = failureMessage(error.reason))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            mutableState.value =
                DeviceSignInUiState(
                    message = "Não foi possível conectar ao GitHub. Verifique a rede e tente novamente.",
                )
        }
    }

    private suspend fun loadAuthorizedProfile(
        client: GitHubOAuthClient,
        token: String,
    ): GitHubUser? =
        when (val response = client.user(token).await()) {
            is GitHubHttpResult.Success -> {
                if (response.statusCode == HttpURLConnection.HTTP_OK) {
                    runCatching { GitHubUser.parse(response.body) }.getOrNull()
                } else {
                    null
                }
            }

            is GitHubHttpResult.Failure -> {
                null
            }
        }

    private fun failureMessage(reason: SignInFailure): String =
        when (reason) {
            SignInFailure.DENIED -> "Autorização negada. Você pode tentar novamente."
            SignInFailure.EXPIRED -> "O código expirou. Solicite outro para tentar novamente."
            SignInFailure.INVALID_PROFILE -> "Não foi possível confirmar o perfil no GitHub."
            SignInFailure.FAILED -> "O GitHub não concluiu a autorização. Tente novamente."
        }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        mutableState.value =
            DeviceSignInUiState(
                authorization = null,
                connecting = false,
                message = "Conexão cancelada. Nenhuma sessão foi criada.",
            )
    }
}

internal suspend fun authorizeDeviceFlow(
    requestCode: suspend () -> DeviceAuthorization,
    poll: suspend (deviceCode: String, intervalSeconds: Long) -> DevicePoll,
    loadProfile: suspend (accessToken: String) -> GitHubUser?,
    onAuthorization: (DeviceAuthorization) -> Unit,
    nowMillis: () -> Long = System::currentTimeMillis,
    waitMillis: suspend (Long) -> Unit = { delay(it) },
): GitHubSession {
    val device = requestCode()
    onAuthorization(device)
    val expiresAt = nowMillis() + device.expiresInSeconds * 1_000
    var interval = device.intervalSeconds
    while (true) {
        val wait = interval * 1_000
        if (nowMillis() + wait >= expiresAt) throw SignInException(SignInFailure.EXPIRED)
        waitMillis(wait)
        if (nowMillis() >= expiresAt) throw SignInException(SignInFailure.EXPIRED)
        val result =
            try {
                poll(device.deviceCode, interval)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                // O Android pode restringir rede em segundo plano enquanto o usuário autoriza no navegador.
                DevicePoll.Pending(interval)
            }
        when (result) {
            is DevicePoll.Pending -> {
                interval = result.intervalSeconds
            }

            DevicePoll.Denied -> {
                throw SignInException(SignInFailure.DENIED)
            }

            DevicePoll.Expired -> {
                throw SignInException(SignInFailure.EXPIRED)
            }

            DevicePoll.Failed -> {
                throw SignInException(SignInFailure.FAILED)
            }

            is DevicePoll.Authorized -> {
                val user =
                    loadProfile(result.credentials.accessToken)
                        ?: throw SignInException(SignInFailure.INVALID_PROFILE)
                return GitHubSession(user, result.credentials)
            }
        }
    }
}
