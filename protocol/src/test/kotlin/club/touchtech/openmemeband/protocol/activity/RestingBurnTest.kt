package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.features.UserProfile
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class RestingBurnTest {
    private fun body(sex: Int) = UserProfile(heightCm = 175, weightKg = 70f, birthday = LocalDate.of(1996, 6, 15), sex = sex)

    /** 10 for each kilo, 6.25 for each centimetre, 5 less for each year, and the constant of each sex. */
    @Test
    fun `a day at rest follows the published equation`() {
        assertEquals(700 + 1_093.75 - 150 + 5, RestingBurn.perDay(body(sex = 1), LocalDate.of(2026, 12, 23)))
        assertEquals(700 + 1_093.75 - 150 - 161, RestingBurn.perDay(body(sex = 2), LocalDate.of(2026, 12, 23)))
    }

    @Test
    fun `the age is that of the day, not of today`() =
        assertEquals(1_653.75, RestingBurn.perDay(body(sex = 1), LocalDate.of(2026, 6, 14)))

    @Test
    fun `steps of the whole day beside the distance of some minutes`() {
        val summary = DailyTotals.SummaryCounters(steps = 9_000, activeKcal = 300)
        assertEquals(true, DailyTotals.resolve(4_000, 100, 60, summary).distanceIsPartial)
        assertEquals(false, DailyTotals.resolve(8_900, 280, 200, summary).distanceIsPartial)
        assertEquals(false, DailyTotals.resolve(4_000, 100, 60, null).distanceIsPartial)
    }
}
