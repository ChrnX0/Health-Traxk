package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.ScaleTrend.Day
import club.touchtech.openmemeband.protocol.activity.ScaleTrend.Reading
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScaleTrendTest {
    private val monday = LocalDate.of(2026, 9, 14)

    /** [day] counts from [monday]. */
    private fun reading(day: Int, value: Double, hour: Int = 7, minute: Int = 0) = Reading(monday.plusDays(day.toLong()).atTime(hour, minute), value)

    private fun day(count: Int): LocalDate = monday.plusDays(count.toLong())

    /** One weighing at seven on each of these days, all of the same weight. */
    private fun same(days: Iterable<Int>, value: Double = 80.0) = days.map { reading(it, value) }

    private fun List<Day>.on(count: Int): Day = single { it.day == day(count) }

    private fun change(readings: List<Reading>, until: Int, reach: Int) = ScaleTrend.change(ScaleTrend.days(readings), day(until), reach)

    // ------------------------------------------------------------------ A day's figure

    @Test
    fun `a day has the figure of its first weighing, and those of later in it change nothing`() {
        val day = ScaleTrend.days(listOf(reading(0, 81.2, 21), reading(0, 80.0, 7), reading(0, 80.9, 12))).single()
        assertEquals(day(0), day.day)
        assertEquals(80.0, day.value)
        assertEquals(80.0, day.trend)
    }

    @Test
    fun `stepping on it again within ten minutes gives the middle one of them`() {
        fun of(vararg minutes: Pair<Int, Double>) = ScaleTrend.days(minutes.map { (minute, value) -> reading(0, value, 7, minute) }).single().value
        assertEquals(80.1, of(0 to 80.4, 1 to 80.0, 2 to 80.1))
        assertEquals(80.2, of(0 to 80.4, 10 to 80.0), 1e-9, "between two of them")
        assertEquals(80.4, of(0 to 80.4, 11 to 80.0), "one minute too late")
    }

    @Test
    fun `whoever steps on it before four in the morning is still in the day before`() {
        val days = ScaleTrend.days(listOf(reading(0, 80.0), reading(1, 81.0, 3, 59), reading(1, 79.8, 4)))
        assertEquals(listOf(day(0) to 80.0, day(1) to 79.8), days.map { it.day to it.value })
    }

    @Test
    fun `the days come oldest first, whatever the order of the weighings`() {
        val days = ScaleTrend.days(listOf(reading(5, 80.5), reading(0, 80.0), reading(2, 80.2)))
        assertEquals(listOf(day(0), day(2), day(5)), days.map { it.day })
        assertEquals(emptyList(), ScaleTrend.days(emptyList()))
    }

    // ------------------------------------------------------------------ The trend

    @Test
    fun `each day weighs a tenth less than the one after it`() {
        val days = ScaleTrend.days(listOf(reading(0, 80.0), reading(1, 81.0), reading(2, 80.0)))
        assertEquals(80.0, days.on(0).trend, 1e-9)
        assertEquals((0.9 * 80 + 81) / 1.9, days.on(1).trend, 1e-9)
        assertEquals((0.81 * 80 + 0.9 * 81 + 80) / 2.71, days.on(2).trend, 1e-9)
    }

    @Test
    fun `a day without a weighing ages those before it all the same`() {
        val days = ScaleTrend.days(listOf(reading(0, 80.0), reading(20, 82.0)))
        val old = 0.9.pow(20)
        assertEquals((old * 80 + 82) / (old + 1), days.on(20).trend, 1e-9)
    }

    @Test
    fun `one heavy day moves the trend by a tenth of it, and ten of them by most of it`() {
        val before = (0..99).toList()
        val one = ScaleTrend.days(same(before) + reading(100, 81.0)).last().trend
        assertEquals(80.1, one, 0.001)
        val ten = ScaleTrend.days(same(before) + same(100..109, 81.0)).last().trend
        assertEquals(80.65, ten, 0.01)
    }

    @Test
    fun `it stands on three days with a weighing in four weeks`() {
        assertEquals(listOf(false, false, true), ScaleTrend.days(same(listOf(0, 1, 27))).map { it.firm })
        assertEquals(listOf(false, false, false), ScaleTrend.days(same(listOf(0, 1, 28))).map { it.firm })
        assertEquals(listOf(false, false), ScaleTrend.days(same(listOf(0, 0, 0, 3))).map { it.firm }, "three on one day are one day")
    }

    // ------------------------------------------------------------------ Somebody else on the scale

    @Test
    fun `a weighing far from those around it is somebody else's, and they aren't`() {
        val readings = listOf(reading(0, 80.0), reading(1, 62.0), reading(2, 80.3), reading(3, 80.1))
        assertEquals(setOf(1), ScaleTrend.odd(readings))
        assertEquals(setOf(0), ScaleTrend.odd(listOf(reading(0, 20.0), reading(1, 80.0), reading(2, 80.3))), "also as the first of three")
        assertEquals(setOf(2, 3), ScaleTrend.odd(same(0..1) + same(2..3, 62.0) + same(4..6)))
    }

    @Test
    fun `a twentieth away from the others is still the same person`() {
        assertEquals(emptySet(), ScaleTrend.odd(same(0..3) + reading(4, 84.0)))
        assertEquals(setOf(4), ScaleTrend.odd(same(0..3) + reading(4, 84.1)))
        assertEquals(emptySet(), ScaleTrend.odd(same(0..3) + reading(4, 76.0)))
        assertEquals(setOf(4), ScaleTrend.odd(same(0..3) + reading(4, 75.9)))
    }

    @Test
    fun `of two weighings far apart nobody can say which is wrong`() {
        assertEquals(emptySet(), ScaleTrend.odd(listOf(reading(0, 80.0), reading(1, 62.0))))
        assertEquals(emptySet(), ScaleTrend.odd(listOf(reading(0, 80.0))))
    }

    @Test
    fun `only those of two weeks before and after are asked`() {
        assertEquals(setOf(2), ScaleTrend.odd(listOf(reading(0, 80.0), reading(1, 80.0), reading(14, 90.0))))
        assertEquals(emptySet(), ScaleTrend.odd(listOf(reading(0, 80.0), reading(1, 80.0), reading(16, 90.0))), "after a long time a weight may be another")
        assertEquals(setOf(0), ScaleTrend.odd(listOf(reading(0, 90.0), reading(13, 80.0), reading(14, 80.0))), "the same of those after it")
    }

    @Test
    fun `losing a kilo a week makes no weighing odd`() {
        val losing = (0..180).map { reading(it, 100 - it / 7.0) }
        assertEquals(emptySet(), ScaleTrend.odd(losing))
        assertEquals(emptySet(), ScaleTrend.odd(losing.reversed()), "nor with the newest first")
    }

    @Test
    fun `the answer is by the place in the list, whatever its order`() {
        val readings = listOf(reading(3, 80.1), reading(1, 62.0), reading(0, 80.0), reading(2, 80.3))
        assertEquals(setOf(1), ScaleTrend.odd(readings))
        assertEquals(setOf(2), ScaleTrend.odd(readings.reversed()))
    }

    // ------------------------------------------------------------------ What changed

    @Test
    fun `a change goes from the trend at the start of the period to the one at the last weighing`() {
        val readings = (0..99).map { reading(it, 80 - it * 0.05) }
        val days = ScaleTrend.days(readings)
        val change = assertNotNull(ScaleTrend.change(days, day(99), 30))
        assertEquals(day(70), change.from.day)
        assertEquals(day(99), change.to.day)
        assertEquals(29, change.days)
        assertEquals(days.on(70), change.from)
        assertEquals(days.on(99), change.to)
        assertEquals(-1.4, change.by, "29 days of 50 g each, as the two rounded numbers tell it")
        assertFalse(change.few)
    }

    @Test
    fun `what a change says is the difference of the two numbers that stand on the page`() {
        fun by(from: Double, to: Double) = ScaleTrend.Change(Day(day(0), from, from, true), Day(day(30), to, to, true)).by
        assertEquals(-0.8, by(81.04, 80.24))
        assertEquals(-0.9, by(81.05, 80.24), "81.1 and 80.2, though they are only 0.81 apart")
        assertEquals(0.0, by(80.45, 80.54), "both are 80.5")
        assertEquals(1.2, by(79.0, 80.2))
    }

    @Test
    fun `a period without a weighing at its start takes the last one of the four weeks before it`() {
        val weekly = same(0..90 step 7)
        // The period of thirty days that ends on day 90 begins on day 61, and the last weighing up to it was on day 56.
        assertEquals(day(56), change(weekly, 90, 30)?.from?.day)
        assertEquals(day(84), change(weekly, 90, 30)?.to?.day)
        val apart = same(listOf(33, 34, 35)) + same(listOf(70, 84, 88))
        assertEquals(day(35), change(apart, 90, 30)?.from?.day, "26 days before the period")
        val further = same(listOf(30, 31, 33)) + same(listOf(70, 84, 88))
        assertEquals(day(70), change(further, 90, 30)?.from?.day, "28 days before it is too long ago")
    }

    @Test
    fun `whoever has just begun is told from the third day on, when the trend has something to stand on`() {
        val change = assertNotNull(change(same(0..40), 40, 90))
        assertEquals(day(2), change.from.day)
        assertFalse(change.few)
    }

    @Test
    fun `it waits for three days no longer than four weeks`() {
        // Once a month at first, and every day at the end.
        val readings = same(listOf(0, 30, 60, 90, 120)) + same(130..160)
        val change = assertNotNull(change(readings, 160, 364))
        assertEquals(day(0), change.from.day, "or all the months before would say nothing")
        assertTrue(change.few)
        val sooner = same(listOf(0, 20, 27)) + same(130..160)
        assertEquals(day(27), change(sooner, 160, 364)?.from?.day)
        val later = same(listOf(0, 20, 28)) + same(130..160)
        assertEquals(day(0), change(later, 160, 364)?.from?.day)
    }

    @Test
    fun `few weighings at either end are said to be few`() {
        assertTrue(change(same(0..70 step 14), 70, 90)!!.few)
        assertFalse(change(same(0..70 step 7), 70, 90)!!.few)
        assertTrue(change(same(0..40) + reading(80, 80.0), 80, 90)!!.few, "a single one at the end")
    }

    @Test
    fun `under two weeks there is no change to tell`() {
        assertNull(change(same(0..13), 13, 30))
        assertEquals(14, change(same(0..14), 14, 30)?.days)
        assertNull(change(same(listOf(0)), 0, 30))
        assertNull(change(emptyList(), 0, 30))
    }

    @Test
    fun `the third day to stand on doesn't bring the start under two weeks from the end`() {
        // From day 2 on it stands on three, but that is thirteen days before the last one.
        val change = assertNotNull(change(same(0..15), 15, 30))
        assertEquals(day(0), change.from.day)
        assertTrue(change.few)
        assertEquals(day(2), change(same(0..16), 16, 30)?.from?.day)
    }

    @Test
    fun `whoever stopped some weeks ago is told of the two weeks before the last weighing`() {
        // The thirty days that end on day 69 begin on day 40, and those up to day 60 have ten days of weighings in them.
        for (until in listOf(60, 69)) {
            val change = assertNotNull(change(same(0..40), until, 30), "up to day $until")
            assertEquals(day(26) to day(40), change.from.day to change.to.day)
        }
        assertEquals(day(25), change(same(0..40), 54, 30)?.from?.day, "with fifteen days in it, it starts where the period does")
    }

    @Test
    fun `a period in which nobody was weighed has no change`() {
        assertNull(change(same(0..40), 70, 30))
        assertNull(change(same(0..40), 200, 30))
    }

    @Test
    fun `a start under two weeks from the end is looked for further back, but not more than four weeks before the period`() {
        // Of the thirty days up to day 60, which begin on day 31, only the last ten have weighings.
        val readings = { back: Int -> same(listOf(31 - back)) + same(51..60) }
        assertEquals(day(4), change(readings(27), 60, 30)?.from?.day)
        assertNull(change(readings(28), 60, 30))
    }

    // ------------------------------------------------------------------ What is more than water

    private fun change(from: Double, to: Double, firm: Boolean = true) = ScaleTrend.Change(Day(day(0), from, from, firm), Day(day(30), to, to, true))

    @Test
    fun `up to two in a hundred of the weight may be water`() {
        assertEquals(1.6, ScaleTrend.weightMargin(change(80.0, 78.0)))
        assertFalse(ScaleTrend.weightChanged(change(80.0, 78.4)))
        assertTrue(ScaleTrend.weightChanged(change(80.0, 78.3)))
        assertFalse(ScaleTrend.weightChanged(change(80.0, 81.6)))
        assertTrue(ScaleTrend.weightChanged(change(80.0, 81.7)))
        // Of 83 kg it is 1.66, which the page tells as 1.7: who lost 1.7 lost no more than what is said to be water.
        assertEquals(1.7, ScaleTrend.weightMargin(change(83.0, 81.3)))
        assertFalse(ScaleTrend.weightChanged(change(83.0, 81.3)))
        assertTrue(ScaleTrend.weightChanged(change(83.0, 81.2)))
    }

    @Test
    fun `with few weighings it takes three in a hundred`() {
        assertEquals(2.4, ScaleTrend.weightMargin(change(80.0, 78.0, firm = false)))
        assertFalse(ScaleTrend.weightChanged(change(80.0, 77.6, firm = false)))
        assertTrue(ScaleTrend.weightChanged(change(80.0, 77.5, firm = false)))
    }

    @Test
    fun `the fat has to move by more than the scale errs`() {
        assertEquals(2.6, ScaleTrend.fatMargin(change(27.0, 25.0)))
        assertFalse(ScaleTrend.fatChanged(change(27.0, 24.4)))
        assertTrue(ScaleTrend.fatChanged(change(27.0, 24.3)))
        assertEquals(4.0, ScaleTrend.fatMargin(change(27.0, 25.0, firm = false)))
        assertFalse(ScaleTrend.fatChanged(change(27.0, 23.0, firm = false)))
        assertTrue(ScaleTrend.fatChanged(change(27.0, 22.9, firm = false)))
    }

    /** Swings like those of the public series behind the margins: no day depends on chance, so the test says the same every time. */
    private fun swinging(day: Int) = 80 + 0.45 * kotlin.math.sin(day * 0.9) + 0.4 * kotlin.math.sin(day * 0.41 + 1) + if (day % 7 < 2) 0.2 else 0.0

    @Test
    fun `a weight that only swings is told as the same one on every day, and one that falls is told as falling`() {
        val steady = ScaleTrend.days((0..400).map { reading(it, swinging(it)) })
        for (until in 60..400) for (reach in listOf(30, 90, 364)) {
            assertFalse(ScaleTrend.weightChanged(ScaleTrend.change(steady, day(until), reach)!!), "day $until, $reach days")
        }
        val falling = ScaleTrend.days((0..400).map { reading(it, swinging(it) - maxOf(0, it - 200) * 0.4 / 7) })
        val told = (200..400).first { ScaleTrend.weightChanged(ScaleTrend.change(falling, day(it), 90)!!) }
        assertTrue(told in 220..245, "after ${told - 200} days")
        for (until in told..290) assertTrue(ScaleTrend.weightChanged(ScaleTrend.change(falling, day(until), 90)!!), "day $until")
    }

    // ------------------------------------------------------------------ Fat and the rest

    @Test
    fun `the fat and the rest add up to the weight that is told`() {
        val parts = ScaleTrend.Parts(80.24, 26.74)
        assertEquals(80.2, parts.weight)
        assertEquals(26.7, parts.percent)
        assertEquals(21.4, parts.fat)
        assertEquals(58.8, parts.lean)
        for (kg in 500..1500 step 7) for (percent in 50..550 step 13) {
            val of = ScaleTrend.Parts(kg / 10.0, percent / 10.0)
            assertTrue(abs(of.fat + of.lean - of.weight) < 1e-9, "$kg $percent")
        }
    }

    /** The weight and the fat on each of these days. */
    private fun both(days: Iterable<Int>, kg: (Int) -> Double, percent: (Int) -> Double) =
        ScaleTrend.days(days.map { reading(it, kg(it)) }) to ScaleTrend.days(days.map { reading(it, percent(it)) })

    @Test
    fun `the parts are those of the two trends, each at its last day`() {
        val (weights, fats) = both(0..40, { 85 - it * 0.05 }, { 27 - it * 0.02 })
        val parts = assertNotNull(ScaleTrend.parts(weights, fats))
        assertEquals(ScaleTrend.tenths(weights.last().trend), parts.weight)
        assertEquals(ScaleTrend.tenths(fats.last().trend), parts.percent)
        // Of whoever steps on it with socks on now and then, the scale has the weight alone.
        val socks = assertNotNull(ScaleTrend.parts(weights, fats.dropLast(5)))
        assertEquals(parts.weight, socks.weight, "the same weight that the page tells")
        assertEquals(ScaleTrend.tenths(fats[35].trend), socks.percent)
    }

    @Test
    fun `a fat of more than four weeks before the last weighing says nothing of it`() {
        val fat = ScaleTrend.days(listOf(reading(0, 27.0)))
        assertNotNull(ScaleTrend.parts(ScaleTrend.days(same(listOf(28))), fat))
        assertNull(ScaleTrend.parts(ScaleTrend.days(same(listOf(29))), fat))
        assertNotNull(ScaleTrend.parts(fat, ScaleTrend.days(same(listOf(28)))), "nor the other way round")
        assertNull(ScaleTrend.parts(fat, ScaleTrend.days(same(listOf(29)))))
        assertNull(ScaleTrend.parts(fat, emptyList()))
        assertNull(ScaleTrend.parts(emptyList(), fat))
    }

    @Test
    fun `what the parts changed by is the difference of the kilos that stand on the page`() {
        val (weights, fats) = both(0..99, { 90 - it * 0.05 }, { 30 - it * 0.03 })
        val change = assertNotNull(ScaleTrend.partsChange(weights, fats, day(99), 90))
        assertEquals(day(10), change.since)
        val from = ScaleTrend.Parts(weights.on(10).trend, fats.on(10).trend)
        val to = ScaleTrend.Parts(weights.on(99).trend, fats.on(99).trend)
        assertEquals(ScaleTrend.tenths(to.fat - from.fat), change.fat)
        assertEquals(ScaleTrend.tenths(to.lean - from.lean), change.lean)
        assertEquals(from.weight + change.fat + change.lean, to.weight, 1e-9, "together they are what the weight changed by")
        assertTrue(change.fatChanged && !change.leanChanged, "${change.fat} of ${change.fatMargin}, ${change.lean} of ${change.leanMargin}")
    }

    @Test
    fun `the fat has its own start, and the weight is taken as it stood there`() {
        // Weighed since day 0, and with a scale that sees the fat since day 40.
        val weights = ScaleTrend.days((0..90).map { reading(it, 85 - it * 0.05) })
        val fats = ScaleTrend.days((40..90).map { reading(it, 27.0) })
        val change = assertNotNull(ScaleTrend.partsChange(weights, fats, day(90), 90))
        assertEquals(day(42), change.since, "the third day with a fat")
        assertEquals(ScaleTrend.Parts(weights.on(42).trend, 27.0).lean, change.from.lean)
        // Without a weight from about that day there is nothing to take the fat of.
        val late = weights.filter { it.day >= day(60) }
        assertNull(ScaleTrend.partsChange(late, fats, day(90), 90))
        assertNull(ScaleTrend.partsChange(weights.filter { it.day <= day(13) || it.day >= day(60) }, fats, day(90), 90), "of 29 days before")
        assertNotNull(ScaleTrend.partsChange(weights.filter { it.day <= day(14) || it.day >= day(60) }, fats, day(90), 90), "of 28 days before")
        assertNull(ScaleTrend.partsChange(weights, fats, day(150), 90 - 31), "nothing in the period")
    }

    private fun parts(from: ScaleTrend.Parts, to: ScaleTrend.Parts, few: Boolean = false) = ScaleTrend.PartsChange(from, to, day(0), few)

    @Test
    fun `the fat in kilos has to move by more than the scale errs, and the rest by more than the water besides`() {
        val from = ScaleTrend.Parts(85.0, 27.0)
        assertEquals(2.2, parts(from, from).fatMargin, "2.6 in a hundred of the weight")
        assertEquals(2.8, parts(from, from).leanMargin, "and 2 in a hundred of water, as two errors that know nothing of each other")
        assertEquals(3.4, parts(from, from, few = true).fatMargin)
        assertEquals(4.3, parts(from, from, few = true).leanMargin)
        assertEquals(2.2 to 2.8, parts(from, ScaleTrend.Parts(70.0, 27.0)).let { it.fatMargin to it.leanMargin }, "of the weight that it began with")
    }

    @Test
    fun `at the margin itself nothing has changed yet`() {
        val from = ScaleTrend.Parts(100.0, 30.0)
        assertEquals(2.6 to 3.3, parts(from, from).let { it.fatMargin to it.leanMargin })
        fun fat(kg: Double) = parts(from, ScaleTrend.Parts(100.0 + kg, (30 + kg) / (100 + kg) * 100))
        assertEquals(listOf(-2.6, false), fat(-2.6).let { listOf(it.fat, it.fatChanged) })
        assertEquals(listOf(-2.7, true), fat(-2.7).let { listOf(it.fat, it.fatChanged) })
        assertEquals(listOf(2.7, true), fat(2.7).let { listOf(it.fat, it.fatChanged) })
        fun lean(kg: Double) = parts(from, ScaleTrend.Parts(100.0 + kg, 30 / (100 + kg) * 100))
        assertEquals(listOf(3.3, false), lean(3.3).let { listOf(it.lean, it.leanChanged) })
        assertEquals(listOf(3.4, true), lean(3.4).let { listOf(it.lean, it.leanChanged) })
        assertEquals(listOf(-3.4, true), lean(-3.4).let { listOf(it.lean, it.leanChanged) })
    }

    @Test
    fun `few weighings at either end of either trend ask for more`() {
        fun few(weights: Iterable<Int>, fats: Iterable<Int>) =
            ScaleTrend.partsChange(ScaleTrend.days(same(weights)), ScaleTrend.days(same(fats)), day(90), 90)!!.let { it.fatMargin > 3 }
        val daily = -10..90
        assertFalse(few(daily, daily))
        assertTrue(few(daily, 0..90 step 15), "of the fat")
        assertTrue(few(listOf(0) + (60..90), daily), "of the weight at the start")
        assertTrue(few((-10..60) + 90, daily), "of the weight now")
    }

    @Test
    fun `half of a tenth goes up, as wherever a weight is written`() {
        assertEquals(80.5, ScaleTrend.tenths(80.45))
        assertEquals(80.5, ScaleTrend.tenths(80.45 * 3 / 3 - 1e-13), "what a computer loses on the way doesn't count")
        assertEquals(80.4, ScaleTrend.tenths(80.449))
        assertEquals(-0.3, ScaleTrend.tenths(-0.25))
    }

    // ------------------------------------------------------------------ The chart

    @Test
    fun `a chart of days has the figure of each and the trend up to it`() {
        val days = ScaleTrend.days(listOf(reading(0, 80.0), reading(1, 81.0), reading(3, 80.4)))
        val points = ScaleTrend.points(days, day(3), 5, 1)
        assertEquals(listOf(null, 80.0, 81.0, null, 80.4), points.map { it?.value })
        assertEquals(listOf(null, days[0].trend, days[1].trend, null, days[2].trend), points.map { it?.second })
        assertEquals(day(3).toEpochDay(), points.last()!!.from)
        assertEquals(day(3).toEpochDay(), points.last()!!.to)
    }

    @Test
    fun `a chart of weeks has the average of each week and the trend at its last weighing`() {
        val days = ScaleTrend.days(listOf(reading(0, 80.0), reading(2, 81.0), reading(7, 82.0)))
        val points = ScaleTrend.points(days, day(13), 3, 7)
        assertEquals(listOf(null, 80.5, 82.0), points.map { it?.value })
        assertEquals(listOf(null, days[1].trend, days[2].trend), points.map { it?.second })
        assertEquals(day(0).toEpochDay() to day(6).toEpochDay(), points[1]!!.let { it.from to it.to })
    }

    @Test
    fun `a weight that nobody has is left out and pushes no real one out`() {
        val day = LocalDate.of(2026, 12, 14)
        val weighings = listOf(0.0, 80.0, 0.0).mapIndexed { i, kg -> ScaleTrend.Reading(day.plusDays(i.toLong()).atTime(7, 0), kg) }
        assertEquals(setOf(0, 2), ScaleTrend.odd(weighings))
        assertEquals(setOf(0), ScaleTrend.odd(weighings.take(1)))
    }
}
