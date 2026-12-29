package com.playertwo.controlegithub

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

internal class FixedScale(
    override val scaleFactor: Float,
) : MotionDurationScale

/** Menu e pilha de telas de verdade, com telas fictícias no lugar das que usam a rede. */
private class NavigationHarness(
    private val compose: ComposeContentTestRule,
) {
    val clicks = mutableListOf<String>()
    private var stack: MutableState<List<String>> = mutableStateOf(emptyList())
    private var visible by mutableStateOf(true)
    private var page by mutableIntStateOf(0)

    val indicator: Float
        get() =
            compose
                .onNode(SemanticsMatcher.keyIsDefined(NavigationIndicatorPosition), useUnmergedTree = true)
                .fetchSemanticsNode()
                .config[NavigationIndicatorPosition]

    fun tab(label: String) = compose.onNode(hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    /** Entrega a mudança ao Compose sem avançar o relógio do teste. */
    fun open(vararg routes: String) {
        compose.runOnIdle { stack.value = routes.toList() }
        compose.waitForIdle()
    }

    fun exists(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    fun left(tag: String) =
        compose
            .onNodeWithTag(tag)
            .fetchSemanticsNode()
            .positionInRoot.x

    @Composable
    fun Tabs() {
        ControleTheme(AppThemeMode.DARK) {
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).tabFade(page)) {
                    Text("Aba $page", Modifier.testTag("tab_content").clickable { clicks += "aba $page" })
                }
                FloatingNavigationBar(page) { page = it }
            }
        }
    }

    fun show(visible: Boolean) {
        compose.runOnIdle { this.visible = visible }
        compose.waitForIdle()
    }

    /** A tela sai da composição e volta com o estado salvo, como numa recriação da Activity. */
    @Composable
    fun RecreatableRoutes() {
        val holder = rememberSaveableStateHolder()
        if (visible) holder.SaveableStateProvider("rotas") { Routes() }
    }

    @Composable
    fun Routes() {
        val current = rememberSaveable { mutableStateOf(emptyList<String>()) }
        stack = current
        val stack = current.value
        ControleTheme(AppThemeMode.DARK) {
            Box(Modifier.fillMaxSize().testTag("root")) {
                val hidden = if (stack.isEmpty()) Modifier else Modifier.clearAndSetSemantics { }
                Box(Modifier.fillMaxSize().routeLayer(isCovered = stack.isNotEmpty()).then(hidden)) {
                    LazyColumn(Modifier.fillMaxSize().testTag("list")) {
                        items(100) { Text("Linha $it", Modifier.fillMaxWidth().height(48.dp).clickable { clicks += "linha $it" }) }
                    }
                }
                RouteLayers(stack, Modifier.fillMaxSize()) { route, isActive ->
                    var opened by rememberSaveable { mutableIntStateOf(0) }
                    Box(Modifier.fillMaxSize().testTag(route).clickable { clicks += route }) {
                        Text("$route ativo=$isActive toques=$opened", Modifier.clickable { opened++ })
                    }
                }
            }
        }
    }
}

class NavigationMotionUiTest {
    // A CI roda com a escala do sistema em 0: a escala 1 vem daqui.
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(1f))

    private val harness = NavigationHarness(compose)

    private fun frames(count: Int) = repeat(count) { compose.mainClock.advanceTimeByFrame() }

    @Test
    fun indicatorSlidesAndTheNewTabTakesTouchBeforeItArrives() {
        compose.setContent { harness.Tabs() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        harness.tab("Trabalho").performClick()
        frames(5)

        assertTrue("${harness.indicator}", harness.indicator in 0.01f..1.99f)
        compose.onNodeWithTag("tab_content").performClick()
        frames(1)
        assertEquals(listOf("aba 2"), harness.clicks)

        compose.mainClock.advanceTimeBy(AppMotion.TAB_MILLIS.toLong())
        assertEquals(2f, harness.indicator, 0f)
    }

    @Test
    fun lastTapWinsWithoutRestartingTheIndicator() {
        compose.setContent { harness.Tabs() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        harness.tab("Repos").performClick()
        frames(5)
        val interrupted = harness.indicator
        assertTrue("$interrupted", interrupted > 0f)

        harness.tab("Avisos").performClick()
        val path =
            List(30) {
                frames(1)
                harness.indicator
            }
        assertTrue("$interrupted $path", (listOf(interrupted) + path).zipWithNext().all { (a, b) -> b >= a })
        assertEquals(3f, path.last(), 0f)
    }

    @Test
    fun detailEntersFromTheRightAndBackKeepsTheListWhereItWas() {
        compose.setContent { harness.Routes() }
        compose.onNodeWithTag("list").performScrollToIndex(40)
        compose.onNodeWithText("Linha 40").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        harness.open("detalhe")
        frames(3)
        assertTrue(harness.left("detalhe") > 0f)
        compose.onNodeWithTag("list").assertDoesNotExist()
        // A faixa que o destino ainda não cobriu também não aciona a tela de baixo.
        compose.onNodeWithTag("root").performTouchInput { click(centerLeft + Offset(1f, 0f)) }
        frames(1)
        assertEquals(emptyList<String>(), harness.clicks)

        compose.mainClock.advanceTimeBy(AppMotion.ENTER_MILLIS + 50L)
        assertEquals(0f, harness.left("detalhe"), 0f)

        harness.open()
        frames(3)
        // Da tela que sai só resta a imagem: ela não é lida nem recebe toque.
        compose.onNodeWithTag("detalhe").assertDoesNotExist()
        assertTrue(harness.left("list") < 0f)
        compose.onNodeWithTag("list").performTouchInput {
            down(center)
            up()
        }
        frames(1)
        assertEquals(1, harness.clicks.size)
        assertTrue("${harness.clicks}", harness.clicks.single().startsWith("linha "))

        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(0f, harness.left("list"), 0f)
        compose.onNodeWithText("Linha 40").assertIsDisplayed()
    }

    @Test
    fun screenBelowKeepsItsStateAndReopeningDuringTheExitWorks() {
        compose.setContent { harness.Routes() }
        harness.open("um")
        compose.onNodeWithText("um ativo=true toques=0").performClick()
        compose.onNodeWithText("um ativo=true toques=1").assertExists()
        harness.open("um", "dois")
        compose.onNodeWithText("dois ativo=true toques=0").assertExists()
        compose.onNodeWithTag("um").assertDoesNotExist()

        compose.mainClock.autoAdvance = false
        harness.open("um")
        frames(3)
        harness.open("um", "dois")
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(0f, harness.left("dois"), 0f)

        harness.open("um")
        compose.onNodeWithText("um ativo=true toques=1").assertIsDisplayed()
        compose.onNodeWithTag("dois").assertDoesNotExist()
    }

    @Test
    fun listAtTheEndStaysInPlaceWhileTheMenuIsHidden() {
        var covered by mutableStateOf(false)
        compose.setContent {
            Scaffold(bottomBar = { if (!covered) Box(Modifier.fillMaxWidth().height(80.dp).testTag("menu")) }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding.keptWhile(covered))) {
                    LazyColumn(Modifier.fillMaxSize().testTag("list")) {
                        items(100) { Text("Linha $it", Modifier.fillMaxWidth().height(48.dp)) }
                    }
                }
            }
        }
        compose.onNodeWithTag("list").performScrollToIndex(99)
        val before = compose.onNodeWithText("Linha 99").fetchSemanticsNode().positionInRoot

        compose.runOnIdle { covered = true }
        compose.waitForIdle()
        assertFalse(harness.exists("menu"))
        assertEquals(before, compose.onNodeWithText("Linha 99").fetchSemanticsNode().positionInRoot)

        compose.runOnIdle { covered = false }
        compose.waitForIdle()
        assertTrue(harness.exists("menu"))
        assertEquals(before, compose.onNodeWithText("Linha 99").fetchSemanticsNode().positionInRoot)
    }

    @Test
    fun recreationInTheMiddleOfTheTransitionShowsTheDestination() {
        compose.setContent { harness.RecreatableRoutes() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        harness.open("detalhe")
        frames(3)
        assertTrue(harness.left("detalhe") > 0f)

        harness.show(false)
        frames(2)
        assertFalse(harness.exists("detalhe"))
        harness.show(true)
        frames(2)
        // Com o relógio parado, a posição final prova que a entrada não recomeça.
        assertEquals(0f, harness.left("detalhe"), 0f)
        compose.onNodeWithText("detalhe ativo=true toques=0").assertIsDisplayed()
    }

    @Test
    fun leavingScreenIsDisposedAtOnceAndOnlyItsPictureSlidesOut() {
        var composed = 0
        var stack by mutableStateOf(listOf(Color.Red))
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color.Blue).testTag("root")) {
                RouteLayers(stack, Modifier.fillMaxSize()) { color, _ ->
                    DisposableEffect(Unit) {
                        composed++
                        onDispose { composed-- }
                    }
                    // Uma camada própria dentro da tela também precisa sobreviver na imagem.
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.99f }.background(color))
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, composed)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { stack = emptyList() }
        compose.waitForIdle()
        frames(3)

        assertEquals(0, composed)
        val leaving = centerColor()
        assertTrue("$leaving", leaving.red > 0.2f)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(Color.Blue, centerColor())
    }

    private fun centerColor(): Color {
        val pixels = compose.onNodeWithTag("root").captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2]
    }
}

class NavigationWithoutMotionUiTest {
    @get:Rule val compose = createComposeRule(effectContext = FixedScale(0f))

    private val harness = NavigationHarness(compose)

    @Test
    fun everyFrameIsAlreadyTheFinalOne() {
        compose.setContent { harness.Routes() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        harness.open("detalhe")
        val entering = positions("detalhe")
        harness.open()
        val returning = positions("list")

        assertEquals(setOf(0f), entering)
        assertEquals(setOf(0f), returning)
    }

    /** Onde a tela apareceu em cada um dos próximos quadros. */
    private fun positions(tag: String): Set<Float> =
        List(5) {
            compose.mainClock.advanceTimeByFrame()
            if (harness.exists(tag)) harness.left(tag) else null
        }.filterNotNull().toSet()

    @Test
    fun indicatorJumpsToTheTab() {
        compose.setContent { harness.Tabs() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        harness.tab("Avisos").performClick()
        val path =
            List(5) {
                compose.mainClock.advanceTimeByFrame()
                harness.indicator
            }
        assertTrue("$path", path.all { it == 0f || it == 3f })
        assertEquals(3f, path.last(), 0f)
    }
}
