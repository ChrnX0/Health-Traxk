package club.touchtech.openmemeband.protocol.activity

/**
 * Which of two recorded sleeps stays when they cover the same time. The band sends one night more than once, from
 * several of its files and with edges that move, and an import can hold it too.
 */
public object SleepOverlap {
    /**
     * A recorded sleep. [rank] is how good its source is, higher being better; [staged] is whether it has stages; [pulse] is whether the
     * [band] it comes from felt one that night. An import comes from no band.
     */
    public data class Session(
        val start: Long,
        val end: Long,
        val rank: Int,
        val staged: Boolean,
        val band: Int? = null,
        val pulse: Boolean = false,
    ) {
        internal val length: Long get() = end - start
    }

    /**
     * Whether two sleeps are records of the same stretch: they share at least half of the shorter one. A nap that
     * begins as the night ends, or shares a few minutes with it, is another sleep.
     */
    public fun clash(a: Session, b: Session): Boolean {
        val shared = minOf(a.end, b.end) - maxOf(a.start, b.start)
        return shared > 0 && shared * 2 >= minOf(a.length, b.length)
    }

    /**
     * Whether [new] takes the place of [old], which it [clash]es with. Of two bands the one that felt a pulse was on the wrist, and
     * the other's night is of the desk it lay on. A piece never replaces a night more than twice as long, however good its
     * source. Otherwise the better source wins, and the later record between equals.
     */
    public fun replaces(new: Session, old: Session): Boolean = when {
        new.pulse != old.pulse && new.band != null && old.band != null && new.band != old.band -> new.pulse
        outweighs(old, new) -> false
        outweighs(new, old) -> true
        else -> new.rank >= old.rank
    }

    /** Time in bed without stages says too little to win by its length over a sleep that has them. */
    private fun outweighs(a: Session, b: Session) = a.length > b.length * 2 && (a.staged || !b.staged)
}
