package com.playertwo.controlegithub

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.util.Consumer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val preferences = remember(context) { ThemePreferences(context) }
            val syncPreferences = remember(context) { SyncPreferences(context) }
            val favoritesStore = remember(context) { DataStoreRepositoryFavoritesStore(context) }
            val kanbanStore = remember(context) { DataStoreKanbanStore(context) }
            val recentRepositoriesStore = remember(context) { DataStoreRecentRepositoriesStore(context) }
            val favoriteOperations = remember { Mutex() }
            val apiClient = remember(context) { GitHubHttpClient() }
            val cacheStore = remember(context) { SQLiteGitHubCacheStore(context) }
            DisposableEffect(cacheStore) {
                onDispose { cacheStore.close() }
            }
            val draftStore = remember(context) { DataStoreMarkdownDraftStore(context) }
            val sessionCleanup =
                remember(
                    cacheStore,
                    draftStore,
                    recentRepositoriesStore,
                    kanbanStore,
                    favoritesStore,
                    favoriteOperations,
                ) {
                    SessionCleanup(
                        cacheStore = cacheStore,
                        draftStore = draftStore,
                        recentRepositoriesStore = recentRepositoriesStore,
                        kanbanStore = kanbanStore,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                    )
                }
            val cancelBackgroundWork =
                remember(this@MainActivity) {
                    {
                        SyncScheduler.cancel(this@MainActivity)
                        LocalNotificationManager.cancelAll(this@MainActivity)
                        cancelReleaseDownloads(this@MainActivity)
                    }
                }
            val sessions =
                remember(context) {
                    GitHubSessionManager(
                        SecureSessionStore(context),
                        GitHubOAuthClient(BuildConfig.GITHUB_OAUTH_CLIENT_ID, apiClient = apiClient),
                        cacheStore = cacheStore,
                    )
                }
            val themeMode by preferences.themeMode.collectAsState(initial = AppThemeMode.SYSTEM)
            val scope = rememberCoroutineScope()
            var preferenceError by remember { mutableStateOf(false) }
            var session by remember { mutableStateOf<GitHubSession?>(null) }
            var sessionRestoring by remember { mutableStateOf(true) }
            var sessionRetry by remember { mutableStateOf(false) }
            var sessionStorageError by remember { mutableStateOf(false) }
            var favoriteCleanupError by remember { mutableStateOf(false) }
            // Saveable: um atalho já consumido não pode voltar a mandar na navegação após girar a tela.
            var shortcutRequestPage by rememberSaveable {
                mutableStateOf(resolveAppShortcutPage(intent?.action, intent?.dataString))
            }
            var alertRequest by rememberSaveable {
                mutableStateOf(intent?.takeIf { it.action == LocalNotificationManager.OPEN_ALERT } ?: Intent())
            }
            DisposableEffect(this@MainActivity) {
                val listener =
                    Consumer<Intent> { newIntent ->
                        if (newIntent.action == LocalNotificationManager.OPEN_ALERT) {
                            alertRequest = newIntent
                        }
                        val resolved = resolveAppShortcutPage(newIntent.action, newIntent.dataString)
                        if (resolved != null) {
                            shortcutRequestPage = resolved
                        }
                    }
                addOnNewIntentListener(listener)
                onDispose { removeOnNewIntentListener(listener) }
            }

            val sessionRevalidator = remember(sessions) { SessionRevalidator(sessions::restore) }
            val currentSessionState = rememberUpdatedState(session)

            suspend fun applyRevalidatedSession(result: SessionRestoreResult) {
                when (result) {
                    is SessionRestoreResult.Restored -> {
                        session = result.session
                        if (!result.session.isOffline) {
                            SyncScheduler.schedule(
                                context = this@MainActivity,
                                preferences = syncPreferences,
                            )
                        }
                    }

                    SessionRestoreResult.SignedOut -> {
                        session = null
                    }

                    SessionRestoreResult.Retry -> {
                        // Keep the current offline session active until connectivity stabilizes.
                    }

                    SessionRestoreResult.CleanupFailed -> {
                        session = null
                        sessionStorageError = true
                    }
                }
            }

            suspend fun restoreSession() {
                sessionRestoring = true
                sessionRetry = false
                sessionStorageError = false
                val result = sessionRevalidator.restoreExclusive()
                if (result != null) {
                    when (result) {
                        is SessionRestoreResult.Restored -> {
                            session = result.session
                            if (!result.session.isOffline) {
                                SyncScheduler.schedule(
                                    context = this@MainActivity,
                                    preferences = syncPreferences,
                                )
                            }
                        }

                        SessionRestoreResult.SignedOut -> {
                            session = null
                        }

                        SessionRestoreResult.Retry -> {
                            sessionRetry = true
                        }

                        SessionRestoreResult.CleanupFailed -> {
                            session = null
                            sessionStorageError = true
                        }
                    }
                }
                sessionRestoring = false
            }

            suspend fun revalidateOfflineSession() {
                val result = sessionRevalidator.revalidateIfOffline(currentSessionState.value) ?: return
                applyRevalidatedSession(result)
            }

            DisposableEffect(this@MainActivity, sessionRevalidator) {
                val connectivityManager =
                    getSystemService(ConnectivityManager::class.java)
                val networkRequest =
                    NetworkRequest
                        .Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        .build()
                val callback =
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            scope.launch(Dispatchers.Main.immediate) {
                                if (currentSessionState.value?.isOffline == true) {
                                    revalidateOfflineSession()
                                }
                            }
                        }

                        override fun onCapabilitiesChanged(
                            network: Network,
                            networkCapabilities: NetworkCapabilities,
                        ) {
                            val validated =
                                networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                                    networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                            if (validated) {
                                scope.launch(Dispatchers.Main.immediate) {
                                    if (currentSessionState.value?.isOffline == true) {
                                        revalidateOfflineSession()
                                    }
                                }
                            }
                        }
                    }
                val callbackRegistered =
                    if (connectivityManager != null) {
                        runCatching {
                            connectivityManager.registerNetworkCallback(networkRequest, callback)
                            true
                        }.getOrDefault(false)
                    } else {
                        false
                    }
                val lifecycleObserver =
                    LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME && currentSessionState.value?.isOffline == true) {
                            scope.launch { revalidateOfflineSession() }
                        }
                    }
                lifecycle.addObserver(lifecycleObserver)
                onDispose {
                    lifecycle.removeObserver(lifecycleObserver)
                    if (callbackRegistered && connectivityManager != null) {
                        runCatching { connectivityManager.unregisterNetworkCallback(callback) }
                    }
                }
            }
            LaunchedEffect(sessions) {
                LocalNotificationManager.ensureChannel(this@MainActivity)
                restoreSession()
            }
            val darkSystemBars = appIsDark(themeMode, androidx.compose.foundation.isSystemInDarkTheme())
            DisposableEffect(darkSystemBars) {
                enableEdgeToEdge(
                    statusBarStyle =
                        if (darkSystemBars) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                        },
                    navigationBarStyle =
                        if (darkSystemBars) {
                            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                        },
                )
                onDispose {}
            }
            ControleTheme(themeMode) {
                val triggerOfflineReconnect: () -> Unit =
                    remember(scope, sessionRevalidator) {
                        {
                            scope.launch { revalidateOfflineSession() }
                        }
                    }
                CompositionLocalProvider(
                    LocalMarkdownDraftStore provides draftStore,
                    LocalOfflineReconnect provides triggerOfflineReconnect,
                ) {
                    ControleApp(
                        themeMode = themeMode,
                        preferenceError = preferenceError,
                        apiClient = apiClient,
                        session = session,
                        sessionRestoring = sessionRestoring,
                        sessionRetry = sessionRetry,
                        sessionStorageError = sessionStorageError,
                        favoriteCleanupError = favoriteCleanupError,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        cacheStore = cacheStore,
                        kanbanStore = kanbanStore,
                        recentRepositoriesStore = recentRepositoriesStore,
                        initialShortcutPage = shortcutRequestPage,
                        alertIntent = alertRequest.takeIf { it.action == LocalNotificationManager.OPEN_ALERT },
                        onAlertConsumed = { alertRequest = Intent() },
                        onShortcutConsumed = { shortcutRequestPage = null },
                        onRetrySession = { scope.launch { restoreSession() } },
                        onRetrySessionCleanup = {
                            scope.launch {
                                try {
                                    cancelBackgroundWork()
                                    sessions.logout()
                                    sessionStorageError = false
                                    sessionRetry = false
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    sessionStorageError = true
                                } finally {
                                    session = null
                                }
                            }
                        },
                        onConnected = { connected ->
                            try {
                                sessions.persist(connected)
                                session = connected
                                sessionStorageError = false
                                favoriteCleanupError = false
                                scope.launch {
                                    SyncScheduler.schedule(
                                        context = this@MainActivity,
                                        preferences = syncPreferences,
                                    )
                                }
                                true
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                sessionStorageError = true
                                false
                            }
                        },
                        onSessionExpired = { expired ->
                            scope.launch {
                                if (session?.accessToken == expired.accessToken) {
                                    cancelBackgroundWork()
                                    sessionCleanup.clearOnSessionExpired(expired.user.login)
                                    try {
                                        sessions.logout()
                                        sessionStorageError = false
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        sessionStorageError = true
                                    } finally {
                                        session = null
                                    }
                                }
                            }
                        },
                        onLogout = {
                            scope.launch {
                                val login = session?.user?.login
                                if (login == null) {
                                    try {
                                        sessions.logout()
                                        cancelBackgroundWork()
                                        sessionStorageError = false
                                        session = null
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        sessionStorageError = true
                                    }
                                    return@launch
                                }
                                when (
                                    sessionCleanup.logoutWithDeferredCleanup(
                                        login = login,
                                        logout = sessions::logout,
                                        cancelBackgroundWork = cancelBackgroundWork,
                                    )
                                ) {
                                    FavoriteLogoutResult.LOGGED_OUT -> {
                                        favoriteCleanupError = false
                                        sessionStorageError = false
                                        session = null
                                    }

                                    FavoriteLogoutResult.FAVORITES_NOT_CLEARED -> {
                                        favoriteCleanupError = true
                                    }

                                    FavoriteLogoutResult.SESSION_NOT_CLOSED -> {
                                        favoriteCleanupError = false
                                        sessionStorageError = true
                                    }

                                    FavoriteLogoutResult.RESTORE_FAILED -> {
                                        favoriteCleanupError = true
                                        sessionStorageError = true
                                    }
                                }
                            }
                        },
                        onThemeModeChange = { mode ->
                            scope.launch {
                                try {
                                    preferences.setThemeMode(mode)
                                    preferenceError = false
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    preferenceError = true
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ControleApp(
    themeMode: AppThemeMode,
    preferenceError: Boolean,
    apiClient: GitHubHttpClient,
    favoritesStore: RepositoryFavoritesStore,
    favoriteOperations: Mutex,
    session: GitHubSession?,
    sessionRestoring: Boolean,
    sessionRetry: Boolean,
    sessionStorageError: Boolean,
    favoriteCleanupError: Boolean,
    onRetrySession: () -> Unit,
    onRetrySessionCleanup: () -> Unit,
    onConnected: suspend (GitHubSession) -> Boolean,
    onSessionExpired: (GitHubSession) -> Unit,
    onLogout: () -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
    cacheStore: GitHubCacheStore? = null,
    kanbanStore: KanbanStore? = null,
    recentRepositoriesStore: RecentRepositoriesStore? = null,
    initialShortcutPage: Int? = null,
    onShortcutConsumed: () -> Unit = {},
    alertIntent: Intent? = null,
    onAlertConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val activeRecentRepositoriesStore =
        remember(context, recentRepositoriesStore) {
            recentRepositoriesStore ?: DataStoreRecentRepositoriesStore(context)
        }
    var started by rememberSaveable { mutableStateOf(shouldAutoEnterDashboard(session, sessionRestoring)) }
    var hadActiveSession by rememberSaveable { mutableStateOf(shouldAutoEnterDashboard(session, sessionRestoring)) }
    var appearanceOpen by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(0) }
    var workAreaPullRequests by rememberSaveable { mutableStateOf(false) }
    var workAreaKanban by rememberSaveable { mutableStateOf(false) }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var routeStack by rememberSaveable(stateSaver = AppRouteStackSaver) {
        mutableStateOf(emptyList<AppRoute>())
    }
    var markdownRouteDepthExceeded by remember { mutableStateOf(false) }
    var repositoryRefreshVersion by remember { mutableIntStateOf(0) }
    var readNotificationIds by remember(session?.user?.login) { mutableStateOf(emptySet<String>()) }
    var logoutConfirm by rememberSaveable { mutableStateOf(false) }
    var repositorySessionExpired by remember { mutableStateOf(false) }
    var routeSessionLogin by rememberSaveable { mutableStateOf(session?.user?.login) }
    var routeSessionToken by remember { mutableStateOf(session?.accessToken) }
    val homeState =
        remember(session?.user?.login, session?.accessToken) {
            GitHubHomeState(
                initialLogin = session?.user?.login,
                initialAccessToken = session?.accessToken,
                initialProfile = session?.initialProfile,
            )
        }
    LaunchedEffect(initialShortcutPage, alertIntent, session, sessionRestoring) {
        val requestedPage = if (alertIntent != null) 3 else initialShortcutPage
        if (requestedPage != null && session != null && !sessionRestoring) {
            started = true
            page = requestedPage
            workAreaPullRequests = false
            workAreaKanban = false
            selectedName = null
            appearanceOpen = false
            routeStack = emptyList()
            markdownRouteDepthExceeded = false
            onShortcutConsumed()
        }
    }
    LaunchedEffect(session, sessionRestoring) {
        if (sessionRestoring) return@LaunchedEffect
        if (shouldAutoEnterDashboard(session, sessionRestoring)) {
            started = true
            hadActiveSession = true
        } else if (shouldResetToWelcomeOnSessionChange(hadActiveSession, session, sessionRestoring)) {
            started = false
            page = 0
            selectedName = null
            workAreaPullRequests = false
            workAreaKanban = false
            routeStack = emptyList()
            markdownRouteDepthExceeded = false
            hadActiveSession = false
        }
    }
    LaunchedEffect(session?.accessToken, session?.user?.login, sessionRestoring) {
        if (sessionRestoring) return@LaunchedEffect
        val currentLogin = session?.user?.login
        val currentToken = session?.accessToken
        if (shouldClearRoutesOnSessionChange(routeSessionLogin, routeSessionToken, currentLogin, currentToken)) {
            routeStack = emptyList()
            markdownRouteDepthExceeded = false
            appearanceOpen = false
        }
        routeSessionLogin = currentLogin
        routeSessionToken = currentToken
    }
    val connectAndPersist: suspend (GitHubSession) -> Boolean = { connected ->
        val saved = onConnected(connected)
        if (saved) {
            repositorySessionExpired = false
            started = true
        }
        saved
    }
    val appNavigator =
        remember {
            object : AppNavigator {
                override fun push(route: AppRoute) {
                    routeStack = pushAppRoute(routeStack, route)
                    markdownRouteDepthExceeded = false
                }

                override fun pop() {
                    routeStack = popAppRoute(routeStack)
                    markdownRouteDepthExceeded = false
                }

                override fun replaceTop(route: AppRoute) {
                    routeStack = replaceTopAppRoute(routeStack, route)
                    markdownRouteDepthExceeded = false
                }
            }
        }
    val selected = DemoData.repositories.firstOrNull { it.name == selectedName }
    val keyboardOpen = WindowInsets.isImeVisible
    val rootBackAction =
        resolveRootBackAction(
            started = started,
            appearanceOpen = appearanceOpen,
            hasDemoSelection = selected != null,
            page = page,
            hasRoutes = routeStack.isNotEmpty(),
            hasActiveSession = session != null,
        )
    BackHandler(enabled = rootBackAction != RootBackAction.NONE) {
        when (rootBackAction) {
            RootBackAction.CLOSE_APPEARANCE -> {
                appearanceOpen = false
            }

            RootBackAction.CLEAR_DEMO_SELECTION -> {
                selectedName = null
            }

            RootBackAction.RETURN_TO_HOME_TAB -> {
                page = 0
                workAreaPullRequests = false
                workAreaKanban = false
            }

            RootBackAction.EXIT_DEMO_TO_WELCOME -> {
                started = false
            }

            RootBackAction.NONE -> {
                Unit
            }
        }
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
        if (shouldShowFloatingBottomBar(started = started, appearanceOpen = appearanceOpen, hasRoutes = routeStack.isNotEmpty(), keyboardOpen = keyboardOpen)) {
            Box(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(32.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 8.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0, 0, 0, 0)) {
                        val labels = listOf("Início", "Repos", "Trabalho", "Avisos")
                        val icons = listOf(Icons.Outlined.Home, AppIcons.Folder, Icons.Outlined.CheckCircle, Icons.Outlined.Notifications)
                        labels.forEachIndexed { index, label ->
                            NavigationBarItem(
                                selected = page == index,
                                onClick = {
                                    page = index
                                    selectedName = null
                                    workAreaPullRequests = false
                                    workAreaKanban = false
                                },
                                icon = { Icon(icons[index], contentDescription = null) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }
        }
    }) { padding ->
        CompositionLocalProvider(
            LocalRecentRepositoriesStore provides activeRecentRepositoriesStore,
            LocalAppNavigator provides appNavigator,
            LocalGitHubMarkdownNavigator provides { destination ->
                val currentSession = session
                if (currentSession != null) {
                    val updatedStack =
                        appendMarkdownAppRoute(
                            stack = routeStack,
                            destination = destination,
                            isOffline = currentSession.isOffline,
                        )
                    if (updatedStack == null) {
                        markdownRouteDepthExceeded = true
                    } else {
                        routeStack = updatedStack
                        markdownRouteDepthExceeded = false
                    }
                }
            },
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier.fillMaxSize().then(
                            if (routeStack.isNotEmpty() || appearanceOpen) {
                                Modifier.clearAndSetSemantics { }
                            } else {
                                Modifier
                            },
                        ),
                    ) {
                        if (!started) {
                            Welcome(
                                Modifier.padding(padding),
                                sessionRestoring,
                                sessionRetry,
                                sessionStorageError,
                                onRetrySession,
                                onRetrySessionCleanup,
                                connectAndPersist,
                                onAppearance = { appearanceOpen = true },
                                onStart = { started = true },
                            )
                        } else if (page == 1 && selected == null) {
                            GitHubRepositoriesScreen(
                                modifier = Modifier.padding(padding),
                                client = apiClient,
                                session = session,
                                sessionRestoring = sessionRestoring,
                                sessionStorageError = sessionStorageError,
                                sessionExpired = repositorySessionExpired,
                                favoritesStore = favoritesStore,
                                favoriteCleanupError = favoriteCleanupError,
                                favoriteOperations = favoriteOperations,
                                cacheStore = cacheStore,
                                onConnected = connectAndPersist,
                                onSessionExpired = { expired ->
                                    repositorySessionExpired = true
                                    onSessionExpired(expired)
                                },
                                onLogout = {
                                    repositorySessionExpired = false
                                    logoutConfirm = true
                                },
                                onAppearance = { appearanceOpen = true },
                            )
                        } else if (page == 0 && selected == null && session != null) {
                            GitHubHomeScreen(
                                modifier = Modifier.padding(padding),
                                client = apiClient,
                                session = session,
                                sessionRestoring = sessionRestoring,
                                onOpenRepositories = { page = 1 },
                                onSessionExpired = onSessionExpired,
                                onLogout = { logoutConfirm = true },
                                onAppearance = { appearanceOpen = true },
                                cacheStore = cacheStore,
                                homeState = homeState,
                            )
                        } else if (page == 2 && selected == null && workAreaPullRequests) {
                            GitHubPullRequestsScreen(
                                modifier = Modifier.padding(padding),
                                client = apiClient,
                                session = session,
                                sessionRestoring = sessionRestoring,
                                sessionStorageError = sessionStorageError,
                                cacheStore = cacheStore,
                                onConnected = connectAndPersist,
                                onSessionExpired = onSessionExpired,
                                onAppearance = { appearanceOpen = true },
                                onShowIssues = {
                                    workAreaPullRequests = false
                                    workAreaKanban = false
                                },
                                onShowKanban = {
                                    workAreaPullRequests = false
                                    workAreaKanban = true
                                },
                            )
                        } else if (page == 2 && selected == null) {
                            GitHubIssuesScreen(
                                modifier = Modifier.padding(padding),
                                client = apiClient,
                                session = session,
                                sessionRestoring = sessionRestoring,
                                sessionStorageError = sessionStorageError,
                                cacheStore = cacheStore,
                                onConnected = connectAndPersist,
                                onSessionExpired = onSessionExpired,
                                onAppearance = { appearanceOpen = true },
                                onShowPullRequests = {
                                    workAreaPullRequests = true
                                    workAreaKanban = false
                                },
                                kanbanStore = kanbanStore,
                                initialKanban = workAreaKanban,
                            )
                        } else if (page == 3 && session != null) {
                            GitHubNotificationsScreen(
                                modifier = Modifier.padding(padding),
                                client = apiClient,
                                session = session,
                                sessionRestoring = sessionRestoring,
                                cacheStore = cacheStore,
                                onSessionExpired = onSessionExpired,
                                onAppearance = { appearanceOpen = true },
                                alertIntent = alertIntent,
                                onAlertConsumed = onAlertConsumed,
                                externalReadNotificationIds = readNotificationIds,
                            )
                        } else {
                            val demoListState = rememberLazyListState()
                            LaunchedEffect(page, selectedName) { demoListState.scrollToItem(0) }
                            LazyColumn(
                                modifier = Modifier.padding(padding).fillMaxSize(),
                                state = demoListState,
                                contentPadding = PaddingValues(24.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                item {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("CONTROLE / GITHUB", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        IconButton(onClick = { appearanceOpen = true }) {
                                            Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
                                        }
                                    }
                                    Spacer(Modifier.height(48.dp))
                                    Text(
                                        if (selected != null) selected.name else listOf("Seu centro de comando", "Repositórios", "Seu trabalho", "Notificações")[page],
                                        fontSize = 28.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.accessibleHeading(),
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(session?.let { "Conta conectada: @${it.user.login}" } ?: "Nenhuma conta conectada", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                                    session?.let { Text(it.user.profileUrl, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) }
                                    session?.let { TextButton(onClick = { logoutConfirm = true }) { Text("Sair da conta") } }
                                    if (sessionRestoring) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                    if (sessionRetry) TextButton(onClick = onRetrySession) { Text("Tentar restaurar sessão") }
                                    if (sessionStorageError) Text("A sessão saiu da tela, mas o armazenamento seguro informou falha.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                                    if (sessionStorageError) TextButton(onClick = onRetrySessionCleanup) { Text("Tentar limpar a sessão") }
                                    if (session == null) Text("Modo demonstração · dados fictícios", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                                }
                                if (selected != null) {
                                    item { TextButton(onClick = { selectedName = null }) { Text("← Voltar") } }
                                    item {
                                        Panel {
                                            Text(selected.description, fontSize = 18.sp)
                                            Spacer(Modifier.height(16.dp))
                                            Text("${selected.language}  ·  ${selected.stars} estrelas  ·  ${selected.issues} issues", color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                    item {
                                        Section("Visão geral")
                                        Text("Branch principal: main\nVisibilidade: público\nÚltima atividade: hoje (exemplo)", color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 28.sp)
                                    }
                                    item { WorkCard("#18", "Preparar primeira versão Android", "Issue · planejamento") }
                                    item { WorkCard("#12", "Adicionar tema e navegação", "Pull request · em revisão") }
                                } else {
                                    when (page) {
                                        0 -> {
                                            item {
                                                Panel {
                                                    Text("BOM DIA, DEVELOPER", color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, letterSpacing = 1.sp)
                                                    Spacer(Modifier.height(10.dp))
                                                    Text("Menos abas.\nMais clareza.", fontSize = 32.sp, fontWeight = FontWeight.Bold)
                                                    Spacer(Modifier.height(12.dp))
                                                    Text("Acompanhe o que precisa de você em um só lugar.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            item {
                                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                    Metric("3", "Repositórios", Modifier.weight(1f))
                                                    Metric("13", "Issues abertas", Modifier.weight(1f))
                                                }
                                            }
                                            item {
                                                Section("Precisa da sua atenção")
                                                WorkCard("PR #12", "Revisar navegação Android", "controlegithub · há 2 horas")
                                            }
                                            item { Section("Seus repositórios") }
                                            items(DemoData.repositories.take(2)) { repo -> RepoCard(repo) { selectedName = repo.name } }
                                        }

                                        3 -> {
                                            item { Section("Caixa de entrada") }
                                            item { WorkCard("REVISÃO", "Uma revisão está esperando", "controlegithub · PR #12") }
                                            item { WorkCard("MENÇÃO", "Você foi mencionado em uma issue", "ideias_standard · issue #7") }
                                            item { Text("Exemplos de notificações. Nenhuma conta está conectada.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    val activeSession = session
                    if (activeSession != null) {
                        Box(Modifier.padding(padding).fillMaxSize()) {
                            routeStack.forEachIndexed { routeIndex, route ->
                                val isActive = routeIndex == routeStack.lastIndex && !appearanceOpen
                                key(routeIndex, route) {
                                    Surface(
                                        modifier =
                                            Modifier
                                                .fillMaxSize()
                                                .zIndex(routeIndex.toFloat())
                                                .then(if (isActive) Modifier else Modifier.clearAndSetSemantics { }),
                                        color = MaterialTheme.colorScheme.background,
                                    ) {
                                        val popRoute = { appNavigator.pop() }
                                        when (route) {
                                            is AppRoute.RepositoryDetail -> {
                                                GitHubRepositoryDetailScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    session = activeSession,
                                                    repository = route.repository,
                                                    onBack = popRoute,
                                                    backContentDescription = route.backContentDescription,
                                                    onSessionExpired = onSessionExpired,
                                                    onAppearance = { appearanceOpen = true },
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    cacheStore = cacheStore,
                                                    isActive = isActive,
                                                    externalRefreshVersion = repositoryRefreshVersion,
                                                )
                                            }

                                            is AppRoute.RepositoryActions -> {
                                                GitHubActionsScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    accessToken = activeSession.accessToken,
                                                    repository = route.repository,
                                                    onBack = popRoute,
                                                    onSessionExpired = { onSessionExpired(activeSession) },
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    isActive = isActive,
                                                )
                                            }

                                            is AppRoute.RepositoryCreateIssue -> {
                                                GitHubCreateIssueScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    accessToken = activeSession.accessToken,
                                                    repositoryFullName = route.repositoryFullName,
                                                    accountLogin = activeSession.user.login,
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    onIssueCreated = {
                                                        repositoryRefreshVersion++
                                                        appNavigator.pop()
                                                    },
                                                    onCancel = popRoute,
                                                    onSessionExpired = { onSessionExpired(activeSession) },
                                                    isActive = isActive,
                                                )
                                            }

                                            is AppRoute.RepositoryWork -> {
                                                GitHubRepositoryWorkScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    session = activeSession,
                                                    repository = route.repository,
                                                    cacheStore = cacheStore,
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    onBack = popRoute,
                                                    onCreateIssue = {
                                                        appNavigator.push(
                                                            AppRoute.RepositoryCreateIssue(
                                                                repositoryFullName = route.repository.fullName,
                                                                isOffline = route.isOffline || activeSession.isOffline,
                                                            ),
                                                        )
                                                    },
                                                    onSessionExpired = onSessionExpired,
                                                    onAppearance = { appearanceOpen = true },
                                                    isActive = isActive,
                                                    externalRefreshVersion = repositoryRefreshVersion,
                                                )
                                            }

                                            is AppRoute.RepositoryCodeBrowser -> {
                                                GitHubCodeBrowserScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    accessToken = activeSession.accessToken,
                                                    owner = route.owner,
                                                    name = route.name,
                                                    defaultBranch = route.defaultBranch,
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    onBack = popRoute,
                                                    onSessionExpired = { onSessionExpired(activeSession) },
                                                    isActive = isActive,
                                                )
                                            }

                                            is AppRoute.RepositoryCommits -> {
                                                GitHubCommitsScreen(
                                                    client = apiClient,
                                                    accessToken = activeSession.accessToken,
                                                    target =
                                                        GitHubCommitsTarget(
                                                            owner = route.owner,
                                                            name = route.name,
                                                            defaultBranch = route.defaultBranch,
                                                            isOffline = route.isOffline || activeSession.isOffline,
                                                            isActive = isActive,
                                                            cacheStore = cacheStore,
                                                            accountLogin = activeSession.user.login,
                                                        ),
                                                    callbacks =
                                                        GitHubCommitsCallbacks(
                                                            onBack = popRoute,
                                                            onSessionExpired = { onSessionExpired(activeSession) },
                                                        ),
                                                )
                                            }

                                            is AppRoute.RepositoryCommitDetail -> {
                                                GitHubCommitDetailScreen(
                                                    client = apiClient,
                                                    accessToken = activeSession.accessToken,
                                                    target =
                                                        GitHubCommitDetailTarget(
                                                            owner = route.owner,
                                                            name = route.name,
                                                            sha = route.sha,
                                                            isOffline = route.isOffline || activeSession.isOffline,
                                                            isActive = isActive,
                                                        ),
                                                    callbacks =
                                                        GitHubCommitDetailCallbacks(
                                                            onBack = popRoute,
                                                            onSessionExpired = { onSessionExpired(activeSession) },
                                                        ),
                                                )
                                            }

                                            is AppRoute.RepositoryReleases -> {
                                                GitHubReleasesScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    accessToken = activeSession.accessToken,
                                                    repository = route.repository,
                                                    cacheStore = cacheStore,
                                                    accountLogin = activeSession.user.login,
                                                    initialReleaseId = route.initialReleaseId,
                                                    initialReleaseFallbackMessage = route.initialReleaseFallbackMessage,
                                                    onBack = popRoute,
                                                    onSessionExpired = { onSessionExpired(activeSession) },
                                                    isActive = isActive,
                                                )
                                            }

                                            is AppRoute.IssueDetail -> {
                                                GitHubIssueDetailScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    session = activeSession,
                                                    issue = route.issue,
                                                    onBack = popRoute,
                                                    onSessionExpired = onSessionExpired,
                                                    onAppearance = { appearanceOpen = true },
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    cacheStore = cacheStore,
                                                    isActive = isActive,
                                                )
                                            }

                                            is AppRoute.PullRequestDetail -> {
                                                GitHubPullRequestDetailScreen(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    session = activeSession,
                                                    pullRequest = route.pullRequest,
                                                    onBack = popRoute,
                                                    onSessionExpired = onSessionExpired,
                                                    onAppearance = { appearanceOpen = true },
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    cacheStore = cacheStore,
                                                    isActive = isActive,
                                                )
                                            }

                                            is AppRoute.NotificationDetail -> {
                                                GitHubNotificationDetailRoute(
                                                    modifier = Modifier,
                                                    client = apiClient,
                                                    session = activeSession,
                                                    notification = route.notification,
                                                    isOffline = route.isOffline || activeSession.isOffline,
                                                    onBack = popRoute,
                                                    onAppearance = { appearanceOpen = true },
                                                    onSessionExpired = onSessionExpired,
                                                    onNotificationMarkedRead = { updated ->
                                                        readNotificationIds = readNotificationIds + updated.id
                                                        appNavigator.replaceTop(route.copy(notification = updated))
                                                    },
                                                    isActive = isActive,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (appearanceOpen) {
                        Surface(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .zIndex((routeStack.size + MAX_GITHUB_MARKDOWN_ROUTE_DEPTH + 1).toFloat()),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            Box(Modifier.padding(padding).fillMaxSize()) {
                                AppearanceScreen(
                                    Modifier,
                                    themeMode,
                                    preferenceError,
                                    onBack = { appearanceOpen = false },
                                    onThemeModeChange = onThemeModeChange,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (logoutConfirm) {
        LogoutConfirmation(
            storageError = sessionStorageError,
            onDismiss = { logoutConfirm = false },
            onConfirm = {
                logoutConfirm = false
                onLogout()
            },
        )
    }
    if (markdownRouteDepthExceeded) {
        AlertDialog(
            onDismissRequest = { markdownRouteDepthExceeded = false },
            title = { Text("Limite de navegação atingido") },
            text = { Text("Volte a um destino anterior para continuar navegando por links internos.") },
            confirmButton = {
                TextButton(onClick = { markdownRouteDepthExceeded = false }) { Text("Entendi") }
            },
        )
    }
}

internal enum class RootBackAction {
    CLOSE_APPEARANCE,
    CLEAR_DEMO_SELECTION,
    RETURN_TO_HOME_TAB,
    EXIT_DEMO_TO_WELCOME,
    NONE,
}

internal fun shouldAutoEnterDashboard(
    session: GitHubSession?,
    sessionRestoring: Boolean,
): Boolean = session != null && !sessionRestoring

internal fun shouldResetToWelcomeOnSessionChange(
    hadActiveSession: Boolean,
    session: GitHubSession?,
    sessionRestoring: Boolean,
): Boolean = hadActiveSession && session == null && !sessionRestoring

internal fun resolveRootBackAction(
    started: Boolean,
    appearanceOpen: Boolean,
    hasDemoSelection: Boolean,
    page: Int,
    hasRoutes: Boolean,
    hasActiveSession: Boolean,
): RootBackAction =
    when {
        appearanceOpen -> RootBackAction.CLOSE_APPEARANCE
        !started || hasRoutes -> RootBackAction.NONE
        hasDemoSelection -> RootBackAction.CLEAR_DEMO_SELECTION
        page != 0 -> RootBackAction.RETURN_TO_HOME_TAB
        !hasActiveSession -> RootBackAction.EXIT_DEMO_TO_WELCOME
        else -> RootBackAction.NONE
    }

@Composable
internal fun Welcome(
    modifier: Modifier,
    sessionRestoring: Boolean,
    sessionRetry: Boolean,
    sessionStorageError: Boolean,
    onRetrySession: () -> Unit,
    onRetrySessionCleanup: () -> Unit,
    onConnected: suspend (GitHubSession) -> Boolean,
    onAppearance: () -> Unit,
    onStart: () -> Unit,
) {
    ResponsiveScreenColumn(
        modifier = modifier,
        contentPadding = PaddingValues(28.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        fillViewport = true,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("CONTROLE / GITHUB", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, letterSpacing = 2.sp, modifier = Modifier.weight(1f))
            IconButton(onClick = onAppearance) {
                Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
            }
        }
        Column {
            Icon(AppIcons.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
            Spacer(Modifier.height(28.dp))
            Text("Seu código.\nSua visão.\nSeu controle.", fontSize = 44.sp, lineHeight = 50.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(20.dp))
            Text("Repositórios, issues e pull requests.\nTudo encontra seu lugar, no seu Android.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 17.sp, lineHeight = 26.sp)
        }
        Column {
            Spacer(Modifier.height(16.dp))
            if (sessionRestoring) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Restaurando sessão segura…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (sessionRetry) {
                Text("Não foi possível validar a sessão agora. Ela continua protegida no dispositivo.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                TextButton(onClick = onRetrySession) { Text("Tentar novamente") }
            }
            if (sessionStorageError) Text("Não foi possível atualizar o armazenamento seguro da sessão.", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            if (sessionStorageError) TextButton(onClick = onRetrySessionCleanup) { Text("Tentar limpar a sessão") }
            GitHubSignIn(onConnected, enabled = !sessionRestoring)
            Spacer(Modifier.height(12.dp))
            Button(onClick = onStart, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp)) {
                Text("Explorar demonstração", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LogoutConfirmation(
    storageError: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sair do GitHub?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Isso remove a sessão e os dados privados deste dispositivo. A autorização do aplicativo continuará ativa no GitHub até ser revogada nas configurações da conta.")
                TextButton(onClick = {
                    openExternalUriSafely(context, "https://github.com/settings/connections/applications/${BuildConfig.GITHUB_OAUTH_CLIENT_ID}")
                }) { Text("Abrir autorizações do GitHub") }
                if (storageError) Text("O armazenamento seguro informou uma falha na operação anterior.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Sair") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), content = content)
    }
}

@Composable
private fun Metric(
    value: String,
    label: String,
    modifier: Modifier,
) {
    Column(modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(18.dp)).padding(18.dp)) {
        Text(value, fontSize = 30.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Section(title: String) {
    Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun RepoCard(
    repo: Repository,
    onClick: () -> Unit,
) {
    Surface(onClick = onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("playertwo1 /", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            Text(repo.name, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(repo.description, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            Text("● ${repo.language}    ☆ ${repo.stars}    ◉ ${repo.issues}", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun WorkCard(
    badge: String,
    title: String,
    subtitle: String,
) {
    Panel {
        Text(badge, color = MaterialTheme.colorScheme.primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    }
}

@Composable
internal fun AppearanceScreen(
    modifier: Modifier,
    selectedMode: AppThemeMode,
    preferenceError: Boolean,
    onBack: () -> Unit,
    onThemeModeChange: (AppThemeMode) -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Voltar")
            }
            Text("Aparência", fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.accessibleHeading())
        }
        Spacer(Modifier.height(24.dp))
        Text("Tema do aplicativo", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text("Escolha como o ControleGitHub deve aparecer.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        AppThemeMode.entries.forEach { mode ->
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .minTouchTargetHeight()
                        .selectable(
                            selected = selectedMode == mode,
                            role = Role.RadioButton,
                            onClick = { onThemeModeChange(mode) },
                        ).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selectedMode == mode, onClick = null)
                Spacer(Modifier.width(12.dp))
                Text(mode.label, fontSize = 16.sp)
            }
        }
        if (preferenceError) {
            Spacer(Modifier.height(12.dp))
            AccessibleStatusBanner(
                text = "Não foi possível salvar a preferência. O app continuará usando o tema atual.",
                isError = true,
                modifier = Modifier.testTag("appearance_preference_error"),
            )
        }
    }
}
