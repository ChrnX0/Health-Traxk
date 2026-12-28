package club.touchtech.openmemeband.ui.workouts

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.AwaitedWorkout
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.Sports.Category
import club.touchtech.openmemeband.ui.components.NudgeCard
import club.touchtech.openmemeband.ui.control.momentText

/**
 * One that ended on the wrist and isn't in the list yet: the band takes a while to hand over the record. Without a word about it, a
 * workout that was on the screen a moment ago looks lost.
 */
@Composable
internal fun AwaitedCard(state: AwaitedWorkout.State, connected: Boolean, onFetch: () -> Unit, onClose: () -> Unit) {
    val w = state.workout
    val sport = w.sport?.let(SportCodes::byCode)
    val late = connected && state.late
    val about = listOfNotNull(
        when {
            w.at != null -> stringResource(R.string.awaited_until, momentText(w.at * 1000))
            w.lostAt != null && !connected -> stringResource(R.string.awaited_lost, momentText(w.lostAt * 1000))
            else -> null
        },
        stringResource(if (!connected) R.string.awaited_away else if (late) R.string.awaited_late else R.string.awaited_soon),
        state.leastMetres?.let { stringResource(R.string.awaited_least, it) },
    )
    NudgeCard(
        sport?.let(::sportIcon) ?: categoryIcon(Category.OTHER),
        // Out of reach it comes no nearer, and one that was lost sight of may even go on there.
        stringResource(if (connected && !late && w.lostAt == null) R.string.awaited_title else R.string.workouts_live_on_band, stringResource(sport?.nameRes ?: R.string.workouts_live_workout)),
        about.joinToString(" "),
        stringResource(R.string.awaited_fetch).takeIf { late }, onFetch, stringResource(R.string.truth_close), onClose,
    )
}
