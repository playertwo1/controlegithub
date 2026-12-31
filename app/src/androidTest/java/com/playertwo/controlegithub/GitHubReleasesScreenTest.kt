package com.playertwo.controlegithub

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

class TestSucceededReleaseDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : Worker(context, params) {
    override fun doWork(): Result {
        val outputUri = inputData.getString(ReleaseDownloadKeys.OUTPUT_URI).orEmpty()
        return Result.success(workDataOf(ReleaseDownloadKeys.OUTPUT_URI to outputUri))
    }
}

class GitHubReleasesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val workNamesToClean = mutableListOf<String>()

    @After
    fun cleanUpWork() {
        val workManager = WorkManager.getInstance(InstrumentationRegistry.getInstrumentation().targetContext)
        workNamesToClean.forEach { name ->
            workManager.cancelUniqueWork(name)
        }
        workManager.pruneWork()
        workNamesToClean.clear()
    }

    private fun fixtureRepository(id: Long = 701L) =
        GitHubRepository(
            id = id,
            name = "controlegithub",
            fullName = "owner/controlegithub",
            owner = "owner",
            isPrivate = false,
            description = null,
            language = "Kotlin",
            stars = 12,
        )

    private fun enqueueSucceededDownload(
        repositoryId: Long,
        assetId: Long,
        outputUri: String,
    ) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val workManager = WorkManager.getInstance(context)
        val workName = releaseAssetWorkName(repositoryId, assetId)
        workNamesToClean += workName
        val request =
            OneTimeWorkRequestBuilder<TestSucceededReleaseDownloadWorker>()
                .setInputData(workDataOf(ReleaseDownloadKeys.OUTPUT_URI to outputUri))
                .build()
        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.REPLACE, request)
        compose.waitUntil(10_000) {
            workManager
                .getWorkInfosForUniqueWork(workName)
                .get()
                .lastOrNull()
                ?.state == WorkInfo.State.SUCCEEDED
        }
    }

    @Test
    fun installPermissionDialogSurvivesStateRestoration() {
        val repo = fixtureRepository(id = 701L)
        val assetId = 9001L
        enqueueSucceededDownload(
            repositoryId = repo.id,
            assetId = assetId,
            outputUri = "content://com.playertwo.controlegithub.test/app-release.apk",
        )
        ReleasesMockServer(assetId = assetId).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.DARK) {
                    GitHubReleasesScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = repo,
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Release 2.0.0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Release 2.0.0").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Instalar").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Instalar").performClick()
            compose.onNodeWithText("Permitir instalação manual").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Permitir instalação manual").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Permitir instalação manual").assertIsDisplayed()
        }
    }

    @Test
    fun pendingInstallUriSurvivesStateRestorationAcrossSettingsReturn() {
        val repo = fixtureRepository(id = 702L)
        val assetId = 9002L
        enqueueSucceededDownload(
            repositoryId = repo.id,
            assetId = assetId,
            outputUri = "content://com.playertwo.controlegithub.test/app-release.apk",
        )
        val launchedRequestCode = AtomicReference<Int?>(null)
        val launchedIntent = AtomicReference<Intent?>(null)
        val fakeRegistry =
            object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    launchedRequestCode.set(requestCode)
                    launchedIntent.set(input as? Intent)
                }
            }
        val fakeOwner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry: ActivityResultRegistry = fakeRegistry
            }

        ReleasesMockServer(assetId = assetId).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeOwner) {
                    ControleTheme(AppThemeMode.LIGHT) {
                        GitHubReleasesScreen(
                            modifier = Modifier,
                            client = client,
                            accessToken = "fixture-token",
                            repository = repo,
                            onBack = {},
                            onSessionExpired = {},
                        )
                    }
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Release 2.0.0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Release 2.0.0").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Instalar").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Instalar").performClick()
            compose.onNodeWithText("Abrir configurações").performClick()

            val requestCode = launchedRequestCode.get()
            assertNotNull(requestCode)
            assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, launchedIntent.get()?.action)

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Tag v2.0.0").fetchSemanticsNodes().isNotEmpty()
            }

            compose.runOnUiThread {
                fakeRegistry.dispatchResult(requestCode!!, ActivityResult(Activity.RESULT_OK, null))
            }

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText("A permissão para instalar apps desta fonte não foi concedida.")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose
                .onNodeWithText("A permissão para instalar apps desta fonte não foi concedida.")
                .assertIsDisplayed()
        }
    }

    @Test
    fun operationErrorBannerSurvivesStateRestoration() {
        val repo = fixtureRepository(id = 703L)
        val assetId = 9003L
        enqueueSucceededDownload(
            repositoryId = repo.id,
            assetId = assetId,
            outputUri = "file:///tmp/unsafe.apk",
        )
        ReleasesMockServer(assetId = assetId).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubReleasesScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = repo,
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Release 2.0.0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Release 2.0.0").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Instalar").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithText("Instalar").performClick()
            compose
                .onNodeWithText("O arquivo baixado não tem uma origem segura para instalação.")
                .assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose
                    .onAllNodesWithText("O arquivo baixado não tem uma origem segura para instalação.")
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }
            compose
                .onNodeWithText("O arquivo baixado não tem uma origem segura para instalação.")
                .assertIsDisplayed()
        }
    }

    @Test
    fun releasesPaginationUsesPagedLoadMoreButton() {
        val repo = fixtureRepository(id = 704L)
        ReleasesMockServer(assetId = 9004L, includeSecondPage = true).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubReleasesScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = repo,
                        onBack = {},
                        onSessionExpired = {},
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Carregar mais").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Carregar mais").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Release 1.9.0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Release 1.9.0").assertIsDisplayed()
        }
    }

    @Test
    fun releaseDownloadActionButtonsMeetMinimumTouchTarget() {
        var view by mutableStateOf(ReleaseDownloadView(ReleaseDownloadStep.IDLE))
        compose.setContent {
            ControleTheme(AppThemeMode.DARK) {
                Column {
                    ReleaseDownloadActions(view = view, onDownload = {}, onCancel = {}, onInstall = {})
                    ReleaseDownloadBar(view.progress)
                }
            }
        }
        compose.onNodeWithText("Baixar").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        compose.runOnIdle {
            view =
                ReleaseDownloadView(
                    step = ReleaseDownloadStep.RUNNING,
                    progress = ReleaseDownloadProgress(downloaded = 512, total = 1024),
                )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Cancelar").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        compose.runOnIdle {
            view = ReleaseDownloadView(step = ReleaseDownloadStep.DONE, message = "Baixado · sem hash publicado")
        }
        compose.waitForIdle()
        compose.onNodeWithText("Instalar").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        compose.runOnIdle {
            view =
                ReleaseDownloadView(
                    step = ReleaseDownloadStep.FAILED,
                    message = "Falha no download ou na gravação. Verifique a conexão e o espaço disponível.",
                    canRetry = true,
                )
        }
        compose.waitForIdle()
        compose.onNodeWithText("Tentar novamente").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    private class ReleasesMockServer(
        private val assetId: Long,
        private val includeSecondPage: Boolean = false,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<String>()

        @Volatile private var closed = false

        private val thread =
            Thread {
                while (!closed) {
                    val clientSocket =
                        try {
                            socket.accept()
                        } catch (_: Exception) {
                            break
                        }
                    clientSocket.serve { handle(it) }
                }
            }.apply { isDaemon = true }

        init {
            thread.start()
        }

        fun client(): GitHubHttpClient = GitHubHttpClient(URI.create("http://127.0.0.1:${socket.localPort}/"))

        private fun handle(clientSocket: java.net.Socket) {
            val input = clientSocket.getInputStream()
            val firstLine = readLine(input) ?: return
            requests += firstLine
            while (true) {
                val header = readLine(input) ?: break
                if (header.isEmpty()) break
            }

            val isPage2 = firstLine.contains("page=2")
            val body =
                if (isPage2) {
                    """[{"id":20,"tag_name":"v1.9.0","name":"Release 1.9.0","body":"Notas 1.9","draft":false,"prerelease":false,"assets":[]}]"""
                } else {
                    """[{"id":21,"tag_name":"v2.0.0","name":"Release 2.0.0","body":"Notas 2.0","draft":false,"prerelease":false,"assets":[""" +
                        """{"id":$assetId,"name":"app-release.apk","size":1048576,"download_count":5,""" +
                        """"content_type":"application/vnd.android.package-archive",""" +
                        """"browser_download_url":"https://github.com/owner/controlegithub/releases/download/v2.0.0/app-release.apk"}]}]"""
                }
            val linkHeader =
                if (includeSecondPage && !isPage2) {
                    "Link: <http://127.0.0.1:${socket.localPort}/repos/owner/controlegithub/releases?per_page=30&page=2>; rel=\"next\"\r\n"
                } else {
                    ""
                }
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            val response =
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    linkHeader +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
            clientSocket.getOutputStream().use { out ->
                out.write(response.toByteArray(StandardCharsets.UTF_8))
                out.write(bytes)
                out.flush()
            }
        }

        private fun readLine(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b == -1) return if (out.size() == 0) null else out.toString(StandardCharsets.UTF_8.name())
                if (b == '\n'.code) break
                if (b != '\r'.code) out.write(b)
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }

        override fun close() {
            closed = true
            runCatching { socket.close() }
        }
    }
}
