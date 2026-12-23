package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepConstancyTest {
    private val tz = -3 * 3600

    /** A sleep starting [from] minutes after local midnight of [day] (negative = the evening before). */
    private fun sleep(day: Int, from: Int, minutes: Int, nap: Boolean = false, awake: List<Span> = emptyList(), offset: Int = tz): SleepConstancy.Sleep {
        val start = day * 86_400L - offset + from * 60L
        return SleepConstancy.Sleep(start, start + minutes * 60L, offset, nap, awake)
    }

    @Test
    fun `the same hours every night score one hundred`() {
        val result = assertNotNull(SleepConstancy.of((1..15).map { sleep(it, -60, 480) }))
        assertEquals(100.0, result.samePercent.value)
        assertEquals(100.0, result.index)
        assertEquals(15, result.samePercent.nights)
        assertEquals(14, result.pairs)
    }

    @Test
    fun `an hour later every other night costs two hours of match a day`() {
        val result = assertNotNull(SleepConstancy.of((1..15).map { sleep(it, if (it % 2 == 0) 0 else 60, 480) }))
        assertEquals(100.0 * (1440 - 120) / 1440, result.samePercent.value, 1e-9)
    }

    @Test
    fun `time awake in the night and naps count as they were`() {
        val steady = (1..15).map { sleep(it, 0, 480) }
        val woke = sleep(8, 0, 480).let { it.copy(awake = listOf(Span(it.start + 3600, it.start + 3600 + 1800))) }
        val withWake = assertNotNull(SleepConstancy.of(steady.filterIndexed { i, _ -> i != 7 } + woke))
        // Thirty minutes differ from the night before and again from the night after.
        assertEquals(100.0 * (1 - 60.0 / (14 * 1440)), withWake.samePercent.value, 1e-9)
        val withNap = assertNotNull(SleepConstancy.of(steady + sleep(8, 14 * 60, 30, nap = true)))
        assertEquals(100.0 * (1 - 60.0 / (14 * 1440)), withNap.samePercent.value, 1e-9)
    }

    @Test
    fun `a night without the band is unknown and not a night awake`() {
        val result = assertNotNull(SleepConstancy.of((1..20).filter { it != 10 }.map { sleep(it, 0, 480) }))
        assertEquals(100.0, result.samePercent.value)
        assertEquals(17, result.pairs)
    }

    @Test
    fun `needs seven pairs of nights in a row`() {
        assertNull(SleepConstancy.of((1..7).map { sleep(it, 0, 480) }))
        assertNotNull(SleepConstancy.of((1..8).map { sleep(it, 0, 480) }))
        assertNull(SleepConstancy.of((1..40 step 2).map { sleep(it, 0, 480) }))
    }

    @Test
    fun `keeps local clock hours when the time zone changes`() {
        val result = assertNotNull(SleepConstancy.of((1..15).map { sleep(it, 0, 480, offset = if (it < 8) tz else 3600) }))
        assertEquals(100.0, result.samePercent.value)
    }

    @Test
    fun `sleeping at any hour scores near chance and the margin holds the long-run value`() {
        fun random(r: Random, days: Int) = (1..days).map { sleep(it, r.nextInt(-240, 240), 420) }
        val truth = assertNotNull(SleepConstancy.of(random(Random(99), 4000))).samePercent.value
        val held = (0 until 200).count {
            val e = assertNotNull(SleepConstancy.of(random(Random(it), 30))).samePercent
            truth in e.low..e.high
        }
        assertTrue(held >= 180, "margin held $held of 200")
    }
}
