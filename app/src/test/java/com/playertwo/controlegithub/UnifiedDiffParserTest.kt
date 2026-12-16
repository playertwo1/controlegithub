package com.playertwo.controlegithub

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class UnifiedDiffParserTest {
    @Test
    fun parsesMultiHunkPatchWithDualLineNumbersAndMetadata() {
        val patch =
            listOf(
                "@@ -10,4 +12,5 @@ fun example()",
                " val unchanged = 1",
                "-val removed = 2",
                "+val addedA = 2",
                "+val addedB = 3",
                " val tail = 4",
                "@@ -30 +33 @@",
                "-oldSingle",
                "+newSingle",
                "\\ No newline at end of file",
            ).joinToString("\n")

        val lines = UnifiedDiffParser.parse(patch)

        assertEquals(
            listOf(
                UnifiedDiffLine(DiffLineKind.HUNK_HEADER, null, null, "@@ -10,4 +12,5 @@ fun example()"),
                UnifiedDiffLine(DiffLineKind.CONTEXT, 10, 12, " val unchanged = 1"),
                UnifiedDiffLine(DiffLineKind.DELETION, 11, null, "-val removed = 2"),
                UnifiedDiffLine(DiffLineKind.ADDITION, null, 13, "+val addedA = 2"),
                UnifiedDiffLine(DiffLineKind.ADDITION, null, 14, "+val addedB = 3"),
                UnifiedDiffLine(DiffLineKind.CONTEXT, 12, 15, " val tail = 4"),
                UnifiedDiffLine(DiffLineKind.HUNK_HEADER, null, null, "@@ -30 +33 @@"),
                UnifiedDiffLine(DiffLineKind.DELETION, 30, null, "-oldSingle"),
                UnifiedDiffLine(DiffLineKind.ADDITION, null, 33, "+newSingle"),
                UnifiedDiffLine(DiffLineKind.METADATA, null, null, "\\ No newline at end of file"),
            ),
            lines,
        )
    }

    @Test
    fun normalizesCrlfAndHandlesEmptyPatch() {
        assertEquals(emptyList<UnifiedDiffLine>(), UnifiedDiffParser.parse(""))

        val lines = UnifiedDiffParser.parse("@@ -1,1 +1,1 @@\r\n-old\r\n+new")
        assertEquals(3, lines.size)
        assertEquals(UnifiedDiffLine(DiffLineKind.DELETION, 1, null, "-old"), lines[1])
        assertEquals(UnifiedDiffLine(DiffLineKind.ADDITION, null, 1, "+new"), lines[2])
    }

    @Test
    fun diffColorsMeetWcagAaContrastInLightAndDarkThemes() {
        fun verifyPalette(
            name: String,
            colors: DiffColors,
        ) {
            val pairs =
                listOf(
                    "addition fg/bg" to (colors.additionForeground to colors.additionBackground),
                    "addition gutter/bg" to (colors.additionGutterForeground to colors.additionBackground),
                    "deletion fg/bg" to (colors.deletionForeground to colors.deletionBackground),
                    "deletion gutter/bg" to (colors.deletionGutterForeground to colors.deletionBackground),
                    "hunk fg/bg" to (colors.hunkForeground to colors.hunkBackground),
                    "context fg/bg" to (colors.contextForeground to colors.contextBackground),
                    "context gutter/bg" to (colors.contextGutterForeground to colors.contextBackground),
                )
            for ((label, pair) in pairs) {
                val ratio = contrastRatio(pair.first, pair.second)
                assertTrue(
                    "$name $label contrast ratio was $ratio, expected >= 4.5",
                    ratio >= WCAG_AA_MIN_CONTRAST,
                )
            }
        }

        verifyPalette("LightDiffColors", LightDiffColors)
        verifyPalette("DarkDiffColors", DarkDiffColors)
    }

    @Test
    fun prActionIconsHaveStandardMaterialDimensionsAndPaths() {
        val icons =
            listOf(
                "Outlined.Merge" to AppIcons.Merge,
                "Outlined.CheckCircle" to AppIcons.CheckCircle,
                "Outlined.Warning" to AppIcons.Warning,
            )
        icons.forEach { (expectedName, icon) ->
            assertEquals(expectedName, icon.name)
            assertEquals(24.dp, icon.defaultWidth)
            assertEquals(24.dp, icon.defaultHeight)
            assertTrue("Expected vector path nodes for $expectedName", icon.root.size > 0)
        }
    }

    private fun contrastRatio(
        fg: Color,
        bg: Color,
    ): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(color: Color): Double {
        fun linearize(channel: Float): Double =
            if (channel <= 0.03928f) {
                channel / 12.92
            } else {
                ((channel + 0.055) / 1.055).pow(2.4)
            }
        return 0.2126 * linearize(color.red) + 0.7152 * linearize(color.green) + 0.0722 * linearize(color.blue)
    }

    private companion object {
        const val WCAG_AA_MIN_CONTRAST = 4.5
    }
}
