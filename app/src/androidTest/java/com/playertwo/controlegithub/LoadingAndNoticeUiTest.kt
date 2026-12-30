package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val USER =
    """{"login":"conta-exemplo","html_url":"https://github.com/conta-exemplo","name":"Conta Exemplo",
    "public_repos":5,"owned_private_repos":2,"followers":10}"""

/** Início com um GitHub falso que só responde quando o teste libera. */
class HomeFirstLoadUiTest {
    @get:Rule val compose = createComposeRule()

    private val gate = CountDownLatch(1)

    private fun server() =
        DailySummaryStubServer { path ->
            gate.await(20, TimeUnit.SECONDS)
            200 to if (path == "/user") USER else "[]"
        }

    private fun show(
        server: DailySummaryStubServer,
        cacheStore: GitHubCacheStore = UiTestMemoryCacheStore(),
    ) {
        val client = GitHubHttpClient(server.baseUri)
        val session =
            GitHubSession(
                GitHubUser("conta-exemplo", "https://github.com/conta-exemplo"),
                SessionCredentials("fixture-token"),
            )
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubHomeScreen(
                    modifier = Modifier.fillMaxSize(),
                    client = client,
                    session = session,
                    sessionRestoring = false,
                    onOpenRepositories = {},
                    onSessionExpired = {},
                    onLogout = {},
                    onAppearance = {},
                    cacheStore = cacheStore,
                )
            }
        }
    }

    private fun repositoriesTop() =
        compose
            .onNodeWithText("Seus repositórios")
            .fetchSemanticsNode()
            .positionInRoot.y

    private fun exists(text: String) = compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun blocksReserveTheSpaceAndTheContentArrivesWithoutMovingThePage() {
        server().use { server ->
            show(server)
            compose.waitForIdle()
            compose
                .onNodeWithContentDescription("Carregando perfil do GitHub…")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            // Os dados neutros que medem o espaço não podem ser lidos.
            compose.onNodeWithText("Abrir perfil no GitHub").assertDoesNotExist()
            compose.onNodeWithText("Seguidores").assertDoesNotExist()
            compose.onNodeWithTag("daily_summary_card").assertDoesNotExist()
            val reserved = repositoriesTop()

            gate.countDown()
            compose.waitUntil(15_000) {
                exists("Conta Exemplo") && compose.onAllNodesWithTag("daily_summary_card").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
            assertEquals(reserved, repositoriesTop(), 1f)
            compose.onNodeWithContentDescription("Carregando perfil do GitHub…").assertDoesNotExist()
        }
    }

    @Test
    fun pageScrollsWithTheFingerOnAnEmptyBlock() {
        server().use { server ->
            show(server)
            compose.waitForIdle()
            val before = repositoriesTop()
            compose.onNodeWithContentDescription("Carregando perfil do GitHub…").performTouchInput {
                swipe(center, Offset(centerX, centerY - 300f), durationMillis = 400)
            }
            compose.waitForIdle()
            assertTrue(repositoriesTop() < before)
            gate.countDown()
        }
    }

    @Test
    fun savedSummaryAppearsBeforeTheNetworkAnswers() {
        // Mais velho que o prazo de validade: só aparece antes da rede porque o app mostra o que está guardado.
        val cache = UiTestMemoryCacheStore(ageMillis = 60 * 60 * 1000L)
        listOf(
            GitHubNotificationPager.FIRST_PAGE_PATH,
            githubIssuesPath(GitHubIssueScope.ALL, GitHubIssueState.ALL),
        ).forEach { path ->
            cache.put(accountLogin = "conta-exemplo", resourceKey = path, payload = "[]", statusCode = 200, etag = null)
        }
        server().use { server ->
            show(server, cache)
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("daily_summary_card").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Cache local").assertExists()
            assertEquals("a rede ainda não respondeu", 1L, gate.count)
            gate.countDown()
        }
    }

    @Test
    fun savedProfileAppearsBeforeTheNetworkAnswersAndWithoutBlocks() {
        val cache = UiTestMemoryCacheStore()
        cache.put(accountLogin = "conta-exemplo", resourceKey = "/user", payload = USER, statusCode = 200, etag = null)
        server().use { server ->
            show(server, cache)
            compose.waitUntil(15_000) { exists("Conta Exemplo") }
            assertEquals("a rede ainda não respondeu", 1L, gate.count)
            compose.onNodeWithContentDescription("Carregando perfil do GitHub…").assertDoesNotExist()
            gate.countDown()
        }
    }
}

private class NoticeScenario(
    private val compose: ComposeContentTestRule,
) {
    var retries = 0
    private var failure by mutableStateOf<RetryNotice?>(null)

    fun showColumn() =
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                Column(Modifier.fillMaxSize()) {
                    ExpandingNotice(failure) { Notice(it) }
                    Text("Lista", Modifier.testTag("list"))
                }
            }
        }

    fun showList() =
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                val notice = rememberNotice(failure)
                LazyColumn(Modifier.fillMaxSize()) {
                    // Como nas telas: a lista se ancora no primeiro item visível, que é sempre um cabeçalho.
                    item(key = "header") { Text("Cabeçalho") }
                    if (notice.isPresent) item(key = "notice") { NoticeSlot(notice) { Notice(it) } }
                    item(key = "list") { Text("Lista", Modifier.testTag("list")) }
                }
            }
        }

    @Composable
    private fun Notice(failure: RetryNotice) {
        TextButton(onClick = { retries++ }, Modifier.fillMaxWidth().height(100.dp).testTag("notice")) {
            Text(failure.message)
        }
    }

    val listTop
        get() =
            compose
                .onNodeWithTag("list")
                .fetchSemanticsNode()
                .positionInRoot.y

    fun set(message: String?) {
        compose.runOnIdle { failure = retryNotice(message, null) }
        compose.waitForIdle()
    }

    fun assertFollowsNewMessage() {
        compose.waitForIdle()
        set("Primeira")
        compose.onNodeWithText("Primeira").assertExists()
        set("Segunda")
        compose.onNodeWithText("Segunda").assertExists()
        compose.onNodeWithText("Primeira").assertDoesNotExist()
    }

    fun openAndCloseWithTheClockStopped() {
        compose.waitForIdle()
        val closed = listTop
        compose.mainClock.autoAdvance = false
        set("Falhou")
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        val opening = listTop
        compose.mainClock.advanceTimeBy(1_000)
        val open = listTop
        assertTrue("$opening de $open", opening > closed && opening < open)
        compose.onNodeWithTag("notice").assertExists()

        set(null)
        repeat(6) { compose.mainClock.advanceTimeByFrame() }
        val closing = listTop
        assertTrue("$closing de $open", closing > closed && closing < open)
        // O aviso que recolhe não é lido nem aceita toque.
        compose.onNodeWithTag("notice").assertDoesNotExist()
        compose.onNodeWithTag("list").performTouchInput { click(Offset(centerX, (closed - closing) / 2f)) }
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(closed, listTop, 0f)
        assertEquals(0, retries)
    }
}

class NoticeMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(1f))

    private val scenario = NoticeScenario(compose)

    @Test
    fun noticeOpensAndClosesPushingTheContent() {
        scenario.showColumn()
        scenario.openAndCloseWithTheClockStopped()
    }

    @Test
    fun noticeInsideALazyListOpensAndClosesPushingTheItems() {
        scenario.showList()
        scenario.openAndCloseWithTheClockStopped()
    }

    @Test
    fun openNoticeFollowsANewMessage() {
        scenario.showColumn()
        scenario.assertFollowsNewMessage()
    }

    @Test
    fun openNoticeInsideALazyListFollowsANewMessage() {
        scenario.showList()
        scenario.assertFollowsNewMessage()
    }

    @Test
    fun waitingBlockGivesPlaceToTheContentInTheSameSpace() {
        var loading by mutableStateOf(true)
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                Column {
                    LoadingBlock(loading, order = 2) {
                        Text("Pronto", Modifier.fillMaxWidth().height(80.dp).testTag("content"))
                    }
                    Text("Depois", Modifier.testTag("after"))
                }
            }
        }

        fun afterTop() =
            compose
                .onNodeWithTag("after")
                .fetchSemanticsNode()
                .positionInRoot.y
        val reserved = afterTop()
        compose.onNodeWithTag("content").assertDoesNotExist()
        compose.runOnIdle { loading = false }
        compose.onNodeWithTag("content").assertExists()
        assertEquals(reserved, afterTop(), 0f)
    }
}

class NoticeWithoutMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(0f))

    private val scenario = NoticeScenario(compose)

    @Test
    fun noticeGoesStraightToTheFinalState() {
        scenario.showList()
        compose.waitForIdle()
        val closed = scenario.listTop
        compose.mainClock.autoAdvance = false
        scenario.set("Falhou")
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("notice").assertExists()
        val open = scenario.listTop
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(open, scenario.listTop, 0f)

        scenario.set(null)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("notice").assertDoesNotExist()
        assertEquals(closed, scenario.listTop, 0f)
    }
}
