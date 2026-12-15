package com.playertwo.controlegithub

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

class ResponsiveLayoutUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun fixtureSession(login: String = "reviewer-user") =
        GitHubSession(
            GitHubUser(login, "https://github.com/$login"),
            SessionCredentials("fixture-token"),
        )

    @Test
    fun repositoryDetailChipsWrapAndKeyValueRowsStaySeparatedAt360dpAndLargeFontScale() {
        ResponsiveMockServer().use { server ->
            val client = server.client()
            compose.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
                ) {
                    ControleTheme(AppThemeMode.LIGHT) {
                        Box(
                            modifier =
                                Modifier
                                    .size(width = 360.dp, height = 760.dp)
                                    .testTag("responsive_viewport"),
                        ) {
                            GitHubRepositoryDetailScreen(
                                modifier = Modifier.fillMaxSize(),
                                client = client,
                                session = fixtureSession(),
                                repository =
                                    GitHubRepository(
                                        id = 42L,
                                        name = "controle-github-android",
                                        fullName = "playertwo1/controle-github-android",
                                        owner = "playertwo1",
                                        isPrivate = false,
                                        description = "Cliente Android nativo para GitHub",
                                        language = "Kotlin",
                                        stars = 128,
                                    ),
                                onBack = {},
                                onSessionExpired = {},
                                onAppearance = {},
                            )
                        }
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("repo_star_button").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Issues + PRs abertas").fetchSemanticsNodes().isNotEmpty()
            }

            val viewport = compose.onNodeWithTag("responsive_viewport").getUnclippedBoundsInRoot()
            val starChip =
                compose
                    .onNodeWithTag("repo_star_button")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            val watchChip =
                compose
                    .onNodeWithTag("repo_watch_button")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()

            assertTrue("Star chip should stay inside viewport width", starChip.left >= viewport.left && starChip.right <= viewport.right + 1.dp)
            assertTrue("Watch chip should stay inside viewport width", watchChip.left >= viewport.left && watchChip.right <= viewport.right + 1.dp)
            val chipsDoNotOverlap =
                starChip.right <= watchChip.left ||
                    watchChip.right <= starChip.left ||
                    starChip.bottom <= watchChip.top ||
                    watchChip.bottom <= starChip.top
            assertTrue("Star and Watch chips must wrap cleanly without overlap", chipsDoNotOverlap)

            val labelBounds =
                compose
                    .onNodeWithText("Issues + PRs abertas")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            val valueBounds =
                compose
                    .onNodeWithText("19")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
            assertTrue(
                "Key-value label and value must stay horizontally separated",
                labelBounds.right <= valueBounds.left,
            )
            assertTrue(
                "Key-value value must stay within viewport width",
                valueBounds.right <= viewport.right + 1.dp,
            )
        }
    }

    @Test
    fun issueDetailCloseButtonRemainsWithin360dpViewportWithLongRepositoryName() {
        val longRepo = "organization-with-very-long-name/repository-app"
        assertTrue(longRepo.length >= 40)
        ResponsiveMockServer(issueRepository = longRepo).use { server ->
            val client = server.client()
            compose.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
                ) {
                    ControleTheme(AppThemeMode.LIGHT) {
                        Box(
                            modifier =
                                Modifier
                                    .size(width = 360.dp, height = 760.dp)
                                    .testTag("issue_viewport"),
                        ) {
                            GitHubIssueDetailScreen(
                                modifier = Modifier.fillMaxSize(),
                                client = client,
                                session = fixtureSession(),
                                issue =
                                    GitHubIssue(
                                        number = 104,
                                        title = "Corrigir layout em telas estreitas",
                                        state = GitHubIssueState.OPEN,
                                        repository = longRepo,
                                        author = "playertwo1",
                                        labels = listOf("ui"),
                                        assignees = listOf("playertwo1"),
                                        updatedAt = null,
                                    ),
                                onBack = {},
                                onSessionExpired = {},
                                onAppearance = {},
                            )
                        }
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("issue_close_button").fetchSemanticsNodes().isNotEmpty()
            }

            val viewport = compose.onNodeWithTag("issue_viewport").getUnclippedBoundsInRoot()
            val closeButton =
                compose
                    .onNodeWithTag("issue_close_button")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    .getUnclippedBoundsInRoot()

            assertTrue("Close issue button left edge must be inside viewport", closeButton.left >= viewport.left)
            assertTrue("Close issue button right edge must be inside viewport", closeButton.right <= viewport.right + 1.dp)
        }
    }

    @Test
    fun welcomeScreenScrollsInLandscapeAndLargeFontScaleToExposePrimaryButton() {
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                ControleTheme(AppThemeMode.LIGHT) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 320.dp)) {
                        Welcome(
                            modifier = Modifier.fillMaxSize(),
                            sessionRestoring = false,
                            sessionRetry = false,
                            sessionStorageError = false,
                            onRetrySession = {},
                            onRetrySessionCleanup = {},
                            onConnected = { true },
                            onAppearance = {},
                            onStart = {},
                        )
                    }
                }
            }
        }

        compose
            .onNodeWithText("Explorar demonstração")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHasClickAction()
    }

    @Test
    fun notificationDetailScrollsInLandscapeAndLargeFontScaleToExposeAllActions() {
        val notification =
            GitHubNotification(
                id = "notif-1",
                unread = true,
                reason = "review_requested",
                title = "Revisar refatoração responsiva de telas compactas no Android",
                subjectType = "PullRequest",
                repositoryId = 42L,
                repositoryFullName = "playertwo1/controle-github-android",
                updatedAt = Instant.parse("2026-10-17T20:30:00Z"),
                subjectApiUrl = "https://api.github.com/repos/playertwo1/controle-github-android/pulls/42",
            )
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 1.5f),
            ) {
                ControleTheme(AppThemeMode.LIGHT) {
                    Box(modifier = Modifier.size(width = 640.dp, height = 320.dp)) {
                        NotificationDetail(
                            modifier = Modifier.fillMaxSize(),
                            notification = notification,
                            onBack = {},
                            onOpenOrigin = {},
                            onOpenRepository = {},
                            onOpenReleases = {},
                            onAppearance = {},
                            onMarkAsRead = {},
                        )
                    }
                }
            }
        }

        compose.onNodeWithTag("notification-open-origin").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("notification-open-repository").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("notification-open-releases").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("notification-mark-read").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun appearanceScreenAppliesPaddingOnceForActiveSessionMatchingSignedOutLayout() {
        val fakeFavorites =
            object : RepositoryFavoritesStore {
                override suspend fun load(accountLogin: String): Set<Long> = emptySet()

                override suspend fun setFavorite(
                    accountLogin: String,
                    repositoryId: Long,
                    favorite: Boolean,
                ): Set<Long> = emptySet()

                override suspend fun clear(accountLogin: String) = Unit
            }
        val fakeRecents =
            object : RecentRepositoriesStore {
                override suspend fun load(accountLogin: String): List<RecentRepositoryEntry> = emptyList()

                override suspend fun recordVisit(
                    accountLogin: String,
                    entry: RecentRepositoryEntry,
                ): List<RecentRepositoryEntry> = emptyList()

                override suspend fun clear(accountLogin: String) = Unit
            }

        var signedOutTitleTop = 0.dp
        var activeSessionTitleTop = 0.dp

        ResponsiveMockServer().use { server ->
            val client = server.client()
            val session = mutableStateOf<GitHubSession?>(null)
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        apiClient = client,
                        favoritesStore = fakeFavorites,
                        favoriteOperations = remember { Mutex() },
                        session = session.value,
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
                        recentRepositoriesStore = fakeRecents,
                    )
                }
            }

            compose.onNodeWithContentDescription("Configurações de aparência").performClick()
            signedOutTitleTop =
                compose
                    .onAllNodesWithText("Aparência")
                    .onLast()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                    .top

            // Entrar na conta fecha a aparência; reabrimos já com sessão.
            compose.runOnIdle { session.value = fixtureSession() }
            compose.waitForIdle()
            compose.onAllNodesWithContentDescription("Configurações de aparência").onLast().performClick()
            activeSessionTitleTop =
                compose
                    .onAllNodesWithText("Aparência")
                    .onLast()
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                    .top
        }

        assertEquals(
            "Active-session AppearanceScreen should not double-apply Scaffold padding",
            signedOutTitleTop.value,
            activeSessionTitleTop.value,
            1f,
        )
    }

    @Test
    fun pullRequestDetailUsesSingleVerticalScrollContainerAndScrollsContinuously() {
        ResponsiveMockServer().use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = client,
                        session = fixtureSession("reviewer-user"),
                        pullRequest =
                            GitHubPullRequest(
                                number = 42,
                                title = "Corrigir layout responsivo em telas compactas",
                                state = GitHubPullRequestState.OPEN,
                                repository = "playertwo1/controle-github-android",
                                author = "playertwo1",
                                labels = listOf("ui"),
                                updatedAt = null,
                            ),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText("Corrigir layout responsivo em telas compactas")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            compose.waitUntil(10_000) {
                val paths = server.requests.toList()
                paths.any { it.contains("/pulls/42/files") } &&
                    paths.any { it.contains("/check-runs") } &&
                    paths.any { it.contains("/status") } &&
                    paths.any { it.contains("/issues/42/comments") } &&
                    paths.any { it.contains("/pulls/42/reviews") } &&
                    compose.onAllNodesWithText("Arquivos alterados · 2").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            val verticalScrollContainers =
                compose
                    .onAllNodes(
                        SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
                    ).fetchSemanticsNodes()
            assertEquals(
                "GitHubPullRequestDetailScreen must have exactly one vertical scroll container",
                1,
                verticalScrollContainers.size,
            )

            val list = compose.onNodeWithTag("pr_detail_list")
            list.performScrollToNode(hasText("MainActivity.kt"))
            compose.onNodeWithText("MainActivity.kt").assertIsDisplayed()

            list.performScrollToNode(hasText("Android CI"))
            compose.onNodeWithText("Android CI").assertIsDisplayed()

            list.performScrollToNode(hasText("lint/check"))
            compose.onNodeWithText("lint/check").assertIsDisplayed()

            list.performScrollToNode(hasText("Comentário existente no PR"))
            compose.onNodeWithText("Comentário existente no PR").assertIsDisplayed()

            list.performScrollToNode(hasTestTag("pr_comment_submit_button"))
            compose.onNodeWithTag("pr_comment_submit_button").assertIsDisplayed()

            list.performScrollToNode(hasText("Aprovou · @octocat"))
            compose.onNodeWithText("Aprovou · @octocat").assertIsDisplayed()

            list.performScrollToNode(hasTestTag("pr_review_submit_button"))
            compose.onNodeWithTag("pr_review_submit_button").assertIsDisplayed()
        }
    }

    @Test
    fun keyboardInsetKeepsPullRequestDetailActionsAboveTheKeyboard() {
        ResponsiveMockServer().use { server ->
            val client = server.client()
            lateinit var view: View
            compose.setContent {
                view = LocalView.current
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubPullRequestDetailScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = client,
                        session = fixtureSession("reviewer-user"),
                        pullRequest =
                            GitHubPullRequest(
                                number = 42,
                                title = "Corrigir layout responsivo em telas compactas",
                                state = GitHubPullRequestState.OPEN,
                                repository = "playertwo1/controle-github-android",
                                author = "playertwo1",
                                labels = emptyList(),
                                updatedAt = null,
                            ),
                        onBack = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }
            compose.waitUntil(30_000) {
                compose
                    .onAllNodesWithText("Corrigir layout responsivo em telas compactas")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            val keyboardTop = showFakeKeyboard { view }

            val list = compose.onNodeWithTag("pr_detail_list")
            assertTrue(list.fetchSemanticsNode().boundsInRoot.bottom <= keyboardTop)
            listOf("pr_comment_submit_button", "pr_review_submit_button").forEach { tag ->
                list.performScrollToNode(hasTestTag(tag))
                val button = compose.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
                assertTrue("$tag coberto pelo teclado", button.boundsInRoot.bottom <= keyboardTop)
            }
        }
    }

    @Test
    fun keyboardInsetKeepsFormColumnActionAboveTheKeyboard() {
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            ControleTheme(AppThemeMode.LIGHT) {
                ResponsiveScreenColumn {
                    Spacer(Modifier.height(1200.dp))
                    Button(onClick = {}, modifier = Modifier.testTag("form_submit")) { Text("Enviar") }
                }
            }
        }

        val keyboardTop = showFakeKeyboard { view }

        val button =
            compose
                .onNodeWithTag("form_submit")
                .performScrollTo()
                .assertIsDisplayed()
                .fetchSemanticsNode()
        assertTrue(button.boundsInRoot.bottom <= keyboardTop)
    }

    @Test
    fun pullRequestFiltersAndListRemainUsableInNarrowWindow() {
        ResponsiveMockServer().use { server ->
            val client = server.client()
            compose.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                    ControleTheme(AppThemeMode.LIGHT) {
                        Box(Modifier.size(width = 320.dp, height = 640.dp).testTag("narrow_viewport")) {
                            GitHubPullRequestsScreen(
                                modifier = Modifier.fillMaxSize(),
                                client = client,
                                session = fixtureSession(),
                                sessionRestoring = false,
                                sessionStorageError = false,
                                onConnected = { true },
                                onSessionExpired = {},
                                onAppearance = {},
                                onShowIssues = {},
                                onShowKanban = {},
                            )
                        }
                    }
                }
            }
            compose.waitUntil(30_000) {
                compose.onAllNodesWithText("Fixture PR 1").fetchSemanticsNodes().isNotEmpty()
            }

            val viewport = compose.onNodeWithTag("narrow_viewport").getUnclippedBoundsInRoot()
            listOf("Issues", "Pull requests", "Quadro", "Abertas", "Fechadas", "Mescladas").forEach { label ->
                val bounds = compose.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("$label fora da janela", bounds.left >= viewport.left && bounds.right <= viewport.right)
            }

            compose.onNodeWithText("Fechadas").performClick().assertIsSelected()
            compose.waitUntil(30_000) { server.requests.any { it.contains("state%3Aclosed") } }
            compose.waitUntil(30_000) {
                compose.onAllNodesWithText("Fixture PR 1").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Fixture PR 12"))
            compose.onNodeWithText("Fixture PR 12").assertIsDisplayed()
        }
    }

    @Test
    fun kanbanBoardScrollsInLandscapeAndLargeFontScaleToExposeCardsAndMoveButton() {
        val fakeKanbanStore = object : KanbanStore {
            override suspend fun load(accountLogin: String): Map<String, KanbanColumn> = emptyMap()
            override suspend fun setColumn(
                accountLogin: String,
                issueIdentity: String,
                column: KanbanColumn
            ): Map<String, KanbanColumn> = mapOf(issueIdentity.lowercase() to column)
            override suspend fun clear(accountLogin: String) = Unit
        }
        ResponsiveMockServer().use { server ->
            val client = server.client()
            compose.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)
                ) {
                    ControleTheme(AppThemeMode.LIGHT) {
                        Box(
                            modifier = Modifier
                                .size(width = 640.dp, height = 320.dp)
                                .testTag("kanban_landscape_viewport")
                        ) {
                            GitHubIssuesScreen(
                                modifier = Modifier.fillMaxSize(),
                                client = client,
                                session = fixtureSession(),
                                sessionRestoring = false,
                                sessionStorageError = false,
                                onConnected = { true },
                                onSessionExpired = {},
                                onAppearance = {},
                                kanbanStore = fakeKanbanStore,
                                initialKanban = true
                            )
                        }
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Corrigir layout do quadro em paisagem")
                    .fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("kanban_filter_summary").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("kanban_filters_button").assertIsDisplayed().assertHasClickAction()
            compose.onNodeWithTag("kanban_local_banner").performScrollTo().assertIsDisplayed()

            val boardBounds = compose.onNodeWithTag("kanban_board_row")
                .performScrollTo()
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Kanban board must keep at least 320.dp height on short landscape viewports",
                (boardBounds.bottom - boardBounds.top) >= 319.dp
            )

            compose.onNodeWithText("Corrigir layout do quadro em paisagem").assertIsDisplayed()
            compose.onNodeWithTag("kanban_move_card_42")
                .assertIsDisplayed()
                .assertHasClickAction()
                .performClick()
            compose.onNodeWithText("Mover cartão").assertIsDisplayed()
        }
    }

    // Entrega à view do Compose um teclado de 40% da altura e devolve onde ele começa, em px da raiz.
    private fun showFakeKeyboard(view: () -> View): Float {
        var keyboardTop = 0f
        compose.runOnIdle {
            val host = view()
            val height = (host.height * 0.4f).toInt()
            ViewCompat.dispatchApplyWindowInsets(
                host,
                WindowInsetsCompat
                    .Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, height))
                    .setVisible(WindowInsetsCompat.Type.ime(), true)
                    .build(),
            )
            keyboardTop = (host.height - height).toFloat()
        }
        compose.waitForIdle()
        return keyboardTop
    }

    private class ResponsiveMockServer(
        private val issueRepository: String = "playertwo1/controle-github-android",
    ) : AutoCloseable {
        private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<String>()
        private val worker =
            Thread {
                while (!server.isClosed) {
                    runCatching {
                        server.accept().use { socket ->
                            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                            val requestLine = reader.readLine().orEmpty()
                            while (true) {
                                val header = reader.readLine()
                                if (header.isNullOrEmpty()) break
                            }

                    requests += requestLine
                    val (status, body) = when {
                        requestLine.startsWith("GET /issues") ->
                            200 to """[{
                                "number": 42,
                                "title": "Corrigir layout do quadro em paisagem",
                                "state": "open",
                                "html_url": "https://github.com/playertwo1/controle-github-android/issues/42",
                                "repository": {"full_name": "playertwo1/controle-github-android"},
                                "user": {"login": "reviewer-user"},
                                "labels": [{"name": "ui"}]
                            }]""".trimIndent()
                        requestLine.startsWith("GET /search/issues") -> 200 to searchBody
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/readme") ->
                            200 to """{"content":"IyBSRUFETUUK","encoding":"base64"}"""
                        requestLine.startsWith("GET /user/starred/playertwo1/controle-github-android") ->
                            204 to ""
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/subscription") ->
                            200 to """{"subscribed":true}"""
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android ") ->
                            200 to """{
                                "id": 42,
                                "name": "controle-github-android",
                                "full_name": "playertwo1/controle-github-android",
                                "owner": {"login": "playertwo1"},
                                "private": false,
                                "visibility": "public",
                                "description": "Cliente Android nativo para GitHub",
                                "default_branch": "main",
                                "stargazers_count": 128,
                                "forks_count": 14,
                                "open_issues_count": 19,
                                "pushed_at": "2026-10-17T20:30:00Z",
                                "archived": false
                            }""".trimIndent()
                        requestLine.startsWith("GET /repos/$issueRepository/issues/104/comments") ->
                            200 to "[]"
                        requestLine.startsWith("GET /repos/$issueRepository/issues/104") ->
                            200 to """{
                                "number": 104,
                                "title": "Corrigir layout em telas estreitas",
                                "state": "open",
                                "html_url": "https://github.com/$issueRepository/issues/104",
                                "body": "Descrição da issue",
                                "user": {"login": "playertwo1"},
                                "labels": [{"name": "ui"}],
                                "assignees": [{"login": "playertwo1"}]
                            }""".trimIndent()
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/pulls/42/files") ->
                            200 to """[
                                {"filename":"MainActivity.kt","status":"modified","additions":24,"deletions":12,"changes":36,"patch":"@@ -1 +1 @@\n+line"},
                                {"filename":"ResponsiveLayout.kt","status":"added","additions":86,"deletions":0,"changes":86,"patch":"@@ -0,0 +1 @@\n+new"}
                            ]""".trimIndent()
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/commits/${"b".repeat(40)}/check-runs") ->
                            200 to """{"total_count":1,"check_runs":[{"id":1,"name":"Android CI","status":"completed","conclusion":"success"}]}"""
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/commits/${"b".repeat(40)}/status") ->
                            200 to """{"state":"success","sha":"${"b".repeat(40)}","statuses":[{"id":2,"context":"lint/check","state":"success","description":"OK"}]}"""
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/issues/42/comments") ->
                            200 to """[{"id":10,"user":{"login":"octocat"},"body":"Comentário existente no PR","created_at":"2026-10-17T20:30:00Z"}]"""
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/pulls/42/reviews") ->
                            200 to """[{"id":20,"user":{"login":"octocat"},"state":"APPROVED","body":"Ótimo trabalho","submitted_at":"2026-10-17T20:35:00Z"}]"""
                        requestLine.startsWith("GET /repos/playertwo1/controle-github-android/pulls/42") ->
                            200 to """{
                                "number": 42,
                                "title": "Corrigir layout responsivo em telas compactas",
                                "state": "open",
                                "merged_at": null,
                                "body": "Refatoração para lista única e suporte a teclado.",
                                "user": {"login": "playertwo1"},
                                "labels": [{"name": "ui"}],
                                "head": {"ref": "responsive", "sha": "${"b".repeat(40)}", "repo": {"full_name": "playertwo1/controle-github-android"}},
                                "base": {"ref": "main", "repo": {"full_name": "playertwo1/controle-github-android"}}
                            }""".trimIndent()
                        else -> 200 to "[]"
                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/readme") -> {
                                        200 to """{"content":"IyBSRUFETUUK","encoding":"base64"}"""
                                    }

                                    requestLine.startsWith("GET /user/starred/playertwo1/controle-github-android") -> {
                                        204 to ""
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/subscription") -> {
                                        200 to """{"subscribed":true}"""
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android ") -> {
                                        200 to
                                            """
                                            {
                                                "id": 42,
                                                "name": "controle-github-android",
                                                "full_name": "playertwo1/controle-github-android",
                                                "owner": {"login": "playertwo1"},
                                                "private": false,
                                                "visibility": "public",
                                                "description": "Cliente Android nativo para GitHub",
                                                "default_branch": "main",
                                                "stargazers_count": 128,
                                                "forks_count": 14,
                                                "open_issues_count": 19,
                                                "pushed_at": "2026-10-17T20:30:00Z",
                                                "archived": false
                                            }
                                            """.trimIndent()
                                    }

                                    requestLine.startsWith("GET /repos/$issueRepository/issues/104/comments") -> {
                                        200 to "[]"
                                    }

                                    requestLine.startsWith("GET /repos/$issueRepository/issues/104") -> {
                                        200 to
                                            """
                                            {
                                                "number": 104,
                                                "title": "Corrigir layout em telas estreitas",
                                                "state": "open",
                                                "html_url": "https://github.com/$issueRepository/issues/104",
                                                "body": "Descrição da issue",
                                                "user": {"login": "playertwo1"},
                                                "labels": [{"name": "ui"}],
                                                "assignees": [{"login": "playertwo1"}]
                                            }
                                            """.trimIndent()
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/pulls/42/files") -> {
                                        200 to
                                            """
                                            [
                                                {"filename":"MainActivity.kt","status":"modified","additions":24,"deletions":12,"changes":36,"patch":"@@ -1 +1 @@\n+line"},
                                                {"filename":"ResponsiveLayout.kt","status":"added","additions":86,"deletions":0,"changes":86,"patch":"@@ -0,0 +1 @@\n+new"}
                                            ]
                                            """.trimIndent()
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/commits/${"b".repeat(40)}/check-runs") -> {
                                        200 to """{"total_count":1,"check_runs":[{"id":1,"name":"Android CI","status":"completed","conclusion":"success"}]}"""
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/commits/${"b".repeat(40)}/status") -> {
                                        200 to """{"state":"success","sha":"${"b".repeat(40)}","statuses":[{"id":2,"context":"lint/check","state":"success","description":"OK"}]}"""
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/issues/42/comments") -> {
                                        200 to """[{"id":10,"user":{"login":"octocat"},"body":"Comentário existente no PR","created_at":"2026-10-17T20:30:00Z"}]"""
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/pulls/42/reviews") -> {
                                        200 to """[{"id":20,"user":{"login":"octocat"},"state":"APPROVED","body":"Ótimo trabalho","submitted_at":"2026-10-17T20:35:00Z"}]"""
                                    }

                                    requestLine.startsWith("GET /repos/playertwo1/controle-github-android/pulls/42") -> {
                                        200 to
                                            """
                                            {
                                                "number": 42,
                                                "title": "Corrigir layout responsivo em telas compactas",
                                                "state": "open",
                                                "merged_at": null,
                                                "body": "Refatoração para lista única e suporte a teclado.",
                                                "user": {"login": "playertwo1"},
                                                "labels": [{"name": "ui"}],
                                                "head": {"ref": "responsive", "sha": "${"b".repeat(40)}", "repo": {"full_name": "playertwo1/controle-github-android"}},
                                                "base": {"ref": "main", "repo": {"full_name": "playertwo1/controle-github-android"}}
                                            }
                                            """.trimIndent()
                                    }

                                    else -> {
                                        200 to "[]"
                                    }
                                }

                            val bytes = body.toByteArray(StandardCharsets.UTF_8)
                            val reason = if (status == 204) "No Content" else "OK"
                            socket.getOutputStream().apply {
                                write("HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                                if (bytes.isNotEmpty()) write(bytes)
                                flush()
                            }
                        }
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }

        private val searchBody: String
            get() =
                (1..12).joinToString(
                    prefix = """{"total_count":12,"incomplete_results":false,"items":[""",
                    postfix = "]}",
                ) { """{"number":$it,"title":"Fixture PR $it","state":"${if (requests.last().contains("state%3Aclosed")) "closed" else "open"}","repository_url":"https://api.github.com/repos/owner/project","user":{"login":"autor"},"pull_request":{},"labels":[]}""" }

        fun client() =
            GitHubHttpClient(
                baseUrl = URI.create("http://127.0.0.1:${server.localPort}/"),
                connectTimeoutMillis = 5_000,
                readTimeoutMillis = 5_000,
            )

        override fun close() {
            server.close()
            worker.join(1_000)
        }
    }
}
