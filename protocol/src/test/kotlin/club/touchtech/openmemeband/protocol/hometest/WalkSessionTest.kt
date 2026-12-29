package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalkSessionTest {
    private fun walked(minute: Int, metres: Double, lengthM: Double? = null) = WalkDone(
        at = NOON + minute * 60L,
        walked = Walked(metres, List(6) { metres / 6 }, null, null, null, MetricQuality(Grade.GOOD, 360, 100)),
        body = WalkBody.Told(null, null, null, null, null),
        course = lengthM?.let { WalkDone.Course(it, (metres / it).toInt()) },
    )

    private fun metres(all: List<WalkSession>) = all.map { s -> s.walks.map { it.walked.metres } }

    @Test
    fun `walks within three hours of each other are one session, the newest first`() {
        val all = WalkSession.of(listOf(walked(400, 610.0), walked(0, 540.0), walked(36, 566.0), walked(217, 500.0)))
        assertEquals(listOf(listOf(610.0), listOf(500.0), listOf(540.0, 566.0)), metres(all))
        assertEquals(NOON, all.last().at)
        assertTrue(WalkSession.of(emptyList()).isEmpty())
    }

    @Test
    fun `the longest of them counts, and of two as long the first`() {
        assertEquals(566.0, WalkSession.of(listOf(walked(0, 540.0), walked(36, 566.0), walked(80, 551.0))).single().best.walked.metres)
        assertEquals(NOON, WalkSession.of(listOf(walked(0, 540.0), walked(36, 540.0))).single().best.at)
    }

    @Test
    fun `it is held against the last one before it that was measured in the same way`() {
        val all = WalkSession.of(listOf(walked(0, 540.0), walked(1_000, 480.0, 30.0), walked(2_000, 500.0, 20.0), walked(3_000, 560.0), walked(4_000, 490.0, 30.0)))
        assertEquals(480.0, WalkSession.before(all[0], all)?.best?.walked?.metres)
        assertEquals(540.0, WalkSession.before(all[1], all)?.best?.walked?.metres)
        assertNull(WalkSession.before(all[2], all))
        assertNull(WalkSession.before(all[4], all))
    }

    private companion object {
        const val NOON = 1_798_000_000L
    }
}
