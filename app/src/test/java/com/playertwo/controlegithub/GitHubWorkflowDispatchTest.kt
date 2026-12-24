package com.playertwo.controlegithub

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class GitHubWorkflowDispatchTest {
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
    fun parseWorkflowDispatchDetectsAllStandardTriggerFormats() {
        val scalar =
            """
            name: Manual
            on: workflow_dispatch
            jobs: {}
            """.trimIndent()
        assertEquals(WorkflowDispatchConfig(supportsDispatch = true), parseWorkflowDispatchConfig(scalar))

        val flowList =
            """
            name: CI
            on: [push, 'workflow_dispatch', pull_request]
            jobs: {}
            """.trimIndent()
        assertEquals(WorkflowDispatchConfig(supportsDispatch = true), parseWorkflowDispatchConfig(flowList))

        val flowMap =
            """
            name: CI
            on: { push: { branches: [main] }, workflow_dispatch: {} }
            jobs: {}
            """.trimIndent()
        assertEquals(WorkflowDispatchConfig(supportsDispatch = true), parseWorkflowDispatchConfig(flowMap))

        val blockList =
            """
            name: CI
            "on":
              - push
              - workflow_dispatch
            jobs: {}
            """.trimIndent()
        assertEquals(WorkflowDispatchConfig(supportsDispatch = true), parseWorkflowDispatchConfig(blockList))

        val blockMap =
            """
            name: CI
            on:
              push:
                branches: [main]
              workflow_dispatch:
            jobs: {}
            """.trimIndent()
        assertEquals(WorkflowDispatchConfig(supportsDispatch = true), parseWorkflowDispatchConfig(blockMap))
    }

    @Test
    fun parseWorkflowDispatchReturnsFalseForPushOnlyAndIgnoresCommentsOrJobs() {
        val pushOnly =
            """
            name: Android checks
            # workflow_dispatch: disabled intentionally
            on:
              push:
                branches: [main]
              pull_request:
            jobs:
              build:
                if: github.event_name != 'workflow_dispatch'
                runs-on: ubuntu-latest
            """.trimIndent()

        val parsed = parseWorkflowDispatchConfig(pushOnly)
        assertNotNull(parsed)
        assertFalse(parsed!!.supportsDispatch)
        assertTrue(parsed.inputs.isEmpty())
    }

    @Test
    fun parseWorkflowDispatchReturnsNullWhenTopLevelOnIsMissing() {
        assertNull(parseWorkflowDispatchConfig(""))
        assertNull(parseWorkflowDispatchConfig("# only comments\nname: Broken"))
    }

    @Test
    fun parseWorkflowDispatchExtractsStringBooleanAndChoiceInputs() {
        val yaml =
            """
            name: Release
            on:
              workflow_dispatch:
                inputs:
                  version:
                    description: 'Release version: semver #1'
                    required: true
                    default: '2.13.0'
                    type: string
                  dry_run:
                    description: Run without publishing
                    required: false
                    default: true
                    type: boolean
                  target_env:
                    description: >
                      Target deployment
                      environment
                    type: choice
                    required: true
                    default: staging
                    options:
                      - staging
                      - production
              push:
                branches: [main]
            """.trimIndent()

        val config = parseWorkflowDispatchConfig(yaml)!!
        assertTrue(config.supportsDispatch)
        val expected =
            listOf(
                WorkflowDispatchInput("version", "Release version: semver #1", true, "2.13.0"),
                WorkflowDispatchInput(
                    "dry_run",
                    "Run without publishing",
                    false,
                    "true",
                    WorkflowDispatchInputType.BOOLEAN,
                ),
                WorkflowDispatchInput(
                    "target_env",
                    "Target deployment environment",
                    true,
                    "staging",
                    WorkflowDispatchInputType.CHOICE,
                    listOf("staging", "production"),
                ),
            )
        assertEquals(expected, config.inputs)
    }

    @Test
    fun parseWorkflowDispatchExtractsInlineOptionsNumberAndEnvironmentInputs() {
        val yaml =
            """
            name: Deploy
            on:
              workflow_dispatch:
                inputs:
                  channel:
                    type: choice
                    options: [alpha, "beta 1", 'rc''s']
                  retries:
                    type: number
                    default: 3
                  deploy_env:
                    type: environment
            jobs:
              deploy:
                runs-on: ubuntu-latest
            """.trimIndent()

        val config = parseWorkflowDispatchConfig(yaml)
        assertNotNull(config)
        assertTrue(config!!.supportsDispatch)
        assertEquals(3, config.inputs.size)
        assertEquals(
            WorkflowDispatchInput(
                name = "channel",
                type = WorkflowDispatchInputType.CHOICE,
                options = listOf("alpha", "beta 1", "rc's"),
            ),
            config.inputs[0],
        )
        assertEquals(WorkflowDispatchInputType.NUMBER, config.inputs[1].type)
        assertEquals("3", config.inputs[1].defaultValue)
        assertEquals(WorkflowDispatchInputType.ENVIRONMENT, config.inputs[2].type)
    }

    @Test
    fun canDispatchWorkflowWithInspectionGatesActiveAndSupportedStates() {
        val active = GitHubWorkflow(1L, "CI", ".github/workflows/ci.yml", "active")
        val disabled = GitHubWorkflow(2L, "Old", ".github/workflows/old.yml", "disabled_manually")

        assertTrue(canDispatchWorkflow(active, WorkflowDispatchInspection.Supported(emptyList())))
        assertTrue(canDispatchWorkflow(active, WorkflowDispatchInspection.Unavailable))
        assertFalse(canDispatchWorkflow(active, WorkflowDispatchInspection.Unsupported))
        assertFalse(canDispatchWorkflow(active, WorkflowDispatchInspection.Loading))

        assertFalse(canDispatchWorkflow(disabled, WorkflowDispatchInspection.Supported(emptyList())))
        assertFalse(canDispatchWorkflow(disabled, WorkflowDispatchInspection.Unavailable))
    }

    @Test
    fun dialogHelpersFilterRefsValidateRequiredInputsAndBuildPayload() {
        val refs = listOf("main", "release/v2.0", "feature/deep-branch", "v1.0.0")
        assertEquals(refs, filterWorkflowDispatchRefs(refs, "   "))
        assertEquals(listOf("release/v2.0"), filterWorkflowDispatchRefs(refs, "RELEASE"))
        assertEquals(emptyList<String>(), filterWorkflowDispatchRefs(refs, "branch-150"))

        val inputs =
            listOf(
                WorkflowDispatchInput(name = "version", required = true, defaultValue = "1.0.0"),
                WorkflowDispatchInput(name = "notes", required = false, defaultValue = null),
                WorkflowDispatchInput(
                    name = "dry_run",
                    required = false,
                    defaultValue = "true",
                    type = WorkflowDispatchInputType.BOOLEAN,
                ),
                WorkflowDispatchInput(
                    name = "env",
                    required = true,
                    defaultValue = null,
                    type = WorkflowDispatchInputType.CHOICE,
                    options = listOf("staging", "prod"),
                ),
            )
        val initial = initialWorkflowDispatchInputValues(inputs)
        assertEquals("1.0.0", initial["version"])
        assertEquals("", initial["notes"])
        assertEquals("true", initial["dry_run"])
        assertEquals("staging", initial["env"])
        assertEquals(emptyList<String>(), missingRequiredWorkflowDispatchInputs(inputs, initial))

        val missingVersion = initial + ("version" to "   ")
        assertEquals(listOf("version"), missingRequiredWorkflowDispatchInputs(inputs, missingVersion))

        val payload = buildWorkflowDispatchInputsPayload(inputs, initial)
        assertEquals(mapOf("version" to "1.0.0", "dry_run" to "true", "env" to "staging"), payload)
    }

    @Test
    fun fetchWorkflowDispatchConfigParsesAndCachesPerRepositoryAndPath() {
        val yaml =
            """
            name: Release
            on:
              workflow_dispatch:
                inputs:
                  tag:
                    required: true
                    default: v1.0.0
            """.trimIndent()
        val encoded = Base64.getEncoder().encodeToString(yaml.toByteArray(StandardCharsets.UTF_8))
        val contentsBody =
            """{"name":"release.yml","type":"file","encoding":"base64","size":${yaml.length},"content":"$encoded"}"""

        DispatchFixture(status = 200, body = contentsBody).use { fixture ->
            val cache = WorkflowDispatchCache()
            val client = fixture.client()
            val first =
                fetchWorkflowDispatchConfig(
                    client = client,
                    accessToken = "test-token",
                    repository = sampleRepository,
                    workflowPath = ".github/workflows/release.yml",
                    ref = "main",
                    dispatchCache = cache,
                )
            val second =
                fetchWorkflowDispatchConfig(
                    client = client,
                    accessToken = "test-token",
                    repository = sampleRepository,
                    workflowPath = ".github/workflows/release.yml",
                    ref = "main",
                    dispatchCache = cache,
                )
            val offlineCached =
                fetchWorkflowDispatchConfig(
                    client = client,
                    accessToken = "test-token",
                    repository = sampleRepository,
                    workflowPath = ".github/workflows/release.yml",
                    ref = "main",
                    isOffline = true,
                    dispatchCache = cache,
                )

            assertTrue(first is WorkflowDispatchFetchResult.Parsed)
            assertEquals(first, second)
            assertEquals(first, offlineCached)
            assertEquals(1, fixture.requestCount.get())
            assertEquals(
                "/repos/playertwo1/controlegithub/contents/.github/workflows/release.yml?ref=main",
                fixture.requestPathWithQuery.get(),
            )
            val config = (first as WorkflowDispatchFetchResult.Parsed).config
            assertTrue(config.supportsDispatch)
            assertEquals(1, config.inputs.size)
            assertEquals("tag", config.inputs.first().name)
        }
    }

    @Test
    fun fetchWorkflowDispatchConfigFallsBackToUnavailableOnUnreadableYamlOrHttpErrors() {
        DispatchFixture(status = 404, body = """{"message":"Not Found"}""").use { fixture ->
            assertEquals(
                WorkflowDispatchFetchResult.Unavailable,
                fetchWorkflowDispatchConfig(
                    client = fixture.client(),
                    accessToken = "test-token",
                    repository = sampleRepository,
                    workflowPath = ".github/workflows/missing.yml",
                    ref = "main",
                    dispatchCache = WorkflowDispatchCache(),
                ),
            )
        }

        val badYamlEncoded =
            Base64.getEncoder().encodeToString("not a workflow file".toByteArray(StandardCharsets.UTF_8))
        val badContents =
            """{"name":"bad.yml","type":"file","encoding":"base64","size":19,"content":"$badYamlEncoded"}"""
        DispatchFixture(status = 200, body = badContents).use { fixture ->
            val cache = WorkflowDispatchCache()
            assertEquals(
                WorkflowDispatchFetchResult.Unavailable,
                fetchWorkflowDispatchConfig(
                    client = fixture.client(),
                    accessToken = "test-token",
                    repository = sampleRepository,
                    workflowPath = ".github/workflows/bad.yml",
                    ref = null,
                    dispatchCache = cache,
                ),
            )
            assertNull(cache.get(sampleRepository.fullName, ".github/workflows/bad.yml", null))
        }

        DispatchFixture(status = 401, body = """{"message":"Bad credentials"}""").use { fixture ->
            assertEquals(
                WorkflowDispatchFetchResult.Unauthorized,
                fetchWorkflowDispatchConfig(
                    client = fixture.client(),
                    accessToken = "test-token",
                    repository = sampleRepository,
                    workflowPath = ".github/workflows/ci.yml",
                    ref = "main",
                    dispatchCache = WorkflowDispatchCache(),
                ),
            )
        }
    }

    @Test
    fun dispatchWorkflowSendsCustomRefAndInputsObjectWhenProvided() {
        DispatchFixture(status = 204, body = "").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val result =
                actions.dispatchWorkflow(
                    workflowId = 42L,
                    ref = "feature/branch-beyond-100",
                    inputs = mapOf("version" to "2.13.0", "dry_run" to "true"),
                )

            assertEquals(GitHubActionRunMutationResult.Success(204), result)
            val body = JSONObject(fixture.requestBody.get())
            assertEquals("feature/branch-beyond-100", body.getString("ref"))
            val inputs = body.getJSONObject("inputs")
            assertEquals("2.13.0", inputs.getString("version"))
            assertEquals("true", inputs.getString("dry_run"))
        }

        DispatchFixture(status = 204, body = "").use { fixture ->
            val actions = GitHubActionsRepository(fixture.client(), "test-token", sampleRepository)

            val result = actions.dispatchWorkflow(workflowId = 42L, ref = "main")

            assertEquals(GitHubActionRunMutationResult.Success(204), result)
            val body = JSONObject(fixture.requestBody.get())
            assertEquals("main", body.getString("ref"))
            assertFalse(body.has("inputs"))
        }
    }

    private class DispatchFixture(
        private val status: Int,
        private val body: String,
    ) : AutoCloseable {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requestCount = AtomicInteger(0)
        val requestPathWithQuery = AtomicReference("")
        val requestBody = AtomicReference("")

        init {
            server.createContext("/") { exchange ->
                requestCount.incrementAndGet()
                val rawQuery = exchange.requestURI.rawQuery
                val fullPath =
                    if (rawQuery.isNullOrEmpty()) {
                        exchange.requestURI.rawPath
                    } else {
                        "${exchange.requestURI.rawPath}?$rawQuery"
                    }
                requestPathWithQuery.set(fullPath)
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
