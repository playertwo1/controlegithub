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
            if (fileBody == null) {
                WorkflowDispatchInspectionLoad.Inspected(WorkflowDispatchInspection.Unavailable)
            } else {
                val config = parseWorkflowDispatchYaml(fileBody.text)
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

private data class YamlLine(
    val indent: Int,
    val text: String,
)

private fun parseYamlLines(yaml: String): List<YamlLine> =
    yaml.lines().mapNotNull { raw ->
        val stripped = stripYamlComment(raw)
        if (stripped.isBlank()) {
            null
        } else {
            YamlLine(indent = countLeadingSpaces(raw), text = stripped.trim())
        }
    }

internal fun parseWorkflowDispatchYaml(yaml: String): WorkflowDispatchConfig {
    val lines = parseYamlLines(yaml)
    val onIndex =
        lines.indexOfFirst { line ->
            line.indent == 0 && splitYamlKeyValue(line.text)?.let { unquoteYamlScalar(it.first) == "on" } == true
        }
    if (onIndex < 0) return WorkflowDispatchConfig(supportsDispatch = false)
    val inlineValue = splitYamlKeyValue(lines[onIndex].text)?.second.orEmpty().trim()
    return if (inlineValue.isNotEmpty()) {
        parseInlineOnValue(inlineValue)
    } else {
        parseOnBlock(lines, onIndex + 1)
    }
}

private fun parseInlineOnValue(value: String): WorkflowDispatchConfig =
    when {
        value.startsWith("[") && value.endsWith("]") -> {
            WorkflowDispatchConfig(supportsDispatch = parseInlineYamlList(value).any { it == "workflow_dispatch" })
        }

        value.startsWith("{") && value.endsWith("}") -> {
            val inner = value.substring(1, value.length - 1)
            val hasDispatch =
                inner.split(',').any { entry ->
                    unquoteYamlScalar(entry.substringBefore(':').trim()) == "workflow_dispatch"
                }
            WorkflowDispatchConfig(supportsDispatch = hasDispatch)
        }

        else -> {
            WorkflowDispatchConfig(supportsDispatch = unquoteYamlScalar(value) == "workflow_dispatch")
        }
    }

private fun parseOnBlock(
    lines: List<YamlLine>,
    startIndex: Int,
): WorkflowDispatchConfig {
    val block = lines.drop(startIndex).takeWhile { it.indent > 0 }
    val blockIndent = block.firstOrNull()?.indent
    val matched =
        blockIndent?.let { indent ->
            block.indices.firstNotNullOfOrNull { index ->
                if (block[index].indent == indent) matchOnEntry(block, index, indent) else null
            }
        }
    return matched ?: WorkflowDispatchConfig(supportsDispatch = false)
}

private fun matchOnEntry(
    block: List<YamlLine>,
    index: Int,
    blockIndent: Int,
): WorkflowDispatchConfig? {
    val text = block[index].text
    return if (text.startsWith("-")) {
        val item = unquoteYamlScalar(text.removePrefix("-").trim())
        if (item == "workflow_dispatch") WorkflowDispatchConfig(supportsDispatch = true) else null
    } else {
        val keyValue = splitYamlKeyValue(text)
        if (keyValue != null && unquoteYamlScalar(keyValue.first) == "workflow_dispatch") {
            val inputs = parseWorkflowDispatchBlock(block, index + 1, blockIndent)
            WorkflowDispatchConfig(supportsDispatch = true, inputs = inputs)
        } else {
            null
        }
    }
}

private fun parseWorkflowDispatchBlock(
    lines: List<YamlLine>,
    startIndex: Int,
    dispatchIndent: Int,
): List<WorkflowDispatchInput> {
    val section = lines.drop(startIndex).takeWhile { it.indent > dispatchIndent }
    val inputsIndex =
        section.indexOfFirst { line ->
            splitYamlKeyValue(line.text)?.let { unquoteYamlScalar(it.first) == "inputs" } == true
        }
    return if (inputsIndex < 0) {
        emptyList()
    } else {
        parseInputsBlock(section, inputsIndex + 1, section[inputsIndex].indent)
    }
}

private fun parseInputsBlock(
    lines: List<YamlLine>,
    startIndex: Int,
    inputsIndent: Int,
): List<WorkflowDispatchInput> {
    val section = lines.drop(startIndex).takeWhile { it.indent > inputsIndent }
    val inputNameIndent = section.firstOrNull()?.indent ?: return emptyList()
    val result = mutableListOf<WorkflowDispatchInput>()
    var index = 0
    while (index < section.size) {
        val line = section[index]
        val keyValue = if (line.indent == inputNameIndent) splitYamlKeyValue(line.text) else null
        if (keyValue != null) {
            val inputName = unquoteYamlScalar(keyValue.first)
            val (parsedInput, nextIndex) = parseSingleInput(inputName, section, index + 1, inputNameIndent)
            if (inputName.isNotEmpty()) result.add(parsedInput)
            index = nextIndex
        } else {
            index++
        }
    }
    return result
}

private class MutableDispatchInput(
    val name: String,
) {
    var description: String? = null
    var required: Boolean = false
    var defaultValue: String? = null
    var type: WorkflowDispatchInputType = WorkflowDispatchInputType.STRING
    val options: MutableList<String> = mutableListOf()

    fun build(): WorkflowDispatchInput =
        WorkflowDispatchInput(
            name = name,
            description = description,
            required = required,
            defaultValue = defaultValue,
            type = type,
            options = options,
        )
}

private fun parseSingleInput(
    name: String,
    lines: List<YamlLine>,
    startIndex: Int,
    inputIndent: Int,
): Pair<WorkflowDispatchInput, Int> {
    val body = lines.drop(startIndex).takeWhile { it.indent > inputIndent }
    val builder = MutableDispatchInput(name)
    var index = 0
    while (index < body.size) {
        index = applyInputField(body, index, builder)
    }
    return builder.build() to (startIndex + body.size)
}

private fun applyInputField(
    body: List<YamlLine>,
    index: Int,
    builder: MutableDispatchInput,
): Int {
    val line = body[index]
    val keyValue = splitYamlKeyValue(line.text) ?: return index + 1
    val fieldKey = unquoteYamlScalar(keyValue.first).lowercase(Locale.ROOT)
    val fieldVal = keyValue.second.trim()
    return when (fieldKey) {
        "description" -> {
            builder.description = unquoteYamlScalar(fieldVal).ifEmpty { null }
            index + 1
        }

        "required" -> {
            builder.required = unquoteYamlScalar(fieldVal).equals("true", ignoreCase = true)
            index + 1
        }

        "default" -> {
            builder.defaultValue = unquoteYamlScalar(fieldVal)
            index + 1
        }

        "type" -> {
            builder.type = parseInputType(unquoteYamlScalar(fieldVal))
            index + 1
        }

        "options" -> {
            parseInputOptionsField(body, index, line.indent, fieldVal, builder.options)
        }

        else -> {
            index + 1
        }
    }
}

private fun parseInputOptionsField(
    body: List<YamlLine>,
    index: Int,
    fieldIndent: Int,
    fieldVal: String,
    target: MutableList<String>,
): Int =
    if (fieldVal.startsWith("[") && fieldVal.endsWith("]")) {
        target.addAll(parseInlineYamlList(fieldVal))
        index + 1
    } else {
        val (parsedOptions, nextIndex) = parseBlockYamlList(body, index + 1, fieldIndent)
        target.addAll(parsedOptions)
        nextIndex
    }

private fun parseBlockYamlList(
    lines: List<YamlLine>,
    startIndex: Int,
    parentIndent: Int,
): Pair<List<String>, Int> {
    val entries =
        lines
            .drop(startIndex)
            .takeWhile { it.indent > parentIndent && it.text.startsWith("-") }
    val items =
        entries.mapNotNull { entry ->
            unquoteYamlScalar(entry.text.removePrefix("-").trim()).ifEmpty { null }
        }
    return items to (startIndex + entries.size)
}

private fun parseInlineYamlList(raw: String): List<String> {
    val inner = raw.removePrefix("[").removeSuffix("]").trim()
    if (inner.isEmpty()) return emptyList()
    val result = mutableListOf<String>()
    val current = StringBuilder()
    var quote: Char? = null
    for (ch in inner) {
        when {
            quote != null -> {
                if (ch == quote) quote = null else current.append(ch)
            }

            ch == '\'' || ch == '"' -> {
                quote = ch
            }

            ch == ',' -> {
                val item = current.toString().trim()
                if (item.isNotEmpty()) result.add(item)
                current.clear()
            }

            else -> {
                current.append(ch)
            }
        }
    }
    val tail = current.toString().trim()
    if (tail.isNotEmpty()) result.add(tail)
    return result
}

private fun parseInputType(raw: String): WorkflowDispatchInputType =
    when (raw.lowercase(Locale.ROOT)) {
        "boolean" -> WorkflowDispatchInputType.BOOLEAN
        "choice" -> WorkflowDispatchInputType.CHOICE
        "number" -> WorkflowDispatchInputType.NUMBER
        "environment" -> WorkflowDispatchInputType.ENVIRONMENT
        else -> WorkflowDispatchInputType.STRING
    }

private fun countLeadingSpaces(line: String): Int {
    var count = 0
    for (ch in line) {
        when (ch) {
            ' ' -> count++
            '\t' -> count += 2
            else -> break
        }
    }
    return count
}

private fun stripYamlComment(line: String): String {
    var quote: Char? = null
    for (index in line.indices) {
        val ch = line[index]
        if (quote != null) {
            if (ch == quote) quote = null
        } else if (ch == '\'' || ch == '"') {
            quote = ch
        } else if (ch == '#' && (index == 0 || line[index - 1].isWhitespace())) {
            return line.substring(0, index)
        }
    }
    return line
}

private fun splitYamlKeyValue(trimmed: String): Pair<String, String>? {
    val colonIndex = findUnquotedColonIndex(trimmed) ?: return null
    val key = trimmed.substring(0, colonIndex).trim()
    val value = trimmed.substring(colonIndex + 1).trim()
    return if (key.isNotEmpty()) key to value else null
}

private fun findUnquotedColonIndex(text: String): Int? {
    var quote: Char? = null
    for (index in text.indices) {
        val ch = text[index]
        val isSeparatorColon =
            quote == null && ch == ':' && (index + 1 == text.length || text[index + 1].isWhitespace())
        if (isSeparatorColon) return index
        quote =
            when {
                quote != null && ch == quote -> null
                quote == null && (ch == '\'' || ch == '"') -> ch
                else -> quote
            }
    }
    return null
}

private fun unquoteYamlScalar(raw: String): String {
    val trimmed = raw.trim()
    val isDoubleQuoted = trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')
    val isSingleQuoted = trimmed.length >= 2 && trimmed.startsWith('\'') && trimmed.endsWith('\'')
    return if (isDoubleQuoted || isSingleQuoted) {
        trimmed.substring(1, trimmed.length - 1)
    } else {
        trimmed
    }
}
