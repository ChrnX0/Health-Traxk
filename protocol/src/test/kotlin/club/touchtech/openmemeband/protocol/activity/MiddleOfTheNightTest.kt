package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals

class MiddleOfTheNightTest {
    private fun minute(clock: String) = clock.substringBefore(':').toInt() * 60 + clock.substringAfter(':').toInt()

    /** The hours of a day that are in it, as "from–until" pieces. */
    private fun hours(inIt: (Int) -> Boolean): List<String> {
        val edges = (0 until 1440).filter { inIt(it) != inIt((it + 1439) % 1440) }
        fun clock(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)
        return edges.filter(inIt).map { from -> "${clock(from)}–${clock((1..1440).first { !inIt((from + it) % 1440) }.let { (from + it) % 1440 })}" }
    }

    private fun usual(bedtime: String, wake: String) = hours { MiddleOfTheNight.contains(it, minute(bedtime), minute(wake)) }

    @Test
    fun `it goes from the usual bedtime to an hour before the usual waking up`() {
        assertEquals(listOf("23:00–05:30"), usual("23:00", "06:30"))
        assertEquals(listOf("01:30–08:00"), usual("01:30", "09:00"))
        assertEquals(listOf("22:15–23:45"), usual("22:15", "00:45"))
    }

    @Test
    fun `who works at night has it by day`() {
        assertEquals(listOf("09:00–15:00"), usual("09:00", "16:00"))
    }

    @Test
    fun `an hour in bed has no middle`() {
        assertEquals(emptyList(), usual("06:00", "07:00"))
        assertEquals(emptyList(), usual("06:00", "06:20"))
        assertEquals(emptyList(), usual("06:00", "06:00"))
    }

    @Test
    fun `without known nights it goes from eleven to five`() {
        assertEquals(listOf("23:00–05:00"), hours { MiddleOfTheNight.contains(it) })
    }
}
