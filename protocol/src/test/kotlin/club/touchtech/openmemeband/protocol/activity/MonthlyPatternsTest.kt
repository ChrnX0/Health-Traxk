package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns.Change
import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns.Day
import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns.Kind
import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns.Sample
import club.touchtech.openmemeband.protocol.discovery.Noise
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MonthlyPatternsTest {
    /** Days in a row, the [first] one so many days after 1970. */
    private fun days(n: Int, first: Int = 0, day: (Int) -> Day) = List(n) { day(first + it) }

    private fun slept(date: Int, minutes: Int?, off: Boolean = false) = Day(date.toLong(), off, sleepMinutes = minutes)

    /** Seven nights that leave the average alone, about 50 minutes to each side of it. */
    private val apart = listOf(-60, 45, -20, 70, 10, -50, 5)

    private fun changes(now: List<Day>, before: List<Day>) = MonthlyPatterns.of(now, before).changes.map { it.delta }

    @Test
    fun `clock times are compared across midnight`() {
        val before = days(30) { Day(it.toLong(), false, bedtime = if (it % 2 == 0) 23 * 60 + 40 else 23 * 60 + 50) }
        val now = days(30, 30) { Day(it.toLong(), false, bedtime = if (it % 2 == 0) 10 else 30) }
        val change = MonthlyPatterns.of(now, before).changes.single()
        assertEquals(listOf(Kind.BEDTIME, 23 * 60 + 45, 20, 35), listOf(change.kind, change.before, change.now, change.delta))
        val around = days(30) { Day(it.toLong(), false, bedtime = if (it % 2 == 0) 23 * 60 + 40 else 20) }
        val later = MonthlyPatterns.of(days(30, 30) { Day(it.toLong(), false, bedtime = if (it % 2 == 0) 20 else 60) }, around).changes.single()
        assertEquals(listOf(0, 40), listOf(later.before, later.delta), "20 minutes to each side of midnight aren't twelve hours, and no clock shows 24:00")
    }

    @Test
    fun `one night begun at noon isn't the one the others are measured from`() {
        val before = days(30) { Day(it.toLong(), false, bedtime = if (it == 0) 11 * 60 + 50 else if (it % 2 == 0) 0 else 23 * 60 + 40) }
        val change = MonthlyPatterns.of(days(30, 30) { Day(it.toLong(), false, bedtime = 3 * 60) }, before).changes.single()
        assertEquals(listOf(23 * 60 + 26, 3 * 60), listOf(change.before, change.now))
    }

    @Test
    fun `small differences and thin periods stay out`() {
        fun told(from: Day, to: Day) = MonthlyPatterns.of(days(30, 30) { to.copy(date = it.toLong()) }, days(30) { from.copy(date = it.toLong()) }).also { assertEquals(1, it.compared.size) }.changes.map { it.delta }
        fun steps(from: Int, to: Int) = told(Day(0, false, steps = from), Day(0, false, steps = to))
        assertEquals(listOf(emptyList(), listOf(500)), listOf(steps(3_000, 3_499), steps(3_000, 3_500)))
        assertEquals(listOf(emptyList(), listOf(-1_200)), listOf(steps(12_000, 10_801), steps(12_000, 10_800)), "a tenth of what this person walks")
        assertEquals(listOf(emptyList(), listOf(15)), listOf(414, 415).map { told(slept(0, 400), slept(0, it)) })
        assertEquals(listOf(emptyList(), listOf(2)), listOf(59, 60).map { told(Day(0, false, restingHr = 58), Day(0, false, restingHr = it)) })

        val thin = MonthlyPatterns.of(days(30, 30) { Day(it.toLong(), false, steps = if (it < 39) 12_000 else null) }, days(30) { Day(it.toLong(), false, steps = 4_000) })
        assertTrue(thin.compared.isEmpty() && thin.changes.isEmpty())
        assertEquals(9, thin.coverage.first { it.kind == Kind.STEPS }.days)
        assertTrue(MonthlyPatterns.of(emptyList(), emptyList()).changes.isEmpty())
        fun began(days: Int) = MonthlyPatterns.of(days(days, 30) { Day(it.toLong(), false, steps = 12_000) }, days(30) { Day(it.toLong(), false, steps = 4_000) }).compared
        assertEquals(listOf(emptySet(), setOf(Kind.STEPS)), listOf(began(6), began(7)), "a month that has just begun waits for a whole week")
        val new = MonthlyPatterns.of(days(30, 30) { Day(it.toLong(), false, steps = 12_000) }, days(30) { Day(it.toLong(), false, steps = if (it >= 24) 4_000 else null) })
        assertEquals(emptySet(), new.compared, "six days before this month say nothing of the one before")
    }

    @Test
    fun `today has a night, but no steps yet`() {
        val before = days(30) { Day(it.toLong(), false, steps = 8_000, sleepMinutes = 400) }
        fun month(night: Int?) = MonthlyPatterns.of(days(9, 30) { Day(it.toLong(), false, open = it == 38, steps = if (it == 38) 90 else 9_000, sleepMinutes = if (it == 38) night else 430) }, before)
        val read = month(night = 520)
        assertEquals(mapOf(Kind.STEPS to 9_000, Kind.SLEEP to 440), read.changes.associate { it.kind to it.now })
        assertEquals(listOf(8 to 8, 9 to 9), listOf(Kind.STEPS, Kind.SLEEP).map { k -> read.coverage.first { it.kind == k }.let { it.days to it.of } })
        val waiting = month(night = null)
        assertEquals(8 to 8, waiting.coverage.first { it.kind == Kind.SLEEP }.let { it.days to it.of }, "a night that hasn't come yet isn't missing")
    }

    @Test
    fun `days marked as out of the ordinary don't tell what the routine was`() {
        val ill = (5L..14L).toSet()
        fun month(first: Int, asleep: Int) = days(30, first) { slept(it, if (it.toLong() in ill || it - 30L in ill) 540 else asleep) }
        assertEquals(listOf(47), MonthlyPatterns.of(month(30, 400), month(0, 400), ill).changes.map { it.delta }, "this month is as it was")
        assertEquals(listOf(47), MonthlyPatterns.of(month(30, 400), month(0, 400), ill + ill.map { it + 30 }).changes.map { it.delta }, "also where its days are marked: its average has them all")
        val change = MonthlyPatterns.of(days(30, 30) { slept(it, 430) }, month(0, 400), ill).changes.single()
        assertEquals(listOf(400, 430, 20), listOf(change.before, change.now, change.beforeDays.size))
        val all = MonthlyPatterns.of(days(30, 30) { slept(it, 500) }, month(0, 400), (0L..29L).toSet()).changes
        assertEquals(listOf(447), all.map { it.before }, "whoever marks every day has no other routine")
        val away = MonthlyPatterns.of(days(30, 30) { slept(it, 500) }, days(30) { slept(it, if (it < 25) 400 else null) }, (0L..19L).toSet())
        assertEquals(emptySet(), away.compared, "five nights at home are too few, however many there are of the trip")
    }

    @Test
    fun `nor how the days off differ from the others`() {
        val trip = (0L..4L).toSet()
        fun off(marked: Set<Long>) = MonthlyPatterns.of(days(28) { slept(it, if (it % 7 >= 5) 480 else if (it < 5) 700 else 400, off = it % 7 >= 5) }, emptyList(), marked).off.map { it.before to it.delta }
        assertEquals(listOf(400 to 80), off(trip))
        assertEquals(emptyList(), off(emptySet()))
    }

    @Test
    fun `what changed the most comes first`() {
        fun both(first: Int, steps: Int, asleep: Int) = days(30, first) { Day(it.toLong(), false, steps = steps, sleepMinutes = asleep) }
        assertEquals(listOf(Kind.SLEEP, Kind.STEPS), MonthlyPatterns.of(both(30, 9_000, 460), both(0, 8_000, 400)).changes.map { it.kind })
        assertEquals(listOf(Kind.STEPS, Kind.SLEEP), MonthlyPatterns.of(both(30, 16_000, 420), both(0, 8_000, 400)).changes.map { it.kind })
    }

    @Test
    fun `a difference that the nights themselves explain is no change`() {
        val before = days(28) { slept(it, 400 + apart[it % 7]) }
        fun now(more: Int, spread: Int = 1) = days(28, 28) { slept(it, 400 + more + apart[it % 7] / spread) }
        assertEquals(emptyList(), changes(now(20), before), "an average of 28 such nights moves this much by itself")
        assertEquals(listOf(45), changes(now(45), before))
        assertEquals(listOf(-45), changes(now(-45), before))
        assertEquals(listOf(20), changes(now(20, spread = 5), days(28) { slept(it, 400 + apart[it % 7] / 5) }), "whoever sleeps the same every night hears of less")
    }

    @Test
    fun `few nights say less than many`() {
        val before = days(28) { slept(it, 400 + apart[it % 7]) }
        assertEquals(emptyList(), changes(days(7, 28) { slept(it, 445 + apart[it % 7]) }, before))
        assertEquals(listOf(90), changes(days(7, 28) { slept(it, 490 + apart[it % 7]) }, before))
        assertEquals(listOf(25), changes(days(91, 91) { slept(it, 425 + apart[it % 7]) }, days(91) { slept(it, 400 + apart[it % 7]) }))
    }

    @Test
    fun `sleeping longer before the days off isn't chance`() {
        fun week(first: Int, more: Int) = days(28, first) { slept(it, more + if (it % 7 >= 5) 540 else 400, off = it % 7 >= 5) }
        assertEquals(listOf(20), changes(week(28, 20), week(0, 0)))
    }

    @Test
    fun `nights in a row go along with each other, those far apart don't`() {
        fun nights(first: Int, more: Int, every: Int) = days(28 * every, first) { slept(it, if (it % every == 0) 400 + more + apart[it / every % 7] else null) }
        assertEquals(listOf(30), changes(nights(84, 30, every = 3), nights(0, 0, every = 3)))
        assertEquals(emptyList(), changes(nights(28, 30, every = 1), nights(0, 0, every = 1)), "as many nights, one right after the other")
    }

    @Test
    fun `more days off than before are no new routine`() {
        fun month(first: Int, off: Int, more: Int = 0) = days(28, first) { slept(it, more + if (it % 28 < off) 500 else 400, off = it % 28 < off) }
        assertEquals(emptyList(), changes(month(28, off = 18), month(0, off = 8)), "the average is 36 minutes longer, but no kind of day is")
        assertEquals(listOf(55), changes(month(28, off = 18, more = 20), month(0, off = 8)))
        assertEquals(listOf(36), changes(month(28, off = 10), month(0, off = 0)), "nobody knows how long this person slept before a day off")
        assertEquals(listOf(36), changes(month(28, off = 12), month(0, off = 2)), "and two such nights are too few to know it")
    }

    @Test
    fun `each kind of day counts as often as there are such days now`() {
        fun month(first: Int, off: Int, free: Int, work: Int) = days(28, first) { slept(it, if (it % 28 < off) free else work, off = it % 28 < off) }
        assertEquals(listOf(54), changes(month(28, off = 18, free = 540, work = 380), month(0, off = 8, free = 500, work = 400)))
    }

    @Test
    fun `two days off that happen to be alike are no surer than others`() {
        val before = days(28) { slept(it, if (it % 7 >= 5) 500 + apart[it % 6] else 400 + apart[it % 5] / 5, off = it % 7 >= 5) }
        fun week(more: Int) = days(7, 28) { slept(it, more + if (it % 7 >= 5) 500 else 400 + apart[it % 5] / 5, off = it % 7 >= 5) }
        assertEquals(listOf(emptyList(), listOf(42)), listOf(changes(week(25), before), changes(week(40), before)))
    }

    @Test
    fun `the days off are set against the others`() {
        val r = MonthlyPatterns.of(days(28) { slept(it, if (it % 7 >= 5) 480 else 400, off = it % 7 >= 5) }, emptyList())
        val change = r.off.single()
        assertEquals(listOf(Kind.SLEEP, 400, 480, 80), listOf(change.kind, change.before, change.now, change.delta))
        assertTrue(r.compared.isEmpty())
        fun first(n: Int) = MonthlyPatterns.of(days(n) { slept(it, if (it >= 5) 480 else 400, off = it >= 5) }, emptyList()).off.map { it.delta }
        assertEquals(listOf(emptyList(), listOf(80)), listOf(first(7), first(8)), "two days off are too few")
    }

    /** Twelve hours of work and thirty-six off: what makes one night long mostly makes the next one long too. */
    @Test
    fun `days off between days at work are held against their neighbours`() {
        val turns = days(28) { slept(it, (if (it % 2 == 1) 435 else 400) + apart[it / 2 % 7], off = it % 2 == 1) }
        assertEquals(listOf(35), MonthlyPatterns.of(turns, emptyList()).off.map { it.delta })
        val halves = days(28) { slept(it, (if (it >= 14) 435 else 400) + apart[it % 7], off = it >= 14) }
        assertEquals(emptyList(), MonthlyPatterns.of(halves, emptyList()).off.map { it.delta })
    }

    @Test
    fun `days off that vary as much as they differ aren't told apart from the others`() {
        fun off(more: Int, spread: Int) = MonthlyPatterns.of(
            days(28) { slept(it, if (it % 7 >= 5) 400 + more + spread * apart[it % 6] / 50 else 400 + apart[it % 5] / 5, off = it % 7 >= 5) }, emptyList(),
        ).off.map { it.now - it.before >= more - 15 }
        assertEquals(emptyList(), off(40, spread = 90))
        assertEquals(emptyList(), off(30, spread = 30), "the others are alike, but the days off aren't")
        assertEquals(listOf(true), off(40, spread = 15))
    }

    @Test
    fun `a routine that goes on is seldom told as changed, and a real change mostly is`() {
        fun told(runs: Int, now: Int, more: Double) = (0 until runs).count { seed ->
            val random = Random(500 + seed)
            val steps = Noise.series(random, 30 + now, 0.3)
            val sleep = Noise.series(random, 30 + now, 0.3)
            val resting = Noise.series(random, 30 + now, 0.3)
            val all = days(30 + now) {
                val off = it % 7 >= 5
                val changed = if (it >= 30) more else 0.0
                Day(
                    it.toLong(), off, steps = (8_000 + 2_800 * steps[it]).roundToInt(), sleepMinutes = (400 + (if (off) 50 else 0) + 45 * (sleep[it] + changed)).roundToInt(),
                    bedtime = Math.floorMod((40 * sleep[it] + if (off) 45 else 0).roundToInt(), 1_440), restingHr = (58 + 2.5 * resting[it]).roundToInt(),
                )
            }
            MonthlyPatterns.of(all.drop(30), all.take(30)).changes.any { more == 0.0 || it.kind == Kind.SLEEP && it.delta > 0 }
        } * 100 / runs
        val nothing = listOf(30, 15, 7).map { told(400, it, 0.0) }
        assertTrue(nothing.all { it <= 12 }, "told in $nothing% of the months in which nothing changed")
        val hour = told(400, 30, 60 / 45.0)
        assertTrue(hour >= 80, "one hour more every night was told only $hour% of the time")
    }

    @Test
    fun `weeks average only the days they have`() {
        assertEquals(listOf(10, null, 4), MonthlyPatterns.weekly(listOf(null, 8, 12, null, null, null, null) + List(7) { null } + listOf(4)))
    }

    @Test
    fun `a week's average waits for today to end, unless today is all there is`() {
        val week = listOf(8_000, 15_000, 8_000, 8_000, 8_000, 8_000, 8_000)
        val steps = week + 8_000 + 1_000
        assertEquals(listOf(9_000, 4_500), MonthlyPatterns.weekly(steps))
        assertEquals(listOf(9_000, 8_000), MonthlyPatterns.weekly(steps, open = 8))
        assertEquals(listOf(9_000, 4_500), MonthlyPatterns.weekly(steps, open = -1), "today isn't one of these days")
        assertEquals(listOf(9_000, 1_000), MonthlyPatterns.weekly(week + 1_000, open = 7))
    }

    @Test
    fun `a change names the days behind it`() {
        val before = days(7) { Day(it.toLong(), false, steps = 5_000) }
        val now = days(8, 7) { Day(it.toLong(), false, steps = if (it == 8) null else 9_000) }
        assertEquals(
            Change(Kind.STEPS, 5_000, 9_000, 4_000, (0L..6L).map { Sample(it, 5_000) }, listOf(7L, 9L, 10L, 11L, 12L, 13L, 14L).map { Sample(it, 9_000) }),
            MonthlyPatterns.of(now, before.reversed()).changes.single().let { it.copy(beforeDays = it.beforeDays.sortedBy(Sample::date)) },
        )
    }
}
