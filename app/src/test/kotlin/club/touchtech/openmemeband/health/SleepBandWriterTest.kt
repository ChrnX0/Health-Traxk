package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.activity.SleepStage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SleepBandWriterTest {
    private val sleep = HealthStore.Sleep(
        start = 10_000, end = 10_000 + 8 * 3600, tz = -10_800,
        deepMin = null, lightMin = 200, remMin = null, awakeMin = null,
        score = null, avgHr = 57, avgSpo2 = null, nap = false,
    )

    @Test
    fun `missing minutes come from the stages`() {
        val stages = listOf(
            HealthStore.Stage(10_000, 10_000 + 3600, SleepStage.DEEP),
            HealthStore.Stage(20_000, 20_000 + 1800, SleepStage.REM),
        )
        val night = SleepBandWriter.nightOf(sleep, stages, 80)!!
        assertEquals(60 + 200 + 30, night.asleepMinutes)
        assertEquals(80, night.score)
        assertEquals(57, night.avgHr)
        assertNull(night.avgSpo2)
    }

    @Test
    fun `a night without time asleep isn't sent`() {
        assertNull(SleepBandWriter.nightOf(sleep.copy(lightMin = null), emptyList(), null))
    }
}
