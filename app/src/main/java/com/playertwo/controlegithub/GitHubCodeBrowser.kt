package com.playertwo.controlegithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale
import java.util.PriorityQueue

internal const val MAX_CODE_FILE_BYTES = 1_048_576
internal const val MAX_CODE_SEARCH_RESULTS = 1_000
internal const val GITHUB_TEXT_MATCH_ACCEPT = "application/vnd.github.text-match+json"
private const val DEFAULT_CODE_SEARCH_PER_PAGE = 30
private const val MAX_CODE_SEARCH_PER_PAGE = 100
private const val MAX_TREE_FILTER_RESULTS = 100
private const val CODE_HTTP_OK = 200
private const val CODE_HTTP_FORBIDDEN = 403

internal enum class CodeLanguage { KOTLIN, JAVA, JAVASCRIPT, PYTHON, JSON, XML, YAML, MARKDOWN, PLAIN }

internal enum class CodeEntryKind { DIR, FILE, OTHER }

internal enum class CodeTokenKind { KEYWORD, STRING, COMMENT }

internal data class CodeEntry(
    val name: String,
    val path: String,
    val kind: CodeEntryKind,
    val rawType: String? = null,
)

internal fun codeEntryTypeLabel(entry: CodeEntry): String =
    when (entry.rawType?.lowercase(Locale.ROOT)) {
        "symlink" -> "Symlink"
        "submodule" -> "Submódulo"
        else -> "Especial"
    }

internal data class CodeToken(
    val start: Int,
    val end: Int,
    val kind: CodeTokenKind,
)

internal sealed interface CodeFileBody {
    data class Text(
        val text: String,
        val language: CodeLanguage,
        val htmlUrl: String? = null,
    ) : CodeFileBody

    data class Unavailable(
        val htmlUrl: String?,
    ) : CodeFileBody
}

internal fun validateCodeHtmlUrl(rawUrl: String?): String? =
    rawUrl
        ?.trim()
        ?.takeIf { it.length > "https://".length && it.startsWith("https://") && it.none(Char::isWhitespace) }

internal sealed interface CodeListing {
    data class Directory(
        val entries: List<CodeEntry>,
    ) : CodeListing

    data class File(
        val body: CodeFileBody,
    ) : CodeListing
}

internal sealed interface CodeLoad {
    data class Found(
        val listing: CodeListing,
    ) : CodeLoad

    data object Unauthorized : CodeLoad

    data class Failed(
        val message: String,
    ) : CodeLoad
}

internal sealed interface RefLoad {
    data class Found(
        val names: List<String>,
    ) : RefLoad

    data object Unauthorized : RefLoad

    data object Failed : RefLoad
}

internal sealed interface CodeRefsLoad {
    data class Loaded(
        val refs: List<String>,
        val partialFailure: Boolean,
    ) : CodeRefsLoad

    data object Unauthorized : CodeRefsLoad
}

internal data class CodeSearchMatch(
    val name: String,
    val path: String,
    val snippets: List<String> = emptyList(),
)

internal data class CodeSearchPage(
    val items: List<CodeSearchMatch>,
    val totalCount: Int,
)

internal sealed interface CodeSearchLoad {
    data class Found(
        val page: CodeSearchPage,
    ) : CodeSearchLoad

    data object Unauthorized : CodeSearchLoad

    data class RateLimited(
        val message: String,
    ) : CodeSearchLoad

    data class Failed(
        val message: String,
    ) : CodeSearchLoad
}

internal class IndexedRepoTreePath(
    val path: String,
    val lowerPath: String,
    val fileNameStart: Int,
)

internal class RepoTreeIndex(
    val entries: List<IndexedRepoTreePath>,
)

internal data class RepoTreeFiles(
    val paths: List<String>,
    val truncated: Boolean,
) {
    val searchIndex: RepoTreeIndex = buildRepoTreeIndex(paths)
}

internal sealed interface RepoTreeLoad {
    data class Found(
        val tree: RepoTreeFiles,
    ) : RepoTreeLoad

    data object Unauthorized : RepoTreeLoad

    data class RateLimited(
        val message: String,
    ) : RepoTreeLoad

    data class Failed(
        val message: String,
    ) : RepoTreeLoad
}

internal fun codeLanguage(name: String): CodeLanguage =
    when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "kt", "kts" -> CodeLanguage.KOTLIN
        "java" -> CodeLanguage.JAVA
        "js", "jsx", "mjs", "cjs", "ts", "tsx" -> CodeLanguage.JAVASCRIPT
        "py" -> CodeLanguage.PYTHON
        "json" -> CodeLanguage.JSON
        "xml" -> CodeLanguage.XML
        "yml", "yaml" -> CodeLanguage.YAML
        "md", "markdown" -> CodeLanguage.MARKDOWN
        else -> CodeLanguage.PLAIN
    }

internal fun githubContentsPath(
    owner: String,
    name: String,
    path: String,
    ref: String,
): String {
    val root = "/repos/${encodeSegment(owner)}/${encodeSegment(name)}/contents"
    val suffix = path.split('/').filter(String::isNotEmpty).joinToString("/") { encodeSegment(it) }
    val target = if (suffix.isEmpty()) root else "$root/$suffix"
    return "$target?ref=${encodeSegment(ref)}"
}

internal fun githubRefListPath(
    owner: String,
    name: String,
    kind: String,
): String {
    require(kind == "branches" || kind == "tags")
    return "/repos/${encodeSegment(owner)}/${encodeSegment(name)}/$kind?per_page=100"
}

internal fun githubRepoCodeSearchPath(
    owner: String,
    name: String,
    query: String,
    page: Int = 1,
    perPage: Int = DEFAULT_CODE_SEARCH_PER_PAGE,
): String {
    val trimmedQuery = query.trim()
    require(trimmedQuery.isNotEmpty())
    require(page >= 1)
    require(perPage in 1..MAX_CODE_SEARCH_PER_PAGE)
    val fullQuery = "$trimmedQuery repo:${owner.trim()}/${name.trim()}"
    val encodedQuery = URLEncoder.encode(fullQuery, StandardCharsets.UTF_8.name())
    return "/search/code?q=$encodedQuery&page=$page&per_page=$perPage"
}

internal fun parseRepoCodeSearch(json: String): CodeSearchPage {
    val root = JSONObject(json)
    val itemsArray = root.opt("items") as? JSONArray ?: throw IOException("Resposta de busca de código inválida")
    val totalCount = root.optInt("total_count", itemsArray.length()).coerceAtLeast(0)
    val items =
        buildList {
            for (index in 0 until itemsArray.length()) {
                val item = itemsArray.optJSONObject(index) ?: throw IOException("Item de busca de código inválido")
                val path = item.optString("path").trim()
                if (path.isEmpty()) continue
                val name = item.optString("name").trim().ifEmpty { path.substringAfterLast('/') }
                val snippets =
                    buildList {
                        val matches = item.optJSONArray("text_matches")
                        if (matches != null) {
                            for (matchIndex in 0 until matches.length()) {
                                val fragment =
                                    matches
                                        .optJSONObject(matchIndex)
                                        ?.optString("fragment")
                                        ?.trim()
                                        .orEmpty()
                                if (fragment.isNotEmpty()) add(fragment)
                            }
                        }
                    }
                add(CodeSearchMatch(name = name, path = path, snippets = snippets))
            }
        }
    return CodeSearchPage(items = items, totalCount = totalCount)
}

internal fun mergeCodeSearchPages(
    existing: CodeSearchPage,
    next: CodeSearchPage,
): CodeSearchPage {
    val seenPaths = existing.items.mapTo(HashSet()) { it.path }
    val mergedItems = existing.items + next.items.filter { seenPaths.add(it.path) }
    return CodeSearchPage(
        items = mergedItems,
        totalCount = maxOf(next.totalCount, mergedItems.size),
    )
}

internal fun codeSearchResultsSummary(page: CodeSearchPage): String {
    val cappedTotal = minOf(page.totalCount, MAX_CODE_SEARCH_RESULTS)
    val shown = page.items.size
    return when {
        page.totalCount > MAX_CODE_SEARCH_RESULTS -> {
            "Exibindo $shown de $cappedTotal resultados (limite da busca)"
        }

        cappedTotal == 1 -> {
            "Exibindo $shown de 1 resultado"
        }

        else -> {
            "Exibindo $shown de $cappedTotal resultados"
        }
    }
}

internal fun githubRepoTreePath(
    owner: String,
    name: String,
    ref: String,
): String = "/repos/${encodeSegment(owner)}/${encodeSegment(name)}/git/trees/${encodeSegment(ref)}?recursive=1"

internal fun parseRepoTreeFiles(json: String): RepoTreeFiles {
    val root = JSONObject(json)
    val treeArray = root.opt("tree") as? JSONArray ?: throw IOException("Árvore de arquivos inválida")
    val truncated = root.optBoolean("truncated", false)
    val paths =
        buildList {
            for (index in 0 until treeArray.length()) {
                val entry = treeArray.optJSONObject(index) ?: throw IOException("Entrada de árvore inválida")
                if (entry.optString("type") != "blob") continue
                val path = entry.optString("path").trim()
                if (path.isNotEmpty()) add(path)
            }
        }
    return RepoTreeFiles(paths = paths, truncated = truncated)
}

internal fun buildRepoTreeIndex(paths: List<String>): RepoTreeIndex =
    RepoTreeIndex(
        entries =
            paths.map { path ->
                val lowerPath = path.lowercase(Locale.ROOT)
                IndexedRepoTreePath(
                    path = path,
                    lowerPath = lowerPath,
                    fileNameStart = lowerPath.lastIndexOf('/') + 1,
                )
            },
    )

internal fun filterRepoTreePaths(
    paths: List<String>,
    query: String,
    limit: Int = MAX_TREE_FILTER_RESULTS,
): List<String> =
    when {
        limit <= 0 -> emptyList()
        query.trim().isEmpty() -> paths.take(limit)
        else -> filterRepoTreePaths(buildRepoTreeIndex(paths), query, limit)
    }

internal fun filterRepoTreePaths(
    index: RepoTreeIndex,
    query: String,
    limit: Int = MAX_TREE_FILTER_RESULTS,
): List<String> {
    val trimmed = query.trim()
    return when {
        limit <= 0 -> emptyList()
        trimmed.isEmpty() -> List(minOf(limit, index.entries.size)) { index.entries[it].path }
        else -> selectTopRepoTreePaths(index.entries, trimmed.lowercase(Locale.ROOT), limit)
    }
}

private class RankedTreeMatch(
    val entry: IndexedRepoTreePath,
    val fileNameMatches: Boolean,
    val originalIndex: Int,
)

private val WORST_FIRST_TREE_MATCH_COMPARATOR =
    Comparator<RankedTreeMatch> { first, second ->
        compareCandidateToMatch(second.entry, second.fileNameMatches, second.originalIndex, first)
    }

private fun compareCandidateToMatch(
    entry: IndexedRepoTreePath,
    fileNameMatches: Boolean,
    originalIndex: Int,
    other: RankedTreeMatch,
): Int =
    if (fileNameMatches != other.fileNameMatches) {
        if (fileNameMatches) -1 else 1
    } else if (entry.path.length != other.entry.path.length) {
        entry.path.length.compareTo(other.entry.path.length)
    } else {
        entry.lowerPath.compareTo(other.entry.lowerPath).takeIf { it != 0 }
            ?: originalIndex.compareTo(other.originalIndex)
    }

private fun selectTopRepoTreePaths(
    entries: List<IndexedRepoTreePath>,
    needle: String,
    limit: Int,
): List<String> {
    val initialCapacity = minOf(limit, entries.size).coerceAtLeast(1)
    val heap = PriorityQueue<RankedTreeMatch>(initialCapacity, WORST_FIRST_TREE_MATCH_COMPARATOR)
    for (originalIndex in entries.indices) {
        val entry = entries[originalIndex]
        val matchIndex = entry.lowerPath.indexOf(needle)
        if (matchIndex < 0) continue
        val fileNameMatches =
            matchIndex >= entry.fileNameStart || entry.lowerPath.indexOf(needle, entry.fileNameStart) >= 0
        if (heap.size < limit) {
            heap.add(RankedTreeMatch(entry, fileNameMatches, originalIndex))
        } else {
            val worst = heap.peek()
            if (worst != null && compareCandidateToMatch(entry, fileNameMatches, originalIndex, worst) < 0) {
                heap.poll()
                heap.add(RankedTreeMatch(entry, fileNameMatches, originalIndex))
            }
        }
    }
    val result = ArrayList<String>(heap.size)
    while (true) {
        val next = heap.poll() ?: break
        result.add(next.entry.path)
    }
    result.reverse()
    return result
}

@Suppress("LongParameterList")
internal fun loadRepoCodeSearch(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    query: String,
    page: Int = 1,
    perPage: Int = DEFAULT_CODE_SEARCH_PER_PAGE,
): CodeSearchLoad {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return CodeSearchLoad.Found(CodeSearchPage(emptyList(), 0))
    val path = githubRepoCodeSearchPath(owner, name, trimmed, page, perPage)
    return when (val result = client.get(path, accessToken, accept = GITHUB_TEXT_MATCH_ACCEPT).execute()) {
        is GitHubHttpResult.Success -> {
            if (result.statusCode == CODE_HTTP_OK) {
                runCatching { CodeSearchLoad.Found(parseRepoCodeSearch(result.body)) }
                    .getOrElse { CodeSearchLoad.Failed("Resposta de busca de código inválida.") }
            } else {
                CodeSearchLoad.Failed("Não foi possível pesquisar no código deste repositório.")
            }
        }

        is GitHubHttpResult.Failure -> {
            when {
                result.error == GitHubHttpError.UNAUTHORIZED -> {
                    CodeSearchLoad.Unauthorized
                }

                result.error == GitHubHttpError.RATE_LIMITED || result.statusCode == CODE_HTTP_FORBIDDEN -> {
                    CodeSearchLoad.RateLimited(
                        "Limite de buscas de código do GitHub atingido. Aguarde um momento e tente novamente.",
                    )
                }

                else -> {
                    CodeSearchLoad.Failed(result.error.userMessage)
                }
            }
        }
    }
}

internal fun loadRepoTreeFiles(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    ref: String,
): RepoTreeLoad =
    when (val result = client.get(githubRepoTreePath(owner, name, ref), accessToken).execute()) {
        is GitHubHttpResult.Success -> {
            if (result.statusCode == CODE_HTTP_OK) {
                runCatching { RepoTreeLoad.Found(parseRepoTreeFiles(result.body)) }
                    .getOrElse { RepoTreeLoad.Failed("Não foi possível ler a lista de arquivos.") }
            } else {
                RepoTreeLoad.Failed("Não foi possível carregar a lista de arquivos.")
            }
        }

        is GitHubHttpResult.Failure -> {
            when {
                result.error == GitHubHttpError.UNAUTHORIZED -> {
                    RepoTreeLoad.Unauthorized
                }

                result.error == GitHubHttpError.RATE_LIMITED || result.statusCode == CODE_HTTP_FORBIDDEN -> {
                    RepoTreeLoad.RateLimited(
                        "Limite de consultas do GitHub atingido. Aguarde um momento e tente novamente.",
                    )
                }

                else -> {
                    RepoTreeLoad.Failed(result.error.userMessage)
                }
            }
        }
    }

internal fun parseRefNames(json: String): List<String> {
    val array = JSONArray(json)
    return buildList {
        for (index in 0 until array.length()) {
            val name =
                array
                    .optJSONObject(index)
                    ?.optString("name")
                    ?.trim()
                    .orEmpty()
            if (name.isNotEmpty() && none { it.equals(name, ignoreCase = true) }) add(name)
        }
    }
}

internal fun parseCodeListing(json: String): CodeListing {
    val trimmed = json.trim()
    return if (trimmed.startsWith("[")) parseDirectory(trimmed) else parseFile(JSONObject(trimmed))
}

internal fun loadCodeListing(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    path: String,
    ref: String,
): CodeLoad =
    when (val result = client.get(githubContentsPath(owner, name, path, ref), accessToken).execute()) {
        is GitHubHttpResult.Success -> {
            if (result.statusCode == 200) {
                runCatching { CodeLoad.Found(parseCodeListing(result.body)) }.getOrElse { CodeLoad.Failed("Resposta de código inválida.") }
            } else {
                CodeLoad.Failed("Não foi possível ler este caminho.")
            }
        }

        is GitHubHttpResult.Failure -> {
            if (result.error == GitHubHttpError.UNAUTHORIZED) {
                CodeLoad.Unauthorized
            } else {
                CodeLoad.Failed(result.error.userMessage)
            }
        }
    }

internal fun loadRefNames(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    kind: String,
): RefLoad =
    when (val result = client.get(githubRefListPath(owner, name, kind), accessToken).execute()) {
        is GitHubHttpResult.Success -> {
            if (result.statusCode == 200) {
                runCatching { RefLoad.Found(parseRefNames(result.body)) }.getOrElse { RefLoad.Failed }
            } else {
                RefLoad.Failed
            }
        }

        is GitHubHttpResult.Failure -> {
            if (result.error == GitHubHttpError.UNAUTHORIZED) RefLoad.Unauthorized else RefLoad.Failed
        }
    }

internal suspend fun loadRepositoryRefs(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    defaultBranch: String?,
): CodeRefsLoad =
    withContext(Dispatchers.IO) {
        coroutineScope {
            val branchesDeferred = async { loadRefNames(client, accessToken, owner, name, "branches") }
            val tagsDeferred = async { loadRefNames(client, accessToken, owner, name, "tags") }
            val branches = branchesDeferred.await()
            val tags = tagsDeferred.await()
            if (branches is RefLoad.Unauthorized || tags is RefLoad.Unauthorized) {
                CodeRefsLoad.Unauthorized
            } else {
                val merged =
                    (
                        listOfNotNull(defaultBranch?.takeIf(String::isNotBlank)) +
                            (branches as? RefLoad.Found)?.names.orEmpty() +
                            (tags as? RefLoad.Found)?.names.orEmpty()
                    ).distinct()
                CodeRefsLoad.Loaded(
                    refs = merged,
                    partialFailure = branches is RefLoad.Failed || tags is RefLoad.Failed,
                )
            }
        }
    }

internal fun highlightCode(
    line: String,
    language: CodeLanguage,
): List<CodeToken> {
    if (language == CodeLanguage.PLAIN || language == CodeLanguage.MARKDOWN) return emptyList()
    val keywords = keywords(language)
    val comment = if (language == CodeLanguage.PYTHON || language == CodeLanguage.YAML) "#" else "//"
    val tokens = mutableListOf<CodeToken>()
    var index = 0
    while (index < line.length) {
        if (language == CodeLanguage.XML && line.startsWith("<!--", index)) {
            val end = line.indexOf("-->", index + 4).let { if (it < 0) line.length else it + 3 }
            tokens += CodeToken(index, end, CodeTokenKind.COMMENT)
            index = end
            continue
        }
        if (language != CodeLanguage.XML && line.startsWith(comment, index)) {
            tokens += CodeToken(index, line.length, CodeTokenKind.COMMENT)
            break
        }
        if (language == CodeLanguage.XML && line[index] == '<') {
            val end = line.indexOf('>', index + 1).let { if (it < 0) line.length else it + 1 }
            tokens += CodeToken(index, end, CodeTokenKind.KEYWORD)
            index = end
            continue
        }
        val quote = line[index]
        if (quote == '"' || quote == '\'' || (quote == '`' && language == CodeLanguage.JAVASCRIPT)) {
            val end = endOfString(line, index)
            tokens += CodeToken(index, end, CodeTokenKind.STRING)
            index = end
            continue
        }
        if (line[index].isLetter() || line[index] == '_') {
            val start = index
            while (index < line.length && (line[index].isLetterOrDigit() || line[index] == '_')) index++
            if (line.substring(start, index) in keywords) tokens += CodeToken(start, index, CodeTokenKind.KEYWORD)
            continue
        }
        index++
    }
    return tokens
}

internal fun parentCodePath(path: String): String =
    path
        .split('/')
        .filter(String::isNotEmpty)
        .dropLast(1)
        .joinToString("/")

private fun parseDirectory(json: String): CodeListing.Directory {
    val array = JSONArray(json)
    val entries =
        buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: throw IOException("Diretório inválido")
                val name = item.optString("name").trim()
                if (name.isEmpty()) throw IOException("Diretório inválido")
                val path = item.optString("path").trim().ifEmpty { name }
                val rawType = item.optString("type").trim().ifEmpty { null }
                val kind =
                    when (rawType) {
                        "dir" -> CodeEntryKind.DIR
                        "file" -> CodeEntryKind.FILE
                        else -> CodeEntryKind.OTHER
                    }
                add(CodeEntry(name, path, kind, rawType))
            }
        }.sortedWith(compareBy<CodeEntry> { it.kind.ordinal }.thenBy { it.name.lowercase(Locale.ROOT) })
    return CodeListing.Directory(entries)
}

private fun parseFile(item: JSONObject): CodeListing.File {
    val name = item.optString("name")
    val htmlUrl = validateCodeHtmlUrl(item.optString("html_url"))
    val size = item.optLong("size", 0L)
    val type = item.optString("type")
    if (type == "submodule" || size > MAX_CODE_FILE_BYTES) {
        return CodeListing.File(CodeFileBody.Unavailable(htmlUrl))
    }
    if (item.optString("encoding") != "base64") {
        return CodeListing.File(CodeFileBody.Unavailable(htmlUrl))
    }
    val bytes =
        try {
            Base64.getMimeDecoder().decode(item.optString("content"))
        } catch (_: IllegalArgumentException) {
            return CodeListing.File(CodeFileBody.Unavailable(htmlUrl))
        }
    if (bytes.any { it == 0.toByte() }) return CodeListing.File(CodeFileBody.Unavailable(htmlUrl))
    val text =
        try {
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: Exception) {
            return CodeListing.File(CodeFileBody.Unavailable(htmlUrl))
        }
    return CodeListing.File(CodeFileBody.Text(text, codeLanguage(name), htmlUrl))
}

private fun keywords(language: CodeLanguage): Set<String> =
    when (language) {
        CodeLanguage.KOTLIN -> setOf("fun", "val", "var", "class", "object", "if", "else", "when", "return", "package", "import", "true", "false", "null")
        CodeLanguage.JAVA -> setOf("class", "public", "private", "static", "void", "if", "else", "return", "import", "package", "new", "true", "false", "null")
        CodeLanguage.JAVASCRIPT -> setOf("function", "const", "let", "var", "class", "if", "else", "return", "import", "export", "true", "false", "null")
        CodeLanguage.PYTHON -> setOf("def", "class", "if", "else", "elif", "return", "import", "from", "for", "while", "True", "False", "None")
        CodeLanguage.JSON, CodeLanguage.YAML -> setOf("true", "false", "null")
        else -> emptySet()
    }

private fun endOfString(
    line: String,
    start: Int,
): Int {
    val quote = line[start]
    var index = start + 1
    while (index < line.length) {
        if (line[index] == '\\') {
            index += 2
            continue
        }
        if (line[index] == quote) return index + 1
        index++
    }
    return line.length
}

private fun encodeSegment(value: String) = URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
