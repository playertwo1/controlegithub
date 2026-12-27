package com.playertwo.controlegithub

import android.graphics.Bitmap
import android.util.Base64
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class GitHubCodeBrowserUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test fun opensFolderFileWithLineNumber() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_App.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_line_1").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("fun", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test fun longMarkdownScrollsToBottomWithPinnedHeaderAndResetsOnFileSwitch() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_README.md").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_README.md").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_markdown_scroll").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Seção Final").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Código").assertIsDisplayed()
            compose.onNodeWithTag("code_breadcrumb_root").assertIsDisplayed()

            compose.onNodeWithText("Seção Final").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Parágrafo final da documentação.").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Código").assertIsDisplayed()
            compose.onNodeWithTag("code_breadcrumb_root").assertIsDisplayed()

            compose.onNodeWithTag("code_breadcrumb_root").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_NOTES.md").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_NOTES.md").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Notas iniciais").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Notas iniciais").assertIsDisplayed()
        }
    }

    @Test fun nestedMarkdownResolvesRelativeImagesForActiveBranchAndOpensPreview() {
        CodeMock().use { server ->
            val (imageLoader, requestedUrls) = testImageLoader()
            compose.setContent {
                CompositionLocalProvider(LocalGitHubMarkdownImageLoader provides imageLoader) {
                    GitHubCodeBrowserScreen(
                        client = server.client(),
                        accessToken = "fixture-token",
                        owner = "acme",
                        name = "app",
                        defaultBranch = "main",
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_docs").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_docs").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_guide.md").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_guide.md").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Guia de Arquitetura").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithContentDescription("Diagrama").performScrollTo()
            compose.waitUntil(10_000) {
                requestedUrls.contains("https://raw.githubusercontent.com/acme/app/main/docs/images/diagram.png")
            }
            compose.onNodeWithContentDescription("Logo").performScrollTo()
            compose.waitUntil(10_000) {
                requestedUrls.contains("https://raw.githubusercontent.com/acme/app/main/assets/logo.png") &&
                    compose.onAllNodesWithTag("markdown_loaded_image").fetchSemanticsNodes().size >= 2
            }

            compose.onNodeWithContentDescription("Diagrama").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("markdown_image_preview_dialog").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Fechar").performClick()
            compose.onNodeWithTag("markdown_image_preview_dialog").assertDoesNotExist()

            compose.onNodeWithTag("code_ref_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_ref_release").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_ref_release").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_docs").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_docs").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_guide.md").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_guide.md").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Guia de Arquitetura").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Diagrama").performScrollTo()
            compose.waitUntil(10_000) {
                requestedUrls.contains("https://raw.githubusercontent.com/acme/app/release/docs/images/diagram.png")
            }
            assertTrue(requestedUrls.none { it.contains("secret.png") })
        }
    }

    @Test fun offlineBannerShowsReconnectActionWhenAvailable() {
        CodeMock().use { server ->
            val reconnectClicks = AtomicInteger(0)
            compose.setContent {
                CompositionLocalProvider(LocalOfflineReconnect provides { reconnectClicks.incrementAndGet() }) {
                    GitHubCodeBrowserScreen(
                        client = server.client(),
                        accessToken = "fixture-token",
                        owner = "acme",
                        name = "app",
                        defaultBranch = "main",
                        isOffline = true,
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }
            compose.onNodeWithTag("code_offline_banner").assertIsDisplayed()
            compose.onNodeWithTag("offline_reconnect_button").assertIsDisplayed().performClick()
            assertEquals(1, reconnectClicks.get())
        }
    }

    @Test fun refLoadFailureShowsRetryBannerWhilePreservingDefaultBranch() {
        CodeMock(failBranches = true).use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_refs_error_banner").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("code_entry_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_ref_button").assertIsDisplayed()
            compose.onNodeWithText("main").assertIsDisplayed()

            server.setFailBranches(false)
            compose.onNodeWithTag("code_refs_retry_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_refs_error_banner").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("code_ref_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_ref_release").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test fun specialEntriesRenderNonInteractiveBadgeWithoutClickAction() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_latest-link").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_latest-link").assertIsDisplayed().assertHasNoClickAction()
            compose.onNodeWithText("Symlink").assertIsDisplayed()
            compose.onNodeWithTag("code_entry_vendor-sub").assertIsDisplayed().assertHasNoClickAction()
            compose.onNodeWithText("Submódulo").assertIsDisplayed()
        }
    }

    @Test fun markdownFileLinkOpensExternalLinkDialog() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_LINKS.md").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_LINKS.md").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Documentação externa").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Documentação externa").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Abrir link externo?").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("example.com", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Cancelar").performClick()
        }
    }

    @Test
    fun refPickerDialogSurvivesStateRestoration() {
        CodeMock().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                GitHubCodeBrowserScreen(
                    client = client,
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_ref_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_ref_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Branch ou tag").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Branch ou tag").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Branch ou tag").assertIsDisplayed()
        }
    }

    @Test
    fun fileFinderFiltersTreeAndOpensSelectedFile() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_toggle_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_toggle_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_file_docs/guide.md").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_input").performTextInput("guide")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("code_search_file_docs/guide.md").assertIsDisplayed().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Guia de Arquitetura").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Guia de Arquitetura").assertIsDisplayed()
        }
    }

    @Test
    fun codeSearchSubmitsExplicitlyAndOpensMatchedFile() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_toggle_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_toggle_button").performClick()
            compose.onNodeWithTag("code_search_mode_code").performClick()
            compose.onNodeWithTag("code_search_input").performTextInput("main")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            assertTrue(server.requestedPaths().none { it.contains("/search/code") })
            compose.onNodeWithTag("code_search_submit_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_result_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("fun main()", substring = true).assertIsDisplayed()
            compose.onNodeWithTag("code_search_result_App.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_line_1").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test
    fun searchPanelRespectsOfflineGuard() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    isOffline = true,
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.onNodeWithTag("code_search_toggle_button").performClick()
            compose.onNodeWithTag("code_search_offline_banner").assertIsDisplayed()
            compose.onNodeWithTag("code_search_mode_code").performClick()
            compose.onNodeWithTag("code_search_input").performTextInput("main")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("code_search_submit_button").assertIsNotEnabled()
            assertTrue(server.requestedPaths().none { it.contains("/git/trees/") || it.contains("/search/code") })
        }
    }

    @Test
    fun codeSearchRateLimitShowsRetryBannerAndRecovers() {
        CodeMock(failCodeSearchRateLimit = true).use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_toggle_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_toggle_button").performClick()
            compose.onNodeWithTag("code_search_mode_code").performClick()
            compose.onNodeWithTag("code_search_input").performTextInput("main")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("code_search_submit_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_error_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Limite de buscas", substring = true).assertIsDisplayed()

            server.setFailCodeSearchRateLimit(false)
            compose.onNodeWithTag("code_search_retry_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_result_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test
    fun openingCodeSearchMatchOnFeatureBranchSwitchesToDefaultBranch() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_ref_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_ref_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_ref_release").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_ref_release").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("release").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("code_search_toggle_button").performClick()
            compose.onNodeWithTag("code_search_mode_code").performClick()
            compose.onNodeWithTag("code_search_default_branch_note").assertIsDisplayed()
            compose.onNodeWithTag("code_search_input").performTextInput("main")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("code_search_submit_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_result_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_result_App.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_line_1").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("code_branch_switch_notice").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("main").assertIsDisplayed()
            compose.onNodeWithTag("code_branch_switch_notice").assertIsDisplayed()
            assertTrue(
                "Expected App.kt to be fetched on default branch main",
                server.requestedPaths().any { it.contains("/contents/App.kt?ref=main") },
            )
            assertTrue(
                "Did not expect App.kt to be fetched on release branch",
                server.requestedPaths().none { it.contains("/contents/App.kt?ref=release") },
            )
        }
    }

    @Test
    fun codeSearchShowsResultSummaryAndLoadsNextPage() {
        CodeMock(paginatedCodeSearch = true).use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_toggle_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_toggle_button").performClick()
            compose.onNodeWithTag("code_search_mode_code").performClick()
            compose.onNodeWithTag("code_search_input").performTextInput("main")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("code_search_submit_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_result_App.kt").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("code_search_load_more_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Exibindo 1 de 2 resultados").assertIsDisplayed()
            compose.onNodeWithTag("code_search_load_more_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_result_docs/guide.md").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Exibindo 2 de 2 resultados").assertIsDisplayed()
            compose.onNodeWithTag("code_search_result_App.kt").assertIsDisplayed()
            compose.onNodeWithTag("code_search_result_docs/guide.md").assertIsDisplayed()
            compose.onNodeWithTag("code_search_load_more_button").assertDoesNotExist()
            assertTrue(server.requestedPaths().any { it.contains("/search/code") && it.contains("page=2") })
        }
    }

    @Test
    fun codeSearchReloadsSubmittedQueryAfterStateRestoration() {
        CodeMock().use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                GitHubCodeBrowserScreen(
                    client = client,
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_toggle_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_toggle_button").performClick()
            compose.onNodeWithTag("code_search_mode_code").performClick()
            compose.onNodeWithTag("code_search_input").performTextInput("main")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("code_search_submit_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_result_App.kt").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_search_result_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_search_result_App.kt").assertIsDisplayed()
        }
    }

    @Test
    fun textFileActionBarTriggersCopyShareAndOpenInGitHubCallbacks() {
        CodeMock().use { server ->
            val copiedTexts = ConcurrentLinkedQueue<String>()
            val sharedUrls = ConcurrentLinkedQueue<String>()
            val openedUrls = ConcurrentLinkedQueue<String>()
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                    onCopyText = { copiedTexts.add(it) },
                    onShareUrl = { sharedUrls.add(it) },
                    onOpenInGitHub = { openedUrls.add(it) },
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_App.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_file_action_bar").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("code_source_selection").fetchSemanticsNodes().isNotEmpty()
            }

            compose
                .onNodeWithTag("code_file_copy_button")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            assertEquals(listOf("fun main()"), copiedTexts.toList())
            compose.onNodeWithTag("code_file_feedback_banner").assertIsDisplayed()
            compose.onNodeWithText("Conteúdo copiado").assertIsDisplayed()

            compose
                .onNodeWithTag("code_file_copy_link_button")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            assertEquals(
                listOf("fun main()", "https://github.com/acme/app/blob/main/App.kt"),
                copiedTexts.toList(),
            )
            compose.onNodeWithText("Link copiado").assertIsDisplayed()

            compose
                .onNodeWithTag("code_file_share_button")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            assertEquals(listOf("https://github.com/acme/app/blob/main/App.kt"), sharedUrls.toList())

            compose
                .onNodeWithTag("code_file_open_github_button")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            assertEquals(listOf("https://github.com/acme/app/blob/main/App.kt"), openedUrls.toList())
        }
    }

    @Test
    fun textFileWithoutValidHtmlUrlHidesLinkActionsButKeepsCopy() {
        CodeMock().use { server ->
            val copiedTexts = ConcurrentLinkedQueue<String>()
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                    onCopyText = { copiedTexts.add(it) },
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_NoUrl.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_NoUrl.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_file_action_bar").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("code_file_copy_button").assertIsDisplayed().performClick()
            assertEquals(listOf("val withoutUrl = true"), copiedTexts.toList())
            compose.onNodeWithTag("code_file_share_button").assertDoesNotExist()
            compose.onNodeWithTag("code_file_copy_link_button").assertDoesNotExist()
            compose.onNodeWithTag("code_file_open_github_button").assertDoesNotExist()
        }
    }

    @Test
    fun longSourceFileIsSelectableAndScrollsToLaterLines() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_LongFile.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_LongFile.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_source_selection").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithTag("code_line_1").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("code_source_list").performScrollToIndex(249)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_line_250").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_line_250").assertIsDisplayed()
            compose.onNodeWithText("val line250 = 250", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun shareFailureShowsFeedbackBanner() {
        CodeMock().use { server ->
            compose.setContent {
                GitHubCodeBrowserScreen(
                    client = server.client(),
                    accessToken = "fixture-token",
                    owner = "acme",
                    name = "app",
                    defaultBranch = "main",
                    onBack = {},
                    onSessionExpired = {},
                    shareUrl = { _, _ -> false },
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_entry_App.kt").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("code_entry_App.kt").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("code_file_action_bar").fetchSemanticsNodes().isNotEmpty()
            }

            compose
                .onNodeWithTag("code_file_share_button")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            compose.onNodeWithTag("code_file_feedback_banner").assertIsDisplayed()
            compose.onNodeWithText("Não foi possível compartilhar o link.").assertIsDisplayed()
        }
    }

    @Test
    fun gitHubSignInShowsCopyConfirmationClearsOnCodeChangeAndMeetsTouchTargetHeight() {
        val copyShouldSucceed = AtomicBoolean(true)
        val copiedCodes = ConcurrentLinkedQueue<String>()
        val uiState =
            mutableStateOf(
                DeviceSignInUiState(
                    authorization =
                        DeviceAuthorization(
                            deviceCode = "device-1",
                            userCode = "ABCD-1234",
                            verificationUri = "https://github.com/login/device",
                            expiresInSeconds = 900L,
                            intervalSeconds = 5L,
                        ),
                    connecting = true,
                    message = "Insira o código no GitHub para continuar.",
                ),
            )

        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubSignInContent(
                    uiState = uiState.value,
                    onCopyCode = { code ->
                        copiedCodes.add(code)
                        copyShouldSucceed.get()
                    },
                )
            }
        }

        compose.onNodeWithTag("github_signin_copy_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("github_signin_open_github_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("github_signin_cancel_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        compose.onNodeWithTag("github_signin_copy_button").performClick()
        assertEquals(listOf("ABCD-1234"), copiedCodes.toList())
        compose
            .onNodeWithTag("github_signin_copy_feedback")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("Código copiado").assertIsDisplayed()

        uiState.value =
            uiState.value.copy(
                authorization =
                    DeviceAuthorization(
                        deviceCode = "device-2",
                        userCode = "WXYZ-5678",
                        verificationUri = "https://github.com/login/device",
                        expiresInSeconds = 900L,
                        intervalSeconds = 5L,
                    ),
            )
        compose.waitForIdle()
        compose.onNodeWithTag("github_signin_copy_feedback").assertDoesNotExist()

        copyShouldSucceed.set(false)
        compose.onNodeWithTag("github_signin_copy_button").performClick()
        compose.onNodeWithTag("github_signin_copy_feedback").assertIsDisplayed()
        compose.onNodeWithText("Não foi possível copiar o código.").assertIsDisplayed()
    }
}

private class CodeMock(
    failBranches: Boolean = false,
    failCodeSearchRateLimit: Boolean = false,
    private val paginatedCodeSearch: Boolean = false,
) : AutoCloseable {
    private val failBranchesFlag = AtomicBoolean(failBranches)
    private val failCodeSearchRateLimitFlag = AtomicBoolean(failCodeSearchRateLimit)
    private val requests = ConcurrentLinkedQueue<String>()
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    private val encodedKotlin = encode("fun main()")
    private val encodedNoUrl = encode("val withoutUrl = true")
    private val encodedLongKotlin =
        encode(
            (1..250).joinToString("\n") { line -> "val line$line = $line" },
        )
    private val encodedLinks =
        encode(
            """
            # Referências

            [Documentação externa](https://example.com/docs)
            """.trimIndent(),
        )
    private val encodedLongReadme =
        encode(
            buildString {
                appendLine("# Documentação Principal")
                appendLine()
                repeat(45) { index ->
                    appendLine("Parágrafo de documentação número ${index + 1} com detalhes sobre o módulo e fluxo de dados.")
                    appendLine()
                }
                appendLine("## Seção Final")
                appendLine()
                appendLine("Parágrafo final da documentação.")
            },
        )
    private val encodedNotes =
        encode(
            buildString {
                appendLine("# Notas iniciais")
                appendLine()
                repeat(30) { index ->
                    appendLine("Nota complementar ${index + 1}.")
                    appendLine()
                }
            },
        )
    private val encodedGuide =
        encode(
            """
            # Guia de Arquitetura

            ![Diagrama](./images/diagram.png)

            ![Logo](../assets/logo.png)

            ![Escapado](../../secret.png)
            """.trimIndent(),
        )
    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val input = socket.getInputStream()
                        val first = readLine(input)
                        requests.add(first)
                        while (readLine(input).isNotEmpty()) Unit
                        val failBranchesNow = first.contains("/branches") && failBranchesFlag.get()
                        val failCodeSearchNow = first.contains("/search/code") && failCodeSearchRateLimitFlag.get()
                        val statusLine =
                            when {
                                failBranchesNow -> "HTTP/1.1 500 Internal Server Error"
                                failCodeSearchNow -> "HTTP/1.1 403 Forbidden"
                                else -> "HTTP/1.1 200 OK"
                            }
                        val body =
                            when {
                                failBranchesNow -> {
                                    """{"message":"boom"}"""
                                }

                                failCodeSearchNow -> {
                                    """{"message":"API rate limit exceeded"}"""
                                }

                                first.contains("/git/trees/") -> {
                                    """{"truncated":false,"tree":[""" +
                                        """{"path":"docs","type":"tree"},""" +
                                        """{"path":"docs/guide.md","type":"blob"},""" +
                                        """{"path":"App.kt","type":"blob"},""" +
                                        """{"path":"README.md","type":"blob"}]}"""
                                }

                                first.contains("/search/code") -> {
                                    when {
                                        paginatedCodeSearch && first.contains("page=2") -> {
                                            """{"total_count":2,"items":[""" +
                                                """{"name":"App.kt","path":"App.kt","text_matches":[{"fragment":"fun main()"}]},""" +
                                                """{"name":"guide.md","path":"docs/guide.md","text_matches":[{"fragment":"Guia de Arquitetura"}]}]}"""
                                        }

                                        paginatedCodeSearch -> {
                                            """{"total_count":2,"items":[{"name":"App.kt","path":"App.kt","text_matches":[{"fragment":"fun main()"}]}]}"""
                                        }

                                        else -> {
                                            """{"total_count":1,"items":[{"name":"App.kt","path":"App.kt","text_matches":[{"fragment":"fun main()"}]}]}"""
                                        }
                                    }
                                }

                                first.contains("/branches") -> {
                                    """[{"name":"main"},{"name":"release"}]"""
                                }

                                first.contains("/tags") -> {
                                    """[]"""
                                }

                                first.contains("App.kt") -> {
                                    """{"name":"App.kt","path":"App.kt","type":"file","size":11,"encoding":"base64",""" +
                                        """"content":"$encodedKotlin","html_url":"https://github.com/acme/app/blob/main/App.kt"}"""
                                }

                                first.contains("NoUrl.kt") -> {
                                    """{"name":"NoUrl.kt","path":"NoUrl.kt","type":"file","size":21,"encoding":"base64","content":"$encodedNoUrl"}"""
                                }

                                first.contains("LongFile.kt") -> {
                                    """{"name":"LongFile.kt","path":"LongFile.kt","type":"file","size":4500,"encoding":"base64",""" +
                                        """"content":"$encodedLongKotlin","html_url":"https://github.com/acme/app/blob/main/LongFile.kt"}"""
                                }

                                first.contains("LINKS.md") -> {
                                    """{"name":"LINKS.md","path":"LINKS.md","type":"file","size":120,"encoding":"base64","content":"$encodedLinks"}"""
                                }

                                first.contains("README.md") -> {
                                    """{"name":"README.md","path":"README.md","type":"file","size":3000,"encoding":"base64","content":"$encodedLongReadme"}"""
                                }

                                first.contains("NOTES.md") -> {
                                    """{"name":"NOTES.md","path":"NOTES.md","type":"file","size":1000,"encoding":"base64","content":"$encodedNotes"}"""
                                }

                                first.contains("docs/guide.md") -> {
                                    """{"name":"guide.md","path":"docs/guide.md","type":"file","size":200,"encoding":"base64","content":"$encodedGuide"}"""
                                }

                                first.contains("/contents/docs") -> {
                                    """[{"name":"guide.md","path":"docs/guide.md","type":"file","size":200}]"""
                                }

                                else -> {
                                    """[{"name":"docs","path":"docs","type":"dir","size":0},""" +
                                        """{"name":"App.kt","path":"App.kt","type":"file","size":11},""" +
                                        """{"name":"NoUrl.kt","path":"NoUrl.kt","type":"file","size":21},""" +
                                        """{"name":"LongFile.kt","path":"LongFile.kt","type":"file","size":4500},""" +
                                        """{"name":"LINKS.md","path":"LINKS.md","type":"file","size":120},""" +
                                        """{"name":"NOTES.md","path":"NOTES.md","type":"file","size":1000},""" +
                                        """{"name":"README.md","path":"README.md","type":"file","size":3000},""" +
                                        """{"name":"latest-link","path":"latest-link","type":"symlink","size":0},""" +
                                        """{"name":"vendor-sub","path":"vendor-sub","type":"submodule","size":0}]"""
                                }
                            }
                        val bytes = body.toByteArray()
                        socket.getOutputStream().apply {
                            write("$statusLine\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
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

    fun setFailBranches(value: Boolean) {
        failBranchesFlag.set(value)
    }

    fun setFailCodeSearchRateLimit(value: Boolean) {
        failCodeSearchRateLimitFlag.set(value)
    }

    fun requestedPaths(): List<String> = requests.toList()

    fun client() = GitHubHttpClient(URI.create("http://127.0.0.1:${server.localPort}/"), 5_000, 5_000)

    override fun close() {
        server.close()
        worker.join(1_000)
    }

    private fun encode(text: String) = Base64.encodeToString(text.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
}

private fun testImageLoader(): Pair<GitHubMarkdownImageLoader, ConcurrentLinkedQueue<String>> {
    val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    val bytes =
        ByteArrayOutputStream()
            .use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }.also { bitmap.recycle() }
    val requestedUrls = ConcurrentLinkedQueue<String>()
    val loader =
        GitHubMarkdownImageLoader { url ->
            requestedUrls.add(url.toString())
            CodeBrowserTestImageConnection(url, bytes)
        }
    return loader to requestedUrls
}

private class CodeBrowserTestImageConnection(
    url: URL,
    private val bytes: ByteArray,
) : HttpURLConnection(url) {
    override fun connect() = Unit

    override fun disconnect() = Unit

    override fun usingProxy() = false

    override fun getResponseCode() = HTTP_OK

    override fun getContentType() = "image/png"

    override fun getInputStream(): InputStream = ByteArrayInputStream(bytes)
}

private fun readLine(input: InputStream): String {
    val out = ByteArrayOutputStream()
    while (true) {
        val value = input.read()
        if (value == -1 || value == '\n'.code) break
        if (value != '\r'.code) out.write(value)
    }
    return out.toString(StandardCharsets.US_ASCII.name())
}
