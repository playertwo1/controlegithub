package com.playertwo.controlegithub

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Pressão contada por relógio: não depende da escala de animação do Android. */
internal const val HOLD_MILLIS = 900L
private const val FILL_ALPHA = 0.35f
private val confirmKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/** Só [onHeld] confirma. O leitor de tela e o teclado chamam [onAccessibleClick], que abre um diálogo. */
@Composable
internal fun HoldToMergeButton(
    onHeld: () -> Unit,
    onAccessibleClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var holding by remember { mutableStateOf(false) }
    val held by rememberUpdatedState(onHeld)
    val haptics = LocalHapticFeedback.current
    val fill =
        animateFloatAsState(
            targetValue = if (holding) 1f else 0f,
            animationSpec = if (holding) tween(HOLD_MILLIS.toInt(), easing = LinearEasing) else AppMotion.exit(),
            label = "segurar para integrar",
        )
    // Sem animação, a barra cheia de uma vez pareceria concluída: só o texto muda.
    val motionOff = isMotionOff()
    val fillColor = MaterialTheme.colorScheme.primary.copy(alpha = FILL_ALPHA)
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(26.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(shape)
                .background(MaterialTheme.colorScheme.primaryContainer)
                .drawBehind { if (!motionOff) drawRect(fillColor, size = Size(size.width * fill.value, size.height)) }
                .focusBorder(isFocused, MaterialTheme.colorScheme.primary, shape)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    onClick(label = "Abrir a confirmação") {
                        onAccessibleClick()
                        true
                    }
                }.onKeyEvent { event ->
                    val confirms = event.key in confirmKeys
                    if (confirms && event.type == KeyEventType.KeyUp) onAccessibleClick()
                    confirms
                }.focusable(interactionSource = interactionSource)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        holding = true
                        val released = withTimeoutOrNull(HOLD_MILLIS) { awaitRelease(down.id) }
                        holding = false
                        if (released == null) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            held()
                        }
                    }
                },
    ) {
        Text(
            if (holding) "Continue segurando" else "Segure para integrar",
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

private fun Modifier.focusBorder(
    focused: Boolean,
    color: Color,
    shape: Shape,
): Modifier = if (focused) border(2.dp, color, shape) else this

/** Termina quando o dedo sobe ou sai do botão. */
private suspend fun AwaitPointerEventScope.awaitRelease(pointer: PointerId) {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == pointer } ?: return
        change.consume()
        val inside =
            change.position.x in 0f..size.width.toFloat() && change.position.y in 0f..size.height.toFloat()
        if (!change.pressed || !inside) return
    }
}
