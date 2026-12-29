package club.touchtech.openmemeband.ui.workouts

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.PhoneGps
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.recorded
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.TextWithAction
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb

// What the pages show of sets that are written down once their workout is over.

/** Whether a workout goes on in which sets may be done: a strength one, or one whose sport isn't known. That another has ended says nothing of those. */
@Composable
internal fun rememberTraining(health: HealthViewModel): Boolean {
    val live = health.workout.collectAsStateWithLifecycle()
    // Its numbers change every second, and this only as it begins and ends.
    return remember(live) { derivedStateOf { live.value.mayHaveSets() } }.value
}

internal fun PhoneGps.State.mayHaveSets(): Boolean {
    if (!running && lostAt == null) return false
    val known = sport?.takeIf { it != Sports.FREESTYLE }?.let(SportCodes::byCode) ?: return true
    return known.category == Sports.Category.STRENGTH
}

/** Over the fields of a set that will have no time, because its session is over. Whoever may be training still says so with [onTraining]. */
@Composable
internal fun OverNote(text: String, onTraining: (() -> Unit)?) {
    if (onTraining == null) {
        Text(text, Modifier.onPage(), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    } else {
        RowGroup { row { HintRow(text, stringResource(R.string.later_training), onTraining) } }
    }
}

/** What one tap has just written down, as many as [sets] of the exercise [name], and the way to take it back. */
@Composable
internal fun WrittenLine(name: String, sets: Int, onUndo: () -> Unit) =
    TextWithAction(Modifier.onPage(), action = { PillButton(stringResource(R.string.band_undo), onUndo, style = PillStyle.TONAL) }) {
        WholeText(counted(R.plurals.later_added, sets, name), Omb.text.rowSub, Omb.colors.textSecondary, Modifier.saidWhenChanged())
    }

/** On the page of a workout done in sets, where nobody wrote down any: in the place of [WorkoutLifts], and with its title. */
@Composable
internal fun NoSetsCard(onWrite: () -> Unit) = Card {
    Text(stringResource(R.string.wstory_lifts), style = Omb.text.cardTitle, color = Omb.colors.text)
    Note(stringResource(R.string.later_none))
    PillButton(stringResource(R.string.later_write), onWrite, style = PillStyle.TONAL)
}

/** The same of the workout [w] in the log, in the place where its session would stand. */
@Composable
internal fun UnwrittenRow(w: HealthStore.Workout, onWrite: () -> Unit) =
    NavRow(whenText(w.start), stringResource(R.string.later_workout, stringResource(Sports.of(w).nameRes)), icon = R.drawable.ic_edit, onClick = onWrite)

/** What the log lists by date. */
internal sealed class LogLine(val key: String, val start: Long) {
    class Of(val session: StrengthLog.Session) : LogLine(session.id, session.start)

    /** A workout of which nobody wrote down a set. */
    class Unwritten(val workout: HealthStore.Workout) : LogLine("w-${workout.start}", workout.start)
}

/**
 * The [sessions] and, each in its place, the workouts from [since] on whose sets nobody wrote down, the last ones first. One with a session that was kept for
 * its note is there already.
 */
internal fun logLines(sessions: List<StrengthLog.Session>, workouts: List<HealthStore.Workout>, since: Long): List<LogLine> {
    // Those of the day before count too: a set that was noted in one of them isn't one that the first of these waits for.
    val from = since - 86_400
    val lately = workouts.filter { it.start >= from }.associateBy { it.recorded() }
    val near = sessions.filter { it.end >= from }
    val unwritten = StrengthLog.unwritten(near, lately.keys.toList()).filter { it.start >= since && StrengthLog.emptyIn(near, it) == null }
    return (sessions.map { LogLine.Of(it) } + unwritten.map { LogLine.Unwritten(lately.getValue(it)) }).sortedByDescending { it.start }
}
