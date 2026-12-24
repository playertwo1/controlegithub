@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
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

internal sealed interface WorkflowDispatchFetchResult {
    data class Parsed(
        val config: WorkflowDispatchConfig,
    ) : WorkflowDispatchFetchResult

    data object Unauthorized : WorkflowDispatchFetchResult

    data object Unavailable : WorkflowDispatchFetchResult
}

internal class WorkflowDispatchCache {
    private val entries = ConcurrentHashMap<String, WorkflowDispatchConfig>()

    fun get(
        repositoryFullName: String,
        workflowPath: String,
        ref: String?,
    ): WorkflowDispatchConfig? = entries[cacheKey(repositoryFullName, workflowPath, ref)]

    fun put(
        repositoryFullName: String,
        workflowPath: String,
        ref: String?,
        config: WorkflowDispatchConfig,
    ) {
        entries[cacheKey(repositoryFullName, workflowPath, ref)] = config
    }

    fun clear() {
        entries.clear()
    }

    private fun cacheKey(
        repositoryFullName: String,
        workflowPath: String,
        ref: String?,
    ): String = "${repositoryFullName.lowercase(Locale.ROOT)}::$workflowPath::${ref?.trim().orEmpty()}"
}

internal val DefaultWorkflowDispatchCache = WorkflowDispatchCache()

private const val WORKFLOW_CONTENTS_HTTP_OK = 200

@Suppress("LongParameterList")
internal fun fetchWorkflowDispatchConfig(
    client: GitHubHttpClient,
    accessToken: String,
    repository: GitHubRepository,
    workflowPath: String,
    ref: String? = null,
    isOffline: Boolean = false,
    dispatchCache: WorkflowDispatchCache = DefaultWorkflowDispatchCache,
): WorkflowDispatchFetchResult {
    val trimmedPath = workflowPath.trim()
    val cached =
        if (trimmedPath.isEmpty()) null else dispatchCache.get(repository.fullName, trimmedPath, ref)
    return when {
        trimmedPath.isEmpty() -> {
            WorkflowDispatchFetchResult.Unavailable
        }

        cached != null -> {
            WorkflowDispatchFetchResult.Parsed(cached)
        }

        isOffline -> {
            WorkflowDispatchFetchResult.Unavailable
        }

        else -> {
            val contentsPath = workflowContentsApiPath(repository, trimmedPath, ref)
            when (val result = client.get(contentsPath, accessToken = accessToken).execute()) {
                is GitHubHttpResult.Success -> {
                    val parsed =
                        if (result.statusCode == WORKFLOW_CONTENTS_HTTP_OK) {
                            val listing = runCatching { parseCodeListing(result.body) }.getOrNull()
                            val text = ((listing as? CodeListing.File)?.body as? CodeFileBody.Text)?.text
                            text?.let(::parseWorkflowDispatchConfig)
                        } else {
                            null
                        }
                    if (parsed != null) {
                        dispatchCache.put(repository.fullName, trimmedPath, ref, parsed)
                        WorkflowDispatchFetchResult.Parsed(parsed)
                    } else {
                        WorkflowDispatchFetchResult.Unavailable
                    }
                }

                is GitHubHttpResult.Failure -> {
                    if (result.error == GitHubHttpError.UNAUTHORIZED) {
                        WorkflowDispatchFetchResult.Unauthorized
                    } else {
                        WorkflowDispatchFetchResult.Unavailable
                    }
                }
            }
        }
    }
}

private fun workflowContentsApiPath(
    repository: GitHubRepository,
    workflowPath: String,
    ref: String?,
): String {
    val owner = encodeDispatchPathSegment(repository.owner)
    val repoName = encodeDispatchPathSegment(repository.name)
    val suffix =
        workflowPath
            .split('/')
            .filter(String::isNotEmpty)
            .joinToString("/") { encodeDispatchPathSegment(it) }
    val base = "/repos/$owner/$repoName/contents/$suffix"
    val trimmedRef = ref?.trim().orEmpty()
    return if (trimmedRef.isEmpty()) base else "$base?ref=${encodeDispatchPathSegment(trimmedRef)}"
}

private fun encodeDispatchPathSegment(value: String): String {
    val encoded = URLEncoder.encode(value, StandardCharsets.UTF_8.name())
    return encoded.replace("+", "%20")
}

internal fun filterWorkflowDispatchRefs(
    refs: List<String>,
    query: String,
): List<String> {
    val trimmed = query.trim()
    return if (trimmed.isEmpty()) refs else refs.filter { it.contains(trimmed, ignoreCase = true) }
}

internal fun initialWorkflowDispatchInputValues(inputs: List<WorkflowDispatchInput>): Map<String, String> =
    buildMap {
        inputs.forEach { input ->
            val initial =
                when (input.type) {
                    WorkflowDispatchInputType.BOOLEAN -> {
                        if (input.defaultValue.equals("true", ignoreCase = true)) "true" else "false"
                    }

                    WorkflowDispatchInputType.CHOICE -> {
                        val defaultChoice = input.defaultValue?.takeIf { it in input.options }
                        defaultChoice
                            ?: if (input.required) input.options.firstOrNull().orEmpty() else ""
                    }

                    WorkflowDispatchInputType.STRING,
                    WorkflowDispatchInputType.NUMBER,
                    WorkflowDispatchInputType.ENVIRONMENT,
                    -> {
                        input.defaultValue.orEmpty()
                    }
                }
            put(input.name, initial)
        }
    }

internal fun missingRequiredWorkflowDispatchInputs(
    inputs: List<WorkflowDispatchInput>,
    values: Map<String, String>,
): List<String> =
    inputs
        .filter { input ->
            input.required &&
                input.type != WorkflowDispatchInputType.BOOLEAN &&
                values[input.name].orEmpty().trim().isEmpty()
        }.map(WorkflowDispatchInput::name)

internal fun buildWorkflowDispatchInputsPayload(
    inputs: List<WorkflowDispatchInput>,
    values: Map<String, String>,
): Map<String, String> =
    buildMap {
        inputs.forEach { input ->
            val raw = values[input.name]
            when (input.type) {
                WorkflowDispatchInputType.BOOLEAN -> {
                    val boolText = if (raw.equals("true", ignoreCase = true)) "true" else "false"
                    put(input.name, boolText)
                }

                else -> {
                    val value = raw.orEmpty()
                    if (value.isNotEmpty() || input.required) {
                        put(input.name, value)
                    }
                }
            }
        }
    }

/**
 * Parses a GitHub Actions workflow YAML document to detect `on.workflow_dispatch`
 * and extract any declared `inputs`.
 *
 * Returns `null` if no top-level `on:` trigger declaration is found (for example,
 * empty or unrecognized file content), so callers can fall back gracefully.
 */
internal fun parseWorkflowDispatchConfig(yaml: String): WorkflowDispatchConfig? {
    val lines =
        yaml
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .split('\n')
            .map(::YamlLine)

    val onIndex = findTopLevelOnIndex(lines)
    return if (onIndex == null) {
        null
    } else {
        val onLine = lines[onIndex]
        val inlineValue = extractKeyValue(onLine.content)?.second.orEmpty().trim()
        if (inlineValue.isNotEmpty()) {
            parseInlineOnValue(inlineValue)
        } else {
            parseBlockOnSection(lines, onIndex + 1, onLine.indent)
        }
    }
}

private data class YamlLine(
    val raw: String,
) {
    val indent: Int = countIndent(raw)
    val content: String = stripYamlComment(raw.substring(indent)).trimEnd()
    val isBlankOrComment: Boolean = content.isEmpty()
}

private class QuoteState {
    var inSingle: Boolean = false
    var inDouble: Boolean = false

    val isQuoted: Boolean
        get() = inSingle || inDouble

    fun consume(
        text: String,
        index: Int,
    ): Int {
        val ch = text[index]
        return when {
            ch == '\'' && !inDouble -> {
                if (inSingle && index + 1 < text.length && text[index + 1] == '\'') {
                    2
                } else {
                    inSingle = !inSingle
                    1
                }
            }

            ch == '"' && !inSingle -> {
                inDouble = !inDouble
                1
            }

            ch == '\\' && inDouble && index + 1 < text.length -> {
                2
            }

            else -> {
                0
            }
        }
    }
}

private fun countIndent(line: String): Int {
    val leading = line.takeWhile { it == ' ' || it == '\t' }
    return leading.sumOf { if (it == '\t') 2 else 1 }
}

private fun stripYamlComment(text: String): String {
    val state = QuoteState()
    var i = 0
    while (i < text.length) {
        val step = state.consume(text, i)
        if (step > 0) {
            i += step
        } else if (isYamlCommentStart(text, i, state.isQuoted)) {
            return text.substring(0, i)
        } else {
            i++
        }
    }
    return text
}

private fun isYamlCommentStart(
    text: String,
    index: Int,
    isQuoted: Boolean,
): Boolean = !isQuoted && text[index] == '#' && (index == 0 || text[index - 1].isWhitespace())

private fun findTopLevelOnIndex(lines: List<YamlLine>): Int? =
    lines.indices.firstOrNull { index ->
        val line = lines[index]
        !line.isBlankOrComment &&
            line.indent == 0 &&
            extractKeyValue(line.content)?.first?.let(::unquoteYamlScalar) == "on"
    }

private fun parseInlineOnValue(inlineValue: String): WorkflowDispatchConfig {
    val supports =
        when {
            inlineValue.startsWith("[") && inlineValue.endsWith("]") -> {
                parseFlowSequence(inlineValue).any { it == "workflow_dispatch" }
            }

            inlineValue.startsWith("{") && inlineValue.endsWith("}") -> {
                parseFlowMapKeys(inlineValue).any { it == "workflow_dispatch" }
            }

            else -> {
                unquoteYamlScalar(inlineValue) == "workflow_dispatch"
            }
        }
    return WorkflowDispatchConfig(supportsDispatch = supports)
}

private fun parseBlockOnSection(
    lines: List<YamlLine>,
    startIndex: Int,
    onIndent: Int,
): WorkflowDispatchConfig {
    var index = startIndex
    var triggerIndent: Int? = null
    var found: WorkflowDispatchConfig? = null
    while (index < lines.size && found == null) {
        val line = lines[index]
        if (line.isBlankOrComment) {
            index++
        } else if (line.indent <= onIndent) {
            break
        } else {
            if (triggerIndent == null) triggerIndent = line.indent
            if (line.indent == triggerIndent) {
                found = matchWorkflowDispatchTrigger(lines, index, line)
            }
            index++
        }
    }
    return found ?: WorkflowDispatchConfig(supportsDispatch = false)
}

private fun matchWorkflowDispatchTrigger(
    lines: List<YamlLine>,
    index: Int,
    line: YamlLine,
): WorkflowDispatchConfig? =
    if (line.content.startsWith("-")) {
        val item = unquoteYamlScalar(line.content.removePrefix("-").trim())
        if (item == "workflow_dispatch") WorkflowDispatchConfig(supportsDispatch = true) else null
    } else {
        val pair = extractKeyValue(line.content)
        if (pair != null && unquoteYamlScalar(pair.first) == "workflow_dispatch") {
            val inputs = parseWorkflowDispatchInputs(lines, index + 1, line.indent)
            WorkflowDispatchConfig(supportsDispatch = true, inputs = inputs)
        } else {
            null
        }
    }

private fun parseWorkflowDispatchInputs(
    lines: List<YamlLine>,
    startIndex: Int,
    dispatchIndent: Int,
): List<WorkflowDispatchInput> {
    var index = startIndex
    var inputs: List<WorkflowDispatchInput>? = null
    while (index < lines.size && inputs == null) {
        val line = lines[index]
        if (line.isBlankOrComment) {
            index++
        } else if (line.indent <= dispatchIndent) {
            break
        } else {
            val pair = extractKeyValue(line.content)
            if (pair != null && unquoteYamlScalar(pair.first) == "inputs") {
                inputs = parseInputsMap(lines, index + 1, line.indent)
            }
            index++
        }
    }
    return inputs.orEmpty()
}

private fun parseInputsMap(
    lines: List<YamlLine>,
    startIndex: Int,
    inputsIndent: Int,
): List<WorkflowDispatchInput> {
    val result = mutableListOf<WorkflowDispatchInput>()
    var index = startIndex
    var entryIndent: Int? = null
    while (index < lines.size) {
        val line = lines[index]
        if (line.isBlankOrComment) {
            index++
        } else if (line.indent <= inputsIndent) {
            break
        } else {
            if (entryIndent == null) entryIndent = line.indent
            index = parseInputEntryIfMatching(lines, index, entryIndent, result)
        }
    }
    return result
}

private fun parseInputEntryIfMatching(
    lines: List<YamlLine>,
    index: Int,
    entryIndent: Int,
    result: MutableList<WorkflowDispatchInput>,
): Int {
    val line = lines[index]
    val pair = if (line.indent == entryIndent) extractKeyValue(line.content) else null
    return if (pair != null) {
        val inputName = unquoteYamlScalar(pair.first).trim()
        val (input, nextIndex) = parseSingleInput(inputName, lines, index + 1, entryIndent)
        if (inputName.isNotEmpty()) result.add(input)
        nextIndex
    } else {
        index + 1
    }
}

private data class InputBuilder(
    var description: String? = null,
    var required: Boolean = false,
    var defaultValue: String? = null,
    var type: WorkflowDispatchInputType = WorkflowDispatchInputType.STRING,
    var options: List<String> = emptyList(),
)

private data class InputFieldContext(
    val lines: List<YamlLine>,
    val lineIndex: Int,
    val fieldIndent: Int,
)

private fun parseSingleInput(
    name: String,
    lines: List<YamlLine>,
    startIndex: Int,
    inputIndent: Int,
): Pair<WorkflowDispatchInput, Int> {
    val builder = InputBuilder()
    var index = startIndex
    var fieldIndent: Int? = null
    while (index < lines.size) {
        val line = lines[index]
        if (line.isBlankOrComment) {
            index++
        } else if (line.indent <= inputIndent) {
            break
        } else {
            if (fieldIndent == null) fieldIndent = line.indent
            val pair = if (line.indent == fieldIndent) extractKeyValue(line.content) else null
            index =
                if (pair != null) {
                    applyInputField(
                        builder = builder,
                        fieldKey = unquoteYamlScalar(pair.first),
                        rawValue = pair.second.trim(),
                        context = InputFieldContext(lines, index, fieldIndent),
                    )
                } else {
                    index + 1
                }
        }
    }
    return WorkflowDispatchInput(
        name = name,
        description = builder.description,
        required = builder.required,
        defaultValue = builder.defaultValue,
        type = builder.type,
        options = builder.options,
    ) to index
}

private fun applyInputField(
    builder: InputBuilder,
    fieldKey: String,
    rawValue: String,
    context: InputFieldContext,
): Int {
    var nextIndex = context.lineIndex + 1
    when (fieldKey) {
        "description" -> {
            if (isBlockScalarIndicator(rawValue)) {
                val (text, afterBlock) =
                    readBlockScalar(context.lines, context.lineIndex + 1, context.fieldIndent)
                builder.description = text.takeIf(String::isNotBlank)
                nextIndex = afterBlock
            } else {
                builder.description = unquoteYamlScalar(rawValue).takeIf(String::isNotBlank)
            }
        }

        "required" -> {
            builder.required = unquoteYamlScalar(rawValue).equals("true", ignoreCase = true)
        }

        "default" -> {
            builder.defaultValue = unquoteYamlScalar(rawValue)
        }

        "type" -> {
            builder.type = parseInputType(unquoteYamlScalar(rawValue))
        }

        "options" -> {
            if (rawValue.startsWith("[") && rawValue.endsWith("]")) {
                builder.options = parseFlowSequence(rawValue)
            } else {
                val (parsedOptions, afterList) =
                    readBlockSequence(context.lines, context.lineIndex + 1, context.fieldIndent)
                builder.options = parsedOptions
                nextIndex = afterList
            }
        }
    }
    return nextIndex
}

private fun parseInputType(rawType: String): WorkflowDispatchInputType =
    when (rawType.lowercase(Locale.ROOT)) {
        "boolean" -> WorkflowDispatchInputType.BOOLEAN
        "choice" -> WorkflowDispatchInputType.CHOICE
        "number" -> WorkflowDispatchInputType.NUMBER
        "environment" -> WorkflowDispatchInputType.ENVIRONMENT
        else -> WorkflowDispatchInputType.STRING
    }

private fun isBlockScalarIndicator(value: String): Boolean =
    value == "|" || value == "|-" || value == "|+" ||
        value == ">" || value == ">-" || value == ">+"

private fun readBlockScalar(
    lines: List<YamlLine>,
    startIndex: Int,
    parentIndent: Int,
): Pair<String, Int> {
    val parts = mutableListOf<String>()
    var index = startIndex
    while (index < lines.size) {
        val line = lines[index]
        if (line.raw.isBlank()) {
            index++
        } else if (line.indent <= parentIndent) {
            break
        } else {
            parts.add(line.raw.substring(line.indent).trimEnd())
            index++
        }
    }
    return parts.joinToString(" ").trim() to index
}

private fun readBlockSequence(
    lines: List<YamlLine>,
    startIndex: Int,
    parentIndent: Int,
): Pair<List<String>, Int> {
    val items = mutableListOf<String>()
    var index = startIndex
    while (index < lines.size) {
        val line = lines[index]
        if (line.isBlankOrComment) {
            index++
        } else if (line.indent <= parentIndent) {
            break
        } else {
            extractSequenceItem(line.content)?.let(items::add)
            index++
        }
    }
    return items to index
}

private fun extractSequenceItem(content: String): String? =
    if (content.startsWith("-")) {
        unquoteYamlScalar(content.removePrefix("-").trim()).takeIf(String::isNotEmpty)
    } else {
        null
    }

private fun extractKeyValue(content: String): Pair<String, String>? {
    if (content.startsWith("-")) return null
    val colonIndex = findUnquotedMappingColon(content)
    return if (colonIndex < 0) {
        null
    } else {
        val key = content.substring(0, colonIndex).trim()
        val value = if (colonIndex + 1 == content.length) "" else content.substring(colonIndex + 1)
        key to value
    }
}

private fun findUnquotedMappingColon(content: String): Int {
    val state = QuoteState()
    var i = 0
    while (i < content.length) {
        val step = state.consume(content, i)
        if (step > 0) {
            i += step
        } else if (isMappingColon(content, i, state.isQuoted)) {
            return i
        } else {
            i++
        }
    }
    return -1
}

private fun isMappingColon(
    content: String,
    index: Int,
    isQuoted: Boolean,
): Boolean {
    if (isQuoted || content[index] != ':') return false
    val atEnd = index + 1 == content.length
    return atEnd || content[index + 1].isWhitespace()
}

private fun parseFlowSequence(raw: String): List<String> {
    val inner = raw.removePrefix("[").removeSuffix("]").trim()
    return if (inner.isEmpty()) {
        emptyList()
    } else {
        splitFlowEntries(inner).map(::unquoteYamlScalar).filter(String::isNotEmpty)
    }
}

private fun parseFlowMapKeys(raw: String): List<String> {
    val inner = raw.removePrefix("{").removeSuffix("}").trim()
    return if (inner.isEmpty()) {
        emptyList()
    } else {
        splitFlowEntries(inner).mapNotNull { entry ->
            extractKeyValue(entry)?.first?.let(::unquoteYamlScalar)?.takeIf(String::isNotEmpty)
        }
    }
}

private fun splitFlowEntries(text: String): List<String> {
    val parts = mutableListOf<String>()
    val current = StringBuilder()
    val state = QuoteState()
    var depth = 0
    var i = 0
    while (i < text.length) {
        val step = state.consume(text, i)
        if (step > 0) {
            current.append(text, i, i + step)
            i += step
        } else {
            val ch = text[i]
            depth = updateFlowDepth(depth, ch, state.isQuoted)
            if (ch == ',' && !state.isQuoted && depth == 0) {
                parts.add(current.toString().trim())
                current.clear()
            } else {
                current.append(ch)
            }
            i++
        }
    }
    val tail = current.toString().trim()
    if (tail.isNotEmpty()) parts.add(tail)
    return parts
}

private fun updateFlowDepth(
    currentDepth: Int,
    ch: Char,
    isQuoted: Boolean,
): Int =
    when {
        isQuoted -> currentDepth
        ch == '{' || ch == '[' -> currentDepth + 1
        (ch == '}' || ch == ']') && currentDepth > 0 -> currentDepth - 1
        else -> currentDepth
    }

private fun unquoteYamlScalar(raw: String): String {
    val trimmed = raw.trim()
    return when {
        trimmed.length >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'") -> {
            trimmed.substring(1, trimmed.length - 1).replace("''", "'")
        }

        trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"") -> {
            unescapeDoubleQuoted(trimmed.substring(1, trimmed.length - 1))
        }

        else -> {
            trimmed
        }
    }
}

private fun unescapeDoubleQuoted(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch == '\\' && i + 1 < text.length) {
            when (val next = text[i + 1]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                '"' -> out.append('"')
                '\\' -> out.append('\\')
                else -> out.append(next)
            }
            i += 2
        } else {
            out.append(ch)
            i++
        }
    }
    return out.toString()
}
