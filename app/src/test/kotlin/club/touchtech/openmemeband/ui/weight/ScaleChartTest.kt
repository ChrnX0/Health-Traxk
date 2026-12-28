package club.touchtech.openmemeband.ui.weight

import club.touchtech.openmemeband.protocol.data.ExternalDays.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the chart of the weight goes from and to, where its lines are and which of its days the trend joins. */
class ScaleChartTest {
    /** A quarter of a number's line, on a chart of 180 dp and in the largest letters. */
    private val edge = 8 / 180f

    private fun ChartSpan.told(edge: Float = this@ScaleChartTest.edge) = marks(edge).let { it.numbers to it.decimals }

    @Test
    fun `all there is fits, with a tenth of it to spare over and under`() {
        val span = ChartSpan(listOf(80.0, 83.5, 82.9), least = 3.2)
        assertEquals(listOf(0f, 0.5f, 1f), listOf(83.85, 81.75, 79.65).map(span::down).map { Math.round(it * 1000) / 1000f })
    }

    @Test
    fun `what hardly changes stays in the middle, and doesn't fill the chart`() {
        val span = ChartSpan(listOf(80.0, 80.4), least = 3.2)
        assertEquals("the middle is the middle", 0.5f, span.down(80.2), 0.001f)
        assertEquals("a tenth of the height, no more", 0.104f, span.down(80.0) - span.down(80.4), 0.001f)
        val same = ChartSpan(listOf(80.0, 80.0), least = 3.2)
        assertEquals(0.5f, same.down(80.0), 0.001f)
    }

    @Test
    fun `the lines are at round numbers from the top down, as close as their numbers can be read`() {
        assertEquals(listOf(83.0, 82.0, 81.0, 80.0) to 0, ChartSpan(listOf(80.0, 83.5), 3.2).told())
        assertEquals(listOf(90.0, 85.0, 80.0) to 0, ChartSpan(listOf(80.0, 90.0), 3.2).told())
        assertEquals("of a child, by halves", listOf(30.5, 30.0, 29.5) to 1, ChartSpan(listOf(30.0, 30.0), 1.2).told())
        assertEquals("of a baby", listOf(7.6, 7.5, 7.4) to 1, ChartSpan(listOf(7.5, 7.5), 0.3).told())
        assertEquals("from the one of a parent to that of a child", listOf(80.0, 60.0, 40.0) to 0, ChartSpan(listOf(30.0, 90.0), 3.2).told())
        assertEquals(listOf(300.0, 200.0, 100.0) to 0, ChartSpan(listOf(20.0, 300.0), 3.2).told())
    }

    @Test
    fun `a line whose number has no room beside it isn't there`() {
        // From 79.9 to 84.1: 84 and 80 would be a tenth of a kilo from the ends, where half of their numbers would be cut off.
        val span = ChartSpan(listOf(80.25, 83.75), least = 3.2)
        assertEquals(listOf(83.0, 82.0, 81.0) to 0, span.told())
        assertTrue(span.marks(edge).numbers.all { span.down(it) in edge..1 - edge })
        assertEquals("and with room for them they are", listOf(84.0, 83.0, 82.0, 81.0, 80.0) to 0, span.told(edge = 0f))
    }

    @Test
    fun `whatever the numbers, there is a line, and no two are too close`() {
        for (low in 1..60) for (wide in 0..40) {
            val span = ChartSpan(listOf(low * 2.37, low * 2.37 + wide * wide * 0.09), least = low * 2.37 * 0.04)
            val at = span.marks(edge).numbers.map(span::down)
            assertTrue("$low $wide", at.isNotEmpty() && at.all { it in edge..1 - edge })
            assertTrue("$low $wide: $at", at.zipWithNext { above, under -> under - above }.all { it >= 0.2f - 1e-4f })
        }
    }

    /** Whoever has been losing weight for long: the trend comes down after it. */
    @Test
    fun `the trend fits as well, also where it is over all that was weighed`() {
        val span = ChartSpan.of(WEIGHT, listOf(Point(1, 1, 80.0, 84.0), null, Point(3, 3, 79.0, 83.5)))
        assertEquals(listOf(1 / 12f, 11 / 12f), listOf(84.0, 79.0).map(span::down).map { Math.round(it * 12) / 12f })
    }

    @Test
    fun `a change that may be water, or an error of the scale, never takes up half of the chart`() {
        fun taken(kind: String, value: Double, change: Double) = ChartSpan.of(kind, listOf(Point(1, 1, value, value))).let { it.down(value) - it.down(value + change) }
        assertEquals("2% of the weight", 5 / 12f, taken(WEIGHT, 80.0, 1.6), 1e-4f)
        assertEquals("2.6 points of the fat", 5 / 12f, taken(BODY_FAT, 27.0, 2.6), 1e-4f)
    }

    private fun day(day: Long) = Point(day, day, 80.0, 80.0)
    private fun week(to: Long) = Point(to - 6, to, 80.0, 80.0)

    @Test
    fun `the trend joins what is up to six weeks apart, and what stands alone is there by itself`() {
        val days = arrayOfNulls<Point>(90).also { all -> listOf(5, 6, 48, 89).forEach { all[it] = day(it.toLong()) } }.toList()
        assertEquals("forty-two days, as from one month to the next, and forty-one", listOf(listOf(5, 6, 48, 89)), runs(days))
        assertEquals(listOf(listOf(5, 6), listOf(49, 89)), runs(days.toMutableList().also { it[48] = null; it[49] = day(49) }))
        val weeks = arrayOfNulls<Point>(52).also { all -> listOf(0, 6, 13).forEach { all[it] = week(it * 7L) } }.toList()
        assertEquals(listOf(listOf(0, 6), listOf(13)), runs(weeks))
        assertEquals(emptyList<List<Int>>(), runs(listOf(null, null)))
    }
}
