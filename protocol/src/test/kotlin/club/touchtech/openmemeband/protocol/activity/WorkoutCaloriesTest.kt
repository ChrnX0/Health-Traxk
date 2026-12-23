package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WorkoutCaloriesTest {
    private val start = 1_790_000_000L

    /** A kilocalorie every [every] seconds. */
    private fun burnt(seconds: Int, every: Int): List<Int?> = List(seconds) { if (it % every == 0) 1 else 0 }

    /** Each segment as when it began, counted from the start of the workout, and what each of its seconds took. */
    private fun details(vararg segments: Pair<Int, List<Int?>>) =
        WorkoutDetails(segments.map { (from, kcal) -> kcal.mapIndexed { i, k -> WorkoutSample(start + from + i, 130, null, null, null, null, k) } })

    @Test
    fun `each minute has the calories of its seconds`() {
        val c = assertNotNull(WorkoutCalories.of(details(0 to burnt(600, 10) + burnt(600, 5)), start, 180))
        assertEquals(60, c.stretchS)
        assertEquals(List(10) { 6.0 } + List(10) { 12.0 }, c.rates)
        assertEquals(9.0, c.perMinute)
        assertEquals(10, c.peak)
    }

    @Test
    fun `seconds that don't add up to the summary's calories say nothing`() {
        val read = details(0 to burnt(1_800, 10))
        assertNotNull(WorkoutCalories.of(read, start, 180))
        assertNotNull(WorkoutCalories.of(read, start, 189), "a twentieth off is rounding")
        assertNull(WorkoutCalories.of(read, start, 191))
        assertNull(WorkoutCalories.of(read, start, 170))
        assertNull(WorkoutCalories.of(read, start, null))
        assertNull(WorkoutCalories.of(read, start, 0))
    }

    @Test
    fun `a short workout may be a few calories off`() {
        val read = details(0 to burnt(180, 10))
        assertNotNull(WorkoutCalories.of(read, start, 21))
        assertNull(WorkoutCalories.of(read, start, 22))
    }

    @Test
    fun `a pause is a gap, and its time isn't counted`() {
        val c = assertNotNull(WorkoutCalories.of(details(0 to burnt(120, 10), 300 to burnt(120, 5)), start, 36))
        assertEquals(listOf(6.0, 6.0, null, null, null, 12.0, 12.0), c.rates)
        assertEquals(9.0, c.perMinute)
    }

    @Test
    fun `a stretch recorded for less than half its time has no rate`() {
        // Twelve seconds past the tenth minute, with a calorie in each.
        val c = assertNotNull(WorkoutCalories.of(details(0 to burnt(600, 10) + burnt(12, 1)), start, 72))
        assertEquals(List(10) { 6.0 }, c.rates)
        // From half a minute on it counts, by the seconds it has.
        assertEquals(12.0, assertNotNull(WorkoutCalories.of(details(0 to burnt(600, 10) + burnt(30, 5)), start, 66)).rates.last())
    }

    @Test
    fun `a longer workout is told in longer stretches`() {
        fun stretch(minutes: Int) = assertNotNull(WorkoutCalories.of(details(0 to burnt(minutes * 60, 10)), start, minutes * 6)).let { it.stretchS to it.rates.size }
        assertEquals(60 to 60, stretch(60))
        assertEquals(120 to 31, stretch(61))
        assertEquals(300 to 30, stretch(150))
        assertEquals(600 to 36, stretch(360))
    }

    @Test
    fun `a file without calories, or with times from another day, has nothing to tell`() {
        assertNull(WorkoutCalories.of(details(0 to List(600) { null }), start, 60))
        assertNull(WorkoutCalories.of(WorkoutDetails(emptyList()), start, 60))
        assertNull(WorkoutCalories.of(details(40 * 86_400 to burnt(600, 10)), start, 60))
        assertNull(WorkoutCalories.of(details(-86_400 to burnt(600, 10)), start, 60))
    }

    @Test
    fun `the usual rate is the middle one of the workouts compared`() {
        // 6, 8, 10 and 20 calories a minute.
        val four = listOf(120.0 to 1_200.0, 160.0 to 1_200.0, 300.0 to 1_800.0, 400.0 to 1_200.0)
        assertEquals(UsualCalories(9.0, 4), UsualCalories.of(four))
        assertEquals(UsualCalories(8.0, 5), UsualCalories.of(four + (70.0 to 600.0)))
        assertNull(UsualCalories.of(four.take(3)), "three are too few to call anything usual")
        assertNull(UsualCalories.of(four.take(3) + (0.0 to 1_200.0)), "one without calories isn't a fourth")
        assertNull(UsualCalories.of(four.take(3) + (100.0 to 0.0)), "nor one without a length")
    }
}
