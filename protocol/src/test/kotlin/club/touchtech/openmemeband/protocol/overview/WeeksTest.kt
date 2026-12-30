package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.Reading
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeeksTest {
    private val today = 20_000L

    private fun rows(value: (back: Long) -> Double?, kind: NumberKind = HealthNumbers.of(club.touchtech.openmemeband.protocol.discovery.Habits.Measure.RESTING_HR)) =
        Weeks.of(listOf(Known(kind, null, (125L downTo 0).mapNotNull { back -> value(back)?.let { Reading(today - back, it) } }, newest = null)), today)

    @Test
    fun `places each week beside what was usual before it`() {
        val weeks = rows({ back -> (if (back < 7) 66.0 else 56.0) + back % 3 }).single().weeks
        assertEquals(Weeks.COUNT, weeks.size)
        assertEquals(today, weeks.last().last)
        assertEquals(Weeks.Place.ABOVE, weeks.last().place)
        assertTrue(weeks.dropLast(1).all { it.place == Weeks.Place.USUAL })
    }

    @Test
    fun `gives no average for a week with few days and no place without enough before`() {
        val weeks = rows({ back -> 56.0.takeIf { back < 14 && back % 7 < 5 } }).single().weeks
        assertEquals(5, weeks.last().days)
        assertNull(weeks[weeks.size - 2].place)
        assertNull(weeks.first().average)
    }

    @Test
    fun `tells a bedtime that goes round midnight as one`() {
        val bedtime = HealthNumbers.of(club.touchtech.openmemeband.protocol.discovery.Habits.Measure.BEDTIME)
        val weeks = rows({ back -> if (back % 2 == 0L) 1_430.0 else 10.0 }, bedtime).single().weeks
        assertTrue(weeks.all { it.place == null || it.place == Weeks.Place.USUAL }, "${weeks.map { it.average }}")
    }

    /** A tenth of an HRV is a tenth of what it was in the days a week is held against, not of weeks that came later. */
    @Test
    fun `a week is judged by the days before it, whatever came after`() {
        val hrv = HealthNumbers["hrv"]
        val early = rows({ back -> when { back >= 84 -> 20.0; back >= 77 -> 25.0; else -> 100.0 } }, hrv).single().weeks
        // The week of 25 ms, the oldest one shown, after six weeks of 20 ms.
        assertEquals(25.0, early.first().average)
        assertEquals(Weeks.Place.ABOVE, early.first().place)
    }
}
