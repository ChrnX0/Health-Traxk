package club.touchtech.openmemeband.protocol.discovery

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

    @Test
    fun `noise stays silent whatever the length of the history`() {
        for (nights in listOf(60, 120, 365)) Noise.assertSilent { NightSentinel.replay(quiet(it, nights)).alerts.isNotEmpty() }
    }

    @Test
    fun `noise that carries over from night to night stays silent too`() {
        Noise.assertSilent { NightSentinel.replay(quiet(it, 120, carry = 0.3)).alerts.isNotEmpty() }
    }

    @Test
    fun `noise with only two signals moving together stays silent`() {
        for (nights in listOf(40, 120, 365)) Noise.assertSilent { r ->
            val z = Noise.series(r, nights)
            val own = Noise.series(r, nights)
            NightSentinel.replay(
                mapOf(
                    NightMetric.RESTING_HR to z.mapIndexed { i, v -> Reading(i.toLong(), 58 + 2.5 * v) },
                    NightMetric.HRV to z.mapIndexed { i, v -> Reading(i.toLong(), 45 * kotlin.math.exp(-0.18 * (0.7 * v + 0.714 * own[i]))) },
                ),
            ).alerts.isNotEmpty()
        }
    }

    @Test
    fun `finds an illness and tells which signals moved`() {
        val found = (0 until 100).count { seed ->
            val result = NightSentinel.replay(quiet(Random(seed), 90).ill(60, 62))
            result.alerts.any { it.from in 60L..62L && it.signals.size >= 2 }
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
    fun `the usual it tells is the one every screen has for that morning`() {
        // A better body for the last seven weeks: the older nights would pull the usual up.
        val nights = quiet(Random(8), 90).mapValues { (m, v) -> v.map { if (m == NightMetric.RESTING_HR && it.day < 32) it.copy(value = it.value + 6) else it } }.ill(80, 80)
        val signal = NightSentinel.replay(nights).alerts.last().signals.first { it.metric == NightMetric.RESTING_HR }
        assertEquals(PersonalRange.before(NightMetric.RESTING_HR, nights.getValue(NightMetric.RESTING_HR), 80)?.typical, signal.usual)
    }

    @Test
    fun `nights in a row are one alert`() {
        val alerts = NightSentinel.replay(quiet(Random(3), 90).ill(60, 62)).alerts
        assertEquals(1, alerts.size)
        assertEquals(60L, alerts.single().from)
        assertEquals(62L, alerts.single().to)
    }

    @Test
    fun `later nights do not change what an earlier night would have said`() {
        val all = quiet(Random(4), 120).ill(60, 61)
        val until = all.mapValues { (_, v) -> v.filter { it.day <= 70 } }
        val limit = 5.0
        assertEquals(
            NightSentinel.replay(until, limit).alerts,
            NightSentinel.replay(all, limit).alerts.filter { it.from <= 70 },
        )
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
        assertEquals(20 - PersonalRange.MIN_NIGHTS, result.checked)
        assertEquals(mapOf(NightMetric.RESTING_HR to 80, NightMetric.HRV to 20, NightMetric.BREATHING to 0), result.coverage)
    }

    @Test
    fun `a change of source is not an illness`() {
        val all = quiet(Random(7), 120).mapValues { (m, v) ->
            v.map { if (it.day < 60) it.copy(source = "import") else it.copy(source = "band", value = if (m == NightMetric.HRV) it.value * 0.5 else it.value * 1.2) }
        }
        assertEquals(emptyList(), NightSentinel.replay(all).alerts)
    }

    @Test
    fun `sums up the user's answers with a margin`() {
        val alerts = List(5) { NightSentinel.Alert(it * 10L, it * 10L, 6.0, emptyList()) }
        val answers = mapOf(0L to true, 10L to true, 20L to true, 30L to false)
        val share = NightSentinel.justified(alerts, answers)!!
        assertEquals(75.0, share.value)
        assertEquals(4, share.nights)
        assertTrue(share.low in 25.0..35.0 && share.high in 94.0..97.0, "$share")
        assertEquals(null, NightSentinel.justified(alerts, emptyMap()))
    }

    @Test
    fun `an alert on a day that the user marked had a reason, whatever was answered before`() {
        val alerts = listOf(10L to 12L, 20L to 20L, 30L to 31L).map { (from, to) -> NightSentinel.Alert(from, to, 4.0, emptyList()) }
        val answers = mapOf(10L to false, 20L to false)
        assertEquals(mapOf(10L to true, 20L to false, 30L to true), NightSentinel.reasons(alerts, answers, unusual = setOf(12L, 25L, 31L)))
    }

    @Test
    fun `a morning warning waits for enough nights and for the user's answers`() {
        val cold = NightSentinel.Alert(200, 200, 6.0, emptyList())
        val old = NightSentinel.Alert(120, 121, 6.0, emptyList())
        val result = NightSentinel.Result(listOf(old, cold), 4.0, 150, 100, emptyMap())
        assertEquals(cold, NightSentinel.morning(result, mapOf(120L to true), 200))
        assertEquals(null, NightSentinel.morning(result, emptyMap(), 200), "the older one is unanswered")
        assertEquals(null, NightSentinel.morning(result, mapOf(120L to false), 200), "the older one had no reason")
        assertEquals(null, NightSentinel.morning(result, mapOf(120L to true), 201), "already warned about")
        assertEquals(null, NightSentinel.morning(result.copy(checked = 59), mapOf(120L to true), 200))
        assertEquals(NightSentinel.Live.READY, NightSentinel.live(result.copy(alerts = emptyList()), emptyMap()))
    }
}
