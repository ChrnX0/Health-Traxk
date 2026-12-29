package club.touchtech.openmemeband.protocol.hometest

import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes

/** One try at [OneLegStand], made at a Unix second. [sway] is as in [Sway], in m/s², and null when the phone wasn't held by whoever stood. */
public data class OneLegTry(
    public val at: Long,
    public val eyes: Eyes,
    public val leg: OneLegStand.Leg,
    public val seconds: Double,
    public val sway: Double? = null,
)

/** Tries made one after the other, of which the best counts: three with open eyes and three with closed ones, as the people did whom they are compared with. */
public class OneLegSession private constructor(public val tries: List<OneLegTry>) {
    /** When the first was made. */
    public val at: Long get() = tries.first().at

    /** Null without a try. Of two as long, it is the one with the steadier body. */
    public fun best(eyes: Eyes): OneLegTry? =
        tries.filter { it.eyes == eyes }.maxWithOrNull(compareBy({ it.seconds }, { -(it.sway ?: Double.MAX_VALUE) }))

    public companion object {
        /** So many of a kind, unless one of them reached the end of the time. */
        public const val TRIES: Int = 3

        /** After so long without a try the next one begins a new session. */
        private const val APART_S = 30 * 60L

        /** The newest first. */
        public fun of(tries: List<OneLegTry>): List<OneLegSession> {
            val sorted = tries.sortedBy { it.at }
            val cuts = listOf(0) + sorted.indices.drop(1).filter { sorted[it].at - sorted[it - 1].at > APART_S } + sorted.size
            return cuts.distinct().zipWithNext { from, to -> OneLegSession(sorted.subList(from, to)) }.reversed()
        }

        /** What comes after all the [tries] so far, or null when the session is complete. */
        public fun next(tries: List<OneLegTry>, now: Long): Eyes? {
            val session = of(tries).firstOrNull()?.tries?.takeIf { now - it.last().at <= APART_S }.orEmpty()
            return Eyes.entries.firstOrNull { eyes ->
                val made = session.filter { it.eyes == eyes }
                made.size < TRIES && made.none { it.seconds >= OneLegStand.LONGEST_S }
            }
        }
    }
}
