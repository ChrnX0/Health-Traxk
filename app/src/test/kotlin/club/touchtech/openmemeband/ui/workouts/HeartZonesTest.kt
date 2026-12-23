package club.touchtech.openmemeband.ui.workouts

import club.touchtech.openmemeband.protocol.activity.SportZones
import org.junit.Assert.assertEquals
import org.junit.Test

class HeartZonesTest {
    @Test
    fun `every screen puts a heart rate in the same zone`() {
        for (max in 150..210) {
            val limits = SportZones.fromMax(max)
            val ranges = HeartZoneMath.ranges(max)
            for (bpm in 60..max) {
                val zone = HeartZoneMath.zoneOf(bpm, max)
                assertEquals("$bpm of $max", HeartZoneMath.zoneOf(bpm, limits), zone)
                assertEquals("$bpm of $max, as printed", ranges.indexOfFirst { bpm in it }, zone)
            }
        }
    }
}
