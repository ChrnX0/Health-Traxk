package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.activity.BrazilHoliday
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.WorkCalendar
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalRangeTest {
    private fun before(nights: List<Reading>, day: Long, unusual: Set<Long> = emptySet(), source: String? = null, metric: NightMetric = NightMetric.RESTING_HR) =
        PersonalRange.before(metric, nights, day, source, unusual)

    @Test
    fun `stays silent below seven nights and says how many went in`() {
        val nights = Noise.resting(Random(1), 7)
        assertNull(PersonalRange.of(NightMetric.RESTING_HR, nights.take(6)))
        assertEquals(7, assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, nights)).typical.nights)
    }

    @Test
    fun `an ordinary night stands out as rarely after one week as after six`() {
        val made = mapOf<NightMetric, (Random, Int) -> List<Reading>>(
            NightMetric.HRV to { r, n -> Noise.hrv(r, n) },
            NightMetric.BREATHING to { r, n -> Noise.breathing(r, n) },
            NightMetric.SLEEP_MINUTES to { r, n -> Noise.sleep(r, n) },
        )
        for ((metric, nights) in made) for (count in listOf(7, 14, 42)) {
            val out = (0 until 4_000).count { seed ->
                val all = nights(Random(seed), count + 1)
                assertNotNull(PersonalRange.of(metric, all.dropLast(1))).position(all.last().value) != PersonalRange.Position.WITHIN
            } / 40.0
            assertTrue(out in 7.0..13.0, "$metric after $count nights: $out% of ordinary nights stood out")
        }
    }

    @Test
    fun `the edge of the range is as far from the usual whatever the number of nights`() {
        for (count in listOf(7, 42)) {
            val range = assertNotNull(PersonalRange.of(NightMetric.HRV, Noise.hrv(Random(3), count)))
            assertEquals(1.645, range.deviation(range.high), 1e-9)
            assertEquals(-1.645, range.deviation(range.low), 1e-9)
            assertEquals(0.0, range.deviation(range.typical.value), 1e-9)
        }
    }

    @Test
    fun `what stood out in a night is clearly past the edge of the range, not just past it`() {
        for (count in listOf(7, 42)) {
            val range = assertNotNull(PersonalRange.of(NightMetric.BREATHING, Noise.breathing(Random(3), count)))
            val wide = range.high - range.low
            for ((past, told) in listOf(-0.5 to false, 0.0 to false, 0.12 to false, 0.18 to true, 2.0 to true)) {
                assertEquals(told, range.standsOut(range.high + past * wide), "$past widths above the usual")
                assertEquals(told, range.standsOut(range.low - past * wide), "$past widths below the usual")
            }
            assertEquals(PersonalRange.Position.ABOVE, range.position(range.high + 0.12 * wide), "just out of the range is out of it all the same")
        }
    }

    @Test
    fun `what the screen shows as usual never stood out`() {
        // With an HRV this low and steady the edge at 11.01 ms and a night of 10.6 are both shown as 11.
        val range = assertNotNull(PersonalRange.of(NightMetric.HRV, List(42) { Reading(it.toLong(), 12.0) }))
        assertEquals(PersonalRange.Position.WITHIN, range.position(10.6))
        assertTrue(!range.standsOut(10.6), "10.6 beside ${range.low}")
        assertTrue(range.standsOut(10.4), "10.4 beside ${range.low}")
    }

    @Test
    fun `the usual does not jump a whole beat because of one night`() {
        val even = List(10) { Reading(it.toLong(), 57.0) } + List(10) { Reading(10L + it, 58.0) }
        val one = assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, even)).typical.value
        val more = assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, even + Reading(20, 58.0))).typical.value
        assertEquals(57.5, one, 1e-9)
        assertTrue(more - one in 0.0..0.2, "$one to $more")
    }

    @Test
    fun `counts the six weeks before the morning and not the morning itself`() {
        val nights = List(60) { Reading(it.toLong(), if (it < 18) 80.0 else 58.0) } + Reading(60, 90.0)
        val range = assertNotNull(before(nights, day = 60))
        assertEquals(42, range.typical.nights)
        assertEquals(58.0, range.typical.value, 1e-9)
    }

    @Test
    fun `nights the user marked say nothing of what is usual`() {
        val nights = List(20) { Reading(it.toLong(), if (it in 5..11) 72.0 else 56.0 + it % 3) }
        val range = assertNotNull(before(nights, day = 20, unusual = (5L..11L).toSet()))
        assertEquals(13, range.typical.nights)
        assertEquals(PersonalRange.Position.ABOVE, range.position(62.0))
        assertNull(before(nights, day = 20, unusual = (5L..19L).toSet()), "five ordinary nights are too few")
    }

    @Test
    fun `four weeks with hardly a night that isn't marked are what is usual`() {
        val nights = List(42) { Reading(it.toLong(), 60.0 + it % 3) }
        val shifts = (0L..41L).toSet()
        assertNull(before(nights.take(27), day = 27, unusual = shifts))
        assertEquals(28, assertNotNull(before(nights.take(28), day = 28, unusual = shifts)).typical.nights)
        assertEquals(42, assertNotNull(before(nights, day = 42, unusual = shifts - (0L..5L).toSet())).typical.nights, "six ordinary nights are too few")
        assertEquals(7, assertNotNull(before(nights, day = 42, unusual = shifts - (0L..6L).toSet())).typical.nights, "seven are enough")
    }

    @Test
    fun `what is counted by day leaves out the same days as the nights`() {
        for (days in 0L..42L) for (marked in 0L..days) {
            val all = (1L..days).toSet()
            val unusual = (1L..marked).toSet() + 99L
            val nights = PersonalRange.counted(all.map { Reading(it, 7.0) }, day = 43, unusual = unusual)
            assertEquals(nights.map { it.day }.toSet(), PersonalRange.ordinaryDays(all, unusual), "$marked of $days marked")
        }
    }

    @Test
    fun `how long a sleep was comes from the band also through an import`() {
        val nights = List(10) { Reading(it.toLong(), 430.0 + it, "import") } + List(3) { Reading(10L + it, 430.0, "band") }
        assertEquals(13, assertNotNull(before(nights, day = 13, source = "band", metric = NightMetric.SLEEP_MINUTES)).typical.nights)
        assertNull(before(nights, day = 13, source = "band", metric = NightMetric.SPO2))
    }

    /** Longer before a day off, and a little longer every night, so that one night taken for the other kind moves the middle. */
    private val weekend = WorkCalendar(setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), setOf(BrazilHoliday.CHRISTMAS))

    private fun nights(before: LocalDate, count: Int = 42) = (count downTo 1).map { back ->
        val day = before.minusDays(back.toLong())
        Reading(day.toEpochDay(), (if (weekend.works(day)) 400.0 else 480.0) + (count - back))
    }

    private fun told(nights: List<Reading>, day: LocalDate, calendar: WorkCalendar? = weekend, metric: NightMetric = NightMetric.SLEEP_MINUTES) =
        PersonalRange.before(metric, nights, day.toEpochDay(), calendar = calendar)?.let { Triple((it.typical.value * 10).roundToInt() / 10.0, it.typical.nights, it.of) }

    @Test
    fun `a night before a day off is held against the others like it, and one before work against those before work`() {
        val monday = LocalDate.parse("2026-12-21")
        val nights = nights(monday)
        assertEquals(Triple(419.5, 30, DayKind.WORK), told(nights, monday))
        // A Friday, and a day off all the same.
        assertEquals(Triple(503.0, 12, DayKind.OFF), told(nights, LocalDate.parse("2026-12-25")))
        assertEquals(Triple(434.9, 42, null), told(nights, monday, calendar = null))
        assertEquals(told(nights, monday, calendar = null, NightMetric.RESTING_HR), told(nights, monday, weekend, NightMetric.RESTING_HR), "only how long the sleep is goes by the day it ends on")
    }

    @Test
    fun `with under seven nights before the same kind of day, all of them say what is usual`() {
        val sunday = LocalDate.parse("2026-12-20")
        // Three weeks back are three Saturdays and three Sundays; the Saturday before them is the seventh day off.
        assertEquals(21 to null, told(nights(sunday, 21), sunday)?.let { it.second to it.third })
        assertEquals(7 to DayKind.OFF, told(nights(sunday, 22), sunday)?.let { it.second to it.third })
        assertNull(told(nights(sunday, 6), sunday), "of six nights in all nothing is told")
        // Who works every day, or none, has only one kind of day.
        for (calendar in listOf(WorkCalendar(emptySet()), WorkCalendar(DayOfWeek.entries.toSet()))) {
            assertEquals(42 to null, told(nights(sunday), sunday, calendar)?.let { it.second to it.third })
        }
    }

    @Test
    fun `typical is the middle and one feverish night does not move the range`() {
        val calm = List(20) { Reading(it.toLong(), 56.0 + it % 5) }
        val range = assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, calm))
        assertEquals(58.0, range.typical.value)
        val fever = assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, calm + Reading(20, 95.0)))
        assertEquals(range.low, fever.low, 0.6)
        assertEquals(range.high, fever.high, 0.6)
        assertEquals(PersonalRange.Position.ABOVE, fever.position(95.0))
        assertEquals(PersonalRange.Position.WITHIN, fever.position(58.0))
    }

    @Test
    fun `identical nights still leave room for one step of the sensor`() {
        val range = assertNotNull(PersonalRange.of(NightMetric.SPO2, List(20) { Reading(it.toLong(), 97.0) }))
        assertEquals(PersonalRange.Position.WITHIN, range.position(96.0))
        assertEquals(PersonalRange.Position.BELOW, range.position(92.0))
    }

    @Test
    fun `the range of the oxygen ends at 100, however wide it is`() {
        val range = assertNotNull(PersonalRange.of(NightMetric.SPO2, List(20) { Reading(it.toLong(), 95.0 + it % 6) }))
        assertEquals(100.0, range.high)
        assertEquals(PersonalRange.Position.WITHIN, range.position(100.0))
        assertEquals(PersonalRange.Position.BELOW, range.position(range.low - 1))
        val pulse = assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, List(20) { Reading(it.toLong(), 95.0 + it % 6) }))
        assertTrue(pulse.high > 100)
    }

    @Test
    fun `a value printed like the limit is not above it`() {
        val range = assertNotNull(PersonalRange.of(NightMetric.BREATHING, Noise.breathing(Random(5), 60)))
        val limit = Math.round(range.high * 10) / 10.0
        assertEquals(PersonalRange.Position.WITHIN, range.position(limit + 0.04))
        assertEquals(PersonalRange.Position.ABOVE, range.position(limit + 0.06))
    }

    @Test
    fun `values the band writes for no reading are left out`() {
        val nights = Noise.hrv(Random(2), 20)
        val range = assertNotNull(PersonalRange.of(NightMetric.HRV, nights + Reading(20, 0.0) + Reading(21, Double.NaN)))
        assertEquals(20, range.typical.nights)
    }

    @Test
    fun `the range before a night uses only earlier nights of the same source`() {
        val old = List(30) { Reading(it.toLong(), 70.0 + it % 3, "import") }
        val new = List(20) { Reading(30L + it, 58.0 + it % 3, "band") }
        val range = assertNotNull(before(old + new, day = 49, source = "band"))
        assertEquals(19, range.typical.nights)
        assertEquals(59.0, range.typical.value, 0.1)
        assertNull(before(old + new, day = 36, source = "band"))
    }

    @Test
    fun `a whole number that isn't a night metric has the same kind of range`() {
        val nights = List(20) { Reading(it.toLong(), 8.0 + it % 5) }
        val heart = assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, nights))
        assertEquals(Math.round(heart.low).toInt()..Math.round(heart.high).toInt(), PersonalRange.wholeBefore(nights, day = 20))
        assertNull(PersonalRange.wholeBefore(nights, day = 6))
        assertNotNull(PersonalRange.wholeBefore(nights, day = 7))
    }

    @Test
    fun `for a whole number nothing is a value too, and less than nothing is not`() {
        assertEquals(0..2, PersonalRange.wholeBefore(List(14) { Reading(it.toLong(), 0.0) }, day = 14))
    }

    @Test
    fun `what isn't counted by day, such as weeks, has the same range over the values given`() {
        val nights = List(20) { Reading(it.toLong(), 8.0 + it % 5) }
        assertEquals(PersonalRange.wholeBefore(nights, day = 20), PersonalRange.wholeOf(nights.map { it.value.toInt() }))
        assertNull(PersonalRange.wholeOf(List(6) { 8 }))
        assertEquals(0..2, PersonalRange.wholeOf(List(14) { 0 }))
    }

    @Test
    fun `a whole number counts the same nights as a night metric`() {
        val restless = (90L until 97).map { Reading(it, 30.0) }
        val old = (0L until 50).map { Reading(it, 30.0) }
        val ordinary = (58L until 65).map { Reading(it, 8.0) }
        val marked = restless.map { it.day }.toSet()
        assertEquals(ordinary, PersonalRange.counted(old + ordinary + restless, day = 100, unusual = marked))
        assertEquals(6..10, PersonalRange.wholeBefore(old + ordinary + restless, day = 100, unusual = marked))
        assertNull(PersonalRange.wholeBefore(old + ordinary.drop(1) + restless, day = 100, unusual = marked))
    }

    @Test
    fun `about nine in ten later nights fall inside and the margin holds the true middle`() {
        var inside = 0
        var held = 0
        val runs = 400
        repeat(runs) {
            val nights = Noise.breathing(Random(it), 90)
            val range = assertNotNull(PersonalRange.of(NightMetric.BREATHING, nights.take(60)))
            inside += nights.drop(60).count { n -> range.position(n.value) == PersonalRange.Position.WITHIN }
            if (14.5 in range.typical.low..range.typical.high) held++
        }
        assertEquals(0.9, inside / (runs * 30.0), 0.03)
        assertTrue(held >= runs * 0.92, "margin held $held of $runs")
    }
}
