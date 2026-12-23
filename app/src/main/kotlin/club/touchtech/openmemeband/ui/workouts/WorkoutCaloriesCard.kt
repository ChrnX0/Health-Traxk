package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.UsualCalories
import club.touchtech.openmemeband.protocol.activity.WorkoutCalories
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Columns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.formatMinutes

/**
 * Where in the workout the calories went. The bars hold what the band calls active calories: its total for the workout,
 * the one on top of the page, is [total], and it never says what else is in there.
 */
@Composable
internal fun WorkoutCaloriesCard(calories: WorkoutCalories, active: Int, total: Int?, usual: UsualCalories?, length: Int) {
    val c = Omb.colors
    val title = stringResource(R.string.wcal_title)
    val rates = calories.rates
    val highest = rates[calories.peak] ?: 0.0
    val top = maxOf(highest, usual?.perMinute ?: 0.0).toFloat()

    @Composable
    fun rate(kcal: Double) = stringResource(R.string.wcal_rate, oneDecimal(kcal))
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CardHead(title, stringResource(R.string.wcal_avg_max, oneDecimal(calories.perMinute), oneDecimal(highest)), R.drawable.ic_local_fire_department, c.move)
        ChartScrub(
            slots = rates.size,
            tip = { i -> rates.getOrNull(i)?.let { stringResource(R.string.workouts_value_level, clock(i * calories.stretchS), rate(it)) } },
            modifier = Modifier.fillMaxWidth(),
            mirrorInRtl = true,
        ) { picked ->
            Columns(rates.size, 96.dp, 2.dp, title, line = usual?.let { it.perMinute.toFloat() / top }) { i ->
                val color = if (i == calories.peak) c.move else c.move.copy(alpha = 0.45f)
                rates[i]?.let { listOf(it.toFloat() / top to color.dimmedUnless(i == picked, picked != null)) }.orEmpty()
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clock(0), style = Omb.text.meta, color = c.textSecondary)
            Text(clock(minOf(rates.size * calories.stretchS, length)), style = Omb.text.meta, color = c.textSecondary)
        }
        val more = total != null && total > active
        if (more) Text(stringResource(R.string.wcal_of_total, count(active), count(total)), style = Omb.text.rowSub, color = c.textSecondary)
        usual?.let { Text(stringResource(R.string.wcal_usual, rate(it.perMinute), it.workouts), style = Omb.text.rowSub, color = c.textSecondary) }
        Explain(
            *listOfNotNull(
                stringResource(R.string.wcal_how),
                stringResource(R.string.wcal_bars, formatMinutes(calories.stretchS / 60)),
                if (more) stringResource(R.string.wcal_total) else null,
                stringResource(R.string.wcal_estimate),
            ).toTypedArray(),
        )
    }
}
