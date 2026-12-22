package club.touchtech.openmemeband.protocol.activity

/**
 * Remembers a workout whose GPS stream was cut by a dropped link. The band asks for the phone's GPS
 * once, at the start, so after a reconnect only its workout stats say that the workout still runs.
 */
public class GpsLoan {
    private var cutWhileAnswered: Boolean? = null

    /** The band asked again, the workout ended, or the user turned phone GPS off: nothing to pick up. */
    @Synchronized
    public fun clear() {
        cutWhileAnswered = null
    }

    /** The link dropped while location was being shared. [answered]: the band already had our yes. */
    @Synchronized
    public fun cut(answered: Boolean) {
        cutWhileAnswered = answered
    }

    /** Workout stats arrived with no stream running: null to leave it, or whether the band already had our yes. */
    @Synchronized
    public fun resume(): Boolean? = cutWhileAnswered.also { cutWhileAnswered = null }
}
