package club.touchtech.openmemeband.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ChartColorsTest {
    /** The bars of a chart of five, the fourth the one to tell from the others, that are drawn in full while [picked] is under a finger. */
    private fun full(picked: Int?) = (0..4).filter { i -> Color.Red.standingOut(i == 3, i == picked, picked != null) == Color.Red }

    @Test
    fun `one bar stands out, and under a finger it is the picked one alone`() {
        assertEquals(listOf(3), full(picked = null))
        assertEquals(listOf(1), full(picked = 1))
        assertEquals(listOf(3), full(picked = 3))
    }
}
