package com.playertwo.controlegithub

import androidx.compose.material3.ColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/** Papel esquecido na mistura ficaria com a cor do tema antigo. */
class ThemeMotionTest {
    private fun ColorScheme.roles(): Map<String, Long> =
        ColorScheme::class.java.declaredFields
            .filter { it.type == Long::class.javaPrimitiveType && !Modifier.isStatic(it.modifiers) }
            .associate { field ->
                field.isAccessible = true
                field.name to field.getLong(this)
            }

    @Test
    fun everyRoleReachesTheNewTheme() {
        assertTrue(LightColors.roles().size >= 36)
        assertEquals(DarkColors.roles(), mixedScheme(1f).roles())
        assertEquals(LightColors.roles(), mixedScheme(0f).roles())
        assertEquals(DarkDiffColors, mixedDiffColors(1f))
        assertEquals(LightDiffColors, mixedDiffColors(0f))
    }

    @Test
    fun endsAreTheThemesThemselves() {
        assertSame(LightColors, schemeAt(0f))
        assertSame(DarkColors, schemeAt(1f))
        assertSame(LightDiffColors, diffColorsAt(0f))
        assertSame(DarkDiffColors, diffColorsAt(1f))
    }
}
