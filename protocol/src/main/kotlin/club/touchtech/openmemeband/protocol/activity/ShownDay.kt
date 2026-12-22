package club.touchtech.openmemeband.protocol.activity

import java.time.LocalDate

/** Which day a screen shows when the calendar moves on, or when the day asked for has nothing. */
public object ShownDay {
    /**
     * The day to show once the date changed from [previousToday] to [today]. A screen left on "today" follows
     * it; one on an earlier day stays there. A clock set back never leaves a future day on screen.
     */
    public fun afterDateChange(shown: LocalDate, previousToday: LocalDate, today: LocalDate): LocalDate =
        if (shown == previousToday || shown > today) today else shown

    /**
     * The index in [days] (oldest first) of [wanted], or of the last one before it, or of the first one after
     * it. Null [wanted] is the newest. -1 when [days] is empty.
     */
    public fun nearestIndex(days: List<LocalDate>, wanted: LocalDate?): Int = when {
        days.isEmpty() -> -1
        wanted == null -> days.lastIndex
        else -> days.indexOfLast { it <= wanted }.coerceAtLeast(0)
    }
}
