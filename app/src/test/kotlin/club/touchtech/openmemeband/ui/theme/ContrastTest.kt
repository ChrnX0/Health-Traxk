package club.touchtech.openmemeband.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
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
