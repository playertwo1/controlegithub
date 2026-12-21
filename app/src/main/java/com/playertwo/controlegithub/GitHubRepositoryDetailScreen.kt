package com.playertwo.controlegithub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GitHubRepositoryDetailScreen(
    modifier: Modifier,
    client: GitHubHttpClient,
    session: GitHubSession,
    repository: GitHubRepository,
    onBack: () -> Unit,
    backContentDescription: String = "Voltar aos repositórios",
    onSessionExpired: (GitHubSession) -> Unit,
    onAppearance: () -> Unit,
    isOffline: Boolean = session.isOffline,
    cacheStore: GitHubCacheStore? = null,
    isActive: Boolean = true,
    initialReleasesOpen: Boolean = false,
    initialReleaseId: Long? = null,
    initialReleaseFallbackMessage: String? = null,
    externalRefreshVersion: Int = 0,
) {
    val appNavigator = LocalAppNavigator.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val recentStore =
        LocalRecentRepositoriesStore.current ?: remember(context) {
            DataStoreRecentRepositoriesStore(context)
        }
    var refreshVersion by remember(repository.id, session.accessToken) { mutableIntStateOf(0) }
    var result by remember(repository.id, session.accessToken) {
        mutableStateOf<GitHubRepositoryDetailResult?>(null)
    }
    var loading by remember(repository.id, session.accessToken) { mutableStateOf(false) }
    val loader =
        remember(client, session.accessToken, cacheStore, session.user.login) {
            GitHubRepositoryDetailLoader(
                client = client,
                accessToken = session.accessToken,
                cacheStore = cacheStore,
                accountLogin = session.user.login,
            )
        }
    val offlineReconnect = LocalOfflineReconnect.current
    val socialClient =
        remember(client, session.accessToken) {
            GitHubRepositorySocialClient(client, session.accessToken)
        }
    val coroutineScope = rememberCoroutineScope()
    var initialStarred by remember(repository.id, session.accessToken) {
        mutableStateOf<Boolean?>(null)
    }
    var socialState by remember(repository.id, session.accessToken) {
        mutableStateOf<GitHubRepositorySocialState?>(null)
    }
    var socialBusy by remember(repository.id, session.accessToken) { mutableStateOf(false) }
    var socialError by remember(repository.id, session.accessToken) { mutableStateOf<String?>(null) }

    var actionsOpen by rememberSaveable(repository.id, repository.fullName, session.user.login) { mutableStateOf(false) }
    if (actionsOpen) {
        GitHubActionsScreen(
            modifier = modifier,
            client = client,
            accessToken = session.accessToken,
            repository = repository,
            onBack = { actionsOpen = false },
            onSessionExpired = { onSessionExpired(session) },
            isOffline = isOffline || (result as? GitHubRepositoryDetailResult.Loaded)?.isOfflineCache == true,
        )
        return
    }

    var createIssueOpen by rememberSaveable(repository.id, repository.fullName, session.user.login) { mutableStateOf(false) }
    var createdIssueBanner by rememberSaveable(
        repository.id,
        repository.fullName,
        session.user.login,
        stateSaver = GitHubIssueSaver,
    ) { mutableStateOf<GitHubIssue?>(null) }
    var selectedCreatedIssue by rememberSaveable(
        repository.id,
        repository.fullName,
        session.user.login,
        stateSaver = GitHubIssueSaver,
    ) { mutableStateOf<GitHubIssue?>(null) }
    if (createIssueOpen) {
        GitHubCreateIssueScreen(
            modifier = modifier,
            client = client,
            accessToken = session.accessToken,
            repositoryFullName = repository.fullName,
            accountLogin = session.user.login,
            isOffline = isOffline,
            onIssueCreated = { created ->
                createIssueOpen = false
                createdIssueBanner = created
                refreshVersion++
            },
            onCancel = { createIssueOpen = false },
            onSessionExpired = { onSessionExpired(session) },
        )
        return
    }
    val openCreatedIssue = selectedCreatedIssue
    if (openCreatedIssue != null) {
        GitHubIssueDetailScreen(
            modifier = modifier,
            client = client,
            session = session,
            issue = openCreatedIssue,
            onBack = { selectedCreatedIssue = null },
            onSessionExpired = onSessionExpired,
            onAppearance = onAppearance,
            isOffline = isOffline,
            isActive = isActive,
        )
        return
    }

    var releasesOpen by rememberSaveable(
        repository.id,
        repository.fullName,
        session.user.login,
        initialReleasesOpen,
        initialReleaseId,
        initialReleaseFallbackMessage,
    ) {
        mutableStateOf(initialReleasesOpen)
    }
    var pendingInitialReleaseId by rememberSaveable(
        repository.id,
        session.accessToken,
        initialReleaseId,
    ) {
        mutableStateOf(initialReleaseId)
    }
    var pendingInitialReleaseFallback by rememberSaveable(
        repository.id,
        session.accessToken,
        initialReleaseFallbackMessage,
    ) {
        mutableStateOf(initialReleaseFallbackMessage)
    }
    var workOpen by rememberSaveable(repository.id, repository.fullName, session.user.login) { mutableStateOf(false) }
    var codeOpen by rememberSaveable(repository.id, repository.fullName, session.user.login) { mutableStateOf(false) }
    var codeBranch by rememberSaveable(repository.id, repository.fullName, session.user.login) { mutableStateOf<String?>(null) }
    var commitsOpen by rememberSaveable(
        repository.id,
        repository.fullName,
        session.user.login,
    ) { mutableStateOf(false) }
    var commitsBranch by rememberSaveable(
        repository.id,
        repository.fullName,
        session.user.login,
    ) { mutableStateOf<String?>(null) }
    var commitsOffline by rememberSaveable(
        repository.id,
        repository.fullName,
        session.user.login,
    ) { mutableStateOf(false) }
    if (workOpen) {
        GitHubRepositoryWorkScreen(
            modifier = modifier,
            client = client,
            session = session,
            repository = repository,
            cacheStore = cacheStore,
            isOffline = isOffline,
            onBack = { workOpen = false },
            onIssueCreated = { refreshVersion++ },
            onSessionExpired = onSessionExpired,
            onAppearance = onAppearance,
            isActive = isActive,
        )
        return
    }
    if (codeOpen) {
        GitHubCodeBrowserScreen(
            modifier = modifier,
            client = client,
            accessToken = session.accessToken,
            owner = repository.owner,
            name = repository.name,
            defaultBranch = codeBranch,
            isOffline = isOffline,
            onBack = { codeOpen = false },
            onSessionExpired = { onSessionExpired(session) },
        )
        return
    }
    if (commitsOpen) {
        GitHubCommitsScreen(
            client = client,
            accessToken = session.accessToken,
            target =
                GitHubCommitsTarget(
                    owner = repository.owner,
                    name = repository.name,
                    defaultBranch = commitsBranch,
                    isOffline = commitsOffline,
                    isActive = isActive,
                    cacheStore = cacheStore,
                    accountLogin = session.user.login,
                ),
            callbacks =
                GitHubCommitsCallbacks(
                    onBack = { commitsOpen = false },
                    onSessionExpired = { onSessionExpired(session) },
                ),
            modifier = modifier,
        )
        return
    }
    if (releasesOpen) {
        GitHubReleasesScreen(
            modifier = modifier,
            client = client,
            accessToken = session.accessToken,
            repository = repository,
            cacheStore = cacheStore,
            accountLogin = session.user.login,
            initialReleaseId = pendingInitialReleaseId,
            initialReleaseFallbackMessage = pendingInitialReleaseFallback,
            onBack = {
                releasesOpen = false
                pendingInitialReleaseId = null
                pendingInitialReleaseFallback = null
            },
            onSessionExpired = { onSessionExpired(session) },
        )
        return
    }

    BackHandler(enabled = isActive, onBack = onBack)
    LaunchedEffect(loader, socialClient, repository.id, refreshVersion, externalRefreshVersion, isOffline) {
        loading = true
        socialError = null
        val socialDeferred =
            if (!isOffline) {
                async { socialClient.loadState(repository.owner, repository.name) }
            } else {
                null
            }
        val loadedResult = loader.load(repository)
        withContext(Dispatchers.Main.immediate) {
            result = loadedResult
            loading = false
        }
        if (
            loadedResult is GitHubRepositoryDetailResult.Loaded &&
            !loadedResult.isOfflineCache &&
            loadedResult.readme !is GitHubReadmeResult.Failed
        ) {
            val loadedSocial = socialDeferred?.await()
            withContext(Dispatchers.Main.immediate) {
                when (loadedSocial) {
                    is GitHubRepositorySocialResult.Loaded -> {
                        initialStarred = loadedSocial.state.starred
                        socialState = loadedSocial.state
                    }

                    is GitHubRepositorySocialResult.Failed -> {
                        if (loadedSocial.error == GitHubHttpError.UNAUTHORIZED) {
                            onSessionExpired(session)
                        } else {
                            socialError = loadedSocial.message
                        }
                    }

                    null -> {
                        Unit
                    }
                }
            }
        } else {
            socialDeferred?.cancel()
        }
    }
    LaunchedEffect(result, repository.id, repository.fullName, session.user.login) {
        val expired =
            when (val current = result) {
                is GitHubRepositoryDetailResult.Failed -> {
                    current.error == GitHubHttpError.UNAUTHORIZED
                }

                is GitHubRepositoryDetailResult.Loaded -> {
                    (current.readme as? GitHubReadmeResult.Failed)?.error == GitHubHttpError.UNAUTHORIZED
                }

                null -> {
                    false
                }
            }
        if (expired) {
            onSessionExpired(session)
            return@LaunchedEffect
        }
        val detail = (result as? GitHubRepositoryDetailResult.Loaded)?.detail
        if (detail != null) {
            val parts = detail.fullName.split('/')
            if (parts.size == 2) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        recentStore.recordVisit(
                            session.user.login,
                            RecentRepositoryEntry(
                                id = detail.id,
                                owner = parts[0],
                                name = parts[1],
                                fullName = detail.fullName,
                                isPrivate = detail.visibility == "private",
                            ),
                        )
                    }
                }
            }
        }
    }

    ResponsiveScreenColumn(
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = backContentDescription)
            }
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = {
                    val branch = (result as? GitHubRepositoryDetailResult.Loaded)?.detail?.defaultBranch
                    if (appNavigator != null) {
                        appNavigator.push(
                            AppRoute.RepositoryCodeBrowser(
                                owner = repository.owner,
                                name = repository.name,
                                defaultBranch = branch,
                                isOffline = isOffline,
                            ),
                        )
                    } else {
                        codeBranch = branch
                        codeOpen = true
                    }
                },
                enabled = result is GitHubRepositoryDetailResult.Loaded,
                modifier = Modifier.testTag("code_browser_button"),
            ) {
                Text("Código")
            }
            IconButton(onClick = onAppearance) {
                Icon(Icons.Outlined.Settings, contentDescription = "Configurações de aparência")
            }
            IconButton(onClick = { refreshVersion++ }, enabled = !loading) {
                Icon(Icons.Outlined.Refresh, contentDescription = "Atualizar detalhe")
            }
        }
        Text(
            repository.fullName,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.accessibleHeading(),
        )
        val webRepositoryName =
            (result as? GitHubRepositoryDetailResult.Loaded)?.detail?.fullName ?: repository.fullName
        githubRepositoryBrowserUrl(webRepositoryName)?.let { url ->
            TextButton(
                onClick = { openExternalUriSafely(context, url) },
                modifier = Modifier.testTag("repository_browser_button"),
            ) {
                Text("Abrir no navegador")
            }
        }

        val createdIssue = createdIssueBanner
        if (createdIssue != null) {
            AccessibleStatusBanner(
                text = "Issue #${createdIssue.number} criada",
                modifier = Modifier.testTag("repo_detail_created_issue_banner"),
                actions = {
                    TextButton(
                        onClick = {
                            createdIssueBanner = null
                            selectedCreatedIssue = createdIssue
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier =
                            Modifier
                                .minTouchTargetHeight()
                                .testTag("repo_detail_created_issue_open_button"),
                    ) {
                        Text("Abrir issue")
                    }
                },
            )
        }

        val current = result
        val isFallbackOffline =
            current is GitHubRepositoryDetailResult.Failed &&
                current.error != GitHubHttpError.UNAUTHORIZED &&
                (isOffline || session.isOffline)
        val effectiveOffline =
            isOffline ||
                (current is GitHubRepositoryDetailResult.Loaded && current.isOfflineCache) ||
                isFallbackOffline
        val displayedDetail =
            when {
                current is GitHubRepositoryDetailResult.Loaded -> current.detail
                isFallbackOffline -> repository.toFallbackDetail()
                else -> null
            }
        val displayedReadme =
            when {
                current is GitHubRepositoryDetailResult.Loaded -> current.readme
                isFallbackOffline -> GitHubReadmeResult.Failed(GitHubHttpError.NETWORK)
                else -> null
            }
        val displayedCachedAt = (current as? GitHubRepositoryDetailResult.Loaded)?.cachedAtMillis

        when {
            current == null -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("Carregando detalhes do GitHub…")
                }
            }

            current is GitHubRepositoryDetailResult.Failed && !isFallbackOffline -> {
                DetailError(current.error, current.retryAtEpochMillis, enabled = !loading) { refreshVersion++ }
            }

            displayedDetail != null && displayedReadme != null -> {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (effectiveOffline) {
                        OfflineCacheBadge(
                            cachedAtMillis = displayedCachedAt,
                            message =
                                if (isFallbackOffline) {
                                    "Modo offline · Exibindo resumo salvo em memória · Reconecta automaticamente"
                                } else {
                                    null
                                },
                            onReconnect = {
                                offlineReconnect?.invoke()
                                refreshVersion++
                            },
                        )
                    }
                    val displayedStars =
                        displayedDetail.stars?.let { baseStars ->
                            val activeSocial = socialState
                            val initial = initialStarred
                            val delta =
                                when {
                                    activeSocial == null || initial == null -> 0L
                                    activeSocial.starred && !initial -> 1L
                                    !activeSocial.starred && initial -> -1L
                                    else -> 0L
                                }
                            (baseStars + delta).coerceAtLeast(0L)
                        }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                displayedDetail.description?.takeIf(String::isNotBlank) ?: "Sem descrição",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = socialState?.starred == true,
                                    onClick = {
                                        val activeSocial = socialState ?: return@FilterChip
                                        if (socialBusy || effectiveOffline) return@FilterChip
                                        val parts = displayedDetail.fullName.split('/')
                                        val owner = if (parts.size == 2) parts[0] else repository.owner
                                        val name = if (parts.size == 2) parts[1] else repository.name
                                        val targetStarred = !activeSocial.starred
                                        socialBusy = true
                                        socialError = null
                                        coroutineScope.launch {
                                            val outcome =
                                                withContext(Dispatchers.IO) {
                                                    socialClient.setStarred(
                                                        owner = owner,
                                                        repo = name,
                                                        targetStarred = targetStarred,
                                                        currentWatching = activeSocial.watching,
                                                    )
                                                }
                                            withContext(Dispatchers.Main.immediate) {
                                                socialBusy = false
                                                when (outcome) {
                                                    is GitHubRepositorySocialResult.Loaded -> {
                                                        socialState = outcome.state
                                                    }

                                                    is GitHubRepositorySocialResult.Failed -> {
                                                        if (outcome.error == GitHubHttpError.UNAUTHORIZED) {
                                                            onSessionExpired(session)
                                                        } else {
                                                            socialError = outcome.message
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    enabled = !effectiveOffline && !socialBusy && socialState != null,
                                    label = {
                                        Text(
                                            if (socialState?.starred == true) "Com estrela no GitHub" else "Estrela no GitHub",
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier.minTouchTargetHeight().testTag("repo_star_button"),
                                )
                                FilterChip(
                                    selected = socialState?.watching == true,
                                    onClick = {
                                        val activeSocial = socialState ?: return@FilterChip
                                        if (socialBusy || effectiveOffline) return@FilterChip
                                        val parts = displayedDetail.fullName.split('/')
                                        val owner = if (parts.size == 2) parts[0] else repository.owner
                                        val name = if (parts.size == 2) parts[1] else repository.name
                                        val targetWatching = !activeSocial.watching
                                        socialBusy = true
                                        socialError = null
                                        coroutineScope.launch {
                                            val outcome =
                                                withContext(Dispatchers.IO) {
                                                    socialClient.setWatching(
                                                        owner = owner,
                                                        repo = name,
                                                        targetWatching = targetWatching,
                                                        currentStarred = activeSocial.starred,
                                                    )
                                                }
                                            withContext(Dispatchers.Main.immediate) {
                                                socialBusy = false
                                                when (outcome) {
                                                    is GitHubRepositorySocialResult.Loaded -> {
                                                        socialState = outcome.state
                                                    }

                                                    is GitHubRepositorySocialResult.Failed -> {
                                                        if (outcome.error == GitHubHttpError.UNAUTHORIZED) {
                                                            onSessionExpired(session)
                                                        } else {
                                                            socialError = outcome.message
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    enabled = !effectiveOffline && !socialBusy && socialState != null,
                                    label = {
                                        Text(
                                            if (socialState?.watching == true) "Acompanhando" else "Acompanhar",
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier.minTouchTargetHeight().testTag("repo_watch_button"),
                                )
                            }
                            socialError?.let { errorMessage ->
                                AccessibleStatusBanner(
                                    text = errorMessage,
                                    isError = true,
                                    modifier = Modifier.testTag("repo_social_error"),
                                )
                            }
                            ResponsiveKeyValueRow("Visibilidade", displayedDetail.visibility?.visibilityLabel())
                            ResponsiveKeyValueRow("Branch padrão", displayedDetail.defaultBranch)
                            ResponsiveKeyValueRow("Estrelas", displayedStars?.toString())
                            ResponsiveKeyValueRow("Forks", displayedDetail.forks?.toString())
                            ResponsiveKeyValueRow(
                                "Issues + PRs abertas",
                                displayedDetail.openIssuesAndPullRequests?.toString(),
                            )
                            ResponsiveKeyValueRow("Último push", displayedDetail.pushedAt?.let(::formatPushTime))
                            ResponsiveKeyValueRow(
                                "Saúde",
                                repositoryHealth(
                                    displayedDetail.pushedAt,
                                    displayedDetail.archived,
                                    confirmedEmpty = displayedDetail.confirmedEmpty,
                                ).summary,
                            )
                        }
                    }
                    val mutedOfflineColors =
                        if (effectiveOffline) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            ButtonDefaults.buttonColors()
                        }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (appNavigator != null) {
                                    appNavigator.push(
                                        AppRoute.RepositoryActions(
                                            repository = repository,
                                            isOffline = effectiveOffline,
                                        ),
                                    )
                                } else {
                                    actionsOpen = true
                                }
                            },
                            colors = mutedOfflineColors,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("GitHub Actions")
                        }
                        Button(
                            onClick = {
                                if (appNavigator != null) {
                                    appNavigator.push(
                                        AppRoute.RepositoryCreateIssue(
                                            repositoryFullName = repository.fullName,
                                            isOffline = effectiveOffline,
                                        ),
                                    )
                                } else {
                                    createIssueOpen = true
                                }
                            },
                            colors = mutedOfflineColors,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Nova issue")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                if (appNavigator != null) {
                                    appNavigator.push(
                                        AppRoute.RepositoryWork(
                                            repository = repository,
                                            isOffline = effectiveOffline,
                                        ),
                                    )
                                } else {
                                    workOpen = true
                                }
                            },
                            modifier = Modifier.weight(1f).testTag("repository_work_button"),
                        ) {
                            Text("Issues e PRs")
                        }
                        Button(
                            onClick = {
                                if (appNavigator != null) {
                                    appNavigator.push(AppRoute.RepositoryReleases(repository))
                                } else {
                                    releasesOpen = true
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Releases e APKs")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                val branch = displayedDetail.defaultBranch
                                if (appNavigator != null) {
                                    appNavigator.push(
                                        AppRoute.RepositoryCommits(
                                            owner = repository.owner,
                                            name = repository.name,
                                            defaultBranch = branch,
                                            isOffline = effectiveOffline,
                                        ),
                                    )
                                } else {
                                    commitsBranch = branch
                                    commitsOffline = effectiveOffline
                                    commitsOpen = true
                                }
                            },
                            colors = mutedOfflineColors,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .minTouchTargetHeight()
                                    .testTag("repository_commits_button"),
                        ) {
                            Text("Commits")
                        }
                    }
                    when (displayedReadme) {
                        is GitHubReadmeResult.Found -> {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                AccessibleSectionHeading("README")
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    GitHubMarkdownContent(
                                        markdown = displayedReadme.text.ifBlank { "O README está vazio." },
                                        contentPadding = PaddingValues(18.dp),
                                        repositoryImages =
                                            displayedDetail.defaultBranch?.let { branch ->
                                                val ownerAndName = displayedDetail.fullName.split('/', limit = 2)
                                                ownerAndName.takeIf { it.size == 2 }?.let {
                                                    GitHubMarkdownRepositoryImages(it[0], it[1], branch)
                                                }
                                            },
                                    )
                                }
                            }
                        }

                        GitHubReadmeResult.Missing -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AccessibleSectionHeading("README")
                                Text("README não encontrado para este repositório.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        is GitHubReadmeResult.Failed -> {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                AccessibleSectionHeading("README")
                                if (effectiveOffline && displayedReadme.error == GitHubHttpError.NETWORK) {
                                    Text(
                                        "README indisponível no modo offline sem cache salvo.",
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    DetailError(
                                        displayedReadme.error,
                                        displayedReadme.retryAtEpochMillis,
                                        enabled = !loading,
                                    ) { refreshVersion++ }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (loading && result != null) {
            Text("Atualizando dados…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DetailError(
    error: GitHubHttpError,
    retryAtEpochMillis: Long?,
    enabled: Boolean,
    onRetry: () -> Unit,
) {
    GitHubErrorBanner(
        message = error.userMessage,
        retryAtEpochMillis = retryAtEpochMillis,
        retryEnabled = enabled,
        onRetry = onRetry,
    )
}

private fun String.visibilityLabel(): String =
    when (lowercase(Locale.ROOT)) {
        "public" -> "Público"
        "private" -> "Privado"
        "internal" -> "Interno"
        else -> "Indisponível"
    }

private fun formatPushTime(instant: java.time.Instant): String =
    DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withLocale(Locale.forLanguageTag("pt-BR"))
        .withZone(ZoneId.systemDefault())
        .format(instant)
