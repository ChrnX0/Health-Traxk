package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** What is usual for the average of a week or a month, which moves less than one night does. */
class UsualAverageTest {
    private fun history(metric: NightMetric, nights: List<Reading>, unusual: Set<Long> = emptySet(), calendar: WorkCalendar? = null) =
        NightHistory(mapOf(metric to nights), emptyList(), emptyMap(), emptyList(), unusual, calendar)

    private fun List<Reading>.average(first: Long, last: Long) = filter { it.day in first..last }.map { it.value }.average()

    private val PersonalRange.wide get() = high - low

    @Test
    fun `the average of one night is that night`() {
        for ((metric, nights) in mapOf(NightMetric.RESTING_HR to Noise.resting(Random(1), 43), NightMetric.HRV to Noise.hrv(Random(1), 43))) {
            val history = history(metric, nights)
            val night = assertNotNull(history.usual(metric, 42))
            val average = assertNotNull(history.usualAverage(metric, 42, 42))
            assertEquals(night.low to night.high, average.low to average.high)
            assertEquals(night.deviation(50.0), average.deviation(50.0), 1e-9)
        }
    }

    @Test
    fun `the more nights go in, before it and into it, the narrower the range of the average`() {
        // By hand: the root of how evenly the nights of the average level each other out, plus how well the middle is known.
        val narrower = mapOf((7 to 42) to 0.539, (2 to 42) to 0.837, (30 to 42) to 0.333, (91 to 42) to 0.266, (7 to 14) to 0.626, (7 to 7) to 0.738)
        for ((nights, share) in narrower) {
            val (now, known) = nights
            val history = history(NightMetric.BREATHING, Noise.breathing(Random(3), known + now))
            val night = assertNotNull(history.usual(NightMetric.BREATHING, known.toLong()))
            val average = assertNotNull(history.usualAverage(NightMetric.BREATHING, known.toLong(), known + now - 1L))
            assertEquals(share, average.wide / night.wide, 0.001, "$now nights beside $known")
            assertEquals(night.typical.value, average.typical.value, 1e-9, "the middle stays where it is")
            // Nights that go along with each other tell less of it: by the root of 1.3 / 0.7.
            assertEquals(1.363, average.typical.run { high - low } / night.typical.run { high - low }, 0.001)
        }
    }

    @Test
    fun `the average of ordinary nights stands out about as rarely as one ordinary night`() {
        val made = mapOf<NightMetric, (Random, Int) -> List<Reading>>(
            NightMetric.HRV to { r, n -> Noise.hrv(r, n, carry = 0.3) },
            NightMetric.BREATHING to { r, n -> Noise.breathing(r, n, carry = 0.3) },
        )
        for ((metric, nights) in made) for (known in listOf(7, 14, 42)) for (now in listOf(2, 7, 30)) {
            val out = (0 until 2_000).count { seed ->
                val all = nights(Random(seed), known + now)
                val first = known.toLong()
                assertNotNull(history(metric, all).usualAverage(metric, first, first + now - 1)).position(all.average(first, first + now - 1)) != PersonalRange.Position.WITHIN
            } / 20.0
            assertTrue(out in 4.0..11.0, "$metric, $now nights beside $known: $out% of ordinary averages stood out")
        }
    }

    @Test
    fun `a week a little above the usual is noticed far more often than a night as far from it`() {
        var week = 0
        var night = 0
        for (seed in 0 until 1_000) {
            val all = Noise.resting(Random(seed), 49, carry = 0.3).map { if (it.day < 42) it else it.copy(value = it.value + 3) }
            val history = history(NightMetric.RESTING_HR, all)
            if (assertNotNull(history.usualAverage(NightMetric.RESTING_HR, 42, 48)).position(all.average(42, 48)) == PersonalRange.Position.ABOVE) week++
            if (assertNotNull(history.usual(NightMetric.RESTING_HR, 42)).position(all[42].value) == PersonalRange.Position.ABOVE) night++
        }
        assertTrue(week >= 500 && week > 2 * night, "$week weeks and $night nights of 1000")
    }

    @Test
    fun `an average of numbers that lean to one side is not told above more than below`() {
        // Nights of 45 ms and a spread of a third: their average is 5% above the middle one without anything having changed.
        var above = 0
        var below = 0
        for (seed in 0 until 2_000) {
            val all = Noise.series(Random(seed), 72, carry = 0.3).mapIndexed { i, z -> Reading(i.toLong(), 45 * exp(0.33 * z)) }
            when (assertNotNull(history(NightMetric.HRV, all).usualAverage(NightMetric.HRV, 42, 71)).position(all.average(42, 71))) {
                PersonalRange.Position.ABOVE -> above++
                PersonalRange.Position.BELOW -> below++
                else -> Unit
            }
        }
        assertTrue(above in 60..160 && below in 60..160, "$above above and $below below, of 2000")
    }

    @Test
    fun `the average of a few such nights leans less than that of many`() {
        // By hand: by half of what the spread of one night, squared, has more than that of the average.
        for ((nights, share) in mapOf(2 to 0.175, 7 to 0.37984, 30 to 0.46973)) {
            val history = history(NightMetric.HRV, Noise.hrv(Random(7), 42 + nights))
            val night = assertNotNull(history.usual(NightMetric.HRV, 42))
            val average = assertNotNull(history.usualAverage(NightMetric.HRV, 42, 41L + nights))
            val spread = ln(night.high / night.low) / 2 / 1.645
            assertEquals(share * spread * spread, ln(average.typical.value / night.typical.value), 1e-6, "$nights nights")
        }
    }

    /** Off on weekends, 80 minutes longer before a day off. */
    private val weekend = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY))
    private val sunday = LocalDate.parse("2026-12-20")

    private fun sleeps(before: LocalDate, last: LocalDate, days: Long = 42) = (before.toEpochDay() - days..last.toEpochDay()).map { day ->
        Reading(day, (if (weekend.works(LocalDate.ofEpochDay(day))) 400.0 else 480.0) + day % 3)
    }

    private fun asleep(last: LocalDate, calendar: WorkCalendar? = weekend, days: Long = 42) =
        history(NightMetric.SLEEP_MINUTES, sleeps(sunday, last, days), calendar = calendar).usualAverage(NightMetric.SLEEP_MINUTES, sunday.toEpochDay(), last.toEpochDay())

    @Test
    fun `the time asleep of a week is held against as many workdays and days off as it has`() {
        // The night that ends on a Sunday is the only one before a day off until Saturday.
        val middles = (0L..6L).map { assertNotNull(asleep(sunday.plusDays(it))).typical.value }
        val expected = listOf(481.0, (481.0 + 401) / 2, (481.0 + 2 * 401) / 3, (481.0 + 3 * 401) / 4, (481.0 + 4 * 401) / 5, (481.0 + 5 * 401) / 6, (2 * 481.0 + 5 * 401) / 7)
        for ((told, right) in middles.zip(expected)) assertEquals(right, told, 0.2)
        assertEquals(414.0, assertNotNull(asleep(sunday, calendar = null)).typical.value, 8.0, "without a calendar all nights are alike")
    }

    @Test
    fun `two kinds of day known apart narrow the average as much as each is known`() {
        val range = assertNotNull(asleep(sunday.plusDays(6)))
        val work = assertNotNull(history(NightMetric.SLEEP_MINUTES, sleeps(sunday, sunday), calendar = weekend).usual(NightMetric.SLEEP_MINUTES, sunday.plusDays(1).toEpochDay()))
        // Both kinds vary by the least that tells two nights apart, 10 minutes. 30 workdays and 12 days off are known.
        val known = 25.0 / 49 * (1 + 1.6 / 29) * (1 + 1.6 / 29) * 2.126 / 30 + 4.0 / 49 * (1 + 1.6 / 11) * (1 + 1.6 / 11) * 2.126 / 12
        val even = 0.24032 * (5 * (1 + 1.6 / 29) * (1 + 1.6 / 29) + 2 * (1 + 1.6 / 11) * (1 + 1.6 / 11)) / 7
        assertEquals(2 * 1.645 * 10 * kotlin.math.sqrt(known + even), range.wide, 0.1)
        assertTrue(range.wide < work.wide)
        assertEquals(42, range.typical.nights)
        assertNull(range.of, "it is of no one kind of day")
    }

    @Test
    fun `an average is held only against the nights before its first day`() {
        val before = Noise.resting(Random(4), 42)
        fun of(week: List<Double>, unusual: Set<Long> = emptySet()) =
            history(NightMetric.RESTING_HR, before + week.mapIndexed { i, v -> Reading(42L + i, v) }, unusual).usualAverage(NightMetric.RESTING_HR, 42, 48)
        val calm = assertNotNull(of(List(7) { 58.0 }))
        val ill = assertNotNull(of(List(7) { 80.0 }))
        assertEquals(calm.low to calm.high, ill.low to ill.high)
        assertEquals(42, ill.typical.nights)
        // A day marked as ill says nothing of what is usual, but its night is in the average all the same.
        assertEquals(35, assertNotNull(of(List(7) { 58.0 }, unusual = (0L..6L).toSet() + (42L..48L))).typical.nights)
        assertEquals(calm.low to calm.high, assertNotNull(of(List(7) { 58.0 }, unusual = (42L..48L).toSet())).let { it.low to it.high })
    }

    @Test
    fun `a night that is missing is not made up`() {
        val nights = Noise.breathing(Random(5), 49)
        val whole = assertNotNull(history(NightMetric.BREATHING, nights).usualAverage(NightMetric.BREATHING, 42, 44))
        val holes = assertNotNull(history(NightMetric.BREATHING, nights.filter { it.day !in listOf(43L, 44L, 46L, 47L) }).usualAverage(NightMetric.BREATHING, 42, 48))
        assertEquals(whole.wide, holes.wide, 1e-9, "three nights of seven are three nights")
        val zeros = nights.map { if (it.day in listOf(43L, 44L, 46L, 47L)) it.copy(value = 0.0) else it }
        assertEquals(whole.wide, assertNotNull(history(NightMetric.BREATHING, zeros).usualAverage(NightMetric.BREATHING, 42, 48)).wide, 1e-9, "nor is a night of zero one")
        assertNull(history(NightMetric.BREATHING, nights.filter { it.day < 42 }).usualAverage(NightMetric.BREATHING, 42, 48), "no night in the week, nothing to hold against it")
        assertNull(history(NightMetric.BREATHING, nights.filter { it.day >= 36 }).usualAverage(NightMetric.BREATHING, 42, 48), "six nights before it are too few")
        assertNotNull(history(NightMetric.BREATHING, nights.filter { it.day >= 35 }).usualAverage(NightMetric.BREATHING, 42, 48), "seven are enough")
        assertNull(history(NightMetric.HRV, nights).usualAverage(NightMetric.BREATHING, 42, 48))
    }

    @Test
    fun `an average of two sources is held against nothing`() {
        val band = Noise.breathing(Random(6), 49).map { it.copy(source = "band") }
        fun of(metric: NightMetric, nights: List<Reading>) = history(metric, nights).usualAverage(metric, 42, 48)
        assertNotNull(of(NightMetric.BREATHING, band))
        assertNull(of(NightMetric.BREATHING, band.map { if (it.day == 45L) it.copy(source = "import") else it }))
        assertNull(of(NightMetric.BREATHING, band.map { if (it.day < 42) it.copy(source = "import") else it }), "nor against nights of the other one")
        // How long one slept is worked out by the band also when an import passed it on.
        assertNotNull(of(NightMetric.SLEEP_MINUTES, band.map { it.copy(value = 430.0, source = if (it.day % 2 == 0L) "import" else "band") }))
    }

    @Test
    fun `the average of the oxygen cannot be asked to pass 100`() {
        val nights = List(49) { Reading(it.toLong(), 95.0 + it % 6) }
        val range = assertNotNull(history(NightMetric.SPO2, nights).usualAverage(NightMetric.SPO2, 42, 43))
        assertEquals(100.0, range.high)
        assertTrue(assertNotNull(history(NightMetric.RESTING_HR, nights).usualAverage(NightMetric.RESTING_HR, 42, 43)).high > 100)
    }
}
