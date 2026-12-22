package club.touchtech.openmemeband.protocol.cycle

/** Brings in periods another app logged without touching the ones already here. */
public object CycleImport {
    private const val LONGEST_DAYS = 15L

    /** [logged] plus each of [found] that doesn't touch a logged one or another already taken, by start date. */
    public fun merge(logged: List<Period>, found: List<Period>): List<Period> {
        val all = logged.toMutableList()
        found.sortedBy { it.start }.forEach { p ->
            val end = p.end ?: return@forEach
            if (end.isBefore(p.start) || end.isAfter(p.start.plusDays(LONGEST_DAYS - 1))) return@forEach
            // Next to each other counts as touching: it's the same period, split in two by the other app.
            if (all.none { !p.start.isAfter((it.end ?: it.start).plusDays(1)) && !end.isBefore(it.start.minusDays(1)) }) all += p
        }
        return all.sortedBy { it.start }
    }
}
