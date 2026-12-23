package club.touchtech.openmemeband.protocol.activity

/** Fewer days than this say nothing of what is usual. This app's choice. */
private const val MIN_DAYS = 7

/** What is usual for someone: the middle one of [values], one for each day known. Null with less than a week of them. */
public fun usualOf(values: List<Int>): Int? = values.sorted().takeIf { it.size >= MIN_DAYS }?.let { it[it.size / 2] }
