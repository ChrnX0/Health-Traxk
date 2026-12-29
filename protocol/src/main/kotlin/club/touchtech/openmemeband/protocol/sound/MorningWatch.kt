package club.touchtech.openmemeband.protocol.sound

/**
 * Tells when the person is up, for the app to stop listening by itself to somebody who forgot it. It is asked once a minute.
 *
 * To wake in the middle of the night, drink some water or look at the phone for a while is no morning: whoever then goes back to sleep would lose the
 * rest of the night. So nothing counts in the first hours, nor while the band says that its wearer sleeps, and one sign alone has to go on for long.
 */
public class MorningWatch {
    private var minutes = 0

    /** For each of the last minutes, whether the phone was in use. */
    private val used = ArrayDeque<Boolean>()

    /** The band has said once that its wearer slept. One that lies on its charger all night says awake all the time. */
    private var slept = false

    /** How many minutes ago it last said that they did, since then. */
    private var awake = 0

    /** When the phone's next alarm rings, in Unix seconds, and in which minute one did. */
    private var alarm: Long? = null
    private var rang: Int? = null

    /**
     * One more minute went by, and it is [now] (Unix seconds). [inUse] is whether the phone is on and unlocked, [asleep] what the band says of its
     * wearer, null when it says nothing, and [next] when the phone's next alarm rings (Unix seconds), null without any. Returns whether they are up.
     */
    public fun up(now: Long, inUse: Boolean, asleep: Boolean?, next: Long?): Boolean {
        minutes++
        used.addLast(inUse)
        if (used.size > LAST) used.removeFirst()
        if (asleep == true) {
            slept = true
            awake = 0
        } else if (asleep == false && slept) {
            awake++
        }
        // One that was put off a few minutes rings again, and counts from then on.
        if (alarm?.let { it <= now } == true) rang = minutes
        alarm = next?.takeIf { it > now }
        if (asleep == true || minutes < EARLIEST) return false
        val using = used.count { it }
        val sinceAlarm = rang?.let { minutes - it }
        return using >= USING || sinceAlarm != null && sinceAlarm >= AFTER_ALARM && (using >= STIRRING || awake >= STIRRING) || awake >= AWAKE && minutes >= LATE
    }

    private companion object {
        /** Nobody's night is over before this many minutes. */
        const val EARLIEST = 4 * 60

        /** The phone was in use in this many of the [LAST] minutes. */
        const val USING = 20
        const val LAST = 30

        /** So long after the phone's alarm rang, it takes no more than [STIRRING] minutes of use, or of being awake. */
        const val AFTER_ALARM = 20
        const val STIRRING = 5

        /** The band alone is believed when it has said awake for this long, and not before [LATE]: some lie awake for an hour at night. */
        const val AWAKE = 60
        const val LATE = 6 * 60
    }
}
