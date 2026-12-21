package club.touchtech.openmemeband.protocol.data

/** What the app was allowed to reach over time, as it noticed it: Android doesn't tell an app when a permission changes. */
public object PermissionLog {
    public enum class Access { BLUETOOTH, LOCATION, NOTIFICATIONS, HEALTH_CONNECT, EXTERNAL_AI }

    public enum class Level { OFF, PARTIAL, ON }

    /** [first]: how it stood when the app started keeping track, not a change. */
    public data class Entry(val at: Long, val access: Access, val level: Level, val first: Boolean)

    /** The entries to add to [log] (any order) now that [seen] is the state; nothing when nothing changed. */
    public fun changes(log: List<Entry>, seen: Map<Access, Level>, now: Long): List<Entry> {
        val latest = log.groupBy { it.access }.mapValues { (_, e) -> e.maxBy { it.at }.level }
        return seen.mapNotNull { (access, level) ->
            val before = latest[access]
            if (before == level) null else Entry(now, access, level, first = before == null)
        }
    }

    /** The newest [max] entries, always keeping each access's latest one so the next change is told apart. */
    public fun trim(log: List<Entry>, max: Int, oldest: Long? = null): List<Entry> {
        val latest = log.groupBy { it.access }.values.map { e -> e.maxBy { it.at } }.toSet()
        val sorted = log.sortedByDescending { it.at }
        return sorted.filterIndexed { i, e -> e in latest || (i < max && (oldest == null || e.at >= oldest)) }
    }
}
