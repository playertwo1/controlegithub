package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class AccessibilityComprehensiveUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession(login: String = "octocat") =
        GitHubSession(
            user =
                GitHubUser(
                    login = login,
                    profileUrl = "https://github.com/$login",
                ),
            credentials = SessionCredentials(accessToken = "valid-token-123", userLogin = login),
        )

    @Composable
    private fun DockFixture(
        selectedPage: Int,
        onSelectPage: (Int) -> Unit,
    ) {
        Surface(modifier = Modifier.fillMaxWidth().testTag("dock_surface")) {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val labels = listOf("Início", "Repos", "Trabalho", "Avisos")
                val icons =
                    listOf(
                        Icons.Outlined.Home,
                        AppIcons.Folder,
                        Icons.Outlined.CheckCircle,
                        Icons.Outlined.Notifications,
                    )
                labels.forEachIndexed { index, label ->
                    NavigationBarItem(
                        modifier = Modifier.testTag("dock_item_$index"),
                        selected = selectedPage == index,
                        onClick = { onSelectPage(index) },
                        icon = { Icon(icons[index], contentDescription = null) },
                        label = { Text(label) },
                    )
                }
            }
        }
    }

    @Test
    fun testBottomDockSemanticsAndTouchTargets() {
        var currentPage = 0
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                DockFixture(selectedPage = currentPage, onSelectPage = { currentPage = it })
            }
        }

        val items = listOf("Início", "Repos", "Trabalho", "Avisos")
        items.forEachIndexed { index, label ->
            val node = compose.onNodeWithTag("dock_item_$index")
            node.assertIsDisplayed()
            node.assertHasClickAction()
            node.assertHeightIsAtLeast(48.dp)
            node.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
            compose.onNodeWithText(label).assertIsDisplayed()
            if (index == 0) {
                node.assertIsSelected()
            }
        }

        // Click Repos
        compose.onNodeWithTag("dock_item_1").performClick()
        assertEquals(1, currentPage)
    }

    @Test
    fun testThemeSwitchingAccessibility() {
        var selectedTheme = AppThemeMode.SYSTEM
        compose.setContent {
            ControleTheme(selectedTheme) {
                Box(Modifier.fillMaxSize()) {
                    AppearanceScreen(
                        modifier = Modifier.fillMaxSize(),
                        selectedMode = selectedTheme,
                        preferenceError = true,
                        onBack = {},
                        onThemeModeChange = { selectedTheme = it },
                    )
                }
            }
        }

        compose
            .onNodeWithText("Aparência")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        listOf("Sistema", "Claro", "Escuro").forEach { label ->
            compose
                .onNodeWithText(label)
                .assertIsDisplayed()
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        }

        compose
            .onNodeWithTag("appearance_preference_error")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Switch to Light
        compose.onNodeWithText("Claro").performClick()
        assertEquals(AppThemeMode.LIGHT, selectedTheme)

        // Switch to Dark
        compose.onNodeWithText("Escuro").performClick()
        assertEquals(AppThemeMode.DARK, selectedTheme)
    }

    @Test
    fun testKanbanAndWorkAccessibility() {
        val session = fixtureSession("test-a11y-user")
        val client = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:9/"))

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubIssuesScreen(
                    modifier = Modifier.fillMaxSize(),
                    client = client,
                    session = session,
                    sessionRestoring = false,
                    sessionStorageError = false,
                    onConnected = { true },
                    onSessionExpired = {},
                    onAppearance = {},
                )
            }
        }

        compose
            .onNodeWithText("Seu trabalho")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        // View mode chips must have click actions and accessible labels
        compose.onNodeWithText("Issues").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("Pull requests").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithTag("filter_chip_kanban").assertIsDisplayed().assertHasClickAction()

        // Switch to Kanban
        compose.onNodeWithTag("filter_chip_kanban").performClick()
        compose.onNodeWithTag("kanban_local_banner").assertIsDisplayed()
    }

    @Test
    fun testRecentRepositoriesSectionTouchTargetAndClearAction() {
        var cleared = false
        val entries =
            listOf(
                RecentRepositoryEntry(1L, "octocat", "controlegithub", "octocat/controlegithub"),
                RecentRepositoryEntry(2L, "octocat", "pedalborne", "octocat/pedalborne"),
            )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                RecentRepositoriesSection(
                    entries = entries,
                    onClearHistory = { cleared = true },
                    onSelectEntry = {},
                    modifier = Modifier.testTag("home_recent_repositories_section"),
                    useCardContainer = true,
                )
            }
        }

        compose.onNodeWithTag("home_recent_repositories_section").assertIsDisplayed()
        compose
            .onNodeWithTag("clear_recent_repositories_button")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(cleared)
    }

    @Test
    fun testRepositorySocialChipsMeetMinimumTouchTarget() {
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("Estrela no GitHub") },
                        modifier = Modifier.minTouchTargetHeight().testTag("repo_star_button"),
                    )
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("Acompanhar (Watch)") },
                        modifier = Modifier.minTouchTargetHeight().testTag("repo_watch_button"),
                    )
                }
            }
        }

        compose
            .onNodeWithTag("repo_star_button")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
        compose
            .onNodeWithTag("repo_watch_button")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun testMarkdownHeadingSemantics() {
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubMarkdownContent(
                    markdown = "# Título Principal\n\n## Subtítulo\n\nParágrafo comum",
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Título Principal").fetchSemanticsNodes().isNotEmpty()
        }

        compose
            .onNodeWithText("Título Principal")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose
            .onNodeWithText("Subtítulo")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose
            .onNodeWithText("Parágrafo comum")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading))
    }

    @Test
    fun testDailySummaryExportBannerPoliteLiveRegion() {
        val summary =
            DailySummary(
                windowStart = Instant.parse("2026-01-01T00:00:00Z"),
                windowEnd = Instant.parse("2026-01-02T00:00:00Z"),
                zoneId = ZoneOffset.UTC,
                metrics =
                    DailySummaryMetrics(
                        totalNotifications = 4,
                        unreadNotifications = 2,
                        reviewRequests = 1,
                        mentions = 0,
                        successfulWorkflows = 3,
                        failedWorkflows = 0,
                        activeIssues = 2,
                    ),
                items = emptyList(),
                dataSource = DailySummaryDataSource.ONLINE,
            )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                DailySummaryCard(summary = summary)
            }
        }

        compose.onNodeWithTag("daily_summary_export_button").performClick()
        compose
            .onNodeWithTag("daily_summary_export_feedback")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun testMarkdownEditorModeToggleSelectedSemantics() {
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                var body by remember { mutableStateOf("# Olá") }
                MarkdownEditor(
                    value = body,
                    onValueChange = { body = it },
                    label = "Descrição",
                    fieldTag = "a11y_editor",
                )
            }
        }

        compose
            .onNodeWithTag("a11y_editor_write")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsSelected()
        compose
            .onNodeWithTag("a11y_editor_preview")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotSelected()

        compose.onNodeWithTag("a11y_editor_preview").performClick()
        compose.onNodeWithTag("a11y_editor_preview").assertIsSelected()
        compose.onNodeWithTag("a11y_editor_write").assertIsNotSelected()
    }

    @Test
    fun testPullRequestFileCardRoleAndExpandableStateSemantics() {
        val file =
            GitHubPullRequestFile(
                filename = "AccessibilityComponents.kt",
                status = "modified",
                additions = 12,
                deletions = 2,
                changes = 14,
                patch = "@@ -1,2 +1,4 @@\n+fun accessibleHeading() {}",
            )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                var expanded by remember { mutableStateOf(false) }
                PullRequestFileCard(
                    file = file,
                    expanded = expanded,
                    onToggle = { expanded = !expanded },
                )
            }
        }

        compose
            .onNodeWithText("AccessibilityComponents.kt")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Recolhido"))
            .performClick()

        compose
            .onNodeWithText("AccessibilityComponents.kt")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expandido"))
    }

    private fun fixtureRepository(
        owner: String = "octocat",
        name: String = "controlegithub",
    ) = GitHubRepository(
        id = 101L,
        name = name,
        fullName = "$owner/$name",
        owner = owner,
        isPrivate = false,
        description = "Repositório de teste",
        language = "Kotlin",
        stars = 42,
    )

    private fun fixtureIssue(number: Int = 18) =
        GitHubIssue(
            number = number,
            title = "Corrigir acessibilidade no fluxo",
            state = GitHubIssueState.OPEN,
            repository = "octocat/controlegithub",
            author = "octocat",
            assignees = listOf("octocat"),
            labels = listOf("a11y"),
            updatedAt = Instant.parse("2026-01-02T12:00:00Z"),
        )

    private fun fixturePullRequest(number: Int = 42) =
        GitHubPullRequest(
            number = number,
            title = "Adicionar primitivas acessíveis",
            state = GitHubPullRequestState.OPEN,
            repository = "octocat/controlegithub",
            author = "reviewer",
            labels = listOf("a11y"),
            updatedAt = Instant.parse("2026-01-02T12:00:00Z"),
        )

    private fun isHeading() = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun isPoliteLiveRegion() = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun isButtonRole() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)

    @Test
    fun testSharedAccessiblePrimitivesSemantics() {
        var clickedCard = false
        var retried = false
        var selectedPath = "app/src"

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                Column(Modifier.fillMaxSize()) {
                    AccessibleScreenHeader(
                        title = "Título da tela",
                        subtitle = "octocat/controlegithub",
                        onBack = {},
                    )
                    AccessibleSectionHeading("Seção principal")
                    AccessibleBreadcrumbBar(
                        segments =
                            listOf(
                                BreadcrumbSegment("repo", onClick = { selectedPath = "" }, testTag = "bc_root"),
                                BreadcrumbSegment("app", onClick = { selectedPath = "app" }, testTag = "bc_app"),
                                BreadcrumbSegment("src", onClick = { selectedPath = "app/src" }, testTag = "bc_src"),
                            ),
                    )
                    AccessibleClickableCard(
                        onClick = { clickedCard = true },
                        modifier = Modifier.testTag("shared_clickable_card"),
                    ) {
                        Text("Cartão clicável")
                    }
                    AccessibleErrorBanner(
                        message = "Erro ao carregar",
                        detail = "Tente novamente em instantes.",
                        retryTestTag = "shared_error_retry",
                        onRetry = { retried = true },
                    )
                }
            }
        }

        compose.onNodeWithText("Título da tela").assertIsDisplayed().assert(isHeading())
        compose.onNodeWithText("Seção principal").assertIsDisplayed().assert(isHeading())
        compose
            .onNodeWithTag("bc_root")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotSelected()
        compose
            .onNodeWithTag("bc_app")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotSelected()
        compose
            .onNodeWithTag("bc_src")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsSelected()
        assertEquals(2, compose.onAllNodesWithText("/").fetchSemanticsNodes().size)
        compose
            .onNodeWithTag("shared_clickable_card")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(isButtonRole())
            .performClick()
        assertTrue(clickedCard)
        compose.onNodeWithText("Erro ao carregar").assertIsDisplayed().assert(isPoliteLiveRegion())
        compose
            .onNodeWithTag("shared_error_retry")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(retried)
    }

    @Test
    fun testGitHubActionsScreenHeadingsCardsAndLiveRegions() {
        A11yMockServer { path ->
            when {
                path.contains("/actions/workflows?") -> 200 to """{"workflows":[{"id":1,"name":"Android CI","path":".github/workflows/android.yml","state":"active"}]}"""
                path.contains("/actions/workflows/1/runs") -> 200 to """{"workflow_runs":[{"id":10,"workflow_id":1,"run_number":7,"name":"Android CI","status":"completed","conclusion":"failure","head_branch":"main","event":"pull_request"}]}"""
                path.contains("/actions/runs/10/jobs") -> 200 to """{"jobs":[{"id":100,"run_id":10,"name":"build-and-test","status":"completed","conclusion":"failure"}]}"""
                path.contains("/actions/jobs/100/logs") -> 200 to "log"
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubActionsScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        accessToken = "token",
                        repository = fixtureRepository(),
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.onNodeWithText("GitHub Actions").assertIsDisplayed().assert(isHeading())
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Android CI").fetchSemanticsNodes().isNotEmpty()
            }
            compose
                .onNodeWithText("Android CI")
                .assertIsDisplayed()
                .assertHasClickAction()
                .assert(isButtonRole())
                .performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("#7").fetchSemanticsNodes().isNotEmpty()
            }
            compose
                .onNodeWithText("#7")
                .assertIsDisplayed()
                .assertHasClickAction()
                .assert(isButtonRole())
                .performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("build-and-test").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Execução #7").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Jobs").assertIsDisplayed().assert(isHeading())

            compose.onNodeWithText("Ver logs").performClick()
            // O app só baixa logs por redirect 302 para host público, o que um mock local não simula:
            // aqui a resposta 200 é recusada e a tela mostra o banner de erro.
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText("O GitHub retornou um link de logs inválido.")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithText("Logs do job").assertIsDisplayed().assert(isHeading())
            compose
                .onNodeWithText("Os logs podem conter dados sensíveis. Evite compartilhá-los.")
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())
            compose
                .onNodeWithText("O GitHub retornou um link de logs inválido.")
                .assertIsDisplayed()
        }
    }

    @Test
    fun testGitHubActionsScreenErrorLiveRegion() {
        A11yMockServer { 500 to "{}" }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubActionsScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        accessToken = "token",
                        repository = fixtureRepository(),
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText(GitHubHttpError.SERVER.userMessage)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose
                .onNodeWithText(GitHubHttpError.SERVER.userMessage)
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())
        }
    }

    @Test
    fun testGitHubReleasesScreenHeadingsFallbackAndCardRole() {
        val releasesJson =
            """
            [
              {
                "id": 55,
                "tag_name": "v2.9.0",
                "name": "ControleGitHub v2.9.0",
                "body": "Notas de acessibilidade",
                "draft": false,
                "prerelease": false,
                "author": {"login": "octocat"},
                "assets": []
              }
            ]
            """.trimIndent()
        A11yMockServer { path ->
            when {
                path.contains("/releases") -> 200 to releasesJson
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubReleasesScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        accessToken = "token",
                        repository = fixtureRepository(),
                        initialReleaseFallbackMessage = "Release não localizada; exibindo lista.",
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.onNodeWithText("Releases").assertIsDisplayed().assert(isHeading())
            compose
                .onNodeWithTag("release-target-fallback")
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("ControleGitHub v2.9.0").fetchSemanticsNodes().isNotEmpty()
            }
            compose
                .onNodeWithText("ControleGitHub v2.9.0")
                .assertIsDisplayed()
                .assertHasClickAction()
                .assert(isButtonRole())
                .performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Arquivos").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("ControleGitHub v2.9.0").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Arquivos").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Notas").assertIsDisplayed().assert(isHeading())
        }
    }

    @Test
    fun testGitHubRepositoryWorkScreenHeadingsCardsAndErrorLiveRegion() {
        val issuesJson =
            """
            [
              {
                "number": 18,
                "title": "Ajustar TalkBack",
                "html_url": "https://github.com/octocat/controlegithub/issues/18",
                "state": "open",
                "user": {"login": "octocat"},
                "assignees": [],
                "labels": []
              }
            ]
            """.trimIndent()
        A11yMockServer { path ->
            when {
                path.contains("/issues") -> 200 to issuesJson
                else -> 500 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubRepositoryWorkScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        session = fixtureSession(),
                        repository = fixtureRepository(),
                        onBack = {},
                        onCreateIssue = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }

            compose.onNodeWithText("octocat/controlegithub").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Estado").assertIsDisplayed().assert(isHeading())

            compose.onNodeWithTag("repo_work_tab_issues").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Ajustar TalkBack").fetchSemanticsNodes().isNotEmpty()
            }
            compose
                .onNodeWithText("Ajustar TalkBack")
                .assertIsDisplayed()
                .assertHasClickAction()
                .assert(isButtonRole())

            compose.onNodeWithTag("repo_work_tab_pulls").performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText(GitHubHttpError.SERVER.userMessage)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose
                .onNodeWithText(GitHubHttpError.SERVER.userMessage)
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())
        }
    }

    @Test
    fun testGitHubCodeBrowserScreenHeadingsBreadcrumbsAndOfflineLiveRegion() {
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubCodeBrowserScreen(
                    modifier = Modifier.fillMaxSize(),
                    client = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:9/")),
                    accessToken = "token",
                    owner = "octocat",
                    name = "controlegithub",
                    defaultBranch = "main",
                    isOffline = true,
                    onBack = {},
                    onSessionExpired = {},
                )
            }
        }

        compose.onNodeWithText("Código").assertIsDisplayed().assert(isHeading())
        compose
            .onNodeWithTag("code_breadcrumb_root")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsSelected()
        compose
            .onNodeWithText("Modo offline: conexão necessária para ler o código.")
            .assertIsDisplayed()
            .assert(isPoliteLiveRegion())
    }

    @Test
    fun testGitHubCodeBrowserBreadcrumbSelectionAndSeparator() {
        A11yMockServer { path ->
            when {
                path.contains("/branches") || path.contains("/tags") -> 200 to """[{"name":"main"}]"""
                path.contains("/contents/src") -> 200 to """[{"name":"Main.kt","path":"src/Main.kt","type":"file","size":10}]"""
                path.contains("/contents") -> 200 to """[{"name":"src","path":"src","type":"dir","size":0}]"""
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubCodeBrowserScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        accessToken = "token",
                        owner = "octocat",
                        name = "controlegithub",
                        defaultBranch = "main",
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_src").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_breadcrumb_root").assertIsSelected()
            compose.onNodeWithTag("code_entry_src").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_breadcrumb_0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("/").assertIsDisplayed()
            compose.onNodeWithTag("code_breadcrumb_root").assertIsNotSelected()
            compose
                .onNodeWithTag("code_breadcrumb_0")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsSelected()
        }
    }

    @Test
    fun testGitHubIssueDetailScreenHeadingsAndOfflineLiveRegion() {
        val issueJson =
            """
            {
              "number": 18,
              "title": "Corrigir acessibilidade no fluxo",
              "html_url": "https://github.com/octocat/controlegithub/issues/18",
              "state": "open",
              "body": "Detalhes da issue",
              "user": {"login": "octocat"},
              "assignees": [{"login": "octocat"}],
              "labels": [{"name": "a11y"}]
            }
            """.trimIndent()
        A11yMockServer { path ->
            when {
                path.contains("/issues/18/comments") -> 200 to "[]"
                path.contains("/issues/18") -> 200 to issueJson
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubIssueDetailScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        session = fixtureSession(),
                        issue = fixtureIssue(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Corrigir acessibilidade no fluxo").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Corrigir acessibilidade no fluxo").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Descrição").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Comentários").assertIsDisplayed().assert(isHeading())
            compose
                .onNodeWithText("Modo offline: Conexão necessária para comentar ou editar issues.")
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())
        }
    }

    @Test
    fun testGitHubPullRequestDetailScreenHeadingsAndOfflineLiveRegion() {
        val prJson =
            """
            {
              "number": 42,
              "title": "Adicionar primitivas acessíveis",
              "state": "open",
              "body": "Resumo do PR",
              "user": {"login": "reviewer"},
              "labels": [{"name": "a11y"}],
              "head": {"ref": "feat/a11y", "sha": "0123456789abcdef0123456789abcdef01234567", "repo": {"full_name": "octocat/controlegithub"}},
              "base": {"ref": "main", "repo": {"full_name": "octocat/controlegithub"}}
            }
            """.trimIndent()
        A11yMockServer { path ->
            when {
                path.contains("/pulls/42/files") -> 200 to "[]"
                path.contains("/pulls/42/reviews") -> 200 to "[]"
                path.contains("/issues/42/comments") -> 200 to "[]"
                path.contains("/check-runs") -> 200 to """{"check_runs":[]}"""
                path.contains("/status") -> 200 to """{"state":"success","statuses":[]}"""
                path.contains("/pulls/42") -> 200 to prJson
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        session = fixtureSession(),
                        pullRequest = fixturePullRequest(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Adicionar primitivas acessíveis").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Adicionar primitivas acessíveis").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Origem").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Destino").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("Descrição").assertIsDisplayed().assert(isHeading())

            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasText("Verificações do commit"))
            compose.onNodeWithText("Verificações do commit").assertIsDisplayed().assert(isHeading())

            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_comment_offline_banner"))
            compose
                .onNodeWithTag("pr_comment_offline_banner")
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())

            compose.onNodeWithTag("pr_detail_list").performScrollToNode(hasTestTag("pr_review_offline_banner"))
            compose
                .onNodeWithTag("pr_review_offline_banner")
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())
        }
    }

    @Test
    fun testGitHubRepositoryDetailScreenHeadings() {
        val repoJson =
            """
            {
              "id": 101,
              "name": "controlegithub",
              "full_name": "octocat/controlegithub",
              "owner": {"login": "octocat"},
              "private": false,
              "visibility": "public",
              "default_branch": "main",
              "stargazers_count": 42,
              "forks_count": 3,
              "open_issues_count": 1
            }
            """.trimIndent()
        A11yMockServer { path ->
            when {
                path.contains("/readme") -> 404 to "{}"
                path.contains("/repos/octocat/controlegithub") -> 200 to repoJson
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubRepositoryDetailScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        session = fixtureSession(),
                        repository = fixtureRepository(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = false,
                    )
                }
            }

            compose.onNodeWithText("octocat/controlegithub").assertIsDisplayed().assert(isHeading())
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("README").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("README").assertIsDisplayed().assert(isHeading())
        }
    }

    @Test
    fun testGitHubRepositoryDetailScreenErrorLiveRegion() {
        A11yMockServer { 500 to "{}" }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubRepositoryDetailScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        session = fixtureSession(),
                        repository = fixtureRepository(),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = false,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText(GitHubHttpError.SERVER.userMessage)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose
                .onNodeWithText(GitHubHttpError.SERVER.userMessage)
                .assertIsDisplayed()
                .assert(isPoliteLiveRegion())
        }
    }

    @Test
    fun testGitHubSignInStatusLiveRegion() {
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubSignIn(onConnected = { true })
            }
        }

        compose.onNodeWithText("Conectar ao GitHub").performClick()
        compose
            .onNodeWithTag("github_signin_status")
            .assertIsDisplayed()
            .assert(isPoliteLiveRegion())
    }

    @Test
    fun testKanbanHeadingsAndNonNestedCardActions() {
        val issuesJson =
            """
            [
              {
                "number": 18,
                "title": "Cartão Kanban acessível",
                "html_url": "https://github.com/octocat/controlegithub/issues/18",
                "state": "open",
                "repository": {"full_name": "octocat/controlegithub"},
                "user": {"login": "octocat"},
                "assignees": [],
                "labels": []
              }
            ]
            """.trimIndent()
        A11yMockServer { path ->
            when {
                path.contains("/issues") -> 200 to issuesJson
                else -> 404 to "{}"
            }
        }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubIssuesScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        session = fixtureSession(),
                        sessionRestoring = false,
                        sessionStorageError = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onAppearance = {},
                        initialKanban = true,
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("kanban_card_18").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Seu trabalho").assertIsDisplayed().assert(isHeading())
            compose.onNodeWithText("A fazer").assertIsDisplayed().assert(isHeading())

            val cardNode =
                compose
                    .onNodeWithTag("kanban_card_18")
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    .assert(isButtonRole())
                    .fetchSemanticsNode()
            val moveButtonNode =
                compose
                    .onNodeWithTag("kanban_move_card_18")
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()

            // Verify Mover button is not nested inside the clickable card body
            assertFalse(cardNode.children.any { it.id == moveButtonNode.id })
            assertFalse(
                moveButtonNode.parent?.config?.contains(SemanticsActions.OnClick) == true,
            )
        }
    }

    @Test
    fun testNotificationDetailHeadingAndMarkReadErrorLiveRegion() {
        val notification =
            GitHubNotification(
                id = "thread-1",
                unread = true,
                reason = "mention",
                title = "Nova menção acessível",
                subjectType = "Issue",
                repositoryId = 101L,
                repositoryFullName = "octocat/controlegithub",
                updatedAt = Instant.parse("2026-01-02T12:00:00Z"),
                subjectApiUrl = "https://api.github.com/repos/octocat/controlegithub/issues/18",
            )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                NotificationDetail(
                    modifier = Modifier.fillMaxSize(),
                    notification = notification,
                    onBack = {},
                    onOpenOrigin = {},
                    onOpenRepository = {},
                    onOpenReleases = {},
                    onAppearance = {},
                    markReadError = "Falha ao marcar como lida.",
                )
            }
        }

        compose.onNodeWithText("Nova menção acessível").assertIsDisplayed().assert(isHeading())
        compose
            .onNodeWithText("Falha ao marcar como lida.")
            .assertIsDisplayed()
            .assert(isPoliteLiveRegion())
    }

    @Test
    fun testNotificationsCardRoleAndNonNestedActions() {
        val notificationsJson =
            """
            [
              {
                "id": "thread-1",
                "unread": true,
                "reason": "mention",
                "updated_at": "2026-01-02T12:00:00Z",
                "subject": {
                  "title": "Nova menção acessível",
                  "type": "Issue",
                  "url": "https://api.github.com/repos/octocat/controlegithub/issues/18"
                },
                "repository": {
                  "id": 101,
                  "full_name": "octocat/controlegithub"
                }
              }
            ]
            """.trimIndent()
        A11yMockServer { 200 to notificationsJson }.use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubNotificationsScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = server.client(),
                        session = fixtureSession(),
                        sessionRestoring = false,
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notification-card-thread-1").fetchSemanticsNodes().isNotEmpty()
            }
            val cardNode =
                compose
                    .onNodeWithTag("notification-card-thread-1")
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    .assert(isButtonRole())
                    .fetchSemanticsNode()
            val markReadButtonNode =
                compose
                    .onNodeWithTag("notification-card-mark-read-thread-1")
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()
            compose
                .onNodeWithTag("notification-card-done-thread-1")
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
            compose
                .onNodeWithTag("notification-card-mute-thread-1")
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
            val moreButtonNode =
                compose
                    .onNodeWithTag("notification-card-more-thread-1")
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    .assertHeightIsAtLeast(48.dp)
                    .fetchSemanticsNode()

            assertFalse(cardNode.children.any { it.id == markReadButtonNode.id })
            assertFalse(cardNode.children.any { it.id == moreButtonNode.id })
            assertFalse(
                markReadButtonNode.parent?.config?.contains(SemanticsActions.OnClick) == true,
            )
            assertFalse(
                moreButtonNode.parent?.config?.contains(SemanticsActions.OnClick) == true,
            )

            compose.onNodeWithTag("notification-card-more-thread-1").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notification-card-open-repo-thread-1").fetchSemanticsNodes().isNotEmpty()
            }
            compose
                .onNodeWithTag("notification-card-open-repo-thread-1")
                .assertIsDisplayed()
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
            compose
                .onNodeWithTag("notification-card-open-releases-thread-1")
                .assertIsDisplayed()
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun testDailyMetricBoxMergesDescendants() {
        val summary =
            DailySummary(
                windowStart = Instant.parse("2026-01-01T00:00:00Z"),
                windowEnd = Instant.parse("2026-01-02T00:00:00Z"),
                zoneId = ZoneOffset.UTC,
                metrics =
                    DailySummaryMetrics(
                        totalNotifications = 4,
                        unreadNotifications = 2,
                        reviewRequests = 1,
                        mentions = 0,
                        successfulWorkflows = 3,
                        failedWorkflows = 0,
                        activeIssues = 2,
                    ),
                items = emptyList(),
                dataSource = DailySummaryDataSource.ONLINE,
            )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                DailySummaryCard(summary = summary)
            }
        }

        val metricNode = compose.onNodeWithText("Notificações").fetchSemanticsNode()
        val mergedTexts = metricNode.config[SemanticsProperties.Text].map { it.text }
        assertTrue("Expected merged title, count, and detail in single node: $mergedTexts", mergedTexts.contains("Notificações"))
        assertTrue("Expected merged count '4' in single node: $mergedTexts", mergedTexts.contains("4"))
        assertTrue("Expected merged detail '2 não lidas' in single node: $mergedTexts", mergedTexts.contains("2 não lidas"))
    }
}

private class A11yMockServer(
    private val responder: (String) -> Pair<Int, String>,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val input = socket.getInputStream()
                        val requestLine = readHttpLine(input)
                        while (readHttpLine(input).isNotEmpty()) Unit
                        val path = requestLine.split(' ').getOrNull(1).orEmpty()
                        val (status, body) = responder(path)
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        val statusText = if (status == 200) "OK" else "Error"
                        socket.getOutputStream().apply {
                            write(
                                "HTTP/1.1 $status $statusText\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                                    .toByteArray(StandardCharsets.US_ASCII),
                            )
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

    fun client(): GitHubHttpClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:${server.localPort}/"))

    override fun close() {
        server.close()
        worker.join(1_000)
    }
}

private fun readHttpLine(input: InputStream): String {
    val out = ByteArrayOutputStream()
    while (true) {
        val value = input.read()
        if (value == -1 || value == '\n'.code) break
        if (value != '\r'.code) out.write(value)
    }
    return out.toString(StandardCharsets.US_ASCII.name())
}
