package club.touchtech.openmemeband.protocol.overview

import club.touchtech.openmemeband.protocol.overview.HeartScore.Inputs
import club.touchtech.openmemeband.protocol.overview.HeartScore.Nicotine
import club.touchtech.openmemeband.protocol.overview.HeartScore.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeartScoreTest {
    private val all = Inputs(
        diet = 12, activity = 150, nicotine = Nicotine.NEVER, sleep = 7.0, bmi = 24.9, nonHdl = 129.0, glucose = 99.0, systolic = 119.0, diastolic = 79.0,
    )

    @Test
    fun `averages the eight parts and only all of them`() {
        assertEquals(98, HeartScore.total(HeartScore.parts(all)))
        assertNull(HeartScore.total(HeartScore.parts(all.copy(diet = null))))
    }

    @Test
    fun `gives the points of the table at each edge`() {
        fun of(part: Part, inputs: Inputs) = HeartScore.parts(inputs)[part]
        assertEquals(listOf(0, 25, 50, 80, 100), listOf(3, 4, 8, 12, 15).map { of(Part.DIET, Inputs(diet = it)) })
        assertEquals(listOf(0, 20, 40, 60, 80, 90, 100), listOf(0, 1, 30, 60, 90, 120, 150).map { of(Part.ACTIVITY, Inputs(activity = it)) })
        assertEquals(listOf(0, 20, 40, 70, 100, 90, 40), listOf(3.9, 4.0, 5.0, 6.0, 8.9, 9.0, 10.0).map { of(Part.SLEEP, Inputs(sleep = it)) })
        assertEquals(listOf(100, 70, 30, 15, 0), listOf(24.9, 25.0, 30.0, 35.0, 40.0).map { of(Part.BMI, Inputs(bmi = it)) })
        assertEquals(listOf(100, 60, 40, 20, 0), listOf(129.0, 130.0, 160.0, 190.0, 220.0).map { of(Part.CHOLESTEROL, Inputs(nonHdl = it)) })
        assertEquals(
            listOf(100, 75, 50, 50, 25, 25, 0, 0),
            listOf(119 to 79, 120 to 79, 130 to 70, 110 to 80, 140 to 70, 110 to 90, 160 to 70, 110 to 100)
                .map { (high, low) -> of(Part.PRESSURE, Inputs(systolic = high.toDouble(), diastolic = low.toDouble())) },
        )
    }

    @Test
    fun `takes twenty for medicine and a smoker at home, never below nothing`() {
        val treated = all.copy(cholesterolMedicine = true, pressureMedicine = true, smokerAtHome = true)
        val parts = HeartScore.parts(treated)
        assertEquals(listOf(80, 80, 80), listOf(Part.CHOLESTEROL, Part.PRESSURE, Part.NICOTINE).map { parts[it] })
        assertEquals(0, HeartScore.parts(Inputs(nicotine = Nicotine.SMOKES, smokerAtHome = true))[Part.NICOTINE])
    }

    @Test
    fun `scores diabetes by HbA1c and says nothing of a diabetes range nobody named`() {
        assertEquals(30, HeartScore.parts(Inputs(diabetes = true, hba1c = 7.0))[Part.GLUCOSE])
        assertNull(HeartScore.parts(Inputs(diabetes = true, glucose = 90.0))[Part.GLUCOSE])
        assertEquals(60, HeartScore.parts(Inputs(glucose = 90.0, hba1c = 5.7))[Part.GLUCOSE])
        assertTrue(HeartScore.untold(Inputs(glucose = 126.0)))
        assertNull(HeartScore.parts(Inputs(glucose = 126.0))[Part.GLUCOSE])
    }
}
