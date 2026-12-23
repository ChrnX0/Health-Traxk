package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.activity.TimeInBed.Part
import club.touchtech.openmemeband.protocol.activity.TimeInBed.State.ASLEEP
import club.touchtech.openmemeband.protocol.activity.TimeInBed.State.AWAKE
import club.touchtech.openmemeband.protocol.activity.TimeInBed.State.UNKNOWN
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TimeInBedTest {
    private fun at(time: String) = LocalDateTime.parse("2026-12-${if (time < "12") "22" else "21"}T$time").toEpochSecond(ZoneOffset.UTC)

    private fun night(lay: String, asleep: String, up: String, slept: Int? = null, awake: Int? = null) =
        TimeInBed(at(lay), at(asleep), at(up), slept, awake)

    private fun stage(from: String, to: String, stage: SleepStage) = SleepSegment(at(from), at(to), stage)

    @Test
    fun `its minutes are the ones between the times a clock shows`() {
        val n = night("22:56:50", "23:10:05", "06:33:59")
        assertEquals(14, n.untilAsleep)
        assertEquals(7 * 60 + 37, n.minutes)
        assertEquals(0, night("23:10:05", "23:10:40", "06:33").untilAsleep)
    }

    @Test
    fun `efficiency is how much of the time in bed was sleep`() {
        assertEquals(92, night("22:56", "23:10", "06:33", slept = 422, awake = 21).efficiency)
        assertEquals(100, night("23:10", "23:10", "06:33", slept = 443, awake = 0).efficiency)
        assertEquals(100, night("23:10", "23:10", "06:33", slept = 450, awake = 0).efficiency, "stages a little longer than the night")
    }

    @Test
    fun `without stages nobody knows how much of it was sleep`() {
        assertNull(night("22:56", "23:10", "06:33").efficiency)
    }

    @Test
    fun `stages of only part of the night say nothing of all of it`() {
        // Of 443 minutes after falling asleep, 45 without a stage: just under a tenth of the 457 in bed.
        assertEquals(82, night("22:56", "23:10", "06:33", slept = 377, awake = 21).efficiency)
        assertNull(night("22:56", "23:10", "06:33", slept = 376, awake = 21).efficiency)
        assertNull(night("22:56", "23:10", "06:33", slept = 240, awake = null).efficiency)
    }

    @Test
    fun `a night of no length is no night to divide by`() {
        assertNull(night("23:10", "23:10", "23:10", slept = 0, awake = 0).efficiency)
    }

    @Test
    fun `the night starts awake and each waking has its place`() {
        val stages = listOf(
            stage("23:10", "01:00", SleepStage.LIGHT), stage("01:00", "02:00", SleepStage.DEEP), stage("02:00", "02:05", SleepStage.AWAKE),
            stage("02:05", "02:09", SleepStage.OUT_OF_BED), stage("02:09", "06:20", SleepStage.REM), stage("06:20", "06:33", SleepStage.AWAKE),
        )
        assertEquals(
            listOf(
                Part(at("22:56"), at("23:10"), AWAKE), Part(at("23:10"), at("02:00"), ASLEEP), Part(at("02:00"), at("02:09"), AWAKE),
                Part(at("02:09"), at("06:20"), ASLEEP), Part(at("06:20"), at("06:33"), AWAKE),
            ),
            night("22:56", "23:10", "06:33", slept = 421, awake = 22).parts(stages),
        )
    }

    @Test
    fun `what no stage speaks for is not known`() {
        val n = night("22:56", "23:10", "06:33")
        assertEquals(listOf(Part(at("22:56"), at("23:10"), AWAKE), Part(at("23:10"), at("06:33"), UNKNOWN)), n.parts(emptyList()))
        assertEquals(
            listOf(Part(at("22:56"), at("23:10"), AWAKE), Part(at("23:10"), at("00:00"), UNKNOWN), Part(at("00:00"), at("06:00"), ASLEEP), Part(at("06:00"), at("06:33"), UNKNOWN)),
            n.parts(listOf(stage("00:00", "06:00", SleepStage.LIGHT))),
        )
    }

    @Test
    fun `asleep as soon as they lay down leaves no part before it`() {
        assertEquals(listOf(Part(at("23:10"), at("06:33"), ASLEEP)), night("23:10", "23:10", "06:33").parts(listOf(stage("23:10", "06:33", SleepStage.SLEEPING))))
    }
}
