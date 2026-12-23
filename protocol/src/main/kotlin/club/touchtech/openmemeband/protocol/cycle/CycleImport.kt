package club.touchtech.openmemeband.protocol.cycle

import java.time.LocalDate

/** Brings in periods logged late, by the user or by another app, without touching the ones already here. */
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

    /**
     * A period that began on [start], before the newest of [logged], and was never written down. It lasts the usual
     * [days], or less when the next one came sooner. Null when [start] is part of one that is already here.
     */
    public fun forgotten(logged: List<Period>, start: LocalDate, days: Int): Period? {
        val next = logged.map { it.start }.filter { it > start }.minOrNull()
        val usual = start.plusDays(days - 1L)
        val end = next?.minusDays(2)?.let { minOf(it, usual) } ?: usual
        val period = Period(start, maxOf(end, start))
        return period.takeIf { merge(logged, listOf(it)).size > logged.size }
    }
}
