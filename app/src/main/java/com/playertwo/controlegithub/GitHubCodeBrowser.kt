package com.playertwo.controlegithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

internal const val MAX_CODE_FILE_BYTES = 1_048_576
internal const val GITHUB_TEXT_MATCH_ACCEPT = "application/vnd.github.text-match+json"
internal const val DEFAULT_CODE_SEARCH_PER_PAGE = 30
internal const val MAX_CODE_SEARCH_PER_PAGE = 100
internal const val MAX_FILE_FINDER_RESULTS = 100
private const val HTTP_STATUS_OK = 200
private const val HTTP_STATUS_FORBIDDEN = 403
private const val CODE_SEARCH_RATE_LIMIT_MESSAGE =
    "Limite de buscas de código do GitHub atingido (403). Aguarde um instante e tente novamente."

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
    ) : CodeFileBody

    data class Unavailable(
        val htmlUrl: String?,
    ) : CodeFileBody
}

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

internal data class RepoCodeMatch(
    val name: String,
    val path: String,
    val snippets: List<String> = emptyList(),
)

internal sealed interface RepoCodeSearchLoad {
    data class Found(
        val matches: List<RepoCodeMatch>,
    ) : RepoCodeSearchLoad

    data object Unauthorized : RepoCodeSearchLoad

    data class Failed(
        val message: String,
        val isRateLimited: Boolean = false,
    ) : RepoCodeSearchLoad
}

internal data class RepoTreeFiles(
    val paths: List<String>,
    val truncated: Boolean,
)

internal sealed interface RepoTreeLoad {
    data class Found(
        val tree: RepoTreeFiles,
    ) : RepoTreeLoad

    data object Unauthorized : RepoTreeLoad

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
    val cleanOwner = owner.trim()
    val cleanName = name.trim()
    val trimmedQuery = query.trim()
    require(cleanOwner.isNotEmpty() && cleanName.isNotEmpty()) { "Repositório inválido." }
    require(trimmedQuery.isNotEmpty()) { "O termo de busca não pode ser vazio." }
    require(page >= 1) { "A página deve ser maior ou igual a 1." }
    require(perPage in 1..MAX_CODE_SEARCH_PER_PAGE) { "O limite por página deve estar entre 1 e 100." }
    val qualified = "$trimmedQuery repo:$cleanOwner/$cleanName"
    val encoded = URLEncoder.encode(qualified, StandardCharsets.UTF_8.name())
    return "/search/code?q=$encoded&per_page=$perPage&page=$page"
}

internal fun githubRepoTreePath(
    owner: String,
    name: String,
    ref: String,
): String {
    val cleanOwner = owner.trim()
    val cleanName = name.trim()
    val cleanRef = ref.trim()
    require(cleanOwner.isNotEmpty() && cleanName.isNotEmpty() && cleanRef.isNotEmpty()) {
        "Parâmetros inválidos para a árvore do repositório."
    }
    return "/repos/${encodeSegment(cleanOwner)}/${encodeSegment(cleanName)}/git/trees/" +
        "${encodeSegment(cleanRef)}?recursive=1"
}

internal fun parseRepoCodeSearch(json: String): List<RepoCodeMatch> {
    val root =
        try {
            JSONObject(json)
        } catch (exception: JSONException) {
            invalidResponse("Resposta de busca de código inválida.", exception)
        }
    if (root.has("items") && !root.isNull("items") && root.optJSONArray("items") == null) {
        invalidResponse("Resposta de busca de código inválida.")
    }
    val items = root.optJSONArray("items") ?: return emptyList()
    val seenPaths = mutableSetOf<String>()
    return buildList {
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: invalidResponse("Resposta de busca de código inválida.")
            val path = item.optString("path").trim()
            if (path.isEmpty() || !seenPaths.add(path)) continue
            val name = item.optString("name").trim().ifEmpty { path.substringAfterLast('/') }
            val snippets = parseTextMatchSnippets(item.optJSONArray("text_matches"))
            add(RepoCodeMatch(name = name, path = path, snippets = snippets))
        }
    }
}

internal fun parseRepoTreeFiles(json: String): RepoTreeFiles {
    val root =
        try {
            JSONObject(json)
        } catch (exception: JSONException) {
            invalidResponse("Resposta de árvore de arquivos inválida.", exception)
        }
    val tree =
        root.optJSONArray("tree")
            ?: invalidResponse("Resposta de árvore de arquivos inválida.")
    val truncated = root.optBoolean("truncated", false)
    val paths =
        buildList {
            for (index in 0 until tree.length()) {
                val item = tree.optJSONObject(index) ?: invalidResponse("Resposta de árvore de arquivos inválida.")
                if (item.optString("type").trim() != "blob") continue
                val path = item.optString("path").trim()
                if (path.isNotEmpty()) add(path)
            }
        }.distinct().sortedBy { it.lowercase(Locale.ROOT) }
    return RepoTreeFiles(paths = paths, truncated = truncated)
}

private fun invalidResponse(
    message: String,
    cause: Throwable? = null,
): Nothing = throw IOException(message, cause)

internal fun filterRepoTreeFiles(
    paths: List<String>,
    query: String,
    limit: Int = MAX_FILE_FINDER_RESULTS,
): List<String> {
    val tokens =
        query
            .trim()
            .lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .filter(String::isNotEmpty)
    if (tokens.isEmpty()) return paths.take(limit)
    val matching =
        paths.filter { path ->
            val normalized = path.lowercase(Locale.ROOT)
            tokens.all { token -> normalized.contains(token) }
        }
    val primary = tokens.first()
    return matching
        .sortedWith(
            compareBy<String> { path ->
                val fileName = path.substringAfterLast('/').lowercase(Locale.ROOT)
                when {
                    fileName.startsWith(primary) -> 0
                    fileName.contains(primary) -> 1
                    else -> 2
                }
            }.thenBy { it.lowercase(Locale.ROOT) },
        ).take(limit)
}

internal fun loadRepoCodeSearch(
    client: GitHubHttpClient,
    accessToken: String,
    owner: String,
    name: String,
    query: String,
): RepoCodeSearchLoad {
    val path =
        runCatching { githubRepoCodeSearchPath(owner, name, query) }
            .getOrElse { return RepoCodeSearchLoad.Failed("Informe um termo para buscar no código.") }
    return when (val result = client.get(path, accessToken, accept = GITHUB_TEXT_MATCH_ACCEPT).execute()) {
        is GitHubHttpResult.Success -> {
            if (result.statusCode == HTTP_STATUS_OK) {
                runCatching { RepoCodeSearchLoad.Found(parseRepoCodeSearch(result.body)) }
                    .getOrElse { RepoCodeSearchLoad.Failed("Resposta de busca de código inválida.") }
            } else {
                RepoCodeSearchLoad.Failed("Não foi possível buscar no código.")
            }
        }

        is GitHubHttpResult.Failure -> {
            when {
                result.error == GitHubHttpError.UNAUTHORIZED -> {
                    RepoCodeSearchLoad.Unauthorized
                }

                result.error == GitHubHttpError.RATE_LIMITED || result.statusCode == HTTP_STATUS_FORBIDDEN -> {
                    RepoCodeSearchLoad.Failed(CODE_SEARCH_RATE_LIMIT_MESSAGE, isRateLimited = true)
                }

                else -> {
                    RepoCodeSearchLoad.Failed(result.error.userMessage)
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
): RepoTreeLoad {
    val path =
        runCatching { githubRepoTreePath(owner, name, ref) }
            .getOrElse { return RepoTreeLoad.Failed("Não foi possível listar os arquivos.") }
    return when (val result = client.get(path, accessToken).execute()) {
        is GitHubHttpResult.Success -> {
            if (result.statusCode == HTTP_STATUS_OK) {
                runCatching { RepoTreeLoad.Found(parseRepoTreeFiles(result.body)) }
                    .getOrElse { RepoTreeLoad.Failed("Resposta de árvore de arquivos inválida.") }
            } else {
                RepoTreeLoad.Failed("Não foi possível listar os arquivos deste branch.")
            }
        }

        is GitHubHttpResult.Failure -> {
            if (result.error == GitHubHttpError.UNAUTHORIZED) {
                RepoTreeLoad.Unauthorized
            } else {
                RepoTreeLoad.Failed(result.error.userMessage)
            }
        }
    }
}

private fun parseTextMatchSnippets(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    return buildList {
        for (index in 0 until array.length()) {
            val fragment =
                array
                    .optJSONObject(index)
                    ?.optString("fragment")
                    ?.trim()
                    .orEmpty()
            if (fragment.isNotEmpty() && fragment !in this) add(fragment)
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
    val htmlUrl = item.optString("html_url").trim().takeIf { it.startsWith("https://") && it.none(Char::isWhitespace) }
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
    return CodeListing.File(CodeFileBody.Text(text, codeLanguage(name)))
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
