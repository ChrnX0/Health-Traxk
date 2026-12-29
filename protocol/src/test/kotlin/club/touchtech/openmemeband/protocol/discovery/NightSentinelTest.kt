package club.touchtech.openmemeband.protocol.discovery

import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NightSentinelTest {
    private fun quiet(random: Random, nights: Int, carry: Double = 0.0) = mapOf(
        NightMetric.RESTING_HR to Noise.resting(random, nights, carry),
        NightMetric.HRV to Noise.hrv(random, nights, carry),
        NightMetric.BREATHING to Noise.breathing(random, nights, carry),
    )

    /** The same, but their signals go along with one another as those of 33 real people do (docs/motor-de-descobertas.md). */
    private fun ordinary(random: Random, nights: Int, carry: Double): Map<NightMetric, List<Reading>> {
        val (a, b, c) = List(3) { Noise.series(random, nights, carry) }
        return mapOf(
            NightMetric.RESTING_HR to List(nights) { Reading(it.toLong(), (58 + 2.5 * a[it]).roundToInt().toDouble()) },
            NightMetric.HRV to List(nights) { Reading(it.toLong(), 45 * exp(-0.18 * (0.7 * a[it] + 0.714 * b[it]))) },
            NightMetric.BREATHING to List(nights) { Reading(it.toLong(), 14.5 + 0.6 * (0.45 * a[it] - 0.091 * b[it] + 0.888 * c[it])) },
        )
    }

    /** With the night of [day] added, each signal as many spreads from the nights before it as [strained] says, towards strain. */
    private fun Map<NightMetric, List<Reading>>.then(day: Long, vararg strained: Pair<NightMetric, Double>) = this + strained.map { (metric, spreads) ->
        val nights = getValue(metric)
        val range = PersonalRange.of(metric, nights.filter { it.day in day - 60 until day })!!
        // How far off something is goes in a straight line with how much there is of it, so two of them tell any other.
        val (one, two) = listOf(1.0, 2.0).map { range.deviation(metric.unscaled(it)) }
        metric to nights + Reading(day, metric.unscaled(1 + (metric.strain * spreads - one) / (two - one)))
    }

    private fun heart(spreads: Double) = arrayOf(NightMetric.RESTING_HR to spreads, NightMetric.HRV to spreads)

    /** The same nights with a body fighting something from [from] to [to]. */
    private fun Map<NightMetric, List<Reading>>.ill(from: Long, to: Long) = mapValues { (metric, nights) ->
        nights.map {
            if (it.day !in from..to) return@map it
            when (metric) {
                NightMetric.RESTING_HR -> it.copy(value = it.value + 9)
                NightMetric.HRV -> it.copy(value = it.value * 0.55)
                else -> it.copy(value = it.value + 2.2)
            }
        }
    }

    private fun alert(days: LongRange) = NightSentinel.Alert(days.map { NightSentinel.Night(it, 4.0, emptyList()) }, days.first)

    /** Something is always told in the end, however little there is to tell: what counts is how often. */
    @Test
    fun `nights with nothing to find in them are told at most twice a year`() {
        fun aYear(nights: (Random) -> Map<NightMetric, List<Reading>>): Double {
            val years = (0 until 100).map { NightSentinel.replay(nights(Random(it))) }
            return 365.0 * years.sumOf { it.alerts.size } / years.sumOf { it.checked }
        }
        for (carry in listOf(0.0, 0.3)) {
            val told = mapOf(
                "all three" to aYear { ordinary(it, 365, carry) },
                "pulse and HRV" to aYear { ordinary(it, 365, carry) - NightMetric.BREATHING },
                "each its own way" to aYear { quiet(it, 365, carry) },
            )
            assertTrue(told.values.all { it <= 2 }, "with a carry of $carry: $told")
        }
    }

    /** Of a few nights nobody knows how far apart they usually are, and a common one looks far off. */
    @Test
    fun `a night is judged once there are two weeks before it`() {
        fun told(day: Long) = NightSentinel.replay(quiet(Random(2), day.toInt() + 1).ill(day, day)).alerts.map { it.from }
        assertEquals(emptyList(), told(13))
        assertEquals(listOf(14L), told(14))
    }

    private val withOxygen = quiet(Random(1), 60) + (NightMetric.SPO2 to List(60) { Reading(it.toLong(), 95.0 + it % 3) })

    @Test
    fun `signals that usually go together prove less than those that go their own ways`() {
        fun told(vararg strained: Pair<NightMetric, Double>) = NightSentinel.replay(withOxygen.then(61, *strained)).alerts.size
        assertEquals(0, told(*heart(2.6)))
        assertEquals(1, told(NightMetric.RESTING_HR to 2.6, NightMetric.SPO2 to 2.6))
    }

    /** How much they do is what the nights of 33 people showed: 0.69, 0.44 and 0.26, and oxygen with none of them. */
    @Test
    fun `each pair of signals counts for as much as it did in real nights`() {
        val (pulse, hrv, breaths, oxygen) = listOf(NightMetric.RESTING_HR, NightMetric.HRV, NightMetric.BREATHING, NightMetric.SPO2)
        for ((pair, along) in mapOf((pulse to hrv) to 0.69, (pulse to breaths) to 0.44, (hrv to breaths) to 0.26, (pulse to oxygen) to 0.0, (hrv to oxygen) to 0.0, (breaths to oxygen) to 0.0)) {
            val night = NightSentinel.replay(withOxygen.then(61, pair.first to 3.0, pair.second to 3.0)).alerts.single().worst
            assertEquals(6 / sqrt(2 + 2 * along), night.strain, 0.03, "$pair")
        }
    }

    @Test
    fun `a night names what moved, the furthest first, and not what hardly did`() {
        val night = NightSentinel.replay(withOxygen.then(61, NightMetric.RESTING_HR to 3.0, NightMetric.HRV to 5.0, NightMetric.BREATHING to 0.8, NightMetric.SPO2 to 4.0)).alerts.single().worst
        assertEquals(listOf(NightMetric.HRV, NightMetric.SPO2, NightMetric.RESTING_HR), night.signals.map { it.metric })
    }

    /** It is told beside the others, but a short night says why the body was under strain, not that it was. */
    @Test
    fun `the time asleep is no signal`() {
        val nights = quiet(Random(1), 60).then(61, *heart(3.0))
        val asleep = NightMetric.SLEEP_MINUTES to List(62) { Reading(it.toLong(), if (it == 61) 120.0 else 440.0 + it % 5 * 10) }
        assertEquals(NightSentinel.replay(nights), NightSentinel.replay(nights + asleep))
        assertEquals(0, NightSentinel.replay(mapOf(NightMetric.HRV to nights.getValue(NightMetric.HRV), asleep)).checked)
    }

    /** A body that is off for two nights in a row is as rare as one night that is further off. */
    @Test
    fun `two nights in a row that each fall short are told on the second`() {
        val first = quiet(Random(1), 60).then(61, *heart(2.4))
        assertEquals(emptyList(), NightSentinel.replay(first).alerts)
        val alert = NightSentinel.replay(first.then(62, *heart(2.4))).alerts.single()
        assertEquals(listOf(61L, 62L) to 62L, alert.nights.map { it.day } to alert.told)
        assertEquals(emptyList(), NightSentinel.replay(first.then(63, *heart(2.4))).alerts, "nobody knows of the night between them")
        // The second goes along with the first in any case, so twice a little proves less than it seems.
        assertEquals(emptyList(), NightSentinel.replay(quiet(Random(1), 60).then(61, *heart(2.1)).then(62, *heart(2.1))).alerts)
    }

    @Test
    fun `a stretch is told once, on the first morning that can, with what that night was like`() {
        val nights = quiet(Random(1), 60).then(61, *heart(2.4)).then(62, *heart(2.3)).then(63, *heart(3.5)).then(64, *heart(2.0)).then(65, *heart(1.7))
        val told = (60L..65L).associateWith { day -> NightSentinel.morning(NightSentinel.replay(nights.mapValues { (_, v) -> v.filter { it.day <= day } }), day) }
        val (day, morning) = told.entries.single { it.value != null }
        assertEquals(listOf(62L, 62L), listOf(day, morning!!.nights.last().day))
        assertEquals(listOf(2.3, 2.3), morning.nights.last().signals.map { (it.deviations * 10).roundToInt() / 10.0 })
        val alert = NightSentinel.replay(nights).alerts.single()
        assertEquals((61L..64L).toList(), alert.nights.map { it.day })
        assertEquals(listOf(61L, 64L, 62L, 63L), listOf(alert.from, alert.to, alert.told, alert.worst.day))
    }

    /** It is asked for after every sync, and years of nights take long to read. */
    @Test
    fun `the last three months tell the same of a morning as the whole history`() {
        for (seed in 0 until 20) {
            val all = ordinary(Random(seed), 200, carry = 0.3).ill(120, 122)
            for (today in 115L..145L) {
                fun told(from: Long) = NightSentinel.morning(NightSentinel.replay(all.mapValues { (_, v) -> v.filter { it.day in from..today } }), today)
                assertEquals(told(0), told(today - NightSentinel.MORNING_DAYS), "seed $seed, morning $today")
            }
        }
    }

    @Test
    fun `finds an illness and tells which signals moved`() {
        val found = (0 until 100).count { seed ->
            val result = NightSentinel.replay(quiet(Random(seed), 90).ill(60, 62))
            result.alerts.any { it.from in 60L..62L && it.worst.signals.size >= 2 }
        }
        assertTrue(found >= 95, "found $found of 100")
    }

    @Test
    fun `an illness the user told about does not hide the next one`() {
        fun found(unusual: Set<Long>) = (0 until 100).count { seed ->
            val nights = quiet(Random(seed), 90).ill(40, 52).ill(70, 72)
            NightSentinel.replay(nights, unusual = unusual).alerts.any { it.from in 70L..72L }
        }
        val told = found((40L..52L).toSet())
        val untold = found(emptySet())
        assertTrue(told >= 90 && untold <= 20, "found $told of 100 when told, $untold when not")
    }

    @Test
    fun `the numbers it tells are the ones every screen has for that morning`() {
        // A better body for the last seven weeks, but for some days that were marked: those and the older nights would pull the usual up.
        val marked = (50L..64L).toSet()
        val nights = quiet(Random(8), 90)
            .mapValues { (m, v) -> v.map { if (m == NightMetric.RESTING_HR && (it.day < 32 || it.day in marked)) it.copy(value = it.value + 6) else it } }.ill(80, 80)
        val pulse = nights.getValue(NightMetric.RESTING_HR)
        val signal = NightSentinel.replay(nights, marked).alerts.last().worst.signals.first { it.metric == NightMetric.RESTING_HR }
        assertEquals(PersonalRange.before(NightMetric.RESTING_HR, pulse, 80, unusual = marked)?.typical, signal.usual)
        assertEquals(pulse.first { it.day == 80L }.value, signal.value)
    }

    @Test
    fun `a reading of zero is none`() {
        val nights = quiet(Random(6), 80)
        fun with(change: (List<Reading>) -> List<Reading>) = NightSentinel.replay(nights + (NightMetric.HRV to change(nights.getValue(NightMetric.HRV))))
        assertEquals(with { hrv -> hrv.filter { it.day != 70L } }, with { hrv -> hrv.map { if (it.day == 70L) it.copy(value = 0.0) else it } })
    }

    @Test
    fun `nights in a row are one alert`() {
        val alerts = NightSentinel.replay(quiet(Random(3), 90).ill(60, 62)).alerts
        assertEquals(listOf(60L to 62L), alerts.map { it.from to it.to })
    }

    /** The bar rose with the number of nights, so what was told on one morning was gone from the list some months later. */
    @Test
    fun `later nights do not change what an earlier night would have said`() {
        for (seed in 0 until 100) {
            val all = quiet(Random(seed), 365).ill(30, 31)
            val then = all.mapValues { (_, v) -> v.filter { it.day <= 40 } }
            val (at40, later) = listOf(then, all).map { nights -> NightSentinel.replay(nights).alerts.filter { it.to < 40 } }
            assertEquals(at40, later, "with seed $seed")
        }
    }

    @Test
    fun `getting better than usual is no alarm`() {
        val better = quiet(Random(5), 90).mapValues { (m, v) ->
            v.map { if (it.day != 70L) it else it.copy(value = if (m == NightMetric.HRV) it.value * 2 else it.value * 0.7) }
        }
        assertEquals(emptyList(), NightSentinel.replay(better).alerts)
    }

    @Test
    fun `counts what it could and could not check`() {
        val all = quiet(Random(6), 80)
        val result = NightSentinel.replay(all + (NightMetric.HRV to all.getValue(NightMetric.HRV).take(20)) + (NightMetric.BREATHING to emptyList()))
        assertEquals(80, result.nights)
        assertEquals(20 - NightSentinel.MIN_BEFORE, result.checked)
        assertEquals(mapOf(NightMetric.RESTING_HR to 80, NightMetric.HRV to 20, NightMetric.BREATHING to 0), result.coverage)
    }

    @Test
    fun `a change of source is not an illness`() {
        val all = quiet(Random(7), 120).mapValues { (m, v) ->
            v.map { if (it.day < 60) it.copy(source = "import") else it.copy(source = "band", value = if (m == NightMetric.HRV) it.value * 0.5 else it.value * 1.2) }
        }
        assertEquals(emptyList(), NightSentinel.replay(all).alerts)
        assertEquals(listOf(100L), NightSentinel.replay(all.ill(100, 102)).alerts.map { it.from })
    }

    @Test
    fun `sums up the user's answers with a margin`() {
        val alerts = List(5) { alert(it * 10L..it * 10L) }
        val answers = mapOf(0L to true, 10L to true, 20L to true, 30L to false)
        val share = NightSentinel.justified(alerts, answers)!!
        assertEquals(75.0, share.value)
        assertEquals(4, share.nights)
        assertTrue(share.low in 25.0..35.0 && share.high in 94.0..97.0, "$share")
        assertEquals(null, NightSentinel.justified(alerts, emptyMap()))
    }

    @Test
    fun `an alert on a day that the user marked had a reason, whatever was answered before`() {
        val alerts = listOf(10L..12L, 20L..20L, 30L..31L).map(::alert)
        val answers = mapOf(10L to false, 20L to false)
        assertEquals(mapOf(10L to true, 20L to false, 30L to true), NightSentinel.reasons(alerts, answers, unusual = setOf(12L, 25L, 31L)))
    }
}
