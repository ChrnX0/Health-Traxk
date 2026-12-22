package club.touchtech.openmemeband.protocol.discovery

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NightSignatureTest {
    private fun nights(r: Random, count: Int, tags: (Int) -> Set<String>?): List<NightSignature.Night> {
        val rest = Noise.resting(r, count)
        val hrv = Noise.hrv(r, count)
        val sleep = Noise.sleep(r, count)
        return List(count) { i ->
            NightSignature.Night(
                i.toLong(),
                mapOf(NightMetric.RESTING_HR to rest[i].value, NightMetric.HRV to hrv[i].value, NightMetric.SLEEP_MINUTES to sleep[i].value),
                tags(i),
            )
        }
    }

    private fun NightSignature.Night.afterWine() = copy(
        values = mapOf(
            NightMetric.RESTING_HR to values.getValue(NightMetric.RESTING_HR) + 10,
            NightMetric.HRV to values.getValue(NightMetric.HRV) * 0.5,
            NightMetric.SLEEP_MINUTES to values.getValue(NightMetric.SLEEP_MINUTES) - 60,
        ),
    )

    @Test
    fun `tags scattered at random never stand out`() {
        Noise.assertSilent { r ->
            val all = nights(r, 90) { listOf("wine", "coffee", "stress", "late", "sport").filter { r.nextInt(4) == 0 }.toSet() }
            assertNotNull(NightSignature.of(all.last(), all)).tags.any { it.standsOut }
        }
    }

    @Test
    fun `a night like the ones after wine points to wine`() {
        val found = (0 until 100).count { seed ->
            val r = Random(seed)
            val all = nights(r, 90) { if (it % 9 == 0) setOf("wine") else if (it % 2 == 0) setOf("coffee") else emptySet() }
                .map { if ("wine" in it.tags!!) it.afterWine() else it }
            val tonight = nights(r, 1) { null }.single().afterWine().copy(day = 90)
            assertNotNull(NightSignature.of(tonight, all + tonight)).tags.filter { it.standsOut }.map { it.tag } == listOf("wine")
        }
        assertTrue(found >= 95, "found $found of 100")
    }

    @Test
    fun `the closest nights come first and never the night itself`() {
        val all = nights(Random(1), 60) { emptySet() }
        val twin = all[10].copy(day = 60)
        val result = assertNotNull(NightSignature.of(twin, all + twin))
        assertEquals(10L, result.similar.first().day)
        assertEquals(0.0, result.similar.first().distance)
        assertTrue(result.similar.none { it.day == 60L })
        assertEquals(result.similar.sortedBy { it.distance }, result.similar)
        assertEquals(60, result.nights)
    }

    @Test
    fun `keeps quiet about a tag with fewer than five nights`() {
        val all = nights(Random(2), 60) { if (it < 4) setOf("rare") else if (it < 10) setOf("known") else emptySet() }
        assertEquals(listOf("known"), assertNotNull(NightSignature.of(all.last(), all)).tags.map { it.tag })
    }

    @Test
    fun `a night without a diary is unknown and not a night without the tag`() {
        val all = nights(Random(3), 60) { if (it < 30) null else if (it % 3 == 0) setOf("wine") else emptySet() }
        val tag = assertNotNull(NightSignature.of(all.first(), all)).tags.single()
        assertEquals(30, tag.usualNights)
        assertEquals(100.0 / 3, tag.usualPercent, 1e-9)
    }

    @Test
    fun `shares come with a margin and the nights behind them`() {
        val all = nights(Random(4), 60) { if (it % 3 == 0) setOf("wine") else emptySet() }
        val tag = assertNotNull(NightSignature.of(all.last(), all)).tags.single()
        assertEquals(NightSignature.NEIGHBOURS, tag.percent.nights)
        assertTrue(tag.percent.low <= tag.percent.value && tag.percent.value <= tag.percent.high)
    }

    @Test
    fun `says nothing without enough nights or enough readings that night`() {
        val all = nights(Random(5), 60) { emptySet() }
        assertNull(NightSignature.of(all.last(), all.take(19)))
        assertNull(NightSignature.of(all.last().copy(values = mapOf(NightMetric.HRV to 40.0)), all))
    }
}
