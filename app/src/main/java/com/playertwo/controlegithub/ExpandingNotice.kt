package com.playertwo.controlegithub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics

/** Mensagem de falha e quando tentar de novo, juntas para o aviso não mudar enquanto recolhe. */
internal data class RetryNotice(
    val message: String,
    val retryAtEpochMillis: Long?,
)

internal fun retryNotice(
    message: String?,
    retryAtEpochMillis: Long?,
): RetryNotice? = message?.let { RetryNotice(it, retryAtEpochMillis) }

/**
 * Desenhado, mas sem leitura, toque nem foco: para o que está saindo ou ainda não chegou. Só o começo do toque é
 * consumido, o que basta para nada aqui ser acionado e deixa a página rolar com o dedo em cima.
 */
internal fun Modifier.inert(semantics: SemanticsPropertyReceiver.() -> Unit = {}): Modifier =
    clearAndSetSemantics(semantics)
        .focusProperties { canFocus = false }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (it.changedToDown()) it.consume() }
                }
            }
        }

/** Aviso que abre e recolhe empurrando o que vem depois. */
@Stable
internal class NoticeState<T : Any>(
    initial: T?,
) {
    internal val transition = MutableTransitionState(initial != null)
    internal var shown: T? by mutableStateOf(initial)
        private set
    internal var isComposed by mutableStateOf(false)
    private var hasValue by mutableStateOf(initial != null)

    /** Em listas, o item só existe enquanto isto for verdadeiro. Fora da tela, ele sai sem esperar o movimento. */
    val isPresent: Boolean get() = hasValue || (isComposed && (transition.currentState || !transition.isIdle))

    /** Abrindo ou recolhendo agora. */
    val isMoving: Boolean get() = isComposed && !transition.isIdle

    internal fun update(value: T?) {
        if (value != null) shown = value
        hasValue = value != null
        transition.targetState = value != null
    }
}

@Composable
internal fun <T : Any> rememberNotice(value: T?): NoticeState<T> {
    val state = remember { NoticeState(value) }
    state.update(value)
    return state
}

@Composable
internal fun <T : Any> NoticeSlot(
    state: NoticeState<T>,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val isLeaving = !state.transition.targetState
    if (isMotionOff()) {
        if (!isLeaving) state.shown?.let { Box(modifier) { content(it) } }
        return
    }
    DisposableEffect(state) {
        state.isComposed = true
        onDispose { state.isComposed = false }
    }
    AnimatedVisibility(
        visibleState = state.transition,
        modifier = modifier,
        enter = expandVertically(AppMotion.content(), Alignment.Top) + fadeIn(AppMotion.content()),
        exit = shrinkVertically(AppMotion.exit(), Alignment.Top) + fadeOut(AppMotion.exit()),
    ) {
        Box(if (isLeaving) Modifier.inert() else Modifier) { state.shown?.let { content(it) } }
    }
}

/** Para lugares que existem sempre na tela; em listas com item próprio, use [rememberNotice] e [NoticeSlot]. */
@Composable
internal fun <T : Any> ExpandingNotice(
    value: T?,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) = NoticeSlot(rememberNotice(value), modifier, content)
