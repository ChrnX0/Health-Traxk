package club.touchtech.openmemeband.ui.today

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which tiles of a day share a row, in the order that the person chose and without the ones put away. */
class TodayTilesTest {
    private fun rows(order: List<String> = emptyList(), hidden: Set<String> = emptySet(), energy: Boolean = true, light: Boolean = true) =
        tileRows(order, hidden, energy, light).joinToString(" / ") { it.joinToString("+") }

    @Test
    fun `oxygen and stress share a row`() {
        assertEquals("sleep / energy / heart / oxygen+stress / activity / active / light", rows())
    }

    @Test
    fun `they share it in the order chosen`() {
        assertEquals("stress+oxygen / sleep / energy / heart / activity / active / light", rows(listOf("stress", "oxygen", "sleep", "energy", "heart", "activity", "active", "light")))
    }

    @Test
    fun `apart, each has its own`() {
        assertEquals("oxygen / heart / stress / sleep / energy / activity / active / light", rows(listOf("oxygen", "heart", "stress", "sleep", "energy", "activity", "active", "light")))
    }

    @Test
    fun `alone, one takes the whole row`() {
        assertEquals("sleep / energy / heart / stress / activity / active / light", rows(hidden = setOf("oxygen")))
        assertEquals("sleep / energy / heart / oxygen / activity / active / light", rows(hidden = setOf("stress")))
    }

    @Test
    fun `they come together when what was between them is put away`() {
        val order = listOf("oxygen", "energy", "stress", "sleep", "heart", "activity", "active", "light")
        assertEquals("oxygen / energy / stress / sleep / heart / activity / active / light", rows(order))
        assertEquals("oxygen+stress / sleep / heart / activity / active / light", rows(order, setOf("energy")))
        assertEquals("oxygen+stress / sleep / heart / activity / active / light", rows(order, energy = false))
    }

    @Test
    fun `a day without energy has no place for it`() {
        assertEquals("sleep / heart / oxygen+stress / activity / active / light", rows(energy = false))
    }

    @Test
    fun `nor has one without light`() {
        assertEquals("sleep / energy / heart / oxygen+stress / activity / active", rows(light = false))
        assertEquals("activity / sleep", rows(listOf("light", "activity", "sleep"), setOf("energy", "heart", "oxygen", "stress", "active"), light = false))
    }

    @Test
    fun `with everything put away there is no row`() {
        assertEquals("", rows(hidden = setOf("sleep", "energy", "heart", "oxygen", "stress", "activity", "active", "light")))
    }
}
