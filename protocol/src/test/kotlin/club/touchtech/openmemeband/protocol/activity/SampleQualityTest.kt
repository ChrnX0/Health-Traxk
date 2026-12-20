package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SampleQualityTest {
    @Test
    fun `empty samples returns null`() {
        assertNull(SampleQuality.evaluate(emptyList()))
        assertNull(SampleQuality.evaluate(listOf(-10, -1)))
    }

    @Test
    fun `single sample is flagged as isolated without median interval`() {
        val assessment = assertNotNull(SampleQuality.evaluate(listOf(9 * 3_600 + 300)))
        assertEquals(SampleQuality.Level.ISOLATED, assessment.level)
        assertEquals(1, assessment.totalSamples)
        assertEquals(1, assessment.isolatedSamples)
        assertEquals(setOf(9), assessment.isolatedHourIndices)
        assertEquals(1, assessment.sparseHours)
        assertEquals(setOf(9), assessment.sparseHourIndices)
        assertNull(assessment.medianIntervalMinutes)
        assertEquals(0, assessment.longestGapMinutes)
    }

    @Test
    fun `two samples four hours apart are isolated`() {
        val assessment = assertNotNull(SampleQuality.evaluate(listOf(8 * 3_600, 12 * 3_600)))
        assertEquals(SampleQuality.Level.ISOLATED, assessment.level)
        assertEquals(2, assessment.isolatedSamples)
        assertEquals(240, assessment.longestGapMinutes)
        assertEquals(240, assessment.medianIntervalMinutes)
    }

    @Test
    fun `one sample per hour over six hours is sparse`() {
        val samples = (8..13).map { it * 3_600 + 60 }
        val assessment = assertNotNull(SampleQuality.evaluate(samples))
        assertEquals(SampleQuality.Level.SPARSE, assessment.level)
        assertEquals(6, assessment.coveredHours)
        assertEquals(6, assessment.sparseHours)
        assertEquals((8..13).toSet(), assessment.sparseHourIndices)
        assertEquals(60, assessment.medianIntervalMinutes)
        assertEquals(60, assessment.longestGapMinutes)
    }

    @Test
    fun `dense continuous day is good`() {
        val samples = buildList {
            for (minute in 0 until 18 * 60 step 10) {
                add(minute * 60)
            }
        }
        val assessment = assertNotNull(SampleQuality.evaluate(samples))
        assertEquals(SampleQuality.Level.GOOD, assessment.level)
        assertEquals(0, assessment.isolatedSamples)
        assertEquals(0, assessment.sparseHours)
        assertEquals(18, assessment.coveredHours)
        assertEquals(24, assessment.totalHours)
        assertEquals(10, assessment.medianIntervalMinutes)
        assertEquals(10, assessment.longestGapMinutes)
        assertTrue(assessment.isolatedHourIndices.isEmpty())
    }

    @Test
    fun `dense block with one distant isolated reading downgrades to sparse and flags its hour`() {
        val dense = buildList {
            for (minute in 0 until 12 * 60 step 10) {
                add(minute * 60)
            }
        }
        val samples = dense + (18 * 3_600 + 120)
        val assessment = assertNotNull(SampleQuality.evaluate(samples))
        assertEquals(SampleQuality.Level.SPARSE, assessment.level)
        assertEquals(1, assessment.isolatedSamples)
        assertEquals(setOf(18), assessment.isolatedHourIndices)
        assertTrue(18 in assessment.sparseHourIndices)
    }
}
