package club.touchtech.openmemeband.protocol.hometest

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CourseWalkTest {
    /** Up and down thirty metres, twenty seconds each time, from [START]. */
    private fun walk(lengthM: Double = 30.0, each: Long = 20_000, until: Long = 360_000) = CourseWalk(lengthM, START).apply {
        generateSequence(each) { it + each }.takeWhile { it <= until }.forEach { assertTrue(turn(START + it)) }
    }

    @Test
    fun `each end reached is one length more`() {
        val walked = walk()
        assertEquals(18, walked.lengths)
        assertEquals(540.0, walked.metres(START + 360_000), 0.01)
    }

    @Test
    fun `the last length is as much of it as was walked in the time left`() {
        // 350 seconds are 14 lengths of 25 seconds, and ten seconds more.
        assertEquals(14 * 30 + 12.0, walk(each = 25_000, until = 350_000).metres(START + 360_000), 0.01)
        // It is never more than one length, however long ago the last end was.
        assertEquals(30.0 * 11, walk(until = 200_000).metres(START + 360_000), 0.01)
        assertEquals(0.0, CourseWalk(30.0, START).metres(START + 5_000))
    }

    @Test
    fun `a tap that comes sooner than anybody can walk there is no end reached`() {
        val walk = CourseWalk(30.0, START)
        assertFalse(walk.turn(START + 3_000))
        assertTrue(walk.turn(START + 20_000))
        assertFalse(walk.turn(START + 20_300))
        assertFalse(walk.turn(START + 25_000))
        assertTrue(walk.turn(START + 38_000))
        assertEquals(2, walk.lengths)
        assertFalse(walk.turn(START + 1_000))
    }

    @Test
    fun `a tap by mistake can be taken back`() {
        val walk = walk(until = 100_000)
        walk.takeBack()
        assertEquals(4, walk.lengths)
        assertTrue(walk.turn(START + 100_000))
        assertEquals(5, walk.lengths)
        CourseWalk(30.0, START).takeBack()
    }

    @Test
    fun `the minutes are told as well`() {
        val minutes = walk().minutes(START + 360_000)
        assertEquals(6, minutes.size)
        minutes.forEach { assertEquals(90.0, it, 0.01) }
        assertEquals(540.0, minutes.sum(), 0.01)
    }

    @Test
    fun `an end nobody tapped shows in a length twice as long`() {
        val walk = CourseWalk(30.0, START)
        listOf(20, 40, 60, 100, 120, 140).forEach { assertTrue(walk.turn(START + it * 1000)) }
        assertEquals(4, walk.doubtful)
        assertNull(walk().doubtful)
        // Before the third there is nothing to hold it against.
        assertNull(CourseWalk(30.0, START).apply { turn(START + 20_000); turn(START + 60_000) }.doubtful)
        // Nor is it one when somebody gets slower and slower.
        val slower = CourseWalk(30.0, START)
        listOf(20, 41, 63, 87, 113, 141, 172, 206).forEach { slower.turn(START + it * 1000) }
        assertNull(slower.doubtful)
    }

    @Test
    fun `the end nobody tapped can be put in where it was`() {
        val walk = CourseWalk(30.0, START)
        listOf(20, 40, 60, 100, 120, 140).forEach { assertTrue(walk.turn(START + it * 1000)) }
        walk.putIn()
        assertNull(walk.doubtful)
        assertEquals(7, walk.lengths)
        assertEquals(210.0, walk.metres(START + 140_000), 0.01)
        assertEquals(listOf(90.0, 90.0, 30.0), walk.minutes(START + 140_000).map { (it * 100).roundToInt() / 100.0 })
        // The last tap is still the one that is taken back.
        walk.takeBack()
        assertEquals(180.0, walk.metres(START + 120_000), 0.01)
        // Without a doubt there is nothing to put in.
        walk.putIn()
        assertEquals(6, walk.lengths)
    }

    @Test
    fun `somebody who rested isn't asked again, and the next long one is asked for`() {
        val walk = CourseWalk(30.0, START)
        listOf(20, 40, 60, 100, 120, 140, 160, 200, 220).forEach { assertTrue(walk.turn(START + it * 1000)) }
        assertEquals(4, walk.doubtful)
        walk.leaveIt()
        assertEquals(8, walk.doubtful)
        assertEquals(9, walk.lengths)
        walk.putIn()
        assertNull(walk.doubtful)
        assertEquals(10, walk.lengths)
        // Without a doubt there is nothing to leave.
        walk.leaveIt()
        assertNull(walk.doubtful)
    }

    @Test
    fun `the length has to be one somebody can walk up and down`() {
        assertTrue(CourseWalk.LENGTHS.start <= 10.0 && CourseWalk.LENGTHS.endInclusive >= 100.0)
        assertNotNull(runCatching { CourseWalk(0.0, START) }.exceptionOrNull())
    }

    private companion object {
        const val START = 7_000_000L
    }
}
