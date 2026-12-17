package com.playertwo.controlegithub

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class GitHubActionsRunControlsUiTest {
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
    fun failedCompletedRunConfirmsAndTriggersRerunFailedJobsAndRefreshes() {
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "failure",
            postMutationStatus = "queued",
            postMutationConclusion = null,
        ).use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = server.client(),
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        initialSelectedRun = sampleRun(status = "completed", conclusion = "failure"),
                    )
                }
            }

            compose.onNodeWithTag("actions_rerun_failed_button").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithTag("actions_rerun_all_button").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithTag("actions_cancel_run_button").assertDoesNotExist()

            compose.onNodeWithTag("actions_rerun_failed_button").performClick()
            compose.onNodeWithText("Reexecutar jobs com falha?").assertIsDisplayed()
            compose.onNodeWithTag("actions_run_action_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_run_action_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_run_action_status_banner").assertIsDisplayed()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_cancel_run_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onAllNodesWithText("Status: Na fila").onFirst().assertIsDisplayed()
            assertTrue(
                server.requests.any {
                    it.startsWith("POST /repos/playertwo1/controlegithub/actions/runs/9001/rerun-failed-jobs ")
                },
            )
            assertTrue(
                server.requests.any {
                    it.startsWith("GET /repos/playertwo1/controlegithub/actions/runs/9001 ")
                },
            )
        }
    }

    @Test
    fun successfulCompletedRunShowsOnlyRerunAllJobsAndConfirms() {
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
            postMutationStatus = "queued",
            postMutationConclusion = null,
        ).use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = server.client(),
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        initialSelectedRun = sampleRun(status = "completed", conclusion = "success"),
                    )
                }
            }

            compose.onNodeWithTag("actions_rerun_failed_button").assertDoesNotExist()
            compose.onNodeWithTag("actions_rerun_all_button").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithTag("actions_rerun_all_button").performClick()
            compose.onNodeWithText("Reexecutar todos os jobs?").assertIsDisplayed()
            compose.onNodeWithTag("actions_run_action_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_run_action_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue(
                server.requests.any {
                    it.startsWith("POST /repos/playertwo1/controlegithub/actions/runs/9001/rerun ")
                },
            )
        }
    }

    @Test
    fun activeRunCancelsAfterConfirmationAndTransitionsToCancelling() {
        ActionsControlMockServer(
            initialStatus = "in_progress",
            initialConclusion = null,
            postMutationStatus = "cancelling",
            postMutationConclusion = null,
        ).use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = server.client(),
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        initialSelectedRun = sampleRun(status = "in_progress", conclusion = null),
                    )
                }
            }

            compose.onNodeWithTag("actions_cancel_run_button").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithTag("actions_rerun_failed_button").assertDoesNotExist()
            compose.onNodeWithTag("actions_rerun_all_button").assertDoesNotExist()

            compose.onNodeWithTag("actions_cancel_run_button").performClick()
            compose.onNodeWithText("Cancelar execução?").assertIsDisplayed()
            compose.onNodeWithTag("actions_run_action_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_run_action_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Status: Cancelando").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Status: Cancelando").assertIsDisplayed()
            compose.onNodeWithTag("actions_cancel_run_button").assertDoesNotExist()
            assertTrue(
                server.requests.any {
                    it.startsWith("POST /repos/playertwo1/controlegithub/actions/runs/9001/cancel ")
                },
            )
        }
    }

    @Test
    fun forbiddenMutationDisplaysPermissionErrorWithoutLosingRunView() {
        ActionsControlMockServer(
            initialStatus = "in_progress",
            initialConclusion = null,
            mutationHttpStatus = 403,
        ).use { server ->
            val sessionExpiredCalls = AtomicInteger(0)
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = server.client(),
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = { sessionExpiredCalls.incrementAndGet() },
                        initialSelectedRun = sampleRun(status = "in_progress", conclusion = null),
                    )
                }
            }

            compose.onNodeWithTag("actions_cancel_run_button").performClick()
            compose.onNodeWithTag("actions_run_action_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_run_action_error_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("permissão", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Execução #17").assertIsDisplayed()
            assertEquals(0, sessionExpiredCalls.get())
        }
    }

    @Test
    fun offlineModeDisablesControlsAndDisplaysOfflineBanner() {
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "failure",
        ).use { server ->
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = server.client(),
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        isOffline = true,
                        initialSelectedRun = sampleRun(status = "completed", conclusion = "failure"),
                    )
                }
            }

            compose.onNodeWithTag("actions_offline_banner").assertIsDisplayed()
            compose.onNodeWithTag("actions_rerun_failed_button").assertIsNotEnabled()
            compose.onNodeWithTag("actions_rerun_all_button").assertIsNotEnabled()
            assertTrue(server.requests.isEmpty())
        }
    }

    private class ActionsControlMockServer(
        initialStatus: String,
        initialConclusion: String?,
        private val postMutationStatus: String = initialStatus,
        private val postMutationConclusion: String? = initialConclusion,
        private val mutationHttpStatus: Int? = null,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<String>()

        @Volatile private var closed = false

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
                    clientSocket.use { handle(it) }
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
            requests.add(firstLine)

            val (status, responseBody) =
                when {
                    firstLine.startsWith("POST ") -> {
                        val code = mutationHttpStatus ?: if (firstLine.contains("/cancel")) 202 else 201
                        if (code in 200..299) {
                            currentStatus = postMutationStatus
                            currentConclusion = postMutationConclusion
                        }
                        code to "{}"
                    }

                    firstLine.contains("/jobs") -> {
                        200 to
                            """{"total_count":1,"jobs":[{"id":501,"run_id":9001,"name":"build","status":"$currentStatus","conclusion":${conclusionJson(currentConclusion)}}]}"""
                    }

                    firstLine.contains("/actions/runs/9001") -> {
                        200 to
                            """{"id":9001,"workflow_id":42,"name":"CI Android","run_number":17,"event":"push","status":"$currentStatus","conclusion":${conclusionJson(currentConclusion)},"head_branch":"main"}"""
                    }

                    else -> {
                        200 to """{"total_count":0,"workflows":[]}"""
                    }
                }

            val bytes = responseBody.toByteArray(StandardCharsets.UTF_8)
            val response =
                "HTTP/1.1 $status OK\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
            clientSocket.getOutputStream().use { out ->
                out.write(response.toByteArray(StandardCharsets.UTF_8))
                out.write(bytes)
                out.flush()
            }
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
