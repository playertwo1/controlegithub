package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

private const val BAR = "pull_dashboard_bar_conta-exemplo/exemplo-app"

private fun pull(number: Int) =
    GitHubPullRequest(
        number = number,
        title = "PR $number",
        state = GitHubPullRequestState.OPEN,
        repository = "conta-exemplo/exemplo-app",
        author = "conta-exemplo",
        labels = emptyList(),
        updatedAt = null,
    )

private fun snapshot(count: Int) =
    PullDashboardSnapshot(
        items =
            (1..count).map {
                PullDashboardItem(
                    pullRequest = pull(it),
                    isDraft = false,
                    mergeState = PullDashboardMergeState.MERGEABLE,
                    gitHubState = GitHubMergeState.CLEAN,
                    reviewDecision = null,
                    checks = PullDashboardChecks("SUCCESS", 1, 1),
                    additions = 1,
                    deletions = 1,
                    changedFiles = 1,
                )
            },
        totalCount = count,
        fetchedAt = Instant.parse("2026-12-20T15:00:00Z"),
    )

private fun ComposeContentTestRule.showDashboard(state: PullDashboardState) = setContent { WholeScreen { SmallDashboard(state) } }

@Composable
private fun SmallDashboard(state: PullDashboardState) =
    PullRequestDashboardContent(
        modifier = Modifier,
        login = "conta-exemplo",
        state = state,
        isOffline = false,
        actions = PullDashboardActions({}, {}, {}, {}, {}),
    )

/** Densidade baixa: o painel inteiro cabe na tela do emulador e nada precisa rolar com o relógio parado. */
@Composable
private fun WholeScreen(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDensity provides Density(0.5f)) {
        ControleTheme(AppThemeMode.LIGHT) { content() }
    }

private fun ComposeContentTestRule.barWidth() = onNodeWithTag(BAR, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width

private fun ComposeContentTestRule.top(tag: String) = onNodeWithTag(tag).fetchSemanticsNode().positionInRoot.y

private fun ComposeContentTestRule.frames(count: Int) = repeat(count) { mainClock.advanceTimeByFrame() }

private val file =
    GitHubPullRequestFile(
        filename = "Exemplo.kt",
        status = "modified",
        additions = 300,
        deletions = 0,
        changes = 300,
        patch = "@@ -1,1 +1,300 @@\n" + (1..300).joinToString("\n") { "+linha $it" },
    )

class PullRequestMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(1f))

    @Test
    fun barsGrowOnceAndStayWholeWhenThePanelIsReadAgain() {
        val state = PullDashboardState()
        compose.showDashboard(state)
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { state.snapshot = snapshot(1) }
        compose.frames(6)
        val growing = compose.barWidth()
        compose.mainClock.advanceTimeBy(1_000)
        val whole = compose.barWidth()
        assertTrue("$growing de $whole", growing > 0f && growing < whole)

        compose.runOnIdle { state.snapshot = snapshot(3) }
        compose.frames(2)
        assertEquals("reler não recomeça do zero", whole, compose.barWidth(), 0.5f)
    }

    @Test
    fun failureAppearsAtOnceAndGreenOnlyAfterEverythingFinished() {
        var state by mutableStateOf<PullRequestCiHeaderState>(PullRequestCiHeaderState.Loading)
        compose.setContent { ControleTheme(AppThemeMode.LIGHT) { PullRequestCiVerdictRow(state) { _, _ -> } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        fun show(
            combined: String?,
            vararg checks: Pair<String, String?>,
        ) = compose.runOnIdle {
            val read = checks.mapIndexed { index, (status, end) -> GitHubPullRequestCheck(index.toLong(), "c$index", status, end, startedAt = null, completedAt = null) }
            state = PullRequestCiHeaderState.Resolved(resolvePullRequestCiVerdict(read, combined))
        }
        val verdict = compose.onNodeWithTag("pr_ci_verdict")
        show(null, "completed" to "success", "in_progress" to null)
        compose.frames(3)
        verdict.assertTextEquals("… ${PullRequestCiVerdict.PENDING.label}")
        show(null, "completed" to "success", "completed" to "failure")
        compose.frames(2)
        verdict.assertTextEquals("✗ ${PullRequestCiVerdict.FAILING.label}")
        verdict.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))
        show(null, "completed" to "success", "completed" to "success")
        compose.frames(3)
        verdict.assertTextEquals("✓ ${PullRequestCiVerdict.GREEN.label}")
    }

    @Test
    fun largeDiffOpensAsOneBlockFromItsHeader() {
        var expanded by mutableStateOf(false)
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                LazyColumn(Modifier.fillMaxSize()) {
                    item { PullRequestFileCard(file, expanded, onToggle = { expanded = !expanded }) }
                    item { Text("Depois", Modifier.testTag("after")) }
                }
            }
        }
        compose.waitForIdle()
        val header = compose.onNodeWithText("Exemplo.kt")
        val before = header.fetchSemanticsNode().positionInRoot.y
        compose.mainClock.autoAdvance = false
        header.performClick()
        compose.frames(4)
        compose.onNodeWithText("+linha 1", substring = false).assertExists()
        // Todas as linhas já existem no primeiro quadro: o que muda é só a altura visível.
        compose.onNodeWithText("+linha 300", substring = false).assertExists()
        assertEquals("o cabeçalho não sai do lugar", before, header.fetchSemanticsNode().positionInRoot.y, 0f)
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithTag("after").assertDoesNotExist()
    }

    @Test
    fun fileOpensDownwardsPushingWhatIsBelow() {
        var expanded by mutableStateOf(false)
        val short = file.copy(patch = "@@ -1,1 +1,10 @@\n" + (1..10).joinToString("\n") { "+linha $it" })
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                Column {
                    PullRequestFileCard(short, expanded, onToggle = { expanded = !expanded })
                    Text("Depois", Modifier.testTag("after"))
                }
            }
        }
        val closed = compose.top("after")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { expanded = true }
        compose.frames(4)
        val opening = compose.top("after")
        compose.mainClock.advanceTimeBy(1_000)
        val open = compose.top("after")
        assertTrue("$closed, $opening, $open", opening > closed && opening < open)
    }

    @Test
    fun rulesArriveInOrderAndTheConclusionComesLast() {
        lateinit var cascade: Cascade
        val pace = CascadePace(items = 9, stepMillis = AppMotion.RULE_MILLIS)
        compose.mainClock.autoAdvance = false
        compose.setContent { cascade = rememberCascade("leitura", true, pace, playsWhenReady = true) }
        compose.mainClock.advanceTimeBy(300)
        assertTrue(cascade.shown(0) > cascade.shown(1))
        assertEquals("a conclusão ainda espera", 0f, cascade.shown(8), 0f)
        compose.mainClock.advanceTimeBy(2_000)
        assertEquals(1f, cascade.shown(8), 0f)
    }

    @Test
    fun chosenLineRisesAboveTheSheet() {
        compose.setContent { CommentableDiff() }
        compose.onNodeWithTag("list").performScrollToNode(hasTestTag("diff_row_addition"))
        val before = compose.top("diff_row_addition")
        compose.onNodeWithTag("diff_row_addition").performClick()
        compose.waitForIdle()
        val after = compose.top("diff_row_addition")
        val limit = with(compose.density) { 96.dp.toPx() }
        assertTrue("$before para $after, limite $limit", before > limit && after in 0f..limit)
    }
}

/** Um diff no fim de uma tela, com a folha imaginada por cima da metade de baixo. */
@Composable
private fun CommentableDiff() {
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val listTop = remember { floatArrayOf(0f) }
    var chosen by remember { mutableStateOf<DiffLineAnchor?>(null) }
    ControleTheme(AppThemeMode.LIGHT) {
        LazyColumn(
            Modifier.fillMaxSize().onPlaced { listTop[0] = it.positionInRoot().y }.testTag("list"),
            state = state,
        ) {
            item { Text("Antes", Modifier.fillMaxWidth().height(400.dp)) }
            item {
                Column {
                    UnifiedDiffBlock(
                        patch = "@@ -1,1 +1,2 @@\n contexto\n+nova",
                        inlineState =
                            UnifiedDiffInlineState(
                                selectedAnchor = chosen,
                                onLineClick = { chosen = it },
                                onSelectedLineShown = { y ->
                                    scope.launch { state.keepAboveSheet(y - listTop[0], density) }
                                },
                            ),
                    )
                }
            }
            item { Text("Depois", Modifier.fillMaxWidth().height(2_000.dp)) }
        }
    }
}

class PullRequestWithoutMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(0f))

    @Test
    fun barsRulesAndDiffGoStraightToTheFinalState() {
        val state = PullDashboardState()
        lateinit var cascade: Cascade
        var expanded by mutableStateOf(false)
        compose.setContent {
            WholeScreen {
                Column {
                    cascade = rememberCascade("leitura", true, playsWhenReady = true)
                    PullRequestFileCard(file.copy(patch = "@@ -1,1 +1,1 @@\n+nova"), expanded, onToggle = {})
                    Text("Depois", Modifier.testTag("after"))
                    SmallDashboard(state)
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            state.snapshot = snapshot(1)
            expanded = true
        }
        compose.frames(2)
        assertEquals(1f, cascade.shown(5), 0f)
        val width = compose.barWidth()
        val openTop = compose.top("after")
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(width, compose.barWidth(), 0f)
        assertEquals(openTop, compose.top("after"), 0f)
    }
}
