package com.portalmuse.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test fun coloursAreValidAndUnknownChoicesFallBack() {
        for (theme in Theme.entries) {
            for (color in listOf(theme.surface, theme.accent, theme.clock, theme.muted)) {
                assertTrue(color, Regex("#[0-9a-f]{6}").matches(color))
            }
        }
        assertEquals(Theme.WARM, Theme.byId("warm"))
        assertEquals(Theme.BLACK, Theme.byId("?"))
        assertEquals(TextSize.NORMAL, TextSize.byId(null))
        assertEquals(TextSize.LARGER, TextSize.byId("larger"))
    }
}
