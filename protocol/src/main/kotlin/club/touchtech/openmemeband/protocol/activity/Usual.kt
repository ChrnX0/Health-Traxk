package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate

/** Fewer days than this say nothing of what is usual. This app's choice. */
private const val MIN_DAYS = 7

/** What is usual for someone: the middle one of [values], one for each day known. Null with less than a week of them. */
public fun usualOf(values: List<Int>): Int? = values.sorted().takeIf { it.size >= MIN_DAYS }?.let { it[it.size / 2] }

/** What is usual, and the kind of day it is usual on, when only on that one. */
public data class Usual(val value: Int, val of: DayKind? = null)

/** What is usual on a day of this [kind], by the [calendar]: the middle one of the [days] of its kind, or of them all while those are too few. */
public fun usualOf(days: Map<LocalDate, Int>, kind: DayKind, calendar: WorkCalendar): Usual? {
    val alike = days.toList().alike(kind) { calendar.kind(it.first) }
    return usualOf(alike?.map { it.second } ?: days.values.toList())?.let { Usual(it, kind.takeIf { alike != null }) }
}
