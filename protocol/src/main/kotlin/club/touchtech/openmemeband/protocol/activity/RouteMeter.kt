package club.touchtech.openmemeband.protocol.activity

/**
 * How far the phone has gone, by its own fixes. Each fix is a few metres off, so adding up every one of them makes a
 * walk longer and a stop a small walk. Only a fix that is clearly somewhere else is a step of the way.
 */
public class RouteMeter(
    /** Metres a second that nobody passes in this sport. */
    private val fastest: Double,
    metres: Double = 0.0,
    /** Where the phone was by then, for a meter that goes on from another's [metres]. */
    from: PhoneFix? = null,
) {
    /** The steps so far and what has been gone since the last one. It never shrinks. */
    public var metres: Double = metres
        private set

    /** The last fix that could be true, whether it was a step or not; null when the next one begins anew. */
    public var last: PhoneFix? = from
        private set

    private var steps = metres

    /** The last step of the way. */
    private var step = from

    /** A fix too far away to be true. The next one tells which of the two places was wrong. */
    private var astray: PhoneFix? = null

    /** Takes one more fix. Returns whether it is a step of the way: the route is made of these. */
    public fun add(fix: PhoneFix): Boolean {
        if (fix.error > WORST || (fix.speedMs ?: 0f) > fastest) return false
        val from = step
        val before = last
        if (from == null || before == null) return begin(fix)
        if (fix.time <= before.time) return false
        if (!reachable(before, fix)) {
            val other = astray
            astray = fix
            // There twice in a row: that is where the phone is, and it never went the way between.
            return other != null && reachable(other, fix) && begin(fix)
        }
        astray = null
        last = fix
        val gone = between(from, fix)
        // By the satellites' own measure it stands still. Some phones always say so, so a long way counts all the same.
        val standing = fix.speedMs != null && fix.speedMs < STANDING
        val far = gone >= if (standing) DRIFT else maxOf(STEP, fix.error)
        if (far || !standing) metres = maxOf(metres, steps + gone)
        if (far) {
            steps += gone
            step = fix
        }
        return far
    }

    /** The next fix begins anew: what is gone until then doesn't count. */
    public fun interrupt() {
        steps = metres
        step = null
        last = null
        astray = null
    }

    private fun begin(fix: PhoneFix): Boolean {
        interrupt()
        step = fix
        last = fix
        return true
    }

    private fun reachable(from: PhoneFix, to: PhoneFix) = between(from, to) <= fastest * (to.time - from.time) + from.error + to.error

    private fun between(a: PhoneFix, b: PhoneFix) = RoutePrivacy.distanceMeters(a.lat, a.lon, b.lat, b.lon)

    private val PhoneFix.error get() = accuracyM?.toDouble() ?: UNKNOWN

    internal companion object {
        /** Metres a second. Sprinters reach 12; downhill on a bike or on skis it is more. */
        const val FASTEST_ON_FOOT = 12.0
        const val FASTEST = 35.0

        /** Metres: a fix that may be further off than this is no use. */
        private const val WORST = 30.0

        /** What a fix that doesn't say how sure it is may be off. */
        private const val UNKNOWN = 15.0
        private const val STEP = 5.0

        /** Metres a second. */
        private const val STANDING = 0.3f

        /** How far a position wanders while the phone stands still. */
        private const val DRIFT = 20.0
    }
}
