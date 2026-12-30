package club.touchtech.openmemeband.ui.labs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabSign
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.shortDate
import java.time.LocalDate

/**
 * The results of one test, one place each, oldest first: a dot for each, joined, and dashed lines at the reference of the newest report. A limit, as
 * "< 0,3", is a ring, for the value itself is not known.
 */
@Composable
internal fun LabChart(name: String, results: List<LabResult>) {
    val c = Omb.colors
    val latest = results.last()
    val told = results.map { it.value } + listOfNotNull(latest.low, latest.high)
    val spare = ((told.max() - told.min()).takeIf { it > 0 } ?: maxOf(told.max() * 0.1, 1.0)) * 0.15
    val bottom = told.min() - spare
    val height = told.max() + spare - bottom
    // What each place says when it is picked.
    val tips = results.map { listOfNotNull(shortDate(LocalDate.ofEpochDay(it.day)), labMeasure(it), labPlace(it)).joinToString("\u00A0· ") }
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChartScrub(slots = results.size, name = name, tip = { tips.getOrNull(it) }, modifier = Modifier.fillMaxWidth().height(140.dp), guide = c.text) { picked ->
            Canvas(Modifier.fillMaxSize()) {
                val slot = size.width / results.size
                val edge = 5.dp.toPx()
                fun x(i: Int) = slot * (i + 0.5f)
                fun y(value: Double) = (edge + (size.height - 2 * edge) * (1 - (value - bottom) / height)).toFloat()
                val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
                listOfNotNull(latest.low, latest.high).forEach {
                    drawLine(c.textSecondary.copy(alpha = 0.6f), Offset(0f, y(it)), Offset(size.width, y(it)), 1.5.dp.toPx(), pathEffect = dashes)
                }
                for (i in 1 until results.size) {
                    drawLine(c.primary, Offset(x(i - 1), y(results[i - 1].value)), Offset(x(i), y(results[i].value)), 2.dp.toPx())
                }
                results.forEachIndexed { i, r ->
                    val at = Offset(x(i), y(r.value))
                    val ink = c.primary.dimmedUnless(picked == i, picked != null)
                    drawCircle(ink, (if (picked == i) 6.dp else 4.dp).toPx(), at)
                    if (r.sign != LabSign.EXACT) drawCircle(c.surfaceContainer, 2.dp.toPx(), at)
                }
            }
        }
        LabelsAlong(
            listOf(shortDate(LocalDate.ofEpochDay(results.first().day)), shortDate(LocalDate.ofEpochDay(latest.day))), Omb.text.meta, c.textSecondary,
            Modifier.forTheEye(),
        )
        if (latest.low != null || latest.high != null) {
            androidx.compose.material3.Text(stringResource(club.touchtech.openmemeband.R.string.labs_chart_dashes), style = Omb.text.meta, color = c.textSecondary)
        }
    }
}
