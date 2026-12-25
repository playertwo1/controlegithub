package com.playertwo.controlegithub

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
    onOpenInGitHub: ((String) -> Unit)? = null,
) {
    var path by rememberSaveable(owner, name, defaultBranch) { mutableStateOf("") }
    var ref by rememberSaveable(owner, name, defaultBranch) { mutableStateOf(defaultBranch) }
    var listing by remember(owner, name, defaultBranch) { mutableStateOf<CodeListing?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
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
    var codeSearchError by remember(owner, name) { mutableStateOf<String?>(null) }
    var codeSearchVersion by remember(owner, name) { mutableIntStateOf(0) }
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
        if (onCopyText != null) {
            onCopyText(value)
        } else {
            copyTextToClipboard(context, label, value)
        }
        showFeedback(confirmation)
    }

    fun shareFileUrl(rawUrl: String) {
        val validUrl = validateCodeHtmlUrl(rawUrl) ?: return
        if (onShareUrl != null) {
            onShareUrl(validUrl)
        } else {
            shareCodeFileUrlSafely(context, validUrl)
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
        codeSearchVersion++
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
    LaunchedEffect(codeSearchVersion, isOffline) {
        if (codeSearchVersion == 0 || isOffline || codeSearchSubmittedQuery.isBlank()) return@LaunchedEffect
        codeSearchLoading = true
        codeSearchError = null
        when (
            val result =
                withContext(Dispatchers.IO) {
                    loadRepoCodeSearch(client, accessToken, owner, name, codeSearchSubmittedQuery)
                }
        ) {
            is CodeSearchLoad.Found -> codeSearchResults = result.page
            CodeSearchLoad.Unauthorized -> onSessionExpired()
            is CodeSearchLoad.RateLimited -> codeSearchError = result.message
            is CodeSearchLoad.Failed -> codeSearchError = result.message
        }
        codeSearchLoading = false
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
                codeSearchSubmittedQuery = codeSearchSubmittedQuery,
                codeSearchLoading = codeSearchLoading,
                codeSearchError = codeSearchError,
                onModeChange = { searchMode = it },
                onQueryChange = { searchQuery = it },
                onSubmitCodeSearch = ::submitCodeSearch,
                onRetryTree = {
                    treeFiles = null
                    treeRetry++
                },
                onRetryCodeSearch = ::submitCodeSearch,
                onOpenPath = { targetPath ->
                    searchOpen = false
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
        when {
            isOffline -> {
                AccessibleStatusBanner(
                    text = "Modo offline: conexão necessária para ler o código.",
                    isError = true,
                    actionLabel = if (offlineReconnect != null) "Reconectar" else null,
                    actionTestTag = "offline_reconnect_button",
                    onAction = offlineReconnect,
                    modifier = Modifier.testTag("code_offline_banner"),
                )
            }

            activeRef.isNullOrBlank() -> {
                AccessibleStatusBanner(
                    text = "Branch padrão indisponível.",
                    isError = true,
                )
            }

            loading && listing == null -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text("Carregando código…")
                }
            }

            error != null -> {
                AccessibleErrorBanner(
                    message = error.orEmpty(),
                    onRetry = { retry++ },
                )
            }

            listing is CodeListing.Directory -> {
                DirectoryList(listing as CodeListing.Directory) { entry ->
                    navigateToPath(entry.path)
                }
            }

            listing is CodeListing.File -> {
                val fileBody = (listing as CodeListing.File).body
                if (fileBody is CodeFileBody.Text) {
                    val validHtmlUrl = validateCodeHtmlUrl(fileBody.htmlUrl)
                    CodeFileActionBar(
                        htmlUrl = validHtmlUrl,
                        onCopyContent = { copyWithFeedback("Código", fileBody.text, "Conteúdo copiado") },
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
                FileBody(
                    body = fileBody,
                    scrollResetKey = "$activeRef:$path",
                    repositoryImages = GitHubMarkdownRepositoryImages(owner, name, activeRef, parentCodePath(path)),
                    onOpenLink = { url ->
                        pendingLink = classifyGitHubMarkdownLink(url) as? GitHubMarkdownLinkTarget.External
                    },
                )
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
    codeSearchSubmittedQuery: String,
    codeSearchLoading: Boolean,
    codeSearchError: String?,
    onModeChange: (CodeSearchMode) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitCodeSearch: () -> Unit,
    onRetryTree: () -> Unit,
    onRetryCodeSearch: () -> Unit,
    onOpenPath: (String) -> Unit,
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
                enabled = !isOffline && !codeSearchLoading && query.isNotBlank(),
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
                submittedQuery = codeSearchSubmittedQuery,
                loading = codeSearchLoading,
                error = codeSearchError,
                onRetry = onRetryCodeSearch,
                onOpenPath = onOpenPath,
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
            val filtered = remember(treeFiles.paths, query) { filterRepoTreePaths(treeFiles.paths, query) }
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
    submittedQuery: String,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onOpenPath: (String) -> Unit,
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
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(results.items, key = { it.path }) { match ->
                    AccessibleClickableCard(
                        onClick = { onOpenPath(match.path) },
                        shape = RoundedCornerShape(14.dp),
                        tonalElevation = 1.dp,
                        contentPadding = PaddingValues(12.dp),
                        modifier = Modifier.testTag("code_search_result_${match.path}"),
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
            }
        }
    }
}
