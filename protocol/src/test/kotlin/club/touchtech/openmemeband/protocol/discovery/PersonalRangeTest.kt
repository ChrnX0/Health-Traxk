package club.touchtech.openmemeband.protocol.discovery

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PersonalRangeTest {
    @Test
    fun `stays silent below fourteen nights and says how many went in`() {
        val nights = Noise.resting(Random(1), 14)
        assertNull(PersonalRange.of(NightMetric.RESTING_HR, nights.take(13)))
        assertEquals(14, assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, nights)).typical.nights)
    }

    @Test
    fun `typical is the median and one feverish night does not move the range`() {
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
        val range = assertNotNull(PersonalRange.before(NightMetric.RESTING_HR, old + new, day = 49, source = "band"))
        assertEquals(19, range.typical.nights)
        assertEquals(59.0, range.typical.value)
        assertNull(PersonalRange.before(NightMetric.RESTING_HR, old + new, day = 35, source = "band"))
    }

    @Test
    fun `a whole number that isn't a night metric has the same kind of range`() {
        val nights = List(20) { 8.0 + it % 5 }
        val heart = assertNotNull(PersonalRange.of(NightMetric.RESTING_HR, nights.mapIndexed { i, n -> Reading(i.toLong(), n) }))
        assertEquals(Math.round(heart.low).toInt()..Math.round(heart.high).toInt(), PersonalRange.ofWhole(nights))
        assertNull(PersonalRange.ofWhole(nights.take(13)))
        assertNotNull(PersonalRange.ofWhole(nights.take(14)))
    }

    @Test
    fun `for a whole number nothing is a value too, and less than nothing is not`() {
        assertEquals(0..2, PersonalRange.ofWhole(List(14) { 0.0 }))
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
