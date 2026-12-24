package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Level.MODERATE
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Level.VIGOROUS
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Reading
import club.touchtech.openmemeband.protocol.data.Span
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ActiveMinutesTest {
    private val date = LocalDate.of(2026, 11, 20)
    private val from = date.atStartOfDay().toEpochSecond(ZoneOffset.UTC)
    private val to = from + 86_400
    private val evening = from + 18 * 3_600L

    private fun hours(vararg of: Int) = of.map { from + it * 3_600L }
    private fun readings(vararg of: Pair<Long, ActivityIntensity.Level>) = of.associate { (at, level) -> at to Reading(level, false) }

    private fun day(
        readings: Map<Long, Reading> = emptyMap(), worn: List<Long> = hours(*(8..20).toList().toIntArray()),
        workouts: List<Span> = emptyList(), now: Long = to, strength: Boolean = false,
    ) = ActiveDay.of(date, from, to, now, readings, workouts, worn, strength)

    /** A week whose days have these minutes, null for one nobody measured. [today] is how many of them have begun. */
    private fun week(vararg minutes: ActiveMinutes?, today: Int = minutes.size, coverage: Int = 100) = ActiveWeek(
        minutes.mapIndexed { i, m -> ActiveDay(date.plusDays(i.toLong()), m, emptyMap(), 0, if (m == null) 0 else coverage, false) },
        date.plusDays(today - 1L),
    )

    @Test
    fun `a vigorous minute is worth two moderate ones`() {
        assertEquals(46, ActiveMinutes(moderate = 20, vigorous = 13).points)
        assertEquals(33, ActiveMinutes(20, 13).total)
        assertEquals(ActiveMinutes(21, 15), ActiveMinutes(20, 13) + ActiveMinutes(1, 2))
    }

    @Test
    fun `a day adds up its minutes and tells the workouts apart`() {
        val workout = Span(evening, evening + 180)
        val day = day(
            readings(from - 60 to VIGOROUS, from to MODERATE, evening - 60 to MODERATE, evening to MODERATE, evening + 60 to VIGOROUS, evening + 180 to VIGOROUS, to to VIGOROUS),
            workouts = listOf(workout),
        )
        assertEquals(ActiveMinutes(3, 2), day.minutes)
        assertEquals(mapOf(evening to ActiveMinutes(1, 1)), day.workouts)
        assertEquals(ActiveMinutes(2, 1), day.elsewhere)
        assertEquals(0, day.estimated)
    }

    @Test
    fun `a workout that begins or ends within a minute has that minute`() {
        val day = day(readings(evening to MODERATE, evening + 120 to VIGOROUS), workouts = listOf(Span(evening + 40, evening + 130)))
        assertEquals(mapOf(evening + 40 to ActiveMinutes(1, 1)), day.workouts)
    }

    @Test
    fun `minutes worked out without the band's measure are counted apart`() {
        val day = day(mapOf(evening to Reading(MODERATE, true), evening + 60 to Reading(VIGOROUS, true), evening + 120 to Reading(MODERATE, false)))
        assertEquals(ActiveMinutes(2, 1), day.minutes)
        assertEquals(2, day.estimated)
    }

    @Test
    fun `a day nobody measured is unknown, and one at rest is zero`() {
        assertNull(day(worn = emptyList()).minutes)
        assertEquals(0, day(worn = emptyList()).coveragePercent)
        assertEquals(ActiveMinutes(0, 0), day(worn = hours(9)).minutes)
    }

    @Test
    fun `ten hours on the wrist are a whole day`() {
        assertEquals(100, day(worn = hours(8, 9, 10, 11, 12, 13, 14, 15, 16, 17)).coveragePercent)
        assertEquals(50, day(worn = hours(8, 9, 10, 11, 12)).coveragePercent)
        assertEquals(50, day(worn = hours(8, 9, 10, 11, 12) + hours(12) + (from - 3_600) + to).coveragePercent)
    }

    @Test
    fun `today is held to the hours it has had`() {
        // Half past six: seven hours have begun.
        val now = from + 6 * 3_600 + 1_800
        assertEquals(100, day(worn = hours(0, 1, 2, 3, 4, 5, 6), now = now).coveragePercent)
        assertEquals(28, day(worn = hours(5, 6), now = now).coveragePercent)
        assertEquals(60, day(worn = hours(8, 9, 10, 11, 12, 13), now = from + 14 * 3_600L).coveragePercent)
    }

    @Test
    fun `the hour that has just begun is not missing before its first reading`() {
        val now = from + 6 * 3_600 + 300
        assertEquals(100, day(worn = hours(0, 1, 2, 3, 4, 5), now = now).coveragePercent)
        assertEquals(100, day(worn = hours(0, 1, 2, 3, 4, 5, 6), now = now).coveragePercent)
        assertEquals(83, day(worn = hours(0, 1, 2, 3, 4), now = now).coveragePercent)
    }

    @Test
    fun `a day that has just begun takes nothing from the week`() {
        val midnight = day(worn = emptyList(), now = from + 300)
        assertNull(midnight.coveragePercent, "no hour of it is over")
        val before = List(2) { i -> ActiveDay(date.minusDays(2L - i), ActiveMinutes(10, 0), emptyMap(), 0, 100, false) }
        assertEquals(100, ActiveWeek(before + midnight, date).quality.coveragePercent)
        assertEquals(0, ActiveWeek(before + midnight, date).unread, "today may still be read")
        assertEquals(1, ActiveWeek(before + midnight, date.plusDays(1)).unread)
        assertFalse(ActiveWeek(listOf(midnight), date).quality.usable)
    }

    @Test
    fun `the week says what is left of the minimum and where it stands`() {
        val short = week(ActiveMinutes(40, 10), ActiveMinutes(0, 0), ActiveMinutes(20, 8))
        assertEquals(ActiveMinutes(60, 18), short.minutes)
        assertEquals(96, short.points)
        assertEquals(54, short.left)
        assertEquals(ActiveWeek.Standing.BELOW, short.standing)
        assertEquals(ActiveWeek.Standing.WITHIN, week(ActiveMinutes(150, 0)).standing)
        assertEquals(0, week(ActiveMinutes(150, 0)).left)
        assertEquals(ActiveWeek.Standing.WITHIN, week(ActiveMinutes(100, 100)).standing)
        assertEquals(ActiveWeek.Standing.ABOVE, week(ActiveMinutes(101, 100)).standing)
    }

    @Test
    fun `what is left is shared among the days that remain, today included`() {
        fun begun(points: Int, today: Int) = week(*Array(7) { if (it == 0) ActiveMinutes(points, 0) else null }, today = today)
        assertEquals(27, begun(43, today = 4).perDay)
        assertEquals(14, begun(110, today = 5).perDay, "rounded up, or the last day would fall short")
        assertEquals(100, begun(50, today = 7).perDay)
        assertNull(begun(150, today = 4).perDay)
        assertNull(begun(50, today = 8).perDay, "a week that is over has no days left")
    }

    @Test
    fun `days still to come are not days without a reading`() {
        val begun = week(ActiveMinutes(10, 0), null, ActiveMinutes(5, 0), null, null, null, null, today = 3)
        assertEquals(3, begun.past.size)
        assertEquals(1, begun.unread)
        assertEquals(66, begun.quality.coveragePercent)
        assertEquals(2, begun.quality.used)
        assertEquals(MetricQuality.Grade.FAIR, begun.quality.grade)
        assertFalse(week(null, null, today = 2).quality.usable)
        assertEquals(MetricQuality.Grade.WEAK, week(ActiveMinutes(1, 0), coverage = 40).quality.grade)
    }

    @Test
    fun `the week adds up each workout, also one across midnight, and what was outside them`() {
        val days = listOf(
            ActiveDay(date, ActiveMinutes(30, 10), mapOf(1L to ActiveMinutes(10, 5), 2L to ActiveMinutes(5, 5)), 0, 100, false),
            ActiveDay(date.plusDays(1), ActiveMinutes(9, 2), mapOf(2L to ActiveMinutes(4, 1)), 0, 100, false),
            ActiveDay(date.plusDays(2), null, emptyMap(), 0, 0, false),
        )
        val week = ActiveWeek(days, date.plusDays(2))
        assertEquals(mapOf(1L to ActiveMinutes(10, 5), 2L to ActiveMinutes(9, 6)), week.workouts)
        assertEquals(ActiveMinutes(20, 1), week.elsewhere)
        assertEquals(week.minutes, week.workouts.values.fold(week.elsewhere, ActiveMinutes::plus))
    }

    @Test
    fun `the week tells how many of its minutes were worked out`() {
        val days = List(3) { i -> ActiveDay(date.plusDays(i.toLong()), ActiveMinutes(10, 0), emptyMap(), estimated = i * 4, 100, false) }
        assertEquals(12, ActiveWeek(days, date.plusDays(2)).estimated)
    }

    @Test
    fun `strength is counted in days`() {
        val days = List(4) { i -> ActiveDay(date.plusDays(i.toLong()), ActiveMinutes(0, 0), emptyMap(), 0, 100, strength = i != 1) }
        assertEquals(3, ActiveWeek(days, date.plusDays(3)).strengthDays)
    }

    @Test
    fun `the usual week comes from the last four that were measured well`() {
        fun of(points: Int, coverage: Int = 100) = week(ActiveMinutes(points, 0), coverage = coverage)
        assertNull(ActiveWeek.usual(emptyList()))
        assertNull(ActiveWeek.usual(listOf(of(100))))
        assertNull(ActiveWeek.usual(listOf(of(100), of(50, coverage = 49))))
        assertEquals(ActiveWeek.Usual(76, weeks = 2), ActiveWeek.usual(listOf(of(100), of(51))))
        assertEquals(ActiveWeek.Usual(25, weeks = 4), ActiveWeek.usual(listOf(of(900), of(10), of(20), of(30), of(40))))
        assertEquals(ActiveWeek.Usual(25, weeks = 4), ActiveWeek.usual(listOf(of(900), of(10), of(20), of(700, coverage = 20), of(30), of(40))))
        assertTrue(ActiveWeek.MINIMUM < ActiveWeek.RANGE_END)
    }

    @Test
    fun `an average of weeks leaves out the one under way and those measured badly`() {
        fun of(points: Int, today: Int = 8, coverage: Int = 100) = week(*Array(7) { if (it == 0) ActiveMinutes(points, 0) else ActiveMinutes.NONE }, today = today, coverage = coverage)
        assertEquals(76, ActiveWeek.average(listOf(of(100), of(51), of(9, today = 7), of(700, coverage = 49))))
        assertEquals(100, ActiveWeek.average(listOf(of(100))))
        assertNull(ActiveWeek.average(listOf(of(9, today = 7))))
        assertNull(ActiveWeek.average(emptyList()))
    }
}
