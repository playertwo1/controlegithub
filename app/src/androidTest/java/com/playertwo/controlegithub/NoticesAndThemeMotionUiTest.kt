package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch

private const val NOTICES = """
    [{"id":"t-1","unread":true,"reason":"comment","updated_at":"2026-10-01T12:00:00Z",
      "subject":{"title":"Aviso exemplo 1","type":"Release","url":null},
      "repository":{"id":1,"full_name":"conta-exemplo/exemplo-app"}},
     {"id":"t-2","unread":true,"reason":"comment","updated_at":"2026-10-01T11:00:00Z",
      "subject":{"title":"Aviso exemplo 2","type":"Release","url":null},
      "repository":{"id":1,"full_name":"conta-exemplo/exemplo-app"}}]
"""

private fun ComposeContentTestRule.frames(count: Int) = repeat(count) { mainClock.advanceTimeByFrame() }

private fun ComposeContentTestRule.count(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().size

private fun ComposeContentTestRule.awaitText(text: String) = waitUntil(10_000) { count(text) > 0 }

private fun ComposeContentTestRule.showUnread(api: NotificationsScreenApi) {
    setContent {
        ControleTheme(AppThemeMode.LIGHT) {
            GitHubNotificationsScreen(
                modifier = Modifier,
                client = GitHubHttpClient(api.baseUri),
                session =
                    GitHubSession(
                        GitHubUser("conta-exemplo", "https://github.com/conta-exemplo"),
                        SessionCredentials("fixture-token"),
                    ),
                sessionRestoring = false,
                onSessionExpired = {},
                onAppearance = {},
            )
        }
    }
    awaitText("Aviso exemplo 1")
    onNode(hasText("Não lidas") and isSelectable()).performScrollTo().performClick()
    waitForIdle()
}

private fun ComposeContentTestRule.showRun(server: GitHubActionsScreenTest.ActionsScreenMockServer) {
    setContent {
        ControleTheme(AppThemeMode.LIGHT) {
            GitHubActionsScreen(
                modifier = Modifier,
                client = server.client(),
                accessToken = "fixture-token",
                repository =
                    GitHubRepository(
                        id = 1L,
                        name = "exemplo-app",
                        fullName = "conta-exemplo/exemplo-app",
                        owner = "conta-exemplo",
                        isPrivate = false,
                        description = null,
                        language = null,
                        stars = 0,
                    ),
                onBack = {},
                onSessionExpired = {},
                initialSelectedRun =
                    GitHubWorkflowRun(
                        id = 9001L,
                        workflowId = 42L,
                        workflowName = "CI",
                        runNumber = 17L,
                        event = "push",
                        status = "in_progress",
                        conclusion = null,
                        branch = "main",
                        createdAt = null,
                    ),
            )
        }
    }
    awaitText("lint")
}

class NoticesAndThemeMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(1f))

    @Test
    fun readNoticeChangesAtOnceAndLeavesTheUnreadListAfterwards() {
        NotificationsScreenApi(notificationsJson = NOTICES).use { api ->
            compose.showUnread(api)
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("notification-card-mark-read-t-1").performClick()
            compose.frames(3)
            assertEquals("o texto muda na hora", 1, compose.count("Lida · Novo comentário"))
            compose.onNodeWithText("Aviso exemplo 1").assertExists()
            compose.mainClock.advanceTimeBy(1_500)
            compose.onNodeWithText("Aviso exemplo 1").assertDoesNotExist()
            compose.onNodeWithText("Aviso exemplo 2").assertExists()
        }
    }

    @Test
    fun refusedReadComesBackWithTheReason() {
        val gate = CountDownLatch(1)
        NotificationsScreenApi(notificationsJson = NOTICES, patchStatus = 500, patchGate = gate).use { api ->
            compose.showUnread(api)
            compose.onNodeWithTag("notification-card-mark-read-t-1").performClick()
            compose.waitUntil(10_000) { compose.count("Aviso exemplo 1") == 0 }
            gate.countDown()
            compose.awaitText("Aviso exemplo 1")
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notifications-triage-error").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(2, compose.count("Não lida · Novo comentário"))
            val first =
                compose
                    .onNodeWithText("Aviso exemplo 1")
                    .fetchSemanticsNode()
                    .positionInRoot.y
            val second =
                compose
                    .onNodeWithText("Aviso exemplo 2")
                    .fetchSemanticsNode()
                    .positionInRoot.y
            assertTrue("volta ao próprio lugar: $first, $second", first < second)
        }
    }

    @Test
    fun unreadDotShrinksInPlace() {
        var isUnread by mutableStateOf(true)
        compose.setContent { ControleTheme(AppThemeMode.LIGHT) { UnreadDot(isUnread) } }
        val full = paintedDots()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { isUnread = false }
        compose.frames(4)
        val shrinking = paintedDots()
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue("$full, $shrinking, ${paintedDots()}", shrinking in 1 until full && paintedDots() == 0)
    }

    private fun paintedDots(): Int {
        val image = compose.onNodeWithTag("notification-unread-dot").captureToImage().asAndroidBitmap()
        val blue = LightColors.primary
        val wanted = android.graphics.Color.rgb(blue.red, blue.green, blue.blue)
        return (0 until image.width).sumOf { x -> (0 until image.height).count { y -> image.getPixel(x, y) == wanted } }
    }

    @Test
    fun jobsStayWhileRefreshingAndSwapTheWaitForTheResultInPlace() {
        GitHubActionsScreenTest.ActionsScreenMockServer("in_progress", null).use { server ->
            compose.showRun(server)
            assertEquals(2, compose.onAllNodesWithTag("actions_job_running", useUnmergedTree = true).fetchSemanticsNodes().size)
            val before =
                compose
                    .onNodeWithText("lint")
                    .fetchSemanticsNode()
                    .positionInRoot.y

            val gate = CountDownLatch(1)
            server.jobsGate = gate
            compose.onNodeWithContentDescription("Atualizar Actions").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_jobs_refreshing").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(
                before,
                compose
                    .onNodeWithText("lint")
                    .fetchSemanticsNode()
                    .positionInRoot.y,
                1f,
            )
            server.finish("success")
            gate.countDown()

            compose.waitUntil(10_000) { compose.count("Conclusão: Sucesso") >= 2 }
            compose.waitForIdle()
            assertEquals(
                before,
                compose
                    .onNodeWithText("lint")
                    .fetchSemanticsNode()
                    .positionInRoot.y,
                1f,
            )
            compose.onAllNodesWithTag("actions_job_running", useUnmergedTree = true).fetchSemanticsNodes().let {
                assertTrue("nada mais gira", it.isEmpty())
            }
        }
    }

    @Test
    fun jobChangeIsSpokenByTheSameNodeWithTheJobName() {
        val queued = GitHubActionJob(id = 1L, runId = 2L, name = "lint", status = "queued", conclusion = null)
        var job by mutableStateOf(queued)
        compose.setContent { ControleTheme(AppThemeMode.LIGHT) { ActionJobOutcome(job) } }
        val block = compose.onNodeWithTag("actions_job_1")
        val node = block.fetchSemanticsNode().id
        block.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        block.assertContentDescriptionEquals("lint. Status: Na fila. Conclusão: Aguardando conclusão")

        compose.runOnIdle { job = queued.copy(status = "in_progress") }
        block.assertContentDescriptionEquals("lint. Status: Em andamento. Conclusão: Aguardando conclusão")
        compose.runOnIdle { job = queued.copy(status = "completed", conclusion = "failure") }
        block.assertContentDescriptionEquals("lint. Status: Concluído. Conclusão: Falhou")
        assertEquals("o bloco que fala não é trocado", node, block.fetchSemanticsNode().id)
        compose.onNodeWithText("Conclusão: Aguardando conclusão").assertDoesNotExist()
    }

    @Test
    fun logAppearsWholeAtOnce() {
        val log = (1..2_000).joinToString("\n") { "linha $it do log" }
        assertTrue("o log precisa de mais de um bloco", splitJobLogPreview(log).size > 1)
        var text by mutableStateOf<String?>(null)
        compose.setContent { ControleTheme(AppThemeMode.LIGHT) { text?.let { JobLogText(it) } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { text = log }
        compose.frames(2)
        compose.onNodeWithText("linha 1 do log", substring = true).assertExists()
        compose.onNodeWithText("linha 2000 do log", substring = true).assertExists()
    }

    @Test
    fun themeChangesInOneTransitionWithoutMovingAnything() {
        var mode by mutableStateOf(AppThemeMode.LIGHT)
        lateinit var colors: ColorScheme
        lateinit var diff: DiffColors
        compose.setContent {
            ControleTheme(mode) {
                colors = MaterialTheme.colorScheme
                diff = LocalDiffColors.current
                Column {
                    Text("Acima")
                    Text("Texto", Modifier.testTag("text"))
                }
            }
        }
        compose.onNodeWithTag("text").assertIsDisplayed()
        val place = compose.onNodeWithTag("text").fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { mode = AppThemeMode.DARK }
        compose.frames(8)
        assertNotEquals(LightColors.background, colors.background)
        assertNotEquals(DarkColors.background, colors.background)
        assertNotEquals(DarkDiffColors.contextBackground, diff.contextBackground)
        assertEquals(place, compose.onNodeWithTag("text").fetchSemanticsNode().boundsInRoot)
        compose.mainClock.advanceTimeBy(500)
        assertSame(DarkColors, colors)
        assertEquals(DarkDiffColors, diff)
    }

    @Test
    fun savedThemeAppearsAtOnceWhenTheAppOpens() {
        var saved by mutableStateOf<AppThemeMode?>(null)
        lateinit var colors: ColorScheme
        compose.setContent {
            ControleTheme(saved ?: AppThemeMode.LIGHT, isModeKnown = saved != null) { colors = MaterialTheme.colorScheme }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { saved = AppThemeMode.DARK }
        compose.frames(2)
        assertSame(DarkColors, colors)
    }
}

class NoticesAndThemeWithoutMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(0f))

    @Test
    fun readNoticeLeavesTheUnreadListDirectly() {
        NotificationsScreenApi(notificationsJson = NOTICES).use { api ->
            compose.showUnread(api)
            compose.mainClock.autoAdvance = false
            compose.onNodeWithTag("notification-card-mark-read-t-1").performClick()
            compose.frames(2)
            compose.onNodeWithText("Aviso exemplo 1").assertDoesNotExist()
            compose.onNodeWithText("Aviso exemplo 2").assertExists()
        }
    }

    @Test
    fun themeAndJobGoStraightToTheFinalState() {
        val running = GitHubActionJob(id = 1L, runId = 2L, name = "lint", status = "in_progress", conclusion = null)
        var job by mutableStateOf(running)
        var mode by mutableStateOf(AppThemeMode.LIGHT)
        lateinit var colors: ColorScheme
        compose.setContent {
            ControleTheme(mode) {
                colors = MaterialTheme.colorScheme
                ActionJobOutcome(job)
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            mode = AppThemeMode.DARK
            job = running.copy(status = "completed", conclusion = "success")
        }
        compose.frames(2)
        assertSame(DarkColors, colors)
        compose.onNodeWithText("Conclusão: Sucesso").assertExists()
        compose.onNodeWithText("Conclusão: Aguardando conclusão").assertDoesNotExist()
    }
}
