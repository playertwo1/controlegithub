package com.playertwo.controlegithub

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class GitHubRepositoriesFilterScreenTest {
    @get:Rule val compose = createComposeRule()
    private val favorites = MemoryRepositoryFavoritesStore()

    @Before fun resetSharedGridColumns() {
        runBlocking {
            RepositoryGridPreferences(InstrumentationRegistry.getInstrumentation().targetContext)
                .setColumns(DEFAULT_REPOSITORY_GRID_COLUMNS)
        }
    }

    @Test fun loadedRepositoryListOffersFavoritesFilter() {
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)
            compose.waitUntil(5_000) {
                compose.onAllNodesWithContentDescription("Adicionar acme/Mobile aos favoritos").fetchSemanticsNodes().isNotEmpty()
            }
            if (pauseForMaestroPreviewIfRequested()) return

            compose
                .onNodeWithTag("my_repo_filters")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Recolhido"))
            compose.onNodeWithText("Favoritos").assertDoesNotExist()

            compose.onNodeWithTag("my_repo_filters").performClick()
            compose
                .onNodeWithTag("my_repo_filters")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expandido"))
            compose.onNodeWithText("Favoritos").assertIsDisplayed()
            assertEquals(1, api.requestCount.get())
        }
    }

    @Test fun favoriteToggleFiltersLoadedRepositoriesWithoutRemoteRequest() {
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)

            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").performClick()
            compose.onNodeWithContentDescription("Remover acme/Mobile dos favoritos").assertIsDisplayed()
            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithText("Favoritos").performClick()

            compose.onNodeWithText("acme/Mobile").assertIsDisplayed()
            compose.onNodeWithText("acme/docs").assertDoesNotExist()
            compose.onNodeWithText("acme/tools").assertDoesNotExist()
            assertEquals(1, api.requestCount.get())
        }
    }

    @Test fun favoritesStayIsolatedWhenTheConnectedAccountChanges() {
        RepositoryFixtureApi().use { api ->
            val accountLogin = mutableStateOf("fixture-user")
            showRepositories(api, accountLogin)
            awaitRepositories(api)
            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").performClick()
            compose.onNodeWithContentDescription("Remover acme/Mobile dos favoritos").assertIsDisplayed()

            compose.runOnIdle { accountLogin.value = "second-user" }
            compose.waitUntil(10_000) {
                api.requestCount.get() == 2 &&
                    compose.onAllNodesWithContentDescription("Adicionar acme/Mobile aos favoritos").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").assertIsDisplayed()

            compose.runOnIdle { accountLogin.value = "fixture-user" }
            compose.waitUntil(10_000) {
                api.requestCount.get() == 3 &&
                    compose.onAllNodesWithContentDescription("Remover acme/Mobile dos favoritos").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Remover acme/Mobile dos favoritos").assertIsDisplayed()
        }
    }

    @Test fun favoriteReadFailureDisablesControlsAndRetryRestoresThem() {
        favorites.failLoad = true
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)
            compose.onNodeWithText("Não foi possível carregar favoritos").assertIsDisplayed()
            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithText("Favoritos").assertIsNotEnabled()
            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").assertIsNotEnabled()

            favorites.failLoad = false
            compose.onNodeWithText("Tentar novamente").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Não foi possível carregar favoritos").fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").assertIsEnabled()
        }
    }

    @Test fun failedFavoriteWriteKeepsThePersistedStarState() {
        favorites.failWrite = true
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)
            awaitFavoriteButton()
            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Não foi possível salvar o favorito").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").assertIsDisplayed()
            compose.onNodeWithContentDescription("Remover acme/Mobile dos favoritos").assertDoesNotExist()
        }
    }

    @Test fun logoutIsDisabledWhileFavoriteIsBeingSaved() {
        favorites.writeGate = CompletableDeferred()
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)
            awaitFavoriteButton()
            compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").performClick()
            compose.onNodeWithText("Sair").assertIsNotEnabled()
            favorites.writeGate?.complete(Unit)
            compose.waitUntil(5_000) {
                runCatching {
                    compose.onNodeWithContentDescription("Remover acme/Mobile dos favoritos").assertIsDisplayed()
                }.isSuccess
            }
            compose.onNodeWithText("Sair").assertIsEnabled()
        }
    }

    @Test fun searchAndCombinedFiltersStayLocalAndCanBeCleared() {
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)

            compose.onNode(hasSetTextAction()).performTextInput("  MOBILE  ")
            compose.onNodeWithText("acme/Mobile").assertIsDisplayed()
            compose.onNodeWithText("acme/docs").assertDoesNotExist()
            assertEquals(1, api.requestCount.get())

            compose.onNodeWithContentDescription("Limpar busca").performClick()
            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithText("Públicos").performClick()
            compose.onNodeWithText("Markdown").performClick()
            compose.onNodeWithText("acme/docs").assertIsDisplayed()
            compose.onNodeWithText("acme/Mobile").assertDoesNotExist()
            compose.onNodeWithText("acme/tools").assertDoesNotExist()
            assertEquals(1, api.requestCount.get())

            compose.onNodeWithText("Todos").performClick()
            compose.onNodeWithText("acme/docs").assertIsDisplayed()
            compose.onNodeWithText("acme/tools").assertDoesNotExist()
            compose.onNodeWithText("acme/Mobile").assertDoesNotExist()

            compose.onNodeWithText("Todas as linguagens").performClick()
            assertRepositoryDisplayed("acme/docs")
            assertRepositoryDisplayed("acme/tools")
            assertRepositoryDisplayed("acme/Mobile")
            assertEquals(1, api.requestCount.get())

            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Públicos"))
            compose.onNodeWithText("Públicos").performClick()
            compose.onNodeWithText("acme/Mobile").assertDoesNotExist()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Limpar filtros"))
            compose.onNodeWithText("Limpar filtros").performClick()
            assertRepositoryDisplayed("acme/Mobile")
            assertRepositoryDisplayed("acme/docs")
            assertRepositoryDisplayed("acme/tools")
            assertEquals(1, api.requestCount.get())
        }
    }

    private fun assertRepositoryDisplayed(fullName: String) {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(fullName))
        compose.onNodeWithText(fullName).assertIsDisplayed()
    }

    @Test fun searchByLanguageAppliesToNextPageAndRefreshKeepsCriteria() {
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)
            if (pauseForMaestroPreviewIfRequested()) return
            compose.onNode(hasSetTextAction()).performTextInput("kOtLiN")
            compose.onNodeWithText("acme/Mobile").assertIsDisplayed()
            compose.onNodeWithText("acme/docs").assertDoesNotExist()
            assertEquals(1, api.requestCount.get())

            compose.onNodeWithText("Carregar mais").performClick()
            compose.waitUntil(10_000) {
                api.requestCount.get() == 2 &&
                    compose.onAllNodesWithText("acme/KotlinCLI").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("acme/KotlinCLI").assertIsDisplayed()
            compose.onNodeWithText("acme/docs").assertDoesNotExist()

            compose.onNodeWithContentDescription("Atualizar repositórios").performClick()
            compose.waitUntil(10_000) {
                api.requestCount.get() == 3 &&
                    compose.onAllNodesWithText("acme/Mobile").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("acme/Mobile").assertIsDisplayed()
            compose.onNodeWithText("acme/KotlinCLI").assertDoesNotExist()
            compose.onNodeWithText("acme/docs").assertDoesNotExist()
        }
    }

    @Test fun filteredEmptyStateIsDistinctAndCanBeCleared() {
        RepositoryFixtureApi().use { api ->
            showRepositories(api)
            awaitRepositories(api)
            compose.onNode(hasSetTextAction()).performTextInput("not-found")
            compose.onNodeWithText("Nenhum repositório corresponde aos critérios").assertIsDisplayed()
            compose.onNodeWithText("Os critérios consideram apenas os repositórios carregados.").assertIsDisplayed()
            compose.onNodeWithText("Nenhum repositório acessível").assertDoesNotExist()
            assertEquals(1, api.requestCount.get())

            compose.onNodeWithContentDescription("Limpar busca").performClick()
            compose.onNodeWithText("acme/Mobile").assertIsDisplayed()

            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithText("Favoritos").performClick()
            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithText("Filtros (1)").assertIsDisplayed()
            compose.onNodeWithText("Nenhum repositório corresponde aos critérios").assertIsDisplayed()
            compose.onNodeWithText("Limpar filtros").performClick()
            compose.onNodeWithText("acme/Mobile").assertIsDisplayed()
            compose.onNodeWithText("Filtros").assertIsDisplayed()
            assertEquals(1, api.requestCount.get())
        }
    }

    @Test fun defaultSortPrioritizesRecentPushWithNullsLastAndPreservesSortOnClear() {
        val now = java.time.Instant.now()
        val newest = now.minusSeconds(3600).toString()
        val older = now.minusSeconds(86400 * 30).toString()
        val page2Newest = now.minusSeconds(60).toString()
        val page1Json = """[
          {"id":1,"name":"NoDate","full_name":"acme/NoDate","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":5,"pushed_at":null,"updated_at":"$newest"},
          {"id":2,"name":"Older","full_name":"acme/Older","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":10,"pushed_at":"$older"},
          {"id":3,"name":"Newest","full_name":"acme/Newest","owner":{"login":"acme"},"private":true,"description":null,"language":"Kotlin","stargazers_count":1,"pushed_at":"$newest"}
        ]"""
        val page2Json = """[
          {"id":4,"name":"PageTwoFresh","full_name":"acme/PageTwoFresh","owner":{"login":"acme"},"private":false,"description":null,"language":"Java","stargazers_count":0,"pushed_at":"$page2Newest"}
        ]"""
        RepositoryFixtureApi(firstPageOverride = page1Json, nextPageOverride = page2Json).use { api ->
            showRepositories(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("acme/Newest").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("my_repo_sort").assertIsDisplayed()
            compose.onNodeWithText("Ordem: Push recente").assertIsDisplayed()
            compose.onNodeWithText("Ordem dos 3 repositórios carregados.").assertIsDisplayed()

            val newestTop = compose.onNodeWithTag("repo_card_3").getUnclippedBoundsInRoot().top
            val olderTop = compose.onNodeWithTag("repo_card_2").getUnclippedBoundsInRoot().top
            val noDateTop = compose.onNodeWithTag("repo_card_1").getUnclippedBoundsInRoot().top
            assert(newestTop < olderTop && olderTop < noDateTop) {
                "Expected Newest ($newestTop) < Older ($olderTop) < NoDate ($noDateTop)"
            }

            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithText("Privados").performClick()
            compose.onNodeWithText("Filtros (1)").assertIsDisplayed()
            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithText("Filtros (1)").assertIsDisplayed()
            compose.onNodeWithText("acme/Newest").assertIsDisplayed()
            compose.onNodeWithText("acme/Older").assertDoesNotExist()

            compose.onNodeWithTag("my_repo_sort").performClick()
            compose.onNodeWithText("Nome").performClick()
            compose.onNodeWithText("Ordem: Nome").assertIsDisplayed()

            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithTag("repo_grid_columns_2").performClick()
            compose.onNodeWithText("Limpar filtros").performClick()
            compose.onNodeWithText("Ordem: Nome").assertIsDisplayed()
            compose.onNodeWithText("Filtros").assertIsDisplayed()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Older").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Older").assertIsDisplayed()

            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("my_repo_sort"))
            compose.onNodeWithTag("my_repo_sort").performClick()
            compose.onNodeWithText("Push recente").performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Carregar mais"))
            compose.onNodeWithText("Carregar mais").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("PageTwoFresh").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Ordem dos 3 repositórios carregados.").assertDoesNotExist()
        }
    }

    @Test fun poorHealthCardsHighlightOnlyEmptyStaleAndAbandonedInLightTheme() {
        val now = java.time.Instant.now()
        val stalePush = now.minusSeconds(86400L * 220).toString()
        val abandonedPush = now.minusSeconds(86400L * 420).toString()
        val activePush = now.minusSeconds(86400L * 2).toString()
        val healthJson = """[
          {"id":11,"name":"EmptyRepo","full_name":"acme/EmptyRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":0,"archived":false,"pushed_at":"$activePush"},
          {"id":12,"name":"StaleRepo","full_name":"acme/StaleRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":false,"pushed_at":"$stalePush"},
          {"id":13,"name":"AbandonedRepo","full_name":"acme/AbandonedRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":false,"pushed_at":"$abandonedPush"},
          {"id":14,"name":"ArchivedRepo","full_name":"acme/ArchivedRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":true,"pushed_at":"$abandonedPush"},
          {"id":15,"name":"ActiveRepo","full_name":"acme/ActiveRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":false,"pushed_at":"$activePush"},
          {"id":16,"name":"UnknownRepo","full_name":"acme/UnknownRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":false,"pushed_at":null}
        ]"""
        RepositoryFixtureApi(firstPageOverride = healthJson, emptyCommits409 = true).use { api ->
            showRepositories(api, themeMode = AppThemeMode.LIGHT)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Vazio · sem arquivos").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("acme/ActiveRepo").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_card_11").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, true))
            compose.onNodeWithTag("repo_card_15").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, false))
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("repo_card_12"))
            compose.onNodeWithTag("repo_card_12").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, true))
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("repo_card_13"))
            compose.onNodeWithTag("repo_card_13").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, true))
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("repo_card_14"))
            compose.onNodeWithTag("repo_card_14").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, false))
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("repo_card_16"))
            compose.onNodeWithTag("repo_card_16").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, false))
        }
    }

    @Test fun poorHealthStatusesRenderInDarkThemeWithTwoAndThreeColumns() {
        val now = java.time.Instant.now()
        val stalePush = now.minusSeconds(86400L * 220).toString()
        val abandonedPush = now.minusSeconds(86400L * 420).toString()
        val activePush = now.minusSeconds(86400L * 2).toString()
        val healthJson = """[
          {"id":11,"name":"EmptyRepo","full_name":"acme/EmptyRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":0,"archived":false,"pushed_at":"$activePush"},
          {"id":12,"name":"StaleRepo","full_name":"acme/StaleRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":false,"pushed_at":"$stalePush"},
          {"id":13,"name":"AbandonedRepo","full_name":"acme/AbandonedRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":false,"pushed_at":"$abandonedPush"},
          {"id":14,"name":"ArchivedRepo","full_name":"acme/ArchivedRepo","owner":{"login":"acme"},"private":false,"description":null,"language":"Kotlin","stargazers_count":0,"size":10,"archived":true,"pushed_at":"$abandonedPush"}
        ]"""
        RepositoryFixtureApi(firstPageOverride = healthJson, emptyCommits409 = true).use { api ->
            showRepositories(api, themeMode = AppThemeMode.DARK)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Vazio · sem arquivos").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("acme/EmptyRepo").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("my_repo_filters").performClick()
            compose.onNodeWithTag("repo_grid_columns_2").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("EmptyRepo").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_card_11").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, true))
            compose.onNodeWithTag("repo_card_14").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, false))

            compose.onNodeWithTag("repo_grid_columns_3").performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("AbandonedRepo"))
            compose.onNodeWithText("AbandonedRepo").assertIsDisplayed()
            val bounds = compose.onNodeWithTag("repo_card_11").getUnclippedBoundsInRoot()
            assert(bounds.bottom - bounds.top >= 48.dp)
        }
    }

    @Test fun exploreModeDoesNotApplyPoorHealthRedBorder() {
        val abandonedPush =
            java.time.Instant
                .now()
                .minusSeconds(86400L * 420)
                .toString()
        val searchBody = """{"total_count":1,"items":[{"id":99,"name":"ExploreStale","full_name":"other/ExploreStale","owner":{"login":"other"},"private":false,"description":null,"language":"Kotlin","stargazers_count":5,"size":10,"archived":false,"pushed_at":"$abandonedPush"}]}"""
        RepositoryFixtureApi(searchOverride = searchBody).use { api ->
            showRepositories(api)
            awaitRepositories(api)
            compose.onNodeWithTag("global_search_mode_chip").performClick()
            compose.onNodeWithTag("global_search_input").performTextInput("ExploreStale")
            closeSoftKeyboard() // o teclado do emulador do CI esconde os resultados
            compose.onNodeWithTag("global_search_submit_button").performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodesWithTag("repo_grid_columns_1").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("repo_card_99"))
            compose.onNodeWithText("other/ExploreStale").assertIsDisplayed()
            compose.onNodeWithTag("repo_card_99").assert(SemanticsMatcher.expectValue(PoorHealthBorderKey, false))
        }
    }

    @Test fun exploreModeRefreshAndImeSearchReloadGlobalQueryWithoutReloadingMyRepositories() {
        val searchBody = """{"total_count":1,"items":[{"id":199,"name":"compose-samples","full_name":"android/compose-samples","owner":{"login":"android"},"private":false,"description":null,"language":"Kotlin","stargazers_count":21400}]}"""
        RepositoryFixtureApi(searchOverride = searchBody).use { api ->
            showRepositories(api)
            awaitRepositories(api)
            assertEquals(1, api.requestCount.get())

            compose.onNodeWithTag("global_search_mode_chip").performClick()
            compose.onNodeWithContentDescription("Atualizar busca no GitHub").assertIsDisplayed().assertIsEnabled()

            compose.onNodeWithTag("global_search_input").performTextInput("compose")
            compose.onNodeWithTag("global_search_input").performImeAction()
            compose.waitUntil(30_000) {
                api.searchRequestCount.get() == 1 &&
                    compose.onAllNodesWithTag("repo_card_199").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithContentDescription("Atualizar busca no GitHub").performClick()
            compose.waitUntil(30_000) {
                api.searchRequestCount.get() == 2
            }
            // Reloading Explore must not trigger a My Repositories reload.
            assertEquals(1, api.requestCount.get())
        }
    }

    @Test fun exploreModeRefreshIsDisabledWhenOffline() {
        RepositoryFixtureApi().use { api ->
            showRepositories(api, isOffline = true)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("global_search_mode_chip").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("global_search_mode_chip").performClick()
            compose.onNodeWithContentDescription("Atualizar busca no GitHub").assertIsNotEnabled()
        }
    }

    @Test fun threeColumnCardStacksMetadataAbove48dpFavoriteButton() {
        val searchBody = """{"total_count":1,"items":[{"id":299,"name":"compose-samples","full_name":"android/compose-samples","owner":{"login":"android"},"private":false,"description":null,"language":"Kotlin","stargazers_count":21400}]}"""
        RepositoryFixtureApi(searchOverride = searchBody).use { api ->
            showRepositories(api)
            awaitRepositories(api)
            compose.onNodeWithTag("global_search_mode_chip").performClick()
            compose.onNodeWithTag("global_search_input").performTextInput("compose")
            closeSoftKeyboard()
            compose.onNodeWithTag("global_search_submit_button").performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodesWithTag("repo_grid_columns_3").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("repo_grid_columns_3").performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasTestTag("repo_card_299"))

            val starsBounds = compose.onNodeWithText("★ 21400", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val languageBounds = compose.onNodeWithText("Kotlin", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val favoriteBounds =
                compose
                    .onNodeWithContentDescription("Adicionar android/compose-samples aos favoritos")
                    .getUnclippedBoundsInRoot()

            assert(favoriteBounds.right - favoriteBounds.left >= 48.dp)
            assert(favoriteBounds.bottom - favoriteBounds.top >= 48.dp)
            assert(starsBounds.bottom <= favoriteBounds.top)
            assert(languageBounds.bottom <= favoriteBounds.top)
        }
    }

    @Test fun recentRepositoriesUpdateReactivelyOnVisitAndClear() {
        val recentStore = InMemoryRecentRepositoriesStore()
        RepositoryFixtureApi().use { api ->
            showRepositories(api, recentStore = recentStore)
            awaitRepositories(api)
            compose.onNodeWithTag("recent_repositories_section").assertDoesNotExist()

            runBlocking {
                recentStore.recordVisit(
                    "fixture-user",
                    RecentRepositoryEntry(
                        id = 1L,
                        owner = "acme",
                        name = "Mobile",
                        fullName = "acme/Mobile",
                        isPrivate = true,
                    ),
                )
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("recent_repositories_section").fetchSemanticsNodes().isNotEmpty()
            }

            runBlocking {
                recentStore.clear("fixture-user")
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("recent_repositories_section").fetchSemanticsNodes().isEmpty()
            }
        }
    }

    private fun showRepositories(
        api: RepositoryFixtureApi,
        accountLogin: MutableState<String> = mutableStateOf("fixture-user"),
        themeMode: AppThemeMode = AppThemeMode.LIGHT,
        isOffline: Boolean = false,
        recentStore: RecentRepositoriesStore? = null,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val isolatedGrid =
            RepositoryGridPreferences(
                PreferenceDataStoreFactory.create {
                    File(context.cacheDir, "grid_test_${UUID.randomUUID()}.preferences_pb")
                },
            )
        val client = GitHubHttpClient(baseUrl = api.baseUrl)
        compose.setContent {
            val currentLogin = accountLogin.value
            val session =
                remember(currentLogin, isOffline) {
                    GitHubSession(
                        GitHubUser(currentLogin, "https://github.com/$currentLogin"),
                        SessionCredentials("instrumentation-fixture-token-$currentLogin"), // cada conta tem seu token
                        isOffline = isOffline,
                    )
                }
            ControleTheme(themeMode) {
                CompositionLocalProvider(LocalRecentRepositoriesStore provides recentStore) {
                    GitHubRepositoriesScreen(
                        modifier = Modifier,
                        client = client,
                        session = session,
                        sessionRestoring = false,
                        sessionStorageError = false,
                        sessionExpired = false,
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onAppearance = {},
                        favoritesStore = favorites,
                        gridPreferences = isolatedGrid,
                    )
                }
            }
        }
    }

    private fun awaitFavoriteButton() {
        // Os favoritos carregam depois da lista; antes disso o botão está desabilitado.
        compose.waitUntil(30_000) {
            runCatching {
                compose.onNodeWithContentDescription("Adicionar acme/Mobile aos favoritos").assertIsEnabled()
            }.isSuccess
        }
    }

    private fun awaitRepositories(api: RepositoryFixtureApi) {
        compose.waitUntil(10_000) {
            api.requestCount.get() == 1 &&
                compose.onAllNodesWithText("acme/Mobile").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun pauseForMaestroPreviewIfRequested(): Boolean {
        if (InstrumentationRegistry.getArguments().getString("maestroPreview") != "true") return false
        Thread.sleep(180_000)
        return true
    }

    private class RepositoryFixtureApi(
        private val firstPageOverride: String? = null,
        private val nextPageOverride: String? = null,
        private val searchOverride: String? = null,
        private val emptyCommits409: Boolean = false,
    ) : AutoCloseable {
        private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val baseUrl = URI.create("http://127.0.0.1:${server.localPort}/")
        val requestCount = AtomicInteger()
        val searchRequestCount = AtomicInteger()
        private val firstPageBody =
            (
                firstPageOverride ?: """[
          {"id":1,"name":"Mobile","full_name":"acme/Mobile","owner":{"login":"acme"},"private":true,"description":null,"language":"Kotlin","stargazers_count":0},
          {"id":2,"name":"docs","full_name":"acme/docs","owner":{"login":"acme"},"private":false,"description":null,"language":"Markdown","stargazers_count":0},
          {"id":3,"name":"tools","full_name":"acme/tools","owner":{"login":"acme"},"private":false,"description":null,"language":null,"stargazers_count":0}
        ]"""
            ).toByteArray(StandardCharsets.UTF_8)
        private val nextPageBody =
            (
                nextPageOverride ?: """[
          {"id":4,"name":"KotlinCLI","full_name":"acme/KotlinCLI","owner":{"login":"acme"},"private":false,"description":null,"language":"Java","stargazers_count":0}
        ]"""
            ).toByteArray(StandardCharsets.UTF_8)

        private val acceptThread =
            Thread {
                while (!server.isClosed) {
                    try {
                        server.accept().use { socket ->
                            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))
                            val requestLine = reader.readLine().orEmpty()
                            var line = reader.readLine()
                            while (!line.isNullOrEmpty()) line = reader.readLine()
                            if (emptyCommits409 && requestLine.contains("/commits")) {
                                val body = """{"message":"Git Repository is empty."}""".toByteArray(StandardCharsets.UTF_8)
                                val headers =
                                    (
                                        "HTTP/1.1 409 Conflict\r\n" +
                                            "Content-Type: application/json\r\n" +
                                            "Content-Length: ${body.size}\r\n" +
                                            "Connection: close\r\n\r\n"
                                    ).toByteArray(StandardCharsets.UTF_8)
                                socket.getOutputStream().apply {
                                    write(headers)
                                    write(body)
                                    flush()
                                }
                                return@use
                            }
                            if (requestLine.startsWith("POST /graphql")) {
                                // Resumo opcional de PRs: responde vazio sem contar como requisição de repositórios.
                                val body = """{"data":{}}""".toByteArray(StandardCharsets.UTF_8)
                                val headers =
                                    (
                                        "HTTP/1.1 200 OK\r\n" +
                                            "Content-Type: application/json\r\n" +
                                            "Content-Length: ${body.size}\r\n" +
                                            "Connection: close\r\n\r\n"
                                    ).toByteArray(StandardCharsets.UTF_8)
                                socket.getOutputStream().apply {
                                    write(headers)
                                    write(body)
                                    flush()
                                }
                                return@use
                            }
                            if (searchOverride != null && requestLine.contains("/search/repositories")) {
                                searchRequestCount.incrementAndGet()
                                val body = searchOverride.toByteArray(StandardCharsets.UTF_8)
                                val headers =
                                    (
                                        "HTTP/1.1 200 OK\r\n" +
                                            "Content-Type: application/json\r\n" +
                                            "Content-Length: ${body.size}\r\n" +
                                            "Connection: close\r\n\r\n"
                                    ).toByteArray(StandardCharsets.UTF_8)
                                socket.getOutputStream().apply {
                                    write(headers)
                                    write(body)
                                    flush()
                                }
                                return@use
                            }
                            requestCount.incrementAndGet()
                            val isNextPage = requestLine.contains("page=2")
                            val body = if (isNextPage) nextPageBody else firstPageBody
                            val linkHeader = if (isNextPage) "" else "Link: </user/repos?page=2>; rel=\"next\"\r\n"
                            val headers =
                                (
                                    "HTTP/1.1 200 OK\r\n" +
                                        "Content-Type: application/json\r\n" +
                                        linkHeader +
                                        "Content-Length: ${body.size}\r\n" +
                                        "Connection: close\r\n\r\n"
                                ).toByteArray(StandardCharsets.UTF_8)
                            socket.getOutputStream().apply {
                                write(headers)
                                write(body)
                                flush()
                            }
                        }
                    } catch (_: java.net.SocketException) {
                    }
                }
            }.apply {
                name = "repository-filter-fixture"
                isDaemon = true
                start()
            }

        override fun close() {
            server.close()
            acceptThread.join(1_000)
        }
    }

    private class MemoryRepositoryFavoritesStore : RepositoryFavoritesStore {
        private val byAccount = mutableMapOf<String, Set<Long>>()
        var failLoad = false
        var failWrite = false
        var failClear = false
        var writeGate: CompletableDeferred<Unit>? = null

        override suspend fun load(accountLogin: String): Set<Long> {
            if (failLoad) throw IOException("fixture read failure")
            return byAccount[accountLogin.lowercase(Locale.ROOT)].orEmpty()
        }

        override suspend fun setFavorite(
            accountLogin: String,
            repositoryId: Long,
            favorite: Boolean,
        ): Set<Long> {
            if (failWrite) throw IOException("fixture write failure")
            writeGate?.await()
            val key = accountLogin.lowercase(Locale.ROOT)
            val updated =
                byAccount[key]
                    .orEmpty()
                    .toMutableSet()
                    .apply {
                        if (favorite) add(repositoryId) else remove(repositoryId)
                    }.toSet()
            byAccount[key] = updated
            return updated
        }

        override suspend fun clear(accountLogin: String) {
            if (failClear) throw IOException("fixture clear failure")
            byAccount.remove(accountLogin.lowercase(Locale.ROOT))
        }
    }
}
