package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.features.PhoneUse.Ask

/**
 * Whether the wearer sleeps, from the only sign of it that a Band 10 sends as it happens (firmware 3.2.7): its questions about the
 * phone, see [PhoneUse]. It has the phone watched from two minutes after it stops taking its wearer for awake until it does so
 * again. Lying still is enough for that, so they only count as asleep a while later. What happens out of reach is lost, but once
 * it is back the band asks again if they still don't seem awake.
 *
 * Times are the seconds of a clock that goes on while the phone sleeps. Every call first tells what time alone has changed.
 * For one thread at a time.
 */
public class SleepWatch(private val say: (Change) -> Unit) {
    /** [asleep] from [at] on; null when nobody knows. */
    public data class Change(val asleep: Boolean?, val at: Long)

    private var asleep: Boolean? = null

    /** The band wants to know about the phone, on this connection. */
    private var watching = false

    /** Since when it does. Kept while the band is out of reach. */
    private var since: Long? = null

    /** When it was connected, until something is known. */
    private var linkedAt: Long? = null

    /** The last time that anything was known, and whether they were asleep then. */
    private var lostAt = 0L
    private var slept = false

    /** When time alone will change something. */
    public val lookAt: Long?
        get() = if (watching) since?.plus(SURE_S)?.takeIf { asleep != true } else linkedAt?.plus(SILENT_S)

    public fun asked(ask: Ask, now: Long) {
        look(now)
        when (ask) {
            Ask.WATCH -> if (!watching) {
                watching = true
                val from = since?.takeIf { slept && now - it <= LONGEST_S || now - lostAt < SHORTEST_S } ?: now
                since = from
                tell(now - from >= SURE_S, now)
            }
            Ask.STOP_WATCHING -> up(now)
            Ask.TRACE, Ask.FINISH_TRACE -> Unit
        }
    }

    /**
     * The app was closed in the middle of a sleep that began at [since], see [asleepSince], and is open again. For the band that is a
     * contact lost, and so it is here: they still sleep if it goes on asking.
     */
    public fun resume(since: Long) {
        if (asleep != null || watching) return
        this.since = since
        slept = true
    }

    /** The band is connected. It may have asked before the app was done with that. */
    public fun linked(now: Long) {
        if (asleep == null) linkedAt = now
    }

    public fun unlinked(now: Long) {
        look(now)
        watching = false
        linkedAt = null
        if (asleep == null) return
        lostAt = now
        slept = asleep == true
        tell(null, now)
    }

    public fun look(now: Long) {
        val at = lookAt ?: return
        if (now < at) return
        if (watching) tell(true, at) else up(at)
    }

    private fun up(at: Long) {
        watching = false
        since = null
        tell(false, at)
    }

    private fun tell(asleep: Boolean?, at: Long) {
        if (asleep != null) linkedAt = null
        if (asleep == this.asleep) return
        this.asleep = asleep
        say(Change(asleep, at))
    }

    public companion object {
        /**
         * Since when the band wanted the phone watched for the sleep that was going on where the [log] of what was said breaks off, by
         * its clock. Null when they were up.
         */
        public fun asleepSince(log: List<WearLog.Entry>): Long? = log.fold(null as Long?) { since, entry ->
            when (entry.event) {
                WearLog.Event.ON -> since ?: (entry.at - SURE_S)
                WearLog.Event.OFF -> null
                WearLog.Event.UNKNOWN -> since
            }
        }

        /** The band takes up to a quarter of an hour of stillness for sleep, or takes it back. */
        private const val SURE_S = 15 * 60L

        /** After connecting it asks within two minutes. */
        private const val SILENT_S = 3 * 60L

        /** Someone who got up can't seem asleep again sooner: it takes ten minutes of stillness and two more until it asks. */
        private const val SHORTEST_S = 10 * 60L

        /** Longer than this, it is another sleep. */
        private const val LONGEST_S = 14 * 3_600L
    }
}
