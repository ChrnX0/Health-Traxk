package club.touchtech.openmemeband.protocol.cpap

import club.touchtech.openmemeband.protocol.activity.PauseNight
import club.touchtech.openmemeband.protocol.data.Span

/** What a CPAP counted in some stretches of a sleep: how many [events], and for how many seconds the mask was on there, null when nobody knows. */
public data class CountedIn(val events: Int, val worn: Long?)

/**
 * The events that a CPAP counted where the beats of the same night carry the sign of pauses in the breathing ([signed]), where they are clear and don't
 * ([unsigned]), and [elsewhere]: awake, or where the beats weren't clear.
 */
public data class EventsBySign(val signed: CountedIn, val unsigned: CountedIn, val elsewhere: Int)

/**
 * What the CPAP counted in the [hours] of a night, by what the beats say of the same [night]. An event goes by its end, as when the sign was tried; one
 * without any hour isn't counted.
 */
public fun CpapNight.bySign(night: PauseNight, hours: Span): EventsBySign {
    val found = counted.mapNotNull { it.end ?: it.start }.filter { it in hours.start until hours.end }.map(night::at)
    val worn = mask.map { it.start to it.end }.takeIf { spans -> spans.isNotEmpty() && spans.all { (_, off) -> off != null } }
    fun counted(sign: Boolean) = CountedIn(
        events = found.count { it?.sign == sign },
        worn = worn?.sumOf { (on, off) ->
            night.stretches.filter { it.sign == sign }.sumOf { (minOf(it.end, off!!) - maxOf(it.start, on)).coerceAtLeast(0) }
        },
    )
    return EventsBySign(counted(true), counted(false), elsewhere = found.count { it == null })
}
