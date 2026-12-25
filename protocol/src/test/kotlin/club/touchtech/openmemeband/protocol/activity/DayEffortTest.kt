package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayEffortTest {
    private val limits = SportZones.fromMax(200) // 100, 120, 140, 160, 180

    private fun minutes(count: Int, bpm: Int, from: Long = 0, every: Long = 60) =
        HeartRates(LongArray(count) { from + it * every }, IntArray(count) { bpm })

    private fun day(points: Int, hours: Int = 16) =
        DayEffort(points, List(5) { 0 }, hours * 3600, MetricQuality.of(80, 900))

    @Test
    fun `each minute counts by its zone`() {
        val readings = minutes(60, 90) + minutes(60, 110, 3600) + minutes(30, 150, 7200) + minutes(30, 185, 9000)
        val e = assertNotNull(DayEffort.of(readings, limits, 0, 10_800))
        assertEquals(listOf(3600, 0, 1800, 0, 1830), e.zoneSeconds)
        // 60 x 1 + 30 x 3 + 30.5 x 5: the last reading holds until the end.
        assertEquals(303, e.points)
        assertEquals(100, e.quality.coveragePercent)
    }

    @Test
    fun `the time in each zone alone gives the same points`() {
        assertEquals(303, DayEffort.points(listOf(3600, 0, 1800, 0, 1830)))
        assertEquals(1, DayEffort.points(listOf(30, 0, 0, 0, 0)))
        assertEquals(0, DayEffort.points(listOf(29, 0, 0, 0, 0)))
        assertEquals(0, DayEffort.points(emptyList()))
    }

    @Test
    fun `measuring more often doesn't change the effort`() {
        val sparse = assertNotNull(DayEffort.of(minutes(12, 130, 300, 600), limits, 0, 7200))
        val dense = assertNotNull(DayEffort.of(minutes(7200, 130, 0, 1), limits, 0, 7200))
        assertEquals(240, dense.points)
        assertEquals(dense.points, sparse.points)
        assertEquals(dense.measuredSeconds, sparse.measuredSeconds)
    }

    @Test
    fun `workout samples and all-day minutes over the same time are not counted twice`() {
        val both = minutes(60, 130) + minutes(3600, 130, 0, 1)
        assertEquals(120, DayEffort.of(both, limits, 0, 3600)?.points)
    }

    @Test
    fun `hours nobody measured add nothing and show in the quality`() {
        val e = assertNotNull(DayEffort.of(minutes(60, 130), limits, 0, 10 * 3600))
        assertTrue(e.points in 120..130)
        assertEquals(MetricQuality.Grade.NOT_ENOUGH, e.quality.grade)
    }

    @Test
    fun `a day at rest is zero effort and no readings are unknown`() {
        val rest = assertNotNull(DayEffort.of(minutes(1440, 60), limits, 0, 86_400))
        assertEquals(0, rest.points)
        assertEquals(MetricQuality.Grade.GOOD, rest.quality.grade)
        assertEquals(false, DayEffort.of(minutes(0, 0), limits, 0, 86_400)?.quality?.usable)
        assertNull(DayEffort.of(minutes(10, 100), listOf(100, 90), 0, 600))
    }

    @Test
    fun `the target follows readiness and stays inside what the user already does`() {
        val past = (1..28).map { day(it * 10) }
        val easy = assertNotNull(DayEffort.target(past, Readiness.Level.TAKE_IT_EASY))
        val steady = assertNotNull(DayEffort.target(past, Readiness.Level.STEADY))
        val ready = assertNotNull(DayEffort.target(past, Readiness.Level.READY))
        assertEquals(0, easy.low)
        assertTrue(easy.high < steady.high && steady.high < ready.high)
        assertTrue(steady.low < ready.low)
        assertTrue(ready.high <= 280)
        assertEquals(DayEffort.Progress.WITHIN, DayEffort.progress(0, easy))
        assertEquals(DayEffort.Progress.BELOW, DayEffort.progress(0, ready))
        assertEquals(DayEffort.Progress.ABOVE, DayEffort.progress(281, ready))
    }

    @Test
    fun `days measured too little don't make a target`() {
        val past = List(13) { day(100) } + List(14) { day(5, hours = 4) }
        assertNull(DayEffort.target(past, null))
        assertEquals(14, DayEffort.target(past + day(100), null)?.days)
    }
}
