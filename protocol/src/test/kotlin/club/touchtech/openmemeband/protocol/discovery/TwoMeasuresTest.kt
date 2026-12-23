package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.discovery.TwoMeasures.Kind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random
import kotlin.random.asJavaRandom

class TwoMeasuresTest {
    private val random = Random(7).asJavaRandom()

    private fun noise(days: Int, memory: Double = 0.0): Map<Long, Double> {
        var last = 0.0
        return (0L until days).associateWith { last = memory * last + random.nextGaussian(); last }
    }

    @Test
    fun `a real link is found with its direction`() {
        val steps = noise(90)
        val with = steps.mapValues { it.value + random.nextGaussian() }
        val against = steps.mapValues { -it.value + random.nextGaussian() }
        val found = TwoMeasures.compare(steps, with)
        assertEquals(Kind.TOGETHER, found.kind)
        assertEquals(90, found.days)
        assertTrue(found.whenHigh!! > found.whenLow!!)
        assertEquals(Kind.OPPOSITE, TwoMeasures.compare(steps, against).kind)
    }

    @Test
    fun `a link with the next day is only found there`() {
        val steps = noise(120)
        val next = steps.entries.associate { it.key + 1 to it.value + random.nextGaussian() * 0.5 }
        assertEquals(Kind.TOGETHER, TwoMeasures.compare(steps, next, lag = 1).kind)
        assertEquals(Kind.NONE, TwoMeasures.compare(steps, next).kind)
    }

    @Test
    fun `unrelated numbers rarely pass, even when both drift`() {
        fun rate(days: Int, memory: Double) = (1..1_000).count { TwoMeasures.compare(noise(days, memory), noise(days, memory)).kind != Kind.NONE } / 1_000.0
        assertTrue(rate(90, 0.0) < 0.02) { "plain" }
        assertTrue(rate(90, 0.7) < 0.03) { "drifting" }
        assertTrue(rate(365, 0.9) < 0.03) { "slow drift" }
    }

    @Test
    fun `too few days and a number that never changes say nothing`() {
        assertEquals(Kind.TOO_FEW, TwoMeasures.compare(noise(20), noise(90)).kind)
        assertEquals(Kind.NONE, TwoMeasures.compare(noise(60), (0L until 60).associateWith { 5.0 }).kind)
    }
}
