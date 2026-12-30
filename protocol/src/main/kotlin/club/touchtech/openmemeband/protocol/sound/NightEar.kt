package club.touchtech.openmemeband.protocol.sound

import kotlin.math.pow

/**
 * Tells what the phone's microphone heard in a minute of the night. Everything is worked out on the phone, and nothing of the sound is kept.
 */
public object NightEar {
    /** How many points of sound a second it takes, each from -1 to 1. */
    public const val RATE: Int = SoundPicture.RATE

    /** The points of the minute that it takes at a time. */
    public const val POINTS: Int = RATE * HeardMinute.SECONDS.toInt()

    /**
     * Which network and rules these are. It goes up with each change of what is told of the same sound, and is kept with a night, so that nights heard by
     * different ones can be told apart.
     */
    public const val VERSION: Int = 1

    /** The moments of a minute that are told. A sixth of a second at each end of it isn't. */
    internal const val CELLS: Int = 187

    /** The moment at which each look of the network at the minute begins. The last one looks again at some moments of the one before, and its word stands. */
    private val LOOKS = intArrayOf(0, 32, 64, 96, 128, CELLS - SoundNetwork.CELLS)

    /**
     * The network learnt from rooms made as loud as this when nothing happens, in dB below the loudest there is, and a phone on a table hears less than
     * that. Without it, it finds half as many snores on a phone that hears 20 dB less.
     */
    private const val QUIET_DB = -45f

    /** No quarter of a second of a look is made louder than this. Whatever is so far over the quiet of the room holds back its own look and no other. */
    private const val FULL_DB = 0f

    /** What was heard in the minute from [at] (Unix seconds) on, whose [sound] has [POINTS] points. */
    public fun hear(at: Long, sound: FloatArray): HeardMinute {
        require(sound.size == POINTS)
        val levels = SoundLevels(sound)
        val quiet = levels.quiet ?: return HeardMinute(at, null, levels.heard, emptyList())
        val maps = look(sound, levels, quiet)
        return HeardMinute(at, quiet.toInt(), levels.heard, SoundRuns(SoundNetwork.kinds(maps, CELLS), levels) { names(maps, it) }.sounds())
    }

    /** How loud [sound] is from one of its points up to another, in dB below the loudest there is. Null when it is no sound at all, which no room is. */
    public fun loudness(sound: FloatArray, from: Int, until: Int): Float? = SoundLevels.loudness(sound, from, until).takeUnless { it.isNaN() }

    /** What the network tells of each moment of [sound], which is made louder until its [quiet] is [QUIET_DB]: for each of its lines and rows, all [CELLS]. */
    internal fun look(sound: FloatArray, levels: SoundLevels, quiet: Float): FloatArray {
        val maps = FloatArray(SoundNetwork.LINES * SoundNetwork.HEIGHT * CELLS)
        for (first in LOOKS) {
            val louder = minOf(QUIET_DB - quiet, FULL_DB - levels.loudest(first, first + SoundNetwork.CELLS))
            val seen = SoundNetwork.of(SoundPicture.of(sound, first * SoundLevels.CELL, SoundNetwork.COLUMNS, 10f.pow(louder / 20)))
            for (row in 0 until SoundNetwork.LINES * SoundNetwork.HEIGHT) {
                seen.copyInto(maps, row * CELLS + first, row * SoundNetwork.CELLS, (row + 1) * SoundNetwork.CELLS)
            }
        }
        return maps
    }

    /** What the network calls [run], by its [maps]. It learnt to name sounds from ten seconds at a time, so it is asked about those around the run. */
    private fun names(maps: FloatArray, run: IntRange): FloatArray {
        val first = ((run.first + run.last + 1) / 2 - SoundNetwork.CELLS / 2).coerceIn(0, CELLS - SoundNetwork.CELLS)
        return SoundNetwork.names(
            FloatArray(SoundNetwork.LINES) { line ->
                var sum = 0f
                for (row in 0 until SoundNetwork.HEIGHT) {
                    val from = (line * SoundNetwork.HEIGHT + row) * CELLS + first
                    for (cell in from until from + SoundNetwork.CELLS) sum += maps[cell]
                }
                sum / (SoundNetwork.HEIGHT * SoundNetwork.CELLS)
            },
        )
    }
}
