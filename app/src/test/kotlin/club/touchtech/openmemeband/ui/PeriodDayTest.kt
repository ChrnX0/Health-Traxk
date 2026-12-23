package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.protocol.activity.RealtimeStats
import club.touchtech.openmemeband.protocol.activity.StandingDay
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.AHEAD
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STANDING
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour.STILL
import club.touchtech.openmemeband.ui.today.PeriodDay
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** Today in a week or a month, with what the band counted since the last sync. */
class PeriodDayTest {
    private val hours = StandingDay(listOf(STANDING, STILL, STANDING, STILL) + List(20) { AHEAD })
    private val day = PeriodDay(
        LocalDate.of(2026, 12, 23), future = false, steps = 900, activeKcal = null, distanceM = null, restingHr = null, avgHr = null, minHr = null, maxHr = null,
        avgStress = null, avgSpo2 = null, minSpo2 = null, maxEnergy = null, minEnergy = null, standingHours = 2, standing = hours,
    )

    private fun live(standing: Int?) = day.withLive(RealtimeStats(steps = 1_200, calories = null, heartRate = null, standingHours = standing), null)

    @Test
    fun `newer hours on their feet leave the ones after the last mark open`() {
        assertEquals(1_200, live(4).steps)
        assertEquals(4, live(4).standingHours)
        assertEquals(listOf(STANDING, STILL, STANDING, AHEAD), live(4).standing?.hours?.take(4))
    }

    @Test
    fun `the count of the last sync stands when the band has nothing newer`() {
        listOf(2, 1, null).forEach {
            assertEquals(2, live(it).standingHours)
            assertEquals(hours, live(it).standing)
        }
    }
}
