package com.playertwo.controlegithub

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal sealed interface SessionRestoreResult {
    data class Restored(
        val session: GitHubSession,
    ) : SessionRestoreResult

    data object SignedOut : SessionRestoreResult

    data object Retry : SessionRestoreResult

    data object CleanupFailed : SessionRestoreResult
}

internal class SessionRevalidator(
    private val restoreSession: suspend () -> SessionRestoreResult,
    private val mutex: Mutex = Mutex(),
) {
    suspend fun restoreExclusive(): SessionRestoreResult? {
        if (!mutex.tryLock()) return null
        return try {
            restoreSession()
        } finally {
            mutex.unlock()
        }
    }

    suspend fun revalidateIfOffline(currentSession: GitHubSession?): SessionRestoreResult? {
        if (currentSession?.isOffline != true) return null
        return restoreExclusive()
    }
}

internal class GitHubSessionManager(
    private val store: SessionCredentialStore,
    private val refreshToken: suspend (String) -> OAuthTokenResult,
    private val loadUser: suspend (String) -> GitHubHttpResult,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val cacheStore: GitHubCacheStore? = null,
    private val parseUser: (String) -> GitHubUser = GitHubUser::parse,
) {
    private val storeMutex = Mutex()
    private var sessionGeneration = 0L
    private var lastPersistGeneration = 0L

    constructor(
        store: SessionCredentialStore,
        oauth: GitHubOAuthClient,
        nowMillis: () -> Long = System::currentTimeMillis,
        cacheStore: GitHubCacheStore? = null,
        parseUser: (String) -> GitHubUser = GitHubUser::parse,
    ) : this(
        store,
        { token -> oauth.refresh(token).await() },
        { token -> oauth.user(token).await() },
        nowMillis,
        cacheStore,
        parseUser,
    )

    suspend fun persist(session: GitHubSession) {
        val updated =
            session.credentials.copy(
                userLogin = session.user.login,
                userProfileUrl = session.user.profileUrl,
            )
        storeMutex.withLock {
            store.save(updated)
            sessionGeneration++
            lastPersistGeneration = sessionGeneration
            AccountCacheWriteBarrier.reopen(session.user.login)
        }
    }

    suspend fun logout() {
        storeMutex.withLock {
            store.clear()
            sessionGeneration++
        }
    }

    suspend fun restore(): SessionRestoreResult {
        val snapshot =
            try {
                storeMutex.withLock {
                    // Antes de ler as credenciais: logout ou novo login durante a restauração
                    // não pode ser desfeito por ela.
                    RestoreSnapshot(
                        generation = sessionGeneration,
                        barrierMark = AccountCacheWriteBarrier.mark(),
                        credentials = store.load(),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return SessionRestoreResult.Retry
            }
        var credentials = snapshot.credentials ?: return SessionRestoreResult.SignedOut
        val startGeneration = snapshot.generation
        val barrierMark = snapshot.barrierMark

        val now = nowMillis()
        var refreshAttempted = false
        if (credentials.accessExpiresAtMillis?.let { it <= now + REFRESH_EARLY_MILLIS } == true) {
            when (val result = refresh(credentials)) {
                is RefreshOutcome.Success -> {
                    credentials = result.credentials
                    when (val saveOutcome = saveAfterRefreshIfCurrent(credentials, startGeneration)) {
                        SaveOutcome.Saved -> refreshAttempted = true
                        SaveOutcome.Failed -> return SessionRestoreResult.Retry
                        is SaveOutcome.Stale -> return saveOutcome.result
                    }
                }

                RefreshOutcome.Reauthenticate -> {
                    return clearAndSignOutIfCurrent(startGeneration)
                }

                RefreshOutcome.Retry -> {
                    return storeMutex.withLock { staleResultLocked(startGeneration) } ?: SessionRestoreResult.Retry
                }
            }
        }

        var profile = loadProfile(credentials.accessToken, startGeneration, barrierMark)
        if (profile is ProfileOutcome.Unauthorized && !refreshAttempted) {
            storeMutex.withLock { staleResultLocked(startGeneration) }?.let { return it }
            when (val result = refresh(credentials)) {
                is RefreshOutcome.Success -> {
                    credentials = result.credentials
                    when (val saveOutcome = saveAfterRefreshIfCurrent(credentials, startGeneration)) {
                        SaveOutcome.Saved -> Unit
                        SaveOutcome.Failed -> return SessionRestoreResult.Retry
                        is SaveOutcome.Stale -> return saveOutcome.result
                    }
                    profile = loadProfile(credentials.accessToken, startGeneration, barrierMark)
                }

                RefreshOutcome.Reauthenticate -> {
                    return clearAndSignOutIfCurrent(startGeneration)
                }

                RefreshOutcome.Retry -> {
                    return storeMutex.withLock { staleResultLocked(startGeneration) } ?: SessionRestoreResult.Retry
                }
            }
        }

        return when (val finalProfile = profile) {
            is ProfileOutcome.Valid -> {
                val metadataStale =
                    if (credentials.userLogin != finalProfile.user.login ||
                        credentials.userProfileUrl != finalProfile.user.profileUrl
                    ) {
                        val updated =
                            credentials.copy(
                                userLogin = finalProfile.user.login,
                                userProfileUrl = finalProfile.user.profileUrl,
                            )
                        (saveAfterRefreshIfCurrent(updated, startGeneration) as? SaveOutcome.Stale)?.result
                    } else {
                        null
                    }
                metadataStale
                    ?: restored(
                        GitHubSession(finalProfile.user, credentials, initialProfile = finalProfile.accountProfile),
                        startGeneration,
                        barrierMark,
                    )
            }

            ProfileOutcome.Unavailable -> {
                storeMutex.withLock { staleResultLocked(startGeneration) }?.let { return it }
                val cachedLogin = credentials.userLogin
                val cachedUrl = credentials.userProfileUrl
                val accessTokenUnexpired =
                    credentials.accessExpiresAtMillis == null || credentials.accessExpiresAtMillis > nowMillis()
                if (cachedLogin != null && cachedUrl != null && accessTokenUnexpired) {
                    restored(
                        GitHubSession(GitHubUser(cachedLogin, cachedUrl), credentials, isOffline = true),
                        startGeneration,
                        barrierMark,
                    )
                } else {
                    SessionRestoreResult.Retry
                }
            }

            ProfileOutcome.Unauthorized -> {
                clearAndSignOutIfCurrent(startGeneration)
            }

            is ProfileOutcome.Stale -> {
                finalProfile.result
            }
        }
    }

    private suspend fun refresh(current: SessionCredentials): RefreshOutcome {
        val refreshToken = current.refreshToken ?: return RefreshOutcome.Reauthenticate
        if (current.refreshExpiresAtMillis?.let { it <= nowMillis() } == true) {
            return RefreshOutcome.Reauthenticate
        }
        val result =
            try {
                refreshToken(refreshToken)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return RefreshOutcome.Retry
            }
        return when (result) {
            is OAuthTokenResult.Success -> {
                val rotated = result.credentials
                if (rotated.accessExpiresAtMillis != null && rotated.refreshToken == null) {
                    RefreshOutcome.Reauthenticate
                } else {
                    RefreshOutcome.Success(rotated)
                }
            }

            is OAuthTokenResult.Failure -> {
                if (result.reason == BAD_REFRESH_TOKEN) {
                    RefreshOutcome.Reauthenticate
                } else {
                    RefreshOutcome.Retry
                }
            }
        }
    }

    private fun staleResultLocked(startGeneration: Long): SessionRestoreResult? =
        if (sessionGeneration == startGeneration) {
            null
        } else if (lastPersistGeneration == sessionGeneration) {
            // Um persist() mais recente manteve uma sessão ativa; Retry evita apagar o novo login.
            SessionRestoreResult.Retry
        } else {
            SessionRestoreResult.SignedOut
        }

    private suspend fun saveAfterRefreshIfCurrent(
        credentials: SessionCredentials,
        startGeneration: Long,
    ): SaveOutcome =
        try {
            storeMutex.withLock {
                val stale = staleResultLocked(startGeneration)
                if (stale != null) {
                    SaveOutcome.Stale(stale)
                } else {
                    store.save(credentials)
                    SaveOutcome.Saved
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SaveOutcome.Failed
        }

    private suspend fun restored(
        session: GitHubSession,
        startGeneration: Long,
        barrierMark: Long,
    ): SessionRestoreResult =
        storeMutex.withLock {
            val stale = staleResultLocked(startGeneration)
            if (stale != null) {
                stale
            } else if (AccountCacheWriteBarrier.reopenUnlessClosedSince(session.user.login, barrierMark)) {
                SessionRestoreResult.Restored(session)
            } else {
                // Retry mantém a sessão atual: pode já haver um login novo, que esta resposta antiga não deve trocar.
                SessionRestoreResult.Retry
            }
        }

    private suspend fun clearAndSignOutIfCurrent(startGeneration: Long): SessionRestoreResult =
        try {
            storeMutex.withLock {
                val stale = staleResultLocked(startGeneration)
                if (stale != null) {
                    stale
                } else {
                    store.clear()
                    sessionGeneration++
                    SessionRestoreResult.SignedOut
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            SessionRestoreResult.CleanupFailed
        }

    private suspend fun profileFrom(
        response: GitHubHttpResult.Success,
        startGeneration: Long,
        barrierMark: Long,
    ): ProfileOutcome {
        val user =
            response.takeIf { it.statusCode == 200 }?.let { runCatching { parseUser(it.body) }.getOrNull() }
                ?: return ProfileOutcome.Unavailable
        val staleOutcome =
            storeMutex.withLock {
                val stale = staleResultLocked(startGeneration)
                when {
                    stale != null -> {
                        stale
                    }

                    !AccountCacheWriteBarrier.reopenUnlessClosedSince(user.login, barrierMark) -> {
                        SessionRestoreResult.Retry
                    }

                    else -> {
                        cacheStore?.put(
                            accountLogin = user.login,
                            resourceKey = USER_PROFILE_CACHE_KEY,
                            payload = response.body,
                            statusCode = response.statusCode,
                            etag = response.headers.etag,
                        )
                        null
                    }
                }
            }
        return if (staleOutcome != null) {
            ProfileOutcome.Stale(staleOutcome)
        } else {
            val accountProfile = runCatching { GitHubAccountProfile.parse(response.body, user.login) }.getOrNull()
            ProfileOutcome.Valid(user, accountProfile)
        }
    }

    private suspend fun loadProfile(
        accessToken: String,
        startGeneration: Long,
        barrierMark: Long,
    ): ProfileOutcome =
        try {
            when (val response = loadUser(accessToken)) {
                is GitHubHttpResult.Success -> {
                    profileFrom(response, startGeneration, barrierMark)
                }

                is GitHubHttpResult.Failure -> {
                    if (response.error == GitHubHttpError.UNAUTHORIZED) {
                        ProfileOutcome.Unauthorized
                    } else {
                        ProfileOutcome.Unavailable
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ProfileOutcome.Unavailable
        }

    private data class RestoreSnapshot(
        val generation: Long,
        val barrierMark: Long,
        val credentials: SessionCredentials?,
    )

    private sealed interface SaveOutcome {
        data object Saved : SaveOutcome

        data object Failed : SaveOutcome

        data class Stale(
            val result: SessionRestoreResult,
        ) : SaveOutcome
    }

    private sealed interface RefreshOutcome {
        data class Success(
            val credentials: SessionCredentials,
        ) : RefreshOutcome

        data object Reauthenticate : RefreshOutcome

        data object Retry : RefreshOutcome
    }

    private sealed interface ProfileOutcome {
        data class Valid(
            val user: GitHubUser,
            val accountProfile: GitHubAccountProfile? = null,
        ) : ProfileOutcome

        data object Unauthorized : ProfileOutcome

        data object Unavailable : ProfileOutcome

        data class Stale(
            val result: SessionRestoreResult,
        ) : ProfileOutcome
    }

    private companion object {
        const val REFRESH_EARLY_MILLIS = 60_000L
        const val USER_PROFILE_CACHE_KEY = "/user"
    }
}
