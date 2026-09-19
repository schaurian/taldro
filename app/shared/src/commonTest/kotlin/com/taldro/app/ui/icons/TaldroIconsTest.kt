package com.taldro.app.ui.icons

import androidx.compose.ui.graphics.vector.VectorPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The set is seventeen glyphs on one 24 dp viewport, each named and each drawn: a blank icon beside a word is
 * worse than no icon.
 */
class TaldroIconsTest {
    @Test
    fun seventeenUniquelyNamedGlyphs() {
        assertEquals(17, TaldroIcons.all.size)
        assertEquals(
            TaldroIcons.all.size,
            TaldroIcons.all
                .map { it.name }
                .toSet()
                .size,
            "two icons share a name",
        )
        TaldroIcons.all.forEach { icon -> assertTrue(icon.name.startsWith("taldro."), icon.name) }
    }

    @Test
    fun everyGlyphIsOnTheSameViewportAndDrawsSomething() {
        TaldroIcons.all.forEach { icon ->
            assertEquals(24f, icon.viewportWidth, icon.name)
            assertEquals(24f, icon.viewportHeight, icon.name)
            val nodes = icon.root.filterIsInstance<VectorPath>().sumOf { it.pathData.size }
            assertTrue(nodes > 1, "${icon.name} has no path data")
        }
    }
}
