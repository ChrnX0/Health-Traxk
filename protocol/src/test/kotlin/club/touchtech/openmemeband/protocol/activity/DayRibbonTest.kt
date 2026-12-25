package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.MissingReadings.Stretch
import club.touchtech.openmemeband.protocol.activity.MissingReadings.Why
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        missing: List<Stretch> = emptyList(),
    ) = DayRibbon.build(date, zone, rows, nights, workouts, normal, missing)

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
    fun `the days of a fever don't become the normal, nor does the evening its first night began on`() {
        val rows = (1..20L).flatMap { d -> readings(date.minusDays(d), 10, hr = { m -> (if (m in 420 until 1380) 72 else 55) + if (d <= 12 || d == 13L && m >= 1380) 20 else 0 }) }
        val nights = (1..20L).map { d -> date.minusDays(d).atStartOfDay(zone).toEpochSecond().let { DayRibbon.Night(it - 3600, it + 7 * 3600, false, emptyList()) } }
        fun usual(marked: LongRange?) = DayRibbon.normal(rows, nights, emptyList(), zone, (marked ?: LongRange.EMPTY).map { date.minusDays(it).toEpochDay() }.toSet())
        assertEquals(listOf(-1.0, -1.0), listOf(usual(null).compare(72.0, 15, false), usual(null).compare(55.0, 3, true)))
        assertEquals(listOf(0.0, 0.0), listOf(usual(1L..12).compare(72.0, 15, false), usual(1L..12).compare(55.0, 3, true)))
    }

    /** The normal said the plain way: every reading looked up among the workouts and naps, and every ten minutes with a list of their own. */
    private fun plainly(
        history: List<DayRibbon.Reading>, nights: List<DayRibbon.Night>, workouts: List<DayRibbon.Span>, zone: ZoneId, unusual: Set<LocalDate>,
    ): (Int, Boolean) -> Pair<Double, Double>? {
        class Sample(val hour: Int, val day: LocalDate, val hr: Double, val asleep: Boolean)
        val left = workouts + nights.filter { it.nap }.map { DayRibbon.Span(it.start, it.end) }
        fun local(time: Long) = java.time.Instant.ofEpochSecond(time).atZone(zone)
        val all = history.filter { r -> (r.hr ?: 0) > 0 && left.none { r.time in it.start..it.end } }.groupBy { it.time / 600 }.map { (slot, rows) ->
            val time = slot * 600 + 300
            val night = nights.firstOrNull { !it.nap && it.start <= time && it.end > time }
            Sample(local(time).hour, local(night?.end ?: time).toLocalDate(), DayRibbon.median(rows.map { it.hr!!.toDouble() }), night != null)
        }
        val days = all.map { it.day }.toSet()
        val samples = if (days.size >= 28 && (days - unusual).size < 7) all else all.filter { it.day !in unusual }
        fun stat(rows: List<Sample>): Pair<Double, Double>? {
            if (rows.map { it.day }.toSet().size < 5 || rows.size < 20) return null
            val median = DayRibbon.median(rows.map { it.hr })
            return median to maxOf(4.0, 1.4826 * DayRibbon.median(rows.map { kotlin.math.abs(it.hr - median) }))
        }
        return { hour, asleep ->
            val state = samples.filter { it.asleep == asleep }
            stat(state.filter { it.hour in listOf((hour + 23) % 24, hour, (hour + 1) % 24) }) ?: stat(state)
        }
    }

    @Test
    fun `the normal of any weeks is that of each reading looked at on its own`() {
        val zones = listOf("America/Sao_Paulo", "America/New_York", "Asia/Kathmandu", "Australia/Lord_Howe").map(ZoneId::of)
        for (seed in 1..40) {
            val r = Random(seed)
            val zone = zones[seed % zones.size]
            // The clocks change in New York and on Lord Howe in these weeks.
            val first = LocalDate.of(2026, 10, 1).plusDays(r.nextLong(20))
            val days = List(r.nextInt(3, 30)) { first.plusDays(it.toLong()) }.filter { r.nextInt(8) > 0 }
            fun of(day: LocalDate, minute: Int) = day.atStartOfDay(zone).toEpochSecond() + minute * 60L
            val every = listOf(1, 5, 10, 30)[r.nextInt(4)]
            val rows = days.flatMap { day ->
                readings(day, every, hr = { if (r.nextInt(12) == 0) null else if (r.nextInt(30) == 0) 0 else r.nextInt(48, 150) })
                    .map { it.copy(time = it.time - day.atStartOfDay(this.zone).toEpochSecond() + of(day, 0) + r.nextInt(60)) }
            }
            val nights = days.filter { r.nextInt(6) > 0 }.map { DayRibbon.Night(of(it, r.nextInt(-90, 60)), of(it, r.nextInt(300, 520)), false, emptyList()) } +
                days.filter { r.nextInt(4) == 0 }.map { d -> of(d, r.nextInt(780, 900)).let { DayRibbon.Night(it, it + r.nextInt(20, 90) * 60, true, emptyList()) } }
            // Two at once, and one inside another, as a phone and a band recording the same.
            val workouts = days.flatMap { d -> List(r.nextInt(3)) { of(d, r.nextInt(500, 1300)).let { DayRibbon.Span(it, it + r.nextInt(5, 120) * 60) } } }
            // None, some or nearly all of the days marked as unusual.
            val unusual = days.filter { r.nextInt(12) < listOf(0, 3, 11)[seed % 3] }.toSet()
            val expected = plainly(rows, nights, workouts, zone, unusual)
            for (given in listOf(rows, rows.shuffled(r))) {
                val normal = DayRibbon.normal(given, nights.shuffled(r), workouts, zone, unusual.map { it.toEpochDay() }.toSet())
                for (hour in 0..23) for (asleep in listOf(true, false)) {
                    val usual = expected(hour, asleep)
                    for (hr in listOf(50.0, 71.5, 90.0)) {
                        assertEquals(usual?.let { (median, spread) -> ((hr - median) / (2 * spread)).coerceIn(-1.0, 1.0) }, normal.compare(hr, hour, asleep), "seed $seed, $hour h, asleep $asleep")
                    }
                }
            }
        }
    }

    @Test
    fun `it breaks where nothing was read, even when the band reported zero steps`() {
        val day = build(readings(date, 10, hr = { m -> if (m in 600..780) null else 60 }))
        val gap = day.moments.single { it.kind == DayRibbon.MomentKind.NO_READING }
        assertEquals(at(10), gap.start)
        assertEquals(at(13, 10), gap.end)
        assertFalse(day.slots.first { it.start == at(11) }.read)
    }

    private fun gaps(day: DayRibbon.Day) = day.moments.filter { it.kind == DayRibbon.MomentKind.NO_READING }

    @Test
    fun `a break says why, and when to the second, where a band noted it`() {
        val rows = readings(date, 10, hr = { m -> if (m in 600..780) null else 60 })
        val charging = Stretch(at(10) + 40, at(13, 2), Why.CHARGING, BandUse.Charge(at(10, 5), at(11), 20, 100, full = true))
        assertEquals(listOf(DayRibbon.Moment(DayRibbon.MomentKind.NO_READING, at(10) + 40, at(13, 2), missing = charging)), gaps(build(rows, missing = listOf(charging))))
        // From one day to the next, only what is in this one.
        val since = Stretch(at(-30), at(6), Why.TURNED_OFF)
        val late = build(readings(date, 10, hr = { m -> if (m < 360) null else 60 }), missing = listOf(since))
        assertEquals(listOf(DayRibbon.Moment(DayRibbon.MomentKind.NO_READING, at(0), at(6), missing = since)), gaps(late))
    }

    @Test
    fun `a short break is told only where it is known why`() {
        val rows = readings(date, 10, hr = { m -> if (m in 600..649) null else 60 })
        assertEquals(emptyList(), gaps(build(rows)))
        val off = Stretch(at(10, 1), at(10, 49), Why.OFF_WRIST)
        assertEquals(listOf(off), gaps(build(rows, missing = listOf(off))).map { it.missing })
        // Off for a moment, the ribbon goes on over it.
        val moment = Stretch(at(16), at(16, 12), Why.OFF_WRIST)
        assertEquals(listOf(off), gaps(build(rows, missing = listOf(off, moment))).map { it.missing })
    }

    @Test
    fun `what no band explains of a break is still told`() {
        val rows = readings(date, 10, hr = { m -> if (m in 600..959) null else 60 })
        val off = Stretch(at(11, 30), at(12), Why.OFF_WRIST)
        val dark = Stretch(at(12), at(14, 30), Why.BATTERY_EMPTY)
        assertEquals(
            listOf(at(10) to at(11, 30), at(11, 30) to at(12), at(12) to at(14, 30), at(14, 30) to at(16)),
            gaps(build(rows, missing = listOf(off, dark))).map { it.start to it.end },
        )
        // Less than an hour of it is nothing to ask about.
        val most = Stretch(at(10, 40), at(15, 20), Why.BATTERY_EMPTY)
        assertEquals(listOf<Stretch?>(most), gaps(build(rows, missing = listOf(most))).map { it.missing })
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
}
