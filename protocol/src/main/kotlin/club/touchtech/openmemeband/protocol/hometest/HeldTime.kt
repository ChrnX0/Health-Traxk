package club.touchtech.openmemeband.protocol.hometest

/**
 * The time of one try on one leg, taken by a finger: it touches the screen as the foot leaves the floor and stays there for as long as the person stands.
 * Whoever loses their balance opens their arms and lets go without having to think of it, which is what ends the try in [OneLegStand].
 *
 * All moments are milliseconds of the same clock. A thumb that slips and is back within [slipMs] has not let go. For whoever taps for another person,
 * once at the start and once at the end, a tap is no slip: there it is nought.
 */
public class HeldTime(private val slipMs: Long = SLIP_MS) {
    public sealed interface Now {
        public data object Waiting : Now

        public data class Running(public val ms: Long) : Now

        public data class Over(public val ms: Long) : Now {
            /** Nobody meant this one: a touch in passing. */
            public val tooShort: Boolean get() = ms < SHORTEST_MS

            /** In whole tenths. Nothing is rounded up: 60 are only those of whoever held them. */
            public val seconds: Double get() = ms / 100 / 10.0
        }
    }

    private var from: Long? = null

    /** When the finger was lifted, while it is away. */
    private var left: Long? = null
    private var over: Long? = null

    /** A finger that is down already may be told of again. */
    public fun press(at: Long) {
        settle(at)
        if (over != null) return
        if (from == null) from = at
        left = null
    }

    public fun release(at: Long) {
        settle(at)
        if (from == null || over != null || left != null) return
        left = at
        settle(at)
    }

    /** How it stands. After [Now.Over] nothing changes any more. */
    public fun at(now: Long): Now {
        settle(now)
        val from = from ?: return Now.Waiting
        return over?.let { Now.Over(it) } ?: Now.Running((now - from).coerceAtMost(LONGEST_MS))
    }

    private fun settle(now: Long) {
        val from = from ?: return
        val left = left
        if (over != null) return
        if (left != null) {
            // Only once the finger stays away is it known that it was lifted for good.
            if (now - left >= slipMs) over = left - from
        } else if (now - from >= LONGEST_MS) {
            over = LONGEST_MS
        }
    }

    private companion object {
        const val SLIP_MS = 250L
        const val SHORTEST_MS = 1_000L
        const val LONGEST_MS = OneLegStand.LONGEST_S * 1_000L
    }
}
