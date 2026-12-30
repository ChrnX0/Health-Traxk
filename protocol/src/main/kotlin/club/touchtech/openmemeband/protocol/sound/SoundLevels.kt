package club.touchtech.openmemeband.protocol.sound

import kotlin.math.log10

/**
 * How loud each quarter of a second of [sound] is, in dB below the loudest that a microphone can tell, and how loud the room is when nothing happens.
 * A quarter without the least change is one in which nothing reached the app: Android gives such silence while another app has the microphone.
 */
internal class SoundLevels(sound: FloatArray) {
    /** One for each quarter of a second; NaN where nothing was heard. */
    val levels: FloatArray = FloatArray(sound.size / QUARTER) { loudness(sound, it * QUARTER, (it + 1) * QUARTER) }

    /** For how many quarters of a second something was heard. */
    val heard: Int = levels.count { !it.isNaN() }

    /** The level that one quarter of a second in ten stays under. Null when hardly anything was heard. */
    val quiet: Float? = if (heard < FEWEST) null else {
        val sorted = levels.filterNot { it.isNaN() }.sorted()
        val place = (sorted.size - 1) * QUIET
        val below = sorted[place.toInt()]
        val above = sorted[minOf(place.toInt() + 1, sorted.lastIndex)]
        below + (above - below) * (place - place.toInt()).toFloat()
    }

    /** The level of the loudest quarter of a second of those that touch the cells from [from] to [to], not counting that last one. */
    fun loudest(from: Int, to: Int): Float =
        (maxOf(0, at(from))..minOf(levels.lastIndex, at(to))).maxOfOrNull { if (levels[it].isNaN()) Float.NEGATIVE_INFINITY else levels[it] } ?: Float.NEGATIVE_INFINITY

    /** How many dB over the [quiet] the [loudest] one was. */
    fun over(from: Int, to: Int): Int = maxOf(0f, loudest(from, to) - (quiet ?: return 0)).toInt()

    /** Whether something was heard in every quarter of a second that the cell [cell] touches. */
    fun whole(cell: Int): Boolean = (maxOf(0, at(cell))..minOf(levels.lastIndex, at(cell + 1))).none { levels[it].isNaN() }

    /** In which quarter the cell [cell] begins, half a cell before its middle. */
    private fun at(cell: Int): Int = Math.floorDiv(cell * CELL - CELL / 2, QUARTER)

    internal companion object {
        const val QUARTER: Int = SoundPicture.RATE / 4

        /** The points of the sound in one cell of [SoundNetwork], 0.32 s. */
        const val CELL: Int = SoundPicture.STEP * SoundNetwork.COLUMNS / SoundNetwork.CELLS

        /** Ten seconds. With less, what is quiet for the room isn't known. */
        private const val FEWEST = 40
        private const val QUIET = 0.1
        private const val LEAST = 1e-13

        /** How loud [sound] is from one of its points up to another. NaN where it never changes, and so is no sound. */
        fun loudness(sound: FloatArray, from: Int, until: Int): Float {
            var sum = 0.0
            for (i in from until until) sum += sound[i]
            val middle = sum / (until - from)
            var power = 0.0
            for (i in from until until) power += (sound[i] - middle) * (sound[i] - middle)
            return if (power == 0.0) Float.NaN else (10 * log10(power / (until - from) + LEAST)).toFloat()
        }
    }
}
