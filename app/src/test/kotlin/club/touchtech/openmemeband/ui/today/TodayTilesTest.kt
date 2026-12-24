package club.touchtech.openmemeband.ui.today

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which tiles of a day share a row, in the order that the person chose and without the ones put away. */
class TodayTilesTest {
    private fun rows(order: List<String> = emptyList(), hidden: Set<String> = emptySet(), energy: Boolean = true) =
        tileRows(order, hidden, energy).joinToString(" / ") { it.joinToString("+") }

    @Test
    fun `oxygen and stress share a row`() {
        assertEquals("sleep / energy / heart / oxygen+stress / activity / active", rows())
    }

    @Test
    fun `they share it in the order chosen`() {
        assertEquals("stress+oxygen / sleep / energy / heart / activity / active", rows(listOf("stress", "oxygen", "sleep", "energy", "heart", "activity", "active")))
    }

    @Test
    fun `apart, each has its own`() {
        assertEquals("oxygen / heart / stress / sleep / energy / activity / active", rows(listOf("oxygen", "heart", "stress", "sleep", "energy", "activity", "active")))
    }

    @Test
    fun `alone, one takes the whole row`() {
        assertEquals("sleep / energy / heart / stress / activity / active", rows(hidden = setOf("oxygen")))
        assertEquals("sleep / energy / heart / oxygen / activity / active", rows(hidden = setOf("stress")))
    }

    @Test
    fun `they come together when what was between them is put away`() {
        val order = listOf("oxygen", "energy", "stress", "sleep", "heart", "activity", "active")
        assertEquals("oxygen / energy / stress / sleep / heart / activity / active", rows(order))
        assertEquals("oxygen+stress / sleep / heart / activity / active", rows(order, setOf("energy")))
        assertEquals("oxygen+stress / sleep / heart / activity / active", rows(order, energy = false))
    }

    @Test
    fun `a day without energy has no place for it`() {
        assertEquals("sleep / heart / oxygen+stress / activity / active", rows(energy = false))
    }

    @Test
    fun `with everything put away there is no row`() {
        assertEquals("", rows(hidden = setOf("sleep", "energy", "heart", "oxygen", "stress", "activity", "active")))
    }
}
