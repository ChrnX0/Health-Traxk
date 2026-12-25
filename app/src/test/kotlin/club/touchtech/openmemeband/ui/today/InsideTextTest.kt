package club.touchtech.openmemeband.ui.today

import org.junit.Assert.assertEquals
import org.junit.Test

/** A name that has a capital where it begins a text, as it stands after other words. */
class InsideTextTest {
    @Test
    fun `a name loses the capital it began a text with`() {
        assertEquals("cafeína tarde", "Cafeína tarde".insideText())
        assertEquals("álcool", "Álcool".insideText())
        assertEquals("a night away", "A night away".insideText())
    }

    @Test
    fun `a name written with capitals keeps them`() {
        assertEquals("VFC", "VFC".insideText())
        assertEquals("SpO₂", "SpO₂".insideText())
        assertEquals("HRV of the night", "HRV of the night".insideText())
    }
}
