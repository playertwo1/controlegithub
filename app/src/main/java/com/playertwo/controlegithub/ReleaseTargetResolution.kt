package com.playertwo.controlegithub

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal data class ReleaseTargetResolution(
    val page: GitHubPageResult<GitHubRelease>,
    val selectedRelease: GitHubRelease? = null,
    val pinnedRelease: GitHubRelease? = null,
    val fallbackMessage: String? = null,
    val sessionExpired: Boolean = false,
    val targetConsumed: Boolean = false,
)

internal fun mergePinnedRelease(
    releases: List<GitHubRelease>,
    pinnedRelease: GitHubRelease?,
): List<GitHubRelease> {
    if (pinnedRelease == null) return releases
    return listOf(pinnedRelease) + releases.filterNot { it.id == pinnedRelease.id }
}

internal suspend fun loadReleasesPageWithTarget(
    pager: GitHubReleasePager,
    targetReleaseId: Long?,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): ReleaseTargetResolution {
    if (targetReleaseId == null) {
        val page = withContext(ioDispatcher) { pager.loadNext() }
        return ReleaseTargetResolution(
            page = page,
            sessionExpired = (page as? GitHubPageResult.Failed)?.error == GitHubHttpError.UNAUTHORIZED,
        )
    }
    val (page, lookup) =
        coroutineScope {
            val pageDeferred = async(ioDispatcher) { pager.loadNext() }
            val targetDeferred = async(ioDispatcher) { pager.loadSingleRelease(targetReleaseId) }
            pageDeferred.await() to targetDeferred.await()
        }
    return combinePageAndTargetLookup(page, lookup, targetReleaseId)
}

internal suspend fun resolveTargetAgainstLoadedPage(
    pager: GitHubReleasePager,
    existingPage: GitHubPageResult<GitHubRelease>,
    targetReleaseId: Long,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
): ReleaseTargetResolution {
    val pageMatch = existingPage.items.firstOrNull { it.id == targetReleaseId }
    if (pageMatch != null) {
        return ReleaseTargetResolution(
            page = existingPage,
            selectedRelease = pageMatch,
            targetConsumed = true,
        )
    }
    val lookup = withContext(ioDispatcher) { pager.loadSingleRelease(targetReleaseId) }
    return combinePageAndTargetLookup(existingPage, lookup, targetReleaseId)
}

private fun combinePageAndTargetLookup(
    page: GitHubPageResult<GitHubRelease>,
    lookup: SingleReleaseLookupResult,
    targetReleaseId: Long,
): ReleaseTargetResolution {
    val pageUnauthorized = (page as? GitHubPageResult.Failed)?.error == GitHubHttpError.UNAUTHORIZED
    val pageMatch = page.items.firstOrNull { it.id == targetReleaseId }
    return when {
        pageMatch != null -> {
            ReleaseTargetResolution(
                page = page,
                selectedRelease = pageMatch,
                sessionExpired = pageUnauthorized,
                targetConsumed = true,
            )
        }

        lookup is SingleReleaseLookupResult.Found -> {
            ReleaseTargetResolution(
                page = page,
                selectedRelease = lookup.release,
                pinnedRelease = lookup.release,
                sessionExpired = pageUnauthorized,
                targetConsumed = true,
            )
        }

        lookup is SingleReleaseLookupResult.Unauthorized -> {
            ReleaseTargetResolution(
                page = page,
                sessionExpired = true,
                targetConsumed = true,
            )
        }

        else -> {
            ReleaseTargetResolution(
                page = page,
                fallbackMessage = targetFallbackMessage(page, lookup),
                sessionExpired = pageUnauthorized,
                targetConsumed = true,
            )
        }
    }
}

private fun targetFallbackMessage(
    page: GitHubPageResult<GitHubRelease>,
    lookup: SingleReleaseLookupResult,
): String =
    when (page) {
        is GitHubPageResult.Loaded -> {
            if (page.isOfflineCache) {
                "Esta release não está disponível offline no cache local. " +
                    "Exibindo as releases em cache do repositório."
            } else {
                onlineLookupFallbackMessage(lookup)
            }
        }

        is GitHubPageResult.Failed -> {
            if (page.error == GitHubHttpError.NETWORK) {
                "Esta release não está disponível offline no cache local."
            } else {
                val detail = page.error?.userMessage ?: page.message
                "Não foi possível acessar a release da notificação: $detail"
            }
        }

        is GitHubPageResult.RateLimited -> {
            "Limite de requisições do GitHub atingido ao buscar a release da notificação."
        }
    }

private fun onlineLookupFallbackMessage(lookup: SingleReleaseLookupResult): String =
    when (lookup) {
        SingleReleaseLookupResult.NotFound -> {
            "A release desta notificação não foi encontrada no repositório. " +
                "Exibindo as releases disponíveis."
        }

        is SingleReleaseLookupResult.Failed -> {
            when (lookup.error) {
                GitHubHttpError.FORBIDDEN -> {
                    "Sem permissão para acessar esta release. Exibindo as releases do repositório."
                }

                GitHubHttpError.NETWORK -> {
                    "Sem conexão para abrir a release exata. Exibindo as releases disponíveis."
                }

                GitHubHttpError.RATE_LIMITED -> {
                    "Limite de requisições do GitHub atingido ao buscar a release."
                }

                else -> {
                    "Não foi possível carregar a release exata. Exibindo as releases do repositório."
                }
            }
        }

        else -> {
            "Não foi possível carregar a release exata. Exibindo as releases do repositório."
        }
    }
