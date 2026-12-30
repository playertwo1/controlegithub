package com.playertwo.controlegithub

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import kotlin.math.abs

private const val RECEDED = -1f
private const val OUTSIDE = 1f

/**
 * Desenha a pilha de rotas. Quem sai da pilha é descartado na hora, como sem animação: o que desliza para fora é
 * só a última imagem da tela. Assim, uma resposta atrasada, um diálogo ou um toque não agem depois do Voltar.
 */
@Composable
internal fun <T : Any> RouteLayers(
    stack: List<T>,
    modifier: Modifier = Modifier,
    canBeActive: Boolean = true,
    content: @Composable (route: T, isActive: Boolean) -> Unit,
) {
    val motionOff = isMotionOff()
    val graphics = LocalGraphicsContext.current
    val pictures = remember(graphics) { RoutePictures(graphics) }
    DisposableEffect(pictures) { onDispose { pictures.release() } }
    val history = remember { RouteHistory(stack) }
    val step = remember(stack) { history.moveTo(stack) }
    Box(modifier) {
        stack.forEachIndexed { index, route ->
            key(index, route) {
                val isTop = index == stack.lastIndex
                val isActive = isTop && canBeActive
                val picture = pictures[index]
                // Esta caixa não se desloca: durante a entrada, o toque fora do destino não chega à tela de baixo.
                Box(Modifier.fillMaxSize().zIndex(index.toFloat()).pointerInput(Unit) { }) {
                    Surface(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .routeLayer(
                                    isCovered = !isTop,
                                    startsOutside = index == step.enteringIndex,
                                    onMoved = { picture.position = it },
                                ).then(if (isActive) Modifier else Modifier.clearAndSetSemantics { })
                                .recordInto(picture.layer),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        content(route, isActive)
                    }
                }
            }
        }
        // Decidido na hora da saída: religar as animações depois não faz a tela antiga aparecer.
        val showsLeaving = remember(step) { step.leavingIndex >= 0 && !motionOff }
        if (showsLeaving) {
            key(step) {
                LeavingPicture(
                    picture = pictures[step.leavingIndex],
                    onGone = { pictures.release(step.leavingIndex) },
                    modifier = Modifier.zIndex(stack.size.toFloat()),
                )
            }
        }
    }
}

private class RouteStep(
    val enteringIndex: Int = -1,
    val leavingIndex: Int = -1,
)

/** Compara a pilha nova com a anterior: um item a mais entra, um item a menos sai, o resto troca direto. */
private class RouteHistory<T : Any>(
    private var current: List<T>,
) {
    fun moveTo(next: List<T>): RouteStep {
        val previous = current
        current = next
        return when {
            next.isNotEmpty() && next.dropLast(1) == previous -> RouteStep(enteringIndex = next.lastIndex)
            previous.isNotEmpty() && previous.dropLast(1) == next -> RouteStep(leavingIndex = previous.lastIndex)
            else -> RouteStep()
        }
    }
}

/** Última imagem de uma tela e onde ela estava, para a saída continuar do mesmo ponto. */
private class RoutePicture(
    val layer: GraphicsLayer,
    var position: Float = 0f,
)

/** Uma imagem por posição da pilha. Fica aqui, e não na tela, para sobreviver a ela. */
private class RoutePictures(
    private val graphics: GraphicsContext,
) {
    private val pictures = mutableMapOf<Int, RoutePicture>()

    operator fun get(index: Int) = pictures.getOrPut(index) { RoutePicture(graphics.createGraphicsLayer()) }

    fun release(index: Int) {
        pictures.remove(index)?.let { graphics.releaseGraphicsLayer(it.layer) }
    }

    fun release() = pictures.keys.toList().forEach(::release)
}

private fun Modifier.recordInto(picture: GraphicsLayer): Modifier =
    drawWithContent {
        picture.record { this@drawWithContent.drawContent() }
        drawLayer(picture)
    }

/** Só desenho: não tem semântica nem recebe toque. */
@Composable
private fun LeavingPicture(
    picture: RoutePicture,
    onGone: () -> Unit,
    modifier: Modifier,
) {
    var isVisible by remember { mutableStateOf(true) }
    val position = remember { Animatable(picture.position.coerceIn(0f, OUTSIDE)) }
    LaunchedEffect(position) {
        position.animateTo(OUTSIDE, AppMotion.exit())
        isVisible = false
        // A imagem guarda a tela inteira: solta depois do quadro em que parou de ser desenhada.
        withFrameNanos { }
        withFrameNanos { }
        onGone()
    }
    if (isVisible) {
        Box(modifier.fillMaxSize().slideAndFade { position.value }.drawBehind { drawLayer(picture.layer) })
    }
}

/** Recua e esmaece a tela coberta por outra. Mudar no meio parte de onde a tela está. */
@Composable
internal fun Modifier.routeLayer(
    isCovered: Boolean,
    startsOutside: Boolean = false,
    onMoved: (Float) -> Unit = {},
): Modifier {
    val motionOff = isMotionOff()
    val target = if (isCovered) RECEDED else 0f
    val position = remember { Animatable(if (startsOutside && !motionOff) OUTSIDE else target) }
    LaunchedEffect(target, motionOff) {
        when {
            motionOff -> position.snapTo(target)
            position.value > target -> position.animateTo(target, AppMotion.enter())
            else -> position.animateTo(target, AppMotion.content())
        }
    }
    return slideAndFade { (if (motionOff) target else position.value).also(onMoved) }
}

/** 0 é o centro, -1 é recuada e 1 é fora, à direita. */
private fun Modifier.slideAndFade(position: () -> Float): Modifier =
    graphicsLayer {
        val shown = position()
        val distance = if (shown > 0f) AppMotion.enterDistance else AppMotion.recedeDistance
        translationX = shown * distance.toPx()
        alpha = 1f - abs(shown)
    }
