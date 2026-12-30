@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private enum class NotificationOriginMode {
    NONE,
    ORIGIN,
    REPOSITORY,
    RELEASES,
    RELEASE_FALLBACK,
}

@Composable
internal fun GitHubNotificationsScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession?,
    sessionRestoring: Boolean,
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    cacheStore: GitHubCacheStore? = null,
    alertIntent: android.content.Intent? = null,
    onAlertConsumed: () -> Unit = {},
    externalReadNotificationIds: Set<String> = emptySet(),
) {
    val appNavigator = LocalAppNavigator.current
    val login = session?.user?.login
    val token = session?.accessToken
    var refreshVersion by remember(token) { mutableIntStateOf(0) }
    val pager =
        remember(client, token, refreshVersion, cacheStore) {
            token?.let {
                GitHubNotificationPager(
                    client = client,
                    accessToken = it,
                    cacheStore = cacheStore,
                    accountLogin = login,
                )
            }
        }
    var sessionExpiryReported by remember(token) { mutableStateOf(false) }
    val notificationsState =
        rememberPagedListState(
            pager = pager,
            stateKey = Pair(client, login),
            loadPage = { it.loadNext().toPagedFetchResult() },
            cancelPager = GitHubNotificationPager::cancel,
            config =
                PagedListConfig(
                    preserveItemsOnError = true,
                    preserveItemsAcrossPagerReset = true,
                    unauthorizedOnceKey = token,
                    hooks =
                        PagedListHooks(
                            mapErrorMessage = { error, message ->
                                if (error == GitHubHttpError.FORBIDDEN) {
                                    "O GitHub não aceitou o acesso OAuth às notificações."
                                } else {
                                    message
                                }
                            },
                            onUnauthorized = {
                                if (session != null && !sessionExpiryReported) {
                                    sessionExpiryReported = true
                                    onSessionExpired(session)
                                }
                            },
                        ),
                ),
        )
    val notifications = notificationsState.items
    val hasNext = notificationsState.hasNext
    val loaded = notificationsState.loaded
    val loading = notificationsState.loading
    val isOfflineCache = notificationsState.isOfflineCache
    val cachedAtMillis = notificationsState.cachedAtMillis
    val errorMessage = notificationsState.errorMessage
    val retryAt = notificationsState.retryAt
    var readFilter by rememberSaveable(login) { mutableStateOf(NotificationReadFilter.ALL) }
    var typeFilter by rememberSaveable(login) { mutableStateOf(NotificationTypeFilter.ALL) }
    var reasonFilter by rememberSaveable(login) { mutableStateOf(NotificationReasonFilter.ALL) }
    var openedAlertId by rememberSaveable(login) { mutableStateOf<String?>(null) }
    var alertOpenError by rememberSaveable(login) { mutableStateOf<String?>(null) }
    var selectedNotification by rememberSaveable(stateSaver = GitHubNotificationSaver) {
        mutableStateOf<GitHubNotification?>(null)
    }
    var originMode by rememberSaveable { mutableStateOf(NotificationOriginMode.NONE) }
    var openedDirectlyFromCard by rememberSaveable { mutableStateOf(false) }
    var notificationSelectionLogin by rememberSaveable { mutableStateOf(login) }
    LaunchedEffect(login, sessionRestoring) {
        if (!sessionRestoring) {
            if (notificationSelectionLogin != login) {
                selectedNotification = null
                originMode = NotificationOriginMode.NONE
                openedDirectlyFromCard = false
                notificationSelectionLogin = login
            }
        }
    }
    var markingReadId by remember(token) { mutableStateOf<String?>(null) }
    var markReadError by remember(token) { mutableStateOf<String?>(null) }
    var pendingTriageIds by remember(token) { mutableStateOf(emptySet<String>()) }
    var markingAllRead by remember(token) { mutableStateOf(false) }
    var showMarkAllDialog by rememberSaveable(token) { mutableStateOf(false) }
    var triageError by remember(token) { mutableStateOf<String?>(null) }
    val isOffline = isOfflineCache || session?.isOffline == true
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val isMotionless = isMotionOff()
    var justReadIds by remember(token) { mutableStateOf(emptySet<String>()) }

    // Em "Não lidas", o aviso já aparece lido e só depois sai da lista: dá tempo de ver qual foi.
    fun keepInSight(ids: Set<String>) {
        if (isMotionless) return
        justReadIds = justReadIds + ids
        scope.launch {
            delay(AppMotion.CONTENT_MILLIS.toLong() + AppMotion.TAB_MILLIS)
            justReadIds = justReadIds - ids
        }
    }

    fun reportUnauthorizedIfNeeded(error: GitHubHttpError) {
        if (error == GitHubHttpError.UNAUTHORIZED && session != null && !sessionExpiryReported) {
            sessionExpiryReported = true
            onSessionExpired(session)
        }
    }

    fun markThreadAsReadOptimistic(notification: GitHubNotification) {
        val activeToken = token ?: return
        val isBusy = notification.id in pendingTriageIds || markingAllRead
        if (isOffline || !notification.unread || isBusy) return
        pendingTriageIds = pendingTriageIds + notification.id
        triageError = null
        keepInSight(setOf(notification.id))
        notificationsState.updateItems { current ->
            current.map { item -> if (item.id == notification.id) item.copy(unread = false) else item }
        }
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    val callResult = markNotificationAsRead(client, activeToken, notification.id)
                    if (callResult is MarkNotificationReadResult.Success) {
                        invalidateNotificationCaches(cacheStore, login, notification.id)
                    }
                    callResult
                }
            withContext(Dispatchers.Main.immediate) {
                pendingTriageIds = pendingTriageIds - notification.id
                if (result is MarkNotificationReadResult.Failure) {
                    notificationsState.updateItems { current ->
                        current.map { item -> if (item.id == notification.id) item.copy(unread = true) else item }
                    }
                    triageError = result.error.userMessage
                    reportUnauthorizedIfNeeded(result.error)
                }
            }
        }
    }

    fun removeThreadOptimistic(
        notification: GitHubNotification,
        request: (GitHubHttpClient, String, String) -> MarkNotificationReadResult,
    ) {
        val activeToken = token ?: return
        if (isOffline || notification.id in pendingTriageIds || markingAllRead) return
        val originalIndex = notificationsState.items.indexOfFirst { it.id == notification.id }.coerceAtLeast(0)
        pendingTriageIds = pendingTriageIds + notification.id
        triageError = null
        notificationsState.updateItems { current -> current.filterNot { it.id == notification.id } }
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    val callResult = request(client, activeToken, notification.id)
                    if (callResult is MarkNotificationReadResult.Success) {
                        invalidateNotificationCaches(cacheStore, login, notification.id)
                    }
                    callResult
                }
            withContext(Dispatchers.Main.immediate) {
                pendingTriageIds = pendingTriageIds - notification.id
                if (result is MarkNotificationReadResult.Failure) {
                    notificationsState.updateItems { current ->
                        restoreNotificationAt(current, notification, originalIndex)
                    }
                    triageError = result.error.userMessage
                    reportUnauthorizedIfNeeded(result.error)
                }
            }
        }
    }

    fun markAllReadOptimistic() {
        val activeToken = token ?: return
        if (isOffline || markingAllRead) return
        val previousUnreadIds =
            notificationsState.items.filter { it.unread }.mapTo(mutableSetOf()) { it.id }
        markingAllRead = true
        triageError = null
        keepInSight(previousUnreadIds)
        notificationsState.updateItems { current ->
            current.map { item -> if (item.unread) item.copy(unread = false) else item }
        }
        scope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    val callResult = markAllNotificationsAsRead(client, activeToken)
                    if (callResult is MarkNotificationReadResult.Success) {
                        invalidateNotificationCaches(cacheStore, login)
                    }
                    callResult
                }
            withContext(Dispatchers.Main.immediate) {
                markingAllRead = false
                if (result is MarkNotificationReadResult.Failure) {
                    notificationsState.updateItems { current ->
                        current.map { item -> if (item.id in previousUnreadIds) item.copy(unread = true) else item }
                    }
                    triageError = result.error.userMessage
                    reportUnauthorizedIfNeeded(result.error)
                }
            }
        }
    }

    LaunchedEffect(pager, sessionRestoring) {
        if (pager != null && !sessionRestoring) notificationsState.loadNext()
    }
    LaunchedEffect(alertIntent, token, sessionRestoring) {
        if (token == null || sessionRestoring) return@LaunchedEffect
        if (alertIntent == null && (openedAlertId == null || selectedNotification != null)) return@LaunchedEffect
        if (alertIntent != null) {
            openedAlertId = alertIntent.getStringExtra(LocalNotificationManager.EXTRA_THREAD_ID)
        }
        selectedNotification = null
        originMode = NotificationOriginMode.NONE
        openedDirectlyFromCard = false
        markReadError = null
        val threadId = openedAlertId
        if (threadId != null) {
            var notification = notifications.firstOrNull { it.id == threadId }
            if (notification == null) {
                notification =
                    withContext(Dispatchers.IO) {
                        fetchNotificationThread(client, token, threadId, cacheStore, login)
                    }
            }
            if (notification != null) {
                alertOpenError = null
                if (appNavigator != null) {
                    openedAlertId = null
                    val targetRoute =
                        resolveNotificationAlertRoute(
                            notification = notification,
                            isOffline = isOfflineCache || session.isOffline,
                        )
                    appNavigator.push(targetRoute)
                } else {
                    selectedNotification = notification
                    val destination = notificationDestination(notification)
                    originMode =
                        when {
                            destination is GitHubNotificationDestination.Release -> {
                                NotificationOriginMode.ORIGIN
                            }

                            notification.subjectType == "Release" -> {
                                if (notificationRepository(notification) != null) {
                                    NotificationOriginMode.RELEASE_FALLBACK
                                } else {
                                    NotificationOriginMode.NONE
                                }
                            }

                            destination == GitHubNotificationDestination.Unavailable -> {
                                NotificationOriginMode.NONE
                            }

                            else -> {
                                NotificationOriginMode.ORIGIN
                            }
                        }
                    openedDirectlyFromCard = originMode != NotificationOriginMode.NONE
                }
            } else {
                selectedNotification = null
                originMode = NotificationOriginMode.NONE
                openedDirectlyFromCard = false
                openedAlertId = null
                alertOpenError = "Não foi possível abrir este aviso."
            }
        } else {
            alertOpenError = null
        }
        if (alertIntent != null) onAlertConsumed()
    }

    val selected =
        if (appNavigator == null) {
            selectedNotification.takeIf { notificationSelectionLogin == login }
        } else {
            null
        }
    val closeOrigin = {
        if (openedDirectlyFromCard) openedAlertId = null
        originMode = NotificationOriginMode.NONE
        if (openedDirectlyFromCard) {
            selectedNotification = null
            openedDirectlyFromCard = false
            markReadError = null
        }
    }
    if (selected != null && originMode != NotificationOriginMode.NONE && session != null) {
        key(selected.id, originMode) {
            if (originMode == NotificationOriginMode.REPOSITORY ||
                originMode == NotificationOriginMode.RELEASES ||
                originMode == NotificationOriginMode.RELEASE_FALLBACK
            ) {
                val repo = notificationRepository(selected)
                if (repo != null) {
                    val opensReleases =
                        originMode == NotificationOriginMode.RELEASES ||
                            originMode == NotificationOriginMode.RELEASE_FALLBACK
                    val fallbackMessage =
                        if (originMode == NotificationOriginMode.RELEASE_FALLBACK) {
                            releaseDestinationFallbackReason(selected)?.let { reason ->
                                "$reason Exibindo as releases de ${repo.fullName}."
                            }
                        } else {
                            null
                        }
                    GitHubRepositoryDetailScreen(
                        modifier = modifier,
                        client = client,
                        session = session,
                        repository = repo,
                        onBack = closeOrigin,
                        backContentDescription = "Voltar à notificação",
                        onSessionExpired = onSessionExpired,
                        onAppearance = onAppearance,
                        cacheStore = cacheStore,
                        isOffline = isOfflineCache || session.isOffline,
                        initialReleasesOpen = opensReleases,
                        initialReleaseFallbackMessage = fallbackMessage,
                    )
                } else {
                    NotificationOriginUnavailable(modifier, onBack = closeOrigin)
                }
            } else {
                when (val destination = notificationDestination(selected)) {
                    is GitHubNotificationDestination.Issue -> {
                        GitHubIssueDetailScreen(
                            modifier = modifier,
                            client = client,
                            session = session,
                            issue =
                                GitHubIssue(
                                    destination.number,
                                    selected.title ?: "Título indisponível",
                                    GitHubIssueState.OPEN,
                                    destination.repository,
                                    null,
                                    emptyList(),
                                    emptyList(),
                                    selected.updatedAt,
                                ),
                            onBack = closeOrigin,
                            onSessionExpired = onSessionExpired,
                            onAppearance = onAppearance,
                            isOffline = isOfflineCache || session.isOffline,
                        )
                    }

                    is GitHubNotificationDestination.PullRequest -> {
                        GitHubPullRequestDetailScreen(
                            modifier = modifier,
                            client = client,
                            session = session,
                            pullRequest =
                                GitHubPullRequest(
                                    destination.number,
                                    selected.title ?: "Título indisponível",
                                    GitHubPullRequestState.OPEN,
                                    destination.repository,
                                    null,
                                    emptyList(),
                                    selected.updatedAt,
                                ),
                            onBack = closeOrigin,
                            onSessionExpired = onSessionExpired,
                            onAppearance = onAppearance,
                            isOffline = isOfflineCache || session.isOffline,
                        )
                    }

                    is GitHubNotificationDestination.Release -> {
                        val repo = notificationRepository(selected)
                        if (repo != null) {
                            GitHubRepositoryDetailScreen(
                                modifier = modifier,
                                client = client,
                                session = session,
                                repository = repo,
                                onBack = closeOrigin,
                                backContentDescription = "Voltar à notificação",
                                onSessionExpired = onSessionExpired,
                                onAppearance = onAppearance,
                                cacheStore = cacheStore,
                                isOffline = isOfflineCache || session.isOffline,
                                initialReleasesOpen = true,
                                initialReleaseId = destination.releaseId,
                            )
                        } else {
                            NotificationOriginUnavailable(modifier, onBack = closeOrigin)
                        }
                    }

                    is GitHubNotificationDestination.Repository -> {
                        val repo = notificationRepository(selected)
                        if (repo != null) {
                            GitHubRepositoryDetailScreen(
                                modifier = modifier,
                                client = client,
                                session = session,
                                repository = repo,
                                onBack = closeOrigin,
                                backContentDescription = "Voltar à notificação",
                                onSessionExpired = onSessionExpired,
                                onAppearance = onAppearance,
                                cacheStore = cacheStore,
                                isOffline = isOfflineCache || session.isOffline,
                            )
                        } else {
                            NotificationOriginUnavailable(modifier, onBack = closeOrigin)
                        }
                    }

                    GitHubNotificationDestination.Unavailable -> {
                        NotificationOriginUnavailable(modifier, onBack = closeOrigin)
                    }
                }
            }
        }
        return
    }

    if (selected != null) {
        val activeToken = token
        val onMarkSelectedAsRead: (() -> Unit)? =
            if (activeToken != null && selected.unread) {
                {
                    if (markingReadId == null) {
                        markingReadId = selected.id
                        markReadError = null
                        scope.launch {
                            val result =
                                withContext(Dispatchers.IO) {
                                    val callResult = markNotificationAsRead(client, activeToken, selected.id)
                                    if (callResult is MarkNotificationReadResult.Success) {
                                        invalidateNotificationCaches(cacheStore, login, selected.id)
                                    }
                                    callResult
                                }
                            withContext(Dispatchers.Main.immediate) {
                                markingReadId = null
                                when (result) {
                                    is MarkNotificationReadResult.Success -> {
                                        selectedNotification = selected.copy(unread = false)
                                        notificationsState.updateItems { current ->
                                            current.map { item ->
                                                if (item.id == selected.id) item.copy(unread = false) else item
                                            }
                                        }
                                    }

                                    is MarkNotificationReadResult.Failure -> {
                                        markReadError = result.error.userMessage
                                        if (result.error == GitHubHttpError.UNAUTHORIZED && !sessionExpiryReported) {
                                            sessionExpiryReported = true
                                            onSessionExpired(session)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                null
            }

        BackHandler {
            openedAlertId = null
            selectedNotification = null
            openedDirectlyFromCard = false
            markReadError = null
        }
        NotificationDetail(
            modifier = modifier,
            notification = selected,
            onBack = {
                openedAlertId = null
                selectedNotification = null
                openedDirectlyFromCard = false
                markReadError = null
            },
            onOpenOrigin = {
                openedDirectlyFromCard = false
                originMode = NotificationOriginMode.ORIGIN
            },
            onOpenRepository = {
                openedDirectlyFromCard = false
                originMode = NotificationOriginMode.REPOSITORY
            },
            onOpenReleases = {
                openedDirectlyFromCard = false
                originMode = NotificationOriginMode.RELEASES
            },
            onAppearance = onAppearance,
            onMarkAsRead = onMarkSelectedAsRead,
            markingRead = markingReadId == selected.id,
            markReadError = markReadError,
        )
        return
    }

    val effectiveNotifications =
        notifications.map { item ->
            if (item.id in externalReadNotificationIds && item.unread) item.copy(unread = false) else item
        }
    val canMarkAllRead =
        !isOffline &&
            token != null &&
            !markingAllRead &&
            !(loading && notifications.isEmpty()) &&
            (effectiveNotifications.any { it.unread } || hasNext)
    val activeFilterCount = activeNotificationFilterCount(readFilter, typeFilter, reasonFilter)

    fun clearNotificationFilters() {
        readFilter = NotificationReadFilter.ALL
        typeFilter = NotificationTypeFilter.ALL
        reasonFilter = NotificationReasonFilter.ALL
    }

    if (showMarkAllDialog) {
        MarkAllReadConfirmationDialog(
            onConfirm = {
                showMarkAllDialog = false
                markAllReadOptimistic()
            },
            onDismiss = { showMarkAllDialog = false },
        )
    }

    val offlineNotice =
        rememberNotice(
            NotificationsOffline(isOfflineCache, cachedAtMillis, isOffline).takeIf { isOfflineCache || isOffline },
        )
    val errorNotice = rememberNotice(retryNotice(errorMessage, retryAt))
    val triageNotice = rememberNotice(triageError)
    val canCardsSlide = !offlineNotice.isMoving && !errorNotice.isMoving && !triageNotice.isMoving
    LazyColumn(
        modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "CONTROLE / GITHUB",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { showMarkAllDialog = true },
                    enabled = canMarkAllRead,
                    modifier =
                        Modifier
                            .minTouchTarget()
                            .testTag("notifications-mark-all-read"),
                ) {
                    if (markingAllRead) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp).testTag("notifications-mark-all-progress"),
                        )
                    } else {
                        Icon(AppIcons.DoneAll, contentDescription = "Marcar todas como lidas")
                    }
                }
                IconButton(onClick = { refreshVersion++ }, enabled = !loading) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar avisos")
                }
                IconButton(onClick = onAppearance) {
                    Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
                }
            }
            Text("Avisos", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.accessibleHeading())
        }
        alertOpenError?.let { message ->
            item {
                AccessibleStatusBanner(
                    text = message,
                    isError = true,
                    modifier = Modifier.testTag("alert-open-error"),
                )
            }
        }
        if (triageNotice.isPresent) {
            item(key = "notifications-triage") {
                NoticeSlot(triageNotice) { message ->
                    AccessibleStatusBanner(
                        text = message,
                        isError = true,
                        modifier = Modifier.testTag("notifications-triage-error"),
                    )
                }
            }
        }
        item {
            FilterRow(readFilter.label, NotificationReadFilter.entries.map { it.label }) { label ->
                readFilter = NotificationReadFilter.entries.first { it.label == label }
            }
            FilterRow(typeFilter.label, NotificationTypeFilter.entries.map { it.label }) { label ->
                typeFilter = NotificationTypeFilter.entries.first { it.label == label }
            }
            FilterRow(reasonFilter.label, NotificationReasonFilter.entries.map { it.label }) { label ->
                reasonFilter = NotificationReasonFilter.entries.first { it.label == label }
            }
            if (activeFilterCount > 0) {
                NotificationActiveFilterSummaryRow(
                    activeFilterCount = activeFilterCount,
                    onClearFilters = ::clearNotificationFilters,
                )
            }
        }
        if (offlineNotice.isPresent) {
            item(key = "notifications-offline") {
                NoticeSlot(offlineNotice) { offline ->
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (offline.isCache) OfflineCacheBadge(offline.cachedAtMillis)
                        if (offline.isSession) {
                            AccessibleStatusBanner(
                                text = "Ações de triagem online ficam indisponíveis no modo offline.",
                                isError = false,
                                modifier = Modifier.testTag("notifications-offline-triage-hint"),
                            )
                        }
                    }
                }
            }
        }
        if (sessionRestoring) item { Text("Restaurando sessão…") }
        if (loading && notifications.isEmpty()) item { CircularProgressIndicator() }
        if (errorNotice.isPresent) {
            item(key = "notifications-error") {
                NoticeSlot(errorNotice) { failure ->
                    GitHubErrorBanner(
                        message = failure.message,
                        retryAtEpochMillis = failure.retryAtEpochMillis,
                        retryEnabled = !loading,
                        retryButtonTag = "notifications-retry",
                        onRetry = { scope.launch { notificationsState.loadNext() } },
                    )
                }
            }
        }
        val filtered =
            filterNotifications(
                notifications = effectiveNotifications,
                readFilter = readFilter,
                typeFilter = typeFilter,
                reasonFilter = reasonFilter,
                justReadIds = justReadIds,
            )
        if (loaded && filtered.isEmpty() && errorMessage == null) {
            item {
                if (notifications.isEmpty()) {
                    Text(
                        "Nenhuma notificação.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    NotificationFilteredEmptyState(
                        loadedCount = effectiveNotifications.size,
                        hasNext = hasNext,
                        onClearFilters = ::clearNotificationFilters,
                    )
                }
            }
        }
        items(filtered, key = GitHubNotification::id) { notification ->
            val cardActions =
                NotificationCardActions(
                    onClick = {
                        if (notification.unread) {
                            markThreadAsReadOptimistic(notification)
                        }
                        if (appNavigator != null && session != null) {
                            val targetRoute =
                                resolveNotificationOriginRoute(notification, isOffline)
                                    ?: AppRoute.NotificationDetail(
                                        notification = notification,
                                        isOffline = isOffline,
                                    )
                            appNavigator.push(targetRoute)
                        } else {
                            val destination = notificationDestination(notification)
                            selectedNotification = notification
                            if (destination != GitHubNotificationDestination.Unavailable) {
                                originMode = NotificationOriginMode.ORIGIN
                                openedDirectlyFromCard = true
                            } else {
                                originMode = NotificationOriginMode.NONE
                                openedDirectlyFromCard = false
                            }
                        }
                    },
                    onMarkAsRead = { markThreadAsReadOptimistic(notification) },
                    onMarkAsDone = { removeThreadOptimistic(notification, ::markNotificationAsDone) },
                    onMute = { removeThreadOptimistic(notification, ::muteNotificationThread) },
                    overflow =
                        NotificationCardOverflowActions(
                            onOpenDetails = {
                                if (appNavigator != null && session != null) {
                                    appNavigator.push(
                                        AppRoute.NotificationDetail(
                                            notification = notification,
                                            isOffline = isOffline,
                                        ),
                                    )
                                } else {
                                    openedDirectlyFromCard = false
                                    originMode = NotificationOriginMode.NONE
                                    selectedNotification = notification
                                }
                            },
                            onOpenRepository = {
                                val repo = notificationRepository(notification)
                                if (appNavigator != null && session != null && repo != null) {
                                    appNavigator.push(
                                        AppRoute.RepositoryDetail(
                                            repository = repo,
                                            isOffline = isOffline,
                                            backContentDescription = "Voltar aos avisos",
                                        ),
                                    )
                                } else {
                                    selectedNotification = notification
                                    openedDirectlyFromCard = true
                                    originMode = NotificationOriginMode.REPOSITORY
                                }
                            },
                            onOpenReleases = {
                                val repo = notificationRepository(notification)
                                if (appNavigator != null && session != null && repo != null) {
                                    appNavigator.push(AppRoute.RepositoryReleases(repository = repo))
                                } else {
                                    selectedNotification = notification
                                    openedDirectlyFromCard = true
                                    originMode = NotificationOriginMode.RELEASES
                                }
                            },
                        ),
                )
            NotificationCard(
                notification = notification,
                actions = cardActions,
                isOffline = isOffline,
                isBusy = notification.id in pendingTriageIds || markingAllRead,
                modifier = itemMotion(canSlide = canCardsSlide),
            )
        }
        if (hasNext) {
            item {
                PagedLoadMoreButton(
                    label = "Carregar mais notificações",
                    loading = loading,
                    onClick = { scope.launch { notificationsState.loadNext() } },
                )
            }
        }
    }
}

private data class NotificationsOffline(
    val isCache: Boolean,
    val cachedAtMillis: Long?,
    val isSession: Boolean,
)

@Composable
private fun FilterRow(
    selected: String,
    options: List<String>,
    onSelect: (String) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            FilterChip(
                selected = selected == option,
                onClick = { onSelect(option) },
                label = { Text(option) },
                modifier = Modifier.minTouchTargetHeight(),
            )
        }
    }
}

/** Encolhe na hora ao marcar e volta se o GitHub recusar. O texto do cartão já diz se foi lida. */
@Composable
internal fun UnreadDot(
    isUnread: Boolean,
    modifier: Modifier = Modifier,
) {
    val shown = followed(if (isUnread) 1f else 0f)
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(10.dp).testTag("notification-unread-dot")) {
        drawCircle(color, radius = size.minDimension / 2 * shown)
    }
}

@Composable
private fun NotificationCard(
    notification: GitHubNotification,
    actions: NotificationCardActions,
    isOffline: Boolean,
    isBusy: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = actions.onClick)
                        .padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 12.dp)
                        .testTag("notification-card-${notification.id}"),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = notification.title ?: "Título indisponível",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    UnreadDot(notification.unread, Modifier.padding(top = 7.dp))
                }
                Text(
                    "${notification.repositoryFullName} · ${notificationTypeLabel(notification.subjectType)}",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp,
                )
                Text(
                    "${if (notification.unread) "Não lida" else "Lida"} · ${notificationReasonLabel(notification.reason)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                notification.updatedAt?.let { instant ->
                    Text(
                        notificationDateFormatter.format(instant),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            NotificationCardTriageRow(
                notification = notification,
                actions = actions,
                isOffline = isOffline,
                isBusy = isBusy,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NotificationDetail(
    modifier: Modifier,
    notification: GitHubNotification,
    onBack: () -> Unit,
    onOpenOrigin: () -> Unit,
    onOpenRepository: () -> Unit,
    onOpenReleases: () -> Unit,
    onAppearance: () -> Unit,
    onMarkAsRead: (() -> Unit)? = null,
    markingRead: Boolean = false,
    markReadError: String? = null,
    isActive: Boolean = true,
) {
    val destination = notificationDestination(notification)
    val hasValidRepository = notificationRepository(notification) != null
    BackHandler(enabled = isActive, onBack = onBack)
    ResponsiveScreenColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Voltar aos avisos")
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onAppearance) {
                Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
            }
        }
        Text("Detalhe da notificação", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
        Text(
            notification.title ?: "Título indisponível",
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.accessibleHeading(),
        )
        Text(notification.repositoryFullName, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(notificationTypeLabel(notification.subjectType), fontWeight = FontWeight.Medium)
        Text("${if (notification.unread) "Não lida" else "Lida"} · ${notificationReasonLabel(notification.reason)}")
        notification.updatedAt?.let { Text(notificationDateFormatter.format(it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        TextButton(
            onClick = onOpenOrigin,
            enabled = destination != GitHubNotificationDestination.Unavailable,
            modifier = Modifier.testTag("notification-open-origin"),
        ) { Text("Abrir item de origem") }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(
                onClick = onOpenRepository,
                enabled = hasValidRepository,
                modifier = Modifier.testTag("notification-open-repository"),
            ) {
                Text("Abrir repositório")
            }
            TextButton(
                onClick = onOpenReleases,
                enabled = hasValidRepository,
                modifier = Modifier.testTag("notification-open-releases"),
            ) {
                Text("Releases e APKs")
            }
        }
        if (destination == GitHubNotificationDestination.Unavailable) {
            Text("A origem desta notificação não está disponível.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            releaseDestinationFallbackReason(notification)?.let { reason ->
                AccessibleStatusBanner(
                    text = reason,
                    isError = false,
                    modifier = Modifier.testTag("notification-release-fallback-reason"),
                )
            }
        }
        if (notification.unread && onMarkAsRead != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onMarkAsRead,
                    enabled = !markingRead,
                    modifier = Modifier.testTag("notification-mark-read"),
                ) {
                    if (markingRead) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("Marcar como lida")
                }
            }
        }
        markReadError?.let { errorText ->
            AccessibleStatusBanner(
                text = errorText,
                isError = true,
            )
        }
    }
}

@Composable
internal fun GitHubNotificationDetailRoute(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession,
    notification: GitHubNotification,
    isOffline: Boolean,
    onBack: () -> Unit,
    onAppearance: () -> Unit,
    onSessionExpired: (GitHubSession) -> Unit,
    onNotificationMarkedRead: (GitHubNotification) -> Unit,
    isActive: Boolean,
) {
    val appNavigator = LocalAppNavigator.current
    val scope = rememberCoroutineScope()
    var currentNotification by rememberSaveable(notification.id, stateSaver = GitHubNotificationSaver) {
        mutableStateOf(notification)
    }
    var markingRead by remember(notification.id, session.accessToken) { mutableStateOf(false) }
    var markReadError by remember(notification.id, session.accessToken) { mutableStateOf<String?>(null) }
    var sessionExpiryReported by remember(session.accessToken) { mutableStateOf(false) }

    val activeNotification = currentNotification ?: notification
    val onMarkAsRead: (() -> Unit)? =
        if (activeNotification.unread) {
            {
                if (!markingRead) {
                    markingRead = true
                    markReadError = null
                    scope.launch {
                        val result =
                            withContext(Dispatchers.IO) {
                                markNotificationAsRead(client, session.accessToken, activeNotification.id)
                            }
                        withContext(Dispatchers.Main.immediate) {
                            markingRead = false
                            when (result) {
                                is MarkNotificationReadResult.Success -> {
                                    val updated = activeNotification.copy(unread = false)
                                    currentNotification = updated
                                    onNotificationMarkedRead(updated)
                                }

                                is MarkNotificationReadResult.Failure -> {
                                    markReadError = result.error.userMessage
                                    if (result.error == GitHubHttpError.UNAUTHORIZED && !sessionExpiryReported) {
                                        sessionExpiryReported = true
                                        onSessionExpired(session)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } else {
            null
        }

    NotificationDetail(
        modifier = modifier,
        notification = activeNotification,
        onBack = onBack,
        onOpenOrigin = {
            val target = resolveNotificationOriginRoute(activeNotification, isOffline)
            if (target != null) {
                appNavigator?.push(target)
            }
        },
        onOpenRepository = {
            notificationRepository(activeNotification)?.let { repo ->
                appNavigator?.push(
                    AppRoute.RepositoryDetail(
                        repository = repo,
                        isOffline = isOffline,
                        backContentDescription = "Voltar à notificação",
                    ),
                )
            }
        },
        onOpenReleases = {
            notificationRepository(activeNotification)?.let { repo ->
                appNavigator?.push(AppRoute.RepositoryReleases(repository = repo))
            }
        },
        onAppearance = onAppearance,
        onMarkAsRead = onMarkAsRead,
        markingRead = markingRead,
        markReadError = markReadError,
        isActive = isActive,
    )
}

internal fun resolveNotificationOriginRoute(
    notification: GitHubNotification,
    isOffline: Boolean,
): AppRoute? =
    when (val destination = notificationDestination(notification)) {
        is GitHubNotificationDestination.Issue -> {
            AppRoute.IssueDetail(
                issue =
                    GitHubIssue(
                        destination.number,
                        notification.title ?: "Título indisponível",
                        GitHubIssueState.OPEN,
                        destination.repository,
                        null,
                        emptyList(),
                        emptyList(),
                        notification.updatedAt,
                    ),
                isOffline = isOffline,
            )
        }

        is GitHubNotificationDestination.PullRequest -> {
            AppRoute.PullRequestDetail(
                pullRequest =
                    GitHubPullRequest(
                        destination.number,
                        notification.title ?: "Título indisponível",
                        GitHubPullRequestState.OPEN,
                        destination.repository,
                        null,
                        emptyList(),
                        notification.updatedAt,
                    ),
                isOffline = isOffline,
            )
        }

        is GitHubNotificationDestination.Release -> {
            notificationRepository(notification)?.let { repo ->
                AppRoute.RepositoryReleases(
                    repository = repo,
                    initialReleaseId = destination.releaseId,
                )
            }
        }

        is GitHubNotificationDestination.Repository -> {
            notificationRepository(notification)?.let { repo ->
                AppRoute.RepositoryDetail(
                    repository = repo,
                    isOffline = isOffline,
                    backContentDescription = "Voltar à notificação",
                )
            }
        }

        GitHubNotificationDestination.Unavailable -> {
            null
        }
    }

internal fun resolveNotificationAlertRoute(
    notification: GitHubNotification,
    isOffline: Boolean,
): AppRoute {
    val destination = notificationDestination(notification)
    if (destination is GitHubNotificationDestination.Release) {
        notificationRepository(notification)?.let { repo ->
            return AppRoute.RepositoryReleases(
                repository = repo,
                initialReleaseId = destination.releaseId,
            )
        }
    }
    if (notification.subjectType == "Release") {
        notificationRepository(notification)?.let { repo ->
            val fallbackMessage =
                releaseDestinationFallbackReason(notification)?.let { reason ->
                    "$reason Exibindo as releases de ${repo.fullName}."
                }
            return AppRoute.RepositoryReleases(
                repository = repo,
                initialReleaseFallbackMessage = fallbackMessage,
            )
        }
    }
    return resolveNotificationOriginRoute(notification, isOffline)
        ?: AppRoute.NotificationDetail(notification = notification, isOffline = isOffline)
}

@Composable
private fun NotificationOriginUnavailable(
    modifier: Modifier,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = onBack) { Text("Voltar à notificação") }
        Text("A origem desta notificação não está disponível.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val notificationDateFormatter =
    DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withLocale(Locale.forLanguageTag("pt-BR"))
        .withZone(ZoneId.systemDefault())

private fun notificationTypeLabel(type: String?): String =
    when (type) {
        "Issue" -> "Issue"
        "PullRequest" -> "Pull request"
        "Repository", null -> "Repositório"
        else -> "Outro"
    }

private fun notificationReasonLabel(reason: String): String =
    when (reason) {
        "assign" -> "Atribuída a você"
        "author" -> "Você criou esta conversa"
        "comment" -> "Novo comentário"
        "ci_activity" -> "Atividade de integração contínua"
        "invitation" -> "Convite"
        "manual" -> "Notificação direta"
        "mention" -> "Você foi mencionado"
        "review_requested" -> "Revisão solicitada"
        "security_alert" -> "Alerta de segurança"
        "state_change" -> "Estado alterado"
        "subscribed" -> "Você acompanha esta conversa"
        "team_mention" -> "Sua equipe foi mencionada"
        "your_activity" -> "Sua atividade"
        else -> "Outro motivo"
    }
