package club.touchtech.openmemeband.protocol.sound

/**
 * Makes the sounds of a minute out of how sure the network is of each of its moments ([kinds], as [SoundNetwork.kinds] tells them), of how loud each was
 * ([levels]) and of what it calls a run of them ([names], as [SoundNetwork.names] does).
 */
internal class SoundRuns(private val kinds: FloatArray, private val levels: SoundLevels, private val names: (IntRange) -> FloatArray) {
    private val cells = kinds.size / SoundNetwork.KINDS

    /**
     * A sound goes on while the network finds it at least [likely], with holes of up to [gap] moments, and is told only if somewhere in it the network is
     * [sure]. It has to be [over] dB above the quiet of the room at its loudest.
     */
    private enum class Rule(val kind: SoundKind, val line: Int, val sure: Float, val likely: Float, val gap: Int, val over: Int) {
        SNORE(SoundKind.SNORE, SoundNetwork.SNORE, 0.5f, 0.3f, 1, 0),
        COUGH(SoundKind.COUGH, SoundNetwork.COUGH, 0.95f, 0.3f, 6, 8),
        VOICE(SoundKind.VOICE, SoundNetwork.VOICE, 0.5f, 0.3f, 6, 6),
        NOISE(SoundKind.NOISE, SoundNetwork.NOISE, 0.5f, 0.3f, 3, 0),
    }

    /** The sounds of the minute by when they began. */
    fun sounds(): List<HeardSound> {
        val taken = runs(Rule.SNORE, ::sureOf).filterNot(::faint)
        val growls = growls(taken)
        val voices = runs(Rule.VOICE, ::sureOf).filter { NoiseSource.speaks(names(it)) }
        val told = listOf(Rule.SNORE to taken - growls, Rule.COUGH to runs(Rule.COUGH, ::sureOf), Rule.VOICE to voices)
            .flatMap { (rule, runs) -> runs.map { heard(rule, it) }.filter { it.over >= rule.over } }
        val noises = noises(told, growls).filterNot { noise -> noise.source == null && told.any { afterIt(noise, it) } }
        return (told + noises).sortedWith(compareBy(HeardSound::cell, HeardSound::kind))
    }

    private fun sureOf(rule: Rule, cell: Int) = kinds[rule.line * cells + cell]

    /**
     * Whether a [snore] hardly stands out from the room and is none at all to the whole network. The hum of a CPAP that goes up and down with the breath, and
     * the whistle of its mask, sound like that to the app's own layers. Of the snores in nights without one, only one in 170 does.
     */
    private fun faint(snore: IntRange) = levels.over(snore.first, snore.last + 1) < FAINT && names(snore).last() < NO_SNORE

    /**
     * Those of the [snores] that a cat, a dog or an engine made, by what the whole network calls them. It knows a snore less well than the app's own layers
     * do, so its word only stands where it says so of at least half of the minute's snoring: what purrs goes on with it, breath after breath.
     */
    private fun growls(snores: List<IntRange>): Set<IntRange> {
        val growls = snores.filter { NoiseSource.growls(names(it)) }
        return if (growls.sumOf { it.count() } * 2 >= snores.sumOf { it.count() }) growls.toSet() else emptySet()
    }

    /**
     * What is left once the sounds that were [told] are taken away. Where the microphone was given to another app or came back from it the sound breaks off or
     * starts all at once: that is no noise of the room.
     */
    private fun noises(told: List<HeardSound>, growls: Set<IntRange>): List<HeardSound> {
        val taken = BooleanArray(cells)
        for (sound in told) taken.fill(true, sound.cell, sound.cell + sound.cells)
        val growling = BooleanArray(cells)
        for (run in growls) growling.fill(true, run.first, run.last + 1)
        return runs(Rule.NOISE) { rule, cell ->
            when {
                taken[cell] || !levels.whole(cell) -> 0f
                growling[cell] || loud(cell) -> 1f
                else -> sureOf(rule, cell)
            }
        }.map { run -> heard(Rule.NOISE, run).let { it.copy(source = NoiseSource.told(names(run), it.over)) } }
    }

    /** What is loud is a noise whatever the network makes of it, unless it could be the tail of a snore or a breath. */
    private fun loud(cell: Int) =
        levels.over(cell, cell + 1) >= LOUD && sureOf(Rule.SNORE, cell) < Rule.SNORE.likely && kinds[SoundNetwork.BREATH * cells + cell] < BREATHES

    /** Whoever breathes out after a snore may whistle or blow. What comes that soon after a [snore] and is no louder is taken for that. */
    private fun afterIt(noise: HeardSound, snore: HeardSound) =
        snore.kind == SoundKind.SNORE && noise.cell - (snore.cell + snore.cells) in 0..AFTER && noise.over <= snore.over

    private fun heard(rule: Rule, run: IntRange) = HeardSound(rule.kind, run.first, run.last - run.first + 1, levels.over(run.first, run.last + 1))

    private fun runs(rule: Rule, sure: (Rule, Int) -> Float): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        for (cell in 0 until cells) {
            if (sure(rule, cell) < rule.likely) continue
            val last = runs.lastOrNull()
            if (last != null && cell - last.last - 1 <= rule.gap) runs[runs.lastIndex] = last.first..cell else runs += cell..cell
        }
        return runs.filter { run -> run.any { sure(rule, it) >= rule.sure } }
    }

    companion object {
        /** So many dB over the quiet of the room is loud. */
        private const val LOUD = 20

        /** Under so many dB over the quiet of the room a snore is faint. */
        private const val FAINT = 5

        /** Less sure than this of a snore, the whole network finds that it is none. */
        private const val NO_SNORE = 0.01f

        /** From here on a moment may be a breath. */
        private const val BREATHES = 0.3f

        /** The moments after a snore in which the breath out begins: 2.9 s. */
        private const val AFTER = 9

        /** The moments that the longest hole in a sound of this [kind] has. */
        fun gap(kind: SoundKind): Int = Rule.entries.first { it.kind == kind }.gap
    }
}
