package com.playertwo.controlegithub

import java.time.Duration
import java.time.Instant

private const val MINUTES_PER_HOUR = 60
private const val HOURS_PER_DAY = 24
private const val DAYS_PER_MONTH = 30
private const val DAYS_PER_YEAR = 365

/** Idade legível ("há 3 dias") de uma data até [now]; null quando a data é desconhecida. */
internal fun formatPullRequestAge(
    createdAt: Instant?,
    now: Instant = Instant.now(),
): String? {
    createdAt ?: return null
    val minutes = Duration.between(createdAt, now).toMinutes().coerceAtLeast(0)
    val hours = minutes / MINUTES_PER_HOUR
    val days = hours / HOURS_PER_DAY
    val months = days / DAYS_PER_MONTH
    val years = days / DAYS_PER_YEAR
    return when {
        minutes < 1 -> "agora há pouco"
        minutes < MINUTES_PER_HOUR -> "há $minutes min"
        hours < HOURS_PER_DAY -> "há $hours h"
        days < DAYS_PER_MONTH -> if (days == 1L) "há 1 dia" else "há $days dias"
        days < DAYS_PER_YEAR -> if (months == 1L) "há 1 mês" else "há $months meses"
        else -> if (years == 1L) "há 1 ano" else "há $years anos"
    }
}

internal enum class PullRequestCiVerdict(
    val label: String,
) {
    GREEN("Tudo verde: verificações aprovadas"),
    FAILING("Há verificações com falha"),
    PENDING("Verificações em andamento"),
    NONE("Sem verificações de CI"),
}

internal data class PullRequestCiFetchSnapshot(
    val loaded: Boolean,
    val loading: Boolean,
    val error: String?,
)

internal sealed interface PullRequestCiHeaderState {
    data object Loading : PullRequestCiHeaderState

    data class Unavailable(
        val retryChecks: Boolean,
        val retryStatuses: Boolean,
        val retryEnabled: Boolean,
    ) : PullRequestCiHeaderState

    data class Resolved(
        val verdict: PullRequestCiVerdict,
    ) : PullRequestCiHeaderState
}

private val failedCheckConclusions = setOf("failure", "timed_out", "cancelled", "action_required", "startup_failure")
private val failedCombinedStates = setOf("failure", "error")

internal fun resolvePullRequestCiVerdict(
    checks: List<GitHubPullRequestCheck>,
    combinedStatus: String?,
): PullRequestCiVerdict {
    val failed =
        checks.any { it.status == "completed" && it.conclusion in failedCheckConclusions } ||
            combinedStatus in failedCombinedStates
    val pending = checks.any { it.status != "completed" } || combinedStatus == "pending"
    return when {
        failed -> PullRequestCiVerdict.FAILING
        pending -> PullRequestCiVerdict.PENDING
        checks.isEmpty() && combinedStatus != "success" -> PullRequestCiVerdict.NONE
        else -> PullRequestCiVerdict.GREEN
    }
}

internal fun resolvePullRequestCiHeaderState(
    hasHeadSha: Boolean,
    checksFetch: PullRequestCiFetchSnapshot,
    statusesFetch: PullRequestCiFetchSnapshot,
    checks: List<GitHubPullRequestCheck>,
    combinedStatus: String?,
): PullRequestCiHeaderState {
    val checksFailed = checksFetch.error != null
    val statusesFailed = statusesFetch.error != null
    val inFlight = checksFetch.loading || statusesFetch.loading
    return when {
        checksFailed || statusesFailed -> {
            PullRequestCiHeaderState.Unavailable(
                retryChecks = checksFailed,
                retryStatuses = statusesFailed,
                retryEnabled = !inFlight,
            )
        }

        !hasHeadSha -> {
            PullRequestCiHeaderState.Unavailable(
                retryChecks = false,
                retryStatuses = false,
                retryEnabled = false,
            )
        }

        inFlight || !checksFetch.loaded || !statusesFetch.loaded -> {
            PullRequestCiHeaderState.Loading
        }

        else -> {
            PullRequestCiHeaderState.Resolved(resolvePullRequestCiVerdict(checks, combinedStatus))
        }
    }
}

internal fun githubPullRequestBrowserUrl(
    repository: String,
    number: Int,
): String? = githubRepositoryBrowserUrl(repository)?.takeIf { number > 0 }?.let { "$it/pull/$number" }
