package club.touchtech.openmemeband.health

import club.touchtech.openmemeband.protocol.data.Span

/** The times of listening of one night, the oldest first: stopped and begun again, it is still the same night. Its numbers are theirs added up. */
data class ListenedNight(val parts: List<Listening>) {
    val start: Long get() = parts.first().start
    val end: Long get() = parts.maxOf { it.end }
    val tz: Int get() = parts.first().tz
    val hours: Span get() = Span(start, end)
    val heard: Int get() = parts.sumOf { it.heard }
    val snored: Int get() = parts.sumOf { it.snored }
    val coughs: Int get() = parts.sumOf { it.coughs }

    /** Why the last of them was over. */
    val ended: ListeningEnd get() = parts.last().ended
}

/** With this long between them two times of listening are two nights, as two sleeps are. */
private const val APART_S = 3 * 3_600L

/** These times of listening, the newest first, by the night they are of, the newest first too. */
internal fun List<Listening>.nights(): List<ListenedNight> {
    val nights = mutableListOf<MutableList<Listening>>()
    for (listening in this) {
        val after = nights.lastOrNull()?.first()
        if (after != null && after.start - listening.end < APART_S) nights.last().add(0, listening) else nights += mutableListOf(listening)
    }
    return nights.map(::ListenedNight)
}
