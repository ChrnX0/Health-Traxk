package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayRibbonTest {
    private val zone = ZoneId.of("America/Sao_Paulo")
    private val date = LocalDate.of(2026, 12, 15)
    private val midnight = date.atStartOfDay(zone).toEpochSecond()

    private fun at(hour: Int, minute: Int = 0) = midnight + hour * 3600L + minute * 60L

    /** A reading every [every] minutes of [day], resting at 60 bpm. */
    private fun readings(day: LocalDate, every: Int, hr: (Int) -> Int? = { 60 }, steps: (Int) -> Int? = { 0 }) =
        (0 until 1440 step every).map {
            DayRibbon.Reading(day.atStartOfDay(zone).toEpochSecond() + it * 60L, hr(it), steps(it), null)
        }

    private val history = (1..10L).flatMap { readings(date.minusDays(it), 10, hr = { m -> 58 + m / 10 % 5 }) }
    private val normal = DayRibbon.normal(history, emptyList(), emptyList(), zone)

    private fun build(
        rows: List<DayRibbon.Reading>,
        nights: List<DayRibbon.Night> = emptyList(),
        workouts: List<DayRibbon.Span> = emptyList(),
        normal: DayRibbon.Normal = this.normal,
    ) = DayRibbon.build(date, zone, rows, nights, workouts, normal)

    @Test
    fun `heart rate is judged against the same hour`() {
        assertEquals(0.0, normal.compare(60.0, 10, false)!!, 0.01)
        assertEquals(1.0, normal.compare(120.0, 10, false)!!, 0.0)
        assertTrue(normal.compare(55.0, 10, false)!! < -0.5)
        assertNull(normal.compare(60.0, 10, true), "no sleep in the history")
    }

    /** Sixty days of an ordinary pulse, 55 asleep and 72 awake, that wanders by 6 bpm and holds for a while. */
    private fun ordinary(seed: Int): Pair<List<DayRibbon.Reading>, List<DayRibbon.Night>> {
        val r = java.util.Random(seed.toLong())
        var x = 0.0
        val days = (0L..58L).map { date.minusDays(58 - it) }
        val rows = days.flatMap { day ->
            readings(day, 5, hr = { m ->
                x = 0.7 * x + kotlin.math.sqrt(1 - 0.49) * r.nextGaussian()
                Math.round((if (m < 420) 55 else 72) + 6 * x).toInt()
            })
        }
        return rows to days.map { d -> d.atStartOfDay(zone).toEpochSecond().let { DayRibbon.Night(it, it + 7 * 3600, false, emptyList()) } }
    }

    @Test
    fun `an ordinary day has no high heart rate`() {
        val (rows, nights) = ordinary(7)
        val days = (0L..29L).map { date.minusDays(it) }
        val told = days.sumOf { d ->
            val from = d.minusDays(28).atStartOfDay(zone).toEpochSecond()
            val usual = DayRibbon.normal(rows.filter { it.time in from until d.atStartOfDay(zone).toEpochSecond() }, nights, emptyList(), zone)
            DayRibbon.build(d, zone, rows, nights, emptyList(), usual).moments.count { it.kind == DayRibbon.MomentKind.PULSE_HIGH }
        }
        assertTrue(told <= 3, "$told in 30 ordinary days")
    }

    @Test
    fun `a pulse well above the usual is still told`() {
        val rows = readings(date, 10, hr = { m -> if (m in 600..640) 85 else 60 })
        assertEquals(1, build(rows).moments.count { it.kind == DayRibbon.MomentKind.PULSE_HIGH })
    }

    @Test
    fun `a nap is not a high heart rate`() {
        val (rows, nights) = ordinary(7)
        val nap = DayRibbon.Night(at(15), at(16), true, emptyList())
        val usual = DayRibbon.normal(rows.filter { it.time < midnight }, nights, emptyList(), zone)
        val today = rows.filter { it.time !in at(15)..at(16) } + (0..11).map { DayRibbon.Reading(at(15, it * 5), 66, 0, null) }
        val day = DayRibbon.build(date, zone, today, nights + nap, emptyList(), usual)
        assertFalse(day.moments.any { it.kind == DayRibbon.MomentKind.PULSE_HIGH && it.start < at(16) && it.end > at(15) })
        assertTrue(day.slots.filter { it.start in at(15) until at(16) }.all { it.pulse!! < 0.0 }, "calmer than awake")
    }

    @Test
    fun `too few days give no normal and no colour`() {
        val short = DayRibbon.normal(readings(date.minusDays(1), 1), emptyList(), emptyList(), zone)
        val day = build(readings(date, 10), normal = short)
        assertTrue(day.slots.all { it.read && it.pulse == null })
    }

    @Test
    fun `sparse but regular readings do not break the ribbon`() {
        assertEquals(1.0, build(readings(date, 30)).coverage, 0.05)
    }

    @Test
    fun `training every evening does not become the normal`() {
        val workouts = (1..10L).map { d -> date.minusDays(d).atStartOfDay(zone).toEpochSecond().let { DayRibbon.Span(it + 18 * 3600, it + 19 * 3600) } }
        val rows = (1..10L).flatMap { readings(date.minusDays(it), 1, hr = { m -> if (m in 1080..1140) 140 else 60 }) }
        assertEquals(1.0, DayRibbon.normal(rows, emptyList(), workouts, zone).compare(140.0, 18, false)!!)
    }

    @Test
    fun `it breaks where nothing was read, even when the band reported zero steps`() {
        val day = build(readings(date, 10, hr = { m -> if (m in 600..780) null else 60 }))
        val gap = day.moments.single { it.kind == DayRibbon.MomentKind.NO_READING }
        assertEquals(at(10), gap.start)
        assertEquals(at(13, 10), gap.end)
        assertFalse(day.slots.first { it.start == at(11) }.read)
    }

    @Test
    fun `steps without heart rate are drawn without a colour`() {
        val slot = build(readings(date, 10, hr = { m -> if (m in 600..780) null else 60 }, steps = { m -> if (m == 660) 300 else 0 }))
            .slots.first { it.start == at(11) }
        assertTrue(slot.read)
        assertNull(slot.pulse)
        assertTrue(slot.movement > 0.15)
    }

    @Test
    fun `the day starts just before the night`() {
        val night = DayRibbon.Night(at(-1), at(6), nap = false, stages = listOf(SleepSegment(at(-1), at(3), SleepStage.DEEP), SleepSegment(at(3), at(6), SleepStage.REM)))
        val day = build(readings(date.minusDays(1), 10) + readings(date, 10), listOf(night))
        assertEquals(at(-1, -20), day.start)
        assertEquals(-1.0, day.slots.first { it.start == at(1) }.depth!!)
        assertEquals(0.35, day.slots.first { it.start == at(4) }.depth!!)
        assertNull(day.slots.first { it.start == at(8) }.depth)
        // The next night, starting on this date, belongs to the next day's ribbon.
        assertEquals(at(0), build(readings(date, 10), listOf(night.copy(start = at(23), end = at(30)))).start)
    }

    @Test
    fun `a night lasts what was slept, not what was spent in bed`() {
        val night = DayRibbon.Night(at(-1), at(6), nap = false, stages = emptyList(), asleepMin = 400)
        fun minutes(n: DayRibbon.Night) = build(readings(date, 10), listOf(n)).moments.first { it.kind == DayRibbon.MomentKind.SLEEP }.minutes
        assertEquals(400, minutes(night))
        assertEquals(420, minutes(night.copy(asleepMin = null)))
    }

    @Test
    fun `a walk and a workout are listed apart`() {
        val rows = readings(date, 1, hr = { m -> if (m in 1080..1139 || m in 480..499 || m in 900..929) 110 else 60 }, steps = { m -> if (m in 480..499) 100 else 0 })
        val day = build(rows, workouts = listOf(DayRibbon.Span(at(18), at(19))))
        assertEquals(
            listOf(DayRibbon.MomentKind.WALK, DayRibbon.MomentKind.PULSE_HIGH, DayRibbon.MomentKind.WORKOUT),
            day.moments.map { it.kind },
        )
        assertEquals(2000, day.moments.first().steps)
    }

    @Test
    fun `a day when the clocks change keeps its real length`() {
        val rome = ZoneId.of("Europe/Rome")
        val short = DayRibbon.bounds(LocalDate.of(2026, 3, 29), emptyList(), rome)
        assertEquals(23 * 3600L, short.end - short.start)
    }

    @Test
    fun `questions have the answer in the data`() {
        val rows = readings(date, 10, hr = { m -> if (m in 840..899) 100 else 60 }, steps = { m -> if (m in 480..539) 700 else 0 })
        val questions = RibbonTrial.questions(build(rows), zone)
        assertEquals(RibbonTrial.Part.MORNING.ordinal, questions.first { it.topic == RibbonTrial.Topic.MOST_STEPS }.answer)
        assertEquals(RibbonTrial.Part.AFTERNOON.ordinal, questions.first { it.topic == RibbonTrial.Topic.HIGHEST_PULSE }.answer)
        assertEquals(0, questions.first { it.topic == RibbonTrial.Topic.LONG_GAP }.answer)
    }

    @Test
    fun `a close call is not asked`() {
        val rows = readings(date, 10, steps = { m -> if (m in 480..539 || m in 840..899) 700 else 0 })
        assertNull(RibbonTrial.questions(build(rows), zone).firstOrNull { it.topic == RibbonTrial.Topic.MOST_STEPS })
    }

    @Test
    fun `each day comes up once and the formats are even`() {
        val days = (0..13L).map { build(readings(date, 10)).copy(date = date.minusDays(it)) }
        val rounds = RibbonTrial.rounds(days, zone, Random(1))
        assertEquals(days.map { it.date }.toSet(), rounds.map { it.day.date }.toSet())
        assertEquals(7, rounds.count { it.format == RibbonTrial.Format.RIBBON })
        assertNotNull(rounds.first().questions.firstOrNull())
        assertTrue(RibbonTrial.rounds(listOf(build(emptyList())), zone, Random(1)).isEmpty())
    }

    @Test
    fun `one lucky answer does not decide`() {
        fun score(right: Int) = RibbonTrial.Score(right, 20)
        assertEquals(RibbonTrial.Verdict.TIE, RibbonTrial.verdict(score(15), score(14)))
        assertEquals(RibbonTrial.Verdict.RIBBON, RibbonTrial.verdict(score(17), score(14)))
        assertEquals(RibbonTrial.Verdict.LIST, RibbonTrial.verdict(score(10), score(14)))
        assertEquals(RibbonTrial.Verdict.TOO_FEW, RibbonTrial.verdict(RibbonTrial.Score(3, 3), score(14)))
    }
}
