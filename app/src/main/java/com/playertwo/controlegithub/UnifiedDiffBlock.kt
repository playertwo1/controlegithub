package com.playertwo.controlegithub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun UnifiedDiffBlock(
    patch: String,
    modifier: Modifier = Modifier,
) {
    val diffColors = LocalDiffColors.current
    val lines = remember(patch) { UnifiedDiffParser.parse(patch) }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = diffColors.contextBackground,
        border = BorderStroke(1.dp, diffColors.divider),
        modifier = modifier.fillMaxWidth().testTag("pr_diff_block"),
    ) {
        SelectionContainer {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .testTag("pr_diff_horizontal_scroll"),
            ) {
                Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                    lines.forEach { line ->
                        UnifiedDiffRow(line = line, diffColors = diffColors)
                    }
                }
            }
        }
    }
}

private data class DiffRowStyle(
    val background: Color,
    val foreground: Color,
    val gutterForeground: Color,
    val testTag: String,
)

private fun resolveDiffRowStyle(
    kind: DiffLineKind,
    diffColors: DiffColors,
): DiffRowStyle =
    when (kind) {
        DiffLineKind.HUNK_HEADER -> {
            DiffRowStyle(
                background = diffColors.hunkBackground,
                foreground = diffColors.hunkForeground,
                gutterForeground = diffColors.hunkForeground,
                testTag = "diff_row_hunk",
            )
        }

        DiffLineKind.ADDITION -> {
            DiffRowStyle(
                background = diffColors.additionBackground,
                foreground = diffColors.additionForeground,
                gutterForeground = diffColors.additionGutterForeground,
                testTag = "diff_row_addition",
            )
        }

        DiffLineKind.DELETION -> {
            DiffRowStyle(
                background = diffColors.deletionBackground,
                foreground = diffColors.deletionForeground,
                gutterForeground = diffColors.deletionGutterForeground,
                testTag = "diff_row_deletion",
            )
        }

        DiffLineKind.CONTEXT, DiffLineKind.METADATA -> {
            DiffRowStyle(
                background = diffColors.contextBackground,
                foreground = diffColors.contextForeground,
                gutterForeground = diffColors.contextGutterForeground,
                testTag = "diff_row_context",
            )
        }
    }

@Composable
private fun UnifiedDiffRow(
    line: UnifiedDiffLine,
    diffColors: DiffColors,
) {
    val style = resolveDiffRowStyle(line.kind, diffColors)
    val isHunk = line.kind == DiffLineKind.HUNK_HEADER
    val oldLabel = if (isHunk) "..." else line.oldLineNumber?.toString().orEmpty()
    val newLabel = if (isHunk) "..." else line.newLineNumber?.toString().orEmpty()
    val dividerColor = diffColors.divider.copy(alpha = 0.5f)
    val displayContent =
        if (line.content.length > MAX_DIFF_LINE_DISPLAY_LENGTH) {
            line.content.take(MAX_DIFF_LINE_DISPLAY_LENGTH) + "…"
        } else {
            line.content
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(style.background)
                .height(IntrinsicSize.Min)
                .testTag(style.testTag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DiffGutterCell(label = oldLabel, color = style.gutterForeground)
        Box(modifier = Modifier.fillMaxHeight().width(1.dp).background(dividerColor))
        DiffGutterCell(label = newLabel, color = style.gutterForeground)
        Box(modifier = Modifier.fillMaxHeight().width(1.dp).background(dividerColor))
        Text(
            text = displayContent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = if (isHunk) FontWeight.Medium else FontWeight.Normal,
            color = style.foreground,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun DiffGutterCell(
    label: String,
    color: Color,
) {
    Text(
        text = label,
        modifier = Modifier.width(DIFF_GUTTER_WIDTH_DP.dp).padding(horizontal = 6.dp, vertical = 2.dp),
        textAlign = TextAlign.End,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

private const val DIFF_GUTTER_WIDTH_DP = 40
private const val MAX_DIFF_LINE_DISPLAY_LENGTH = 2_000
