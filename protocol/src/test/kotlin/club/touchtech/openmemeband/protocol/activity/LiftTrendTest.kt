package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.LiftTrend.Change
import club.touchtech.openmemeband.protocol.activity.MadeLifter.Plan
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Day
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.random.Random
import kotlin.random.asJavaRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiftTrendTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val today = LocalDate.of(2026, 12, 20)

    /** A session at six in the evening, [ago] days before today: "60x10 57.5x8" with a load, "x12" without. */
    private fun day(ago: Int, sets: String): Day {
        val start = today.minusDays(ago.toLong()).atTime(18, 0).atZone(zone).toEpochSecond()
        return Day(start, sets.split(" ").mapIndexed { i, set -> set.split("x").let { (kg, reps) -> Entry(reps.toInt(), kg.toDoubleOrNull(), start + 60 * i) } })
    }

    /** One session a week, the last of them [last] days ago. */
    private fun weekly(vararg sets: String, last: Int = 0) = sets.mapIndexed { i, it -> day(last + 7 * (sets.size - 1 - i), it) }

    private fun of(days: List<Day>, on: LocalDate = today) = LiftTrend.of(days.sortedBy { it.session }, on, zone)

    private fun weeks(days: List<Day>) = assertNotNull(of(days)).weeks

    /** Sets that get better, by fits and starts. */
    private val better = arrayOf("60x10", "60x9", "60x10", "62.5x8", "62.5x9", "62.5x10", "65x8", "65x9", "65x8", "65x10", "67.5x8", "67.5x9")

    // The ranges below were worked out apart, with matrices and the quantiles of a library.

    @Test
    fun `it tells how much more is lifted than at the first session, as a range`() {
        assertEquals(Change(43, 49), weeks(weekly(*Array(12) { "${60 + 2.5 * it}x8" })).change, "42.7 to 48.6")
        assertEquals(Change(3, 18), weeks(weekly(*better)).change, "2.5 to 18.1")
        assertEquals(Change(-15, -2), weeks(weekly(*better.reversedArray())).change, "-15.3 to -2.5")
        assertTrue(Change(3, 18).run { more && !less } && Change(-15, -2).run { less && !more })
    }

    @Test
    fun `it says from which session to which, and how many there are`() {
        val days = weekly(*better, last = 2)
        assertEquals(listOf(days.first().session, days.last().session, 12L, 0L), weeks(days).run { listOf(from, to, sessions.toLong(), light.toLong()) })
    }

    @Test
    fun `what stays within the range of one day and another is no clear change`() {
        val steady = weeks(weekly("60x10", "60x9", "60x11", "60x10", "60x8", "60x10", "60x9", "60x10"))
        assertEquals(Change(-12, 11), steady.change)
        assertTrue(steady.change!!.run { !more && !less })
        assertEquals(Change(0, 0), weeks(weekly(*Array(12) { "60x10" })).change)
        assertEquals(false, weeks(weekly("40x12", "40x12", "40x13", "40x12", "40x13", "40x13", "40x14", "40x14", "40x13", "40x14", "40x15", "40x15")).change?.more, "0.04 to 14.4")
    }

    @Test
    fun `fewer repetitions with more load are the same, and leave more doubt than the same repetitions`() {
        val load = 80 / 1.2
        assertEquals(Change(-8, 8), weeks(weekly(*Array(12) { if (it < 6) "60x10" else "${load}x7" })).change, "both come to 80 kg once")
    }

    @Test
    fun `the best set of a session counts, whichever it is, and one of more than thirty repetitions has no say`() {
        val best = weekly(*better)
        val among = weekly(*better.mapIndexed { i, it -> if (i % 2 == 0) "40x10 $it 50x9" else "$it 60x31" }.toTypedArray())
        assertEquals(weeks(best).change, weeks(among).change)
        assertNull(of(weekly(*Array(8) { "60x31" })), "there's nothing to go by")
    }

    @Test
    fun `sessions far lighter than those near them stay out, and are counted`() {
        val sets = better.mapIndexed { i, it -> if (i == 3 || i == 7) it.split("x").let { (kg, reps) -> "${kg.toDouble() * 0.7}x$reps" } else it }
        val found = weeks(weekly(*sets.toTypedArray()))
        assertEquals(listOf(10, 2), listOf(found.sessions, found.light))
        assertEquals(Change(1, 18), found.change, "1.4 to 17.6")
    }

    @Test
    fun `a load that was typed too high doesn't make the others light ones`() {
        val typed = weekly(*better.copyOf().also { it[9] = "95x10" })
        assertEquals(listOf(12, 0), weeks(typed).run { listOf(sessions, light) })
        assertEquals(listOf(1, 1), weeks(listOf(day(10, "95x10"), day(3, "65x10"))).run { listOf(sessions, light) }, "of two, nothing tells which is wrong")
    }

    @Test
    fun `it takes six sessions over four weeks`() {
        val six = listOf(28 to "60x8", 21 to "60x8", 17 to "62.5x8", 10 to "62.5x8", 5 to "65x8", 0 to "65x8").map { (ago, sets) -> day(ago, sets) }
        assertEquals(Change(3, 16), weeks(six).change)
        assertEquals(listOf(5, null), weeks(six.drop(1)).run { listOf(sessions, change) })
        assertEquals(listOf(6, null), weeks(six.drop(1) + day(27, "60x8")).run { listOf(sessions, change) }, "27 days")
    }

    @Test
    fun `only the last twelve weeks count`() {
        val old = listOf(day(84, "65x10"), day(91, "65x10"))
        assertEquals(weeks(weekly(*better)).run { listOf(from, sessions, change) }, weeks(old + weekly(*better)).run { listOf(from, sessions, change) })
        assertEquals(13, weeks(weekly(*better) + day(83, "60x10")).sessions)
        assertNull(of(weekly(*better, last = 84)), "it wasn't done in them")
        assertEquals(1, weeks(weekly(*better, last = 83)).sessions)
        assertEquals(listOf(11, 1), weeks(listOf(day(84, "100x8"), day(91, "100x8")) + weekly(*better)).run { listOf(sessions, light) }, "both are near the first of them, and only one the second")
    }

    @Test
    fun `a session after today is none`() {
        assertEquals(weeks(weekly(*better)), weeks(weekly(*better) + day(-1, "100x8")))
        assertNull(of(listOf(day(-1, "100x8"))))
        assertNull(of(emptyList()))
    }

    @Test
    fun `sets with no load are told in repetitions`() {
        val reps = arrayOf("x10", "x10", "x11", "x12", "x11", "x12", "x13", "x13", "x14", "x13", "x14", "x15")
        val found = assertNotNull(of(weekly(*reps)))
        assertEquals(false to Change(3, 6), found.loaded to found.weeks.change, "3.2 to 6.2")
        assertEquals(Change(-6, -3), weeks(weekly(*reps.reversedArray())).change)
        assertEquals(Change(-2, 3), weeks(weekly("x12", "x11", "x12", "x13", "x12", "x11", "x13", "x12", "x12", "x11", "x12", "x13")).change, "-1.9 to 2.6")
        assertEquals(listOf(9, 1), weeks(weekly(*Array(10) { if (it == 5) "x5" else "x40" })).run { listOf(sessions, light) }, "with no load any number of repetitions counts")
    }

    @Test
    fun `of sets with and without a load, it goes by those of more sessions`() {
        val both = weekly("x10", "x10", "x11", "x11", "5x8", "x12", "x12", "x13")
        assertEquals(listOf(false, 7), assertNotNull(of(both)).run { listOf(loaded, weeks.sessions) })
        assertEquals(listOf(true, 4), assertNotNull(of(weekly("5x8 x12", "5x8 x12", "5x9 x12", "5x9 x12"))).run { listOf(loaded, weeks.sessions) }, "as many of each")
        assertNull(of(weekly("0x10", "0x10")), "no load at all is neither")
    }

    private val firstWeeks = arrayOf("50x10", "50x9", "52.5x8", "52.5x9", "52.5x10", "50x10", "55x8", "55x8")
    private val lastWeeks = arrayOf("62.5x9", "62.5x10", "65x8", "65x8", "65x9", "62.5x10", "65x9", "65x10")

    @Test
    fun `the first eight weeks of a year are held against the last eight`() {
        val first = weekly(*firstWeeks, last = 308)
        val last = weekly(*lastWeeks)
        val between = weekly("100x5", "30x5", "80x5", last = 100)
        val found = assertNotNull(assertNotNull(of(first + between + last)).year)
        assertEquals(Change(18, 29), found.change, "18.0 to 29.0")
        assertEquals(listOf(first.first().session, last.last().session, 16L), found.run { listOf(from, to, sessions.toLong()) })
        assertEquals(found, assertNotNull(of(weekly("20x5", "20x5", last = 366) + first + between + last)).year, "what is older than a year doesn't count")
    }

    @Test
    fun `half a year is the least, with four sessions at each end`() {
        fun year(first: Array<String>, ago: Int, last: Array<String> = lastWeeks) = assertNotNull(of(weekly(*first, last = ago) + weekly(*last))).year
        assertNotNull(year(firstWeeks, ago = 182 - 49), "the first was 182 days before the last")
        assertNull(year(firstWeeks, ago = 181 - 49))
        assertNotNull(year(firstWeeks.copyOf(4).requireNoNulls(), ago = 300))
        assertNull(year(firstWeeks.copyOf(3).requireNoNulls(), ago = 300))
        assertNull(year(firstWeeks, ago = 300, last = lastWeeks.copyOf(3).requireNoNulls()))
    }

    /** Of [people] made for each plan, once, twice and three times a week, how many in 100 are told what [holds]. */
    private fun told(weeks: Int, gain: Double, people: Int, plans: List<Plan> = Plan.entries, soon: Boolean = false, holds: (Change) -> Boolean): Map<Pair<Plan, Int>, Double> {
        val random = Random(2026)
        return plans.flatMap { plan -> (1..3).map { plan to it } }.associateWith { (plan, times) ->
            val changes = List(people) { of(MadeLifter(random, plan, times).days(weeks, gain, today, zone, soon)) }.mapNotNull { if (weeks > 12) it?.year?.change else it?.weeks?.change }
            100.0 * changes.count(holds) / changes.size
        }
    }

    @Test
    fun `made-up people whose strength stays the same are seldom told of a change`() {
        listOf(12 to 200, 52 to 100).forEach { (weeks, people) ->
            val wrong = told(weeks, gain = 0.0, people) { it.more || it.less }
            assertTrue(wrong.values.average() <= 4 && wrong.values.all { it <= 12 }, "$weeks weeks: $wrong")
        }
    }

    @Test
    fun `made-up people who get stronger are mostly told so when their loads follow, and none is told the opposite`() {
        val following = listOf(Plan.DOUBLE_5_TO_8, Plan.DOUBLE_6_TO_10, Plan.DOUBLE_8_TO_12)
        val found = told(12, gain = 0.15, people = 200, following) { it.more }
        assertTrue(found.filterKeys { (_, times) -> times > 1 }.values.all { it >= 60 }, "$found")
        val opposite = told(12, gain = 0.15, people = 100) { it.less }
        assertTrue(opposite.values.average() <= 0.2, "$opposite")
    }

    @Test
    fun `what a year is told to bring is what lies between its two ends`() {
        // Most of the 35 % is won early: the first eight weeks are already 9.6 % up in the mean, and the last eight have 23 % more than they.
        val within = told(52, gain = 0.35, people = 100, soon = true) { it.low <= 23 && it.high >= 23 }
        assertTrue(within.values.average() >= 88 && within.values.all { it >= 65 }, "$within")
    }

    @Test
    fun `with no load, repetitions that stay the same are seldom told to change`() {
        val random = Random(2026)
        val normal = random.asJavaRandom()
        // Up to the last possible repetition but one or two, twice a week, on days that differ by [byDay].
        fun told(won: Int, byDay: Double, holds: (Change) -> Boolean) = (1..400).count { _ ->
            val most = (12 * exp(0.45 * normal.nextGaussian())).coerceIn(4.0, 45.0)
            val days = List(24) { i ->
                val able = (most + won * i / 23.0) * exp(byDay * normal.nextGaussian())
                day(ago = 83 - i * 83 / 23, List(3) { "x${(able * (1 - 0.08 * it)).toInt().minus(random.nextInt(1, 3)).coerceAtLeast(1)}" }.joinToString(" "))
            }
            holds(weeks(days).change!!)
        } / 4.0
        listOf(0.08, 0.14).forEach { byDay ->
            told(won = 0, byDay) { it.more || it.less }.let { assertTrue(it <= 2, "$it in 100 are told of a change, on days that differ by $byDay") }
            told(won = 6, byDay) { it.more }.let { assertTrue(it >= 50, "$it in 100 are told of six more, on days that differ by $byDay") }
        }
    }

    @Test
    fun `the doubt is that of so few sessions`() {
        val known = mapOf(3.0 to 3.182, 4.0 to 2.776, 5.0 to 2.571, 10.0 to 2.228, 30.0 to 2.042, 1_000.0 to 1.962)
        known.forEach { (free, t) -> assertTrue(abs(LiftTrend.quantile(free) / t - 1) < 0.01, "$free: ${LiftTrend.quantile(free)}") }
    }
}
