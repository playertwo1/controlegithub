package com.playertwo.controlegithub

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.net.URI
import java.time.Duration
import java.time.Instant

private const val LIST = "pull_dashboard_list"

/** Dados fictícios: nomes "exemplo-*" para não se passarem por repositórios reais. */
class PullRequestDashboardUiTest {
    @get:Rule val compose = createComposeRule()

    private val opened = mutableListOf<GitHubPullRequest>()
    private var refreshes = 0

    @Suppress("LongParameterList")
    private fun pull(
        repository: String,
        number: Int,
        title: String,
        ci: String?,
        checks: Pair<Int, Int> = 0 to 0,
        draft: Boolean = false,
        merge: PullDashboardMergeState = PullDashboardMergeState.MERGEABLE,
        ageDays: Long = 3,
    ): PullDashboardItem {
        val created = Instant.now().minus(Duration.ofDays(ageDays))
        return PullDashboardItem(
            pullRequest =
                GitHubPullRequest(
                    number = number,
                    title = title,
                    state = GitHubPullRequestState.OPEN,
                    repository = "conta-exemplo/$repository",
                    author = "conta-exemplo",
                    labels = emptyList(),
                    updatedAt = created.plus(Duration.ofHours(20)),
                    createdAt = created,
                ),
            isDraft = draft,
            mergeState = merge,
            reviewDecision = null,
            checks = PullDashboardChecks(ci, checks.first, checks.second),
            additions = number * 7,
            deletions = number * 2,
            changedFiles = number % 9 + 1,
        )
    }

    private val conflicting = PullDashboardMergeState.CONFLICTING
    private val fixture =
        listOf(
            pull("exemplo-app", 41, "Adicionar tema escuro às configurações", "SUCCESS", 3 to 3, ageDays = 1),
            pull("exemplo-app", 40, "Corrigir rolagem da lista ao voltar", "SUCCESS", 3 to 3),
            pull("exemplo-app", 38, "Reduzir consultas ao abrir o painel", "SUCCESS", 3 to 3, merge = conflicting),
            pull("exemplo-app", 37, "Guardar rascunho do comentário", "PENDING", 1 to 3, ageDays = 2),
            pull("exemplo-app", 35, "Atualizar dependências de teste", "FAILURE", 2 to 3, ageDays = 6),
            pull("exemplo-servidor", 22, "Migrar fila de envio", "FAILURE", 1 to 4),
            pull("exemplo-servidor", 21, "Validar assinatura do webhook", "FAILURE", 3 to 4, ageDays = 5),
            pull("exemplo-servidor", 19, "Registrar tempo de resposta", "FAILURE", 0 to 4, draft = true),
            pull("exemplo-servidor", 18, "Limitar tentativas de login", "SUCCESS", 4 to 4, ageDays = 8),
            pull("exemplo-docs", 9, "Reescrever guia de instalação", null, ageDays = 4),
            pull("exemplo-docs", 8, "Traduzir perguntas frequentes", null, draft = true, ageDays = 12),
            pull("exemplo-site", 5, "Trocar imagens da página inicial", "SUCCESS", 2 to 2, draft = true),
        )

    private fun state(
        items: List<PullDashboardItem> = fixture,
        total: Int = items.size,
    ) = PullDashboardState().apply { snapshot = PullDashboardSnapshot(items, total, Instant.now()) }

    private fun show(
        state: PullDashboardState,
        theme: AppThemeMode = AppThemeMode.DARK,
        isOffline: Boolean = false,
        host: (@Composable () -> Unit) -> Unit = { content -> compose.setContent { content() } },
    ) = host {
        ControleTheme(theme) {
            Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.testTag("screen")) {
                PullRequestDashboardContent(
                    modifier = Modifier,
                    login = "conta-exemplo",
                    state = state,
                    isOffline = isOffline,
                    actions =
                        PullDashboardActions(
                            onBack = {},
                            onAppearance = {},
                            onRefresh = { refreshes++ },
                            onOpenPullRequest = { opened += it },
                        ),
                )
            }
        }
    }

    private fun scrollTo(tag: String) = compose.onNodeWithTag(LIST).performScrollToNode(hasTestTag(tag))

    private fun scrollToText(text: String) = compose.onNodeWithTag(LIST).performScrollToNode(hasText(text, substring = true))

    @Test fun summaryTileFiltersListAndCardOpensThePullRequest() {
        show(state())
        compose.onNodeWithText("12 PRs abertos").assertIsDisplayed()
        scrollTo("pull_dashboard_tile_failing")
        compose.onNodeWithTag("pull_dashboard_tile_failing").performClick()
        compose.waitForIdle()
        // Sem rolar no teste: tocar no cartão precisa levar até a lista.
        compose.onNodeWithText("Mostrando 4 de 12 PRs").assertIsDisplayed()

        scrollTo("pull_dashboard_card_conta-exemplo/exemplo-servidor/22")
        compose.onNodeWithTag("pull_dashboard_card_conta-exemplo/exemplo-servidor/22").performClick()
        assertEquals(listOf(22), opened.map { it.number })
    }

    @Test fun repositoryRowAndSearchNarrowTheListAndFiltersCanBeCleared() {
        show(state())
        scrollTo("pull_dashboard_repository_conta-exemplo/exemplo-docs")
        compose.onNodeWithTag("pull_dashboard_repository_conta-exemplo/exemplo-docs").performClick()
        compose.waitForIdle()
        scrollToText("Mostrando 2 de 12 PRs")
        scrollTo("pull_dashboard_search")
        // Sem abrir o teclado: ele desloca a janela e o toque seguinte pode errar o botão.
        compose.onNodeWithTag("pull_dashboard_search").performSemanticsAction(SemanticsActions.SetText) { it(AnnotatedString("inexistente")) }
        compose.waitForIdle()
        scrollToText("Nenhum pull request corresponde")
        compose.onNodeWithTag("pull_dashboard_empty_clear_filters").performClick()
        compose.waitForIdle()
        scrollToText("Mostrando 12 de 12 PRs")
    }

    @Test fun pickersAndChipsAgreeWithTheList() {
        show(state())
        scrollTo("pull_dashboard_repository_picker")
        compose.onNodeWithTag("pull_dashboard_repository_picker").performClick()
        compose.onNode(hasText("exemplo-servidor") and hasAnyAncestor(isPopup())).performClick()
        compose.waitForIdle()
        scrollTo("pull_dashboard_chip_failing")
        compose.onNodeWithTag("pull_dashboard_chip_no_checks").assertDoesNotExist()
        compose.onNodeWithText("Falhando 3").performClick()
        compose.waitForIdle()
        scrollToText("Mostrando 3 de 12 PRs")
        compose.onNodeWithTag("pull_dashboard_sort_picker").performClick()
        compose.onNodeWithText("Mais antigos primeiro").performClick()
        compose.waitForIdle()
        scrollTo("pull_dashboard_card_conta-exemplo/exemplo-servidor/21")
        val oldest = compose.onNodeWithTag("pull_dashboard_card_conta-exemplo/exemplo-servidor/21")
        val newer = compose.onNodeWithTag("pull_dashboard_card_conta-exemplo/exemplo-servidor/22")
        assertTrue(oldest.fetchSemanticsNode().positionInRoot.y < newer.fetchSemanticsNode().positionInRoot.y)
    }

    @Test fun repositoryRowTellsTheSituationInText() {
        show(state())
        scrollTo("pull_dashboard_repository_conta-exemplo/exemplo-servidor")
        compose
            .onNodeWithTag("pull_dashboard_repository_conta-exemplo/exemplo-servidor")
            .assertTextContains("Prontos 1 · Falhando 3")
    }

    @Test fun filterSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        val state = state()
        show(state) { content -> restoration.setContent { content() } }
        scrollTo("pull_dashboard_tile_drafts")
        compose.onNodeWithTag("pull_dashboard_tile_drafts").performClick()
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        scrollToText("Mostrando 3 de 12 PRs")
    }

    @Test fun failureKeepsTheLastReadingAndOffersRetry() {
        val state =
            state().apply {
                fromCache = true
                failure = PullDashboardLoadResult.Failed(GitHubHttpError.NETWORK)
            }
        show(state)
        compose.onNodeWithText("Mostrando a última leitura salva", substring = true).assertIsDisplayed()
        compose.onNodeWithTag("cache-offline-indicator").assertDoesNotExist()
        compose.onNodeWithTag("pull_dashboard_retry").performClick()
        assertEquals(1, refreshes)
        scrollToText("12 PRs abertos")
    }

    @Test fun emptyPartialAndOfflineStatesAreExplicit() {
        val state = state(items = emptyList())
        show(state)
        compose.onNodeWithText("Nenhum PR aberto").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Por repositório").fetchSemanticsNodes().size)
        compose.runOnIdle { state.snapshot = PullDashboardSnapshot(fixture, totalCount = 30, fetchedAt = Instant.now()) }
        compose.onNodeWithText("Leitura parcial: 12 de 30", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Atualizar painel de pull requests").performClick()
        assertEquals(1, refreshes)
    }

    @Test fun offlineWithoutSavedReadingExplainsWhy() {
        show(PullDashboardState(), isOffline = true)
        compose.onNodeWithText("Sem conexão e nenhum painel salvo neste aparelho.").assertIsDisplayed()
    }

    @Test fun offlineShowsWhenTheReadingWasSaved() {
        show(state(), isOffline = true)
        compose.onNodeWithTag("cache-offline-indicator").assertIsDisplayed()
    }

    @Test fun statusBannersExposePoliteLiveRegionSemantics() {
        val loadingState =
            PullDashboardState().apply {
                loading = true
                progress = 3 to 10
            }
        show(loadingState)
        compose
            .onNodeWithText("Carregando 3 de 10 pull requests…")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        compose.runOnIdle {
            loadingState.loading = false
            loadingState.snapshot = PullDashboardSnapshot(fixture, totalCount = 30, fetchedAt = Instant.now())
        }
        compose
            .onNodeWithText("Leitura parcial: 12 de 30", substring = true)
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test fun offlineWithoutCacheExposesPoliteLiveRegionSemantics() {
        show(PullDashboardState(), isOffline = true)
        compose
            .onNodeWithText("Sem conexão e nenhum painel salvo neste aparelho.")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test fun summaryTilesExposeFilterClickLabelAndSelectionState() {
        show(state())
        scrollTo("pull_dashboard_tile_failing")
        val failingTile = compose.onNodeWithTag("pull_dashboard_tile_failing")
        failingTile
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assert(
                SemanticsMatcher("has onClickLabel 'Filtrar a lista'") { node ->
                    node.config.getOrNull(SemanticsActions.OnClick)?.label == "Filtrar a lista"
                },
            )

        failingTile.performClick()
        compose.waitForIdle()
        scrollTo("pull_dashboard_tile_failing")
        failingTile.assertIsSelected()
    }

    @Test fun groupHeaderRemainsReadableAtLargeFontScale() {
        show(state()) { content ->
            compose.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                    content()
                }
            }
        }
        scrollToText("exemplo-app · 5")
        compose
            .onNodeWithText("exemplo-app · 5")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        compose
            .onAllNodesWithText("Ver no GitHub")
            .onFirst()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test fun repositoriesScreenNonGridBranchMarksTitleAsHeading() {
        val pendingDataStore =
            object : DataStore<Preferences> {
                override val data: Flow<Preferences> = emptyFlow()

                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = error("Not expected in non-grid heading test")
            }
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                GitHubRepositoriesScreen(
                    modifier = Modifier,
                    client = GitHubHttpClient(URI.create("http://127.0.0.1:1/")),
                    session = null,
                    sessionRestoring = false,
                    sessionStorageError = false,
                    sessionExpired = false,
                    onConnected = { true },
                    onSessionExpired = {},
                    onLogout = {},
                    onAppearance = {},
                    gridPreferences = RepositoryGridPreferences(pendingDataStore),
                )
            }
        }

        compose
            .onNodeWithText("Seus repositórios")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test fun homeCardOpensTheDashboard() {
        val routes =
            showEntryPoint { client, session ->
                GitHubHomeScreen(
                    modifier = Modifier,
                    client = client,
                    session = session,
                    sessionRestoring = false,
                    onOpenRepositories = {},
                    onSessionExpired = {},
                    onLogout = {},
                    onAppearance = {},
                )
            }
        compose.onNodeWithTag("home_pull_dashboard").performScrollTo().performClick()
        assertEquals(listOf<AppRoute>(AppRoute.PullRequestDashboard), routes)
    }

    @Test fun pullRequestsAreaOpensTheDashboard() {
        val routes =
            showEntryPoint { client, session ->
                GitHubPullRequestsScreen(
                    modifier = Modifier,
                    client = client,
                    session = session,
                    sessionRestoring = false,
                    sessionStorageError = false,
                    onConnected = { true },
                    onSessionExpired = {},
                    onAppearance = {},
                    onShowIssues = {},
                )
            }
        compose.onNodeWithTag("pulls_open_dashboard").performClick()
        assertEquals(listOf<AppRoute>(AppRoute.PullRequestDashboard), routes)
    }

    /** Sem servidor por trás: a entrada do painel não pode depender de a tela carregar. */
    private fun showEntryPoint(screen: @Composable (GitHubHttpClient, GitHubSession) -> Unit): List<AppRoute> {
        val routes = mutableListOf<AppRoute>()
        val navigator =
            object : AppNavigator {
                override fun push(route: AppRoute) {
                    routes += route
                }

                override fun pop() = Unit

                override fun replaceTop(route: AppRoute) = Unit
            }
        val user = GitHubUser("conta-exemplo", "https://github.com/conta-exemplo")
        val session = GitHubSession(user, SessionCredentials("fixture-token"))
        val client = GitHubHttpClient(URI.create("http://127.0.0.1:1/"))
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                CompositionLocalProvider(LocalAppNavigator provides navigator) { screen(client, session) }
            }
        }
        return routes
    }

    /** Gera as imagens de `docs/design/painel-prs`; só roda com o argumento `referenceImages=true`. */
    @Test fun captureDarkReferenceImages() {
        assumeReferenceImagesRequested()
        show(state())
        capture("01-resumo-escuro", index = 0)
        capture("02-repositorios-escuro", index = 2)
        capture("03-lista-escuro", index = 4)
        scrollTo("pull_dashboard_tile_failing")
        compose.onNodeWithTag("pull_dashboard_tile_failing").performClick()
        capture("04-filtro-falhando-escuro", index = 4)
    }

    @Test fun captureLightReferenceImages() {
        assumeReferenceImagesRequested()
        show(state(), AppThemeMode.LIGHT)
        capture("05-resumo-claro", index = 0)
        capture("06-lista-claro", index = 4)
    }

    @Test fun captureFailureReferenceImage() {
        assumeReferenceImagesRequested()
        val state =
            state().apply {
                fromCache = true
                failure = PullDashboardLoadResult.Failed(GitHubHttpError.NETWORK)
            }
        show(state)
        capture("07-falha-com-leitura-salva-escuro", index = 0)
    }

    private fun assumeReferenceImagesRequested() = assumeTrue(InstrumentationRegistry.getArguments().getString("referenceImages") == "true")

    private fun capture(
        name: String,
        index: Int,
    ) {
        compose.onNodeWithTag(LIST).performScrollToIndex(index)
        compose.waitForIdle()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.getExternalFilesDir(null), "painel-prs-$name.png")
        val bitmap = compose.onNodeWithTag("screen").captureToImage().asAndroidBitmap()
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
