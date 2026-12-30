package com.playertwo.controlegithub

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp

/** Durações e curvas de `docs/design/movimento/README.md`. Nenhuma tela define números próprios. */
@Suppress("MagicNumber")
internal object AppMotion {
    const val CONTENT_MILLIS = 200
    const val TAB_MILLIS = 300
    const val ENTER_MILLIS = 350

    /** Barra que cresce e rolagem até um alvo. */
    const val REACH_MILLIS = 500
    const val EXIT_MILLIS = 200
    const val CASCADE_MILLIS = 40

    /** Leitura mais rápida que isto não mostra espera nenhuma: o conteúdo aparece direto. */
    const val SHOW_WAIT_AFTER_MILLIS = 120L
    const val CASCADE_ITEMS = 6

    /** "Por que parou": uma regra de cada vez, na ordem em que são avaliadas. */
    const val RULE_MILLIS = 120

    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val enter = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val exit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    /** A tela que abre entra desta distância; a de baixo recua a outra. */
    val enterDistance = 60.dp
    val recedeDistance = 30.dp

    fun <T> content(): FiniteAnimationSpec<T> = tween(CONTENT_MILLIS, easing = standard)

    fun <T> tab(): FiniteAnimationSpec<T> = tween(TAB_MILLIS, easing = standard)

    fun <T> reach(): FiniteAnimationSpec<T> = tween(REACH_MILLIS, easing = standard)

    fun <T> enter(): FiniteAnimationSpec<T> = tween(ENTER_MILLIS, easing = enter)

    /** Entrada em cascata: cada item começa um pouco depois do anterior, até o sexto. */
    fun <T> arrive(order: Int): FiniteAnimationSpec<T> {
        val delayMillis = order.coerceIn(0, CASCADE_ITEMS - 1) * CASCADE_MILLIS
        return tween(CONTENT_MILLIS, delayMillis, standard)
    }

    /** Entrada de um cartão que chega de outra lista: espera a lista abrir o espaço. */
    fun <T> land(): FiniteAnimationSpec<T> = tween(CONTENT_MILLIS, EXIT_MILLIS, standard)

    /** Mola curta, só para confirmar um toque. */
    fun <T> pop(): FiniteAnimationSpec<T> = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)

    fun <T> exit(): FiniteAnimationSpec<T> = tween(EXIT_MILLIS, easing = exit)
}

/** Escala de animação do sistema em 0: a tela vai direto ao estado final, sem nem um quadro intermediário. */
@Composable
internal fun isMotionOff(): Boolean {
    val scope = rememberCoroutineScope()
    return scope.coroutineContext[MotionDurationScale]?.scaleFactor == 0f
}

/**
 * Margens de antes de [frozen] ligar. O Scaffold devolve sempre o mesmo objeto e muda o valor dentro dele, por isso
 * aqui é preciso copiar os números. Sem congelar, devolve o próprio objeto, lido só na medição.
 */
@Composable
internal fun PaddingValues.keptWhile(frozen: Boolean): PaddingValues {
    val direction = LocalLayoutDirection.current
    val wasFree = remember { BooleanArray(1) }
    if (!frozen) wasFree[0] = true
    return remember(this, frozen, direction) {
        if (frozen && wasFree[0]) {
            PaddingValues(
                start = calculateStartPadding(direction),
                top = calculateTopPadding(),
                end = calculateEndPadding(direction),
                bottom = calculateBottomPadding(),
            )
        } else {
            this
        }
    }
}
