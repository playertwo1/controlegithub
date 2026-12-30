package com.playertwo.controlegithub

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class PartitionedFileThreads(
    val visibleByAnchor: Map<DiffLineAnchor, List<PullRequestInlineThread>>,
    val outdatedOrUnmapped: List<PullRequestInlineThread>,
)

internal data class UnifiedDiffInlineState(
    val threadsByAnchor: Map<DiffLineAnchor, List<PullRequestInlineThread>> = emptyMap(),
    val selectedAnchor: DiffLineAnchor? = null,
    val onLineClick: ((DiffLineAnchor) -> Unit)? = null,
    val onReplyClick: ((PullRequestInlineThread) -> Unit)? = null,
    /** Altura da linha escolhida na tela, para quem abre a folha não a cobrir. */
    val onSelectedLineShown: ((Float) -> Unit)? = null,
)

internal fun UnifiedDiffLine.toCommentAnchor(): DiffLineAnchor? =
    when (kind) {
        DiffLineKind.ADDITION -> newLineNumber?.let { DiffLineAnchor(line = it, side = PullRequestDiffSide.RIGHT) }
        DiffLineKind.DELETION -> oldLineNumber?.let { DiffLineAnchor(line = it, side = PullRequestDiffSide.LEFT) }
        DiffLineKind.CONTEXT -> newLineNumber?.let { DiffLineAnchor(line = it, side = PullRequestDiffSide.RIGHT) }
        DiffLineKind.HUNK_HEADER, DiffLineKind.METADATA -> null
    }

internal fun UnifiedDiffLine.matchingThreadAnchors(): List<DiffLineAnchor> =
    when (kind) {
        DiffLineKind.ADDITION -> {
            listOfNotNull(newLineNumber?.let { DiffLineAnchor(it, PullRequestDiffSide.RIGHT) })
        }

        DiffLineKind.DELETION -> {
            listOfNotNull(oldLineNumber?.let { DiffLineAnchor(it, PullRequestDiffSide.LEFT) })
        }

        DiffLineKind.CONTEXT -> {
            buildList {
                newLineNumber?.let { add(DiffLineAnchor(it, PullRequestDiffSide.RIGHT)) }
                oldLineNumber?.let { add(DiffLineAnchor(it, PullRequestDiffSide.LEFT)) }
            }
        }

        DiffLineKind.HUNK_HEADER, DiffLineKind.METADATA -> {
            emptyList()
        }
    }

internal fun partitionFileThreadsForDiff(
    fileThreads: PullRequestFileThreads?,
    visibleLines: List<UnifiedDiffLine>,
): PartitionedFileThreads {
    if (fileThreads == null) return PartitionedFileThreads(emptyMap(), emptyList())
    val visibleAnchors = visibleLines.flatMap(UnifiedDiffLine::matchingThreadAnchors).toSet()
    val visibleByAnchor = LinkedHashMap<DiffLineAnchor, List<PullRequestInlineThread>>()
    val unmapped = mutableListOf<PullRequestInlineThread>()
    for ((anchor, threads) in fileThreads.activeByAnchor) {
        if (anchor in visibleAnchors) {
            visibleByAnchor[anchor] = threads
        } else {
            unmapped.addAll(threads)
        }
    }
    return PartitionedFileThreads(
        visibleByAnchor = visibleByAnchor,
        outdatedOrUnmapped = fileThreads.outdated + unmapped,
    )
}

internal fun formatInlineCommentTimestamp(
    createdAt: Instant?,
    nowMillis: Long = System.currentTimeMillis(),
): String? {
    val instant = createdAt ?: return null
    val elapsedMillis = (nowMillis - instant.toEpochMilli()).coerceAtLeast(0L)
    return when {
        elapsedMillis < INLINE_MILLIS_PER_MINUTE -> "agora"
        elapsedMillis < INLINE_MILLIS_PER_HOUR -> "há ${elapsedMillis / INLINE_MILLIS_PER_MINUTE} min"
        elapsedMillis < INLINE_MILLIS_PER_DAY -> "há ${elapsedMillis / INLINE_MILLIS_PER_HOUR} h"
        else -> DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault()).format(instant)
    }
}

private data class DiffRenderSegment(
    val lines: List<UnifiedDiffLine>,
    val trailingThreads: List<PullRequestInlineThread>,
) {
    companion object {
        fun build(
            lines: List<UnifiedDiffLine>,
            threadsByAnchor: Map<DiffLineAnchor, List<PullRequestInlineThread>>,
        ): List<DiffRenderSegment> =
            when {
                lines.isEmpty() -> {
                    emptyList()
                }

                threadsByAnchor.isEmpty() -> {
                    listOf(DiffRenderSegment(lines = lines, trailingThreads = emptyList()))
                }

                else -> {
                    val segments = mutableListOf<DiffRenderSegment>()
                    var currentLines = mutableListOf<UnifiedDiffLine>()
                    for (line in lines) {
                        currentLines.add(line)
                        val attached =
                            line
                                .matchingThreadAnchors()
                                .flatMap { anchor -> threadsByAnchor[anchor].orEmpty() }
                                .distinctBy(PullRequestInlineThread::rootCommentId)
                        if (attached.isNotEmpty()) {
                            segments.add(DiffRenderSegment(lines = currentLines, trailingThreads = attached))
                            currentLines = mutableListOf()
                        }
                    }
                    if (currentLines.isNotEmpty()) {
                        segments.add(DiffRenderSegment(lines = currentLines, trailingThreads = emptyList()))
                    }
                    segments
                }
            }
    }
}

@Composable
internal fun UnifiedDiffBlock(
    patch: String,
    modifier: Modifier = Modifier,
    inlineState: UnifiedDiffInlineState = UnifiedDiffInlineState(),
) {
    val diffColors = LocalDiffColors.current
    val lines = remember(patch) { UnifiedDiffParser.parse(patch) }
    val segments =
        remember(lines, inlineState.threadsByAnchor) {
            DiffRenderSegment.build(lines, inlineState.threadsByAnchor)
        }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = diffColors.contextBackground,
        border = BorderStroke(1.dp, diffColors.divider),
        modifier = modifier.fillMaxWidth().testTag("pr_diff_block"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            segments.forEachIndexed { segmentIndex, segment ->
                key(patch, segmentIndex, segment.lines.firstOrNull(), segment.lines.size) {
                    val segmentScrollState = rememberScrollState()
                    val scrollTag =
                        if (segmentIndex == 0) {
                            "pr_diff_horizontal_scroll"
                        } else {
                            "pr_diff_horizontal_scroll_$segmentIndex"
                        }
                    SelectionContainer {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(segmentScrollState)
                                    .testTag(scrollTag),
                        ) {
                            Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                                segment.lines.forEach { line ->
                                    val anchor = line.toCommentAnchor()
                                    val lineClick = inlineState.onLineClick
                                    val rowClick: (() -> Unit)? =
                                        if (anchor != null && lineClick != null) ({ lineClick(anchor) }) else null
                                    UnifiedDiffRow(
                                        line = line,
                                        diffColors = diffColors,
                                        selected = anchor != null && anchor == inlineState.selectedAnchor,
                                        onClick = rowClick,
                                        onShown = inlineState.onSelectedLineShown,
                                    )
                                }
                            }
                        }
                    }
                    segment.trailingThreads.forEach { thread ->
                        InlineReviewThreadCard(thread, diffColors, inlineState.onReplyClick)
                    }
                }
            }
        }
    }
}

@Composable
internal fun InlineReviewThreadCard(
    thread: PullRequestInlineThread,
    diffColors: DiffColors,
    onReplyClick: ((PullRequestInlineThread) -> Unit)?,
    modifier: Modifier = Modifier,
    contextLabel: String? = null,
) {
    val dividerColor = diffColors.divider
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .testTag("inline_thread_${thread.rootCommentId}"),
    ) {
        HorizontalDivider(thickness = 1.dp, color = dividerColor)
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!contextLabel.isNullOrBlank()) {
                Text(
                    text = contextLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            thread.comments.forEachIndexed { index, comment ->
                if (index > 0) {
                    HorizontalDivider(thickness = 1.dp, color = dividerColor.copy(alpha = 0.6f))
                }
                InlineReviewCommentItem(comment = comment)
            }
            if (onReplyClick != null) {
                TextButton(
                    onClick = { onReplyClick(thread) },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    modifier =
                        Modifier
                            .minTouchTargetHeight()
                            .testTag("inline_thread_reply_${thread.rootCommentId}"),
                ) {
                    Text(
                        text = "Responder",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        HorizontalDivider(thickness = 1.dp, color = dividerColor)
    }
}

@Composable
private fun InlineReviewCommentItem(comment: GitHubPullRequestReviewComment) {
    val authorLabel = comment.author?.let { "@$it" } ?: "Autor indisponível"
    val timeLabel = formatInlineCommentTimestamp(comment.createdAt)
    val header = if (timeLabel != null) "$authorLabel · $timeLabel" else authorLabel
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = header,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        GitHubMarkdownContent(
            markdown = comment.body?.takeIf(String::isNotBlank) ?: "Comentário sem texto.",
        )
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

@Suppress("LongParameterList")
@Composable
private fun UnifiedDiffRow(
    line: UnifiedDiffLine,
    diffColors: DiffColors,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    onShown: ((Float) -> Unit)? = null,
) {
    val style = resolveDiffRowStyle(line.kind, diffColors)
    val isHunk = line.kind == DiffLineKind.HUNK_HEADER
    val oldLabel = if (isHunk) "..." else line.oldLineNumber?.toString().orEmpty()
    val newLabel = if (isHunk) "..." else line.newLineNumber?.toString().orEmpty()
    val dividerColor = diffColors.divider.copy(alpha = 0.5f)
    val highlightColor = MaterialTheme.colorScheme.primary
    val displayContent =
        if (line.content.length > MAX_DIFF_LINE_DISPLAY_LENGTH) {
            line.content.take(MAX_DIFF_LINE_DISPLAY_LENGTH) + "…"
        } else {
            line.content
        }

    val rowModifier =
        Modifier
            .fillMaxWidth()
            .background(style.background)
            .then(if (selected) Modifier.litLine(highlightColor, onShown) else Modifier)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = "Comentar nesta linha",
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            ).height(IntrinsicSize.Min)
            .testTag(style.testTag)

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DiffGutterCell(
            label = oldLabel,
            color = if (selected && line.kind == DiffLineKind.DELETION) highlightColor else style.gutterForeground,
            bold = selected && line.kind == DiffLineKind.DELETION,
        )
        Box(modifier = Modifier.fillMaxHeight().width(1.dp).background(dividerColor))
        DiffGutterCell(
            label = newLabel,
            color = if (selected && line.kind != DiffLineKind.DELETION) highlightColor else style.gutterForeground,
            bold = selected && line.kind != DiffLineKind.DELETION,
        )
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
    bold: Boolean = false,
) {
    Text(
        text = label,
        modifier = Modifier.width(DIFF_GUTTER_WIDTH_DP.dp).padding(horizontal = 6.dp, vertical = 2.dp),
        textAlign = TextAlign.End,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        color = color,
        maxLines = 1,
        softWrap = false,
    )
}

private const val DIFF_GUTTER_WIDTH_DP = 40
private const val MAX_DIFF_LINE_DISPLAY_LENGTH = 2_000
private const val INLINE_MILLIS_PER_MINUTE = 60_000L
private const val INLINE_MILLIS_PER_HOUR = 3_600_000L
private const val INLINE_MILLIS_PER_DAY = 86_400_000L
