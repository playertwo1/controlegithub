package com.playertwo.controlegithub

import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.BufferedReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GitHubNotificationsScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun forbiddenOAuthIsExplicitAndNeverRendersEmptyState() {
        NotificationsScreenApi(initialStatus = 403, notificationsJson = "{}").use { api ->
            var sessionExpired = false
            showNotifications(api, onSessionExpired = { sessionExpired = true })

            compose.waitUntil(10_000) {
                api.requests.isNotEmpty() &&
                    compose
                        .onAllNodesWithText("O GitHub não aceitou o acesso OAuth às notificações.")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
            }

            compose.onNodeWithText("Nenhuma notificação.").assertDoesNotExist()
            assertEquals(1, api.requests.size)
            assertEquals(false, sessionExpired)
        }
    }

    @Test
    fun emptyStateAppearsOnlyAfterAValidSuccessfulResponse() {
        NotificationsScreenApi(notificationsJson = "[]").use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                api.requests.isNotEmpty() &&
                    compose.onAllNodesWithText("Nenhuma notificação.").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(api.requests.single().startsWith("GET /notifications?all=true&per_page=50"))
        }
    }

    @Test
    fun alertOpensIssueOutsideFirstPageAndGroupedAlertReturnsToInbox() {
        val threadPath = "/notifications/threads/thread-1"
        NotificationsScreenApi(
            notificationsJson = "[]",
            originResponses = mapOf(threadPath to NOTIFICATION.trim().removeSurrounding("[", "]")),
        ).use { api ->
            var alert by mutableStateOf<Intent?>(
                Intent(LocalNotificationManager.OPEN_ALERT).apply {
                    putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-1")
                },
            )
            val restoration = StateRestorationTester(compose)
            restoration.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        favoritesStore =
                            DataStoreRepositoryFavoritesStore(
                                InstrumentationRegistry.getInstrumentation().targetContext,
                            ),
                        favoriteOperations = kotlinx.coroutines.sync.Mutex(),
                        favoriteCleanupError = false,
                        apiClient = androidx.compose.runtime.remember { GitHubHttpClient(api.baseUri) },
                        session = androidx.compose.runtime.remember { notificationFixtureSession() },
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                        alertIntent = alert,
                        onAlertConsumed = { alert = null },
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture actual issue").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(api.requests.any { it.startsWith("GET $threadPath ") })
            assertTrue(api.requests.none { it.startsWith("PATCH ") })
            restoration.emulateSavedInstanceStateRestore()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture actual issue").fetchSemanticsNodes().isNotEmpty()
            }
            compose.runOnIdle { alert = Intent(LocalNotificationManager.OPEN_ALERT) }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Nenhuma notificação.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Fixture actual issue").assertDoesNotExist()
        }
    }

    @Test
    fun missingAlertOpensInboxWithWarningAndDoesNotMarkRead() {
        NotificationsScreenApi(notificationsJson = "[]").use { api ->
            val alertIntent =
                Intent(LocalNotificationManager.OPEN_ALERT).apply {
                    putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-missing")
                }
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubNotificationsScreen(
                        modifier = Modifier,
                        client = androidx.compose.runtime.remember { GitHubHttpClient(api.baseUri) },
                        session = androidx.compose.runtime.remember { notificationFixtureSession() },
                        sessionRestoring = false,
                        onSessionExpired = {},
                        onAppearance = {},
                        alertIntent = alertIntent,
                        onAlertConsumed = {},
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Não foi possível abrir este aviso.").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Nenhuma notificação.").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(api.requests.any { it.startsWith("GET /notifications/threads/thread-missing ") })
            assertTrue(api.requests.none { it.startsWith("PATCH ") })
        }
    }

    @Test
    fun opensOriginAndBackReturnsToNotificationAndPreservesFilters() {
        NotificationsScreenApi(notificationsJson = NOTIFICATION).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                api.requests.isNotEmpty() &&
                    compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Todas").performClick()
            compose.onNodeWithText("Issue").performClick()
            compose.onNodeWithText("Todas").assertIsSelected()
            compose.onNodeWithText("Issue").assertIsSelected()
            compose.onNodeWithText("Fixture notification").performClick()

            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18 ") } &&
                    api.requests.any { it.startsWith("PATCH /notifications/threads/thread-1") } &&
                    compose.onAllNodesWithText("Fixture actual issue").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar às issues").performClick()

            compose.onNodeWithText("Fixture notification").assertIsDisplayed()
            compose.onNodeWithText("Todas").assertIsSelected()
            compose.onNodeWithText("Issue").assertIsSelected()
            assertTrue(api.requests.any { it.startsWith("GET /repos/fixture-owner/fixture-repo/issues/18/comments") })
        }
    }

    @Test
    fun markingNotificationAsReadSendsPatchAndUpdatesLocalStateToRead() {
        NotificationsScreenApi(notificationsJson = NOTIFICATION).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                api.requests.isNotEmpty() &&
                    compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Não lidas").performClick()
            compose.onNodeWithTag("notification-card-more-thread-1").performClick()
            compose.onNodeWithTag("notification-card-details-thread-1").performClick()

            compose.onNodeWithText("Não lida · Atribuída a você").assertIsDisplayed()
            compose.onNodeWithText("Marcar como lida").assertIsDisplayed()
            compose.onNodeWithText("Marcar como lida").performClick()

            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("PATCH /notifications/threads/thread-1") } &&
                    compose.onAllNodesWithText("Lida · Atribuída a você").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Marcar como lida").assertDoesNotExist()
            compose.onNodeWithContentDescription("Voltar aos avisos").performClick()
            compose.onNodeWithText("Nenhuma notificação encontrada com estes filtros.").assertIsDisplayed()
        }
    }

    @Test
    fun markingNotificationAsReadFailurePreservesUnreadAndDisplaysErrorMessage() {
        NotificationsScreenApi(notificationsJson = NOTIFICATION, patchStatus = 500).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                api.requests.isNotEmpty() &&
                    compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notification-card-more-thread-1").performClick()
            compose.onNodeWithTag("notification-card-details-thread-1").performClick()
            compose.onNodeWithText("Não lida · Atribuída a você").assertIsDisplayed()
            compose.onNodeWithText("Marcar como lida").performClick()

            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("PATCH /notifications/threads/thread-1") } &&
                    compose.onAllNodesWithText(GitHubHttpError.SERVER.userMessage).fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Não lida · Atribuída a você").assertIsDisplayed()
            compose.onNodeWithText("Marcar como lida").assertIsDisplayed()
        }
    }

    @Test
    fun markingNotificationAsReadWith304UpdatesLocalStateToRead() {
        NotificationsScreenApi(notificationsJson = NOTIFICATION, patchStatus = 304).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                api.requests.isNotEmpty() &&
                    compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notification-card-more-thread-1").performClick()
            compose.onNodeWithTag("notification-card-details-thread-1").performClick()
            compose.onNodeWithText("Marcar como lida").performClick()

            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("PATCH /notifications/threads/thread-1") } &&
                    compose.onAllNodesWithText("Lida · Atribuída a você").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Marcar como lida").assertDoesNotExist()
        }
    }

    @Test
    fun markingNotificationAsReadWith401PreservesUnreadAndNotifiesSessionExpiry() {
        NotificationsScreenApi(notificationsJson = NOTIFICATION, patchStatus = 401).use { api ->
            var sessionExpired = false
            showNotifications(api, onSessionExpired = { sessionExpired = true })
            compose.waitUntil(10_000) {
                api.requests.isNotEmpty() &&
                    compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notification-card-more-thread-1").performClick()
            compose.onNodeWithTag("notification-card-details-thread-1").performClick()
            compose.onNodeWithText("Marcar como lida").performClick()

            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("PATCH /notifications/threads/thread-1") } &&
                    compose.onAllNodesWithText(GitHubHttpError.UNAUTHORIZED.userMessage).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Não lida · Atribuída a você").assertIsDisplayed()
            assertTrue(sessionExpired)
        }
    }

    @Test
    fun releaseNotificationOpensSelectedRepositoryAndPreservesInbox() {
        NotificationsScreenApi(
            notificationsJson = releaseNotification(),
            originResponses = otherRepoResponses(),
        ).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture release notice").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasText("Outro") and isSelectable()).performScrollTo().performClick()
            compose.onNode(hasText("Outro") and isSelectable()).assertIsSelected()
            compose.onNodeWithText("Fixture release notice").performClick()

            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("GET /repos/other-owner/other-repo ") } &&
                    compose
                        .onAllNodesWithText("Fixture readme", useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .isNotEmpty()
            }
            compose.onNodeWithText("other-owner/other-repo").assertIsDisplayed()
            compose.onNodeWithContentDescription("Voltar à notificação").assertIsDisplayed()
            compose.onNodeWithContentDescription("Voltar aos repositórios").assertDoesNotExist()
            assertTrue(api.requests.none { it.contains("captured/name") })

            compose.onNodeWithTag("code_browser_button").performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("GET /repos/other-owner/other-repo/contents?ref=main") } &&
                    compose.onAllNodesWithText("Esta pasta está vazia.").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar").performClick()

            compose.onNodeWithText("GitHub Actions", useUnmergedTree = true).performScrollTo().performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("GET /repos/other-owner/other-repo/actions/workflows?per_page=50") } &&
                    compose
                        .onAllNodesWithText("Este repositório não tem workflows do GitHub Actions.")
                        .fetchSemanticsNodes()
                        .isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar").performClick()

            compose.onNodeWithText("Nova issue", useUnmergedTree = true).performScrollTo().performClick()
            compose.onNodeWithText("Criar issue").assertIsDisplayed()
            compose.onNodeWithContentDescription("Cancelar criação de issue").performClick()

            compose.onNodeWithText("Releases e APKs", useUnmergedTree = true).performScrollTo().performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("nenhum APK", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(api.requests.any { it.contains("/repos/other-owner/other-repo/releases?") })
            compose.onNodeWithText("nenhum APK", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("other-owner/other-repo").assertIsDisplayed()
            compose.onNodeWithContentDescription("Voltar").performClick()
            compose.onNodeWithContentDescription("Voltar à notificação").performClick()

            compose.onNodeWithText("Fixture release notice").assertIsDisplayed()
            compose.onNode(hasText("Outro") and isSelectable()).assertIsSelected()
            assertEquals(1, api.requests.count { it.startsWith("GET /notifications") })
        }
    }

    @Test
    fun inaccessibleRepositoryStaysExplicit() {
        NotificationsScreenApi(notificationsJson = releaseNotification(), repositoryStatus = 403).use { api ->
            showNotifications(api)
            openReleaseOrigin()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(GitHubHttpError.FORBIDDEN.userMessage).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Nenhuma notificação.").assertDoesNotExist()
            compose.onNodeWithText("Sem descrição").assertDoesNotExist()
            compose.onNodeWithText("Público").assertDoesNotExist()
        }
    }

    @Test
    fun networkFailureStaysExplicit() {
        NotificationsScreenApi(notificationsJson = releaseNotification(), dropRepository = true).use { api ->
            showNotifications(api)
            openReleaseOrigin()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText(GitHubHttpError.NETWORK.userMessage).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Nenhuma notificação.").assertDoesNotExist()
            compose.onNodeWithText("Sem descrição").assertDoesNotExist()
        }
    }

    @Test
    fun loadedPagesAndScrollSurviveReturnFromRepository() {
        NotificationsScreenApi(
            notificationsJson = notificationPage(1, 3),
            secondPageJson = notificationPage(4, 18),
        ).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Aviso 01").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(hasText("Outro") and isSelectable()).performScrollTo().performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Carregar mais notificações"))
            compose.onNodeWithText("Carregar mais notificações").performClick()
            compose.waitUntil(10_000) {
                runCatching {
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Aviso 04"))
                    true
                }.getOrDefault(false)
            }
            compose.onNodeWithText("Aviso 04").assertIsDisplayed()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Aviso 18"))
            compose.onNodeWithText("Aviso 18").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithContentDescription("Voltar à notificação").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar à notificação").performClick()

            compose.onNodeWithText("Aviso 18").assertIsDisplayed()
            compose.onNodeWithText("Aviso 01").assertDoesNotExist()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Outro") and isSelectable())
            compose.onNode(hasText("Outro") and isSelectable()).assertIsSelected()
            assertEquals(2, api.requests.count { it.startsWith("GET /notifications") })
        }
    }

    @Test
    fun releaseFromNotificationReachesManualApkInstall() {
        val assetId = 250251L
        val workName = releaseAssetWorkName(42, assetId)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(workName).result.get()
        try {
            NotificationsScreenApi(
                notificationsJson = releaseNotification(),
                originResponses = otherRepoResponses(assetId),
            ).use { api ->
                showNotifications(api)
                openReleaseOrigin()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Releases e APKs", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Releases e APKs", useUnmergedTree = true).performScrollTo().performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("1 APK disponível").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Com APK").performClick()
                compose.onNodeWithText("app-release.apk").performScrollTo().assertIsDisplayed()
                compose.onNodeWithText("Baixar").assertIsDisplayed()
                compose.onNodeWithText("Instalar").assertDoesNotExist()
                compose.onNodeWithText("Permitir instalação manual").assertDoesNotExist()

                compose.waitForIdle()
                val preparing =
                    OneTimeWorkRequestBuilder<CompletedReleaseDownloadWorkerForUiTest>()
                        .setInitialDelay(10, TimeUnit.MINUTES)
                        .build()
                manager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, preparing).result.get()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Preparando download…").fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Cancelar").assertIsDisplayed()
                compose.onNodeWithText("Instalar").assertDoesNotExist()
                compose.waitForIdle()
                manager.cancelUniqueWork(workName).result.get()

                val done =
                    OneTimeWorkRequestBuilder<CompletedReleaseDownloadWorkerForUiTest>()
                        .setInputData(
                            workDataOf(
                                ReleaseDownloadKeys.OUTPUT_URI to "content://media/external/downloads/1",
                                ReleaseDownloadKeys.HASH_STATUS to "verified",
                                ReleaseDownloadKeys.HASH_SOURCE to "GitHub",
                            ),
                        ).build()
                manager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, done).result.get()
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithText("Instalar").fetchSemanticsNodes().isNotEmpty()
                }
                compose.waitForIdle()
                compose.onNodeWithText("SHA-256 confere (GitHub)", substring = true).assertIsDisplayed()
                assertTrue(
                    "O teste requer permissão de instalação manual negada no AVD",
                    !context.packageManager.canRequestPackageInstalls(),
                )
                compose.onNodeWithText("Instalar").performClick()
                compose.onNodeWithText("Permitir instalação manual").assertIsDisplayed()
                compose.onNodeWithText("Cancelar").performClick()
                compose.onNodeWithText("Permitir instalação manual").assertDoesNotExist()
                compose.onNodeWithText("Instalar").assertIsDisplayed()
            }
        } finally {
            manager.cancelUniqueWork(workName)
        }
    }

    @Test
    fun notificationCardDirectActionsOpenRepositoryAndReleasesForAnyNotice() {
        NotificationsScreenApi(
            notificationsJson = """
                [{"id":"thread-issue","unread":true,"reason":"assign","updated_at":"2026-10-01T12:00:00Z",
                  "subject":{"title":"Issue notice with repo","type":"Issue","url":"https://api.github.com/repos/other-owner/other-repo/issues/18"},
                  "repository":{"id":42,"full_name":"other-owner/other-repo"}}]
            """,
            originResponses = otherRepoResponses(),
        ).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Issue notice with repo").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("notification-card-more-thread-issue").performClick()
            compose.onNodeWithTag("notification-card-open-repo-thread-issue").performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("GET /repos/other-owner/other-repo ") } &&
                    compose
                        .onAllNodesWithText("Fixture readme", useUnmergedTree = true)
                        .fetchSemanticsNodes()
                        .isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar à notificação").performClick()
            compose.onNodeWithText("Issue notice with repo").assertIsDisplayed()

            compose.onNodeWithTag("notification-card-more-thread-issue").performClick()
            compose.onNodeWithTag("notification-card-open-releases-thread-issue").performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.contains("/repos/other-owner/other-repo/releases?") } &&
                    compose.onAllNodesWithText("1 APK disponível").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithContentDescription("Voltar").performClick()
            compose.onNodeWithContentDescription("Voltar à notificação").performClick()
            compose.onNodeWithText("Issue notice with repo").assertIsDisplayed()
        }
    }

    @Test
    fun alertOpensExactOlderReleaseOnColdStartAndWhenAppIsAlreadyOpen() {
        val oldThread = """{"id":"thread-rel-old","unread":true,"reason":"subscribed","updated_at":"2026-10-01T12:00:00Z","subject":{"title":"Release v0","type":"Release","url":"https://api.github.com/repos/other-owner/other-repo/releases/8"},"repository":{"id":42,"full_name":"other-owner/other-repo"}}"""
        val newThread = """{"id":"thread-rel-new","unread":true,"reason":"subscribed","updated_at":"2026-10-18T12:00:00Z","subject":{"title":"Release v1","type":"Release","url":"https://api.github.com/repos/other-owner/other-repo/releases/9"},"repository":{"id":42,"full_name":"other-owner/other-repo"}}"""
        val responses =
            otherRepoResponses() +
                mapOf(
                    "/notifications/threads/thread-rel-old" to oldThread,
                    "/notifications/threads/thread-rel-new" to newThread,
                )
        NotificationsScreenApi(
            notificationsJson = "[$oldThread,$newThread]",
            originResponses = responses,
        ).use { api ->
            var alert by mutableStateOf<Intent?>(
                Intent(LocalNotificationManager.OPEN_ALERT).apply {
                    putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-rel-old")
                },
            )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    ControleApp(
                        themeMode = AppThemeMode.LIGHT,
                        preferenceError = false,
                        favoritesStore =
                            DataStoreRepositoryFavoritesStore(
                                InstrumentationRegistry.getInstrumentation().targetContext,
                            ),
                        favoriteOperations = kotlinx.coroutines.sync.Mutex(),
                        favoriteCleanupError = false,
                        apiClient = androidx.compose.runtime.remember { GitHubHttpClient(api.baseUri) },
                        session = androidx.compose.runtime.remember { notificationFixtureSession() },
                        sessionRestoring = false,
                        sessionRetry = false,
                        sessionStorageError = false,
                        onRetrySession = {},
                        onRetrySessionCleanup = {},
                        onConnected = { true },
                        onSessionExpired = {},
                        onLogout = {},
                        onThemeModeChange = {},
                        alertIntent = alert,
                        onAlertConsumed = { alert = null },
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("notes.txt", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Sem pacote").assertIsDisplayed()
            compose.onNodeWithText("app-release.apk").assertDoesNotExist()
            assertTrue(api.requests.none { it.startsWith("PATCH ") })

            compose.runOnIdle {
                alert =
                    Intent(LocalNotificationManager.OPEN_ALERT).apply {
                        putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-rel-new")
                    }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("app-release.apk", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Com APK").assertIsDisplayed()
            compose.onNodeWithText("notes.txt").assertDoesNotExist()
            assertTrue(api.requests.none { it.startsWith("PATCH ") })

            compose.onNodeWithContentDescription("Voltar").performClick()
            compose.onNodeWithText("Sem pacote").assertIsDisplayed()
            compose.onNodeWithContentDescription("Voltar").performClick()
            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithTag("notification-card-more-thread-rel-old")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose
                .onNodeWithTag("notification-card-more-thread-rel-old")
                .performScrollTo()
                .performClick()
            compose
                .onNodeWithTag("notification-card-open-releases-thread-rel-old")
                .performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Sem pacote").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("app-release.apk").assertDoesNotExist()
        }
    }

    @Test
    fun alertFindsExactReleaseOnSecondReleasesPage() {
        val thread = """{"id":"thread-rel-p2","unread":true,"reason":"subscribed","updated_at":"2026-10-01T12:00:00Z","subject":{"title":"Release v0","type":"Release","url":"https://api.github.com/repos/other-owner/other-repo/releases/8"},"repository":{"id":42,"full_name":"other-owner/other-repo"}}"""
        val page1 = """[{"id":9,"tag_name":"v1","name":"Com APK","draft":false,"prerelease":false,"published_at":"2026-10-18T00:00:00Z","assets":[{"id":250251,"name":"app-release.apk","size":128,"download_count":1,"content_type":"application/vnd.android.package-archive","browser_download_url":"https://github.com/other-owner/other-repo/releases/download/v1/app-release.apk"}]}]"""
        val singleRelease = """{"id":8,"tag_name":"v0","name":"Sem pacote","draft":false,"prerelease":false,"published_at":"2026-10-01T00:00:00Z","assets":[{"id":3,"name":"notes.txt","size":12,"download_count":0,"content_type":"text/plain"}]}"""
        val page2 = "[$singleRelease]"
        val responses =
            otherRepoResponses() +
                mapOf(
                    "/notifications/threads/thread-rel-p2" to thread,
                    "/repos/other-owner/other-repo/releases?per_page=30" to page1,
                    "/repos/other-owner/other-repo/releases/8" to singleRelease,
                    "/repos/other-owner/other-repo/releases?per_page=30&page=2" to page2,
                )
        NotificationsScreenApi(
            notificationsJson = "[$thread]",
            originResponses = responses,
            nextReleasePagePath = "/repos/other-owner/other-repo/releases?per_page=30&page=2",
        ).use { api ->
            val alertIntent =
                Intent(LocalNotificationManager.OPEN_ALERT).apply {
                    putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-rel-p2")
                }
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubNotificationsScreen(
                        modifier = Modifier,
                        client = androidx.compose.runtime.remember { GitHubHttpClient(api.baseUri) },
                        session = androidx.compose.runtime.remember { notificationFixtureSession() },
                        sessionRestoring = false,
                        onSessionExpired = {},
                        onAppearance = {},
                        alertIntent = alertIntent,
                        onAlertConsumed = {},
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("notes.txt", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Sem pacote").assertIsDisplayed()
            assertTrue(api.requests.any { it.contains("/repos/other-owner/other-repo/releases/8") })
            assertTrue(api.requests.none { it.contains("/repos/other-owner/other-repo/releases?per_page=30&page=2") })

            compose.onNodeWithContentDescription("Voltar").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Carregar mais").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, compose.onAllNodesWithText("Sem pacote").fetchSemanticsNodes().size)
            compose.onNodeWithText("Com APK").assertIsDisplayed()

            compose.onNodeWithText("Carregar mais").performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.contains("/repos/other-owner/other-repo/releases?per_page=30&page=2") }
            }
            compose.waitForIdle()
            assertEquals(1, compose.onAllNodesWithText("Sem pacote").fetchSemanticsNodes().size)
        }
    }

    @Test
    fun releaseAlertMissingIdAndDivergentRepoFallBackExplicitlyWithoutLatest() {
        val missingIdThread = """{"id":"thread-missing-rel","unread":true,"reason":"subscribed","updated_at":"2026-10-01T12:00:00Z","subject":{"title":"Release sem id","type":"Release","url":null},"repository":{"id":42,"full_name":"other-owner/other-repo"}}"""
        val divergentThread = """{"id":"thread-div-rel","unread":true,"reason":"subscribed","updated_at":"2026-10-01T12:00:00Z","subject":{"title":"Release divergente","type":"Release","url":"https://api.github.com/repos/captured/name/releases/9"},"repository":{"id":42,"full_name":"other-owner/other-repo"}}"""
        val responses =
            otherRepoResponses() +
                mapOf(
                    "/notifications/threads/thread-missing-rel" to missingIdThread,
                    "/notifications/threads/thread-div-rel" to divergentThread,
                )
        NotificationsScreenApi(
            notificationsJson = "[$missingIdThread,$divergentThread]",
            originResponses = responses,
        ).use { api ->
            var alert by mutableStateOf<Intent?>(
                Intent(LocalNotificationManager.OPEN_ALERT).apply {
                    putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-missing-rel")
                },
            )
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubNotificationsScreen(
                        modifier = Modifier,
                        client = androidx.compose.runtime.remember { GitHubHttpClient(api.baseUri) },
                        session = androidx.compose.runtime.remember { notificationFixtureSession() },
                        sessionRestoring = false,
                        onSessionExpired = {},
                        onAppearance = {},
                        alertIntent = alert,
                        onAlertConsumed = { alert = null },
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("release-target-fallback").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Com APK").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("app-release.apk").assertDoesNotExist()

            compose.runOnIdle {
                alert =
                    Intent(LocalNotificationManager.OPEN_ALERT).apply {
                        putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-div-rel")
                    }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("outro repositório", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("app-release.apk").assertDoesNotExist()
            assertTrue(api.requests.none { it.contains("captured/name") })
        }
    }

    @Test
    fun releaseAlertOfflineUsesCacheWhenPresent() {
        val threadJson = """{"id":"thread-rel-cache","unread":true,"reason":"subscribed","updated_at":"2026-10-01T12:00:00Z","subject":{"title":"Release v0","type":"Release","url":"https://api.github.com/repos/other-owner/other-repo/releases/8"},"repository":{"id":42,"full_name":"other-owner/other-repo"}}"""
        val repo = GitHubRepository(42L, "other-repo", "other-owner/other-repo", "other-owner", false, null, null, 0)
        val populatedCache =
            MemoryCacheStoreForNotificationsTest().apply {
                put("fixture-user", "/notifications/threads/thread-rel-cache", threadJson)
                put("fixture-user", GitHubReleasePager.firstPagePath(repo), otherRepoResponses()["/repos/other-owner/other-repo/releases?per_page=30"]!!)
            }
        NotificationsScreenApi(
            notificationsJson = "[]",
            dropRepository = true,
            dropAllRequests = true,
        ).use { api ->
            val alertIntent =
                Intent(LocalNotificationManager.OPEN_ALERT).apply {
                    putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-rel-cache")
                }
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubNotificationsScreen(
                        modifier = Modifier,
                        client = androidx.compose.runtime.remember { GitHubHttpClient(api.baseUri) },
                        session = androidx.compose.runtime.remember { notificationFixtureSession() },
                        sessionRestoring = false,
                        cacheStore = populatedCache,
                        onSessionExpired = {},
                        onAppearance = {},
                        alertIntent = alertIntent,
                        onAlertConsumed = {},
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("notes.txt", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Sem pacote").assertIsDisplayed()
        }
    }

    @Test
    fun releaseAlertOfflineFallsBackExplicitlyWhenAbsent() {
        val threadJson = """{"id":"thread-rel-cache","unread":true,"reason":"subscribed","updated_at":"2026-10-01T12:00:00Z","subject":{"title":"Release v0","type":"Release","url":"https://api.github.com/repos/other-owner/other-repo/releases/8"},"repository":{"id":42,"full_name":"other-owner/other-repo"}}"""
        val noReleaseCache =
            MemoryCacheStoreForNotificationsTest().apply {
                put("fixture-user", "/notifications/threads/thread-rel-cache", threadJson)
            }
        NotificationsScreenApi(
            notificationsJson = "[]",
            dropAllRequests = true,
        ).use { api ->
            val alertIntent =
                Intent(LocalNotificationManager.OPEN_ALERT).apply {
                    putExtra(LocalNotificationManager.EXTRA_THREAD_ID, "thread-rel-cache")
                }
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubNotificationsScreen(
                        modifier = Modifier,
                        client = androidx.compose.runtime.remember { GitHubHttpClient(api.baseUri) },
                        session = androidx.compose.runtime.remember { notificationFixtureSession() },
                        sessionRestoring = false,
                        cacheStore = noReleaseCache,
                        onSessionExpired = {},
                        onAppearance = {},
                        alertIntent = alertIntent,
                        onAlertConsumed = {},
                    )
                }
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("release-target-fallback").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("offline", substring = true).assertIsDisplayed()
            compose.onNodeWithText("app-release.apk").assertDoesNotExist()
        }
    }

    @Test
    fun reasonFilterChipsFilterNotificationsByReason() {
        val mixedJson =
            """
            [
              {"id":"t-review","unread":true,"reason":"review_requested","updated_at":"2026-10-01T12:00:00Z",
               "subject":{"title":"PR review needed","type":"PullRequest","url":"https://api.github.com/repos/fixture-owner/fixture-repo/pulls/5"},
               "repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}},
              {"id":"t-mention","unread":true,"reason":"mention","updated_at":"2026-10-01T11:00:00Z",
               "subject":{"title":"Mentioned in issue","type":"Issue","url":"https://api.github.com/repos/fixture-owner/fixture-repo/issues/6"},
               "repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}}
            ]
            """
        NotificationsScreenApi(notificationsJson = mixedJson).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("PR review needed").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Mentioned in issue").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNode(hasText("Revisão solicitada") and isSelectable()).performScrollTo().performClick()
            compose.onNodeWithText("PR review needed").assertIsDisplayed()
            compose.onNodeWithText("Mentioned in issue").assertDoesNotExist()

            compose.onNode(hasText("Menções") and isSelectable()).performScrollTo().performClick()
            compose.onNodeWithText("Mentioned in issue").assertIsDisplayed()
            compose.onNodeWithText("PR review needed").assertDoesNotExist()
        }
    }

    @Test
    fun inlineDoneAndMuteActionsRemoveCardAndRollbackOnFailure() {
        val twoItems =
            """
            [
              {"id":"t-done","unread":true,"reason":"ci_activity","updated_at":"2026-10-01T12:00:00Z",
               "subject":{"title":"CI finished","type":"CheckSuite","url":null},
               "repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}},
              {"id":"t-mute","unread":true,"reason":"comment","updated_at":"2026-10-01T11:00:00Z",
               "subject":{"title":"Noisy thread","type":"Issue","url":"https://api.github.com/repos/fixture-owner/fixture-repo/issues/9"},
               "repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}}
            ]
            """
        NotificationsScreenApi(notificationsJson = twoItems, deleteStatus = 204, muteStatus = 500).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI finished").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("notification-card-done-t-done").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("DELETE /notifications/threads/t-done") } &&
                    compose.onAllNodesWithText("CI finished").fetchSemanticsNodes().isEmpty()
            }

            compose.onNodeWithTag("notification-card-mute-t-mute").performScrollTo().performClick()
            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("PUT /notifications/threads/t-mute/subscription") } &&
                    compose.onAllNodesWithTag("notifications-triage-error").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Noisy thread").assertIsDisplayed()
        }
    }

    @Test
    fun markAllNotificationsAsReadConfirmsSendsPutAndInvalidatesCache() {
        val cache =
            MemoryCacheStoreForNotificationsTest().apply {
                put("fixture-user", GitHubNotificationPager.FIRST_PAGE_PATH, NOTIFICATION)
                put("fixture-user", "/notifications", NOTIFICATION)
            }
        NotificationsScreenApi(notificationsJson = NOTIFICATION, putNotificationsStatus = 205).use { api ->
            showNotifications(api, cacheStore = cache)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("notifications-mark-all-read").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notifications-mark-all-confirm").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notifications-mark-all-confirm").performClick()

            compose.waitUntil(10_000) {
                api.requests.any { it.startsWith("PUT /notifications ") } &&
                    compose.onAllNodesWithText("Lida · Atribuída a você").fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(null, cache.get("fixture-user", GitHubNotificationPager.FIRST_PAGE_PATH))
            assertEquals(null, cache.get("fixture-user", "/notifications"))
        }
    }

    @Test
    fun markAllReadDialogSurvivesStateRestoration() {
        NotificationsScreenApi(notificationsJson = NOTIFICATION).use { api ->
            val client = GitHubHttpClient(api.baseUri)
            val session = notificationFixtureSession()
            val restoration = StateRestorationTester(compose)
            restoration.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubNotificationsScreen(
                        modifier = Modifier,
                        client = client,
                        session = session,
                        sessionRestoring = false,
                        onSessionExpired = {},
                        onAppearance = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notifications-mark-all-read").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notifications-mark-all-confirm").fetchSemanticsNodes().isNotEmpty()
            }

            restoration.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("notifications-mark-all-confirm").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notifications-mark-all-confirm").assertIsDisplayed()
        }
    }

    @Test
    fun offlineModeDisablesTriageControlsAndExplainsWhy() {
        val cache =
            MemoryCacheStoreForNotificationsTest().apply {
                put("fixture-user", GitHubNotificationPager.FIRST_PAGE_PATH, NOTIFICATION)
            }
        NotificationsScreenApi(notificationsJson = "[]", dropAllRequests = true).use { api ->
            showNotifications(api, cacheStore = cache)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("notifications-offline-triage-hint").assertIsDisplayed()
            compose.onNodeWithTag("notifications-mark-all-read").assertIsNotEnabled()
            compose.onNodeWithTag("notification-card-mark-read-thread-1").assertIsNotEnabled()
            compose.onNodeWithTag("notification-card-done-thread-1").assertIsNotEnabled()
            compose.onNodeWithTag("notification-card-mute-thread-1").assertIsNotEnabled()
        }
    }

    @Test
    fun activeFilterSummaryCountsNonDefaultFiltersAndResetsAllInOneTap() {
        val mixedItems =
            """
            [
              {"id":"t-unread-issue","unread":true,"reason":"assign","updated_at":"2026-10-01T12:00:00Z",
               "subject":{"title":"Assigned unread issue","type":"Issue","url":"https://api.github.com/repos/fixture-owner/fixture-repo/issues/1"},
               "repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}},
              {"id":"t-read-pr","unread":false,"reason":"review_requested","updated_at":"2026-10-01T11:00:00Z",
               "subject":{"title":"Reviewed pull request","type":"PullRequest","url":"https://api.github.com/repos/fixture-owner/fixture-repo/pulls/2"},
               "repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}}
            ]
            """
        NotificationsScreenApi(notificationsJson = mixedItems).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Assigned unread issue").fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithText("Reviewed pull request").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("notifications-active-filters-summary").assertDoesNotExist()

            compose.onNode(hasText("Não lidas") and isSelectable()).performScrollTo().performClick()
            compose.onNodeWithTag("notifications-active-filters-summary").assertIsDisplayed()
            compose.onNodeWithText("1 filtro ativo").assertIsDisplayed()
            compose.onNodeWithTag("notifications-clear-filters").assertIsDisplayed()

            compose.onNode(hasText("Issue") and isSelectable()).performScrollTo().performClick()
            compose.onNodeWithText("2 filtros ativos").assertIsDisplayed()

            compose.onNode(hasText("Atribuída") and isSelectable()).performScrollTo().performClick()
            compose.onNodeWithText("3 filtros ativos").assertIsDisplayed()
            compose.onNodeWithText("Assigned unread issue").assertIsDisplayed()
            compose.onNodeWithText("Reviewed pull request").assertDoesNotExist()

            compose.onNodeWithTag("notifications-clear-filters").performClick()

            compose.onNodeWithTag("notifications-active-filters-summary").assertDoesNotExist()
            compose.onNode(hasText("Todas") and isSelectable()).assertIsSelected()
            compose.onNode(hasText("Todos") and isSelectable()).assertIsSelected()
            compose.onNode(hasText("Todos os motivos") and isSelectable()).assertIsSelected()
            compose.onNodeWithText("Assigned unread issue").assertIsDisplayed()
            compose.onNodeWithText("Reviewed pull request").assertIsDisplayed()
            assertEquals(1, api.requests.count { it.startsWith("GET /notifications") })
        }
    }

    @Test
    fun filteredEmptyStateShowsResetButtonAndPaginationHintWhenMorePagesExist() {
        NotificationsScreenApi(
            notificationsJson = NOTIFICATION,
            secondPageJson = notificationPage(2, 3),
        ).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNode(hasText("Lidas") and isSelectable()).performScrollTo().performClick()

            compose.onNodeWithTag("notifications-filtered-empty").assertIsDisplayed()
            compose.onNodeWithText("Nenhuma notificação encontrada com estes filtros.").assertIsDisplayed()
            compose.onNodeWithTag("notifications-empty-pagination-hint").assertIsDisplayed()
            compose.onNodeWithTag("notifications-empty-clear-filters").assertIsDisplayed()
            compose.onNodeWithText("Carregar mais notificações").assertIsDisplayed()

            compose.onNodeWithTag("notifications-empty-clear-filters").performClick()

            compose.onNodeWithTag("notifications-filtered-empty").assertDoesNotExist()
            compose.onNodeWithTag("notifications-active-filters-summary").assertDoesNotExist()
            compose.onNodeWithText("Fixture notification").assertIsDisplayed()
            assertEquals(1, api.requests.count { it.startsWith("GET /notifications") })
        }
    }

    @Test
    fun filteredEmptyStateOmitsPaginationHintWhenNoMorePagesExist() {
        NotificationsScreenApi(notificationsJson = NOTIFICATION).use { api ->
            showNotifications(api)
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Fixture notification").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNode(hasText("Lidas") and isSelectable()).performScrollTo().performClick()

            compose.onNodeWithTag("notifications-filtered-empty").assertIsDisplayed()
            compose.onNodeWithTag("notifications-empty-clear-filters").assertIsDisplayed()
            compose.onNodeWithTag("notifications-empty-pagination-hint").assertDoesNotExist()

            compose.onNodeWithTag("notifications-empty-clear-filters").performClick()

            compose.onNodeWithTag("notifications-filtered-empty").assertDoesNotExist()
            compose.onNodeWithText("Fixture notification").assertIsDisplayed()
        }
    }

    private fun openReleaseOrigin() {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("Fixture release notice").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Fixture release notice").performClick()
    }

    private fun showNotifications(
        api: NotificationsScreenApi,
        session: GitHubSession = notificationFixtureSession(),
        onSessionExpired: (GitHubSession) -> Unit = {},
        cacheStore: GitHubCacheStore? = null,
    ) {
        val client = GitHubHttpClient(api.baseUri)
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                GitHubNotificationsScreen(
                    modifier = Modifier,
                    client = client,
                    session = session,
                    sessionRestoring = false,
                    onSessionExpired = onSessionExpired,
                    onAppearance = {},
                    cacheStore = cacheStore,
                )
            }
        }
    }

    private companion object {
        const val NOTIFICATION = """
            [{"id":"thread-1","unread":true,"reason":"assign","updated_at":"2026-10-01T12:00:00Z",
              "subject":{"title":"Fixture notification","type":"Issue","url":"https://api.github.com/repos/fixture-owner/fixture-repo/issues/18"},
              "repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}}]
        """
    }
}

private fun notificationFixtureSession(login: String = "fixture-user") =
    GitHubSession(
        GitHubUser(login, "https://github.com/$login"),
        SessionCredentials("notification-fixture-token"),
    )

private fun releaseNotification() =
    """
    [{"id":"thread-release","unread":true,"reason":"ci_activity","updated_at":"2026-10-01T12:00:00Z",
      "subject":{"title":"Fixture release notice","type":"Release","url":"https://api.github.com/repos/captured/name/releases/1"},
      "repository":{"id":42,"full_name":"other-owner/other-repo"}}]
"""

private fun otherRepoResponses(apkAssetId: Long = 250251): Map<String, String> {
    val readme =
        java.util.Base64
            .getEncoder()
            .encodeToString("Fixture readme".toByteArray())
    val root = "/repos/other-owner/other-repo"
    val detail = """{"id":42,"name":"other-repo","full_name":"other-owner/other-repo","owner":{"login":"other-owner"},"private":false,"description":"Fixture detail","stargazers_count":0,"forks_count":0,"open_issues_count":0,"default_branch":"main","visibility":"public"}"""
    val releases = """[{"id":8,"tag_name":"v0","name":"Sem pacote","draft":false,"prerelease":false,"published_at":"2026-10-01T00:00:00Z","assets":[{"id":3,"name":"notes.txt","size":12,"download_count":0,"content_type":"text/plain"}]},{"id":9,"tag_name":"v1","name":"Com APK","draft":false,"prerelease":false,"published_at":"2026-10-18T00:00:00Z","assets":[{"id":$apkAssetId,"name":"app-release.apk","size":128,"download_count":1,"content_type":"application/vnd.android.package-archive","browser_download_url":"https://github.com/other-owner/other-repo/releases/download/v1/app-release.apk"}]}]"""
    return mapOf(
        root to detail,
        "$root/readme?ref=main" to """{"encoding":"base64","content":"$readme"}""",
        "$root/contents?ref=main" to "[]",
        "$root/branches?per_page=100" to "[]",
        "$root/tags?per_page=100" to "[]",
        "$root/actions/workflows?per_page=50" to """{"workflows":[]}""",
        "$root/releases?per_page=30" to releases,
    )
}

private fun notificationPage(
    start: Int,
    end: Int,
) = (start..end).joinToString(prefix = "[", postfix = "]") { number ->
    val label = "%02d".format(number)
    """{"id":"aviso-$label","unread":true,"reason":"ci_activity","updated_at":"2026-10-01T12:00:00Z","subject":{"title":"Aviso $label","type":"Release","url":null},"repository":{"id":1,"full_name":"fixture-owner/fixture-repo"}}"""
}

private class MemoryCacheStoreForNotificationsTest : GitHubCacheStore {
    private val entries = mutableMapOf<Pair<String, String>, CachedResponse>()

    override fun get(
        accountLogin: String,
        resourceKey: String,
    ): CachedResponse? = entries[accountLogin to resourceKey]

    override fun put(
        accountLogin: String,
        resourceKey: String,
        payload: String,
        statusCode: Int,
        ttlMillis: Long,
        etag: String?,
    ): Boolean {
        entries[accountLogin to resourceKey] =
            CachedResponse(
                accountLogin,
                resourceKey,
                payload,
                statusCode,
                1000L,
                Long.MAX_VALUE,
                etag,
            )
        return true
    }

    override fun updateTimestamp(
        accountLogin: String,
        resourceKey: String,
        revalidatedAtMillis: Long,
        ttlMillis: Long,
        etag: String?,
    ): Boolean = true

    override fun remove(
        accountLogin: String,
        resourceKey: String,
    ): Boolean = entries.remove(accountLogin to resourceKey) != null

    override fun clear(accountLogin: String): Boolean = true

    override fun clearAll(): Boolean = true
}

internal class NotificationsScreenApi(
    private val initialStatus: Int = 200,
    private val notificationsJson: String,
    private val originResponses: Map<String, String> = emptyMap(),
    private val patchStatus: Int = 205,
    private val putNotificationsStatus: Int = 205,
    private val deleteStatus: Int = 204,
    private val muteStatus: Int = 200,
    private val repositoryStatus: Int = 200,
    private val dropRepository: Boolean = false,
    private val dropAllRequests: Boolean = false,
    private val secondPageJson: String? = null,
    private val nextReleasePagePath: String? = null,
    private val patchGate: CountDownLatch? = null,
) : AutoCloseable {
    private val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
    val baseUri = java.net.URI.create("http://127.0.0.1:${server.localPort}/")
    val requests = CopyOnWriteArrayList<String>()
    val authorizations = CopyOnWriteArrayList<String?>()
    private val worker =
        Thread {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val input = BufferedReader(socket.getInputStream().reader(StandardCharsets.US_ASCII))
                        val request = input.readLine().orEmpty()
                        requests += request
                        val headers =
                            buildList {
                                while (true) {
                                    val line = input.readLine() ?: break
                                    if (line.isEmpty()) break
                                    add(line)
                                }
                            }
                        authorizations +=
                            headers
                                .firstOrNull { it.startsWith("Authorization:", ignoreCase = true) }
                                ?.substringAfter(':')
                                ?.trim()
                        if (request.startsWith("PATCH /notifications/threads/") ||
                            request.startsWith("PUT /notifications ") ||
                            request.startsWith("DELETE /notifications/threads/") ||
                            request.startsWith("PUT /notifications/threads/")
                        ) {
                            val status =
                                when {
                                    request.startsWith("PATCH ") -> patchStatus
                                    request.startsWith("DELETE ") -> deleteStatus
                                    request.startsWith("PUT /notifications ") -> putNotificationsStatus
                                    else -> muteStatus
                                }
                            val statusText =
                                when (status) {
                                    200 -> "OK"
                                    202 -> "Accepted"
                                    204 -> "No Content"
                                    205 -> "Reset Content"
                                    304 -> "Not Modified"
                                    401 -> "Unauthorized"
                                    403 -> "Forbidden"
                                    404 -> "Not Found"
                                    429 -> "Too Many Requests"
                                    else -> "Server Error"
                                }
                            if (request.startsWith("PATCH ")) patchGate?.await(20, TimeUnit.SECONDS)
                            val body = if (status == 200) "{}" else ""
                            socket.getOutputStream().apply {
                                write(
                                    "HTTP/1.1 $status $statusText\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                                        .toByteArray(StandardCharsets.US_ASCII),
                                )
                                flush()
                            }
                            return@use
                        }
                        val path = request.substringAfter("GET ").substringBefore(" HTTP")
                        if (dropAllRequests) {
                            socket.close()
                            return@use
                        }
                        val exactRepository = path.matches(Regex("/repos/[^/]+/[^/]+"))
                        if (dropRepository && exactRepository) {
                            socket.close()
                            return@use
                        }
                        val status =
                            when {
                                path.startsWith("/notifications") -> initialStatus
                                exactRepository && repositoryStatus != 200 -> repositoryStatus
                                else -> 200
                            }
                        val body =
                            when {
                                secondPageJson != null && path.contains("page=2") -> {
                                    secondPageJson
                                }

                                path.startsWith("/notifications") -> {
                                    originResponses[path] ?: notificationsJson
                                }

                                else -> {
                                    originResponses[path] ?: when {
                                        path.matches(Regex("/repos/[^/]+/[^/]+/issues/[0-9]+")) -> ISSUE_DETAIL
                                        path.contains("/comments?") -> "[]"
                                        path.startsWith("/repos/") -> REPOSITORY_DETAIL
                                        else -> "{}"
                                    }
                                }
                            }
                        val statusText =
                            when (status) {
                                200 -> "OK"
                                401 -> "Unauthorized"
                                403 -> "Forbidden"
                                429 -> "Too Many Requests"
                                else -> "Server Error"
                            }
                        val bytes = body.toByteArray(StandardCharsets.UTF_8)
                        val link =
                            when {
                                secondPageJson != null && path.startsWith("/notifications") && !path.contains("&page=") && !path.contains("?page=") -> {
                                    "Link: <http://127.0.0.1:${server.localPort}/notifications?all=true&per_page=50&page=2>; rel=next\r\n"
                                }

                                nextReleasePagePath != null && path.endsWith("/releases?per_page=30") -> {
                                    "Link: <http://127.0.0.1:${server.localPort}$nextReleasePagePath>; rel=next\r\n"
                                }

                                else -> {
                                    ""
                                }
                            }
                        socket.getOutputStream().apply {
                            write("HTTP/1.1 $status $statusText\r\n${link}Content-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
                            write(bytes)
                            flush()
                        }
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

    override fun close() {
        server.close()
        worker.join(1_000)
    }

    private companion object {
        const val ISSUE_DETAIL = """{"number":18,"title":"Fixture actual issue","state":"open","html_url":"https://github.com/fixture-owner/fixture-repo/issues/18","body":"Fixture body","repository":{"full_name":"fixture-owner/fixture-repo"}}"""
        const val REPOSITORY_DETAIL = """{"id":1,"name":"fixture-repo","full_name":"fixture-owner/fixture-repo","owner":{"login":"fixture-owner"},"private":false,"stargazers_count":0,"forks_count":0,"open_issues_count":0,"default_branch":"main","visibility":"public"}"""
    }
}
