package club.touchtech.openmemeband.ui.band

import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.HolidayYear
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NextRingTest {
    private fun at(text: String): LocalDateTime = LocalDateTime.parse(text)

    private fun alarm(repeat: AlarmRepeat, days: Int = 0, on: Boolean = true) = BandAlarm(1, 6, 30, repeat, days, enabled = on, smart = false)

    /** Christmas 2026 is a Friday. */
    private val christmas = HolidayYear(2026, listOf(LocalDate.of(2026, 12, 25)), emptyList())
    private val eve = at("2026-12-24T07:00")

    @Test
    fun `an alarm for working days skips the holidays the band holds, and only those`() {
        assertEquals(at("2026-12-28T06:30"), alarm(AlarmRepeat.WORKDAYS).nextRing(listOf(christmas), eve))
        assertEquals(at("2026-12-25T06:30"), alarm(AlarmRepeat.WORKDAYS).nextRing(emptyList(), eve), "a band that was never told rings on Christmas")
    }

    @Test
    fun `an alarm for days off rings on a holiday the band holds`() {
        assertEquals(at("2026-12-25T06:30"), alarm(AlarmRepeat.DAYS_OFF).nextRing(listOf(christmas), eve))
        assertEquals(at("2026-12-26T06:30"), alarm(AlarmRepeat.DAYS_OFF).nextRing(emptyList(), eve))
    }

    @Test
    fun `after a vacation of more than a week the alarm is still found`() {
        val vacation = HolidayYear(2027, (4L..31L).map { LocalDate.of(2027, 1, 1).plusDays(it - 1) }, emptyList())
        assertEquals(at("2027-02-01T06:30"), alarm(AlarmRepeat.WORKDAYS).nextRing(listOf(vacation), at("2027-01-01T07:00")))
    }

    @Test
    fun `the other repeats don't look at the holidays`() {
        assertEquals(at("2026-12-25T06:30"), alarm(AlarmRepeat.DAILY).nextRing(listOf(christmas), eve))
        assertEquals(at("2026-12-25T06:30"), alarm(AlarmRepeat.MON_TO_FRI).nextRing(listOf(christmas), eve))
        assertEquals(at("2026-12-28T06:30"), alarm(AlarmRepeat.CUSTOM, days = 1).nextRing(listOf(christmas), eve))
        assertEquals(at("2026-12-25T06:30"), alarm(AlarmRepeat.ONCE).nextRing(listOf(christmas), eve))
        assertNull(alarm(AlarmRepeat.DAILY, on = false).nextRing(listOf(christmas), eve))
    }
}
