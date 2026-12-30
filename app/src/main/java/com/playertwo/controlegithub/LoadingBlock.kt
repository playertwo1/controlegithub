package com.playertwo.controlegithub

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private const val FIRST_BAR = 0.55f
private const val SECOND_BAR = 0.33f

/**
 * Guarda o lugar de [content] durante a primeira carga. O próprio conteúdo é medido, com dados neutros e sem ser
 * desenhado, para que o dado real entre no mesmo espaço. [order] atrasa a entrada em cascata.
 */
@Composable
internal fun LoadingBlock(
    isLoading: Boolean,
    order: Int,
    modifier: Modifier = Modifier,
    announcement: String? = null,
    content: @Composable () -> Unit,
) {
    val motionOff = isMotionOff()
    val arrival = remember { Animatable(if (isLoading) 0f else 1f) }
    val block = remember { Animatable(0f) }
    LaunchedEffect(isLoading, motionOff) {
        if (isLoading) {
            arrival.snapTo(0f)
            delay(AppMotion.SHOW_WAIT_AFTER_MILLIS)
            block.animateTo(1f, if (motionOff) snap() else AppMotion.content())
        } else if (arrival.value < 1f) {
            // Se nenhum bloco chegou a aparecer, o dado também entra direto.
            val isDirect = motionOff || block.value == 0f
            arrival.animateTo(1f, if (isDirect) snap() else AppMotion.arrive(order))
            block.snapTo(0f)
        }
    }
    val surface = MaterialTheme.colorScheme.surface
    val bars = MaterialTheme.colorScheme.surfaceVariant
    val inert =
        if (isLoading) {
            Modifier.inert {
                if (announcement != null) {
                    contentDescription = announcement
                    liveRegion = LiveRegionMode.Polite
                }
            }
        } else {
            Modifier
        }
    Box(
        modifier
            .then(inert)
            .drawBehind {
                val alpha = block.value * (1f - arrival.value)
                if (alpha == 0f) return@drawBehind
                val inset = 20.dp.toPx()
                val bar = 14.dp.toPx()
                drawRoundRect(surface, cornerRadius = CornerRadius(20.dp.toPx()), alpha = alpha)
                listOf(FIRST_BAR, SECOND_BAR).forEachIndexed { index, width ->
                    val top = inset + index * bar * 2
                    if (top + bar <= size.height) {
                        drawRoundRect(
                            color = bars,
                            topLeft = Offset(inset, top),
                            size = Size((size.width - inset * 2) * width, bar),
                            cornerRadius = CornerRadius(bar / 2),
                            alpha = alpha,
                        )
                    }
                }
            },
    ) {
        Box(
            Modifier.graphicsLayer {
                // Sem animação, o dado real aparece no mesmo quadro em que chega.
                alpha = if (motionOff) (if (isLoading) 0f else 1f) else arrival.value
            },
        ) { content() }
    }
}
