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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class CodeSearchMode { FILES, CODE }

private data class CodeSearchUiState(
    val mode: CodeSearchMode,
    val query: String,
    val isOffline: Boolean,
    val activeRef: String?,
    val defaultBranch: String?,
    val treeFiles: RepoTreeFiles?,
    val treeLoading: Boolean,
    val treeError: String?,
    val codeResults: List<RepoCodeMatch>,
    val codeSubmittedQuery: String?,
    val codeLoading: Boolean,
    val codeError: String?,
) {
    val isNonDefaultRef: Boolean
        get() = !activeRef.isNullOrBlank() && !defaultBranch.isNullOrBlank() && activeRef != defaultBranch
}

private const val MAX_SNIPPET_LINES = 3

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
    val activeRef = ref
    var treeFiles by remember(owner, name, activeRef) { mutableStateOf<RepoTreeFiles?>(null) }
    var treeLoading by remember(owner, name, activeRef) { mutableStateOf(false) }
    var treeError by remember(owner, name, activeRef) { mutableStateOf<String?>(null) }
    var treeRetry by remember(owner, name, activeRef) { mutableIntStateOf(0) }
    var codeResults by remember(owner, name, defaultBranch) { mutableStateOf<List<RepoCodeMatch>>(emptyList()) }
    var codeSubmittedQuery by rememberSaveable(owner, name, defaultBranch) { mutableStateOf<String?>(null) }
    var codeLoading by remember(owner, name, defaultBranch) { mutableStateOf(false) }
    var codeError by remember(owner, name, defaultBranch) { mutableStateOf<String?>(null) }
    var codeSearchTrigger by remember(owner, name, defaultBranch) { mutableIntStateOf(0) }
    var codePendingQuery by remember(owner, name, defaultBranch) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val offlineReconnect = LocalOfflineReconnect.current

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
        codePendingQuery = trimmed
        codeSearchTrigger++
    }

    BackHandler(enabled = isActive) {
        when {
            searchOpen -> searchOpen = false
            path.isNotEmpty() -> navigateToPath(parentCodePath(path))
            else -> onBack()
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
    LaunchedEffect(searchOpen, searchMode, activeRef, isOffline, treeRetry) {
        val shouldLoadTree = searchOpen && searchMode == CodeSearchMode.FILES
        if (!shouldLoadTree || isOffline) return@LaunchedEffect
        if (activeRef.isNullOrBlank() || treeFiles != null) return@LaunchedEffect
        treeLoading = true
        treeError = null
        when (
            val result =
                withContext(Dispatchers.IO) {
                    loadRepoTreeFiles(client, accessToken, owner, name, activeRef)
                }
        ) {
            is RepoTreeLoad.Found -> treeFiles = result.tree
            RepoTreeLoad.Unauthorized -> onSessionExpired()
            is RepoTreeLoad.Failed -> treeError = result.message
        }
        treeLoading = false
    }
    LaunchedEffect(codeSearchTrigger) {
        val pending = codePendingQuery ?: return@LaunchedEffect
        if (codeSearchTrigger == 0 || isOffline) return@LaunchedEffect
        codeLoading = true
        codeError = null
        codeSubmittedQuery = pending
        when (
            val result =
                withContext(Dispatchers.IO) {
                    loadRepoCodeSearch(client, accessToken, owner, name, pending)
                }
        ) {
            is RepoCodeSearchLoad.Found -> {
                codeResults = result.matches
            }

            RepoCodeSearchLoad.Unauthorized -> {
                onSessionExpired()
            }

            is RepoCodeSearchLoad.Failed -> {
                codeResults = emptyList()
                codeError = result.message
            }
        }
        codeLoading = false
    }

    Column(modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AccessibleScreenHeader(
            title = "Código",
            titleStyle = MaterialTheme.typography.titleLarge,
            onBack = {
                when {
                    searchOpen -> searchOpen = false
                    path.isNotEmpty() -> navigateToPath(parentCodePath(path))
                    else -> onBack()
                }
            },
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
            val searchState =
                CodeSearchUiState(
                    mode = searchMode,
                    query = searchQuery,
                    isOffline = isOffline,
                    activeRef = activeRef,
                    defaultBranch = defaultBranch,
                    treeFiles = treeFiles,
                    treeLoading = treeLoading,
                    treeError = treeError,
                    codeResults = codeResults,
                    codeSubmittedQuery = codeSubmittedQuery,
                    codeLoading = codeLoading,
                    codeError = codeError,
                )
            CodeSearchControls(
                state = searchState,
                onModeChange = { searchMode = it },
                onQueryChange = { searchQuery = it },
                onSubmitCodeSearch = ::submitCodeSearch,
            )
            CodeSearchResults(
                state = searchState,
                offlineReconnect = offlineReconnect,
                onRetry = {
                    if (searchMode == CodeSearchMode.FILES) {
                        treeRetry++
                    } else {
                        submitCodeSearch()
                    }
                },
                onSelectPath = { targetPath ->
                    searchOpen = false
                    navigateToPath(targetPath)
                },
            )
        } else {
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
                    FileBody(
                        body = (listing as CodeListing.File).body,
                        scrollResetKey = "$activeRef:$path",
                        repositoryImages = GitHubMarkdownRepositoryImages(owner, name, activeRef, parentCodePath(path)),
                        onOpenLink = { url ->
                            pendingLink = classifyGitHubMarkdownLink(url) as? GitHubMarkdownLinkTarget.External
                        },
                    )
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
private fun CodeSearchControls(
    state: CodeSearchUiState,
    onModeChange: (CodeSearchMode) -> Unit,
    onQueryChange: (String) -> Unit,
    onSubmitCodeSearch: () -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val isFilesMode = state.mode == CodeSearchMode.FILES
    val submit: () -> Unit = {
        keyboardController?.hide()
        onSubmitCodeSearch()
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = isFilesMode,
                onClick = { onModeChange(CodeSearchMode.FILES) },
                label = { Text("Arquivos") },
                modifier = Modifier.testTag("code_search_mode_files"),
            )
            FilterChip(
                selected = !isFilesMode,
                onClick = { onModeChange(CodeSearchMode.CODE) },
                label = { Text("Código") },
                modifier = Modifier.testTag("code_search_mode_code"),
            )
        }
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().testTag("code_search_input"),
            singleLine = true,
            label = { Text(if (isFilesMode) "Filtrar arquivos pelo nome ou caminho" else "Buscar no código") },
            placeholder = { Text(if (isFilesMode) "Ex.: App.kt, docs/" else "Ex.: fun main") },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (isFilesMode) keyboardController?.hide() else submit() }),
            trailingIcon = {
                if (state.query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.testTag("code_search_clear_button"),
                    ) { Icon(Icons.Outlined.Close, contentDescription = "Limpar busca") }
                }
            },
        )
        if (!isFilesMode) {
            if (state.isNonDefaultRef) {
                Text(
                    "A busca de código pesquisa apenas na branch padrão (${state.defaultBranch}).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("code_search_default_branch_note"),
                )
            }
            Button(
                onClick = submit,
                enabled = !state.isOffline && !state.codeLoading && state.query.isNotBlank(),
                modifier = Modifier.fillMaxWidth().minTouchTargetHeight().testTag("code_search_submit_button"),
            ) { Text("Buscar código") }
        }
    }
}

@Composable
private fun CodeSearchResults(
    state: CodeSearchUiState,
    offlineReconnect: (() -> Unit)?,
    onRetry: () -> Unit,
    onSelectPath: (String) -> Unit,
) {
    when {
        state.isOffline -> {
            AccessibleStatusBanner(
                text = "Modo offline: conexão necessária para buscar arquivos e código.",
                isError = true,
                actionLabel = if (offlineReconnect != null) "Reconectar" else null,
                actionTestTag = "offline_reconnect_button",
                onAction = offlineReconnect,
                modifier = Modifier.testTag("code_search_offline_banner"),
            )
        }

        state.mode == CodeSearchMode.FILES -> {
            CodeFileResultsList(state = state, onRetry = onRetry, onSelectPath = onSelectPath)
        }

        else -> {
            CodeMatchResultsList(state = state, onRetry = onRetry, onSelectPath = onSelectPath)
        }
    }
}

@Composable
private fun CodeFileResultsList(
    state: CodeSearchUiState,
    onRetry: () -> Unit,
    onSelectPath: (String) -> Unit,
) {
    val tree = state.treeFiles
    when {
        state.treeLoading && tree == null -> {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text("Carregando lista de arquivos…")
            }
        }

        state.treeError != null -> {
            CodeSearchErrorBanner(message = state.treeError, onRetry = onRetry)
        }

        tree != null -> {
            val filtered = remember(tree.paths, state.query) { filterRepoTreeFiles(tree.paths, state.query) }
            if (tree.truncated) {
                AccessibleStatusBanner(
                    text = "A árvore do repositório é grande e pode estar incompleta.",
                    modifier = Modifier.testTag("code_tree_truncated_banner"),
                )
            }
            if (filtered.isEmpty()) {
                Text(
                    text = "Nenhum arquivo encontrado.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("code_search_empty"),
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(filtered, key = { it }) { filePath ->
                        val parentDir = filePath.substringBeforeLast('/', "")
                        AccessibleClickableCard(
                            onClick = { onSelectPath(filePath) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier.testTag("code_file_result_$filePath"),
                        ) {
                            Text(text = filePath.substringAfterLast('/'), fontWeight = FontWeight.Medium)
                            if (parentDir.isNotEmpty()) {
                                Text(
                                    text = parentDir,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeMatchResultsList(
    state: CodeSearchUiState,
    onRetry: () -> Unit,
    onSelectPath: (String) -> Unit,
) {
    when {
        state.codeLoading -> {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text("Buscando no código…")
            }
        }

        state.codeError != null -> {
            CodeSearchErrorBanner(message = state.codeError, onRetry = onRetry)
        }

        state.codeSubmittedQuery == null -> {
            Text(
                text = "Digite um termo e toque em \"Buscar código\" para pesquisar no repositório.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("code_search_prompt"),
            )
        }

        state.codeResults.isEmpty() -> {
            Text(
                text = "Nenhum resultado encontrado para \"${state.codeSubmittedQuery}\".",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("code_search_empty"),
            )
        }

        else -> {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.codeResults, key = { it.path }) { match ->
                    AccessibleClickableCard(
                        onClick = { onSelectPath(match.path) },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.testTag("code_search_result_${match.path}"),
                    ) {
                        Text(text = match.name, fontWeight = FontWeight.Medium)
                        Text(
                            text = match.path,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        match.snippets.take(2).forEach { snippet ->
                            Text(
                                text = snippet,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = MAX_SNIPPET_LINES,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeSearchErrorBanner(
    message: String,
    onRetry: () -> Unit,
) {
    AccessibleStatusBanner(
        text = message,
        isError = true,
        actionLabel = "Tentar novamente",
        actionTestTag = "code_search_retry_button",
        onAction = onRetry,
        modifier = Modifier.testTag("code_search_error_banner"),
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
                val lines = remember(body.text) { body.text.lines() }
                val horizontalScrollState = rememberScrollState()
                val keyword = MaterialTheme.colorScheme.primary
                val string = MaterialTheme.colorScheme.tertiary
                val comment = MaterialTheme.colorScheme.onSurfaceVariant
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .horizontalScroll(horizontalScrollState),
                ) {
                    items(lines.size) { index ->
                        val line = lines[index]
                        Row {
                            Text("${index + 1}", modifier = Modifier.width(40.dp).testTag("code_line_${index + 1}"), fontFamily = FontFamily.Monospace, color = comment)
                            Text(highlighted(line, body.language, keyword, string, comment), fontFamily = FontFamily.Monospace, softWrap = false)
                        }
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
