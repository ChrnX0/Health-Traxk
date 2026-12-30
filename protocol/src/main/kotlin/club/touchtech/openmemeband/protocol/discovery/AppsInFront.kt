package club.touchtech.openmemeband.protocol.discovery

import club.touchtech.openmemeband.protocol.data.Span

/** Which app a person had in front of them and for how long, out of the changes that Android notes. */
public object AppsInFront {
    public enum class What {
        SHOWN,
        GONE,

        /** The screen went off, the phone was locked, turned off or begun anew: nothing is in front any more. */
        DARK,
    }

    /** [app] is only missing for [What.DARK]. In seconds, like everything else here. An app may have several [page]s, that take each other's place. */
    public data class Change(val at: Long, val app: String?, val what: What, val page: String? = null)

    /** [again] is from when on the changes have to be read the next time: what was in front as they ended isn't among the [used] yet. */
    public class Read(public val used: List<LifeMoments.Used>, public val again: Long)

    /** A look at something else as short as this doesn't end the time in an app. */
    public const val LOOK_AWAY_S: Long = 60

    /** From the [changes], in the order that they came in [until] then. Less than [LifeMoments.LEAST_APP_S] in an app is left out. */
    public fun of(changes: List<Change>, until: Long): Read {
        val done = ArrayList<LifeMoments.Used>()
        val last = LinkedHashMap<String, Span>()
        var front: String? = null
        var page: String? = null
        var since = 0L

        fun close(at: Long) {
            val app = front ?: return
            front = null
            val before = last[app]
            if (before != null && since - before.end <= LOOK_AWAY_S) {
                last[app] = Span(before.start, maxOf(before.end, at))
            } else {
                before?.let { done += LifeMoments.Used(it, app) }
                last[app] = Span(since, at)
            }
        }
        for (change in changes) when (change.what) {
            What.SHOWN -> {
                if (change.app != front) {
                    close(change.at)
                    front = change.app
                    since = change.at
                }
                page = change.page
            }
            // Of two pages the one that went may be told of after the one that took its place.
            What.GONE -> if (change.app == front && change.page == page) close(change.at)
            What.DARK -> close(change.at)
        }
        close(until)
        val (going, over) = last.entries.partition { (_, span) -> until - span.end <= LOOK_AWAY_S }
        over.forEach { (app, span) -> done += LifeMoments.Used(span, app) }
        return Read(
            done.filter { it.span.seconds >= LifeMoments.LEAST_APP_S }.sortedBy { it.span.start },
            going.minOfOrNull { it.value.start } ?: until,
        )
    }
}
