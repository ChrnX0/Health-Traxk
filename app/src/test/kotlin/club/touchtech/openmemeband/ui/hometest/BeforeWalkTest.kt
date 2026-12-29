package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.WalkDone.Course
import club.touchtech.openmemeband.protocol.hometest.Walked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BeforeWalkTest {
    private val now = 1_800_000_000L

    private fun walk(at: Long, course: Course? = null) = WalkDone(
        at,
        Walked(500.0, List(6) { 83.0 }, stops = null, stoppedS = null, hilly = null, MetricQuality(MetricQuality.Grade.GOOD, 300, 98)),
        WalkBody.Told(before = null, end = null, highest = null, drop = null, steps = null),
        course,
    )

    private fun read(systolic: Int, diastolic: Int, at: Long = now - 60) =
        ExternalRow("p", "pressure", at, at, null, systolic.toDouble(), diastolic.toDouble(), app = "com.clinic")

    private fun before(vararg walks: WalkDone, pressure: ExternalRow? = null) = BeforeWalk(walks.toList(), pressure)

    @Test
    fun `the first walk goes by the satellites, and thirty metres is the course to begin with`() {
        val first = before()
        assertFalse(first.byCourse)
        assertEquals(30.0, first.lengthM, 0.0)
        assertFalse("nobody has measured one here yet", first.proven)
        assertNull(first.tooHigh(now))
    }

    @Test
    fun `the next one begins as the last one was measured`() {
        val again = before(walk(1), walk(2, Course(20.0, 25)))
        assertTrue(again.byCourse)
        assertEquals(20.0, again.lengthM, 0.0)
        val outdoors = before(walk(1, Course(20.0, 25)), walk(2, Course(45.0, 12)), walk(3))
        assertFalse(outdoors.byCourse)
        assertEquals("the last course is still there to be chosen", 45.0, outdoors.lengthM, 0.0)
    }

    @Test
    fun `only a walk that the satellites measured proves that they can`() {
        assertFalse(before(walk(1, Course(20.0, 25)), walk(2, Course(20.0, 26))).proven)
        assertTrue(before(walk(1), walk(2, Course(20.0, 26))).proven)
    }

    @Test
    fun `a pressure over the limits at rest speaks against the walk`() {
        fun said(systolic: Int, diastolic: Int) = before(pressure = read(systolic, diastolic)).tooHigh(now)
        assertNull(said(179, 100))
        assertNull(said(150, 100))
        assertNotNull("so high that it is an alarm of its own", said(180, 80))
        assertNotNull(said(181, 90))
        assertNotNull(said(150, 101))
    }

    @Test
    fun `it speaks against it for a day`() {
        fun said(at: Long) = before(pressure = read(190, 95, at)).tooHigh(now)
        assertNotNull(said(now - 86_399))
        assertNull(said(now - 86_400))
        assertNotNull("the clock of a device may be ahead", said(now + 3_600))
    }
}
