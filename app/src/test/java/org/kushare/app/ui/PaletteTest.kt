package org.kushare.app.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertTrue
import org.junit.Test

/** Todo se lee bien (WCAG) en cada estilo, apariencia y acento; igual que el test del escritorio. */
class PaletteTest {
    private val samples =
        listOf(0xFF3584E4, 0xFF2190A4, 0xFF3A944A, 0xFFC88800, 0xFFED5B00, 0xFFE62D42, 0xFFD56199, 0xFF9141AC, 0xFF6F8396)
            .map { Color(it) }

    @Test
    fun everyStyleIsReadable() {
        val accents = listOf<Color?>(null, Palette.KUSHARE) + samples
        for (design in Design.entries.filter { it != Design.EXPRESSIVE }) {
            for (appearance in Appearance.entries) {
                for (accent in accents) {
                    val c = Palette.scheme(design, appearance, accent)
                    val what = "$design $appearance $accent"
                    for (bg in listOf(c.surface, c.surfaceContainerLow, c.surfaceContainer, c.surfaceContainerHigh)) {
                        assertTrue("texto: $what", Palette.contrast(c.onSurface, bg) >= 4.5f)
                        assertTrue("texto tenue: $what", Palette.contrast(c.onSurfaceVariant, bg) >= 3f)
                        assertTrue("acento como texto: $what", Palette.contrast(c.primary, bg) >= 4.5f)
                    }
                    assertTrue("segmento: $what", Palette.contrast(c.onSurface, c.surfaceContainerHighest) >= 4.5f)
                    assertTrue("botón: $what", Palette.contrast(c.onPrimary, c.primary) >= 4.5f)
                    assertTrue("contenedor: $what", Palette.contrast(c.onPrimaryContainer, c.primaryContainer) >= 4.5f)
                    assertTrue("aviso: $what", Palette.contrast(c.onTertiaryContainer, c.tertiaryContainer) >= 4.5f)
                }
            }
        }
    }

    @Test
    fun oklchRoundTrip() {
        for (c in samples + Palette.KUSHARE) {
            val (l, ch, h) = Palette.toOklch(c)
            val back = Palette.fromOklch(l, ch, h)
            assertTrue(kotlin.math.abs(back.red - c.red) < 0.01f)
            assertTrue(kotlin.math.abs(back.green - c.green) < 0.01f)
            assertTrue(kotlin.math.abs(back.blue - c.blue) < 0.01f)
        }
    }
}
