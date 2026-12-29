package com.playertwo.controlegithub

import android.util.Base64
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso
import org.json.JSONObject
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

    @Test
    fun activeWorkflowDispatchesOnSelectedBranchAndRefreshesRuns() {
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI Android").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("CI Android").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_workflow_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").assertIsEnabled().performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_ref_release").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_ref_main").assertIsDisplayed()
            compose.onNodeWithTag("actions_dispatch_ref_v1.0.0").assertIsDisplayed()
            compose.onNodeWithTag("actions_dispatch_ref_release").performClick()
            compose.onNodeWithTag("actions_dispatch_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Execução do workflow solicitada em release.").assertIsDisplayed()
            assertTrue(
                server.requests.any {
                    it.startsWith("POST /repos/playertwo1/controlegithub/actions/workflows/42/dispatches ")
                },
            )
            assertTrue(server.requestBodies.any { it.contains("\"ref\":\"release\"") })
            // O aviso aparece antes de a recarga das execuções chegar ao servidor.
            compose.waitUntil(10_000) {
                server.requests.count {
                    it.startsWith("GET /repos/playertwo1/controlegithub/actions/workflows/42/runs")
                } >= 2
            }
        }
    }

    @Test
    fun workflowDispatchUnprocessableShowsLocalizedMessage() {
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
            mutationHttpStatus = 422,
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI Android").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("CI Android").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_workflow_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_confirm_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_confirm_button").performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_error_banner").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("workflow_dispatch", substring = true).assertIsDisplayed()
        }
    }

    @Test
    fun inactiveWorkflowHidesDispatchButton() {
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Nightly Disabled").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Nightly Disabled").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Execuções de Nightly Disabled").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").assertDoesNotExist()
        }
    }

    @Test
    fun workflowDispatchDialogSurvivesStateRestoration() {
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
        ).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI Android").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("CI Android").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_workflow_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_ref_release").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_ref_release").performClick()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_dialog").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_dialog").assertIsDisplayed()
            compose.onNodeWithTag("actions_dispatch_confirm_button").assertIsEnabled()
        }
    }

    @Test
    fun workflowWithoutDispatchTriggerDisablesButtonWithHint() {
        val yamlWithoutDispatch = "on:\n  push:\n    branches: [main]\njobs:\n  build:\n    runs-on: ubuntu-latest\n"
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
            workflowYaml = yamlWithoutDispatch,
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI Android").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("CI Android").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_unsupported_hint").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").assertIsNotEnabled()
            compose.onNodeWithTag("actions_dispatch_unsupported_hint").assertIsDisplayed()
        }
    }

    @Test
    fun workflowDispatchSupportsCustomRefAndTypedInputsValidation() {
        val yamlWithInputs =
            """
            on:
              workflow_dispatch:
                inputs:
                  tag_name:
                    description: Release tag
                    required: true
                    type: string
                  dry_run:
                    description: Dry run mode
                    default: false
                    type: boolean
            """.trimIndent()
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
            workflowYaml = yamlWithInputs,
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI Android").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("CI Android").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_workflow_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_input_tag_name").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("actions_dispatch_confirm_button").assertIsNotEnabled()
            compose.onNodeWithTag("actions_dispatch_custom_ref_input").performScrollTo().performTextInput("feature/custom-101")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("actions_dispatch_input_tag_name").performScrollTo().performTextInput("v2.0.0")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("actions_dispatch_input_dry_run").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("actions_dispatch_confirm_button").assertIsEnabled().performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val dispatchPayload =
                server.requestBodies
                    .mapNotNull { body -> runCatching { JSONObject(body) }.getOrNull() }
                    .firstOrNull { it.has("ref") }
            assertEquals("feature/custom-101", dispatchPayload?.optString("ref"))
            val inputsJson = dispatchPayload?.optJSONObject("inputs")
            assertEquals("v2.0.0", inputsJson?.optString("tag_name"))
            assertEquals("true", inputsJson?.optString("dry_run"))
        }
    }

    @Test
    fun workflowDispatchTypedInputsSurviveStateRestoration() {
        val yamlWithInputs =
            """
            on:
              workflow_dispatch:
                inputs:
                  tag_name:
                    description: Release tag
                    required: true
                    type: string
                  dry_run:
                    description: Dry run mode
                    default: false
                    type: boolean
            """.trimIndent()
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
            workflowYaml = yamlWithInputs,
        ).use { server ->
            val client = server.client()
            val restorationTester = StateRestorationTester(compose)
            restorationTester.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI Android").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("CI Android").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_workflow_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_input_tag_name").fetchSemanticsNodes().isNotEmpty()
            }

            compose.onNodeWithTag("actions_dispatch_input_tag_name").performScrollTo().performTextInput("v2.0.0")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose.onNodeWithTag("actions_dispatch_input_dry_run").performScrollTo().performClick()
            compose.waitForIdle()

            restorationTester.emulateSavedInstanceStateRestore()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_input_tag_name").fetchSemanticsNodes().isNotEmpty()
            }
            compose
                .onNodeWithTag("actions_dispatch_input_tag_name")
                .performScrollTo()
                .assertTextContains("v2.0.0", substring = true)
            compose
                .onNodeWithTag("actions_dispatch_input_dry_run")
                .performScrollTo()
                .assertIsOn()
            compose.onNodeWithTag("actions_dispatch_confirm_button").assertIsEnabled().performClick()

            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_status_banner").fetchSemanticsNodes().isNotEmpty()
            }
            val dispatchPayload =
                server.requestBodies
                    .mapNotNull { body -> runCatching { JSONObject(body) }.getOrNull() }
                    .firstOrNull { it.has("ref") }
            val inputsJson = dispatchPayload?.optJSONObject("inputs")
            assertEquals("v2.0.0", inputsJson?.optString("tag_name"))
            assertEquals("true", inputsJson?.optString("dry_run"))
        }
    }

    @Test
    fun workflowDispatchDialogExposesAccessibilitySemantics() {
        val yamlWithInputs =
            """
            on:
              workflow_dispatch:
                inputs:
                  tag_name:
                    description: Release tag
                    required: true
                    type: string
                  dry_run:
                    description: Dry run mode
                    default: false
                    type: boolean
            """.trimIndent()
        ActionsControlMockServer(
            initialStatus = "completed",
            initialConclusion = "success",
            workflowYaml = yamlWithInputs,
        ).use { server ->
            val client = server.client()
            compose.setContent {
                ControleTheme(AppThemeMode.LIGHT) {
                    GitHubActionsScreen(
                        modifier = Modifier,
                        client = client,
                        accessToken = "fixture-token",
                        repository = sampleRepository,
                        onBack = {},
                        onSessionExpired = {},
                        defaultBranch = "main",
                    )
                }
            }

            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("CI Android").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("CI Android").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_workflow_button").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("actions_dispatch_workflow_button").performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("actions_dispatch_ref_release").fetchSemanticsNodes().isNotEmpty()
            }

            compose
                .onNodeWithTag("actions_dispatch_ref_main")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsSelected()
            compose
                .onNodeWithTag("actions_dispatch_ref_release")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsNotSelected()
                .performClick()
            compose.onNodeWithTag("actions_dispatch_ref_release").assertIsSelected()
            compose.onNodeWithTag("actions_dispatch_ref_main").assertIsNotSelected()

            compose
                .onNodeWithText("Parâmetros de entrada")
                .performScrollTo()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

            compose
                .onNodeWithTag("actions_dispatch_input_dry_run")
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assertTextContains("dry_run", substring = true)
                .assertTextContains("Dry run mode", substring = true)
                .assertIsOff()
                .performClick()
            compose.onNodeWithTag("actions_dispatch_input_dry_run").assertIsOn()

            compose
                .onNodeWithTag("actions_dispatch_ref_filter")
                .performScrollTo()
                .performTextInput("nao-existe-ref")
            Espresso.closeSoftKeyboard()
            compose.waitForIdle()
            compose
                .onNodeWithText("Nenhuma ref corresponde ao filtro.")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        }
    }

    private class ActionsControlMockServer(
        initialStatus: String,
        initialConclusion: String?,
        private val postMutationStatus: String = initialStatus,
        private val postMutationConclusion: String? = initialConclusion,
        private val mutationHttpStatus: Int? = null,
        private val workflowYaml: String? = null,
    ) : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val requests = CopyOnWriteArrayList<String>()
        val requestBodies = CopyOnWriteArrayList<String>()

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
            val bodyText =
                if (contentLength > 0) {
                    var remaining = contentLength
                    val buffer = ByteArray(contentLength)
                    var offset = 0
                    while (remaining > 0) {
                        val read = input.read(buffer, offset, remaining)
                        if (read <= 0) break
                        offset += read
                        remaining -= read
                    }
                    String(buffer, 0, offset, StandardCharsets.UTF_8)
                } else {
                    ""
                }
            requests.add(firstLine)
            if (bodyText.isNotEmpty()) requestBodies.add(bodyText)

            val (status, responseBody) =
                when {
                    firstLine.startsWith("POST ") && firstLine.contains("/dispatches") -> {
                        val code = mutationHttpStatus ?: 204
                        code to if (code == 204) "" else """{"message":"dispatch error"}"""
                    }

                    firstLine.startsWith("POST ") -> {
                        val code = mutationHttpStatus ?: if (firstLine.contains("/cancel")) 202 else 201
                        if (code in 200..299) {
                            currentStatus = postMutationStatus
                            currentConclusion = postMutationConclusion
                        }
                        code to "{}"
                    }

                    firstLine.contains("/contents/.github/workflows/") && workflowYaml != null -> {
                        val encoded = Base64.encodeToString(workflowYaml.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
                        200 to
                            """{"name":"android.yml","path":".github/workflows/android.yml","type":"file","size":${workflowYaml.length},"encoding":"base64","content":"$encoded"}"""
                    }

                    firstLine.contains("/branches") -> {
                        200 to """[{"name":"main"},{"name":"release"}]"""
                    }

                    firstLine.contains("/tags") -> {
                        200 to """[{"name":"v1.0.0"}]"""
                    }

                    firstLine.contains("/actions/workflows/42/runs") || firstLine.contains("/actions/workflows/43/runs") -> {
                        200 to
                            """{"total_count":1,"workflow_runs":[{"id":9001,"workflow_id":42,"name":"CI Android","run_number":17,"event":"workflow_dispatch","status":"$currentStatus","conclusion":${conclusionJson(currentConclusion)},"head_branch":"main"}]}"""
                    }

                    firstLine.contains("/actions/workflows") -> {
                        200 to
                            """{"total_count":2,"workflows":[{"id":42,"name":"CI Android","path":".github/workflows/android.yml","state":"active"},{"id":43,"name":"Nightly Disabled","path":".github/workflows/nightly.yml","state":"disabled_manually"}]}"""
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
