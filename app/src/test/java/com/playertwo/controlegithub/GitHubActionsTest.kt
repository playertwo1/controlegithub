package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicReference

class GitHubActionsTest {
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

    @Test
    fun workflowEventLabelMapsCommonWebhookEventsToPortuguese() {
        assertEquals("Push", workflowEventLabel("push"))
        assertEquals("Pull request", workflowEventLabel("pull_request"))
        assertEquals("Pull request (destino)", workflowEventLabel("pull_request_target"))
        assertEquals("Execução manual", workflowEventLabel("workflow_dispatch"))
        assertEquals("Chamada de workflow", workflowEventLabel("workflow_call"))
        assertEquals("Após outro workflow", workflowEventLabel("workflow_run"))
        assertEquals("Agendado", workflowEventLabel("schedule"))
        assertEquals("Release", workflowEventLabel("release"))
        assertEquals("Issue", workflowEventLabel("issues"))
        assertEquals("Comentário em issue", workflowEventLabel("issue_comment"))
        assertEquals("Revisão de pull request", workflowEventLabel("pull_request_review"))
        assertEquals("Fila de merge", workflowEventLabel("merge_group"))
        assertEquals("Disparo externo", workflowEventLabel("repository_dispatch"))
        assertEquals("Criação de branch ou tag", workflowEventLabel("create"))
        assertEquals("Remoção de branch ou tag", workflowEventLabel("delete"))
        assertEquals("Implantação", workflowEventLabel("deployment"))
        assertEquals("Implantação", workflowEventLabel("deployment_status"))
        assertEquals("Push", workflowEventLabel("PUSH"))
    }

    @Test
    fun unknownEventAndStatusFallbacksNeverInterpolateRawApiCodes() {
        val rawCode = "future_api_code_xyz"
        assertEquals("Outro evento", workflowEventLabel(rawCode))
        assertFalse(workflowEventLabel(rawCode).contains(rawCode))

        assertEquals("Estado desconhecido", workflowStateLabel(rawCode))
        assertFalse(workflowStateLabel(rawCode).contains(rawCode))

        assertEquals("Estado desconhecido", workflowRunStatusLabel(rawCode))
        assertFalse(workflowRunStatusLabel(rawCode).contains(rawCode))

        assertEquals("Conclusão desconhecida", workflowConclusionLabel(rawCode))
        assertFalse(workflowConclusionLabel(rawCode).contains(rawCode))

        assertEquals("Estado desconhecido", actionJobStatusLabel(rawCode))
        assertFalse(actionJobStatusLabel(rawCode).contains(rawCode))
    }

    @Test
    fun cancellingStatusMapsToPortugueseLabel() {
        assertEquals("Cancelando", workflowRunStatusLabel("cancelling"))
        assertEquals("Cancelando", workflowRunStatusLabel("CANCELLING"))
    }

    @Test
    fun availableWorkflowRunActionsMatchesActiveAndCompletedStates() {
        val activeStatuses = listOf("queued", "requested", "waiting", "pending", "in_progress")
        for (status in activeStatuses) {
            val run = sampleRun(status = status, conclusion = null)
            assertTrue("Expected cancellable for $status", canCancelWorkflowRun(run))
            assertFalse(canRerunAllJobs(run))
            assertFalse(canRerunFailedJobs(run))
            assertEquals(listOf(GitHubWorkflowRunAction.CANCEL), availableWorkflowRunActions(run))
        }

        val failedConclusions = listOf("failure", "timed_out", "cancelled")
        for (conclusion in failedConclusions) {
            val run = sampleRun(status = "completed", conclusion = conclusion)
            assertFalse(canCancelWorkflowRun(run))
            assertTrue(canRerunAllJobs(run))
            assertTrue("Expected rerun failed for $conclusion", canRerunFailedJobs(run))
            assertEquals(
                listOf(GitHubWorkflowRunAction.RERUN_FAILED_JOBS, GitHubWorkflowRunAction.RERUN_ALL_JOBS),
                availableWorkflowRunActions(run),
            )
        }

        val nonFailedCompleted = listOf("success", "neutral", "skipped", null)
        for (conclusion in nonFailedCompleted) {
            val run = sampleRun(status = "completed", conclusion = conclusion)
            assertFalse(canCancelWorkflowRun(run))
            assertTrue(canRerunAllJobs(run))
            assertFalse(canRerunFailedJobs(run))
            assertEquals(listOf(GitHubWorkflowRunAction.RERUN_ALL_JOBS), availableWorkflowRunActions(run))
        }

        val cancellingRun = sampleRun(status = "cancelling", conclusion = null)
        assertEquals(emptyList<GitHubWorkflowRunAction>(), availableWorkflowRunActions(cancellingRun))
    }

    @Test
    fun rerunFailedJobsSendsAuthenticatedPostAndAccepts201() =
        fixture(status = 201, body = "{}").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val result = actions.rerunFailedJobs(9001L)

            assertEquals(GitHubActionRunMutationResult.Success(201), result)
            assertEquals(1, fixture.requestCount)
            assertEquals("POST", fixture.requestMethod.get())
            assertEquals(
                "/repos/playertwo1/controlegithub/actions/runs/9001/rerun-failed-jobs",
                fixture.requestPath.get(),
            )
            assertEquals("Bearer test-token", fixture.authorizationHeader.get())
        }

    @Test
    fun rerunAllJobsSendsAuthenticatedPostAndAccepts201() =
        fixture(status = 201, body = "{}").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val result = actions.rerunAllJobs(9002L)

            assertEquals(GitHubActionRunMutationResult.Success(201), result)
            assertEquals(1, fixture.requestCount)
            assertEquals("POST", fixture.requestMethod.get())
            assertEquals(
                "/repos/playertwo1/controlegithub/actions/runs/9002/rerun",
                fixture.requestPath.get(),
            )
            assertEquals("Bearer test-token", fixture.authorizationHeader.get())
        }

    @Test
    fun cancelRunSendsAuthenticatedPostAndAccepts202() =
        fixture(status = 202, body = "{}").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val result = actions.cancelRun(9003L)

            assertEquals(GitHubActionRunMutationResult.Success(202), result)
            assertEquals(1, fixture.requestCount)
            assertEquals("POST", fixture.requestMethod.get())
            assertEquals(
                "/repos/playertwo1/controlegithub/actions/runs/9003/cancel",
                fixture.requestPath.get(),
            )
            assertEquals("Bearer test-token", fixture.authorizationHeader.get())
        }

    @Test
    fun mutationMethodsShortCircuitWhenOfflineWithoutNetworkCall() =
        fixture(status = 201, body = "{}").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            assertEquals(GitHubActionRunMutationResult.Offline, actions.rerunFailedJobs(9001L, isOffline = true))
            assertEquals(GitHubActionRunMutationResult.Offline, actions.rerunAllJobs(9001L, isOffline = true))
            assertEquals(GitHubActionRunMutationResult.Offline, actions.cancelRun(9001L, isOffline = true))
            assertEquals(0, fixture.requestCount)
        }

    @Test
    fun mutationErrorMappingHandles401_403_404_409AndRateLimit() {
        val cases =
            listOf(
                Triple(401, GitHubHttpError.UNAUTHORIZED, "sessão expirou"),
                Triple(403, GitHubHttpError.FORBIDDEN, "permissão"),
                Triple(404, GitHubHttpError.NOT_FOUND, "não foi encontrada"),
                Triple(409, GitHubHttpError.UNEXPECTED, "cancelar"),
            )

        for ((status, expectedError, expectedSnippet) in cases) {
            fixture(status = status, body = """{"message":"error $status"}""").use { fixture ->
                val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)
                val result = actions.cancelRun(9003L)

                assertTrue("Expected Failure for HTTP $status", result is GitHubActionRunMutationResult.Failure)
                val failure = result as GitHubActionRunMutationResult.Failure
                assertEquals(status, failure.statusCode)
                assertEquals(expectedError, failure.error)
                val message =
                    workflowRunMutationErrorMessage(
                        action = GitHubWorkflowRunAction.CANCEL,
                        error = failure.error,
                        statusCode = failure.statusCode,
                    )
                assertTrue(
                    "Expected '$expectedSnippet' in '$message'",
                    message.contains(expectedSnippet, ignoreCase = true),
                )
            }
        }

        val rerunFailedConflict =
            workflowRunMutationErrorMessage(
                action = GitHubWorkflowRunAction.RERUN_FAILED_JOBS,
                error = GitHubHttpError.UNEXPECTED,
                statusCode = 409,
            )
        assertTrue(rerunFailedConflict.contains("jobs com falha", ignoreCase = true))

        val rerunAllConflict =
            workflowRunMutationErrorMessage(
                action = GitHubWorkflowRunAction.RERUN_ALL_JOBS,
                error = GitHubHttpError.UNEXPECTED,
                statusCode = 409,
            )
        assertTrue(rerunAllConflict.contains("reexecutar", ignoreCase = true))

        val rateLimited403 =
            workflowRunMutationErrorMessage(
                action = GitHubWorkflowRunAction.CANCEL,
                error = GitHubHttpError.RATE_LIMITED,
                statusCode = 403,
            )
        assertEquals(GitHubHttpError.RATE_LIMITED.userMessage, rateLimited403)
    }

    @Test
    fun getRunParsesSingleWorkflowRunAndRejectsMismatchedRunId() {
        val runJson =
            """{"id":9001,"workflow_id":42,"name":"CI Android","run_number":17,""" +
                """"event":"push","status":"cancelling","conclusion":null,"head_branch":"main"}"""
        fixture(status = 200, body = runJson).use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val loaded = actions.getRun(9001L)
            assertTrue(loaded is GitHubWorkflowRunResult.Loaded)
            val run = (loaded as GitHubWorkflowRunResult.Loaded).run
            assertEquals(9001L, run.id)
            assertEquals("cancelling", run.status)
            assertEquals("/repos/playertwo1/controlegithub/actions/runs/9001", fixture.requestPath.get())

            val mismatched = actions.getRun(9999L)
            assertTrue(mismatched is GitHubWorkflowRunResult.Failed)
            assertEquals(GitHubHttpError.UNEXPECTED, (mismatched as GitHubWorkflowRunResult.Failed).error)
        }
    }

    @Test
    fun canDispatchWorkflowMatchesActiveStateOnly() {
        assertTrue(canDispatchWorkflow(GitHubWorkflow(1L, "CI", ".github/workflows/ci.yml", "active")))
        assertTrue(canDispatchWorkflow(GitHubWorkflow(1L, "CI", ".github/workflows/ci.yml", "ACTIVE")))
        assertFalse(canDispatchWorkflow(GitHubWorkflow(1L, "CI", ".github/workflows/ci.yml", "disabled_manually")))
        assertFalse(canDispatchWorkflow(GitHubWorkflow(1L, "CI", ".github/workflows/ci.yml", "disabled_inactivity")))
    }

    @Test
    fun dispatchWorkflowSendsEncodedPathJsonRefAndAccepts204_201_202() {
        val specialRepo =
            sampleRepository.copy(
                owner = "owner with space",
                name = "repo+name",
                fullName = "owner with space/repo+name",
            )
        for (status in listOf(204, 201, 202)) {
            fixture(status = status, body = "").use { fixture ->
                val actions = GitHubActionsRepository(fixture.client(), "test-token", specialRepo)

                val result = actions.dispatchWorkflow(workflowId = 42L, ref = "release/v1.0-\"beta\"")

                assertEquals(GitHubActionRunMutationResult.Success(status), result)
                assertEquals(1, fixture.requestCount)
                assertEquals("POST", fixture.requestMethod.get())
                assertEquals(
                    "/repos/owner%20with%20space/repo%2Bname/actions/workflows/42/dispatches",
                    fixture.requestPath.get(),
                )
                assertEquals("Bearer test-token", fixture.authorizationHeader.get())
                val json = JSONObject(fixture.requestBody.get())
                assertEquals("release/v1.0-\"beta\"", json.getString("ref"))
            }
        }
    }

    @Test
    fun dispatchWorkflowShortCircuitsWhenOfflineWithoutNetworkCall() =
        fixture(status = 204, body = "").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val result = actions.dispatchWorkflow(workflowId = 42L, ref = "main", isOffline = true)

            assertEquals(GitHubActionRunMutationResult.Offline, result)
            assertEquals(0, fixture.requestCount)
        }

    @Test
    fun dispatchWorkflowErrorMappingHandles401_403_404_422AndRateLimit() {
        val cases =
            listOf(
                Triple(401, GitHubHttpError.UNAUTHORIZED, "sessão expirou"),
                Triple(403, GitHubHttpError.FORBIDDEN, "permissão"),
                Triple(404, GitHubHttpError.NOT_FOUND, "não encontrados"),
                Triple(422, GitHubHttpError.UNEXPECTED, "workflow_dispatch"),
            )

        for ((status, expectedError, expectedSnippet) in cases) {
            fixture(status = status, body = """{"message":"error $status"}""").use { fixture ->
                val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)
                val result = actions.dispatchWorkflow(workflowId = 42L, ref = "main")

                assertTrue("Expected Failure for HTTP $status", result is GitHubActionRunMutationResult.Failure)
                val failure = result as GitHubActionRunMutationResult.Failure
                assertEquals(status, failure.statusCode)
                assertEquals(expectedError, failure.error)
                val message = workflowDispatchErrorMessage(failure.error, failure.statusCode)
                assertTrue(
                    "Expected '$expectedSnippet' in '$message'",
                    message.contains(expectedSnippet, ignoreCase = true),
                )
            }
        }

        val rateLimited403 =
            workflowDispatchErrorMessage(
                error = GitHubHttpError.RATE_LIMITED,
                statusCode = 403,
            )
        assertEquals(GitHubHttpError.RATE_LIMITED.userMessage, rateLimited403)
    }

    @Test
    fun parseWorkflowDispatchYamlDetectsTriggerFormsAndIgnoresCommentsOrJobs() {
        assertTrue(parseWorkflowDispatchYaml("on: workflow_dispatch\njobs:\n  build: {}").supportsDispatch)
        assertTrue(parseWorkflowDispatchYaml("on: [push, workflow_dispatch]\n").supportsDispatch)
        assertTrue(
            parseWorkflowDispatchYaml(
                """
                "on":
                  - push
                  - workflow_dispatch
                """.trimIndent(),
            ).supportsDispatch,
        )
        assertFalse(
            parseWorkflowDispatchYaml(
                """
                on:
                  push:
                    branches: [main]
                  # workflow_dispatch:
                jobs:
                  build:
                    steps:
                      - run: echo workflow_dispatch
                """.trimIndent(),
            ).supportsDispatch,
        )
    }

    @Test
    fun parseWorkflowDispatchYamlExtractsTypedInputsAndOptions() {
        val yaml =
            """
            name: Release
            on:
              push:
                branches: [main]
              workflow_dispatch:
                inputs:
                  environment:
                    description: 'Target environment'
                    required: true
                    default: staging
                    type: choice
                    options:
                      - staging
                      - production
                  dry_run:
                    description: "Skip publish"
                    required: false
                    default: true
                    type: boolean
                  tag_name:
                    description: Release tag
                    required: true
                    type: string
            jobs:
              deploy:
                runs-on: ubuntu-latest
            """.trimIndent()

        val config = parseWorkflowDispatchYaml(yaml)
        assertTrue(config.supportsDispatch)
        assertEquals(3, config.inputs.size)

        val env = config.inputs[0]
        assertEquals("environment", env.name)
        assertEquals("Target environment", env.description)
        assertTrue(env.required)
        assertEquals("staging", env.defaultValue)
        assertEquals(WorkflowDispatchInputType.CHOICE, env.type)
        assertEquals(listOf("staging", "production"), env.options)

        val dryRun = config.inputs[1]
        assertEquals("dry_run", dryRun.name)
        assertEquals("Skip publish", dryRun.description)
        assertFalse(dryRun.required)
        assertEquals("true", dryRun.defaultValue)
        assertEquals(WorkflowDispatchInputType.BOOLEAN, dryRun.type)

        val tagName = config.inputs[2]
        assertEquals("tag_name", tagName.name)
        assertEquals("Release tag", tagName.description)
        assertTrue(tagName.required)
        assertEquals(WorkflowDispatchInputType.STRING, tagName.type)
    }

    @Test
    fun loadWorkflowDispatchInspectionCachesSuccessfulResultAndFallsBackWhenUnreadable() {
        val yaml = "on:\n  workflow_dispatch:\n    inputs:\n      env:\n        type: string\n        default: dev\n"
        val encoded =
            java.util.Base64
                .getEncoder()
                .encodeToString(yaml.toByteArray(Charsets.UTF_8))
        val fileJson =
            """{"name":"ci.yml","path":".github/workflows/ci.yml","type":"file","size":${yaml.length},""" +
                """"encoding":"base64","content":"$encoded"}"""
        fixture(status = 200, body = fileJson).use { fixture ->
            val cache = WorkflowDispatchYamlCache()
            val first =
                loadWorkflowDispatchInspection(
                    client = fixture.client(),
                    accessToken = "test-token",
                    owner = "playertwo1",
                    name = "controlegithub",
                    workflowPath = ".github/workflows/ci.yml",
                    defaultBranch = "main",
                    cache = cache,
                ) as WorkflowDispatchInspectionLoad.Inspected
            assertTrue(first.inspection is WorkflowDispatchInspection.Supported)
            assertEquals(1, fixture.requestCount)

            val second =
                loadWorkflowDispatchInspection(
                    client = fixture.client(),
                    accessToken = "test-token",
                    owner = "playertwo1",
                    name = "controlegithub",
                    workflowPath = ".github/workflows/ci.yml",
                    defaultBranch = "main",
                    cache = cache,
                ) as WorkflowDispatchInspectionLoad.Inspected
            assertTrue(second.inspection is WorkflowDispatchInspection.Supported)
            assertEquals(1, fixture.requestCount)
        }

        fixture(status = 404, body = """{"message":"Not Found"}""").use { fixture ->
            val fallback =
                loadWorkflowDispatchInspection(
                    client = fixture.client(),
                    accessToken = "test-token",
                    owner = "playertwo1",
                    name = "controlegithub",
                    workflowPath = ".github/workflows/missing.yml",
                    defaultBranch = "main",
                ) as WorkflowDispatchInspectionLoad.Inspected
            assertEquals(WorkflowDispatchInspection.Unavailable, fallback.inspection)
        }
    }

    @Test
    fun dispatchWorkflowSerializesInputsAndCustomRefWhenProvided() =
        fixture(status = 204, body = "").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val result =
                actions.dispatchWorkflow(
                    workflowId = 42L,
                    ref = "feature/custom-branch-101",
                    inputs = mapOf("environment" to "production", "dry_run" to "false"),
                )

            assertEquals(GitHubActionRunMutationResult.Success(204), result)
            val body = JSONObject(fixture.requestBody.get())
            assertEquals("feature/custom-branch-101", body.getString("ref"))
            val inputs = body.getJSONObject("inputs")
            assertEquals("production", inputs.getString("environment"))
            assertEquals("false", inputs.getString("dry_run"))
        }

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

    private fun fixture(
        status: Int,
        body: String,
    ): Fixture = Fixture(status, body)

    private class Fixture(
        private val status: Int,
        private val body: String,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requestPath = AtomicReference("")
        val requestMethod = AtomicReference("")
        val requestBody = AtomicReference("")
        val authorizationHeader = AtomicReference("")

        @Volatile var requestCount = 0
            private set

        init {
            server.createContext("/") { exchange ->
                requestCount++
                requestMethod.set(exchange.requestMethod)
                requestPath.set(exchange.requestURI.rawPath)
                authorizationHeader.set(exchange.requestHeaders.getFirst("Authorization") ?: "")
                requestBody.set(exchange.requestBody.use { String(it.readBytes(), Charsets.UTF_8) })
                val bytes = body.toByteArray(Charsets.UTF_8)
                exchange.responseHeaders.add("Content-Type", "application/json")
                if (status == 204) {
                    exchange.sendResponseHeaders(status, -1L)
                } else {
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
            }
            server.start()
        }

        fun client(): GitHubHttpClient = GitHubHttpClient(URI.create("http://127.0.0.1:${server.address.port}/"))

        override fun close() {
            server.stop(0)
        }
    }
}
