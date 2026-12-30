package com.playertwo.controlegithub

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private fun directory(
    path: String,
    step: Int,
) = CodePane(path, "main", step, CodeListing.Directory(emptyList()), null, CodePaneKind.DIRECTORY)

class ContentMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(1f))

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    private fun left(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .positionInRoot.x

    private fun top(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .positionInRoot.y

    @Test
    fun enteringAFolderComesFromTheRightAndGoingBackFromTheLeft() {
        var pane by mutableStateOf(directory("", 0))
        compose.setContent {
            CodePaneMotion(pane, Modifier.fillMaxSize()) { Text("Pasta", Modifier.testTag("pane_${it.path}")) }
        }
        compose.waitForIdle()
        val rest = left("pane_")
        compose.mainClock.autoAdvance = false

        compose.runOnIdle { pane = directory("app", 1) }
        frames(3)
        assertTrue(left("pane_app") > rest)
        // A pasta que sai não é lida.
        compose.onNodeWithTag("pane_").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(rest, left("pane_app"), 0f)

        compose.runOnIdle { pane = directory("", -1) }
        frames(3)
        assertTrue(left("pane_") < rest)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(rest, left("pane_"), 0f)

        // Perder a conexão depois de voltar não é navegar: o aviso aparece no lugar.
        compose.runOnIdle { pane = pane.copy(path = "aviso", kind = CodePaneKind.OFFLINE) }
        frames(3)
        assertEquals(rest, left("pane_aviso"), 0f)
        compose.mainClock.advanceTimeBy(1_000)
    }

    @Test
    fun starThatWasOnlyReadAppearsReadyAndTheTapAnimates() {
        var starred by mutableStateOf<Boolean?>(null)
        compose.setContent { Box(Modifier.testTag("star")) { StarIcon(starred, null, 48.dp, Color.Red) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        fun redPixels(): Int {
            val pixels = compose.onNodeWithTag("star").captureToImage().toPixelMap()
            return (0 until pixels.width).sumOf { x ->
                (0 until pixels.height).count { y -> pixels[x, y].let { it.red > 0.8f && it.green < 0.2f } }
            }
        }
        compose.runOnIdle { starred = true }
        frames(2)
        val read = redPixels()
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals("a leitura não anima", redPixels(), read)

        compose.runOnIdle { starred = false }
        compose.mainClock.advanceTimeBy(1_000)
        assertTrue(redPixels() < read)
        compose.runOnIdle { starred = true }
        frames(3)
        assertTrue("o toque começa do estado anterior", redPixels() < read)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(read, redPixels())
    }

    @Test
    fun filteredListSlidesTheRemainingItemsWithoutAJump() {
        var visible by mutableStateOf(listOf(1, 2, 3))
        compose.setContent {
            LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxSize()) {
                items(visible, key = { it }) { Text("$it", itemMotion().height(80.dp).testTag("item_$it")) }
            }
        }
        compose.waitForIdle()
        val first = top("item_1")
        val before = top("item_3")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { visible = listOf(1, 3) }
        frames(4)
        assertEquals("o que fica parado não se mexe", first, top("item_1"), 0f)
        val midway = top("item_3")
        frames(4)
        val later = top("item_3")
        compose.mainClock.advanceTimeBy(1_000)
        val end = top("item_3")
        assertTrue("desliza em vez de pular: $before, $midway, $later, $end", before > midway && midway > later)
        assertTrue("ainda não tinha chegado: $later, $end", later > end)
        compose.onNodeWithTag("item_2").assertDoesNotExist()
    }

    @Test
    fun countShowsOnlyTheNewValueWhileItRolls() {
        var count by mutableLongStateOf(12)
        compose.setContent { RollingCount(count) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { count = 13 }
        frames(3)
        compose.onNodeWithText("13").assertExists()
        compose.onNodeWithText("12").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("13").assertExists()
    }

    @Test
    fun resultsArriveOnceAndInOrder() {
        var load by mutableIntStateOf(0)
        var ready by mutableStateOf(false)
        lateinit var cascade: Cascade
        compose.setContent { cascade = rememberCascade(load, ready) }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            load = 1
            ready = true
        }
        // A carga 1 começou sem resultado na tela apenas se "ready" chegar depois: aqui ela já nasce pronta.
        frames(2)
        assertEquals(1f, cascade.shown(0), 0f)

        compose.runOnIdle {
            load = 2
            ready = false
        }
        frames(2)
        assertEquals(0f, cascade.shown(0), 0f)
        compose.runOnIdle { ready = true }
        frames(8)
        assertTrue(cascade.shown(0) > cascade.shown(1))
        assertEquals("do sexto em diante, todos juntos", cascade.shown(5), cascade.shown(40), 0f)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(1f, cascade.shown(40), 0f)
    }

    @Test
    fun downloadBarFollowsTheBytesAndInstallOnlyAppearsWhenDone() {
        var view by mutableStateOf(ReleaseDownloadView(ReleaseDownloadStep.IDLE))
        compose.setContent {
            ControleTheme(AppThemeMode.LIGHT) {
                Column {
                    ReleaseDownloadActions(view, onDownload = {}, onCancel = {}, onInstall = {})
                    ReleaseDownloadBar(view.progress)
                }
            }
        }
        compose.onNodeWithText("Baixar").assertExists()
        compose.onNodeWithText("Instalar").assertDoesNotExist()

        fun received(bytes: Long) {
            val progress = ReleaseDownloadProgress(bytes, 1000)
            compose.runOnIdle { view = ReleaseDownloadView(ReleaseDownloadStep.RUNNING, progress = progress) }
            compose.waitForIdle()
            compose
                .onNodeWithTag("release_download_bar")
                .assertRangeInfoEquals(ProgressBarRangeInfo(bytes / 1000f, 0f..1f))
            compose.onNodeWithText("Cancelar").assertExists()
            compose.onNodeWithText("Instalar").assertDoesNotExist()
        }
        received(250)
        received(1000)

        compose.runOnIdle { view = ReleaseDownloadView(ReleaseDownloadStep.DONE, "Baixado · sem hash publicado") }
        compose.waitForIdle()
        compose
            .onNodeWithText("Baixado · sem hash publicado")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        compose.onNodeWithText("Instalar").assertExists()
        compose.onNodeWithTag("release_download_bar").assertDoesNotExist()
    }
}

class ContentWithoutMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(0f))

    @Test
    fun paneCountAndResultsGoStraightToTheFinalState() {
        var pane by mutableStateOf(directory("", 0))
        var count by mutableLongStateOf(12)
        lateinit var cascade: Cascade
        lateinit var waiting: Cascade
        compose.setContent {
            Column {
                waiting = rememberCascade(0, isReady = false)
                cascade = rememberCascade(count, count == 13L)
                RollingCount(count)
                CodePaneMotion(pane, Modifier.fillMaxSize()) { Text("Pasta", Modifier.testTag("pane_${it.path}")) }
            }
        }
        compose.waitForIdle()
        val rest =
            compose
                .onNodeWithTag("pane_")
                .fetchSemanticsNode()
                .positionInRoot.x
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            pane = directory("app", 1)
            count = 13
        }
        compose.mainClock.advanceTimeByFrame()
        assertEquals(
            rest,
            compose
                .onNodeWithTag("pane_app")
                .fetchSemanticsNode()
                .positionInRoot.x,
            0f,
        )
        compose.onNodeWithTag("pane_").assertDoesNotExist()
        compose.onNodeWithText("13").assertExists()
        assertEquals(1f, cascade.shown(5), 0f)
        assertEquals("sem animação, nada espera a vez", 1f, waiting.shown(5), 0f)
    }
}
