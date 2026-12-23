package com.playertwo.controlegithub

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import java.net.URI
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class OfflineCacheUiTest {
    @get:Rule val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbName = "ui_test_cache.db"
    private lateinit var cacheStore: SQLiteGitHubCacheStore

    @Before
    fun setUp() {
        context.deleteDatabase(dbName)
        cacheStore = SQLiteGitHubCacheStore(context, dbName = dbName)
    }

    @After
    fun tearDown() {
        cacheStore.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun offlineCachedRepositories_showsOfflineBadgeAndCachedItems() {
        val testUser = "alice"
        val cachedPayload =
            """
            [
              {
                "id": 999,
                "name": "cached-offline-project",
                "full_name": "alice/cached-offline-project",
                "owner": {
                  "login": "alice"
                },
                "private": false,
                "stargazers_count": 88,
                "language": "Kotlin",
                "description": "Repositorio recuperado do cache SQLite"
              }
            ]
            """.trimIndent()

        // Pre-populate cache for alice with current timestamp
        cacheStore.put(testUser, GitHubRepositoryPager.FIRST_PAGE_PATH, cachedPayload, statusCode = 200)

        // Find an unused closed port to ensure immediate network failure
        val closedPortServer = ServerSocket(0)
        val closedPort = closedPortServer.localPort
        closedPortServer.close()

        val offlineClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:$closedPort/"))
        val session =
            GitHubSession(
                GitHubUser(testUser, "https://github.com/$testUser"),
                SessionCredentials("valid-token"),
            )

        compose.setContent {
            MaterialTheme {
                GitHubRepositoriesScreen(
                    modifier = Modifier,
                    client = offlineClient,
                    session = session,
                    sessionRestoring = false,
                    sessionStorageError = false,
                    sessionExpired = false,
                    onConnected = { true },
                    onSessionExpired = {},
                    onLogout = {},
                    onAppearance = {},
                    cacheStore = cacheStore,
                )
            }
        }

        // Wait until cached repo is loaded and rendered
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("alice/cached-offline-project").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("alice/cached-offline-project").assertIsDisplayed()
        compose.onNodeWithText("Repositorio recuperado do cache SQLite").assertIsDisplayed()

        // Verify OfflineCacheBadge is displayed
        compose.onNodeWithTag("cache-offline-indicator").assertIsDisplayed()
    }

    @Test
    fun offlineEmptyCache_showsNoSavedDataMessage() {
        val testUser = "bob"
        // Bob has no cache

        val closedPortServer = ServerSocket(0)
        val closedPort = closedPortServer.localPort
        closedPortServer.close()

        val offlineClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:$closedPort/"))
        val session =
            GitHubSession(
                GitHubUser(testUser, "https://github.com/$testUser"),
                SessionCredentials("valid-token"),
            )

        compose.setContent {
            MaterialTheme {
                GitHubRepositoriesScreen(
                    modifier = Modifier,
                    client = offlineClient,
                    session = session,
                    sessionRestoring = false,
                    sessionStorageError = false,
                    sessionExpired = false,
                    onConnected = { true },
                    onSessionExpired = {},
                    onLogout = {},
                    onAppearance = {},
                    cacheStore = cacheStore,
                )
            }
        }

        // Wait until network failure message appears
        compose.waitUntil(10_000) {
            compose
                .onAllNodesWithText("Sem conexão com a rede e nenhum dado salvo para esta consulta.")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        compose
            .onNodeWithText("Sem conexão com a rede e nenhum dado salvo para esta consulta.")
            .assertIsDisplayed()

        // No offline badge should be visible because there's no cache
        assertEquals(0, compose.onAllNodesWithTag("cache-offline-indicator").fetchSemanticsNodes().size)
    }

    @Test
    fun accountIsolationInUi_userBCannotSeeUserACache() {
        // Alice has cached items
        cacheStore.put(
            "alice",
            GitHubRepositoryPager.FIRST_PAGE_PATH,
            """[{"id": 1, "name": "secret-alice", "full_name": "alice/secret-alice", "owner": {"login": "alice"}, "private": true, "stargazers_count": 0, "language": "Kotlin"}]""",
        )

        val closedPortServer = ServerSocket(0)
        val closedPort = closedPortServer.localPort
        closedPortServer.close()

        val offlineClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:$closedPort/"))
        // Bob logs in
        val session =
            GitHubSession(
                GitHubUser("bob", "https://github.com/bob"),
                SessionCredentials("bob-token"),
            )

        compose.setContent {
            MaterialTheme {
                GitHubRepositoriesScreen(
                    modifier = Modifier,
                    client = offlineClient,
                    session = session,
                    sessionRestoring = false,
                    sessionStorageError = false,
                    sessionExpired = false,
                    onConnected = { true },
                    onSessionExpired = {},
                    onLogout = {},
                    onAppearance = {},
                    cacheStore = cacheStore,
                )
            }
        }

        compose.waitUntil(10_000) {
            compose
                .onAllNodesWithText("Sem conexão com a rede e nenhum dado salvo para esta consulta.")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Bob must not see Alice's repo
        assertEquals(0, compose.onAllNodesWithText("alice/secret-alice").fetchSemanticsNodes().size)
    }

    @Test
    fun offlineRepositoryDetailFallback_showsSummaryActionsAndReconnect() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val offlineClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:$closedPort/"))
        val session =
            GitHubSession(
                GitHubUser("alice", "https://github.com/alice"),
                SessionCredentials("valid-token"),
                isOffline = true,
            )
        val repository =
            GitHubRepository(
                id = 77L,
                name = "mobile-app",
                fullName = "alice/mobile-app",
                owner = "alice",
                isPrivate = false,
                description = "Resumo local do repositório",
                language = "Kotlin",
                stars = 42,
                pushedAt = Instant.parse("2026-01-01T00:00:00Z"),
            )
        var reconnectClicks = 0

        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalOfflineReconnect provides { reconnectClicks++ }) {
                    GitHubRepositoryDetailScreen(
                        modifier = Modifier,
                        client = offlineClient,
                        session = session,
                        repository = repository,
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                        isOffline = true,
                        cacheStore = cacheStore,
                    )
                }
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Resumo local do repositório").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithTag("cache-offline-indicator").assertIsDisplayed()
        compose.onNodeWithText("Resumo local do repositório").assertIsDisplayed()
        compose.onNodeWithText("Issues e PRs").assertIsDisplayed()
        compose.onNodeWithText("Releases e APKs").assertIsDisplayed()
        compose.onNodeWithTag("offline_reconnect_button").assertIsDisplayed().performClick()
        assertEquals(1, reconnectClicks)
    }

    @Test
    fun offlineActionsScreen_showsOfflineBannerWithoutFiringRequests() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val offlineClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:$closedPort/"))
        val repository =
            GitHubRepository(
                id = 78L,
                name = "mobile-app",
                fullName = "alice/mobile-app",
                owner = "alice",
                isPrivate = false,
                description = null,
                language = "Kotlin",
                stars = 10,
                pushedAt = null,
            )

        compose.setContent {
            MaterialTheme {
                GitHubActionsScreen(
                    modifier = Modifier,
                    client = offlineClient,
                    accessToken = "valid-token",
                    repository = repository,
                    onBack = {},
                    onSessionExpired = {},
                    isOffline = true,
                )
            }
        }

        compose.onNodeWithTag("actions_offline_banner").assertIsDisplayed()
    }

    @Test
    fun offlineIssueDetailFallback_showsMetadataAndOfflineBanner() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val offlineClient = GitHubHttpClient(baseUrl = URI.create("http://127.0.0.1:$closedPort/"))
        val session =
            GitHubSession(
                GitHubUser("alice", "https://github.com/alice"),
                SessionCredentials("valid-token"),
                isOffline = true,
            )
        val issue =
            GitHubIssue(
                number = 15,
                title = "Issue offline em memória",
                state = GitHubIssueState.OPEN,
                repository = "alice/mobile-app",
                author = "alice",
                assignees = emptyList(),
                labels = listOf("bug"),
                updatedAt = Instant.parse("2026-01-01T00:00:00Z"),
            )

        compose.setContent {
            MaterialTheme {
                GitHubIssueDetailScreen(
                    modifier = Modifier,
                    client = offlineClient,
                    session = session,
                    issue = issue,
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                    isOffline = true,
                    cacheStore = cacheStore,
                )
            }
        }

        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Issue offline em memória").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithTag("cache-offline-indicator").assertIsDisplayed()
        compose.onNodeWithText("Issue offline em memória").assertIsDisplayed()
        compose.onNodeWithTag("issue_comment_offline_banner").performScrollTo().assertIsDisplayed()
    }
}
