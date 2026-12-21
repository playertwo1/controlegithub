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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    var choosingRef by remember { mutableStateOf(false) }
    var commitsOpen by rememberSaveable(owner, name, defaultBranch) { mutableStateOf(false) }
    var pendingLink by remember { mutableStateOf<GitHubMarkdownLinkTarget.External?>(null) }
    var browserUnavailable by remember { mutableStateOf(false) }
    val appNavigator = LocalAppNavigator.current
    val context = LocalContext.current
    val offlineReconnect = LocalOfflineReconnect.current
    val activeRef = ref

    if (commitsOpen) {
        GitHubCommitsScreen(
            client = client,
            accessToken = accessToken,
            target =
                GitHubCommitsTarget(
                    owner = owner,
                    name = name,
                    defaultBranch = activeRef,
                    isOffline = isOffline,
                    isActive = isActive,
                ),
            callbacks =
                GitHubCommitsCallbacks(
                    onBack = { commitsOpen = false },
                    onSessionExpired = onSessionExpired,
                ),
            modifier = modifier,
        )
        return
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

    BackHandler(enabled = isActive) {
        if (path.isNotEmpty()) navigateToPath(parentCodePath(path)) else onBack()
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
            onBack = { if (path.isNotEmpty()) navigateToPath(parentCodePath(path)) else onBack() },
        ) {
            TextButton(
                onClick = {
                    if (appNavigator != null) {
                        appNavigator.push(
                            AppRoute.RepositoryCommits(
                                owner = owner,
                                name = name,
                                defaultBranch = activeRef,
                                isOffline = isOffline,
                            ),
                        )
                    } else {
                        commitsOpen = true
                    }
                },
                enabled = activeRef != null,
                modifier = Modifier.minTouchTargetHeight().testTag("code_commits_button"),
            ) {
                Text("Commits")
            }
            TextButton(
                onClick = { choosingRef = true },
                enabled = activeRef != null,
                modifier = Modifier.minTouchTargetHeight().testTag("code_ref_button"),
            ) {
                Text(activeRef ?: "Sem ref")
            }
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
