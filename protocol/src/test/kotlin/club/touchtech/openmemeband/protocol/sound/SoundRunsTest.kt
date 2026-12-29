package club.touchtech.openmemeband.protocol.sound

import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals

/** The sounds of a minute, made out of what the network finds in each of its moments. */
class SoundRunsTest {
    private val cells = NightEar.CELLS

    /** How sure the network is of one thing in some moments, one after the other from [from] on. */
    private class Sure(val line: Int, val from: Int, vararg val values: Double)

    /**
     * The minute of a room in which [louder] has, for each quarter of a second that isn't quiet, how many dB over the quiet it is. To the whole network
     * all that it hears may be a snore, unless [names] has something else for a run.
     */
    private fun told(vararg sure: Sure, louder: Map<Int, Double> = emptyMap(), names: (IntRange) -> FloatArray = { called(snore = 0.5) }): List<HeardSound> {
        val kinds = FloatArray(SoundNetwork.KINDS * cells)
        for (one in sure) one.values.forEachIndexed { i, value -> kinds[one.line * cells + one.from + i] = value.toFloat() }
        val sound = FloatArray(NightEar.POINTS) { i ->
            val strong = 0.001 * 10.0.pow((louder[i / SoundLevels.QUARTER] ?: 0.0) / 20)
            (if (i % 2 == 0) strong else -strong).toFloat()
        }
        return SoundRuns(kinds, SoundLevels(sound), names).sounds()
    }

    /** What the network calls a run: how sure it is of the second label of each source, of the last one of speech, and of a snore. */
    private fun called(vararg sure: Pair<NoiseSource, Double>, speech: Double = 0.0, snore: Double = 0.0): FloatArray {
        val names = FloatArray(NoiseSource.entries.sumOf { it.labels } + NoiseSource.SPEECH + 1)
        for ((source, value) in sure) names[NoiseSource.entries.takeWhile { it != source }.sumOf { it.labels } + minOf(1, source.labels - 1)] = value.toFloat()
        names[names.lastIndex - 1] = speech.toFloat()
        names[names.lastIndex] = snore.toFloat()
        return names
    }

    /** The quarters of a second that the [count] cells from [from] on touch, each [over] dB over the quiet. */
    private fun loud(from: Int, count: Int, over: Double) =
        (Math.floorDiv(from * SoundLevels.CELL - SoundLevels.CELL / 2, SoundLevels.QUARTER)..((from + count) * SoundLevels.CELL - SoundLevels.CELL / 2) / SoundLevels.QUARTER).associateWith { over }

    @Test
    fun `a snore goes on while the network finds it likely, over a hole of one moment, and has to be sure somewhere`() {
        assertEquals(
            listOf(HeardSound(SoundKind.SNORE, 10, 5, 0), HeardSound(SoundKind.SNORE, 40, 1, 0)),
            told(
                Sure(SoundNetwork.SNORE, 10, 0.3, 0.6, 0.1, 0.4, 0.3),
                Sure(SoundNetwork.SNORE, 40, 0.5, 0.2, 0.2, 0.4),
                Sure(SoundNetwork.SNORE, 60, 0.49, 0.49, 0.49),
            ),
        )
    }

    @Test
    fun `a faint snore that is none to the whole network isn't told`() {
        fun told(over: Double, snore: Double) =
            told(Sure(SoundNetwork.SNORE, 30, 0.9, 0.9, 0.9), louder = loud(30, 3, over), names = { called(snore = snore) }).map { it.kind }
        assertEquals(emptyList(), told(over = 4.5, snore = 0.009))
        assertEquals(listOf(SoundKind.SNORE), told(over = 4.5, snore = 0.011))
        assertEquals(listOf(SoundKind.SNORE), told(over = 5.5, snore = 0.0))
    }

    @Test
    fun `a cough has to be certain and loud, and a voice louder than the room`() {
        val cough = Sure(SoundNetwork.COUGH, 20, 0.96, 0.5)
        assertEquals(emptyList(), told(cough, louder = loud(20, 2, 7.5)))
        assertEquals(listOf(HeardSound(SoundKind.COUGH, 20, 2, 8)), told(cough, louder = loud(20, 2, 8.5)))
        assertEquals(emptyList(), told(Sure(SoundNetwork.COUGH, 20, 0.94, 0.94), louder = loud(20, 2, 15.5)))
        val voice = Sure(SoundNetwork.VOICE, 80, 0.5, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.4)
        assertEquals(emptyList(), told(voice, louder = loud(80, 8, 5.5), names = { called(speech = 0.9) }))
        assertEquals(listOf(HeardSound(SoundKind.VOICE, 80, 8, 6)), told(voice, louder = loud(80, 8, 6.5), names = { called(speech = 0.9) }))
    }

    @Test
    fun `a snore that sounds like a voice is none`() {
        fun told(speech: Double, snore: Double) =
            told(Sure(SoundNetwork.VOICE, 80, 0.9, 0.9), louder = loud(80, 2, 9.5), names = { called(speech = speech, snore = snore) }).map { it.kind }
        assertEquals(listOf(SoundKind.VOICE), told(speech = 0.31, snore = 0.0))
        assertEquals(emptyList(), told(speech = 0.29, snore = 0.0))
        assertEquals(listOf(SoundKind.VOICE), told(speech = 0.6, snore = 0.89))
        assertEquals(emptyList(), told(speech = 0.6, snore = 0.91))
    }

    @Test
    fun `what is loud is a noise, whatever the network makes of it, unless it may be a breath`() {
        // The quarter of a second from 24.5 s on lies in one cell, whose middle is 24.64 s.
        assertEquals(listOf(HeardSound(SoundKind.NOISE, 77, 1, 20)), told(louder = mapOf(98 to 20.5)))
        assertEquals(emptyList(), told(louder = mapOf(98 to 19.5)))
        assertEquals(emptyList(), told(Sure(SoundNetwork.BREATH, 77, 0.4), louder = mapOf(98 to 20.5)))
        assertEquals(emptyList(), told(Sure(SoundNetwork.SNORE, 77, 0.4), louder = mapOf(98 to 20.5)))
    }

    @Test
    fun `what was told isn't a noise as well`() {
        val both = arrayOf(Sure(SoundNetwork.SNORE, 30, 0.9, 0.9, 0.9), Sure(SoundNetwork.NOISE, 30, 0.9, 0.9, 0.9))
        assertEquals(listOf(HeardSound(SoundKind.SNORE, 30, 3, 0)), told(*both))
    }

    @Test
    fun `the breath out after a snore is no noise, unless it is louder or comes too late`() {
        val snore = Sure(SoundNetwork.SNORE, 30, 0.9, 0.9, 0.9)
        fun after(cell: Int, over: Double) = told(snore, Sure(SoundNetwork.NOISE, cell, 0.9, 0.9), louder = loud(30, 3, 10.5) + loud(cell, 2, over)).map { it.kind }
        assertEquals(listOf(SoundKind.SNORE), after(42, 10.5))
        assertEquals(listOf(SoundKind.SNORE, SoundKind.NOISE), after(42, 11.5))
        assertEquals(listOf(SoundKind.SNORE, SoundKind.NOISE), after(43, 10.5))
    }

    @Test
    fun `what is rather a cat than a snore is a noise, where at least half of the snoring is`() {
        val snores = arrayOf(Sure(SoundNetwork.SNORE, 20, *DoubleArray(6) { 0.9 }), Sure(SoundNetwork.SNORE, 60, 0.9, 0.9, 0.9), Sure(SoundNetwork.SNORE, 100, 0.9, 0.9, 0.9))
        fun told(cat: Double, snore: Double, from: Int) =
            told(*snores, louder = loud(20, 6, 8.5), names = { if (it.first == from) called(NoiseSource.CAT to cat, snore = snore) else called(snore = 0.9) })
                .map { Triple(it.kind, it.cell, it.source) }
        val all = listOf(20, 60, 100).map { Triple(SoundKind.SNORE, it, null) }
        assertEquals(listOf(Triple(SoundKind.NOISE, 20, NoiseSource.CAT)) + all.drop(1), told(cat = 0.5, snore = 0.2, from = 20))
        // It takes less to say that it is no snore than to say that it is a cat.
        assertEquals(listOf(Triple(SoundKind.NOISE, 20, null)) + all.drop(1), told(cat = 0.4, snore = 0.15, from = 20))
        // Snoring a third of the time under a purr, or a cat that the network is hardly surer of than of a snore.
        assertEquals(all, told(cat = 0.5, snore = 0.2, from = 60))
        assertEquals(all, told(cat = 0.5, snore = 0.25, from = 20))
        assertEquals(all, told(cat = 0.19, snore = 0.0, from = 20))
    }

    @Test
    fun `a noise goes by the name that is the furthest beyond what it takes to say it, if any is`() {
        fun source(vararg sure: Pair<NoiseSource, Double>, over: Double = 8.5) =
            told(Sure(SoundNetwork.NOISE, 50, 0.9, 0.9), louder = loud(50, 2, over), names = { called(*sure) }).single().source
        assertEquals(NoiseSource.RAIN, source(NoiseSource.DOG to 0.55, NoiseSource.RAIN to 0.15))
        assertEquals(NoiseSource.DOG, source(NoiseSource.DOG to 0.4, NoiseSource.RAIN to 0.09))
        assertEquals(null, source(NoiseSource.DOG to 0.39, NoiseSource.MUSIC to 0.59))
        // What is hardly louder than the room has only the names of what may go on all night.
        assertEquals(null, source(NoiseSource.DOG to 0.9, over = 7.5))
        assertEquals(NoiseSource.RAIN, source(NoiseSource.DOG to 0.9, NoiseSource.RAIN to 0.15, over = 7.5))
    }
}
