package com.playertwo.controlegithub

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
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
}

private class NavigationFixtureApi(
    private val includeSampleRepository: Boolean = false,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri: URI = URI("http://127.0.0.1:${server.localPort}/")
    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                        val line = reader.readLine().orEmpty()
                        var authorizationHeader = ""
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                            if (header.startsWith("Authorization:", ignoreCase = true)) {
                                authorizationHeader = header
                            }
                        }
                        val body =
                            when {
                                line.startsWith("GET /user ") -> {
                                    """{"login":"fixture-user","html_url":"https://github.com/fixture-user","name":"Fixture Developer","public_repos":1,"owned_private_repos":0,"followers":0}"""
                                }

                                includeSampleRepository &&
                                    line.startsWith("GET /user/repos") &&
                                    !authorizationHeader.contains("fixture-token-2") -> {
                                    """[{"id":101,"name":"controlegithub","full_name":"fixture-user/controlegithub","owner":{"login":"fixture-user"},"private":false,"description":"App Android","language":"Kotlin","stargazers_count":5,"open_issues_count":1,"archived":false,"size":128}]"""
                                }

                                includeSampleRepository && line.startsWith("GET /repos/fixture-user/controlegithub ") -> {
                                    """{"id":101,"name":"controlegithub","full_name":"fixture-user/controlegithub","owner":{"login":"fixture-user"},"private":false,"description":"App Android","language":"Kotlin","stargazers_count":5,"forks_count":1,"open_issues_count":1,"default_branch":"main","archived":false,"size":128,"html_url":"https://github.com/fixture-user/controlegithub"}"""
                                }

                                includeSampleRepository && line.startsWith("GET /repos/fixture-user/controlegithub/readme") -> {
                                    """{"content":"IyBDb250cm9sZUdpdEh1Yg==","encoding":"base64"}"""
                                }

                                else -> {
                                    "[]"
                                }
                            }
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        socket.getOutputStream().apply {
                            write(
                                "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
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
