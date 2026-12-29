package club.touchtech.openmemeband.protocol.airsense

import club.touchtech.openmemeband.protocol.cpap.CpapDetail
import club.touchtech.openmemeband.protocol.cpap.Spread
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The days are written here from the numbers of the fields, not by what reads them. */
class AirSenseSummaryTest {
    /** Noon of 1 March 2026 in Brasília. */
    private val noon = 1_772_377_200_000

    @Test
    fun `a day comes back with what the machine added up`() {
        val page = PretendPages.day(noon, listOf(noon + 36_000_000 to 200, noon + 50_000_000 to 212))
        val day = AirSenseSummary.days(page).single()
        assertEquals(LocalDate.of(2026, 3, 1), day.evening)
        assertEquals(412, day.minutes)
        assertEquals(listOf(MaskSession(noon + 36_000_000, 200), MaskSession(noon + 50_000_000, 212)), day.sessions)
        assertEquals(listOf(0.9, 0.7, 0.1), listOf(day.ahi, day.apneas, day.hypopneas))
        assertEquals(
            CpapDetail(
                obstructive = 0.3, central = 0.3, unclassified = 0.0, arousals = 0.2, cheyneStokes = 2.5,
                // The machine counts the leak by the second.
                leak = Spread(12.0, 26.4, 40.8),
                mask = Spread(8.0, 9.12, 10.08), inspiratory = Spread(10.2, 11.4, 12.6), expiratory = Spread(7.2, 8.52, 9.6),
                breaths = Spread(14.4, 19.2, 29.6), volume = Spread(0.48, 0.8, 1.12), ventilation = Spread(7.25, 11.13, 14.5),
            ),
            day.detail,
        )
        assertEquals(noon + 50_000_000, day.updated)
    }

    @Test
    fun `the evening is the day whose noon it began at, where the machine is`() {
        fun evening(noon: Long, offset: Int?) = AirSenseSummary.days(PretendPages.day(noon, listOf(noon to 60), offset = offset)).single().evening
        // Noon in Auckland, thirteen hours ahead, is still the day before in UTC.
        assertEquals(LocalDate.of(2026, 3, 2), evening(1_772_406_000_000, 780))
        assertEquals(LocalDate.of(2026, 3, 1), evening(1_772_377_200_000, -180))
        // A machine that doesn't say how far from UTC it is: noon anywhere from twelve hours behind to twelve ahead is on the same day there.
        assertEquals(LocalDate.of(2026, 3, 1), evening(1_772_377_200_000, null))
    }

    @Test
    fun `a day without the mask has no events, not zero of them`() {
        val page = PretendPages.day(noon, emptyList(), ahi = 0) + PretendPages.day(noon + 86_400_000, listOf(noon + 126_400_000 to 300))
        val (off, on) = AirSenseSummary.days(page)
        assertEquals(0, off.minutes)
        assertEquals(listOf(null, null, null), listOf(off.ahi, off.apneas, off.hypopneas))
        assertNull(off.detail)
        assertEquals(0.9, on.ahi)
    }

    @Test
    fun `what the machine doesn't say is missing, not zero`() {
        val day = AirSenseSummary.days(PretendMessage().message(2, PretendMessage().uint(2, noon).uint(5, 300)).toByteArray()).single()
        assertEquals(300, day.minutes)
        assertEquals(emptyList(), day.sessions)
        assertNull(day.ahi)
        assertEquals(CpapDetail(), day.detail)
        assertNull(day.offset)
        // A set with one of its numbers alone.
        val leak = PretendMessage().message(2, PretendMessage().uint(2, noon).uint(5, 300).message(14, PretendMessage().uint(4, 44))).toByteArray()
        assertEquals(Spread(null, 26.4, null), AirSenseSummary.days(leak).single().detail?.leak)
        // And one with none.
        val none = PretendMessage().message(2, PretendMessage().uint(2, noon).uint(5, 300).message(14, PretendMessage().uint(9, 1))).toByteArray()
        assertEquals(CpapDetail(), AirSenseSummary.days(none).single().detail)
    }

    @Test
    fun `a day without a beginning is no day`() {
        assertEquals(emptyList(), AirSenseSummary.days(PretendMessage().message(2, PretendMessage().uint(5, 300).uint(7, 90)).toByteArray()))
        assertEquals(emptyList(), AirSenseSummary.days(PretendMessage().message(2, PretendMessage().uint(2, 0L).uint(5, 300)).toByteArray()))
    }

    @Test
    fun `a field nobody has seen yet changes nothing, and a page that was cut gives the whole days`() {
        val strange = PretendPages.day(noon, listOf(noon to 100)) { uint(77, 5).bytes(78, byteArrayOf(1, 2, 3)).float(79, 1f).double(80, 1.0) }
        val page = strange + PretendMessage().uint(9, 42).toByteArray() + PretendPages.day(noon + 86_400_000, listOf(noon + 90_000_000 to 200))
        assertEquals(listOf(100, 200), AirSenseSummary.days(page).map { it.minutes })
        assertEquals(listOf(100), AirSenseSummary.days(page.copyOf(page.size - 20)).map { it.minutes })
        for (junk in listOf(ByteArray(0), byteArrayOf(0x12, 0x7F, 0x10, 0x01), byteArrayOf(0x12, 5, 0x10, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1))) {
            assertEquals(emptyList(), AirSenseSummary.days(junk))
        }
    }
}
