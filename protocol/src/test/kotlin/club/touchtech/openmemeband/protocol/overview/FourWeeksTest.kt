package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.discovery.Reading
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What the days of the last four weeks say together, and how sure that is with days missing. */
class FourWeeksTest {
    private val today = 20_000L
    private val sleep = HealthNumbers.SLEEP
    private val steps = HealthNumbers.of("steps", HealthArea.MOVEMENT)

    private fun days(back: IntRange, value: (Int) -> Number) = back.map { Reading(today - it, value(it).toDouble()) }.reversed()

    @Test
    fun `four weeks of nights known one by one leave nothing to guess`() {
        val average = FourWeeks.average(sleep, days(0..27) { if (it % 2 == 0) 400 else 440 }, today)!!
        assertEquals(420.0, average.value, 1e-9)
        assertEquals(average.value to average.value, average.low to average.high)
        assertEquals(28, average.nights)
    }

    @Test
    fun `a whole day counts once it is over, and a night on its own morning`() {
        val days = days(0..60) { if (it == 0) 100 else if (it <= 27) 7_000 else 90_000 }
        assertEquals(today - 27..today - 1, FourWeeks.of(steps, today))
        assertEquals(today - 27..today, FourWeeks.of(sleep, today))
        val average = FourWeeks.average(steps, days, today)!!
        assertEquals(7_000.0, average.value)
        assertEquals(27, average.nights)
        assertEquals(0.0, average.high - average.low, "every day that is over is known")
        assertEquals(28, FourWeeks.average(sleep, days, today)!!.nights)
    }

    @Test
    fun `without a day there is no average, and one alone has no end to its margin`() {
        assertNull(FourWeeks.average(sleep, emptyList(), today))
        assertNull(FourWeeks.average(sleep, days(28..40) { 400 } + Reading(today + 1, 400.0) + Reading(today, Double.NaN), today))
        val one = FourWeeks.average(sleep, days(3..3) { 400 }, today)!!
        assertEquals(400.0, one.value)
        assertTrue(one.low == Double.NEGATIVE_INFINITY && one.high == Double.POSITIVE_INFINITY)
    }

    @Test
    fun `the margin is that of the days that nobody measured`() {
        // Every other one of 28 nights, so far apart that nothing of one is left in the next one known: by the book, Student's 2.16 with 13 left.
        val kind = sleep.copy(carry = 0.0)
        val nights = days(0..27) { if (it % 4 == 0) 390 else 430 }.filter { it.day % 2 == 0L }
        val average = FourWeeks.average(kind, nights, today)!!
        assertEquals(14, average.nights)
        val spread = sqrt(nights.sumOf { (it.value - average.value) * (it.value - average.value) } / 13)
        assertEquals(2.16 * spread * sqrt(1.0 / 14 - 1.0 / 28), average.high - average.value, 0.05)
        assertEquals(average.high - average.value, average.value - average.low, 1e-9)
    }

    @Test
    fun `two weeks without a night in a row leave more open than as many here and there`() {
        fun margin(kept: (Int) -> Boolean) = FourWeeks.average(sleep.copy(carry = 0.5), days(0..27) { 400 + it * 37 % 41 }.filter { kept((today - it.day).toInt()) }, today)!!
            .let { it.high - it.value }
        assertTrue(margin { it < 14 } > 1.3 * margin { it % 2 == 0 })
    }

    @Test
    fun `the average of all days lies within the margin about 19 times in 20`() {
        val random = Random(7)
        var inside = 0
        val lives = 2_000
        repeat(lives) {
            // Nights that go along with the one before, a run of which and some others nobody measured.
            var off = 0.0
            val all = List(28) { i ->
                off = 0.3 * off + sqrt(1 - 0.09) * random.gauss()
                Reading(today - 27 + i, 420 + 60 * off)
            }
            val gap = random.nextInt(28).let { it..it + random.nextInt(10) }
            val known = all.filterIndexed { i, _ -> i !in gap && random.nextInt(4) != 0 }
            val average = FourWeeks.average(sleep.copy(carry = 0.3), known, today)!!
            if (all.map { it.value }.average() in average.low..average.high) inside++
        }
        assertTrue(inside in lives * 92 / 100..lives * 98 / 100, "$inside of $lives")
    }

    private fun Random.gauss(): Double = List(12) { nextDouble() }.sum() - 6

    @Test
    fun `hours of the clock are averaged across midnight`() {
        val bed = HealthNumbers.of("bedtime", HealthArea.SLEEP)
        val nights = days(0..27) { if (it % 2 == 0) 23 * 60 + 50 else 30 }
        assertEquals(10.0, FourWeeks.average(bed, nights, today)!!.value, 1e-9)
        val before = FourWeeks.average(bed, nights.map { it.copy(value = (it.value + 24 * 60 - 60) % (24 * 60)) }, today)!!
        assertEquals(23 * 60 + 10.0, before.value, 1e-9)
        // Mostly just before midnight, and just after it on average.
        val late = FourWeeks.average(bed, days(0..27) { if (it % 4 == 0) 90 else 23 * 60 + 50 }, today)!!
        assertEquals(15.0, late.value, 1e-9)
        val weeks = FourWeeks.weeks(bed, nights, today).filterNotNull()
        assertTrue(weeks.all { it in 0.0..20.0 } || weeks.all { it in 1_440.0..1_460.0 }, "one next to the other: $weeks")
    }

    @Test
    fun `the eight weeks end today or, of whole days, yesterday, and a week without a day stays empty`() {
        val nights = days(0..55) { it / 7 }
        assertEquals(listOf(7.0, 6.0, 5.0, 4.0, 3.0, 2.0, 1.0, 0.0), FourWeeks.weeks(sleep, nights, today))
        val some = nights.filter { (today - it.day) / 7 != 2L }
        assertEquals(listOf(7.0, 6.0, 5.0, 4.0, 3.0, null, 1.0, 0.0), FourWeeks.weeks(sleep, some, today))
        // Seen a day earlier, each week has one day of the older one.
        assertEquals(1.0 / 7, FourWeeks.weeks(steps, nights, today).last()!!, 1e-9)
        assertEquals(List(8) { null }, FourWeeks.weeks(sleep, days(56..90) { 1 }, today))
    }

    @Test
    fun `a drawing puts a bedtime past midnight after one of the evening`() {
        val bed = HealthNumbers.of("bedtime", HealthArea.SLEEP)
        val nights = listOf(Reading(today, 20.0), Reading(today - 1, 23 * 60 + 30.0), Reading(today - 2, Double.NaN))
        val drawn = FourWeeks.drawn(bed, nights)
        assertEquals(listOf(today - 1, today), drawn.map { it.day }, "the oldest first, and none without a number")
        assertEquals(50.0, drawn[1].value - drawn[0].value, 1e-9)
        assertEquals(listOf(5.0, 1_000.0), FourWeeks.drawn(steps, days(0..1) { if (it == 0) 1_000 else 5 }).map { it.value })
        assertEquals(emptyList(), FourWeeks.drawn(bed, nights.takeLast(1)))
    }

    @Test
    fun `a drawing never makes a mountain of what isn't worth a word`() {
        fun span(kind: NumberKind, vararg values: Number) = FourWeeks.span(kind, values.map { it.toDouble() })
        assertEquals(5_200.0..9_200.0, span(steps, 7_000, 7_400, 7_100), "four times the thousand steps that are worth a word")
        assertEquals(2_000.0..12_000.0, span(steps, 12_000, 2_000))
        // Nobody looked at this one closer: a tenth of itself.
        assertEquals(190.0..210.0, span(steps.copy(noticeable = null), 199, 201))
        assertEquals(-1.0..1.0, span(steps.copy(noticeable = null), 0, 0))
        // What is worth a word of the HRV is a tenth of what one has.
        assertEquals(16.0..24.0, span(HealthNumbers["hrv"], 20, 20))
        assertEquals(80.0..120.0, span(HealthNumbers["hrv"], 99, 101))
        assertNull(span(steps))
    }
}
