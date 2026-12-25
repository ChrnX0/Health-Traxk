package club.touchtech.openmemeband.protocol.activity

/**
 * Remembers a workout whose GPS stream was cut by a dropped link. The band asks for the phone's GPS only while its screen
 * shows the workout, so after a reconnect it may be the workout stats that say first that it still runs.
 */
public class GpsLoan {
    private var cutWhileAnswered: Boolean? = null

    /** The workout ended, another page asks, or the user turned phone GPS off: nothing to pick up. */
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
