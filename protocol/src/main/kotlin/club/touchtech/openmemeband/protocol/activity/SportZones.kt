package club.touchtech.openmemeband.protocol.activity

/**
 * Heart-rate zones the user set, per sport (idea 056). Every change is kept as a new version, so a
 * workout goes on being read with the zones that were in force when it was done.
 */
public object SportZones {
    /** Stands for every sport without zones of its own. */
    public const val ALL_SPORTS: Int = 0

    public const val COUNT: Int = 5

    /** Where the limits came from. */
    public enum class Method { MAX_HR, RESERVE, CUSTOM }

    /**
     * One version. [limits] is where each zone starts in bpm, lowest first; null goes back to the band's
     * zones. [from] is the first workout start (Unix s) it covers and [savedAt] when it was saved.
     * [maxHr] and [restingHr] are what the limits were worked out from.
     */
    public data class Version(
        public val sport: Int,
        public val from: Long,
        public val savedAt: Long,
        public val method: Method,
        public val limits: List<Int>?,
        public val maxHr: Int? = null,
        public val restingHr: Int? = null,
    )

    /** Whether [limits] can be zones: five, each above the one before, at rates a heart can have. */
    public fun valid(limits: List<Int>): Boolean =
        limits.size == COUNT && limits.all { it in 30..240 } && limits.zipWithNext().all { (a, b) -> a < b }

    /**
     * From 50 % and above 60, 70, 80 and 90 % of [maxHr], the edges the band's own zones have
     * (docs/protocol/sport-types-and-hr-zones.md). The one place they're worked out, so every screen agrees.
     */
    public fun fromMax(maxHr: Int): List<Int> = SHARES.map { edge(maxHr, it) }

    /** The same shares of the reserve between [restingHr] and [maxHr], above [restingHr]. */
    public fun fromReserve(maxHr: Int, restingHr: Int): List<Int> = SHARES.map { restingHr + edge(maxHr - restingHr, it) }

    /**
     * The zones for a workout of [sport] started at [start]: the last saved version that covers it, the
     * sport's own before the one for all sports. Null when there is none or it was cleared.
     */
    public fun inForce(versions: List<Version>, sport: Int, start: Long): Version? {
        fun latest(key: Int) = versions.filter { it.sport == key && it.from <= start }.maxByOrNull { it.savedAt }
        return (latest(sport)?.takeIf { it.limits != null } ?: latest(ALL_SPORTS)?.takeIf { it.limits != null })
    }

    private val SHARES = listOf(50, 60, 70, 80, 90)

    /** The first whole bpm in the zone: at 50 % the edge is in it, higher up it is still in the zone below. */
    private fun edge(of: Int, share: Int): Int = if (share == SHARES.first()) (of * share + 99) / 100 else of * share / 100 + 1
}
