package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Folder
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.URI
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AccessibilityComprehensiveUiTest {

    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession(login: String = "octocat") = GitHubSession(
        user = GitHubUser(
            login = login,
            profileUrl = "https://github.com/$login"
        ),
        credentials = SessionCredentials(accessToken = "valid-token-123", userLogin = login)
    )

    @Composable
    private fun DockFixture(selectedPage: Int, onSelectPage: (Int) -> Unit) {
        Surface(modifier = Modifier.fillMaxWidth().testTag("dock_surface")) {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                val labels = listOf("Início", "Repos", "Trabalho", "Avisos")
                val icons = listOf(
                    Icons.Outlined.Home,
                    Icons.Outlined.Folder,
                    Icons.Outlined.CheckCircle,
                    Icons.Outlined.Notifications
                )
                labels.forEachIndexed { index, label ->
                    NavigationBarItem(
                        modifier = Modifier.testTag("dock_item_$index"),
                        selected = selectedPage == index,
                        onClick = { onSelectPage(index) },
                        icon = { Icon(icons[index], contentDescription = null) },
                        label = { Text(label) }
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
                        onThemeModeChange = { selectedTheme = it }
                    )
                }
            }
        }

        compose.onNodeWithText("Aparência")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        listOf("Sistema", "Claro", "Escuro").forEach { label ->
            compose.onNodeWithText(label)
                .assertIsDisplayed()
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        }

        compose.onNodeWithTag("appearance_preference_error")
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
                    onAppearance = {}
                )
            }
        }

        compose.onNodeWithText("Seu trabalho")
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
        val entries = listOf(
            RecentRepositoryEntry(1L, "octocat", "controlegithub", "octocat/controlegithub"),
            RecentRepositoryEntry(2L, "octocat", "pedalborne", "octocat/pedalborne")
        )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                RecentRepositoriesSection(
                    entries = entries,
                    onClearHistory = { cleared = true },
                    onSelectEntry = {},
                    modifier = Modifier.testTag("home_recent_repositories_section"),
                    useCardContainer = true
                )
            }
        }

        compose.onNodeWithTag("home_recent_repositories_section").assertIsDisplayed()
        compose.onNodeWithTag("clear_recent_repositories_button")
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
                        modifier = Modifier.minTouchTargetHeight().testTag("repo_star_button")
                    )
                    FilterChip(
                        selected = false,
                        onClick = {},
                        label = { Text("Acompanhar (Watch)") },
                        modifier = Modifier.minTouchTargetHeight().testTag("repo_watch_button")
                    )
                }
            }
        }

        compose.onNodeWithTag("repo_star_button")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("repo_watch_button")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun testMarkdownHeadingSemantics() {
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubMarkdownContent(
                    markdown = "# Título Principal\n\n## Subtítulo\n\nParágrafo comum"
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Título Principal").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Título Principal")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Subtítulo")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose.onNodeWithText("Parágrafo comum")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading))
    }

    @Test
    fun testDailySummaryExportBannerPoliteLiveRegion() {
        val summary = DailySummary(
            windowStart = Instant.parse("2026-01-01T00:00:00Z"),
            windowEnd = Instant.parse("2026-01-02T00:00:00Z"),
            zoneId = ZoneOffset.UTC,
            metrics = DailySummaryMetrics(
                totalNotifications = 4,
                unreadNotifications = 2,
                reviewRequests = 1,
                mentions = 0,
                successfulWorkflows = 3,
                failedWorkflows = 0,
                activeIssues = 2
            ),
            items = emptyList(),
            dataSource = DailySummaryDataSource.ONLINE
        )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                DailySummaryCard(summary = summary)
            }
        }

        compose.onNodeWithTag("daily_summary_export_button").performClick()
        compose.onNodeWithTag("daily_summary_export_feedback")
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
                    fieldTag = "a11y_editor"
                )
            }
        }

        compose.onNodeWithTag("a11y_editor_write")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsSelected()
        compose.onNodeWithTag("a11y_editor_preview")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotSelected()

        compose.onNodeWithTag("a11y_editor_preview").performClick()
        compose.onNodeWithTag("a11y_editor_preview").assertIsSelected()
        compose.onNodeWithTag("a11y_editor_write").assertIsNotSelected()
    }

    @Test
    fun testPullRequestFileCardRoleAndExpandableStateSemantics() {
        val file = GitHubPullRequestFile(
            filename = "AccessibilityComponents.kt",
            status = "modified",
            additions = 12,
            deletions = 2,
            changes = 14,
            patch = "@@ -1,2 +1,4 @@\n+fun accessibleHeading() {}"
        )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                var expanded by remember { mutableStateOf(false) }
                PullRequestFileCard(
                    file = file,
                    expanded = expanded,
                    onToggle = { expanded = !expanded }
                )
            }
        }

        compose.onNodeWithText("AccessibilityComponents.kt")
            .assertIsDisplayed()
            .assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Recolhido"))
            .performClick()

        compose.onNodeWithText("AccessibilityComponents.kt")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expandido"))
    }
}
