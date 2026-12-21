package club.touchtech.openmemeband.protocol.activity

import java.time.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class GuidanceTest {
    private fun o(kind: MorningSummary.Kind) = MorningSummary.Observation(kind, evidence = "")
    private val usual = listOf(o(MorningSummary.Kind.SLEEP_ON_TARGET), o(MorningSummary.Kind.BEDTIME_CLOSE), o(MorningSummary.Kind.COVERAGE_GOOD))
    private val late = listOf(o(MorningSummary.Kind.SLEEP_ON_TARGET), o(MorningSummary.Kind.BEDTIME_LATE), o(MorningSummary.Kind.COVERAGE_GOOD))

    @Test
    fun defaultsChangeNothing() = assertEquals(late, Guidance.morning(late, Guidance.Morning(), DayOfWeek.SUNDAY))

    @Test
    fun weekdaysSkipTheWeekend() {
        val prefs = Guidance.Morning(frequency = Guidance.Frequency.WEEKDAYS)
        assertNull(Guidance.morning(late, prefs, DayOfWeek.SATURDAY))
        assertEquals(late, Guidance.morning(late, prefs, DayOfWeek.FRIDAY))
    }

    @Test
    fun changesOnlyLooksAtTheChosenTopics() {
        val prefs = Guidance.Morning(frequency = Guidance.Frequency.CHANGES)
        assertNull(Guidance.morning(usual, prefs, DayOfWeek.MONDAY))
        assertEquals(late, Guidance.morning(late, prefs, DayOfWeek.MONDAY))
        assertNull(Guidance.morning(late, prefs.copy(topics = setOf(Guidance.Topic.DURATION)), DayOfWeek.MONDAY))
    }

    @Test
    fun shortKeepsTheLineThatMatters() {
        assertEquals(listOf(late[1]), Guidance.morning(late, Guidance.Morning(short = true), DayOfWeek.MONDAY))
        assertEquals(listOf(usual[0]), Guidance.morning(usual, Guidance.Morning(short = true), DayOfWeek.MONDAY))
    }
}
