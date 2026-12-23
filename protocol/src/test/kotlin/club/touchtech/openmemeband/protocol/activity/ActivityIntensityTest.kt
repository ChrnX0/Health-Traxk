package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Bout
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Level.MODERATE
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Level.VIGOROUS
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Minute
import club.touchtech.openmemeband.protocol.activity.ActivityIntensity.Reading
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

    @Test
    fun `the band's own measure decides over steps and heart rate`() {
        val minutes = listOf(
            Minute(hour, 140, null, band = 3),
            Minute(hour + 60, 0, null, band = 4),
            Minute(hour + 120, 140, 180, band = 7),
        )
        assertEquals(mapOf(hour to Reading(MODERATE, false), hour + 60 to Reading(VIGOROUS, false)), ActivityIntensity.levels(minutes, emptyList(), 190))
    }

    @Test
    fun `in a workout the band tells of the minute before`() {
        val start = hour + 600
        val codes = listOf(start to 7, start + 60 to 3, start + 120 to 4, start + 180 to 3, start + 240 to 7)
        val minutes = codes.map { (at, code) -> Minute(at, 0, null, code) }
        // The last code is written in the first minute after the workout, about its last one.
        assertEquals(
            mapOf(start to Reading(MODERATE, false), start + 60 to Reading(VIGOROUS, false), start + 120 to Reading(MODERATE, false)),
            ActivityIntensity.levels(minutes, listOf(Span(start, start + 180)), 190),
        )
        assertEquals(
            listOf(Bout(start, start + 60, MODERATE), Bout(start + 60, start + 120, VIGOROUS), Bout(start + 120, start + 180, MODERATE)),
            ActivityIntensity.bouts(minutes, listOf(Span(start, start + 180)), 190),
        )
    }

    @Test
    fun `a minute told of twice counts once, as the harder of the two`() {
        // Walking to the start, the first minute has a code of its own and one from the minute after.
        val minutes = listOf(Minute(hour, 110, null, 3), Minute(hour + 60, 0, null, 4))
        assertEquals(mapOf(hour to Reading(VIGOROUS, false)), ActivityIntensity.levels(minutes, listOf(Span(hour, hour + 60)), 190))
        val easing = listOf(Minute(hour, 110, null, 4), Minute(hour + 60, 0, null, 3))
        assertEquals(mapOf(hour to Reading(VIGOROUS, false)), ActivityIntensity.levels(easing, listOf(Span(hour, hour + 60)), 190))
    }

    @Test
    fun `without the band's measure steps and heart rate stand in, and it says so`() {
        val minutes = listOf(Minute(hour, 105, null), Minute(hour + 60, 0, 150), Minute(hour + 120, 0, 150, band = 5))
        assertEquals(
            mapOf(hour to Reading(MODERATE, true), hour + 60 to Reading(VIGOROUS, true), hour + 120 to Reading(VIGOROUS, true)),
            ActivityIntensity.levels(minutes, listOf(Span(hour, hour + 180)), 190),
        )
    }
}
