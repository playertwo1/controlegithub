package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GitHubActionsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val sampleRepository =
        GitHubRepository(
            id = 1L,
            name = "controlegithub",
            fullName = "playertwo1/controlegithub",
            owner = "playertwo1",
            isPrivate = false,
            description = null,
            language = "Kotlin",
            stars = 10,
        )

    private fun sampleRun(
        status: String,
        conclusion: String?,
    ) = GitHubWorkflowRun(
        id = 9001L,
        workflowId = 42L,
        workflowName = "CI Android",
        runNumber = 17L,
        event = "push",
        status = status,
        conclusion = conclusion,
        branch = "main",
        createdAt = null,
    )

    @Test
    fun compactViewportScrollsRunHeaderAndFeedbackBannerToAccessJobLogs() {
        ActionsScreenMockServer(
            initialStatus = "completed",
            initialConclusion = "failure",
            postMutationStatus = "completed",
            postMutationConclusion = "failure",
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    Box(Modifier.size(width = 640.dp, height = 320.dp)) {
                        GitHubActionsScreen(
                            modifier = Modifier.fillMaxSize(),
                            client = client,
                            accessToken = "fixture-token",
                            repository = sampleRepository,
                            onBack = {},
                            onSessionExpired = {},
                            initialSelectedRun = sampleRun(status = "completed", conclusion = "failure"),
                        )
                    }
                }
            }

            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Reexecutar jobs com falha"))
            compose.onNodeWithTag("actions_rerun_failed_button").performClick()
            compose.onNodeWithTag("actions_run_action_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_run_action_status_banner").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("unit-tests"))
            compose.onNodeWithText("unit-tests").assertIsDisplayed()
            compose.onAllNodesWithText("Ver logs").onFirst().performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Logs do job").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Logs do job").assertIsDisplayed()
        }
    }

    @Test
    fun offlineModeCompactViewportAllowsScrollingToDisabledControls() {
        ActionsScreenMockServer(
            initialStatus = "completed",
            initialConclusion = "failure",
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    Box(Modifier.size(width = 640.dp, height = 320.dp)) {
                        GitHubActionsScreen(
                            modifier = Modifier.fillMaxSize(),
                            client = client,
                            accessToken = "fixture-token",
                            repository = sampleRepository,
                            onBack = {},
                            onSessionExpired = {},
                            isOffline = true,
                            initialSelectedRun = sampleRun(status = "completed", conclusion = "failure"),
                        )
                    }
                }
            }

            compose.onNodeWithTag("actions_offline_banner").performScrollTo().assertIsDisplayed()
            compose
                .onNodeWithTag("actions_rerun_all_button")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
        }
    }

    @Test
    fun pendingCancelDialogAndFeedbackBannerSurviveStateRestoration() {
        ActionsScreenMockServer(
            initialStatus = "in_progress",
            initialConclusion = null,
            postMutationStatus = "cancelling",
            postMutationConclusion = null,
        ).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        initialSelectedRun = sampleRun(status = "in_progress", conclusion = null),
                    )
                }
            }

            compose.onNodeWithTag("actions_cancel_run_button").performClick()
            compose.onNodeWithText("Cancelar execução?").assertIsDisplayed()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.onNodeWithText("Cancelar execução?").assertIsDisplayed()
            compose.onNodeWithTag("actions_run_action_confirm_button").assertIsDisplayed().performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_run_action_status_banner").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.onNodeWithTag("actions_run_action_status_banner").assertIsDisplayed()
        }
    }

    @Test
    fun actionErrorBannerSurvivesStateRestoration() {
        ActionsScreenMockServer(
            initialStatus = "in_progress",
            initialConclusion = null,
            mutationHttpStatus = 403,
        ).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        initialSelectedRun = sampleRun(status = "in_progress", conclusion = null),
                    )
                }
            }

            compose.onNodeWithTag("actions_cancel_run_button").performClick()
            compose.onNodeWithTag("actions_run_action_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_run_action_error_banner").fetchSemanticsNodes().isNotEmpty()
            }

            restorationTester.emulateSavedInstanceStateRestore()

            compose.onNodeWithTag("actions_run_action_error_banner").assertIsDisplayed()
        }
    }

    @Test
    fun confirmDialogUsesErrorColorsForCancelAndPrimaryColorsForRerun() {
        var scheme: ColorScheme? = null
        var cancelColors: ButtonColors? = null
        var rerunFailedColors: ButtonColors? = null
        var rerunAllColors: ButtonColors? = null

        ActionsScreenMockServer(
            initialStatus = "in_progress",
            initialConclusion = null,
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    scheme = MaterialTheme.colorScheme
                    cancelColors = workflowRunConfirmButtonColors(GitHubWorkflowRunAction.CANCEL)
                    rerunFailedColors = workflowRunConfirmButtonColors(GitHubWorkflowRunAction.RERUN_FAILED_JOBS)
                    rerunAllColors = workflowRunConfirmButtonColors(GitHubWorkflowRunAction.RERUN_ALL_JOBS)
                    GitHubActionsScreen(
                        modifier = Modifier.fillMaxSize(),
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        initialSelectedRun = sampleRun(status = "in_progress", conclusion = null),
                    )
                }
            }

            compose.onNodeWithTag("actions_cancel_run_button").performClick()
            compose.onNodeWithTag("actions_run_action_confirm_button").assertIsDisplayed()

            val colorScheme = requireNotNull(scheme)
            assertNotNull(cancelColors)
            assertEquals(colorScheme.error, cancelColors?.containerColor)
            assertEquals(colorScheme.onError, cancelColors?.contentColor)
            assertEquals(colorScheme.primary, rerunFailedColors?.containerColor)
            assertEquals(colorScheme.onPrimary, rerunFailedColors?.contentColor)
            assertEquals(colorScheme.primary, rerunAllColors?.containerColor)
            assertEquals(colorScheme.onPrimary, rerunAllColors?.contentColor)
        }
    }

    internal class ActionsScreenMockServer(
        initialStatus: String,
        initialConclusion: String?,
        private val postMutationStatus: String = initialStatus,
        private val postMutationConclusion: String? = initialConclusion,
        private val mutationHttpStatus: Int? = null,
        private val logText: String = "Step 1: OK\n",
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))

        @Volatile private var closed = false

        /** Segura a resposta dos jobs até o teste liberar. */
        @Volatile var jobsGate: CountDownLatch? = null

        @Volatile private var currentStatus = initialStatus

        @Volatile private var currentConclusion = initialConclusion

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
            var contentLength = 0
            while (true) {
                val header = readLine(input) ?: break
                if (header.isEmpty()) break
                if (header.startsWith("Content-Length:", ignoreCase = true)) {
                    contentLength = header.substringAfter(':').trim().toIntOrNull() ?: 0
                }
            }
            if (contentLength > 0) {
                var remaining = contentLength
                val buffer = ByteArray(contentLength)
                while (remaining > 0) {
                    val read = input.read(buffer, 0, remaining)
                    if (read <= 0) break
                    remaining -= read
                }
            }

            val (status, contentType, responseBody) =
                when {
                    firstLine.startsWith("POST ") -> {
                        val code = mutationHttpStatus ?: if (firstLine.contains("/cancel")) 202 else 201
                        if (code in 200..299) {
                            currentStatus = postMutationStatus
                            currentConclusion = postMutationConclusion
                        }
                        Triple(code, "application/json", "{}")
                    }

                    firstLine.contains("/logs") -> {
                        Triple(200, "text/plain", logText)
                    }

                    firstLine.contains("/jobs") -> {
                        jobsGate?.await(20, TimeUnit.SECONDS)
                        Triple(
                            200,
                            "application/json",
                            """{"total_count":2,"jobs":[""" +
                                """{"id":501,"run_id":9001,"name":"lint","status":"$currentStatus","conclusion":${conclusionJson(currentConclusion)}},""" +
                                """{"id":502,"run_id":9001,"name":"unit-tests","status":"$currentStatus","conclusion":${conclusionJson(currentConclusion)}}""" +
                                """]}""",
                        )
                    }

                    firstLine.contains("/actions/runs/9001") -> {
                        Triple(
                            200,
                            "application/json",
                            """{"id":9001,"workflow_id":42,"name":"CI Android","run_number":17,"event":"push","status":"$currentStatus","conclusion":${conclusionJson(currentConclusion)},"head_branch":"main"}""",
                        )
                    }

                    else -> {
                        Triple(200, "application/json", """{"total_count":0,"workflows":[]}""")
                    }
                }

            val bytes = responseBody.toByteArray(StandardCharsets.UTF_8)
            val response =
                "HTTP/1.1 $status OK\r\n" +
                    "Content-Type: $contentType\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
            clientSocket.getOutputStream().use { out ->
                out.write(response.toByteArray(StandardCharsets.UTF_8))
                out.write(bytes)
                out.flush()
            }
        }

        fun finish(conclusion: String) {
            currentStatus = "completed"
            currentConclusion = conclusion
        }

        private fun conclusionJson(value: String?): String = if (value == null) "null" else "\"$value\""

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
