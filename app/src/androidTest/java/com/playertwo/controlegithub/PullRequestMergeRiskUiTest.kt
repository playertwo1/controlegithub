package com.playertwo.controlegithub

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import com.playertwo.controlegithub.PullRequestMergeAndDiffUiTest.PrActionsMockServer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.CountDownLatch

/** Aviso antes do merge arriscado, no detalhe do PR. Dados sintéticos; nada chega ao GitHub real. */
class PullRequestMergeRiskUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val risky = MergeReadinessFixture(checks = emptyMap(), behindBy = 2)

    private fun content(server: PrActionsMockServer): @Composable () -> Unit =
        {
            ControleTheme(AppThemeMode.DARK) {
                GitHubPullRequestDetailScreen(
                    modifier = Modifier,
                    client = server.client(),
                    session =
                        GitHubSession(
                            GitHubUser("maintainer", "https://github.com/maintainer"),
                            SessionCredentials("fixture-token"),
                        ),
                    pullRequest =
                        GitHubPullRequest(
                            number = 42,
                            title = "Adicionar merge e diff colorido",
                            state = GitHubPullRequestState.OPEN,
                            repository = "playertwo1/controlegithub",
                            author = "contributor",
                            labels = emptyList(),
                            updatedAt = null,
                        ),
                    onBack = {},
                    onSessionExpired = {},
                    onAppearance = {},
                )
            }
        }

    private fun awaitEnabled(tag: String) =
        compose.waitUntil(15_000) {
            compose.onAllNodes(hasTestTag(tag) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }

    private fun awaitGone(tag: String) = compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    private fun openWarning() {
        awaitEnabled("pr_merge_button")
        compose.onNodeWithTag("pr_merge_button").performClick()
        compose.onNodeWithTag("merge_risk_dialog").assertIsDisplayed()
    }

    private fun acceptRisk() {
        compose.onNodeWithTag("merge_risk_understood").performScrollTo().performClick()
        compose
            .onNodeWithTag("merge_risk_proceed")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
    }

    private fun PrActionsMockServer.merges() = requests.count { it.firstLine.startsWith("PUT ") }

    @Test
    fun warningListsEveryRiskAndMergeNeedsDeliberateConfirmation() {
        PrActionsMockServer(readiness = risky).use { server ->
            compose.setContent(content(server))
            openWarning()

            compose.onAllNodesWithTag("merge_risk_item").assertCountEquals(2)
            compose.onNodeWithText("Faltam 2 commits da branch de destino.").assertExists()
            compose.onNodeWithText("Nenhum check rodou neste commit.").assertExists()
            compose.onNodeWithTag("merge_risk_browser").assertExists()
            compose.onNodeWithTag("merge_risk_cancel").assertIsDisplayed()

            compose.onNodeWithTag("merge_risk_proceed").assertIsNotEnabled().performClick()
            compose.onNodeWithTag("merge_risk_dialog").assertIsDisplayed()
            assertEquals(0, server.merges())

            acceptRisk()
            compose.onNodeWithText("Mesclar pull request?").assertIsDisplayed()
            assertEquals(0, server.merges())

            awaitEnabled("pr_merge_confirm_button")
            compose.onNodeWithTag("pr_merge_confirm_button").performClick()
            awaitGone("pr_merge_button")
            assertEquals(1, server.merges())
        }
    }

    @Test
    fun repeatedTapsOnMergeOnlyOpenTheWarning() {
        PrActionsMockServer(readiness = risky).use { server ->
            compose.setContent(content(server))
            awaitEnabled("pr_merge_button")
            compose.onNodeWithTag("pr_merge_button").performTouchInput { doubleClick() }

            compose.onNodeWithTag("merge_risk_dialog").assertIsDisplayed()
            compose.onNodeWithTag("merge_risk_understood").assertIsOff()
            assertEquals(0, server.merges())
        }
    }

    @Test
    fun everyWayOfLeavingClearsTheConfirmation() {
        PrActionsMockServer(readiness = risky).use { server ->
            compose.setContent(content(server))
            val exits =
                listOf<() -> Unit>(
                    { compose.onNodeWithTag("merge_risk_cancel").performScrollTo().performClick() },
                    { pressBack() },
                    { tapScreenEdge() },
                )
            exits.forEach { leave ->
                openWarning()
                compose.onNodeWithTag("merge_risk_understood").assertIsOff()
                compose.onNodeWithTag("merge_risk_understood").performScrollTo().performClick()
                compose.onNodeWithTag("merge_risk_understood").assertIsOn()
                leave()
                awaitGone("merge_risk_dialog")
            }
            compose.onNodeWithText("Mesclar pull request?").assertDoesNotExist()
            assertEquals(0, server.merges())
        }
    }

    /** Toque de verdade na borda da tela, fora do diálogo. */
    private fun tapScreenEdge() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val y = instrumentation.targetContext.resources.displayMetrics.heightPixels / 2f
        val start = SystemClock.uptimeMillis()
        listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, 4f, y, 0)
            instrumentation.sendPointerSync(event)
            event.recycle()
        }
    }

    @Test
    fun recreationClosesTheWarningAndForgetsTheConfirmation() {
        PrActionsMockServer(readiness = risky).use { server ->
            val restoration = StateRestorationTester(compose)
            restoration.setContent(content(server))
            openWarning()
            compose.onNodeWithTag("merge_risk_understood").performScrollTo().performClick()

            restoration.emulateSavedInstanceStateRestore()

            awaitEnabled("pr_merge_button")
            compose.onNodeWithTag("merge_risk_dialog").assertDoesNotExist()
            openWarning()
            compose.onNodeWithTag("merge_risk_understood").assertIsOff()
            assertEquals(0, server.merges())
        }
    }

    @Test
    fun buttonWaitsForTheReadingAndFailureBecomesARisk() {
        val readingGate = CountDownLatch(1)
        PrActionsMockServer(readiness = MergeReadinessFixture(status = 500), readingGate = readingGate).use { server ->
            compose.setContent(content(server))
            compose.waitUntil(15_000) { server.requests.any { it.firstLine.startsWith("POST /graphql") } }
            compose.onNodeWithTag("pr_merge_button").assertIsNotEnabled()
            compose.onNodeWithText("Verificando as regras do merge…").assertExists()
            readingGate.countDown()

            openWarning()
            compose.onNodeWithTag("merge_risk_item").assertTextContains("Não foi possível confirmar")
            assertEquals(0, server.merges())
        }
    }

    @Test
    fun newCommitRefusesTheMergeAndAsksForAnotherReview() {
        PrActionsMockServer(readiness = risky, mergeStatus = 409).use { server ->
            compose.setContent(content(server))
            openWarning()
            acceptRisk()
            awaitEnabled("pr_merge_confirm_button")
            compose.onNodeWithTag("pr_merge_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("pr_merge_blocker_status").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Chegou um commit novo", substring = true).assertExists()
            compose.onNodeWithTag("pr_merge_button").assertIsNotEnabled()
            assertEquals(1, server.merges())

            compose.onNodeWithContentDescription("Atualizar pull request").performClick()
            openWarning()
            compose.onNodeWithTag("merge_risk_understood").assertIsOff()
            compose.onNodeWithTag("merge_risk_proceed").assertIsNotEnabled()
            assertEquals(1, server.merges())
        }
    }

    @Test
    fun detailAndSheetShowTheSameConclusion() {
        PrActionsMockServer(readiness = risky).use { server ->
            compose.setContent(content(server))
            awaitEnabled("pr_merge_button")
            compose.onNodeWithText("Parado: Faltam 2 commits da branch de destino.").assertExists()
            compose.onNodeWithTag("pr_merge_reasons_button").performScrollTo().performClick()

            val conclusion = compose.onNodeWithTag("merge_reason_conclusion")
            conclusion.assertTextContains("Parado")
            conclusion.assertTextContains("Faltam 2 commits da branch de destino.")
        }
    }

    @Test
    fun confirmationAfterTheWarningIgnoresAnImmediateTap() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                PullRequestMergeDialog(
                    detail = fixtureDetail,
                    dialogState = PullRequestMergeDialogState(PullRequestMergeMethod.MERGE, "", "", afterRiskWarning = true),
                    onStateChange = {},
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithTag("pr_merge_confirm_button").assertIsNotEnabled()
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithTag("pr_merge_confirm_button").assertIsEnabled()
    }

    private val fixtureDetail =
        GitHubPullRequestDetail(
            number = 42,
            title = "Exemplo",
            state = GitHubPullRequestState.OPEN,
            repository = "playertwo1/controlegithub",
            author = "contributor",
            body = null,
            labels = emptyList(),
            headBranch = "feature",
            headSha = "a".repeat(40),
            headRepository = "playertwo1/controlegithub",
            baseBranch = "main",
            baseRepository = "playertwo1/controlegithub",
        )

    /** O conteúdo é testado fora do diálogo: a janela do diálogo repõe a escala de fonte do aparelho. */
    @Test
    fun warningKeepsItsActionsReachableAtDoubleFontSize() {
        val risks =
            listOf(MergeRisk("Branch atrasada", "Faltam 2 commits.", isBehind = true), MergeRisk("Sem checks", "Nenhum."))
        val calls = mutableListOf<String>()
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                ControleTheme(AppThemeMode.LIGHT) {
                    Box(Modifier.size(width = 280.dp, height = 300.dp)) {
                        MergeRiskContent(risks, { calls += "browser" }, { calls += "proceed" }, { calls += "cancel" })
                    }
                }
            }
        }
        compose
            .onNodeWithTag("merge_risk_browser")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose
            .onNodeWithTag("merge_risk_understood")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose
            .onNodeWithTag("merge_risk_proceed")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose
            .onNodeWithTag("merge_risk_cancel")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf("browser", "proceed", "cancel"), calls)
    }
}
