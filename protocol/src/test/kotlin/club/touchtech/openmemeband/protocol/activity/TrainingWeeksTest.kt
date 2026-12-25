package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Heart
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Measure
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Position
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Week
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrainingWeeksTest {
    /** A Friday: its week began on Sunday, the 20th. */
    private val today = LocalDate.of(2026, 12, 25)
    private val entries = mutableListOf<WorkoutLog.Entry>()
    private val hearts = mutableMapOf<Long, Heart>()
    private val ratings = mutableMapOf<Long, Int>()

    /**
     * A workout [back] weeks ago. [zones] are its minutes in each zone, zone 1 first, and [unread] those without a heart rate; what is left of it was below
     * zone 1. [rating] is the number that the user gave to it.
     */
    private fun workout(back: Int, minutes: Int, zones: List<Int>? = null, unread: Int = 0, day: Long = 0, rating: Int? = null) {
        val date = today.minusWeeks(back.toLong()).minusDays(day)
        val id = entries.size + 1L
        entries += WorkoutLog.Entry(id, date, minutes * 60, null, null)
        if (zones != null) hearts[id] = Heart(zones.map { it * 60 }, (minutes - unread) * 60)
        if (rating != null) ratings[id] = rating
    }

    private fun weeks(count: Int = 12): List<Week> = TrainingWeeks.of(entries, hearts, today, DayOfWeek.SUNDAY, count, ratings)

    private fun usual(measure: Measure, at: Int = 11, unusual: Set<Long> = emptySet()) = TrainingWeeks.usual(weeks(), at, measure, entries.minOf { it.date }, unusual)

    /** One easy hour a week for the [count] weeks before this one, each a little different. */
    private fun habit(count: Int) = (1..count).forEach { back -> workout(back, 60 + back % 3, listOf(20 + back % 3, 40, 0, 0, 0)) }

    @Test
    fun `a week adds up the points that the page of each workout tells`() {
        // 0.5 + 0.5 are two workouts of one point each, and not one point.
        entries += WorkoutLog.Entry(1, today, 600, null, null)
        entries += WorkoutLog.Entry(2, today, 600, null, null)
        hearts[1] = Heart(listOf(30, 0, 0, 0, 0), 600)
        hearts[2] = Heart(listOf(30, 0, 0, 0, 0), 600)
        val week = weeks().last()
        assertEquals(listOf(1, 1), week.workouts.map { it.effort })
        assertEquals(2, week.effort)
    }

    @Test
    fun `the harder the zone, the more a minute counts`() {
        workout(back = 0, minutes = 60, zones = listOf(10, 20, 15, 10, 5))
        assertEquals(10 + 2 * 20 + 3 * 15 + 4 * 10 + 5 * 5, weeks().last().effort)
        assertEquals(15, Measure.HARD_MINUTES.of(weeks().last()))
        assertEquals(60, Measure.MINUTES.of(weeks().last()))
    }

    @Test
    fun `a workout is looked at by the same measures as its week`() {
        workout(back = 0, minutes = 60, zones = listOf(10, 20, 15, 10, 5))
        workout(back = 0, minutes = 30, day = 1, rating = 7)
        val (read, silent) = weeks().last().workouts
        assertEquals(listOf(160, 60, 15, null), Measure.entries.map { it.of(read) })
        assertEquals(listOf(null, 30, null, 210), Measure.entries.map { it.of(silent) })
    }

    @Test
    fun `a week adds up the numbers that the user gave, each times its minutes`() {
        workout(back = 0, minutes = 60, rating = 4)
        workout(back = 0, minutes = 30, rating = 8, day = 1)
        val week = weeks().last()
        assertEquals(4 * 60 + 8 * 30, Measure.FELT.of(week))
        assertEquals(2, week.rated)
        assertTrue(Measure.FELT.whole(week))
        assertNull(Measure.EFFORT.of(week), "they never stand in for a heart rate that nobody read")
        assertFalse(Measure.EFFORT.whole(week))
    }

    @Test
    fun `a week with a workout that has no number came to more than its points`() {
        workout(back = 0, minutes = 60, rating = 4)
        workout(back = 0, minutes = 60, day = 1)
        workout(back = 1, minutes = 60)
        val weeks = weeks()
        assertEquals(240 to 1, Measure.FELT.of(weeks[11]) to weeks[11].rated)
        assertFalse(Measure.FELT.whole(weeks[11]))
        assertNull(Measure.FELT.of(weeks[10]), "nobody knows what a week without any came to")
        assertEquals(0, Measure.FELT.of(weeks[9]), "a week without workouts came to nothing")
        assertTrue(Measure.FELT.whole(weeks[9]))
        val usual = 100..200
        assertEquals(Position.ABOVE, TrainingWeeks.position(weeks[11], running = false, Measure.FELT, usual))
        assertNull(TrainingWeeks.position(weeks[11], running = false, Measure.FELT, 100..400), "it may have been more")
        assertNull(TrainingWeeks.position(weeks[11], running = false, Measure.FELT, 300..400), "nor is it below for certain")
    }

    @Test
    fun `a rest is a number too, and a short workout without one changes little`() {
        workout(back = 0, minutes = 60, rating = 0)
        assertEquals(0 to true, weeks().last().let { Measure.FELT.of(it) to Measure.FELT.whole(it) })
        workout(back = 0, minutes = 6, day = 1)
        assertTrue(Measure.FELT.whole(weeks().last()), "6 of 66 minutes")
        workout(back = 0, minutes = 6, day = 2)
        assertFalse(Measure.FELT.whole(weeks().last()), "12 of 72")
    }

    @Test
    fun `only weeks with their numbers say what is usual by them`() {
        (1..7).forEach { back -> workout(back, 60 + back % 3, rating = 5) }
        assertEquals(0, usual(Measure.FELT).missing)
        assertTrue(305 in usual(Measure.FELT).range!!)
        assertEquals(7, usual(Measure.EFFORT).missing)
        workout(back = 7, minutes = 60, day = 1)
        assertEquals(1, usual(Measure.FELT).missing)
        assertEquals(0, usual(Measure.MINUTES).missing)
    }

    @Test
    fun `what came before the first number says nothing of what is usual by them`() {
        workout(back = 11, minutes = 60)
        (1..3).forEach { back -> workout(back, 60, rating = 5) }
        assertEquals(4, usual(Measure.FELT).missing, "the weeks without training before it aren't told to come to nothing")
        assertEquals(0, usual(Measure.MINUTES).missing)
        workout(back = 7, minutes = 60, rating = 5)
        assertEquals(0, usual(Measure.FELT).missing, "from then on a week without training came to nothing")
        assertEquals(0, usual(Measure.FELT).range!!.first)
    }

    @Test
    fun `how much of the time has a heart rate is never told as more than it is`() {
        entries += WorkoutLog.Entry(1, today, 10_000, null, null)
        hearts[1] = Heart(listOf(0, 8_999, 0, 0, 0), 8_999)
        val week = weeks().last()
        assertEquals(89 to 89, week.readPercent to week.workouts.single().readPercent)
        assertEquals(false to false, week.whole to week.workouts.single().whole)
        entries += WorkoutLog.Entry(2, today, 10_000, null, null)
        hearts[2] = Heart(listOf(0, 12_000, 0, 0, 0), 12_000)
        assertEquals(94, weeks().last().readPercent, "what the band went on reading in a pause isn't the other one's")
        assertEquals(100, weeks().last().workouts.last().readPercent)
        assertTrue(weeks().last().whole)
        entries += WorkoutLog.Entry(3, today, 1_800, null, null)
        assertEquals(0 to false, weeks().last().workouts.last().let { it.readPercent to it.whole })
    }

    @Test
    fun `all the time of a week has a place, in a zone or out of them`() {
        workout(back = 0, minutes = 60, zones = listOf(10, 20, 15, 0, 0), unread = 5)
        workout(back = 0, minutes = 30, day = 1)
        val week = weeks().last()
        assertEquals(listOf(600, 1200, 900, 0, 0), week.zoneSeconds)
        assertEquals(10 * 60, week.below, "read, and under the first zone")
        assertEquals((5 + 30) * 60, week.unread)
        assertEquals(week.totals.seconds, week.zoneSeconds.sum() + week.below + week.unread)
    }

    @Test
    fun `the band may go on reading while the workout is paused`() {
        entries += WorkoutLog.Entry(1, today, 1800, null, null)
        hearts[1] = Heart(listOf(0, 1500, 600, 0, 0), 2400)
        val week = weeks().last()
        assertEquals(0, week.unread)
        assertEquals(300, week.below)
        assertTrue(week.whole)
    }

    @Test
    fun `a week without workouts had no effort, and one without a heart rate had one that nobody knows`() {
        workout(back = 1, minutes = 40)
        val weeks = weeks()
        assertEquals(0, weeks[11].effort)
        assertTrue(weeks[11].whole)
        assertNull(weeks[10].effort)
        assertNull(Measure.HARD_MINUTES.of(weeks[10]))
        assertEquals(40, Measure.MINUTES.of(weeks[10]))
        assertFalse(weeks[10].whole)
    }

    @Test
    fun `what was read of a week is the least that it came to`() {
        workout(back = 0, minutes = 60, zones = listOf(0, 60, 0, 0, 0))
        workout(back = 0, minutes = 60, day = 1)
        val week = weeks().last()
        assertEquals(120, week.effort)
        assertFalse(week.whole)
    }

    @Test
    fun `a heart rate missing for a moment changes nothing`() {
        workout(back = 0, minutes = 60, zones = listOf(0, 54, 0, 0, 0), unread = 6)
        assertTrue(weeks().last().whole)
        workout(back = 0, minutes = 60, zones = listOf(0, 40, 0, 0, 0), unread = 20)
        assertFalse(weeks().last().whole)
    }

    @Test
    fun `seven finished weeks say what is usual, and until then it says how many are missing`() {
        workout(back = 0, minutes = 300, zones = listOf(0, 0, 300, 0, 0))
        habit(6)
        assertNull(usual(Measure.EFFORT).range)
        assertEquals(1, usual(Measure.EFFORT).missing)
        entries.clear()
        habit(7)
        val usual = usual(Measure.EFFORT)
        assertEquals(0, usual.missing)
        assertTrue(101 in usual.range!!, "${usual.range}")
        assertFalse(140 in usual.range, "${usual.range}")
        assertTrue(61 in usual(Measure.MINUTES).range!!)
    }

    @Test
    fun `weeks before the first workout of all aren't weeks without training`() {
        workout(back = 0, minutes = 60)
        habit(3)
        assertEquals(4, usual(Measure.MINUTES).missing)
        // The person trained, stopped for a while and came back: those empty weeks are theirs.
        workout(back = 9, minutes = 60)
        assertEquals(0, usual(Measure.MINUTES).missing)
        assertTrue(0 in usual(Measure.MINUTES).range!!)
    }

    @Test
    fun `an earlier week is held against the ones before it`() {
        habit(11)
        assertEquals(4, usual(Measure.EFFORT, at = 3).missing)
        assertNull(usual(Measure.EFFORT, at = 3).range)
        assertEquals(0, usual(Measure.EFFORT, at = 8).missing)
    }

    @Test
    fun `a week with half its heart rate counts for the time but not for the effort`() {
        habit(7)
        workout(back = 7, minutes = 60, day = 1)
        assertEquals(1, usual(Measure.EFFORT).missing)
        assertEquals(1, usual(Measure.HARD_MINUTES).missing)
        assertEquals(0, usual(Measure.MINUTES).missing)
    }

    @Test
    fun `a week that was mostly out of the ordinary doesn't say what is usual`() {
        habit(7)
        val sick = weeks()[9].window.days.map { it.toEpochDay() }
        assertEquals(0, usual(Measure.MINUTES, unusual = sick.take(3).toSet()).missing)
        assertEquals(1, usual(Measure.MINUTES, unusual = sick.take(4).toSet()).missing)
    }

    @Test
    fun `somebody whose every day is marked has those days for usual`() {
        habit(11)
        val all = weeks().flatMap { it.window.days }.map { it.toEpochDay() }.toSet()
        assertEquals(0, usual(Measure.MINUTES, unusual = all).missing)
    }

    @Test
    fun `a week that can still grow is only ever told to be above`() {
        val usual = 100..200
        workout(back = 0, minutes = 60, zones = listOf(0, 0, 60, 0, 0))
        val week = weeks().last()
        assertEquals(180, week.effort)
        assertNull(TrainingWeeks.position(week, running = true, Measure.EFFORT, usual), "it isn't over")
        assertEquals(Position.WITHIN, TrainingWeeks.position(week, running = false, Measure.EFFORT, usual))
        assertEquals(Position.ABOVE, TrainingWeeks.position(week, running = true, Measure.EFFORT, 100..179))
        assertEquals(Position.BELOW, TrainingWeeks.position(week, running = false, Measure.EFFORT, 181..300))
        // With a workout that nobody read, it came to more than that.
        workout(back = 0, minutes = 60, day = 1)
        assertNull(TrainingWeeks.position(weeks().last(), running = false, Measure.EFFORT, usual))
        assertEquals(Position.ABOVE, TrainingWeeks.position(weeks().last(), running = false, Measure.EFFORT, 100..179))
        assertEquals(Position.WITHIN, TrainingWeeks.position(weeks().last(), running = false, Measure.MINUTES, usual))
    }

    @Test
    fun `without a heart rate there is nothing to hold against the usual`() {
        workout(back = 1, minutes = 60)
        assertNull(TrainingWeeks.position(weeks()[10], running = false, Measure.EFFORT, 100..200))
    }
}
