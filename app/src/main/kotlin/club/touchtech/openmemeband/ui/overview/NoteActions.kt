package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.pressure.PRESSURE

/**
 * Something that the app can do about a note, offered under it. A tap only opens where it is done, and nothing is switched on or written before the person
 * does it there. Only what answers that very note is offered: a note without one gets no button, never a stock suggestion. The app's rules choose it, not an AI.
 */
internal data class NoteAction(val label: Int, /** Null is the bedtime reminder, which is a sheet of this page. */ val route: Route?)

internal fun noteAction(note: DayNotes.Note): NoteAction? {
    val bedtime = NoteAction(R.string.notes_do_bedtime, null)
    val pressure = NoteAction(R.string.notes_do_pressure, Route.OtherAppMetric(PRESSURE))
    return when (val reason = note.reason) {
        is Reason.Limit -> when (reason.standing) {
            is Standing.Sleep -> bedtime
            is Standing.Pressure -> pressure
            is Standing.Strength -> NoteAction(R.string.notes_do_strength, Route.StrengthLog)
            else -> null
        }
        is Reason.Changed -> {
            val up = reason.change.by.value > 0
            when (reason.change.kind) {
                HealthNumbers.SLEEP -> bedtime.takeUnless { up }
                HealthNumbers.SYSTOLIC, HealthNumbers.DIASTOLIC -> pressure.takeIf { up }
                HealthNumbers["stress"] -> NoteAction(R.string.notes_do_breathe, Route.Breathing).takeIf { up }
                else -> null
            }
        }
        is Reason.Now -> null
    }
}
