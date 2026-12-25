package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HeartByMonth
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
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
    Runs(found, stringResource(R.string.mheart_chart, atPace))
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

/** Each run is a dot in its month, by the beats that it comes to, and the mean of a month a line across it. */
@Composable
private fun Runs(found: HeartByMonth, name: String) {
    val c = Omb.colors
    val months = found.months
    val all = months.flatMap { month -> month.runs.map { it.bpm } }
    // Runs that hardly differ stay near the middle, and don't fill the chart from the floor to the top.
    val middle = (all.min() + all.max()) / 2f
    val reach = maxOf((all.max() - all.min()) / 2f, LEAST_REACH)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ChartScrub(
            slots = months.size,
            name = name,
            tip = { i -> months.getOrNull(i)?.let { stringResource(R.string.today_sub, shortName(it.month), says(it)) } },
            modifier = Modifier.fillMaxWidth(),
            mirrorInRtl = true,
        ) { picked ->
            Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                val dot = 3.dp.toPx()
                val gap = 5.dp.toPx()
                val wide = (size.width - gap * (months.size - 1)) / months.size
                fun y(bpm: Int) = size.height / 2 - (bpm - middle) / reach * (size.height / 2 - dot)
                months.forEachIndexed { i, month ->
                    val left = (if (rtl) months.lastIndex - i else i) * (wide + gap)
                    val run = c.heart.copy(alpha = RUN_ALPHA).dimmedUnless(i == picked, picked != null)
                    month.runs.forEachIndexed { j, one ->
                        val across = (j + 0.5f) / month.runs.size
                        drawCircle(run, dot, Offset(left + wide * (if (rtl) 1 - across else across), y(one.bpm)))
                    }
                    month.bpm?.let {
                        drawLine(c.heart.dimmedUnless(i == picked, picked != null), Offset(left + dot / 2, y(it)), Offset(left + wide - dot / 2, y(it)), dot, StrokeCap.Round)
                    }
                }
            }
        }
        LabelsAlong(listOf(months.first(), months.last()).map { shortName(it.month) }, Omb.text.meta, c.textSecondary)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LegendItem(c.heart.copy(alpha = RUN_ALPHA), stringResource(R.string.mheart_each))
        LegendItem(c.heart, stringResource(R.string.mheart_mean), line = true)
    }
}

private const val RUN_ALPHA = 0.4f

/** So many beats from the middle of the chart to its edge, at least. */
private const val LEAST_REACH = 10f

/** What the runs of a [month] come to: their mean, or from the lowest to the highest while they are too few for one. */
@Composable
private fun says(month: HeartByMonth.Month): String {
    val runs = counted(R.plurals.mheart_runs, month.runs.size)
    val beats = month.runs.map { it.bpm }
    val mean = month.bpm
    return when {
        mean != null -> stringResource(R.string.mheart_tip_mean, mean, runs)
        beats.isEmpty() -> stringResource(R.string.mheart_tip_none)
        beats.min() == beats.max() -> stringResource(R.string.mheart_tip_one, runs, beats.first())
        else -> stringResource(R.string.mheart_tip_range, runs, beats.min(), beats.max())
    }
}
