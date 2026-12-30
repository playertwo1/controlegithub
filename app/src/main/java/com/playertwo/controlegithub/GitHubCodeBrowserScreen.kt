@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val COPY_FEEDBACK_DURATION_MS = 2_500L

private enum class CodeSearchMode { FILES, CODE }

internal enum class CodePaneKind { OFFLINE, NO_REF, LOADING, ERROR, DIRECTORY, FILE, NONE }

/** O que o painel mostra. Quem sai de cena guarda os próprios dados até terminar o movimento. */
internal data class CodePane(
    val path: String,
    val ref: String?,
    val step: Int,
    val listing: CodeListing?,
    val error: String?,
    val kind: CodePaneKind = CodePaneKind.NONE,
) {
    val key: String get() = "$kind:$ref:$path"
    val isPlace: Boolean
        get() = kind != CodePaneKind.OFFLINE && kind != CodePaneKind.NO_REF && kind != CodePaneKind.NONE
}

internal fun codePane(
    content: CodePane,
    isOffline: Boolean,
    isLoading: Boolean,
): CodePane =
    content.copy(
        kind =
            when {
                isOffline -> CodePaneKind.OFFLINE
                content.ref.isNullOrBlank() -> CodePaneKind.NO_REF
                isLoading && content.listing == null -> CodePaneKind.LOADING
                content.error != null -> CodePaneKind.ERROR
                content.listing is CodeListing.Directory -> CodePaneKind.DIRECTORY
                content.listing is CodeListing.File -> CodePaneKind.FILE
                else -> CodePaneKind.NONE
            },
    )

internal fun codePathDepth(path: String): Int = path.split('/').count(String::isNotEmpty)

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
internal fun GitHubCodeBrowserScreen(
    modifier: Modifier = Modifier,
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    defaultBranch: String?,
    isOffline: Boolean = false,
    onBack: () -> Unit,
    onSessionExpired: () -> Unit,
    isActive: Boolean = true,
    onCopyText: ((String) -> Unit)? = null,
    onShareUrl: ((String) -> Unit)? = null,
    shareUrl: (Context, String) -> Boolean = ::shareCodeFileUrlSafely,
    onOpenInGitHub: ((String) -> Unit)? = null,
) {
    var path by rememberSaveable(owner, name, defaultBranch) { mutableStateOf("") }
    var ref by rememberSaveable(owner, name, defaultBranch) { mutableStateOf(defaultBranch) }
    var listing by remember(owner, name, defaultBranch) { mutableStateOf<CodeListing?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    // Direção da última mudança de pasta: 1 entra, -1 volta, 0 só troca.
    var paneStep by remember { mutableIntStateOf(0) }
    LaunchedEffect(isOffline) { if (isOffline) paneStep = 0 }
    var refs by remember(owner, name) { mutableStateOf(listOfNotNull(defaultBranch)) }
    var refLoadFailed by remember(owner, name, defaultBranch) { mutableStateOf(false) }
    var refRetry by remember(owner, name, defaultBranch) { mutableIntStateOf(0) }
    var choosingRef by rememberSaveable(owner, name, defaultBranch) { mutableStateOf(false) }
    var pendingLink by rememberSaveable(
        owner,
        name,
        defaultBranch,
        stateSaver = GitHubMarkdownExternalLinkSaver,
    ) { mutableStateOf<GitHubMarkdownLinkTarget.External?>(null) }
    var browserUnavailable by rememberSaveable(owner, name, defaultBranch) { mutableStateOf(false) }
    var searchOpen by rememberSaveable(owner, name, defaultBranch) { mutableStateOf(false) }
    var searchMode by rememberSaveable(owner, name, defaultBranch) { mutableStateOf(CodeSearchMode.FILES) }
    var searchQuery by rememberSaveable(owner, name, defaultBranch) { mutableStateOf("") }
    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val offlineReconnect = LocalOfflineReconnect.current
    val activeRef = ref
    var treeFiles by remember(owner, name, activeRef) { mutableStateOf<RepoTreeFiles?>(null) }
    var treeLoading by remember(owner, name, activeRef) { mutableStateOf(false) }
    var treeError by remember(owner, name, activeRef) { mutableStateOf<String?>(null) }
    var treeRetry by remember(owner, name, activeRef) { mutableIntStateOf(0) }
    var codeSearchResults by remember(owner, name) { mutableStateOf<CodeSearchPage?>(null) }
    var codeSearchSubmittedQuery by rememberSaveable(owner, name) { mutableStateOf("") }
    var codeSearchLoading by remember(owner, name) { mutableStateOf(false) }
    var codeSearchLoadingMore by remember(owner, name) { mutableStateOf(false) }
    var codeSearchError by remember(owner, name) { mutableStateOf<String?>(null) }
    var codeSearchLoadMoreError by remember(owner, name) { mutableStateOf<String?>(null) }
    var codeSearchPage by remember(owner, name) { mutableIntStateOf(1) }
    var codeSearchExhausted by remember(owner, name) { mutableStateOf(false) }
    var codeSearchRetry by remember(owner, name) { mutableIntStateOf(0) }
    var loadedCodeSearchKey by remember(owner, name) { mutableStateOf<String?>(null) }
    var codeSearchVersion by rememberSaveable(owner, name) { mutableIntStateOf(0) }
    val resultsCascade = rememberCascade(codeSearchVersion, isReady = codeSearchResults != null)
    var branchSwitchNotice by remember(owner, name, defaultBranch) { mutableStateOf<String?>(null) }
    var feedbackMessage by remember(owner, name, activeRef, path) { mutableStateOf<String?>(null) }
    var feedbackVersion by remember(owner, name, activeRef, path) { mutableIntStateOf(0) }

    LaunchedEffect(feedbackVersion) {
        if (feedbackVersion > 0 && feedbackMessage != null) {
            delay(COPY_FEEDBACK_DURATION_MS)
            feedbackMessage = null
        }
    }

    fun showFeedback(message: String) {
        feedbackMessage = message
        feedbackVersion++
    }

    fun copyWithFeedback(
        label: String,
        value: String,
        confirmation: String,
    ) {
        val copied =
            if (onCopyText != null) {
                onCopyText(value)
                true
            } else {
                copyTextToClipboard(context, label, value)
            }
        showFeedback(if (copied) confirmation else "Não foi possível copiar.")
    }

    fun shareFileUrl(rawUrl: String) {
        val validUrl = validateCodeHtmlUrl(rawUrl) ?: return
        if (onShareUrl != null) {
            onShareUrl(validUrl)
        } else if (!shareUrl(context, validUrl)) {
            showFeedback("Não foi possível compartilhar o link.")
        }
    }

    fun openFileInGitHub(rawUrl: String) {
        val validUrl = validateCodeHtmlUrl(rawUrl) ?: return
        if (onOpenInGitHub != null) {
            onOpenInGitHub(validUrl)
        } else {
            openExternalUriSafely(context, validUrl)
        }
    }

    fun navigateToPath(target: String) {
        if (target != path) {
            paneStep = codePathDepth(target).compareTo(codePathDepth(path))
            listing = null
            error = null
            if (!isOffline && !activeRef.isNullOrBlank()) {
                loading = true
            }
            path = target
        }
    }

    fun submitCodeSearch() {
        val trimmed = searchQuery.trim()
        if (isOffline || trimmed.isEmpty()) return
        keyboardController?.hide()
        codeSearchSubmittedQuery = trimmed
        codeSearchResults = null
        codeSearchError = null
        codeSearchLoadMoreError = null
        codeSearchPage = 1
        codeSearchExhausted = false
        codeSearchLoadingMore = false
        loadedCodeSearchKey = null
        codeSearchVersion++
    }

    fun loadMoreCodeSearch() {
        val current = codeSearchResults
        val canLoadMore =
            !isOffline &&
                !codeSearchLoading &&
                !codeSearchLoadingMore &&
                current != null &&
                current.items.size < minOf(current.totalCount, MAX_CODE_SEARCH_RESULTS) &&
                !codeSearchExhausted
        if (canLoadMore) {
            codeSearchLoadMoreError = null
            codeSearchPage++
        }
    }

    fun handleBack() {
        when {
            searchOpen -> searchOpen = false
            path.isNotEmpty() -> navigateToPath(parentCodePath(path))
            else -> onBack()
        }
    }

    BackHandler(enabled = isActive, onBack = ::handleBack)
    LaunchedEffect(searchOpen, searchMode, activeRef, isOffline, treeRetry) {
        val shouldLoadTree =
            searchOpen && searchMode == CodeSearchMode.FILES && !isOffline && !activeRef.isNullOrBlank()
        if (!shouldLoadTree || treeFiles != null) return@LaunchedEffect
        val targetRef = activeRef ?: return@LaunchedEffect
        treeLoading = true
        treeError = null
        when (
            val result =
                withContext(Dispatchers.IO) {
                    loadRepoTreeFiles(client, accessToken, owner, name, targetRef)
                }
        ) {
            is RepoTreeLoad.Found -> treeFiles = result.tree
            RepoTreeLoad.Unauthorized -> onSessionExpired()
            is RepoTreeLoad.RateLimited -> treeError = result.message
            is RepoTreeLoad.Failed -> treeError = result.message
        }
        treeLoading = false
    }
    LaunchedEffect(codeSearchSubmittedQuery, codeSearchVersion, codeSearchPage, codeSearchRetry, isOffline) {
        if (isOffline || codeSearchSubmittedQuery.isBlank()) return@LaunchedEffect
        val requestKey = "$codeSearchVersion:$codeSearchPage:$codeSearchRetry:$codeSearchSubmittedQuery"
        if (loadedCodeSearchKey == requestKey) return@LaunchedEffect
        val isPagination = codeSearchPage > 1 && codeSearchResults != null
        if (isPagination) {
            codeSearchLoadingMore = true
            codeSearchLoadMoreError = null
        } else {
            codeSearchLoading = true
            codeSearchError = null
            codeSearchLoadMoreError = null
        }
        when (
            val result =
                withContext(Dispatchers.IO) {
                    loadRepoCodeSearch(
                        client = client,
                        accessToken = accessToken,
                        owner = owner,
                        name = name,
                        query = codeSearchSubmittedQuery,
                        page = codeSearchPage,
                    )
                }
        ) {
            is CodeSearchLoad.Found -> {
                val previous = codeSearchResults
                if (isPagination && previous != null) {
                    val merged = mergeCodeSearchPages(previous, result.page)
                    codeSearchResults = merged
                    codeSearchExhausted = result.page.items.isEmpty() || merged.items.size == previous.items.size
                } else {
                    codeSearchResults = result.page
                    codeSearchExhausted = result.page.items.isEmpty()
                }
                loadedCodeSearchKey = requestKey
            }

            CodeSearchLoad.Unauthorized -> {
                onSessionExpired()
            }

            is CodeSearchLoad.RateLimited -> {
                if (isPagination) {
                    codeSearchLoadMoreError = result.message
                } else {
                    codeSearchError = result.message
                }
            }

            is CodeSearchLoad.Failed -> {
                if (isPagination) {
                    codeSearchLoadMoreError = result.message
                } else {
                    codeSearchError = result.message
                }
            }
        }
        if (isPagination) {
            codeSearchLoadingMore = false
        } else {
            codeSearchLoading = false
        }
    }
    LaunchedEffect(owner, name, accessToken, isOffline, refRetry) {
        if (isOffline || defaultBranch.isNullOrBlank()) {
            refLoadFailed = false
            return@LaunchedEffect
        }
        refLoadFailed = false
        when (val result = loadRepositoryRefs(client, accessToken, owner, name, defaultBranch)) {
            CodeRefsLoad.Unauthorized -> {
                onSessionExpired()
            }

            is CodeRefsLoad.Loaded -> {
                refLoadFailed = result.partialFailure
                refs = result.refs
            }
        }
    }
    LaunchedEffect(path, activeRef, isOffline, retry) {
        if (isOffline || activeRef.isNullOrBlank()) return@LaunchedEffect
        loading = true
        error = null
        when (
            val result =
                withContext(Dispatchers.IO) {
                    loadCodeListing(client, accessToken, owner, name, path, activeRef)
                }
        ) {
            is CodeLoad.Found -> {
                listing = result.listing
            }

            CodeLoad.Unauthorized -> {
                onSessionExpired()
            }

            is CodeLoad.Failed -> {
                listing = null
                error = result.message
            }
        }
        loading = false
    }

    Column(modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccessibleScreenHeader(
            title = "Código",
            titleStyle = MaterialTheme.typography.titleLarge,
            onBack = ::handleBack,
        ) {
            IconButton(
                onClick = { searchOpen = !searchOpen },
                enabled = activeRef != null,
                modifier = Modifier.testTag("code_search_toggle_button"),
            ) {
                Icon(
                    imageVector = if (searchOpen) Icons.Outlined.Close else Icons.Outlined.Search,
                    contentDescription = if (searchOpen) "Fechar busca" else "Buscar no repositório",
                )
            }
            TextButton(
                onClick = { choosingRef = true },
                enabled = activeRef != null,
                modifier = Modifier.minTouchTargetHeight().testTag("code_ref_button"),
            ) {
                Text(activeRef ?: "Sem ref")
            }
        }
        if (searchOpen) {
            CodeSearchPanel(
                mode = searchMode,
                query = searchQuery,
                activeRef = activeRef,
                defaultBranch = defaultBranch,
                isOffline = isOffline,
                offlineReconnect = offlineReconnect,
                treeFiles = treeFiles,
                treeLoading = treeLoading,
                treeError = treeError,
                codeSearchResults = codeSearchResults,
                resultsCascade = resultsCascade,
                codeSearchSubmittedQuery = codeSearchSubmittedQuery,
                codeSearchLoading = codeSearchLoading,
                codeSearchLoadingMore = codeSearchLoadingMore,
                codeSearchError = codeSearchError,
                codeSearchLoadMoreError = codeSearchLoadMoreError,
                codeSearchExhausted = codeSearchExhausted,
                onModeChange = { searchMode = it },
                onQueryChange = { searchQuery = it },
                onSubmitCodeSearch = ::submitCodeSearch,
                onLoadMoreCodeSearch = ::loadMoreCodeSearch,
                onRetryLoadMoreCodeSearch = {
                    if (!isOffline && !codeSearchLoadingMore) {
                        codeSearchLoadMoreError = null
                        codeSearchRetry++
                    }
                },
                onRetryTree = {
                    treeFiles = null
                    treeRetry++
                },
                onRetryCodeSearch = ::submitCodeSearch,
                onOpenPath = { targetPath ->
                    searchOpen = false
                    navigateToPath(targetPath)
                },
                onOpenCodeMatch = { targetPath ->
                    searchOpen = false
                    val switchedToDefaultBranch = !defaultBranch.isNullOrBlank() && activeRef != defaultBranch
                    if (switchedToDefaultBranch) {
                        ref = defaultBranch
                        listing = null
                        error = null
                        if (!isOffline) {
                            loading = true
                        }
                        branchSwitchNotice = "Branch alterada para $defaultBranch para abrir o resultado da busca."
                    } else {
                        branchSwitchNotice = null
                    }
                    paneStep = 0
                    navigateToPath(targetPath)
                },
            )
            return@Column
        }
        val pathSegments = path.split('/').filter(String::isNotEmpty)
        AccessibleBreadcrumbBar(
            segments =
                buildList {
                    add(BreadcrumbSegment(label = name, onClick = { navigateToPath("") }, testTag = "code_breadcrumb_root"))
                    pathSegments.forEachIndexed { index, segment ->
                        val target = pathSegments.take(index + 1).joinToString("/")
                        add(BreadcrumbSegment(label = segment, onClick = { navigateToPath(target) }, testTag = "code_breadcrumb_$index"))
                    }
                },
        )
        branchSwitchNotice?.let { notice ->
            AccessibleStatusBanner(
                text = notice,
                isError = false,
                actionLabel = "Fechar",
                actionTestTag = "code_branch_switch_notice_dismiss",
                onAction = { branchSwitchNotice = null },
                modifier = Modifier.testTag("code_branch_switch_notice"),
            )
        }
        if (!isOffline && !activeRef.isNullOrBlank() && refLoadFailed) {
            AccessibleStatusBanner(
                text = "Não foi possível carregar branches e tags.",
                isError = true,
                actionLabel = "Tentar novamente",
                actionTestTag = "code_refs_retry_button",
                onAction = { refRetry++ },
                modifier = Modifier.testTag("code_refs_error_banner"),
            )
        }
        val pane =
            codePane(
                CodePane(path = path, ref = activeRef, step = paneStep, listing = listing, error = error),
                isOffline = isOffline,
                isLoading = loading,
            )
        CodePaneMotion(pane, Modifier.weight(1f).fillMaxWidth()) { pane ->
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (pane.kind) {
                    CodePaneKind.OFFLINE -> {
                        AccessibleStatusBanner(
                            text = "Modo offline: conexão necessária para ler o código.",
                            isError = true,
                            actionLabel = if (offlineReconnect != null) "Reconectar" else null,
                            actionTestTag = "offline_reconnect_button",
                            onAction = offlineReconnect,
                            modifier = Modifier.testTag("code_offline_banner"),
                        )
                    }

                    CodePaneKind.NO_REF -> {
                        AccessibleStatusBanner(
                            text = "Branch padrão indisponível.",
                            isError = true,
                        )
                    }

                    CodePaneKind.LOADING -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator()
                            Text("Carregando código…")
                        }
                    }

                    CodePaneKind.ERROR -> {
                        AccessibleErrorBanner(
                            message = pane.error.orEmpty(),
                            onRetry = {
                                paneStep = 0
                                retry++
                            },
                        )
                    }

                    CodePaneKind.DIRECTORY -> {
                        DirectoryList(pane.listing as CodeListing.Directory) { entry ->
                            navigateToPath(entry.path)
                        }
                    }

                    CodePaneKind.FILE -> {
                        val fileBody = (pane.listing as CodeListing.File).body
                        if (fileBody is CodeFileBody.Text) {
                            val validHtmlUrl = validateCodeHtmlUrl(fileBody.htmlUrl)
                            CodeFileActionBar(
                                htmlUrl = validHtmlUrl,
                                onCopyContent = {
                                    val label = pane.path.ifBlank { name }
                                    copyWithFeedback(label, fileBody.text, "Conteúdo copiado")
                                },
                                onCopyLink =
                                    validHtmlUrl?.let { url ->
                                        { copyWithFeedback("Link do GitHub", url, "Link copiado") }
                                    },
                                onShareLink = validHtmlUrl?.let { url -> { shareFileUrl(url) } },
                                onOpenInGitHub = validHtmlUrl?.let { url -> { openFileInGitHub(url) } },
                            )
                            feedbackMessage?.let { message ->
                                AccessibleStatusBanner(
                                    text = message,
                                    isError = false,
                                    leadingIcon = AppIcons.CheckCircle,
                                    modifier = Modifier.testTag("code_file_feedback_banner"),
                                )
                            }
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            FileBody(
                                body = fileBody,
                                scrollResetKey = "${pane.ref}:${pane.path}",
                                repositoryImages =
                                    GitHubMarkdownRepositoryImages(
                                        owner,
                                        name,
                                        pane.ref.orEmpty(),
                                        parentCodePath(pane.path),
                                    ),
                                onOpenLink = { url ->
                                    pendingLink = classifyGitHubMarkdownLink(url) as? GitHubMarkdownLinkTarget.External
                                },
                            )
                        }
                    }

                    CodePaneKind.NONE -> {
                        Unit
                    }
                }
            }
        }
    }
    if (choosingRef) {
        AlertDialog(
            onDismissRequest = { choosingRef = false },
            title = { Text("Branch ou tag") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    refs.forEach { item ->
                        TextButton(onClick = {
                            choosingRef = false
                            if (item != ref) {
                                branchSwitchNotice = null
                                paneStep = 0
                                path = ""
                                listing = null
                                ref = item
                            }
                        }, modifier = Modifier.fillMaxWidth().testTag("code_ref_$item")) { Text(item) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingRef = false }) { Text("Fechar") } },
        )
    }
    pendingLink?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingLink = null },
            title = { Text("Abrir link externo?") },
            text = { Text("${target.host}\n${target.url}") },
            confirmButton = {
                TextButton(onClick = {
                    pendingLink = null
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target.url)))
                    } catch (_: ActivityNotFoundException) {
                        browserUnavailable = true
                    } catch (_: SecurityException) {
                        browserUnavailable = true
                    }
                }) { Text("Abrir no navegador") }
            },
            dismissButton = { TextButton(onClick = { pendingLink = null }) { Text("Cancelar") } },
        )
    }
    if (browserUnavailable) {
        AlertDialog(
            onDismissRequest = { browserUnavailable = false },
            title = { Text("Não foi possível abrir o endereço") },
            confirmButton = { TextButton(onClick = { browserUnavailable = false }) { Text("Fechar") } },
        )
    }
}

/** Entrar numa pasta traz o conteúdo da direita; voltar, da esquerda. */
@Composable
internal fun CodePaneMotion(
    pane: CodePane,
    modifier: Modifier,
    content: @Composable (CodePane) -> Unit,
) {
    val density = LocalDensity.current
    val enterDistance = with(density) { AppMotion.enterDistance.roundToPx() }
    val leaveDistance = with(density) { AppMotion.recedeDistance.roundToPx() }
    SwapContent(
        target = pane,
        modifier = modifier,
        contentKey = CodePane::key,
        movement = {
            // O aviso de espera não anda: só o conteúdo que ele separa tem direção.
            // Perder ou recuperar a conexão também não é navegar.
            val step = if (initialState.isPlace && targetState.isPlace) targetState.step else 0
            val arriving = if (targetState.kind == CodePaneKind.LOADING) 0 else step * enterDistance
            val leaving = if (initialState.kind == CodePaneKind.LOADING) 0 else step * -leaveDistance
            (slideInHorizontally(AppMotion.enter()) { arriving } + fadeIn(AppMotion.enter())) togetherWith
                (slideOutHorizontally(AppMotion.exit()) { leaving } + fadeOut(AppMotion.exit())) using
                SizeTransform(clip = false)
        },
        content = content,
    )
}

@Composable
private fun DirectoryList(
    directory: CodeListing.Directory,
    onOpen: (CodeEntry) -> Unit,
) {
    if (directory.entries.isEmpty()) {
        Text("Esta pasta está vazia.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(directory.entries, key = { it.path + it.kind }) { entry ->
            if (entry.kind == CodeEntryKind.OTHER) {
                NonInteractiveCodeEntryRow(entry)
            } else {
                TextButton(
                    onClick = { onOpen(entry) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("code_entry_${entry.name}"),
                ) {
                    Text(if (entry.kind == CodeEntryKind.DIR) "${entry.name}/" else entry.name, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun NonInteractiveCodeEntryRow(entry: CodeEntry) {
    val typeLabel = codeEntryTypeLabel(entry)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .semantics(mergeDescendants = true) {}
                .testTag("code_entry_${entry.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = entry.name,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "Não disponível neste visualizador",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
        ) {
            Text(
                text = typeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Suppress("LongMethod")
@Composable
private fun FileBody(
    body: CodeFileBody,
    scrollResetKey: String,
    repositoryImages: GitHubMarkdownRepositoryImages?,
    onOpenLink: (String) -> Unit,
) {
    when (body) {
        is CodeFileBody.Unavailable -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Este arquivo é binário, um link especial ou maior que 1 MB. O conteúdo não foi aberto aqui.")
                body.htmlUrl?.let { url ->
                    Button(onClick = { onOpenLink(url) }, modifier = Modifier.testTag("code_external_link")) { Text("Abrir no GitHub") }
                }
            }
        }

        is CodeFileBody.Text -> {
            if (body.language == CodeLanguage.MARKDOWN) {
                key(scrollResetKey) {
                    val scrollState = rememberScrollState()
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState)
                                .testTag("code_markdown_scroll"),
                    ) {
                        GitHubMarkdownContent(
                            markdown = body.text,
                            contentPadding = PaddingValues(16.dp),
                            repositoryImages = repositoryImages,
                            onOpenLink = onOpenLink,
                        )
                    }
                }
            } else {
                SourceCodeViewer(body = body, scrollResetKey = scrollResetKey)
            }
        }
    }
}

@Composable
private fun SourceCodeViewer(
    body: CodeFileBody.Text,
    scrollResetKey: String,
) {
    key(scrollResetKey) {
        val lines = remember(body.text) { body.text.lines() }
        val horizontalScrollState = rememberScrollState()
        val keyword = MaterialTheme.colorScheme.primary
        val string = MaterialTheme.colorScheme.tertiary
        val comment = MaterialTheme.colorScheme.onSurfaceVariant
        SelectionContainer(modifier = Modifier.fillMaxSize().testTag("code_source_selection")) {
            LazyColumn(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .horizontalScroll(horizontalScrollState)
                        .testTag("code_source_list"),
            ) {
                items(lines.size) { index ->
                    val line = lines[index]
                    Row {
                        DisableSelection {
                            Text(
                                "${index + 1}",
                                modifier =
                                    Modifier
                                        .widthIn(min = 40.dp)
                                        .padding(end = 8.dp)
                                        .testTag("code_line_${index + 1}"),
                                fontFamily = FontFamily.Monospace,
                                color = comment,
                            )
                        }
                        Text(
                            highlighted(line, body.language, keyword, string, comment),
                            fontFamily = FontFamily.Monospace,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

private fun highlighted(
    line: String,
    language: CodeLanguage,
    keyword: androidx.compose.ui.graphics.Color,
    string: androidx.compose.ui.graphics.Color,
    comment: androidx.compose.ui.graphics.Color,
) = buildAnnotatedString {
    val tokens = highlightCode(line, language)
    var cursor = 0
    tokens.forEach { token ->
        if (token.start > cursor) append(line.substring(cursor, token.start))
        val color =
            when (token.kind) {
                CodeTokenKind.KEYWORD -> keyword
                CodeTokenKind.STRING -> string
                CodeTokenKind.COMMENT -> comment
            }
        withStyle(SpanStyle(color = color)) { append(line.substring(token.start, token.end)) }
        cursor = token.end
    }
    if (cursor < line.length) append(line.substring(cursor))
}

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod")
@Composable
private fun CodeSearchPanel(
    mode: CodeSearchMode,
    query: String,
    activeRef: String?,
    defaultBranch: String?,
    isOffline: Boolean,
    offlineReconnect: (() -> Unit)?,
    treeFiles: RepoTreeFiles?,
    treeLoading: Boolean,
    treeError: String?,
    codeSearchResults: CodeSearchPage?,
    resultsCascade: Cascade,
    codeSearchSubmittedQuery: String,
    codeSearchLoading: Boolean,
    codeSearchLoadingMore: Boolean,
    codeSearchError: String?,
    codeSearchLoadMoreError: String?,
    codeSearchExhausted: Boolean,
    onModeChange: (CodeSearchMode) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitCodeSearch: () -> Unit,
    onLoadMoreCodeSearch: () -> Unit,
    onRetryLoadMoreCodeSearch: () -> Unit,
    onRetryTree: () -> Unit,
    onRetryCodeSearch: () -> Unit,
    onOpenPath: (String) -> Unit,
    onOpenCodeMatch: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            label = {
                Text(if (mode == CodeSearchMode.FILES) "Filtrar arquivos por nome ou caminho" else "Buscar no código")
            },
            placeholder = {
                Text(if (mode == CodeSearchMode.FILES) "Ex.: MainActivity.kt" else "Ex.: fun main")
            },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Limpar busca")
                    }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions =
                KeyboardActions(
                    onSearch = {
                        if (mode == CodeSearchMode.CODE) onSubmitCodeSearch()
                    },
                ),
            modifier = Modifier.fillMaxWidth().testTag("code_search_input"),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = mode == CodeSearchMode.FILES,
                onClick = { onModeChange(CodeSearchMode.FILES) },
                label = { Text("Arquivos") },
                modifier = Modifier.testTag("code_search_mode_files"),
            )
            FilterChip(
                selected = mode == CodeSearchMode.CODE,
                onClick = { onModeChange(CodeSearchMode.CODE) },
                label = { Text("Código") },
                modifier = Modifier.testTag("code_search_mode_code"),
            )
        }
        val showDefaultBranchNote =
            mode == CodeSearchMode.CODE &&
                !defaultBranch.isNullOrBlank() &&
                activeRef != null &&
                activeRef != defaultBranch
        if (showDefaultBranchNote) {
            Text(
                text = "A busca de código pesquisa na branch padrão ($defaultBranch).",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier = Modifier.testTag("code_search_default_branch_note"),
            )
        }
        if (mode == CodeSearchMode.CODE) {
            Button(
                onClick = onSubmitCodeSearch,
                enabled = !isOffline && !codeSearchLoading && !codeSearchLoadingMore && query.isNotBlank(),
                modifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag("code_search_submit_button"),
            ) {
                Text("Pesquisar código")
            }
        }
        if (isOffline) {
            AccessibleStatusBanner(
                text = "Modo offline: conexão necessária para buscar no repositório.",
                isError = true,
                actionLabel = if (offlineReconnect != null) "Reconectar" else null,
                actionTestTag = "offline_reconnect_button",
                onAction = offlineReconnect,
                modifier = Modifier.testTag("code_search_offline_banner"),
            )
            return@Column
        }
        if (mode == CodeSearchMode.FILES) {
            FileFinderResults(
                query = query,
                treeFiles = treeFiles,
                loading = treeLoading,
                error = treeError,
                onRetry = onRetryTree,
                onOpenPath = onOpenPath,
            )
        } else {
            CodeSearchResultsList(
                results = codeSearchResults,
                cascade = resultsCascade,
                submittedQuery = codeSearchSubmittedQuery,
                loading = codeSearchLoading,
                loadingMore = codeSearchLoadingMore,
                error = codeSearchError,
                loadMoreError = codeSearchLoadMoreError,
                exhausted = codeSearchExhausted,
                onRetry = onRetryCodeSearch,
                onLoadMore = onLoadMoreCodeSearch,
                onRetryLoadMore = onRetryLoadMoreCodeSearch,
                onOpenCodeMatch = onOpenCodeMatch,
            )
        }
    }
}

@Suppress("LongParameterList", "LongMethod")
@Composable
private fun FileFinderResults(
    query: String,
    treeFiles: RepoTreeFiles?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onOpenPath: (String) -> Unit,
) {
    when {
        loading && treeFiles == null -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.politeLiveRegion(),
            ) {
                CircularProgressIndicator()
                Text("Carregando arquivos do repositório…")
            }
        }

        error != null -> {
            AccessibleStatusBanner(
                text = error,
                isError = true,
                actionLabel = "Tentar novamente",
                actionTestTag = "code_search_retry_button",
                onAction = onRetry,
                modifier = Modifier.testTag("code_search_error_banner"),
            )
        }

        treeFiles != null -> {
            val filtered =
                remember(treeFiles.searchIndex, query) {
                    filterRepoTreePaths(treeFiles.searchIndex, query)
                }
            if (treeFiles.truncated) {
                Text(
                    "Repositório muito grande: exibindo lista parcial de arquivos.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
            if (filtered.isEmpty()) {
                Text(
                    "Nenhum arquivo corresponde ao filtro.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.politeLiveRegion(),
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(filtered, key = { it }) { filePath ->
                        TextButton(
                            onClick = { onOpenPath(filePath) },
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .minTouchTargetHeight()
                                    .testTag("code_search_file_$filePath"),
                        ) {
                            Text(
                                text = filePath,
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Suppress("LongParameterList", "LongMethod")
@Composable
private fun CodeSearchResultsList(
    results: CodeSearchPage?,
    cascade: Cascade,
    submittedQuery: String,
    loading: Boolean,
    loadingMore: Boolean,
    error: String?,
    loadMoreError: String?,
    exhausted: Boolean,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onOpenCodeMatch: (String) -> Unit,
) {
    when {
        loading -> {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.politeLiveRegion(),
            ) {
                CircularProgressIndicator()
                Text("Pesquisando no código…")
            }
        }

        error != null -> {
            AccessibleStatusBanner(
                text = error,
                isError = true,
                actionLabel = "Tentar novamente",
                actionTestTag = "code_search_retry_button",
                onAction = onRetry,
                modifier = Modifier.testTag("code_search_error_banner"),
            )
        }

        results == null -> {
            Text(
                "Digite um termo e toque em Pesquisar código.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        results.items.isEmpty() -> {
            Text(
                "Nenhum trecho encontrado para \"$submittedQuery\".",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.politeLiveRegion(),
            )
        }

        else -> {
            val cappedTotal = minOf(results.totalCount, MAX_CODE_SEARCH_RESULTS)
            val canLoadMore = results.items.size < cappedTotal && !exhausted
            Text(
                text = codeSearchResultsSummary(results),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                modifier =
                    Modifier
                        .politeLiveRegion()
                        .testTag("code_search_results_summary"),
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(results.items, key = { _, match -> match.path }) { index, match ->
                    AccessibleClickableCard(
                        onClick = { onOpenCodeMatch(match.path) },
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 1.dp,
                        contentPadding = PaddingValues(12.dp),
                        modifier = Modifier.arriving(cascade, index).testTag("code_search_result_${match.path}"),
                    ) {
                        Text(match.name, fontWeight = FontWeight.SemiBold)
                        Text(
                            match.path,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                        match.snippets.firstOrNull()?.let { snippet ->
                            Text(
                                text = snippet,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                loadMoreError?.let { message ->
                    item(key = "code_search_load_more_error") {
                        AccessibleStatusBanner(
                            text = message,
                            isError = true,
                            actionLabel = "Tentar novamente",
                            actionTestTag = "code_search_load_more_retry_button",
                            onAction = onRetryLoadMore,
                            modifier = Modifier.testTag("code_search_load_more_error_banner"),
                        )
                    }
                }
                if (canLoadMore && loadMoreError == null) {
                    item(key = "code_search_load_more") {
                        TextButton(
                            onClick = onLoadMore,
                            enabled = !loadingMore,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .minTouchTargetHeight()
                                    .testTag("code_search_load_more_button"),
                        ) {
                            Text(if (loadingMore) "Carregando…" else "Carregar mais")
                        }
                    }
                }
            }
        }
    }
}
