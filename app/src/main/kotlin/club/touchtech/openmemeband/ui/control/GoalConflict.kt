package club.touchtech.openmemeband.ui.control

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.goalConflicts
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.settings.dailyGoalsSummary
import club.touchtech.openmemeband.ui.theme.Omb

internal val FeatureState.goalsDiffer: Boolean get() = goalConflicts().isNotEmpty()

/** Older versions let the app's goals and the band's drift apart; the person picks which ones stay. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GoalConflict(s: FeatureState, features: FeaturesViewModel) {
    val conflicts = s.goalConflicts()
    val app = dailyGoalsSummary(conflicts.map { (kind, target, _) -> DailyGoal(kind, target) })
    val band = dailyGoalsSummary(conflicts.map { (kind, _, target) -> DailyGoal(kind, target) })
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.control_goals_differ), style = Omb.text.rowTitle, color = Omb.colors.text)
        Text(stringResource(R.string.control_goals_app, app), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        Text(stringResource(R.string.control_goals_band, band), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.control_goals_use_app), { features.settleGoals(fromApp = true) })
            PillButton(stringResource(R.string.control_goals_use_band), { features.settleGoals(fromApp = false) }, style = PillStyle.TONAL)
        }
    }
}
