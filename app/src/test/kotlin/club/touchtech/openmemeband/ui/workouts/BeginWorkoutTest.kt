package club.touchtech.openmemeband.ui.workouts

import club.touchtech.openmemeband.health.HealthStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BeginWorkoutTest {
    private fun workout(sport: Int, fromPhone: Boolean = false, kcal: Int? = 90) = HealthStore.Workout(
        start = 1_000, end = 2_200, tz = 0, sport = sport, fileSubtype = 8, durationS = 1_200, distanceM = null, kcal = kcal,
        avgHr = 104, maxHr = 121, minHr = 88, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null,
        load = null, effect = null, fromPhone = fromPhone,
    )

    @Test
    fun `offered first is the sport of the last one begun here, else of the last that can be`() {
        assertEquals("nothing done yet", 8, sportToOffer(emptyList()))
        assertEquals("the newest", 308, sportToOffer(listOf(workout(308), workout(1))))
        assertEquals("a swim is left to the wrist", 1, sportToOffer(listOf(workout(9), workout(1))))
        assertEquals("the band knows no command for it", 8, sportToOffer(listOf(workout(1000))))
        assertEquals("begun here", 12, sportToOffer(listOf(workout(308), workout(12, fromPhone = true), workout(1, fromPhone = true))))
    }

    @Test
    fun `a band has done one when it counted in one begun here`() {
        assertFalse("begun on the wrist", listOf(workout(308)).bandHasDoneOne())
        assertFalse("it counted nothing", listOf(workout(308, fromPhone = true, kcal = null)).bandHasDoneOne())
        assertTrue(listOf(workout(308), workout(12, fromPhone = true)).bandHasDoneOne())
    }
}
