package com.playertwo.controlegithub

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

/** Cresce de 0 a 1 uma única vez; quem já cresceu nasce inteiro, mesmo depois de reler ou de rolar a tela. */
@Composable
internal fun grownOnce(
    hasGrown: Boolean,
    onGrow: () -> Unit,
): () -> Float {
    if (isMotionOff()) {
        LaunchedEffect(Unit) { onGrow() }
        return { 1f }
    }
    val growth = remember { Animatable(if (hasGrown) 1f else 0f) }
    LaunchedEffect(Unit) {
        onGrow()
        growth.animateTo(1f, AppMotion.reach())
    }
    return { growth.value }
}

/** Resultado que chega aparece no lugar, sem deslizar: outros blocos da mesma lista mudam de altura sozinhos. */
@Composable
internal fun LazyItemScope.arrivalMotion(): Modifier {
    if (isMotionOff()) return Modifier
    return Modifier.animateItem(AppMotion.content(), placementSpec = null, fadeOutSpec = null)
}

/** Contorno que acende na linha escolhida e avisa onde ela está. Só a linha escolhida usa isto. */
@Composable
internal fun Modifier.litLine(
    color: Color,
    onShown: ((Float) -> Unit)?,
): Modifier {
    val light = remember { Animatable(0f) }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val report by rememberUpdatedState(onShown)
    LaunchedEffect(Unit) {
        withFrameNanos {}
        place[0]?.takeIf(LayoutCoordinates::isAttached)?.let { report?.invoke(it.positionInRoot().y) }
        light.animateTo(1f, AppMotion.content())
    }
    val alpha = if (isMotionOff()) 1f else light.value
    return onPlaced { place[0] = it }.border(2.dp, color.copy(alpha = alpha))
}

private val sightLimit = 96.dp
private val sightMargin = 24.dp

/** Sobe a linha que está a [offset] do topo da lista, para a folha e o teclado não a cobrirem. */
internal suspend fun LazyListState.keepAboveSheet(
    offset: Float,
    density: Density,
) {
    val (limit, margin) = with(density) { sightLimit.toPx() to sightMargin.toPx() }
    if (offset !in 0f..limit) animateScrollBy(offset - margin, AppMotion.reach())
}
