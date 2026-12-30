@file:Suppress("TooManyFunctions")

package com.playertwo.controlegithub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Número que persegue [target]; com a escala de animação em 0, é o próprio [target]. */
@Composable
internal fun followed(
    target: Float,
    spec: FiniteAnimationSpec<Float> = AppMotion.content(),
): Float {
    val value by animateFloatAsState(target, spec, label = "followed")
    return if (isMotionOff()) target else value
}

/** Troca de conteúdo no mesmo lugar. O que sai não é lido, não recebe toque nem foco. */
@Suppress("LongParameterList")
@Composable
internal fun <T> SwapContent(
    target: T,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    contentKey: (T) -> Any? = { it },
    movement: AnimatedContentTransitionScope<T>.() -> ContentTransform = {
        fadeIn(AppMotion.content()) togetherWith fadeOut(AppMotion.exit())
    },
    content: @Composable (T) -> Unit,
) {
    if (isMotionOff()) {
        Box(modifier, contentAlignment) { key(contentKey(target)) { content(target) } }
        return
    }
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        transitionSpec = movement,
        contentAlignment = contentAlignment,
        contentKey = contentKey,
        label = "swap",
    ) { shown ->
        val isLeaving = contentKey(shown) != contentKey(target)
        Box(if (isLeaving) Modifier.inert() else Modifier) { content(shown) }
    }
}

/** Contagem que rola para cima quando cresce e para baixo quando diminui. */
@Composable
internal fun RollingCount(
    value: Long,
    modifier: Modifier = Modifier,
    text: @Composable (Long) -> Unit = {
        Text(
            text = it.toString(),
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth(),
        )
    },
) = SwapContent(
    target = value,
    modifier = modifier,
    contentAlignment = Alignment.TopEnd,
    movement = {
        val from = if (targetState > initialState) 1 else -1
        (slideInVertically(AppMotion.content()) { it * from } + fadeIn(AppMotion.content())) togetherWith
            (slideOutVertically(AppMotion.content()) { it * -from } + fadeOut(AppMotion.content()))
    },
    content = text,
)

/** Valor que troca com uma mola curta, para a confirmação de um toque. */
@Composable
internal fun <T> PoppingContent(
    target: T,
    content: @Composable (T) -> Unit,
) = SwapContent(
    target = target,
    contentAlignment = Alignment.Center,
    movement = {
        (scaleIn(AppMotion.pop(), POP_FROM) + fadeIn(AppMotion.content())) togetherWith
            fadeOut(AppMotion.exit()) using SizeTransform(clip = false)
    },
    content = content,
)

private const val POP_FROM = 0.6f

/** Conteúdo que a pessoa acabou de criar: abre o próprio espaço. O que já estava na tela aparece direto. */
@Composable
internal fun ArrivingItem(
    isNew: Boolean,
    content: @Composable () -> Unit,
) {
    val entrance = remember { MutableTransitionState(!isNew).apply { targetState = true } }
    if (isMotionOff()) {
        content()
        return
    }
    AnimatedVisibility(
        visibleState = entrance,
        enter = expandVertically(AppMotion.tab(), Alignment.Top) + fadeIn(AppMotion.tab()),
        exit = ExitTransition.None,
    ) { content() }
}

/**
 * Estrela que enche com uma mola curta ao marcar e esvazia sem mola ao desmarcar. [isFilled] nulo é estado ainda não
 * lido: quando a leitura chega, a estrela aparece pronta, porque ninguém tocou nela.
 */
@Composable
internal fun StarIcon(
    isFilled: Boolean?,
    contentDescription: String?,
    size: Dp,
    tint: Color = MaterialTheme.colorScheme.primary,
) {
    val fill =
        key(isFilled == null) {
            followed(if (isFilled == true) 1f else 0f, if (isFilled == true) AppMotion.pop() else AppMotion.exit())
        }
    Box(Modifier.size(size)) {
        Icon(AppIcons.StarBorder, contentDescription, Modifier.size(size), tint)
        Icon(
            imageVector = Icons.Filled.Star,
            contentDescription = null,
            tint = tint,
            modifier =
                Modifier.size(size).graphicsLayer {
                    scaleX = fill.coerceAtLeast(0f)
                    scaleY = scaleX
                    alpha = fill.coerceIn(0f, 1f)
                },
        )
    }
}

/**
 * Item de lista que desliza para o lugar novo e some no lugar. [canSlide] desliga o deslize enquanto outro movimento
 * já empurra a lista, para que os dois não disputem a posição.
 */
@Composable
internal fun LazyGridItemScope.itemMotion(canSlide: Boolean = true): Modifier =
    if (isMotionOff()) {
        Modifier
    } else {
        Modifier.animateItem(AppMotion.content(), if (canSlide) AppMotion.tab() else null, AppMotion.exit())
    }

@Composable
internal fun LazyItemScope.itemMotion(canSlide: Boolean = true): Modifier =
    if (isMotionOff()) {
        Modifier
    } else {
        Modifier.animateItem(AppMotion.content(), if (canSlide) AppMotion.tab() else null, AppMotion.exit())
    }

/** Cartão de coluna: some no lugar ao sair. O recém-movido só entra depois que o espaço abriu. */
@Composable
internal fun LazyItemScope.cardMotion(isJustMoved: Boolean): Modifier =
    if (isMotionOff()) {
        Modifier
    } else {
        val arrival = if (isJustMoved) AppMotion.land<Float>() else AppMotion.content()
        Modifier.animateItem(arrival, AppMotion.tab(), AppMotion.exit())
    }

/** Lista que está no topo continua no topo quando chega um item antes do primeiro; rolada, fica onde estava. */
@Composable
internal fun rememberListStuckToTop(firstKey: Any?): LazyListState {
    val state = rememberLazyListState()
    val known = remember { mutableListOf(firstKey) }
    SideEffect {
        if (known.single() != firstKey) {
            known[0] = firstKey
            val isAtTop = state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0
            if (isAtTop) state.requestScrollToItem(0)
        }
    }
    return state
}

/** Ritmo de uma cascata: do item [items] em diante, todos entram juntos. */
internal data class CascadePace(
    val items: Int = AppMotion.CASCADE_ITEMS,
    val stepMillis: Int = AppMotion.CASCADE_MILLIS,
) {
    val totalMillis: Int get() = AppMotion.CONTENT_MILLIS + (items - 1) * stepMillis
}

/** Entrada da primeira carga de uma lista: um relógio só, com cada item um pouco depois do anterior. */
@Stable
internal class Cascade(
    private val clock: Animatable<Float, AnimationVector1D>,
    private val isOff: Boolean,
    private val pace: CascadePace,
) {
    fun shown(order: Int): Float {
        if (isOff) return 1f
        val start = order.coerceIn(0, pace.items - 1) * pace.stepMillis
        val elapsed = clock.value * pace.totalMillis - start
        return AppMotion.standard.transform((elapsed / AppMotion.CONTENT_MILLIS).coerceIn(0f, 1f))
    }

    suspend fun play() {
        clock.animateTo(1f, tween(pace.totalMillis, easing = LinearEasing))
    }
}

/**
 * Uma entrada para cada [load]. O que já estava pronto na primeira composição aparece direto, a não ser que
 * [playsWhenReady] peça a entrada mesmo assim.
 */
@Composable
internal fun rememberCascade(
    load: Any,
    isReady: Boolean,
    pace: CascadePace = CascadePace(),
    playsWhenReady: Boolean = false,
): Cascade {
    val isOff = isMotionOff()
    val clock = remember(load) { Animatable(if (isReady && !playsWhenReady) 1f else 0f) }
    val cascade = remember(clock, isOff, pace) { Cascade(clock, isOff, pace) }
    LaunchedEffect(cascade, isReady) { if (isReady) cascade.play() }
    return cascade
}

private val arriveDistance = 12.dp

/** Com opacidade 0 o leitor de tela trata o item como invisível; isto não se vê e já pode ser lido. */
private const val UNSEEN_ALPHA = 0.01f

internal fun Modifier.arriving(
    cascade: Cascade,
    order: Int,
): Modifier =
    graphicsLayer {
        val shown = cascade.shown(order)
        alpha = shown.coerceAtLeast(UNSEEN_ALPHA)
        translationY = (1f - shown) * arriveDistance.toPx()
    }
