package com.playertwo.controlegithub

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import com.playertwo.controlegithub.PullRequestMergeAndDiffUiTest.PrActionsMockServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

private const val LIST = "pull_dashboard_list"
private const val REPOSITORY = "conta-exemplo/exemplo-app"

/** Dados sintéticos: a mesma fila da referência 23, sem as etapas de merge. */
class AutopilotQueueUiTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<Int>()

    private fun node(
        number: Int,
        title: String,
        rollup: String = "SUCCESS",
        base: String = "main",
    ) = JSONObject()
        .put("number", number)
        .put("title", title)
        .put("isDraft", false)
        .put("mergeable", "MERGEABLE")
        .put("mergeStateStatus", if (rollup == "SUCCESS") "CLEAN" else "UNSTABLE")
        .put("createdAt", Instant.parse("2026-12-01T10:00:00Z").plusSeconds(number * 60L).toString())
        .put("updatedAt", "2026-12-20T10:00:00Z")
        .put("baseRefName", base)
        .put("headRefName", "ramo-$number")
        .put("isCrossRepository", false)
        .put("repository", JSONObject().put("nameWithOwner", REPOSITORY))
        .put(
            "commits",
            JSONObject(
                """{"nodes":[{"commit":{"statusCheckRollup":{"state":"$rollup","contexts":{"totalCount":1}}}}]}""",
            ),
        )

    private val nodes =
        listOf(
            node(34, "Rascunho do comentário"),
            node(36, "Usar o filtro na busca", base = "ramo-31"),
            node(31, "Filtro de avisos"),
            node(29, "Ordenar por push", rollup = "FAILURE"),
        )

    private fun search(total: Int = nodes.size): String {
        val search =
            JSONObject()
                .put("issueCount", total)
                .put("pageInfo", JSONObject().put("hasNextPage", false))
                .put("nodes", JSONArray(nodes))
        return JSONObject().put("data", JSONObject().put("search", search)).toString()
    }

    private fun server(total: Int = nodes.size) =
        PrActionsMockServer(
            graphQl = { body ->
                val number = JSONObject(body).getJSONObject("variables").optInt("number")
                val conclusion = if (number == 29) "FAILURE" else "SUCCESS"
                200 to
                    if (number == 0) {
                        search(total)
                    } else {
                        MergeReadinessFixture(checks = mapOf("build" to conclusion)).pullRequest()
                    }
            },
        )

    private fun showScreen(
        server: PrActionsMockServer,
        fontScale: Float = 1f,
        host: (@Composable () -> Unit) -> Unit = { compose.setContent(it) },
    ) {
        val session =
            GitHubSession(
                GitHubUser("conta-exemplo", "https://github.com/conta-exemplo"),
                SessionCredentials("fixture-token"),
            )
        val client = server.client()
        host {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                ControleTheme(AppThemeMode.DARK) {
                    PullRequestDashboardScreen(
                        modifier = Modifier,
                        client = client,
                        session = session,
                        onBack = {},
                        onOpenPullRequest = { opened += it.number },
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }
        }
    }

    private fun card(number: Int) = "autopilot_card_$REPOSITORY/$number"

    private fun openAutopilot() {
        awaitTag("pull_dashboard_side_autopilot")
        compose.onNodeWithTag("pull_dashboard_side_autopilot").performClick()
        awaitTag("autopilot_time")
    }

    private fun awaitTag(tag: String) = compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    private fun assertCard(
        number: Int,
        vararg texts: String,
    ) {
        compose.onNodeWithTag(LIST).performScrollToNode(hasTestTag(card(number)))
        val node = compose.onNodeWithTag(card(number)).assertIsDisplayed()
        texts.forEach { node.assertTextContains(it, substring = true) }
    }

    private fun awaitNext() {
        compose.onNodeWithTag(LIST).performScrollToNode(hasTestTag(card(31)))
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Próximo").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun queueKeepsTheRedInPlaceAndNamesTheNextWithoutWriting() {
        server().use { server ->
            showScreen(server)
            compose.waitForIdle()
            openAutopilot()
            compose.onNodeWithTag("pull_dashboard_side_autopilot").assertIsSelected()
            compose.onNodeWithTag("pull_dashboard_side_panel").assertIsNotSelected()
            awaitNext()

            assertCard(29, "#29", "build")
            assertCard(31, "Próximo", "Todas as regras passaram.")
            assertCard(36, "Aguardando", "Espera o #31.")
            assertCard(34, "Na fila")
            val order = server.requests.mapNotNull { number(it.body) }
            assertEquals(listOf(29, 31), order)
            assertTrue(
                server.requests.all { request ->
                    val isQuery = request.firstLine.startsWith("POST /graphql") && "\"query\":\"query" in request.body
                    isQuery || request.firstLine.startsWith("GET ")
                },
            )
            compose.onNodeWithTag(card(34)).performClick()
            assertEquals(listOf(34), opened)
        }
    }

    private fun number(body: String): Int? =
        body
            .takeIf(String::isNotEmpty)
            ?.let { JSONObject(it).getJSONObject("variables").optInt("number") }
            ?.takeIf { it > 0 }

    @Test
    fun partialReadingNamesNobodyAsNext() {
        server(total = 9).use { server ->
            showScreen(server)
            openAutopilot()
            compose.onNodeWithTag(LIST).performScrollToNode(hasTestTag(card(31)))
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("Estava pronto na leitura mostrada.").fetchSemanticsNodes().isNotEmpty()
            }
            assertCard(31, "Na fila")
            assertEquals(0, compose.onAllNodesWithText("Próximo").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun offlineShowsTheTimeAndNamesNobodyAsNext() {
        val items = parsePullDashboardItems(JSONArray(nodes))
        val state = PullDashboardState().apply { snapshot = PullDashboardSnapshot(items, items.size, Instant.now()) }
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                PullRequestDashboardContent(
                    modifier = Modifier,
                    login = "conta-exemplo",
                    state = state,
                    isOffline = true,
                    actions = PullDashboardActions({}, {}, {}, {}, {}),
                )
            }
        }
        openAutopilot()

        compose.onNodeWithTag(LIST).performScrollToNode(hasTestTag("autopilot_time"))
        compose.onNodeWithTag("autopilot_time").assertIsDisplayed().assertTextContains("Leitura de", substring = true)
        assertCard(29, "Na fila", "Regras ainda não verificadas.")
        assertEquals(0, compose.onAllNodesWithText("Próximo").fetchSemanticsNodes().size)
    }

    @Test
    fun doubleFontSizeKeepsEveryCardReachable() {
        server().use { server ->
            showScreen(server, fontScale = 2f)
            openAutopilot()
            awaitNext()
            listOf(29, 31, 36, 34).forEach { number ->
                compose.onNodeWithTag(LIST).performScrollToNode(hasTestTag("autopilot_reasons_$REPOSITORY/$number"))
                compose.onNodeWithTag("autopilot_reasons_$REPOSITORY/$number").assertIsDisplayed()
            }
        }
    }

    @Test
    fun chosenSideSurvivesRecreation() {
        server().use { server ->
            val restoration = StateRestorationTester(compose)
            showScreen(server, host = { restoration.setContent(it) })
            openAutopilot()
            restoration.emulateSavedInstanceStateRestore()
            awaitTag("autopilot_time")
            compose.onNodeWithTag("pull_dashboard_side_autopilot").assertIsSelected()
            compose.onNodeWithTag(LIST).performScrollToNode(hasText("Fila de integração"))
        }
    }
}
