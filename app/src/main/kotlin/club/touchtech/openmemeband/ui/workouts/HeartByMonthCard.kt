package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HeartByMonth
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.trends.TileTitle
import java.time.YearMonth

/** The heart rate of the runs of some months, all [found] at one pace; null when only the resting heart rate is missing to know it. */
internal data class HeartMonths(val found: HeartByMonth?)

/** Whether the heart rate that the same pace takes has changed from one month to another, and every run it is told by. On a [treadmill] nobody measured the way. */
@Composable
internal fun HeartByMonthCard(hearts: HeartMonths, treadmill: Boolean) = DetailCard {
    val c = Omb.colors
    val title = @Composable { TileTitle(R.drawable.ic_favorite, stringResource(R.string.mheart_title), c.heart, c.text) }
    val found = hearts.found
    if (found == null) {
        title()
        Text(stringResource(R.string.mheart_no_resting), style = Omb.text.body, color = c.text)
        return@DetailCard
    }
    val atPace = stringResource(R.string.workouts_value_pace, pace(found.paceS))
    val change = found.change
    val last = found.months.mapNotNull { m -> m.bpm?.let { m.month to it } }.lastOrNull()
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        title()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                when {
                    last == null -> stringResource(R.string.mheart_few)
                    change == null -> stringResource(R.string.workouts_value_bpm, last.second)
                    !change.differs -> stringResource(R.string.mheart_same, inside(change.from))
                    change.beats < 0 -> stringResource(R.string.mheart_less, -change.beats, inside(change.from))
                    else -> stringResource(R.string.mheart_more, change.beats, inside(change.from))
                },
                style = Omb.text.figureS, color = c.text,
            )
            Note(
                if (last == null) stringResource(R.string.mheart_few_note, HeartByMonth.MIN_RUNS, atPace)
                else stringResource(R.string.mheart_to_run, atPace, inside(last.first)),
            )
            if (last != null && change == null) Note(stringResource(R.string.mheart_one, HeartByMonth.MIN_RUNS))
        }
    }
    if (change != null) {
        val cells = found.months.filter { it.month == change.from || it.month == change.to }.map {
            Measure(monthName(it.month.atDay(1)), stringResource(R.string.workouts_value_bpm, it.bpm ?: 0), counted(R.plurals.mheart_runs, it.runs.size))
        }
        MeasureGrid(cells, maxColumns = 2, labelColor = c.textSecondary, valueColor = c.text, rowGap = 14.dp)
    }
    // Each run by the beats that it comes to.
    val dots = found.months.map { month -> MonthDots(month.month, month.runs.map { it.bpm }, month.bpm) }
    DotsByMonth(dots, stringResource(R.string.mheart_chart, atPace), LEAST_REACH, stringResource(R.string.mheart_each)) { says(it) }
    Explain(
        *listOfNotNull(
            R.string.mheart_how_line, R.string.mheart_how_runs, R.string.mheart_how_change, R.string.mheart_how_study,
            R.string.hpace_how_treadmill.takeIf { treadmill }, R.string.mheart_how_limits,
        ).map { stringResource(it) }.toTypedArray(),
    )
}

/** A [month] as a sentence says it: "julho de 2026". */
@Composable
private fun inside(month: YearMonth): String = monthName(month.atDay(1), inside = true)

/** So many beats from the middle of the chart to its edge, at least. */
private const val LEAST_REACH = 10f

/** What the runs of a [month] come to: their mean, or from the lowest to the highest while they are too few for one. */
@Composable
private fun says(month: MonthDots): String {
    val beats = month.values
    val runs = counted(R.plurals.mheart_runs, beats.size)
    val mean = month.mean
    return when {
        mean != null -> stringResource(R.string.mheart_tip_mean, mean, runs)
        beats.isEmpty() -> stringResource(R.string.mheart_tip_none)
        beats.min() == beats.max() -> stringResource(R.string.mheart_tip_one, runs, beats.first())
        else -> stringResource(R.string.mheart_tip_range, runs, beats.min(), beats.max())
    }
}
