package com.playertwo.controlegithub

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Quanto do tema escuro aparece, de 0 a 1, numa transição só para a tela inteira. Antes de [isKnown], ninguém escolheu
 * nada: o tema salvo entra direto quando a leitura chega, sem o app abrir mudando de cor.
 */
@Composable
internal fun followedDarkness(
    isDark: Boolean,
    isKnown: Boolean,
): Float = key(isKnown) { followed(if (isDark) 1f else 0f, AppMotion.tab()) }

/** Nas pontas devolve o próprio tema, para nenhuma cor ficar no meio do caminho. */
internal fun schemeAt(darkness: Float): ColorScheme =
    when (darkness) {
        0f -> LightColors
        1f -> DarkColors
        else -> mixedScheme(darkness)
    }

internal fun diffColorsAt(darkness: Float): DiffColors =
    when (darkness) {
        0f -> LightDiffColors
        1f -> DarkDiffColors
        else -> mixedDiffColors(darkness)
    }

@Suppress("LongMethod")
internal fun mixedScheme(darkness: Float): ColorScheme {
    fun mix(color: ColorScheme.() -> Color) = lerp(LightColors.color(), DarkColors.color(), darkness)
    return LightColors.copy(
        primary = mix { primary },
        onPrimary = mix { onPrimary },
        primaryContainer = mix { primaryContainer },
        onPrimaryContainer = mix { onPrimaryContainer },
        inversePrimary = mix { inversePrimary },
        secondary = mix { secondary },
        onSecondary = mix { onSecondary },
        secondaryContainer = mix { secondaryContainer },
        onSecondaryContainer = mix { onSecondaryContainer },
        tertiary = mix { tertiary },
        onTertiary = mix { onTertiary },
        tertiaryContainer = mix { tertiaryContainer },
        onTertiaryContainer = mix { onTertiaryContainer },
        background = mix { background },
        onBackground = mix { onBackground },
        surface = mix { surface },
        onSurface = mix { onSurface },
        surfaceVariant = mix { surfaceVariant },
        onSurfaceVariant = mix { onSurfaceVariant },
        surfaceTint = mix { surfaceTint },
        inverseSurface = mix { inverseSurface },
        inverseOnSurface = mix { inverseOnSurface },
        error = mix { error },
        onError = mix { onError },
        errorContainer = mix { errorContainer },
        onErrorContainer = mix { onErrorContainer },
        outline = mix { outline },
        outlineVariant = mix { outlineVariant },
        scrim = mix { scrim },
        surfaceBright = mix { surfaceBright },
        surfaceDim = mix { surfaceDim },
        surfaceContainer = mix { surfaceContainer },
        surfaceContainerHigh = mix { surfaceContainerHigh },
        surfaceContainerHighest = mix { surfaceContainerHighest },
        surfaceContainerLow = mix { surfaceContainerLow },
        surfaceContainerLowest = mix { surfaceContainerLowest },
        primaryFixed = mix { primaryFixed },
        primaryFixedDim = mix { primaryFixedDim },
        onPrimaryFixed = mix { onPrimaryFixed },
        onPrimaryFixedVariant = mix { onPrimaryFixedVariant },
        secondaryFixed = mix { secondaryFixed },
        secondaryFixedDim = mix { secondaryFixedDim },
        onSecondaryFixed = mix { onSecondaryFixed },
        onSecondaryFixedVariant = mix { onSecondaryFixedVariant },
        tertiaryFixed = mix { tertiaryFixed },
        tertiaryFixedDim = mix { tertiaryFixedDim },
        onTertiaryFixed = mix { onTertiaryFixed },
        onTertiaryFixedVariant = mix { onTertiaryFixedVariant },
    )
}

internal fun mixedDiffColors(darkness: Float): DiffColors {
    fun mix(color: DiffColors.() -> Color) = lerp(LightDiffColors.color(), DarkDiffColors.color(), darkness)
    return DiffColors(
        additionBackground = mix { additionBackground },
        additionForeground = mix { additionForeground },
        additionGutterForeground = mix { additionGutterForeground },
        deletionBackground = mix { deletionBackground },
        deletionForeground = mix { deletionForeground },
        deletionGutterForeground = mix { deletionGutterForeground },
        hunkBackground = mix { hunkBackground },
        hunkForeground = mix { hunkForeground },
        contextBackground = mix { contextBackground },
        contextForeground = mix { contextForeground },
        contextGutterForeground = mix { contextGutterForeground },
        divider = mix { divider },
    )
}
