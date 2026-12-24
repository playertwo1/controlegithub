@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal enum class WorkflowDispatchInputType {
    STRING,
    BOOLEAN,
    CHOICE,
    NUMBER,
    ENVIRONMENT,
}

internal data class WorkflowDispatchInput(
    val name: String,
    val description: String? = null,
    val required: Boolean = false,
    val defaultValue: String? = null,
    val type: WorkflowDispatchInputType = WorkflowDispatchInputType.STRING,
    val options: List<String> = emptyList(),
)

internal data class WorkflowDispatchConfig(
    val supportsDispatch: Boolean,
    val inputs: List<WorkflowDispatchInput> = emptyList(),
)

internal sealed interface WorkflowDispatchInspection {
    data object Loading : WorkflowDispatchInspection

    data class Supported(
        val inputs: List<WorkflowDispatchInput>,
    ) : WorkflowDispatchInspection

    data object Unsupported : WorkflowDispatchInspection

    data object Unavailable : WorkflowDispatchInspection
}

internal sealed interface WorkflowDispatchInspectionLoad {
    data class Inspected(
        val inspection: WorkflowDispatchInspection,
    ) : WorkflowDispatchInspectionLoad

    data object Unauthorized : WorkflowDispatchInspectionLoad
}

internal class WorkflowDispatchYamlCache {
    private val entries = ConcurrentHashMap<String, WorkflowDispatchInspection>()

    fun key(
        owner: String,
        name: String,
        workflowPath: String,
    ): String = "${owner.lowercase(Locale.ROOT)}/${name.lowercase(Locale.ROOT)}:${workflowPath.trim()}"

    fun get(
        owner: String,
        name: String,
        workflowPath: String,
    ): WorkflowDispatchInspection? = entries[key(owner, name, workflowPath)]

    fun put(
        owner: String,
        name: String,
        workflowPath: String,
        inspection: WorkflowDispatchInspection,
    ) {
        val isCacheable =
            inspection is WorkflowDispatchInspection.Supported ||
                inspection is WorkflowDispatchInspection.Unsupported
        if (isCacheable) {
            entries[key(owner, name, workflowPath)] = inspection
        }
    }
}

@Suppress("LongParameterList")
internal fun loadWorkflowDispatchInspection(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    workflowPath: String,
    defaultBranch: String?,
    cache: WorkflowDispatchYamlCache? = null,
): WorkflowDispatchInspectionLoad {
    val trimmedPath = workflowPath.trim()
    val ref = defaultBranch?.trim().orEmpty()
    val cached = if (trimmedPath.isNotEmpty() && ref.isNotEmpty()) cache?.get(owner, name, trimmedPath) else null
    return when {
        trimmedPath.isEmpty() || ref.isEmpty() -> {
            WorkflowDispatchInspectionLoad.Inspected(WorkflowDispatchInspection.Unavailable)
        }

        cached != null -> {
            WorkflowDispatchInspectionLoad.Inspected(cached)
        }

        else -> {
            fetchAndCacheWorkflowInspection(client, accessToken, owner, name, trimmedPath, ref, cache)
        }
    }
}

@Suppress("LongParameterList")
private fun fetchAndCacheWorkflowInspection(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    workflowPath: String,
    ref: String,
    cache: WorkflowDispatchYamlCache?,
): WorkflowDispatchInspectionLoad =
    when (val loaded = loadCodeListing(client, accessToken, owner, name, workflowPath, ref)) {
        CodeLoad.Unauthorized -> {
            WorkflowDispatchInspectionLoad.Unauthorized
        }

        is CodeLoad.Failed -> {
            WorkflowDispatchInspectionLoad.Inspected(WorkflowDispatchInspection.Unavailable)
        }

        is CodeLoad.Found -> {
            val fileBody = (loaded.listing as? CodeListing.File)?.body as? CodeFileBody.Text
            val config = fileBody?.text?.let(::parseWorkflowDispatchConfig)
            if (config == null) {
                WorkflowDispatchInspectionLoad.Inspected(WorkflowDispatchInspection.Unavailable)
            } else {
                val inspection =
                    if (config.supportsDispatch) {
                        WorkflowDispatchInspection.Supported(config.inputs)
                    } else {
                        WorkflowDispatchInspection.Unsupported
                    }
                cache?.put(owner, name, workflowPath, inspection)
                WorkflowDispatchInspectionLoad.Inspected(inspection)
            }
        }
    }

internal fun parseWorkflowDispatchYaml(yaml: String): WorkflowDispatchConfig {
    val parsed = parseWorkflowDispatchConfig(yaml)
    return parsed ?: WorkflowDispatchConfig(supportsDispatch = false)
}
