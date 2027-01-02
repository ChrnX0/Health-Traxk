package club.touchtech.openmemeband.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.today.StressBand
import club.touchtech.openmemeband.ui.today.color
import club.touchtech.openmemeband.ui.today.pulseRange
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** WCAG contrast of the high-contrast palettes (078): 7:1 for every text on its own background. */
class ContrastTest {
    private fun ratio(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun `text stays at seven to one`() {
        for (c in listOf(LightContrastColors, DarkContrastColors)) {
            val pairs = mapOf(
                "text" to (c.text to c.surface),
                "text on card" to (c.text to c.surfaceContainer),
                "secondary" to (c.textSecondary to c.surface),
                "secondary on card" to (c.textSecondary to c.surfaceContainer),
                "primary" to (c.primary to c.surface),
                "primary on card" to (c.primary to c.surfaceContainer),
                "on primary" to (c.onPrimary to c.primary),
                "primary container" to (c.onPrimaryContainer to c.primaryContainer),
                "sun" to (c.onSunContainer to c.sunContainer),
                "mint" to (c.onMintContainer to c.mintContainer),
                "rose" to (c.onRoseContainer to c.roseContainer),
                "sleep" to (c.onSleepContainer to c.sleepContainer),
                "water" to (c.onWaterContainer to c.waterContainer),
                "error" to (c.error to c.surface),
                "error on card" to (c.error to c.surfaceContainer),
                "inverse" to (c.inverseOnSurface to c.inverseSurface),
                "inverse action" to (c.inversePrimary to c.inverseSurface),
            )
            pairs.forEach { (name, p) -> assertTrue(ratio(p.first, p.second) >= 7f, "$name, dark=${c.isDark}: ${ratio(p.first, p.second)}") }
        }
    }

    /** A subject of the Health tab is a pastel with one full colour: what is read on any part of its ground can be read, and the large number too. */
    @Test
    fun `the colours of each subject can be read`() {
        for (c in listOf(LightOmbColors, DarkOmbColors, LightContrastColors, DarkContrastColors)) for (palette in SubjectPalette.entries) {
            val look = palette.look(c)
            val on = c.on(look)
            for (ground in listOf(look.ground, look.foot, on.surfaceContainer)) {
                val where = "$palette, dark=${c.isDark}"
                for ((name, ink) in mapOf("text" to on.text, "secondary" to on.textSecondary, "primary" to on.primary)) {
                    assertTrue(ratio(ink, ground) >= 4.5f, "$name of $where: ${ratio(ink, ground)}")
                }
                // Large, and the mark of a day.
                assertTrue(ratio(look.strong, ground) >= 3f, "the full colour of $where: ${ratio(look.strong, ground)}")
            }
            assertTrue(ratio(on.onPrimaryContainer, on.primaryContainer) >= 4.5f, "the tab of $palette, dark=${c.isDark}")
        }
    }

    /** It was the colour of the page, and so nothing at the end of a page or on a sheet: "Ver em texto" was just words in bold. */
    @Test
    fun `the ground of a tonal button shows on the page and on a card`() {
        for (c in listOf(LightOmbColors, DarkOmbColors, LightContrastColors, DarkContrastColors)) {
            for ((where, back) in mapOf("the page" to c.surface, "a card" to c.surfaceContainer)) {
                val ground = c.tonal.compositeOver(back)
                assertTrue(ratio(ground, back) >= 1.15f, "on $where, dark=${c.isDark}: ${ratio(ground, back)}")
                assertTrue(ratio(c.text, ground) >= 7f, "its words on $where, dark=${c.isDark}: ${ratio(c.text, ground)}")
            }
        }
    }

    /** How far [one] is from [next], out of 3. */
    private fun apart(one: Color, next: Color) = abs(one.red - next.red) + abs(one.green - next.green) + abs(one.blue - next.blue)

    /** They had colours of their own, which high contrast left as they were. */
    @Test
    fun `the levels of stress show on a card, and each beside the next`() {
        for (c in listOf(LightOmbColors, DarkOmbColors, LightContrastColors, DarkContrastColors)) {
            val levels = StressBand.entries.map { it to it.color(c) }
            levels.forEach { (level, color) -> assertTrue(ratio(color, c.surfaceContainer) >= 3f, "$level, dark=${c.isDark}: ${ratio(color, c.surfaceContainer)}") }
            levels.zipWithNext { (level, one), (next, other) -> assertTrue(apart(one, other) >= 0.4f, "$level beside $next, dark=${c.isDark}: ${apart(one, other)}") }
        }
    }

    /** A bar from the lowest to the highest, with two marks drawn on it. */
    @Test
    fun `a day's pulse shows on a card, and its average and its rest on it`() {
        for (c in listOf(LightOmbColors, DarkOmbColors, LightContrastColors, DarkContrastColors)) {
            val bar = c.pulseRange()
            assertTrue(ratio(bar, c.surfaceContainer) >= 2f, "the bar, dark=${c.isDark}: ${ratio(bar, c.surfaceContainer)}")
            for ((name, mark) in mapOf("the average" to c.onRoseContainer, "the rest" to c.primary)) assertTrue(ratio(mark, bar) >= 3f, "$name, dark=${c.isDark}: ${ratio(mark, bar)}")
        }
    }

    /** The day's ribbon is a drawing, so 3:1, on the card and on the stretch that marks the night. */
    @Test
    fun `the ribbon stands out in light and dark`() {
        for (c in listOf(LightOmbColors, DarkOmbColors, LightContrastColors, DarkContrastColors)) {
            val r = ribbonColors(c)
            for (color in listOf(r.low, r.normal, r.high, r.unknown)) {
                for (back in listOf(c.surfaceContainer, c.sleepContainer)) {
                    assertTrue(ratio(color, back) >= 3f, "$color on $back, dark=${c.isDark}: ${ratio(color, back)}")
                }
            }
        }
    }
}
