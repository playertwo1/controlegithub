package com.playertwo.controlegithub

import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import com.playertwo.controlegithub.PullRequestMergeAndDiffUiTest.PrActionsMockServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

/** Folha "Por que parou". Nomes sintéticos "exemplo-*". */
class MergeReasonSheetUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val ready =
        MergeReading(
            isOpen = true,
            isDraft = false,
            conflict = MergeConflictState.NONE,
            gitHubState = GitHubMergeState.CLEAN,
            review = MergeReviewState.APPROVED,
            checks = listOf(MergeCheck("build", MergeCheckState.PASSED)),
            requiredChecks = listOf(RequiredMergeCheck("build")),
            behindBy = 0,
        )

    private fun snapshot(
        reading: MergeReading,
        fromCache: Boolean = false,
    ) = MergeReadinessSnapshot("a".repeat(40), "main", reading, Instant.parse("2026-12-20T15:00:00Z"), fromCache)

    private val pullRequest =
        GitHubPullRequest(
            number = 34,
            title = "Guardar rascunho",
            state = GitHubPullRequestState.OPEN,
            repository = "conta-exemplo/exemplo-app",
            author = "conta-exemplo",
            labels = emptyList(),
            updatedAt = null,
        )

    private val actions =
        MergeReasonActions(
            onRetry = { calls += "retry" },
            onOpenBrowser = { calls += "browser" },
            onOpenPullRequest = { calls += "open" },
        )

    /** Só o conteúdo: a janela da folha repõe a escala de fonte do aparelho e esconderia o teste de 200%. */
    private fun show(
        phase: MergeReadingPhase,
        fontScale: Float = 1f,
    ) = compose.setContent {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            ControleTheme(AppThemeMode.DARK) {
                Surface { MergeReasonContent(pullRequest, phase, summarizeMerge(phase), actions) }
            }
        }
    }

    private fun session(isOffline: Boolean = false) =
        GitHubSession(
            GitHubUser("conta-exemplo", "https://github.com/conta-exemplo"),
            SessionCredentials("fixture-token"),
            isOffline = isOffline,
        )

    private fun showHost(
        server: PrActionsMockServer,
        isOffline: Boolean = false,
    ) = compose.setContent {
        ControleTheme(AppThemeMode.DARK) {
            MergeReasonHost(
                client = server.client(),
                cacheStore = null,
                session = session(isOffline),
                pullRequest = pullRequest,
                onOpenPullRequest = { calls += "open" },
                onSessionExpired = { calls += "expired" },
                onDismiss = { calls += "dismiss" },
            )
        }
    }

    private fun awaitTag(tag: String) = compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun dashboardSheetReadsThePullRequestAndOpensIt() {
        PrActionsMockServer(readiness = MergeReadinessFixture(checks = emptyMap())).use { server ->
            showHost(server)
            awaitTag("merge_reason_conclusion")

            compose.onNodeWithTag("merge_reason_sheet").assertExists()
            compose.onNodeWithTag("merge_reason_conclusion").assertTextContains("Sem checks")
            compose.onNodeWithTag("merge_reason_open").performScrollTo().performClick()
            assertEquals(listOf("open"), calls)
        }
    }

    @Test
    fun dashboardSheetReportsTheExpiredSession() {
        PrActionsMockServer(readiness = MergeReadinessFixture(status = 401)).use { server ->
            showHost(server)
            compose.waitUntil(15_000) { calls == listOf("expired") }
        }
    }

    @Test
    fun dashboardSheetOfflineSendsNothing() {
        PrActionsMockServer().use { server ->
            showHost(server, isOffline = true)
            awaitTag("merge_reason_conclusion")

            compose.onNodeWithText("Sem conexão e sem leitura salva.").assertExists()
            assertEquals(0, server.requests.size)
        }
    }

    private fun isReadable(tag: String): Boolean {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        val provider = (node.root as ViewRootForTest).view.accessibilityNodeProvider
        return compose.runOnUiThread { provider.createAccessibilityNodeInfo(node.id)!!.isVisibleToUser }
    }

    /** Diferença entre o ponto mais claro e o mais escuro: quase nada quando só há fundo. */
    private fun contrast(tag: String): Float {
        val pixels = compose.onNodeWithTag(tag).captureToImage().toPixelMap()
        val lights = (0 until pixels.width).flatMap { x -> (0 until pixels.height).map { y -> pixels[x, y].luminance() } }
        return lights.max() - lights.min()
    }

    @Test
    fun rulesAreDrawnInOrderButTheConclusionCanBeReadFromTheStart() {
        compose.mainClock.autoAdvance = false
        show(MergeReadingPhase.Loaded(snapshot(ready)))
        compose.mainClock.advanceTimeBy(350)
        val first = "merge_rule_${MergeRule.entries.first().name.lowercase()}"
        val last = "merge_rule_${MergeRule.entries.last().name.lowercase()}"
        assertTrue(isReadable("merge_reason_conclusion") && isReadable(first))
        val early = listOf(contrast(first), contrast("merge_reason_conclusion"))
        assertTrue("a primeira regra já aparece, a conclusão não: $early", early[0] > 0.2f && early[1] < 0.1f)
        compose.onNodeWithTag(last).assertExists()
        compose.mainClock.advanceTimeBy(2_000)
        assertTrue(contrast("merge_reason_conclusion") > 0.2f)
    }

    @Test
    fun readyPullRequestShowsEveryRulePassing() {
        show(MergeReadingPhase.Loaded(snapshot(ready)))

        compose.onNodeWithText("Pronto para integrar").assertIsDisplayed()
        compose.onNodeWithTag("merge_reason_conclusion").assertTextContains("Pronto")
        MergeRule.entries.forEach { rule ->
            val row = compose.onNodeWithTag("merge_rule_${rule.name.lowercase()}").performScrollTo()
            row.assertTextContains(rule.label)
            row.assertContentDescriptionContains("Passou")
        }
        compose.onNodeWithTag("merge_reason_browser").assertDoesNotExist()
    }

    @Test
    fun everyProblemAppearsAndTheFirstOneIsTheConclusion() {
        val pending = listOf(MergeCheck("build", MergeCheckState.PENDING))
        show(MergeReadingPhase.Loaded(snapshot(ready.copy(behindBy = 2, checks = pending))), fontScale = 2f)

        compose.onNodeWithText("Por que parou").assertIsDisplayed()
        compose.onNodeWithTag("merge_reason_conclusion").assertTextContains("Faltam 2 commits da branch de destino.")
        val required = compose.onNodeWithTag("merge_rule_required_checks").performScrollTo()
        required.assertTextContains("Em andamento: build.")
        required.assertContentDescriptionContains("Aguardando")
        compose.onNodeWithTag("merge_reason_open").performScrollTo().performClick()
        compose.onNodeWithTag("merge_reason_browser").performScrollTo().performClick()
        assertEquals(listOf("open", "browser"), calls)
    }

    @Test
    fun savedReadingShowsItsTimeAndOffersNoAction() {
        show(MergeReadingPhase.Offline(snapshot(ready.copy(behindBy = 1), fromCache = true)))

        compose.onNodeWithTag("merge_reason_time").performScrollTo().assertTextContains("20/12/2026", substring = true)
        listOf("merge_reason_open", "merge_reason_browser", "merge_reason_retry").forEach {
            compose.onNodeWithTag(it).assertDoesNotExist()
        }
    }

    @Test
    fun failedReadingNeverConfirmsAndCanBeRetried() {
        show(MergeReadingPhase.Failed(GitHubHttpError.SERVER, null, snapshot(ready, fromCache = true)))

        compose.onNodeWithTag("merge_reason_conclusion").assertTextContains("Não foi possível confirmar")
        compose.onNodeWithTag("merge_reason_time").assertExists()
        compose.onNodeWithTag("merge_reason_retry").performScrollTo().performClick()
        assertEquals(listOf("retry"), calls)
    }
}
