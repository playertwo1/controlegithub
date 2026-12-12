package com.playertwo.controlegithub

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class AccessibilityComponentsTest {

    @Test
    fun minTouchTargetSizeIs48Dp() {
        assertEquals(48.dp, MinTouchTargetSize)
    }

    @Test
    fun expandableStateLabelUsesPortugueseConventions() {
        assertEquals("Expandido", expandableStateLabel(expanded = true))
        assertEquals("Recolhido", expandableStateLabel(expanded = false))
    }
}
