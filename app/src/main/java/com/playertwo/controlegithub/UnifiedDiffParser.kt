package com.playertwo.controlegithub

internal enum class DiffLineKind {
    HUNK_HEADER,
    ADDITION,
    DELETION,
    CONTEXT,
    METADATA,
}

internal data class UnifiedDiffLine(
    val kind: DiffLineKind,
    val oldLineNumber: Int?,
    val newLineNumber: Int?,
    val content: String,
)

internal object UnifiedDiffParser {
    private val HUNK_HEADER_REGEX = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@.*$""")

    fun parse(patch: String): List<UnifiedDiffLine> {
        if (patch.isEmpty()) return emptyList()
        val rawLines = patch.replace("\r\n", "\n").replace("\r", "\n").split('\n')
        val result = ArrayList<UnifiedDiffLine>(rawLines.size)
        val cursor = DiffLineCursor()
        for (line in rawLines) {
            result.add(parseLine(line, cursor))
        }
        return result
    }

    private fun parseLine(
        line: String,
        cursor: DiffLineCursor,
    ): UnifiedDiffLine {
        val hunkMatch = HUNK_HEADER_REGEX.matchEntire(line)
        return when {
            hunkMatch != null -> {
                cursor.oldLine = hunkMatch.groupValues[1].toIntOrNull()
                cursor.newLine = hunkMatch.groupValues[2].toIntOrNull()
                UnifiedDiffLine(DiffLineKind.HUNK_HEADER, null, null, line)
            }

            line.startsWith('+') -> {
                val currentNew = cursor.nextNew()
                UnifiedDiffLine(DiffLineKind.ADDITION, null, currentNew, line)
            }

            line.startsWith('-') -> {
                val currentOld = cursor.nextOld()
                UnifiedDiffLine(DiffLineKind.DELETION, currentOld, null, line)
            }

            line.startsWith('\\') -> {
                UnifiedDiffLine(DiffLineKind.METADATA, null, null, line)
            }

            else -> {
                UnifiedDiffLine(DiffLineKind.CONTEXT, cursor.nextOld(), cursor.nextNew(), line)
            }
        }
    }

    private class DiffLineCursor {
        var oldLine: Int? = null
        var newLine: Int? = null

        fun nextOld(): Int? = oldLine?.also { oldLine = it + 1 }

        fun nextNew(): Int? = newLine?.also { newLine = it + 1 }
    }
}
