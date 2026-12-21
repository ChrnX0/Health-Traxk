package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions.Kind
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions.Reading
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkoutSuggestionsTest {
    private val t0 = 1_795_161_600L

    private fun minutes(count: Int, from: Int = 0, steps: Int? = 0, hr: Int? = null) =
        List(count) { Reading(t0 + (from + it) * 60L, steps, hr, steps?.let { s -> s * 7 / 10 }, 4) }

    @Test
    fun `a brisk walk is suggested with what was seen`() {
        val day = minutes(20, steps = 10) + minutes(25, 20, steps = 112, hr = 104) + minutes(20, 45, steps = 0)
        val s = WorkoutSuggestions.detect(day, emptyList(), 185).single()
        assertEquals(Kind.WALK, s.kind)
        assertEquals(t0 + 20 * 60, s.start)
        assertEquals(t0 + 45 * 60, s.end)
        assertEquals(25, s.minutes)
        assertEquals(25 * 112, s.steps)
        assertEquals(112, s.cadence)
        assertEquals(104, s.avgHeartRate)
        assertEquals(25, s.heartRateReadings)
        assertEquals(25 * 78, s.distanceM)
    }

    @Test
    fun `short pauses stay inside and long ones split`() {
        val joined = minutes(8, steps = 160) + minutes(2, 8, steps = 0) + minutes(8, 10, steps = 160)
        assertEquals(listOf(18), WorkoutSuggestions.detect(joined, emptyList(), null).map { it.minutes })
        assertEquals(Kind.RUN, WorkoutSuggestions.detect(joined, emptyList(), null).single().kind)
        val split = minutes(12, steps = 160) + minutes(10, 12, steps = 0) + minutes(12, 22, steps = 160)
        assertEquals(2, WorkoutSuggestions.detect(split, emptyList(), null).size)
    }

    @Test
    fun `a short or slow walk is not suggested`() {
        assertTrue(WorkoutSuggestions.detect(minutes(9, steps = 120), emptyList(), 185).isEmpty())
        assertTrue(WorkoutSuggestions.detect(minutes(60, steps = 70), emptyList(), 185).isEmpty())
    }

    @Test
    fun `recorded workouts and sleep are left out`() {
        val day = minutes(40, steps = 120)
        assertTrue(WorkoutSuggestions.detect(day, listOf(t0..t0 + 40 * 60), 185).isEmpty())
        // What is left on each side is only as long as it is.
        val around = WorkoutSuggestions.detect(day, listOf(t0 + 12 * 60..t0 + 13 * 60), 185)
        assertEquals(2, around.size)
        assertTrue(around.none { it.start < t0 + 13 * 60 && it.end > t0 + 12 * 60 })
    }

    @Test
    fun `effort without steps needs a max heart rate and enough readings`() {
        val ride = minutes(30, steps = 0, hr = 140)
        assertEquals(Kind.CARDIO, WorkoutSuggestions.detect(ride, emptyList(), 185).single().kind)
        assertTrue(WorkoutSuggestions.detect(ride, emptyList(), null).isEmpty())
        assertTrue(WorkoutSuggestions.detect(minutes(30, steps = 0, hr = 95), emptyList(), 185).isEmpty())
        // Three high readings in half an hour are too few to say anything.
        val sparse = minutes(30, steps = 0).mapIndexed { i, r -> if (i % 10 == 0) r.copy(heartRate = 150) else r }
        assertTrue(WorkoutSuggestions.detect(sparse, emptyList(), 185).isEmpty())
    }

    @Test
    fun `a run with a high heart rate is one suggestion`() {
        assertEquals(Kind.RUN, WorkoutSuggestions.detect(minutes(30, steps = 165, hr = 150), emptyList(), 185).single().kind)
    }

    @Test
    fun `missing readings stay missing`() {
        val s = WorkoutSuggestions.detect(minutes(15, steps = 120), emptyList(), 185).single()
        assertEquals(null, s.avgHeartRate)
        assertEquals(0, s.heartRateReadings)
    }
}
