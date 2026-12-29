package club.touchtech.openmemeband.protocol.hometest

/** One [SixMinuteWalk] as it is kept, begun at a Unix second. */
public data class WalkDone(
    public val at: Long,
    public val walked: Walked,
    public val body: WalkBody.Told,
    /** Null when the satellites measured it. */
    public val course: Course? = null,
    /** How hard it was, from 0 to 10, as whoever walked said after it. */
    public val effort: Int? = null,
) {
    /** So many metres long, and walked so many times from one end to the other. */
    public data class Course(public val lengthM: Double, public val lengths: Int)
}

/** Walks made one after the other, of which the longest counts: most people get further the second time. */
public class WalkSession private constructor(public val walks: List<WalkDone>) {
    /** When the first was begun. */
    public val at: Long get() = walks.first().at

    public val best: WalkDone get() = walks.maxBy { it.walked.metres }

    public companion object {
        /** A walk begun later than this after the one before it is of another session. */
        public const val APART_S: Long = 3 * 3600L

        /** The newest first. */
        public fun of(walks: List<WalkDone>): List<WalkSession> = walks.inTurns(APART_S) { it.at }.map(::WalkSession)

        /** The last one of [all] before this [session] that can be held against it: a course of another length, or none at all, makes another walk of it. */
        public fun before(session: WalkSession, all: List<WalkSession>): WalkSession? =
            all.filter { it.at < session.at && it.best.course?.lengthM == session.best.course?.lengthM }.maxByOrNull { it.at }
    }
}
