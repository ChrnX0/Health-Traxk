package club.touchtech.openmemeband.protocol.activity

private const val DAY = 24 * 60

/** Whoever is up less than this before the usual time is mostly up for the day. This app's choice. */
private const val UP_EARLY = 60

/** The part of the night after which someone who looks at the phone mostly goes back to sleep. */
public object MiddleOfTheNight {
    /**
     * Whether [minute] of the day is in it, for nights that usually go from [bedtime] to [wake], minutes of the day too.
     * Without them, for someone whose nights aren't known yet, they go from eleven to six.
     */
    public fun contains(minute: Int, bedtime: Int = 23 * 60, wake: Int = 6 * 60): Boolean =
        Math.floorMod(minute - bedtime, DAY) < Math.floorMod(wake - bedtime, DAY) - UP_EARLY
}
