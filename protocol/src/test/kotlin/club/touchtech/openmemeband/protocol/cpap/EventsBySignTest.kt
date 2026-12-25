package club.touchtech.openmemeband.protocol.cpap

import club.touchtech.openmemeband.protocol.activity.PauseNight
import club.touchtech.openmemeband.protocol.activity.PauseStretch
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class EventsBySignTest {
    private val evening = LocalDate.of(2026, 11, 20)

    /** So many minutes after falling asleep. */
    private fun at(minutes: Int, seconds: Int = 0): Long = 1_795_212_600L + minutes * 60 + seconds

    /** Clear from falling asleep to the 15th minute and from the 20th to the 30th, with the sign in the first ten and the last five. */
    private val night = PauseNight(
        listOf(0 to true, 5 to true, 10 to false, 20 to false, 25 to true).map { (minute, sign) -> PauseStretch(at(minute), at(minute + 5), sign) }, due = 6,
    )

    /** In bed from five minutes before falling asleep to ten after the last stretch. */
    private val hours = Span(at(-5), at(40))

    private fun event(ended: Long, name: String = "obstructiveApnea", seconds: Int = 20) = BreathingEvent(name, ended - seconds, ended, seconds)

    private fun mask(vararg moments: Pair<String, Long>) = moments.map { (name, time) -> MachineEvent(name, time) }

    @Test
    fun `an event belongs to the stretch in which it ended, as when the sign was tried`() {
        val events = listOf(
            // Before going to bed, in bed but still awake, and as the first stretch begins.
            event(at(-6)), event(at(-5)), event(at(0)),
            // Begun in the second and over in the third.
            event(at(10, 5)),
            event(at(12)), event(at(14, 59)),
            // Where nobody could read the beats.
            event(at(17)),
            event(at(22)), event(at(26)), event(at(29, 59)),
            // Woken up, and out of bed.
            event(at(30)), event(at(39, 59)), event(at(40)), event(at(55)),
        )
        assertEquals(EventsBySign(CountedIn(3, null), CountedIn(4, null), elsewhere = 4), CpapNight(evening, breathing = events).bySign(night, hours))
    }

    @Test
    fun `without its end an event goes by its start, and without either it is in none`() {
        val events = listOf(BreathingEvent("hypopnea", at(9, 59), null, null), BreathingEvent("hypopnea", null, at(21), null), BreathingEvent("hypopnea", null, null, 12))
        assertEquals(EventsBySign(CountedIn(1, null), CountedIn(1, null), elsewhere = 0), CpapNight(evening, breathing = events).bySign(night, hours))
    }

    @Test
    fun `only what the CPAP counts for its number an hour is counted, and nothing twice`() {
        val events = listOf(
            event(at(3), "obstructiveApnea"), event(at(3), "apnea"), event(at(6), "rera"), event(at(7), "flowLimitation"), event(at(12), "rera"), event(at(13), "hypopnea"),
        )
        assertEquals(EventsBySign(CountedIn(1, null), CountedIn(1, null), elsewhere = 0), CpapNight(evening, breathing = events).bySign(night, hours))
    }

    @Test
    fun `the time of each is what the mask was on for in its stretches`() {
        // On before the sleep, off from the 8th to the 22nd minute, and off for good three minutes before the last stretch is over.
        val worn = mask("maskOn" to at(-20), "maskOff" to at(8), "maskOn" to at(22), "maskOff" to at(27))
        assertEquals(EventsBySign(CountedIn(0, 600), CountedIn(0, 180), elsewhere = 0), CpapNight(evening, breathing = emptyList(), machine = worn).bySign(night, hours))
    }

    @Test
    fun `a mask that nobody knows when it came off leaves the times out, and the events in`() {
        val events = listOf(event(at(3)), event(at(12)))
        val forgotten = mask("maskOn" to at(-20), "maskOff" to at(8), "maskOn" to at(22))
        assertEquals(EventsBySign(CountedIn(1, null), CountedIn(1, null), elsewhere = 0), CpapNight(evening, breathing = events, machine = forgotten).bySign(night, hours))
    }

    @Test
    fun `a mask that was off for all of them was on for no time`() {
        val before = mask("maskOn" to at(-50), "maskOff" to at(-20))
        assertEquals(EventsBySign(CountedIn(0, 0), CountedIn(0, 0), elsewhere = 0), CpapNight(evening, breathing = emptyList(), machine = before).bySign(night, hours))
    }
}
