package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.playertwo.controlegithub.PullRequestMergeAndDiffUiTest.PrActionsMockServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant
import java.util.concurrent.CountDownLatch

private const val REPOSITORY = "conta-exemplo/exemplo-app"

private fun pullRequest(number: Int = 31) =
    GitHubPullRequest(
        number = number,
        title = "Filtro de avisos",
        state = GitHubPullRequestState.OPEN,
        repository = REPOSITORY,
        author = "conta-exemplo",
        labels = emptyList(),
        updatedAt = null,
    )

private val approval =
    QueueApproval(
        pullRequest = pullRequest(),
        snapshot =
            MergeReadinessSnapshot(
                headSha = "a".repeat(40),
                baseBranch = "main",
                reading =
                    MergeReading(
                        isOpen = true,
                        isDraft = false,
                        conflict = MergeConflictState.NONE,
                        gitHubState = GitHubMergeState.CLEAN,
                        review = MergeReviewState.NOT_REQUIRED,
                        checks = listOf(MergeCheck("build", MergeCheckState.PASSED)),
                        requiredChecks = emptyList(),
                        behindBy = 0,
                    ),
                fetchedAt = Instant.EPOCH,
                methods = listOf(PullRequestMergeMethod.SQUASH, PullRequestMergeMethod.MERGE),
            ),
        method = PullRequestMergeMethod.SQUASH,
    )

/** O botão em cada escala de animação: os 900 ms são de relógio e valem igual. */
private class HoldScenario(
    private val compose: ComposeContentTestRule,
) {
    private val calls = mutableListOf<String>()

    fun show(fontScale: Float = 1f) =
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ControleTheme(AppThemeMode.DARK) {
                    Box(Modifier.size(width = 320.dp, height = 480.dp)) {
                        QueueMergeContent(
                            approval = approval,
                            step = QueueMergeStep.Approving,
                            actions =
                                QueueMergeActions(
                                    onChooseMethod = { calls += it.apiValue },
                                    onIntegrate = { calls += "integrar" },
                                    onCheck = {},
                                    onClose = { calls += "fechar" },
                                ),
                        )
                    }
                }
            }
        }

    fun releasingEarlyDoesNothingAndHoldingIntegratesOnce() {
        show()
        val button = compose.onNodeWithTag("queue_merge_hold").performScrollTo()
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_MILLIS - 100)
        button.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(HOLD_MILLIS * 2)
        assertEquals(emptyList<String>(), calls)

        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(100)
        button.performTouchInput { moveTo(Offset(width / 2f, -height * 2f)) }
        compose.mainClock.advanceTimeBy(HOLD_MILLIS * 2)
        button.performTouchInput { up() }
        compose.mainClock.advanceTimeByFrame()
        assertEquals("sair do botão cancela", emptyList<String>(), calls)

        button.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(HOLD_MILLIS + 100)
        assertEquals(listOf("integrar"), calls)
        compose.mainClock.advanceTimeBy(HOLD_MILLIS * 2)
        button.performTouchInput { up() }
        compose.mainClock.advanceTimeByFrame()
        assertEquals("segurar mais não repete", listOf("integrar"), calls)
    }

    fun keyboardAsksInADialog() {
        show()
        compose.onNodeWithTag("queue_merge_hold").performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithTag("queue_merge_hold").performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithTag("queue_merge_dialog_confirm").assertIsDisplayed()
    }

    fun screenReaderClickAsksInADialog() {
        show(fontScale = 2f)
        compose.onNodeWithTag("queue_merge_hold").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithTag("queue_merge_dialog_confirm").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(listOf("integrar"), calls)
        compose.onNodeWithTag("queue_merge_dialog_confirm").assertDoesNotExist()
        compose
            .onNodeWithTag("queue_merge_cancel")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf("integrar", "fechar"), calls)
    }
}

class QueueMergeResultUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun unconfirmedMergeOnlyOffersToCheckOrGoBack() {
        val calls = mutableListOf<String>()
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                QueueMergeContent(
                    approval = approval,
                    step = QueueMergeStep.Finished(QueueMergeOutcome.Unconfirmed),
                    actions =
                        QueueMergeActions(
                            onChooseMethod = {},
                            onIntegrate = { calls += "integrar" },
                            onCheck = { calls += "conferir" },
                            onClose = { calls += "fechar" },
                        ),
                )
            }
        }
        compose.onNodeWithTag("queue_merge_hold").assertDoesNotExist()
        compose.onNodeWithTag("queue_merge_result").performScrollTo().assertTextContains("Não dá para saber", substring = true)
        compose.onNodeWithTag("queue_merge_check").performScrollTo().performClick()
        compose.onNodeWithTag("queue_merge_close").performScrollTo().performClick()
        assertEquals(listOf("conferir", "fechar"), calls)
    }

    @Test
    fun confirmationDialogSurvivesStateRestoration() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            ControleTheme(AppThemeMode.DARK) {
                QueueMergeContent(
                    approval = approval,
                    step = QueueMergeStep.Approving,
                    actions = QueueMergeActions({}, {}, {}, {}),
                )
            }
        }
        compose.onNodeWithTag("queue_merge_hold").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
        compose.onNodeWithTag("queue_merge_dialog_confirm").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("queue_merge_dialog_confirm").assertIsDisplayed()
    }

    @Test
    fun approvalAndResultControlsMeetAccessibilityRequirements() {
        var step by mutableStateOf<QueueMergeStep>(QueueMergeStep.Approving)
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                QueueMergeContent(
                    approval = approval,
                    step = step,
                    actions = QueueMergeActions({}, {}, {}, {}),
                )
            }
        }
        compose
            .onNodeWithTag("queue_merge_hold")
            .performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithTag("queue_merge_hold").assertIsFocused()
        compose.onNodeWithTag("queue_merge_cancel").performScrollTo().assertHeightIsAtLeast(48.dp)

        compose.runOnIdle { step = QueueMergeStep.Finished(QueueMergeOutcome.Unconfirmed) }
        compose.waitForIdle()
        compose.onNodeWithTag("queue_merge_check").performScrollTo().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("queue_merge_close").performScrollTo().assertHeightIsAtLeast(48.dp)
    }
}

class HoldToMergeWithoutMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(0f))

    @Test
    fun releasingEarlyDoesNothingAndHoldingIntegratesOnce() = HoldScenario(compose).releasingEarlyDoesNothingAndHoldingIntegratesOnce()

    @Test
    fun screenReaderClickAsksInADialog() = HoldScenario(compose).screenReaderClickAsksInADialog()

    @Test
    fun keyboardAsksInADialog() = HoldScenario(compose).keyboardAsksInADialog()
}

class HoldToMergeWithMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(1f))

    @Test
    fun releasingEarlyDoesNothingAndHoldingIntegratesOnce() = HoldScenario(compose).releasingEarlyDoesNothingAndHoldingIntegratesOnce()
}

/** Painel de verdade com GitHub falso: aprovar, integrar e reler a fila. */
class QueueMergeFlowUiTest {
    @get:Rule val compose = createComposeRule()

    @Volatile private var merged = false

    @Volatile private var updated = false

    private var isOnScreen by mutableStateOf(true)

    private fun server(
        behindBy: Int = 0,
        mergeGate: CountDownLatch? = null,
        mergeStatus: Int = 200,
    ) = PrActionsMockServer(
        mergeGate = mergeGate,
        mergeStatus = mergeStatus,
        graphQl = { body ->
            val number = JSONObject(body).getJSONObject("variables").optInt("number")
            200 to if (number == 0) search() else reading(number)
        },
        readiness = MergeReadinessFixture(behindBy = behindBy),
        onWrite = { path ->
            if (path.contains("/update-branch")) updated = true else merged = true
        },
    )

    private fun search(): String {
        val numbers = if (merged) listOf(34) else listOf(31, 34)
        val nodes =
            numbers.joinToString(",") { number ->
                """{"number":$number,"title":"PR $number","isDraft":false,"mergeable":"MERGEABLE",
                "mergeStateStatus":"CLEAN","createdAt":"2026-12-0${number - 30}T10:00:00Z","baseRefName":"main",
                "headRefName":"ramo-$number","isCrossRepository":false,"repository":{"nameWithOwner":"$REPOSITORY"},
                "commits":{"nodes":[{"commit":{"statusCheckRollup":{"state":"SUCCESS"}}}]}}"""
            }
        return """{"data":{"search":{"issueCount":${numbers.size},"pageInfo":{"hasNextPage":false},"nodes":[$nodes]}}}"""
    }

    private fun reading(number: Int): String = MergeReadinessFixture(sha = "$number".repeat(20)).pullRequest()

    private fun show(server: PrActionsMockServer) {
        val client = server.client()
        val session =
            GitHubSession(
                GitHubUser("conta-exemplo", "https://github.com/conta-exemplo"),
                SessionCredentials("fixture-token"),
            )
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                if (isOnScreen) {
                    PullRequestDashboardScreen(
                        modifier = Modifier,
                        client = client,
                        session = session,
                        onBack = {},
                        onOpenPullRequest = {},
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }
        }
        awaitTag("pull_dashboard_side_autopilot")
        compose.onNodeWithTag("pull_dashboard_side_autopilot").performClick()
        awaitTag("autopilot_time")
    }

    private fun awaitTag(tag: String) = compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    /** O cartão pode estar fora da tela: rola até ele e espera a ação aparecer. */
    private fun awaitAction(
        number: Int,
        action: String,
    ) {
        val list = compose.onNodeWithTag("pull_dashboard_list")
        compose.waitUntil(15_000) {
            val card = "autopilot_card_$REPOSITORY/$number"
            runCatching { list.performScrollToNode(hasTestTag(card)) }
            compose.onAllNodesWithTag("${action}_$REPOSITORY/$number").fetchSemanticsNodes().isNotEmpty()
        }
        list.performScrollToNode(hasTestTag("${action}_$REPOSITORY/$number"))
    }

    private fun writes(server: PrActionsMockServer) = server.requests.filter { it.firstLine.startsWith("PUT ") }

    @Test
    fun approvedMergeSendsTheShownCommitAndReadsTheQueueAgain() {
        server().use { server ->
            show(server)
            awaitAction(31, "autopilot_merge")
            compose.onNodeWithTag("autopilot_merge_$REPOSITORY/34").assertDoesNotExist()
            compose.onNodeWithTag("autopilot_merge_$REPOSITORY/31").performClick()
            awaitTag("queue_merge_hold")
            assertEquals(0, writes(server).size)
            compose.onNodeWithTag("queue_merge_hold").performScrollTo().performTouchInput {
                down(center)
                advanceEventTime(HOLD_MILLIS + 200)
                up()
            }
            awaitTag("queue_merge_result")
            compose.onNodeWithTag("queue_merge_result").assertTextContains("Integrado em main")
            val write = writes(server).single()
            assertTrue(write.firstLine, write.firstLine.contains("/pulls/31/merge"))
            assertEquals("31".repeat(20), JSONObject(write.body).getString("sha"))

            compose.onNodeWithTag("queue_merge_close").performScrollTo().performClick()
            awaitAction(34, "autopilot_merge")
            assertEquals(0, compose.onAllNodesWithText("PR 31").fetchSemanticsNodes().size)
            assertEquals(1, writes(server).size)
        }
    }

    @Test
    fun recreatingTheScreenDuringTheMergeKeepsTheOperationAndItsResult() {
        val mergeGate = CountDownLatch(1)
        server(mergeGate = mergeGate).use { server ->
            show(server)
            awaitAction(31, "autopilot_merge")
            compose.onNodeWithTag("autopilot_merge_$REPOSITORY/31").performClick()
            awaitTag("queue_merge_hold")
            compose.onNodeWithTag("queue_merge_hold").performScrollTo().performTouchInput {
                down(center)
                advanceEventTime(HOLD_MILLIS + 200)
                up()
            }
            compose.waitUntil(15_000) { writes(server).isNotEmpty() }

            compose.runOnIdle { isOnScreen = false }
            compose.waitForIdle()
            compose.onNodeWithTag("queue_merge").assertDoesNotExist()
            compose.runOnIdle { isOnScreen = true }
            awaitTag("queue_merge_working")
            compose.onNodeWithTag("queue_merge_hold").assertDoesNotExist()

            mergeGate.countDown()
            awaitTag("queue_merge_result")
            compose.onNodeWithTag("queue_merge_result").assertTextContains("Integrado em main")
            assertEquals(1, writes(server).size)
        }
    }

    @Test
    fun updatingTheBranchSendsTheExpectedCommitAndLeavesThePullRequestWaiting() {
        server(behindBy = 2).use { server ->
            show(server)
            awaitAction(31, "autopilot_update")
            compose.onNodeWithTag("autopilot_update_$REPOSITORY/31").performClick()
            assertEquals(0, writes(server).size)
            compose.onNodeWithTag("queue_update_confirm").performClick()
            compose.waitUntil(15_000) { updated && compose.onAllNodesWithTag("queue_update").fetchSemanticsNodes().isEmpty() }

            val write = writes(server).single()
            assertTrue(write.firstLine, write.firstLine.contains("/pulls/31/update-branch"))
            assertEquals("31".repeat(20), JSONObject(write.body).getString("expected_head_sha"))
            compose.waitUntil(15_000) {
                compose
                    .onAllNodesWithText(BRANCH_UPDATE_MESSAGE, substring = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose.onNodeWithTag("autopilot_merge_$REPOSITORY/31").assertDoesNotExist()
        }
    }
}
