package club.touchtech.openmemeband.ui.today

import org.junit.Assert.assertEquals
import org.junit.Test

/** The two ends of a range, as a text joins them: "53 a 61 bpm". */
class RangeTest {
    private fun assertStart(start: String, first: String, last: String) =
        assertEquals("$first to $last", start.replace(' ', '\u00A0'), startOfRange(first.replace(' ', '\u00A0'), last.replace(' ', '\u00A0')))

    @Test
    fun `the unit that both ends have is told by the last`() {
        assertStart("53", "53 bpm", "61 bpm")
        assertStart("15,2", "15,2 por minuto", "17,0 por minuto")
        assertStart("1.204", "1.204 kg", "2.360 kg")
        assertStart("17", "17 min", "37 min")
        assertStart("−4", "−4 bpm", "+1,5 bpm")
        assertStart("+6", "+6 ms", "+18 ms")
    }

    @Test
    fun `an end that would be misread without its unit keeps it`() {
        assertStart("58 min", "58 min", "1h 04m")
        assertStart("1h 26m", "1h 26m", "2h 05m")
        assertStart("1 repetição", "1 repetição", "8 repetições")
    }

    @Test
    fun `a percent and a bare number stay as they are`() {
        assertStart("94%", "94%", "97%")
        assertStart("6.204", "6.204", "8.950")
        assertStart("Baixo", "Baixo", "Alto")
    }
}
