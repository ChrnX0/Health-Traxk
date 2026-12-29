package club.touchtech.openmemeband.protocol.sound

import club.touchtech.openmemeband.protocol.activity.SleepReading
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.data.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What was heard in a night held against the sleep and the oxygen of the same hours. */
class SoundsBesideTest {
    private fun minute(number: Int, vararg sounds: HeardSound, heard: Int = HeardMinute.QUARTERS) = HeardMinute(BED + number * 60, -70, heard, sounds.toList())

    /** A minute with a snore every four seconds, from its first moment to its last. */
    private fun snoring(number: Int, over: Int = 12) = minute(number, *(0..180 step 12).map { HeardSound(SoundKind.SNORE, it, 6, over) }.toTypedArray())

    private fun noise(cell: Int, over: Int, source: NoiseSource? = null) = HeardSound(SoundKind.NOISE, cell, 3, over, source)

    private fun stage(from: Int, to: Int, stage: SleepStage) = SleepSegment(BED + from * 60, BED + to * 60, stage)

    // --- the chart ---

    @Test
    fun `a slot has what was heard in it, and one or two snores by themselves are no snoring`() {
        val night = SoundNight(
            listOf(
                snoring(0, over = 14), snoring(1, over = 23), minute(2, noise(10, 20, NoiseSource.DOG), HeardSound(SoundKind.COUGH, 100, 2, 30)),
                minute(3, HeardSound(SoundKind.SNORE, 90, 4, 40)), minute(5, heard = 120),
            ),
        )
        val slots = night.slots(Span(BED, BED + 7 * 60), 120)
        assertEquals(listOf(0L, 120, 240, 360), slots.map { it.start - BED })
        assertEquals(listOf(120_000L, 120_000, 30_000, 0), slots.map { it.heard })
        assertEquals(listOf(23, null, null, null), slots.map { it.over })
        // The first snore began a sixth of a second before the chart does.
        assertEquals(night.snored - SoundNight.CELL_MS / 2, slots.sumOf { it.snored })
        assertEquals(listOf(emptyList(), listOf(SoundKind.NOISE, SoundKind.COUGH), emptyList(), emptyList()), slots.map { slot -> slot.others.map { it.kind } })
    }

    // --- the oxygen ---

    @Test
    fun `the oxygen while snoring is held against the rest of what was heard`() {
        val night = SoundNight((0 until 60).map { if (it in 10 until 20) snoring(it) else minute(it) })
        // 90 from the first snore until a minute after the last, 96 in the rest of the hour, and readings of a time in which nobody heard anything.
        val readings = (0 until 120).map { SleepReading(BED + it * 60 + 5, if (it in 10..20) 90 else 96) }
        assertEquals(WhileSnoring(90.0, 96.0), night.whileSnoring(readings))
        // The minute after the snoring is of the snoring, and the one after that isn't.
        assertEquals(96.0, night.whileSnoring(readings.map { if (it.time == BED + 21 * 60 + 5) it.copy(value = 96) else it })?.rest)
    }

    @Test
    fun `too few readings on one side say nothing`() {
        val night = SoundNight((0 until 60).map { if (it in 10 until 19) snoring(it) else minute(it) })
        val readings = (0 until 60).map { SleepReading(BED + it * 60 + 30, 95) }
        assertEquals(95.0, night.whileSnoring(readings)?.snoring)
        assertNull(night.whileSnoring(readings.filter { it.time != BED + 12 * 60 + 30 }))
        assertNull(SoundNight((0 until 60).map { minute(it) }).whileSnoring(readings))
        assertNull(night.whileSnoring(emptyList()))
    }

    // --- the wakings ---

    @Test
    fun `a waking has the loudest sound of the minute and a half before it`() {
        val night = SoundNight(
            (0 until 60).map {
                when (it) {
                    // It ends 88 s before the first waking.
                    8 -> minute(8, noise(97, 20, NoiseSource.DOG), HeardSound(SoundKind.VOICE, 90, 4, 12))
                    // 92 s before the second.
                    28 -> minute(28, noise(83, 40, NoiseSource.BOOM))
                    // Right after the third, as the band's minutes have it: the crash of a door may be, the person's own turning may not.
                    50 -> minute(50, noise(20, 30), noise(80, 16, NoiseSource.KNOCK))
                    else -> minute(it)
                }
            },
        )
        val stages = listOf(
            stage(0, 10, SleepStage.LIGHT), stage(10, 12, SleepStage.AWAKE), stage(12, 30, SleepStage.DEEP), stage(30, 31, SleepStage.OUT_OF_BED),
            stage(31, 50, SleepStage.SLEEPING), stage(50, 55, SleepStage.AWAKE), stage(55, 60, SleepStage.REM),
        )
        val told = night.wakings(stages)
        assertEquals(3, told.times)
        assertEquals(listOf(NoiseSource.DOG to 10L, NoiseSource.KNOCK to 50L), told.after.map { it.sound.source to (it.at - BED) / 60 })
    }

    @Test
    fun `how likely a sound is before any moment of the sleep says what coincidence alone would give`() {
        val stages = listOf(stage(0, 50, SleepStage.LIGHT), stage(50, 60, SleepStage.AWAKE))
        // From 30 s before a voice of 2 s to 90 s after it: 122 s of the 3,000 slept. The second lies in the first's, and the third is of the time awake.
        val voices = SoundNight((0 until 60).map { if (it == 10 || it == 55) minute(it, HeardSound(SoundKind.VOICE, 50, 6, 20)) else minute(it) })
        assertEquals(122 / 3_000.0, voices.wakings(stages).chance, 0.001)
        val twice = SoundNight((0 until 60).map { if (it == 10) minute(it, HeardSound(SoundKind.VOICE, 50, 6, 20), HeardSound(SoundKind.COUGH, 52, 2, 20)) else minute(it) })
        assertEquals(122 / 3_000.0, twice.wakings(stages).chance, 0.001)
        // Half of the night went by without the microphone.
        val half = SoundNight((0 until 60).map { if (it == 10) minute(it, HeardSound(SoundKind.VOICE, 50, 6, 20)) else minute(it, heard = if (it < 25) 240 else 0) })
        assertEquals(122 / 1_500.0, half.wakings(stages).chance, 0.001)
        assertEquals(0, half.wakings(stages).times)
        assertEquals(1, voices.wakings(stages).times)
        assertEquals(Wakings(0, emptyList(), 0.0), voices.wakings(emptyList()))
    }

    private companion object {
        const val BED = 1_798_340_000L
    }
}
