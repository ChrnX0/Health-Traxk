package club.touchtech.openmemeband.protocol.activity

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepEvidenceTest {
    @Test
    fun `overlap and adjacent stages do not double count time or interruptions`() {
        val evidence = SleepEvidence.of(100, 200, listOf(
            SleepSegment(80, 120, SleepStage.DEEP),
            SleepSegment(115, 135, SleepStage.AWAKE),
            SleepSegment(135, 140, SleepStage.AWAKE),
            SleepSegment(150, 171, SleepStage.OUT_OF_BED),
            SleepSegment(190, 220, SleepStage.REM),
        ), null)
        assertEquals(71L, evidence.stagedSeconds)
        assertEquals(29L, evidence.unstagedSeconds)
        assertEquals(71, evidence.stagedPercent)
        assertEquals(1, evidence.awakenings)
        assertEquals(1, evidence.outOfBed)
        assertNull(evidence.oxygen)
    }

    @Test
    fun `only occupied intervals count and medians exclude gaps and duplicates`() {
        val heart = SleepReadingSeries(10, listOf(
            SleepReading(1, 65), SleepReading(10, 60), SleepReading(10, 90), SleepReading(11, 70),
            SleepReading(20, 80), SleepReading(40, 56), SleepReading(50, 99),
        ))
        val oxygen = SleepReadingSeries(20, listOf(SleepReading(11, 97), SleepReading(31, 98)))
        val evidence = SleepEvidence.of(10, 50, listOf(
            SleepSegment(10, 20, SleepStage.LIGHT),
            SleepSegment(30, 50, SleepStage.REM),
        ), SleepReadings(heart, oxygen))
        assertEquals(4, evidence.heartRate?.count)
        assertEquals(75, evidence.heartRate?.percent)
        assertEquals(100, evidence.oxygen?.percent)
        assertEquals(listOf(
            SleepEvidence.StageHeartRate(SleepStage.LIGHT, 65.0, 2),
            SleepEvidence.StageHeartRate(SleepStage.REM, 56.0, 1),
        ), evidence.heartRateByStage)
    }
}
