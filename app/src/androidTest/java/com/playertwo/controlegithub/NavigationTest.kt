package com.playertwo.controlegithub

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class NavigationTest {
    @get:Rule val compose = createAndroidComposeRule<NavigationTestActivity>()

    @Test fun missingOAuthConfigurationIsDisclosed() {
        if (BuildConfig.GITHUB_OAUTH_CLIENT_ID.isBlank()) {
            compose.onNodeWithText("Conectar ao GitHub").performClick()
            compose
                .onNodeWithText("Integração GitHub indisponível · app OAuth não configurado")
                .assertIsDisplayed()
        }
    }

    @Test fun repositoriesTabRequiresAnAccountAndDoesNotShowDemoRows() {
        compose.onNodeWithText("Explorar demonstração").performClick()
        compose.onNodeWithText("Repos").performClick()
        compose.onNodeWithText("Seus repositórios").assertIsDisplayed()
        compose
            .onNodeWithText("Conecte sua conta GitHub para ver os repositórios que ela pode acessar.")
            .assertIsDisplayed()
        compose.onNodeWithText("ideias_standard").assertDoesNotExist()
    }

    @Test fun eachFloatingDestinationSelectsItsPage() {
        compose.onNodeWithText("Explorar demonstração").performClick()

        val destinations =
            listOf(
                "Início" to "Seu centro de comando",
                "Repos" to "Seus repositórios",
                "Trabalho" to "Seu trabalho",
                "Avisos" to "Notificações",
            )
        destinations.forEach { (destination, heading) ->
            compose.onNodeWithText(destination).performClick()
            compose.onNodeWithText(destination).assertIsSelected()
            compose.onNodeWithText(heading).assertIsDisplayed()
        }
    }

    @Test fun dockExposesAccessibleTabsInOrderWithLargeTouchTargets() {
        compose.onNodeWithText("Explorar demonstração").performClick()

        val labels = listOf("Início", "Repos", "Trabalho", "Avisos")
        val density = compose.activity.resources.displayMetrics.density
        val centers =
            labels.map { label ->
                val node = compose.onNodeWithText(label)
                node.assertIsDisplayed()
                node.assertHasClickAction()
                node.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

                val bounds = node.fetchSemanticsNode().boundsInRoot
                assertTrue("$label target is narrower than 48dp", bounds.width / density >= 48f)
                assertTrue("$label target is shorter than 48dp", bounds.height / density >= 48f)
                bounds.center.x
            }
        assertTrue("Dock destinations are not in visual order", centers.zipWithNext().all { (left, right) -> left < right })

        labels.forEach { selected ->
            compose.onNodeWithText(selected).performClick()
            labels.forEach { label ->
                if (label == selected) {
                    compose.onNodeWithText(label).assertIsSelected()
                } else {
                    compose.onNodeWithText(label).assertIsNotSelected()
                }
            }
        }
    }

    @Test fun selectedDestinationSurvivesActivityRecreation() {
        compose.onNodeWithText("Explorar demonstração").performClick()
        compose.onNodeWithText("Repos").performClick()

        compose.activityRule.scenario.recreate()
        compose.waitForIdle()

        compose.onNodeWithText("Repos").assertIsSelected()
        compose.onNodeWithText("Seus repositórios").assertIsDisplayed()
    }

    @Test fun demoBackReturnsToHomeTabBeforeWelcome() {
        compose.onNodeWithText("Explorar demonstração").performClick()
        compose.onNodeWithText("Repos").performClick()
        compose.onNodeWithText("Repos").assertIsSelected()

        pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("Início").assertIsSelected()
        compose.onNodeWithText("Seu centro de comando").assertIsDisplayed()

        pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("Explorar demonstração").assertIsDisplayed()
    }

    @Test fun appearanceOverlayFromWelcomeAndDemoPreservesDemoSelection() {
        compose.onNodeWithContentDescription("Configurações de aparência").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Aparência").assertCountEquals(1)
        compose.onNodeWithText("Explorar demonstração").assertDoesNotExist()

        pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("Explorar demonstração").assertIsDisplayed()

        compose.onNodeWithText("Explorar demonstração").performClick()
        compose.waitForIdle()
        val firstDemoRepo = DemoData.repositories.first()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(firstDemoRepo.name))
        compose.onNodeWithText(firstDemoRepo.name).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("← Voltar").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()

        compose.onNodeWithContentDescription("Configurações de aparência").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Aparência").assertCountEquals(1)
        compose.onNodeWithText("← Voltar").assertDoesNotExist()

        pressBack()
        compose.waitForIdle()
        compose.onNodeWithText("Aparência").assertDoesNotExist()
        compose.onNodeWithText("← Voltar").assertIsDisplayed()
        compose.onNodeWithText(firstDemoRepo.name).assertIsDisplayed()
    }
}

class AuthenticatedNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun tabMatcher(label: String): SemanticsMatcher = hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    @Test fun signedInSessionOpensDashboardDirectlyAndScopesBackToTabs() {
        NavigationFixtureApi().use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val session =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = session,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                    )
                }
            }

            compose.waitForIdle()
            compose.onNodeWithText("Abrir painel").assertDoesNotExist()
            compose.onNode(tabMatcher("Início")).assertIsSelected()
            compose.onNodeWithText("Seu centro de comando").assertIsDisplayed()
            compose.runOnUiThread {
                assertFalse(
                    "Root BackHandler must be disabled on signed-in Início tab",
                    compose.activity.onBackPressedDispatcher.hasEnabledCallbacks(),
                )
            }

            listOf("Repos", "Trabalho", "Avisos").forEach { tab ->
                compose.onNode(tabMatcher(tab)).performClick()
                compose.waitForIdle()
                compose.onNode(tabMatcher(tab)).assertIsSelected()
                compose.runOnUiThread {
                    assertTrue(
                        "Root BackHandler should be enabled on $tab",
                        compose.activity.onBackPressedDispatcher.hasEnabledCallbacks(),
                    )
                    compose.activity.onBackPressedDispatcher.onBackPressed()
                }
                compose.waitForIdle()
                compose.onNode(tabMatcher("Início")).assertIsSelected()
                compose.onNodeWithText("Seu centro de comando").assertIsDisplayed()
                compose.runOnUiThread {
                    assertFalse(
                        "Root BackHandler must be disabled after returning to Início from $tab",
                        compose.activity.onBackPressedDispatcher.hasEnabledCallbacks(),
                    )
                }
            }
        }
    }

    @Test fun clearingSessionReturnsToWelcomeAndReconnectAutoEntersHome() {
        NavigationFixtureApi().use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val session =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token"),
                )
            val sessionState = mutableStateOf<GitHubSession?>(session)
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = sessionState.value,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { connected ->
                            sessionState.value = connected
                            true
                        },
                        onSessionExpired = { sessionState.value = null },
                        onLogout = { sessionState.value = null },
                        onThemeModeChange = {},
                    )
                }
            }

            compose.waitForIdle()
            compose.onNode(tabMatcher("Repos")).performClick()
            compose.onNode(tabMatcher("Repos")).assertIsSelected()

            compose.runOnIdle { sessionState.value = null }
            compose.waitForIdle()
            compose.onNodeWithText("Explorar demonstração").assertIsDisplayed()
            compose.onNode(tabMatcher("Início")).assertDoesNotExist()

            compose.runOnIdle { sessionState.value = session }
            compose.waitForIdle()
            compose.onNode(tabMatcher("Início")).assertIsSelected()
            compose.onNodeWithText("Seu centro de comando").assertIsDisplayed()
        }
    }

    @Test fun openingRepositoryAndCreateIssueHidesBottomBarAndBackPopsStack() {
        NavigationFixtureApi(includeSampleRepository = true).use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val session =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = session,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                    )
                }
            }

            compose.waitForIdle()
            compose.onNode(tabMatcher("Repos")).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repo_card_101").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_card_101").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("fixture-user/controlegithub").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithContentDescription("Voltar aos repositórios").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(tabMatcher("Repos")).assertDoesNotExist()
            compose.onNode(tabMatcher("Início")).assertDoesNotExist()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Nova issue").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Nova issue").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("create_issue_title_input").assertIsDisplayed()
            compose.onNode(tabMatcher("Repos")).assertDoesNotExist()

            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithText("fixture-user/controlegithub").performScrollTo().assertIsDisplayed()
            compose.onNode(tabMatcher("Repos")).assertDoesNotExist()

            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNode(tabMatcher("Repos")).assertIsSelected()
            compose.onNode(tabMatcher("Início")).assertIsDisplayed()
        }
    }

    @Test fun switchingAccountClearsHoistedRouteStack() {
        NavigationFixtureApi(includeSampleRepository = true).use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val firstSession =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token-1"),
                )
            val secondSession =
                GitHubSession(
                    GitHubUser("second-user", "https://github.com/second-user"),
                    SessionCredentials("fixture-token-2"),
                )
            val sessionState = mutableStateOf<GitHubSession?>(firstSession)
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = sessionState.value,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { connected ->
                            sessionState.value = connected
                            true
                        },
                        onSessionExpired = { sessionState.value = null },
                        onLogout = { sessionState.value = null },
                        onThemeModeChange = {},
                    )
                }
            }

            compose.waitForIdle()
            compose.onNode(tabMatcher("Repos")).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repo_card_101").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_card_101").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("fixture-user/controlegithub").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithContentDescription("Voltar aos repositórios").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(tabMatcher("Repos")).assertDoesNotExist()

            compose.runOnIdle { sessionState.value = secondSession }
            compose.waitForIdle()
            compose.onNode(tabMatcher("Repos")).assertIsDisplayed()
            compose.onNodeWithContentDescription("Voltar aos repositórios").assertDoesNotExist()
            compose.onNodeWithText("fixture-user/controlegithub").assertDoesNotExist()
        }
    }

    @Test fun appearanceOverlayFromSignedInTabPreservesSearchAndAvoidsReload() {
        NavigationFixtureApi(includeSampleRepository = true).use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val session =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = session,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                    )
                }
            }

            compose.waitForIdle()
            compose.onNode(tabMatcher("Repos")).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repo_card_101").fetchSemanticsNodes().isNotEmpty()
            }
            val initialRepoRequests = api.repoListRequestCount()
            compose.onNodeWithText("Buscar repositórios").performTextInput("controle")
            compose.waitForIdle()
            compose.onNodeWithText("controle").assertIsDisplayed()

            compose.onNodeWithContentDescription("Configurações de aparência").performClick()
            compose.waitForIdle()
            compose.onAllNodesWithText("Aparência").assertCountEquals(1)
            compose.onNodeWithText("Seus repositórios").assertDoesNotExist()
            compose.onNodeWithTag("repo_card_101").assertDoesNotExist()

            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithText("Aparência").assertDoesNotExist()
            compose.onNodeWithText("Seus repositórios").assertIsDisplayed()
            compose.onNodeWithText("controle").assertIsDisplayed()
            compose.onNodeWithTag("repo_card_101").assertIsDisplayed()
            assertEquals(initialRepoRequests, api.repoListRequestCount())
        }
    }

    @Test fun creatingIssueFromRepositoryWorkPushesRouteAndRefreshesOnSubmit() {
        NavigationFixtureApi(
            includeSampleRepository = true,
            includeRepositoryWorkIssues = true,
        ).use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val session =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = session,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                    )
                }
            }

            compose.waitForIdle()
            compose.onNode(tabMatcher("Repos")).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repo_card_101").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_card_101").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repository_work_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repository_work_button").performScrollTo().performClick()
            compose.onNodeWithTag("repo_work_tab_issues").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Issue inicial").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("repo_work_new_issue_button").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("create_issue_title_input").assertIsDisplayed()

            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            compose.onNodeWithTag("repo_work_new_issue_button").assertIsDisplayed()
            compose.onNodeWithText("Issue inicial").assertIsDisplayed()

            compose.onNodeWithTag("repo_work_new_issue_button").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("create_issue_title_input").performTextInput("Nova issue criada")
            closeSoftKeyboard() // o teclado abrindo no CI faz o clique errar o botão
            compose.onNodeWithTag("create_issue_submit_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Nova issue criada").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_work_new_issue_button").assertIsDisplayed()
            compose.onNodeWithText("Nova issue criada").assertIsDisplayed()
        }
    }

    @Test fun openingCachedPullRequestOfflineShowsOfflineBannersAndHidesEditors() {
        NavigationFixtureApi(failPullRequestSearchWithNetworkError = true).use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val cacheStore =
                NavigationMemoryCacheStore().apply {
                    put(
                        accountLogin = "fixture-user",
                        resourceKey = githubPullRequestsPath(GitHubPullRequestFilter.OPEN),
                        payload = CACHED_OPEN_PULL_REQUEST_SEARCH_JSON,
                    )
                }
            val session =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = session,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                        cacheStore = cacheStore,
                    )
                }
            }

            compose.waitForIdle()
            compose.onNode(tabMatcher("Trabalho")).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Pull requests").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Pull requests").performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText("Ajustar navegação offline")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithText("Ajustar navegação offline").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_detail_list").fetchSemanticsNodes().isNotEmpty() &&
                    compose
                        .onAllNodesWithText("Detalhes do pull request em cache.")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
            }

            compose
                .onNodeWithTag("pr_detail_list")
                .performScrollToNode(hasTestTag("pr_comment_offline_banner"))
            compose.onNodeWithTag("pr_comment_offline_banner").assertIsDisplayed()
            compose.onNodeWithTag("pr_comment_input").assertDoesNotExist()

            compose
                .onNodeWithTag("pr_detail_list")
                .performScrollToNode(hasTestTag("pr_review_offline_banner"))
            compose.onNodeWithTag("pr_review_offline_banner").assertIsDisplayed()
            compose.onNodeWithTag("pr_review_event_selector").assertDoesNotExist()
        }
    }
}

private const val CACHED_OPEN_PULL_REQUEST_SEARCH_JSON =
    """{"total_count":1,"incomplete_results":false,"items":[""" +
        """{"number":42,"title":"Ajustar navegação offline","state":"open",""" +
        """"repository_url":"https://api.github.com/repos/fixture-user/controlegithub",""" +
        """"html_url":"https://github.com/fixture-user/controlegithub/pull/42",""" +
        """"user":{"login":"reviewer-user"},"labels":[],"pull_request":{"merged_at":null}}]}"""

private const val FIXTURE_PULL_REQUEST_DETAIL_JSON =
    """{"number":42,"title":"Ajustar navegação offline","state":"open","merged_at":null,""" +
        """"body":"Detalhes do pull request em cache.","user":{"login":"reviewer-user"},"labels":[],""" +
        """"head":{"ref":"fix/offline-pr","sha":"0123456789abcdef0123456789abcdef01234567",""" +
        """"repo":{"full_name":"fixture-user/controlegithub"}},""" +
        """"base":{"ref":"main","repo":{"full_name":"fixture-user/controlegithub"}}}"""

private class NavigationMemoryCacheStore : GitHubCacheStore {
    private val entries = ConcurrentHashMap<Pair<String, String>, CachedResponse>()

    override fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse? = entries[accountLogin to resourceKey]

    override fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        val now = System.currentTimeMillis()
        entries[accountLogin to resourceKey] =
            CachedResponse(
                accountLogin = accountLogin,
                resourceKey = resourceKey,
                payload = payload,
                statusCode = statusCode,
                createdAtMillis = now,
                expiresAtMillis = now + ttlMillis,
                etag = etag,
            )
        return true
    }

    override fun updateTimestamp(
        accountLogin: String,
        resourceKey: String,
        revalidatedAtMillis: Long,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        val current = entries[accountLogin to resourceKey] ?: return false
        entries[accountLogin to resourceKey] =
            current.copy(
                createdAtMillis = revalidatedAtMillis,
                expiresAtMillis = revalidatedAtMillis + ttlMillis,
                etag = etag ?: current.etag,
            )
        return true
    }

    override fun clear(accountLogin: String): Boolean {
        entries.keys.removeIf { it.first == accountLogin }
        return true
    }

    override fun clearAll(): Boolean {
        entries.clear()
        return true
    }
}

/** O app de verdade no meio da volta, com a escala de animação que a CI desliga. */
class NavigationMotionInAppTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>(FixedScale(1f))

    @Test fun backShowsTheListAndTheMenuWhileTheDetailSlidesOut() {
        NavigationFixtureApi(includeSampleRepository = true).use { api ->
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val apiClient = GitHubHttpClient(api.baseUri)
            val favoritesStore = DataStoreRepositoryFavoritesStore(context)
            val favoriteOperations = kotlinx.coroutines.sync.Mutex()
            val session =
                GitHubSession(
                    GitHubUser("fixture-user", "https://github.com/fixture-user"),
                    SessionCredentials("fixture-token"),
                )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = apiClient,
                        favoritesStore = favoritesStore,
                        favoriteOperations = favoriteOperations,
                        session = session,
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        favoriteCleanupError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                        recentRepositoriesStore = NoRecentRepositories,
                    )
                }
            }
            val repositories = hasText("Repos") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
            compose.onNode(repositories).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repo_card_101").fetchSemanticsNodes().isNotEmpty()
            }
            val before = compose.onNodeWithTag("repo_card_101").fetchSemanticsNode().positionInRoot
            compose.onNodeWithTag("repo_card_101").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Voltar aos repositórios").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            compose.mainClock.autoAdvance = false
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            repeat(3) { compose.mainClock.advanceTimeByFrame() }
            compose.onNodeWithContentDescription("Voltar aos repositórios").assertDoesNotExist()
            compose.onNode(repositories).assertIsSelected()
            val returning = compose.onNodeWithTag("repo_card_101").fetchSemanticsNode().positionInRoot
            assertTrue("$returning", returning.x < before.x)

            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            assertTrue(before == compose.onNodeWithTag("repo_card_101").fetchSemanticsNode().positionInRoot)
        }
    }
}

/** O histórico real insere uma seção acima dos cartões quando a visita é gravada, e mudaria a posição medida. */
private object NoRecentRepositories : RecentRepositoriesStore {
    override suspend fun load(accountLogin: String) = emptyList<RecentRepositoryEntry>()

    override suspend fun recordVisit(
        accountLogin: String,
        entry: RecentRepositoryEntry,
    ) = emptyList<RecentRepositoryEntry>()

    override suspend fun clear(accountLogin: String) = Unit
}

private class NavigationFixtureApi(
    private val includeSampleRepository: Boolean = false,
    private val includeRepositoryWorkIssues: Boolean = false,
    private val failPullRequestSearchWithNetworkError: Boolean = false,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI("http://127.0.0.1:${server.localPort}/")
    private val repoListRequests = AtomicInteger(0)
    private val repositoryIssues =
        CopyOnWriteArrayList<String>().apply {
            if (includeRepositoryWorkIssues) {
                add(
                    """{"number":1,"title":"Issue inicial","state":"open",""" +
                        """"html_url":"https://github.com/fixture-user/controlegithub/issues/1",""" +
                        """"user":{"login":"fixture-user"},"assignees":[],"labels":[]}""",
                )
            }
        }

    fun repoListRequestCount(): Int = repoListRequests.get()

    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val line = reader.readLine().orEmpty()
                        var authorizationHeader = ""
                        var contentLength = 0
                        while (true) {
                            val header = reader.readLine() ?: break
                            if (header.isEmpty()) break
                            if (header.startsWith("Authorization:", ignoreCase = true)) {
                                authorizationHeader = header
                            }
                            if (header.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLength > 0) {
                            val chars = CharArray(contentLength)
                            var offset = 0
                            while (offset < contentLength) {
                                val read = reader.read(chars, offset, contentLength - offset)
                                if (read <= 0) break
                                offset += read
                            }
                        }
                        if (failPullRequestSearchWithNetworkError && line.startsWith("GET /search/issues")) {
                            return@use
                        }
                        val statusLine: String
                        val body =
                            when {
                                line.startsWith("GET /user ") -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    """{"login":"fixture-user","html_url":"https://github.com/fixture-user","name":"Fixture Developer","public_repos":1,"owned_private_repos":0,"followers":0}"""
                                }

                                includeSampleRepository &&
                                    line.startsWith("GET /user/repos") &&
                                    !authorizationHeader.contains("fixture-token-2") -> {
                                    repoListRequests.incrementAndGet()
                                    statusLine = "HTTP/1.1 200 OK"
                                    """[{"id":101,"name":"controlegithub","full_name":"fixture-user/controlegithub","owner":{"login":"fixture-user"},"private":false,"description":"App Android","language":"Kotlin","stargazers_count":5,"open_issues_count":1,"archived":false,"size":128}]"""
                                }

                                includeSampleRepository && line.startsWith("GET /repos/fixture-user/controlegithub ") -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    """{"id":101,"name":"controlegithub","full_name":"fixture-user/controlegithub","owner":{"login":"fixture-user"},"private":false,"description":"App Android","language":"Kotlin","stargazers_count":5,"forks_count":1,"open_issues_count":1,"default_branch":"main","archived":false,"size":128,"html_url":"https://github.com/fixture-user/controlegithub"}"""
                                }

                                includeSampleRepository && line.startsWith("GET /repos/fixture-user/controlegithub/readme") -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    """{"content":"IyBDb250cm9sZUdpdEh1Yg==","encoding":"base64"}"""
                                }

                                includeRepositoryWorkIssues && line.startsWith("GET /repos/fixture-user/controlegithub/issues") -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    repositoryIssues.joinToString(separator = ",", prefix = "[", postfix = "]")
                                }

                                includeRepositoryWorkIssues && line.startsWith("POST /repos/fixture-user/controlegithub/issues") -> {
                                    statusLine = "HTTP/1.1 201 Created"
                                    val created =
                                        """{"number":2,"title":"Nova issue criada","state":"open",""" +
                                            """"html_url":"https://github.com/fixture-user/controlegithub/issues/2",""" +
                                            """"user":{"login":"fixture-user"},"assignees":[],"labels":[]}"""
                                    repositoryIssues.add(created)
                                    created
                                }

                                failPullRequestSearchWithNetworkError &&
                                    line.startsWith("GET /repos/fixture-user/controlegithub/pulls/42 ") -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    FIXTURE_PULL_REQUEST_DETAIL_JSON
                                }

                                failPullRequestSearchWithNetworkError && line.contains("/check-runs") -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    """{"check_runs":[]}"""
                                }

                                failPullRequestSearchWithNetworkError && line.contains("/status") -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    """{"state":"success","statuses":[]}"""
                                }

                                else -> {
                                    statusLine = "HTTP/1.1 200 OK"
                                    "[]"
                                }
                            }
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write(
                                "$statusLine\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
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

    override fun close() {
        server.close()
        worker.join(1_000)
    }
}
