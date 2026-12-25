package club.touchtech.openmemeband.ui.workouts

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.RepGoalsStore
import club.touchtech.openmemeband.protocol.activity.HeavierLoad
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.rangeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The repetitions that the person goes for in each set, by [StrengthLog.key] of the exercise; null until they are known. */
@Composable
internal fun rememberRepGoals(): Map<String, Int>? {
    val context = LocalContext.current
    val changes by RepGoalsStore.changes.collectAsStateWithLifecycle()
    return produceState<Map<String, Int>?>(null, changes) { value = withContext(Dispatchers.IO) { RepGoalsStore.chosen(context) } }.value
}

/** Whether the load can go up after the [last] time, for who goes for [goal] repetitions in each set, and why. */
@Composable
internal fun HeavierText(last: HeavierLoad.Last, goal: Int, modifier: Modifier = Modifier) {
    val load = kilos(last.kg)
    val reps = counted(R.plurals.lift_reps, goal)
    val sets = last.reps.size
    val heavier = last.heavier
    val says = when {
        heavier != null -> stringResource(R.string.heavier_lighter, kilos(heavier), reps)
        last.canGoUp -> counted(R.plurals.heavier_up, sets, load, reps, rangeText(kilos(last.least), kilos(last.most)))
        last.past == 0 -> counted(R.plurals.heavier_none, sets, load, reps)
        else -> counted(R.plurals.heavier_some, last.past, sets, load, reps)
    }
    WholeText(says, style = Omb.text.rowSub, color = if (last.canGoUp) Omb.colors.text else Omb.colors.textSecondary, modifier = modifier)
}

/** The [goal] of an exercise, or what one is for, and the way to choose it. The line keeps its place until the goal is [known]. */
@Composable
internal fun RepGoalRow(goal: Int?, known: Boolean, onOpen: () -> Unit) = NavRow(
    stringResource(R.string.heavier_goal),
    when {
        !known -> " "
        goal == null -> stringResource(R.string.heavier_goal_why)
        else -> stringResource(R.string.heavier_goal_is, counted(R.plurals.lift_reps, goal))
    },
    R.drawable.ic_target, onClick = onOpen,
)

/** Asks for the [goal] of the exercise called [name]. What is tapped holds from then on. */
@Composable
internal fun RepGoalSheet(name: String, goal: Int?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    OmbSheet(onDismiss) {
        WholeText(name, style = Omb.text.sheetTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
        Text(stringResource(R.string.heavier_ask), style = Omb.text.body, color = Omb.colors.textSecondary)
        // One that came in a backup may be none of those offered.
        val offered = (HeavierLoad.GOALS + listOfNotNull(goal)).distinct().sorted()
        ChoicePills(listOf<Pair<Int?, String>>(null to stringResource(R.string.heavier_no_goal)) + offered.map { it to it.toString() }, goal) {
            RepGoalsStore.choose(context, name, it)
        }
        Explain(
            stringResource(R.string.heavier_how_rule),
            stringResource(R.string.heavier_how_app),
            stringResource(R.string.heavier_how_reps),
            stringResource(R.string.heavier_how_need),
        )
    }
}
