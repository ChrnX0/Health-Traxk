package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions
import club.touchtech.openmemeband.protocol.activity.WorkoutSuggestions.Kind
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb

/** Idea 055: a stretch that looks like a workout, why it was noticed, and the choice to add it or not. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SuggestionCard(s: WorkoutSuggestions.Suggestion, recentSports: List<Int>, onAdd: (Int) -> Unit, onDismiss: () -> Unit) {
    val c = Omb.colors
    var sport by rememberSaveable(s.start) {
        mutableIntStateOf(
            when (s.kind) {
                Kind.WALK -> 2
                Kind.RUN -> 1
                Kind.CARDIO -> 8
            },
        )
    }
    var picking by rememberSaveable(s.start) { mutableStateOf(false) }
    val cadence = s.cadence
    val average = s.avgHeartRate
    val reason = when {
        s.kind == Kind.CARDIO && average != null -> stringResource(R.string.traxk_suggest_why_heart, average, counted(R.plurals.count_readings, s.heartRateReadings))
        cadence != null -> stringResource(R.string.traxk_suggest_why_steps, s.activeMinutes, s.minutes, WorkoutSuggestions.WALK_CADENCE, cadence)
        else -> null
    }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.traxk_suggest_title), style = Omb.text.cardTitle, color = c.text)
        Text(
            stringResource(R.string.traxk_suggest_when, dayName(s.start), timeOfDay(s.start), timeOfDay(s.end), s.minutes),
            style = Omb.text.rowSub,
            color = c.textSecondary,
        )
        if (reason != null) Text(reason, style = Omb.text.body, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(sportName(sport), { picking = true }, style = PillStyle.TONAL, icon = R.drawable.ic_edit)
            PillButton(stringResource(R.string.traxk_suggest_add), { onAdd(sport) })
            PillButton(stringResource(R.string.traxk_suggest_dismiss), onDismiss, style = PillStyle.TEXT)
        }
    }
    if (picking) {
        SportPickerSheet(
            recent = recentSports,
            selected = sport,
            onPick = {
                sport = it
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}
