package com.playertwo.controlegithub

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** O mesmo tamanho do indicador do Material 3, para o menu parado não mudar. */
private val indicatorSize = 56.dp to 32.dp
private val tabs =
    listOf(
        "Início" to Icons.Outlined.Home,
        "Repos" to AppIcons.Folder,
        "Trabalho" to Icons.Outlined.CheckCircle,
        "Avisos" to Icons.Outlined.Notifications,
    )

/** Posição do indicador em abas (1,5 está entre a segunda e a terceira). Só os testes leem. */
internal val NavigationIndicatorPosition = SemanticsPropertyKey<Float>("NavigationIndicatorPosition")

/** Menu flutuante. O indicador desliza de onde estiver até a última aba tocada. */
@Composable
internal fun FloatingNavigationBar(
    page: Int,
    onSelect: (Int) -> Unit,
) {
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 10.dp)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            val sliding = animateFloatAsState(page.toFloat(), AppMotion.tab(), label = "indicador do menu")
            val motionOff = isMotionOff()
            val position = { if (motionOff) page.toFloat() else sliding.value }
            val centers = remember { mutableStateMapOf<Int, Offset>() }
            var bar by remember { mutableStateOf<LayoutCoordinates?>(null) }
            val colors = NavigationBarItemDefaults.colors()
            Box(
                Modifier
                    .semantics { this[NavigationIndicatorPosition] = position() }
                    .onGloballyPositioned { bar = it }
                    .drawBehind { drawIndicator(centers, position(), colors.selectedIndicatorColor) },
            ) {
                NavigationBar(containerColor = Color.Transparent, windowInsets = WindowInsets(0, 0, 0, 0)) {
                    tabs.forEachIndexed { index, (label, icon) ->
                        NavigationBarItem(
                            selected = page == index,
                            onClick = { onSelect(index) },
                            icon = {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    modifier =
                                        Modifier.onGloballyPositioned { item ->
                                            bar?.takeIf { it.isAttached }?.let {
                                                centers[index] = it.localBoundingBoxOf(item, clipBounds = false).center
                                            }
                                        },
                                )
                            },
                            label = { Text(label) },
                            colors = colors.copy(selectedIndicatorColor = Color.Transparent),
                        )
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawIndicator(
    centers: Map<Int, Offset>,
    position: Float,
    color: Color,
) {
    val from = centers[position.toInt()] ?: return
    val to = centers[position.toInt() + 1] ?: from
    val fraction = position - position.toInt()
    val size = Size(indicatorSize.first.toPx(), indicatorSize.second.toPx())
    val center = Offset(lerp(from.x, to.x, fraction), lerp(from.y, to.y, fraction))
    drawRoundRect(
        color = color,
        topLeft = center - Offset(size.width / 2, size.height / 2),
        size = size,
        cornerRadius = CornerRadius(size.height / 2),
    )
}

/** O conteúdo da aba nova aparece por esmaecimento, já aceitando toque. A primeira tela não anima. */
@Composable
internal fun Modifier.tabFade(page: Int): Modifier {
    val motionOff = isMotionOff()
    val shown = remember { ShownPage(page) }
    val alpha = remember(page) { Animatable(if (page == shown.page || motionOff) 1f else 0f) }
    LaunchedEffect(page) {
        shown.page = page
        alpha.animateTo(1f, AppMotion.content())
    }
    return graphicsLayer { this.alpha = if (motionOff) 1f else alpha.value }
}

private class ShownPage(
    var page: Int,
)
