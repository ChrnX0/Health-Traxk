package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RestingBurnTest {
    @Test
    fun `a whole day's total holds the body at rest`() = assertEquals(1_600, RestingBurn.of(total = 2_050, active = 450, hours = 24))

    @Test
    fun `a total that only counts activity says nothing about rest`() {
        assertNull(RestingBurn.of(total = 450, active = 450, hours = 24))
        assertNull(RestingBurn.of(total = 520, active = 450, hours = 24))
        assertNull(RestingBurn.of(total = 300, active = 450, hours = 24))
    }

    @Test
    fun `early in the day little rest is enough`() {
        assertEquals(400, RestingBurn.of(total = 420, active = 20, hours = 6))
        assertNull(RestingBurn.of(total = 25, active = 20, hours = 6))
    }

    @Test
    fun `steps of the whole day beside the distance of some minutes`() {
        val summary = DailyTotals.SummaryCounters(steps = 9_000, activeKcal = 300)
        assertEquals(true, DailyTotals.resolve(4_000, 100, 60, summary).distanceIsPartial)
        assertEquals(false, DailyTotals.resolve(8_900, 280, 200, summary).distanceIsPartial)
        assertEquals(false, DailyTotals.resolve(4_000, 100, 60, null).distanceIsPartial)
    }
}
