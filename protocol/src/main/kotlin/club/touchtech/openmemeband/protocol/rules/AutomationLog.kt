package club.touchtech.openmemeband.protocol.rules

/** What each rule did and when: the proof shown under it. No names, no text. */
public object AutomationLog {
    /** The names are stored: don't rename them. In the order they can happen at the same second. */
    public enum class Event {
        /** The trigger happened and the rule acted. */
        ACTED,

        /** The trigger happened and was only written down, because it isn't confirmed on this band yet. */
        WATCHED,

        /** The rule's action couldn't be carried out, e.g. no permission. Written by the app. */
        FAILED,
        ENDED,

        /** Let go without the band saying it was over. */
        LOST,
        ;

        internal val starts: Boolean get() = this == ACTED || this == WATCHED
        internal val ends: Boolean get() = this == ENDED || this == LOST
    }

    /** [at] in Unix seconds. */
    public data class Entry(val ruleId: String, val at: Long, val event: Event)

    /** [lastSeconds] is how long the last time ran, null while it runs. */
    public data class Tally(
        val acted: Int = 0,
        val watched: Int = 0,
        val lost: Int = 0,
        val failed: Int = 0,
        val lastAt: Long? = null,
        val lastSeconds: Long? = null,
    )

    public fun tally(log: List<Entry>, ruleId: String): Tally {
        var tally = Tally()
        var kind: Event? = null
        var closedAt: Long? = null
        log.filter { it.ruleId == ruleId }.sortedWith(compareBy({ it.at }, { it.event })).forEach { e ->
            val start = tally.lastAt
            when (e.event) {
                Event.ACTED, Event.WATCHED -> {
                    val same = start != null && kind == e.event &&
                        // Still open: the app restarted. Just closed: a short waking in the night.
                        (closedAt?.let { e.at - it < REOPEN_SECONDS } ?: (e.at - start < OPEN_SECONDS))
                    if (!same) {
                        tally = if (e.event == Event.ACTED) tally.copy(acted = tally.acted + 1) else tally.copy(watched = tally.watched + 1)
                        tally = tally.copy(lastAt = e.at)
                    }
                    tally = tally.copy(lastSeconds = null)
                    kind = e.event
                    closedAt = null
                }
                Event.FAILED -> tally = tally.copy(failed = tally.failed + 1)
                Event.ENDED, Event.LOST -> {
                    if (e.event == Event.LOST) tally = tally.copy(lost = tally.lost + 1)
                    tally = tally.copy(lastSeconds = start?.let { e.at - it })
                    closedAt = e.at
                }
            }
        }
        return tally
    }

    /** What to keep: the last 90 days, up to a thousand entries. */
    public fun trim(log: List<Entry>, now: Long): List<Entry> = log.filter { it.at >= now - KEEP_SECONDS }.sortedBy { it.at }.takeLast(MAX_ENTRIES)

    private const val REOPEN_SECONDS = 1_800L
    private const val OPEN_SECONDS = 14 * 3_600L
    private const val KEEP_SECONDS = 90 * 86_400L
    private const val MAX_ENTRIES = 1_000
}
