package club.touchtech.openmemeband.protocol.activity

/** A weight and when it was known, in epoch seconds. [app] tells who measured it: a scale's app, or the scale itself. Null when the user typed it. */
public data class Weighing(val kg: Float, val at: Long, val app: String? = null)

/**
 * The two ways a weight comes in: typed in the profile, or measured by a scale, which this phone reads itself or whose app writes to
 * Health Connect. Only the newest of the two counts, wherever the weight is shown, used or sent to the band.
 */
public data class Weights(
    val typed: Weighing? = null,
    /** The last one measured, kept while a typed one is newer. */
    val measured: Weighing? = null,
) {
    /** Of two from the same moment, the one that says where it came from. */
    public val now: Weighing? get() = listOfNotNull(measured, typed).maxByOrNull { it.at }

    /** With [kg] typed at [at]: from then on it is the one that counts. The same as the one that already does is no news, so a scale's stays the scale's. */
    public fun typing(kg: Float, at: Long): Weights = if (kg == now?.kg) this else copy(typed = Weighing(kg, maxOf(at, (measured?.at ?: 0L) + 1)))

    /** For when what another app measured has to be forgotten: the weight stays, as the user's own, and nothing says where it came from. */
    public fun own(): Weights = Weights(now?.copy(app = null))

    /**
     * The weight on a day that ended at [until], out of all that scales [measured] too: the last one known by then, or the first of all
     * on the days before it. This way a new weighing leaves the days gone by as they were.
     */
    public fun by(until: Long, measured: List<Weighing>): Weighing? {
        val known = measured + listOfNotNull(this.measured, typed)
        return known.filter { it.at < until }.maxByOrNull { it.at } ?: known.minByOrNull { it.at }
    }

    public companion object {
        /** What the profile takes, in kg. What another app says outside of it isn't believed. */
        public val RANGE: ClosedFloatingPointRange<Float> = 20f..300f
    }
}
