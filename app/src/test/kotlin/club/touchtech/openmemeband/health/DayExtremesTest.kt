package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.Extreme
import org.junit.Assert.assertEquals
import org.junit.Test

class DayExtremesTest {
    private val midnight = 1_790_000_000L

    private fun summary(
        maxHr: Int? = null, maxAt: Long? = null, minHr: Int? = null, minAt: Long? = null, minSpo2: Int? = null, spo2At: Long? = null,
        maxStress: Int? = null, minStress: Int? = null,
    ) = HealthStore.Summary(
        time = midnight, tz = -10_800, steps = null, activeKcal = null, totalKcal = null, restingHr = null, maxHr = maxHr, minHr = minHr, avgHr = null,
        avgStress = null, standingHours = null, avgSpo2 = null, vitalityTotal = null, vitalityToday = null, maxHrTime = maxAt, minHrTime = minAt,
        minSpo2 = minSpo2, minSpo2Time = spo2At, maxStress = maxStress, minStress = minStress,
    )

    private fun of(
        summary: HealthStore.Summary?, heart: List<Pair<Int, Int>> = emptyList(), oxygen: List<Pair<Int, Int>> = emptyList(),
        stress: List<Pair<Int, Int>> = emptyList(), daySeconds: Int = 86_400,
    ) = DayExtremes.of(heart, oxygen, stress, summary, midnight, daySeconds)

    @Test
    fun `the band's own day tells of the hours whose minutes never came`() {
        val found = of(
            summary(maxHr = 151, maxAt = midnight + 40_000, minHr = 44, minAt = midnight + 9_000, minSpo2 = 88, spo2At = midnight + 12_345, maxStress = 91, minStress = 7),
            heart = listOf(60 to 70, 120 to 120), oxygen = listOf(60 to 95), stress = listOf(60 to 30, 120 to 50),
        )
        assertEquals(Extreme(151, 40_000), found.highestHr)
        assertEquals(Extreme(44, 9_000), found.lowestHr)
        assertEquals(Extreme(88, 12_345), found.lowestSpo2)
        assertEquals("the band doesn't say when", Extreme(91, null), found.highestStress)
        assertEquals(Extreme(7, null), found.lowestStress)
    }

    @Test
    fun `without the band's day the minutes tell`() {
        val found = of(null, heart = listOf(60 to 70, 120 to 120), oxygen = listOf(60 to 95, 90 to 93), stress = listOf(60 to 30, 120 to 50))
        assertEquals(DayExtremes(Extreme(120, 120), Extreme(70, 60), Extreme(93, 90), Extreme(50, 120), Extreme(30, 60)), found)
        assertEquals(DayExtremes(), of(null))
        assertEquals(DayExtremes(), of(summary()))
    }

    @Test
    fun `a time outside the day is no time`() {
        val before = of(summary(maxHr = 151, maxAt = midnight - 1, minHr = 44, minAt = midnight + 86_400))
        assertEquals(Extreme(151, null), before.highestHr)
        assertEquals(Extreme(44, null), before.lowestHr)
        val edges = of(summary(maxHr = 151, maxAt = midnight, minHr = 44, minAt = midnight + 86_399))
        assertEquals(Extreme(151, 0), edges.highestHr)
        assertEquals(Extreme(44, 86_399), edges.lowestHr)
        assertEquals("a day of 23 hours", Extreme(44, null), of(summary(minHr = 44, minAt = midnight + 82_800), daySeconds = 82_800).lowestHr)
    }
}
