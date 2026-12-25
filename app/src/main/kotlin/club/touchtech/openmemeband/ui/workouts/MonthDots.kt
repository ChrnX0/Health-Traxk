package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.LegendItem
import java.time.YearMonth

/** What was measured in a [month], the oldest first, and the [mean] that is told of it; null while there is none to tell. */
internal data class MonthDots(val month: YearMonth, val values: List<Int>, val mean: Int?)

/**
 * Each value of [months] is a dot in its month, and the mean of a month a line across it. From its middle to its edge the chart is worth at least
 * [leastReach], so that values which hardly differ don't fill it from the floor to the top. A dot is called [each], and [says] tells a month.
 */
@Composable
internal fun DotsByMonth(months: List<MonthDots>, name: String, leastReach: Float, each: String, says: @Composable (MonthDots) -> String) {
    val c = Omb.colors
    val all = months.flatMap { it.values }
    val middle = (all.min() + all.max()) / 2f
    val reach = maxOf((all.max() - all.min()) / 2f, leastReach)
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
                fun y(value: Int) = size.height / 2 - (value - middle) / reach * (size.height / 2 - dot)
                months.forEachIndexed { i, month ->
                    val left = (if (rtl) months.lastIndex - i else i) * (wide + gap)
                    val one = c.heart.copy(alpha = DOT_ALPHA).dimmedUnless(i == picked, picked != null)
                    month.values.forEachIndexed { j, value ->
                        val across = (j + 0.5f) / month.values.size
                        drawCircle(one, dot, Offset(left + wide * (if (rtl) 1 - across else across), y(value)))
                    }
                    month.mean?.let {
                        drawLine(c.heart.dimmedUnless(i == picked, picked != null), Offset(left + dot / 2, y(it)), Offset(left + wide - dot / 2, y(it)), dot, StrokeCap.Round)
                    }
                }
            }
        }
        LabelsAlong(listOf(months.first(), months.last()).map { shortName(it.month) }, Omb.text.meta, c.textSecondary)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        LegendItem(c.heart.copy(alpha = DOT_ALPHA), each)
        LegendItem(c.heart, stringResource(R.string.mheart_mean), line = true)
    }
}

private const val DOT_ALPHA = 0.4f
