package com.playertwo.controlegithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ResponsiveLayoutStructureTest {
    private fun appFile(relativePath: String): File {
        val candidates =
            listOf(
                File(relativePath),
                File("app/$relativePath"),
                File("../app/$relativePath"),
            )
        return candidates.first { it.exists() }
    }

    @Test
    fun mainActivityDeclaresAdjustResizeSoftInputMode() {
        val manifest = appFile("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "MainActivity must declare android:windowSoftInputMode=\"adjustResize\"",
            manifest.contains("android:name=\".MainActivity\"") &&
                manifest.contains("android:windowSoftInputMode=\"adjustResize\""),
        )
    }

    @Test
    fun pullRequestDetailScreenUsesSingleRootLazyColumnWithoutNesting() {
        val source = appFile("src/main/java/com/playertwo/controlegithub/GitHubPullRequestsScreen.kt").readText()
        val detailStart = source.indexOf("internal fun GitHubPullRequestDetailScreen(")
        val detailEnd = source.indexOf("private fun PullRequestCommentCard(", startIndex = detailStart)
        assertTrue("GitHubPullRequestDetailScreen should be found", detailStart >= 0 && detailEnd > detailStart)

        val detailBody = source.substring(detailStart, detailEnd)
        val lazyColumnCount = Regex("""\bLazyColumn\s*\(""").findAll(detailBody).count()
        assertEquals("GitHubPullRequestDetailScreen must have exactly one root LazyColumn", 1, lazyColumnCount)
        assertTrue("GitHubPullRequestDetailScreen must apply imePadding()", detailBody.contains(".imePadding()"))
        assertFalse("GitHubPullRequestDetailScreen must not use verticalScroll", detailBody.contains("verticalScroll("))
    }

    @Test
    fun activeSessionAppearanceOverlayDoesNotDuplicateScaffoldPadding() {
        val source = appFile("src/main/java/com/playertwo/controlegithub/MainActivity.kt").readText()
        val overlayPattern =
            """if\s*\(\s*activeSession\s*!=\s*null\s*\)\s*\{\s*""" +
                """RouteLayers\([^{]*Modifier\.padding\(padding\)\.fillMaxSize\(\)"""
        val overlayMatch = Regex(overlayPattern).find(source)
        val overlayStart = overlayMatch?.range?.first ?: -1
        val overlayEnd = if (overlayStart >= 0) source.indexOf("if (logoutConfirm)", startIndex = overlayStart) else -1
        assertTrue("Active-session overlay should be found", overlayStart >= 0 && overlayEnd > overlayStart)

        val overlayBody = source.substring(overlayStart, overlayEnd)
        assertFalse(
            "AppearanceScreen inside padded active-session Box must not re-apply Modifier.padding(padding)",
            Regex("""AppearanceScreen\s*\(\s*Modifier\.padding\(padding\)""").containsMatchIn(overlayBody),
        )
    }
}
