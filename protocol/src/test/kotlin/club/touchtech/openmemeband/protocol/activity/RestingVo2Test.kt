package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.RestingVo2.Exercise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RestingVo2Test {
    /** 180 cm and 81 kg are 25 kg for each square metre. */
    private fun of(age: Int = 40, sex: Int = 1, heightCm: Int = 180, weightKg: Double = 81.0, resting: Int = 60, exercise: Exercise = Exercise.TO_THREE_HOURS) =
        RestingVo2.of(age, sex, heightCm, weightKg, resting, exercise)

    @Test
    fun `it is the published sum, told as the range that two people in three fall in`() {
        // 18.07 + 2.77 - 0.10 x 40 - 0.17 x 25 - 0.03 x 60 + 1.76 = 12.55 times what is used at rest, or 43.9 ml/kg/min; 1.45 of those times, or 5.1, to each side.
        assertEquals(RestingVo2.Range(39, 49), of())
        // Without the 2.77 that are a man's: 34.2.
        assertEquals(RestingVo2.Range(29, 39), of(sex = 2))
    }

    @Test
    fun `each amount of exercise adds what the study found for it`() {
        // 37.8, 38.9, 41.5, 43.9 and 48.4.
        val expected = listOf(33 to 43, 34 to 44, 36 to 47, 39 to 49, 43 to 53)
        assertEquals(expected.map { RestingVo2.Range(it.first, it.second) }, Exercise.entries.map { of(exercise = it) })
    }

    @Test
    fun `it goes down with the years, the weight for the height and the heartbeats at rest`() {
        // 11 years are 3.9 ml/kg/min, 5 kg for each square metre 3.0, and 10 beats 1.05.
        assertEquals(RestingVo2.Range(35, 45), of(age = 51))
        assertEquals(RestingVo2.Range(36, 46), of(weightKg = 97.2))
        assertEquals(RestingVo2.Range(38, 48), of(resting = 70))
    }

    /**
     * 987 adults had it measured (Peterman and others, 2020, doi:10.1161/JAHA.119.015117): 67 men in 100, on average 43.1 years old, with 26.3 kg for each
     * square metre and 67.5 beats at rest, and the equation came to 34.4 for them on average. 66 in 100 didn't exercise, so that has to lie between the other
     * 34 doing the least and doing the most. With the 0.1 that a table of that study prints in the place of 0.17, it doesn't.
     */
    @Test
    fun `the people whom it was tried on come to the average that was published`() {
        fun middle(sex: Int, exercise: Exercise) = assertNotNull(of(43, sex, 174, 79.6, 68, exercise)).let { (it.least + it.most) / 2.0 }
        fun everybody(exercise: Exercise) = 0.67 * middle(1, exercise) + 0.33 * middle(2, exercise)
        val least = 0.66 * everybody(Exercise.NONE) + 0.34 * everybody(Exercise.LIGHT)
        val most = 0.66 * everybody(Exercise.NONE) + 0.34 * everybody(Exercise.OVER_THREE_HOURS)
        assertTrue(34.4 in least..most, "$least to $most")
    }

    @Test
    fun `nothing is said of an age that the study didn't have`() {
        assertNull(of(age = 19))
        assertNotNull(of(age = 20))
        assertNotNull(of(age = 70))
        assertNull(of(age = 71))
    }

    @Test
    fun `nothing is said from a height, a weight or a heart rate that can't be`() {
        assertNull(of(heightCm = 0))
        assertNull(of(weightKg = 0.0))
        assertNull(of(resting = 0))
        assertNull(of(sex = 0))
        // Each one can be, but together they come to 2.3 ml/kg/min.
        assertNull(of(age = 65, sex = 2, heightCm = 160, weightKg = 128.0, resting = 80, exercise = Exercise.NONE))
    }
}
