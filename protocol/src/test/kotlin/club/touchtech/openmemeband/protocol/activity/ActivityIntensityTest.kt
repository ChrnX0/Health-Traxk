package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Bout
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Level.MODERATE
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Level.VIGOROUS
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Minute
import club.touchtech.openmemeband.protocol.data.Span
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ActivityIntensityTest {
    private val hour = 1_795_161_600L

    private fun walk(vararg steps: Int?, from: Long = hour) = steps.mapIndexed { i, s -> Minute(from + i * 60L, s, null) }

    @Test
    fun `steps a minute give the level`() {
        assertEquals(
            listOf(Bout(hour + 60, hour + 180, MODERATE), Bout(hour + 180, hour + 240, VIGOROUS)),
            ActivityIntensity.bouts(walk(99, 100, 129, 130, null), emptyList(), 190),
        )
    }

    @Test
    fun `a fast heart only counts inside a workout`() {
        val minutes = listOf(Minute(hour, 0, 150), Minute(hour + 60, 0, 125), Minute(hour + 120, 0, 110))
        assertEquals(emptyList<Bout>(), ActivityIntensity.bouts(minutes, emptyList(), 190))
        assertEquals(
            listOf(Bout(hour, hour + 60, VIGOROUS), Bout(hour + 60, hour + 120, MODERATE)),
            ActivityIntensity.bouts(minutes, listOf(Span(hour, hour + 180)), 190),
        )
    }

    @Test
    fun `without a highest heart rate only the steps are used`() {
        assertNull(ActivityIntensity.level(Minute(hour, 20, 180), inWorkout = true, maxHeartRate = null))
        assertEquals(MODERATE, ActivityIntensity.level(Minute(hour, 105, 180), inWorkout = true, maxHeartRate = null))
    }

    @Test
    fun `a gap and the full hour both end a stretch`() {
        val late = hour + 3_600 - 120
        val minutes = walk(110, 110, 110, from = late) + walk(110, from = late + 300)
        assertEquals(
            listOf(Bout(late, hour + 3_600, MODERATE), Bout(hour + 3_600, hour + 3_660, MODERATE), Bout(late + 300, late + 360, MODERATE)),
            ActivityIntensity.bouts(minutes, emptyList(), null),
        )
    }
}
