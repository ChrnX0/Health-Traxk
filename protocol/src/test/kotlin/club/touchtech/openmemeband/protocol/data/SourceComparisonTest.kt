package club.touchtech.openmemeband.protocol.data

import club.touchtech.openmemeband.protocol.data.SourceComparison.Counted
import club.touchtech.openmemeband.protocol.data.SourceComparison.Reading
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceComparisonTest {
    @Test
    fun `counts split across hours and gaps stay gaps`() {
        val r = SourceComparison.counted(
            listOf(Counted(Span(0, 3600), 100.0), Counted(Span(3600, 7200), 50.0)),
            listOf(Counted(Span(1800, 5400), 200.0), Counted(Span(7200, 10800), 30.0)),
            0, 14_400,
        )
        assertEquals(listOf(100.0, 50.0, null, null), r.hours.map { it.first })
        assertEquals(listOf(100.0, 100.0, 30.0, null), r.hours.map { it.second })
        assertEquals(listOf(2, 0, 1), listOf(r.both, r.onlyFirst, r.onlySecond))
        assertEquals(150.0 to 200.0, r.firstShared to r.secondShared)
        assertEquals(33.3, Math.round(r.differencePercent!! * 10) / 10.0)
    }

    @Test
    fun `readings are averaged per hour`() {
        val r = SourceComparison.measured(
            listOf(Reading(10, 60.0), Reading(20, 80.0), Reading(4000, 90.0)),
            listOf(Reading(30, 75.0), Reading(-5, 10.0)),
            0, 7200,
        )
        assertEquals(70.0 to 75.0, r.firstShared to r.secondShared)
        assertEquals(listOf(1, 1, 0), listOf(r.both, r.onlyFirst, r.onlySecond))
        assertNull(SourceComparison.measured(emptyList(), emptyList(), 0, 7200).differencePercent)
    }

    @Test
    fun `same session needs most of both`() {
        val run = Span(1000, 4600)
        assertTrue(SessionOverlap.same(run, Span(1030, 4500)))
        assertFalse(SessionOverlap.same(run, Span(2000, 2600)))
        assertFalse(SessionOverlap.same(run, Span(4600, 8000)))
        assertEquals(SessionOverlap.Match.SAME, SessionOverlap.match(run, listOf(Span(1000, 4600))))
        assertEquals(SessionOverlap.Match.OVERLAPS, SessionOverlap.match(run, listOf(Span(4000, 9000))))
        assertEquals(SessionOverlap.Match.NEW, SessionOverlap.match(run, listOf(Span(0, 1000))))
    }

    @Test
    fun `what a source told twice counts once`() {
        fun steps(from: Long, to: Long, count: Double) = SourceComparison.Counted(Span(from, to), count)
        val once = listOf(steps(0, 3600, 3000.0))
        // The same again, and half an hour of it once more.
        val twice = listOf(steps(0, 3600, 3000.0), steps(0, 3600, 3000.0), steps(0, 1800, 1500.0))
        assertEquals(3000.0, SourceComparison.counted(once, twice, 0, 3600).secondShared)
    }

    /** What is left of a record that repeats another is in the hours it is really of. */
    @Test
    fun `the time told twice is taken from the hour it was told in`() {
        fun steps(from: Long, to: Long) = SourceComparison.Counted(Span(from, to), (to - from) / 60.0)
        val half = listOf(steps(0, 3600), steps(1800, 5400))
        assertEquals(listOf(60.0, 30.0), SourceComparison.counted(half, half, 0, 7200).hours.map { it.first })
    }
}
