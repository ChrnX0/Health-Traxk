package club.touchtech.openmemeband.protocol.sound

/** What a sound of the night was. */
public enum class SoundKind { SNORE, COUGH, VOICE, NOISE }

/**
 * What a noise came from, where the app tells it well enough to say so. The [code] is what is kept, so it never changes and is never given to another.
 * AudioSet has so many [labels] for it, which stand in the network's file in this order, and the network has to be [sure] of one of them. One that
 * [lasts] may go on all night, and is then part of the room's own quiet. Any other has to stand out from it.
 *
 * Three may sound like a snore: a cat that purrs, a dog that growls, an engine. To say that a snore is rather one of these, the network has to be as sure of
 * it as [growl], and more than [times] as sure as of a snore.
 */
public enum class NoiseSource(
    public val code: Int, internal val labels: Int, private val sure: Float, private val lasts: Boolean = false, private val growl: Float? = null, private val times: Int = 1,
) {
    DOG(1, 5, 0.4f, growl = 0.2f, times = 2), CAT(2, 5, 0.45f, growl = 0.2f, times = 2), TRAFFIC(3, 15, 0.25f, lasts = true, growl = 0.1f), ROOSTER(4, 2, 0.2f),
    SIREN(5, 5, 0.3f), RING(6, 14, 0.2f), BOOM(7, 7, 0.4f), RAIN(8, 3, 0.1f, lasts = true), CRY(9, 3, 0.2f), WATER(10, 2, 0.15f, lasts = true),
    KNOCK(11, 2, 0.2f), MUSIC(12, 1, 0.6f, lasts = true),

    /** A laugh. Found less than the others are sure of: on recordings laid into a quiet room nothing else got even a twentieth. */
    LAUGH(13, 6, 0.05f);

    internal companion object {
        /** So many dB over the quiet of the room stand out from it. */
        private const val STANDS_OUT = 8

        /** So many of AudioSet's labels are of speech. They stand in the network's file after those of the sources and before the one of a snore. */
        const val SPEECH: Int = 6

        fun of(code: Int): NoiseSource? = entries.firstOrNull { it.code == code }

        /**
         * What a noise [over] dB above the quiet came from, by how sure the network is of each of its [names]: of those it is sure enough of, the one that it
         * is the most beyond.
         */
        fun told(names: FloatArray, over: Int): NoiseSource? = most(names).filterKeys { it.lasts || over >= STANDS_OUT }
            .mapValues { (source, most) -> most / source.sure }.filterValues { it >= 1 }.maxByOrNull { it.value }?.key

        /** Whether, by the same [names], what was taken for a snore is rather one of the sounds that [growl]. The last of the names is the snore's own. */
        fun growls(names: FloatArray): Boolean = most(names).any { (source, most) -> source.growl != null && most >= source.growl && most > source.times * names.last() }

        /** Whether, by the same [names], what was taken for a voice is one, and no snore that sounds like it. */
        fun speaks(names: FloatArray): Boolean {
            val speech = (names.lastIndex - SPEECH until names.lastIndex).maxOf { names[it] }
            return speech >= 0.3f && names.last() <= 1.5f * speech
        }

        /** How sure the network is of each source: as sure as of the most certain of its labels. */
        private fun most(names: FloatArray): Map<NoiseSource, Float> {
            var first = 0
            return entries.associateWith { source -> (first until first + source.labels).maxOf { names[it] }.also { first += source.labels } }
        }
    }
}

/**
 * One sound of a minute. It began at the [cell]th of the minute's 187 moments, 0.32 s apart, and lasted [cells] of them. At its loudest it was [over] dB
 * above the quiet of the room.
 */
public data class HeardSound(val kind: SoundKind, val cell: Int, val cells: Int, val over: Int, val source: NoiseSource? = null)

/**
 * What the microphone heard in the minute that began at [at] (Unix seconds). Of the sound itself nothing is left, only what it was and when.
 *
 * [quiet] is how loud the room was when nothing happened, in dB below the loudest that this microphone can tell, and says nothing about another phone's.
 * It is null for a minute in which too little came to tell.
 * [heard] is for how many of the minute's 240 quarters of a second any sound came at all: none does while another app has the microphone.
 */
public data class HeardMinute(val at: Long, val quiet: Int?, val heard: Int, val sounds: List<HeardSound>) {
    /** The sounds as they are kept: for each, two hexadecimal digits for the cell, the cells, what it was and how loud. */
    public fun packed(): String = sounds.joinToString("") { sound ->
        val what = if (sound.kind == SoundKind.NOISE) NOISE + (sound.source?.code ?: 0) else sound.kind.ordinal
        listOf(sound.cell, sound.cells, what, sound.over).joinToString("") { it.coerceIn(0, 255).toString(16).padStart(2, '0') }
    }

    public companion object {
        public const val SECONDS: Long = 60

        /** How many quarters of a second there are in a minute. */
        public const val QUARTERS: Int = 240

        private val NOISE = SoundKind.NOISE.ordinal
        private const val DIGITS = 8

        /** The sounds that [packed] kept. A noise from something that this version of the app doesn't know is one without a name. */
        public fun sounds(packed: String): List<HeardSound> = packed.chunked(DIGITS).filter { it.length == DIGITS }.mapNotNull { text ->
            val numbers = text.chunked(2).map { it.toIntOrNull(16) ?: return@mapNotNull null }
            val (cell, cells, what, over) = numbers
            HeardSound(SoundKind.entries.getOrElse(what) { SoundKind.NOISE }, cell, cells, over, if (what > NOISE) NoiseSource.of(what - NOISE) else null)
        }
    }
}
