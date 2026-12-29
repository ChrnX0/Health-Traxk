package club.touchtech.openmemeband.sounds

import android.os.SystemClock
import club.touchtech.openmemeband.protocol.sound.HeardMinute
import club.touchtech.openmemeband.protocol.sound.NightEar
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Reads a microphone into whole minutes, each with the moment it began at. What the microphone didn't give stays silent in its place, so that nothing
 * after a hole is told too early. A minute goes on from the one before it by the points that came, since a second of the microphone isn't quite one of
 * the clock's, and only when the two are too far apart does it begin where the clock says.
 */
internal class MinuteReader(
    private val open: () -> Microphone?,
    /** Goes on while the phone sleeps, in milliseconds. */
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    /** The time of day, in Unix milliseconds. */
    private val wall: () -> Long = System::currentTimeMillis,
    private val pause: (Long) -> Unit = Thread::sleep,
    /** What just came: so many points of the sound from a place in it. None each time that it asked for the microphone and there is none. */
    private val onHeard: (FloatArray, Int, Int) -> Unit = { _, _, _ -> },
) {
    /** When the first minute begins, in Unix seconds. */
    val start: Long = (wall() / 1000.0).roundToLong()

    @Volatile private var going = true

    /** The minute begun is handed over as it is, and no other begins. */
    fun stop() {
        going = false
    }

    /**
     * Reads until [stop], or until there was no microphone for [LOST_MS] and it gives up, which is false. Each minute goes to [done] with the Unix second
     * it began at, in what [free] lent for it. Null, and the minute isn't heard: who tells the minutes is too far behind.
     */
    fun read(free: () -> FloatArray?, done: (Long, FloatArray?) -> Unit): Boolean {
        var microphone: Microphone? = null
        var lost: Long? = null
        val unheard by lazy { FloatArray(CHUNK) }
        try {
            var began = elapsed()
            var at = start
            while (going) {
                val sound = free()?.also { it.fill(0f) }
                var filled = 0
                var behind = Long.MAX_VALUE
                while (going && filled < NightEar.POINTS) {
                    val now = microphone ?: open()?.also {
                        microphone = it
                        lost = null
                        filled = place(filled, began)
                    }
                    if (now == null) {
                        val since = lost ?: elapsed().also { lost = it }
                        onHeard(unheard, 0, 0)
                        if (elapsed() - since >= LOST_MS) return false
                        pause(AGAIN_MS)
                        filled = place(filled, began)
                        continue
                    }
                    val count = minOf(CHUNK, NightEar.POINTS - filled)
                    if (now.read(sound ?: unheard, if (sound == null) 0 else filled, count)) {
                        onHeard(sound ?: unheard, if (sound == null) 0 else filled, count)
                        filled += count
                        behind = minOf(behind, elapsed() - began - filled / POINTS_MS)
                    } else {
                        now.close()
                        microphone = null
                        // Whatever part of it came in is of no known moment.
                        sound?.fill(0f, filled, filled + count)
                        filled = place(filled, began)
                    }
                }
                if (filled >= WORTH) done(at, sound)
                began += HeardMinute.SECONDS * 1000
                // At its best the reading was so far from the clock: points were lost, or the two went apart little by little.
                if (behind != Long.MAX_VALUE && abs(behind) > APART_MS) began += behind
                if (elapsed() - began > HeardMinute.SECONDS * 1000) began = elapsed()
                val clock = wall() - (elapsed() - began)
                at += HeardMinute.SECONDS
                if (abs(clock - at * 1000) > APART_MS) at = (clock / 1000.0).roundToLong()
            }
            return true
        } finally {
            microphone?.close()
        }
    }

    /** Where in the minute that [began] the sound goes on now, which is never before what is [filled]. */
    private fun place(filled: Int, began: Long) = ((elapsed() - began) * POINTS_MS).coerceIn(filled.toLong(), NightEar.POINTS.toLong()).toInt()

    companion object {
        private const val POINTS_MS = NightEar.RATE / 1000

        /** So much is read at a time: half a second. */
        const val CHUNK = NightEar.RATE / 2

        /** The last minute is told from here on: five seconds. */
        private const val WORTH = NightEar.RATE * 5

        private const val APART_MS = 2_000L

        /** How long to wait before asking for the microphone again, and for how long it may be gone. */
        private const val AGAIN_MS = 2_000L
        const val LOST_MS = 120_000L
    }
}
