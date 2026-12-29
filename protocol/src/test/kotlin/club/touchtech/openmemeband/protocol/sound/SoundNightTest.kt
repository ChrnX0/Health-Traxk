package club.touchtech.openmemeband.protocol.sound

import club.touchtech.openmemeband.protocol.data.Span
import kotlin.test.Test
import kotlin.test.assertEquals

/** A night made out of its minutes, and how its minutes are kept. */
class SoundNightTest {
    private fun minute(number: Int, vararg sounds: HeardSound, heard: Int = HeardMinute.QUARTERS) = HeardMinute(BED + number * 60, -70, heard, sounds.toList())

    private fun snore(cell: Int, cells: Int = 4, over: Int = 12) = HeardSound(SoundKind.SNORE, cell, cells, over)

    /** Unix milliseconds of a cell of the [number]th minute. */
    private fun at(number: Int, cell: Int) = (BED + number * 60) * 1000 + cell * 320 - 160

    // --- kept ---

    @Test
    fun `a minute comes back from what is kept of it`() {
        val sounds = listOf(
            snore(0), HeardSound(SoundKind.COUGH, 20, 2, 31), HeardSound(SoundKind.VOICE, 60, 127, 0), HeardSound(SoundKind.NOISE, 186, 1, 255),
        ) + NoiseSource.entries.map { HeardSound(SoundKind.NOISE, it.code, 3, 9, it) }
        val kept = minute(0, *sounds.toTypedArray()).packed()
        assertEquals(8 * sounds.size, kept.length)
        assertEquals("0004000c" + "1402011f" + "3c7f0200" + "ba0103ff" + "01030409", kept.take(40))
        assertEquals(sounds, HeardMinute.sounds(kept))
        assertEquals(emptyList(), HeardMinute.sounds(""))
    }

    @Test
    fun `a source that this app doesn't know yet is a noise without a name, and what is cut or damaged is left out`() {
        assertEquals(listOf(HeardSound(SoundKind.NOISE, 1, 2, 5), snore(3)), HeardMinute.sounds("0102fe05" + "0z04000c" + "0304000c" + "0304"))
    }

    @Test
    fun `the codes kept with a night never change`() {
        assertEquals(
            "DOG=1 CAT=2 TRAFFIC=3 ROOSTER=4 SIREN=5 RING=6 BOOM=7 RAIN=8 CRY=9 WATER=10 KNOCK=11 MUSIC=12 LAUGH=13",
            NoiseSource.entries.joinToString(" ") { "$it=${it.code}" },
        )
        assertEquals(listOf(SoundKind.SNORE, SoundKind.COUGH, SoundKind.VOICE, SoundKind.NOISE), SoundKind.entries.toList())
    }

    // --- a night ---

    @Test
    fun `a sound that goes on over the end of a minute is one`() {
        val night = SoundNight(
            listOf(
                minute(0, snore(180, 7, over = 10)), minute(1, snore(0, 3, over = 20), snore(30)),
                minute(2, HeardSound(SoundKind.NOISE, 184, 3, 20)), minute(3, HeardSound(SoundKind.NOISE, 2, 3, 18, NoiseSource.DOG)),
                minute(4, HeardSound(SoundKind.NOISE, 184, 3, 20, NoiseSource.CAT)), minute(5, HeardSound(SoundKind.NOISE, 0, 3, 18, NoiseSource.DOG)),
            ),
        )
        assertEquals(listOf(NightSound(SoundKind.SNORE, at(0, 180), at(1, 3), 20), NightSound(SoundKind.SNORE, at(1, 30), at(1, 34), 12)), night.snores)
        assertEquals(listOf(NoiseSource.DOG, NoiseSource.CAT, NoiseSource.DOG), night.noises.map { it.source })
        assertEquals(NightSound(SoundKind.NOISE, at(2, 184), at(3, 5), 20, NoiseSource.DOG), night.noises.first())
        // Another minute lies between them.
        assertEquals(2, SoundNight(listOf(minute(0, snore(180, 7)), minute(2, snore(0, 3)))).snores.size)
    }

    @Test
    fun `snoring is three snores or more, a breath or two apart`() {
        // The hole between the second and the third is of 12 s, and the one after the fourth of 12.16.
        val night = SoundNight(listOf(minute(0, snore(10), snore(24), snore(65, over = 30, cells = 5), snore(80), snore(122), snore(130)), minute(1)))
        assertEquals(12_000, at(0, 65) - at(0, 28) + 160)
        assertEquals(listOf(SnoringStretch(at(0, 10), at(0, 84), 4, 30)), night.snoring)
        assertEquals(74 * 320L, night.snored)
        assertEquals(6, night.snores.size)
        assertEquals(120_000, night.heard)
    }

    @Test
    fun `a night without snoring has none, and says for how long it was heard`() {
        val night = SoundNight(listOf(minute(0), minute(1, snore(10), snore(20)), minute(2, heard = 60)))
        assertEquals(0L to 135_000L, night.snored to night.heard)
        assertEquals(0L to 0L, SoundNight(emptyList()).let { it.snored to it.heard })
    }

    @Test
    fun `a noise counts when it is loud or has a name`() {
        val night = SoundNight(
            listOf(minute(0, HeardSound(SoundKind.NOISE, 10, 2, 14), HeardSound(SoundKind.NOISE, 40, 2, 15), HeardSound(SoundKind.NOISE, 90, 9, 3, NoiseSource.RAIN))),
        )
        assertEquals(listOf(15, 3), night.noises.map { it.over })
        assertEquals(3, night.sounds.size)
    }

    @Test
    fun `only what was heard in the hours counts, and in some of them its share`() {
        val snores = arrayOf(snore(5), snore(20), snore(40), snore(60), snore(80), snore(100), snore(120), snore(140), snore(160))
        val minutes = listOf(minute(0, *snores), minute(1, *snores, heard = 120), minute(2, *snores))
        // From the middle of the first minute to the middle of the last.
        val night = SoundNight(minutes, Span(BED + 30, BED + 150))
        assertEquals(4 + 9 + 5, night.snores.size)
        assertEquals(30_000L + 30_000 + 30_000, night.heard)
        assertEquals(at(0, 100) to at(2, 84), night.snoring.single().let { it.start to it.end })
        // Half of the first minute's half, and the whole second one, of which a half was heard.
        val some = night.during(listOf(Span(BED, BED + 45), Span(BED + 60, BED + 120)))
        assertEquals(SnoredIn(15_000 + 30_000, (BED + 45) * 1000 - at(0, 100) + 60_000), some)
        assertEquals(SnoredIn(0, 0), night.during(emptyList()))
        assertEquals(SnoredIn(night.heard, night.snored), night.during(listOf(Span(BED - 1000, BED + 1000))))
    }

    private companion object {
        const val BED = 1_798_500_000L
    }
}
