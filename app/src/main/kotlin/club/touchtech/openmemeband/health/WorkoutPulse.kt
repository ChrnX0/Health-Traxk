package club.touchtech.openmemeband.health

/**
 * Where the pulse of a workout comes from. The workout's own messages (8/50) may bring none, and then it has to come from the
 * band's general live stream (8/47). That one costs the band battery, so it is asked for only then.
 *
 * Not thread safe. The times are those of a clock that goes on while the phone sleeps.
 */
internal class WorkoutPulse(
    /** True: the general stream is needed. Said again while it stays silent. False: no longer. */
    private val onNeeded: (Boolean) -> Unit,
) {
    /** When the workout's own messages last brought one. */
    var ownAt: Long? = null
        private set

    /** Since when they have brought one without a gap. */
    private var steadySince = 0L

    /** From when on they could have brought the first. */
    private var dueSince = 0L

    /** The last one of the general stream and when it came. */
    private var other: Pair<Long, Int>? = null

    /** Whether the general stream is asked for now. */
    var needed = false
        private set
    private var askedAt = 0L

    fun begin(now: Long) {
        ownAt = null
        other = null
        dueSince = now
    }

    /** A message of the workout, with or without a pulse. Returns the pulse of this moment. */
    fun own(now: Long, bpm: Int?): Int? {
        if (bpm == null) return other?.takeIf { now - it.first <= SAME_MOMENT_MS }?.second
        if (ownAt?.let { now - it <= WAIT_MS } != true) steadySince = now
        ownAt = now
        return bpm
    }

    /** One of the general stream. Returns whether it counts: the workout's own come first. */
    fun other(now: Long, bpm: Int): Boolean {
        other = now to bpm
        return ownAt?.let { now - it <= SAME_MOMENT_MS } != true
    }

    /** Asks for the general stream while the workout's own messages bring none, and lets it go once they do. */
    fun look(now: Long) {
        val last = ownAt
        when {
            now - (last ?: dueSince) > WAIT_MS ->
                if (!needed || now - maxOf(askedAt, other?.first ?: 0L) > ASK_AGAIN_MS) ask(now)
            // One pulse now and then would switch the other stream on and off all the time.
            last != null && now - steadySince >= STEADY_MS -> letGo()
        }
    }

    fun ask(now: Long) {
        needed = true
        askedAt = now
        onNeeded(true)
    }

    fun letGo() {
        if (!needed) return
        needed = false
        onNeeded(false)
    }

    companion object {
        /** What can be a person's pulse; the band sends 0 while it is still measuring. */
        val POSSIBLE = 25..250

        /** From this age on a pulse is no longer the current one. */
        const val OLD_MS = 20_000L

        /** Two messages this close speak of the same moment. */
        const val SAME_MOMENT_MS = 5_000L

        /** How long the workout's own messages may bring none before the general stream is asked for. */
        private const val WAIT_MS = 8_000L
        private const val ASK_AGAIN_MS = 30_000L
        private const val STEADY_MS = 30_000L
    }
}
