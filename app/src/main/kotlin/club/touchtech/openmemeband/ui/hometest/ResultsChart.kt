package club.touchtech.openmemeband.ui.hometest

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.OnFirstLine
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.today.shortDate
import club.touchtech.openmemeband.ui.weight.BesideNumbers
import club.touchtech.openmemeband.ui.weight.ChartSpan
import club.touchtech.openmemeband.ui.workouts.dayName
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.ZoneId

/** What a [ResultsChart] draws of one number: its [values], one for each result, and null where a result has none. Of two lines one is [hollow], for whoever can't tell their colours apart. */
internal class ResultLine(val name: String, val color: Color, val values: List<Double?>, val hollow: Boolean = false)

/** From where to where the results of people alike are, for [each] of the results of a [ResultsChart], and null where nobody knows. */
internal class UsualBand(val name: String, val color: Color, val each: List<ClosedFloatingPointRange<Double>?>)

/**
 * The results of a test that were [begun] at these seconds, the oldest first. They stand evenly apart, however long it was from one to the next. All of the
 * [lines], and the [usual] band behind them, are in the [span], and [said] is what a result says inside a sentence.
 */
@Composable
internal fun ResultsChart(
    name: String, begun: List<Long>, zone: ZoneId, lines: List<ResultLine>, span: ChartSpan, usual: UsualBand? = null, said: @Composable (Int) -> String,
) {
    val c = Omb.colors
    val days = begun.map(zone::dayOf)
    BesideNumbers(span, under = { LabelsAlong(listOf(days.first(), days.last()).distinct().map { shortDate(it) }, Omb.text.meta, c.textSecondary, it) }) { place, marks ->
        ChartScrub(
            slots = begun.size,
            name = name,
            tip = { i ->
                // Of two on one day it takes the hour to tell which is which.
                val day = if (days.count { it == days[i] } > 1) whenText(begun[i], zone) else dayName(begun[i], zone)
                stringResource(R.string.today_sub, day, said(i))
            },
            modifier = place,
            guide = c.text,
        ) { picked ->
            Canvas(Modifier.fillMaxSize()) {
                fun at(i: Int, value: Double) = Offset(size.width * (i + 0.5f) / begun.size, size.height * span.down(value))
                usual?.each?.known()?.forEach { together ->
                    val ranges = together.map { it to usual.each[it]!! }
                    // It goes on to the middle between two results, or to the end of the chart.
                    val (from, to) = size.width * together.first / begun.size to size.width * (together.last + 1) / begun.size
                    val most = ranges.map { (i, range) -> at(i, range.endInclusive) }
                    val least = ranges.map { (i, range) -> at(i, range.start) }
                    val edge = listOf(Offset(from, most.first().y)) + most + Offset(to, most.last().y) + Offset(to, least.last().y) + least.asReversed() + Offset(from, least.first().y)
                    drawPath(Path().apply { edge.forEachIndexed { i, dot -> if (i == 0) moveTo(dot.x, dot.y) else lineTo(dot.x, dot.y) } }, usual.color.copy(alpha = BAND_ALPHA))
                }
                marks.forEach { drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, at(0, it).y), Offset(size.width, at(0, it).y), 1f) }
                val told = lines.map { line -> line.values.mapIndexedNotNull { i, value -> value?.let { i to at(i, it) } } }
                lines.zip(told).forEach { (line, dots) ->
                    val path = Path().apply { dots.forEachIndexed { nth, (_, dot) -> if (nth == 0) moveTo(dot.x, dot.y) else lineTo(dot.x, dot.y) } }
                    drawPath(path, line.color.copy(alpha = LINE_ALPHA), style = Stroke(LINE.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                lines.zip(told).forEach { (line, dots) ->
                    dots.forEach { (i, dot) ->
                        val large = i == (picked ?: begun.lastIndex)
                        mark(dot, line.color.dimmedUnless(picked == i, picked != null), if (large) 6.dp else 5.dp, line.hollow, c.surfaceContainer)
                    }
                }
            }
        }
    }
    if (lines.size > 1 || usual != null) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            lines.forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OnFirstLine(noteStyle()) {
                        Canvas(Modifier.width(24.dp).height(12.dp)) {
                            drawLine(line.color.copy(alpha = LINE_ALPHA), Offset(0f, center.y), Offset(size.width, center.y), LINE.toPx(), StrokeCap.Round)
                            mark(center, line.color, 5.dp, line.hollow, c.surfaceContainer)
                        }
                    }
                    Text(line.name, style = noteStyle(), color = c.textSecondary)
                }
            }
            if (usual != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OnFirstLine(noteStyle()) { Canvas(Modifier.width(24.dp).height(12.dp)) { drawRoundRect(usual.color.copy(alpha = BAND_ALPHA), cornerRadius = CornerRadius(3.dp.toPx())) } }
                    Text(usual.name, style = noteStyle(), color = c.textSecondary)
                }
            }
        }
    }
}

private val LINE = 2.5.dp
private const val LINE_ALPHA = 0.5f
private const val BAND_ALPHA = 0.14f

/** The places of what is known, those next to each other together. */
private fun List<Any?>.known(): List<IntRange> = indices.filter { this[it] != null }.fold(emptyList()) { all, i ->
    val last = all.lastOrNull()
    if (last?.last == i - 1) all.dropLast(1) + listOf(last.first..i) else all + listOf(i..i)
}

/** A result: a dot, or a ring when it is [hollow]. The colour of the card, [behind] it, parts it from the lines. */
private fun DrawScope.mark(at: Offset, color: Color, radius: Dp, hollow: Boolean, behind: Color) {
    drawCircle(behind, radius.toPx() + 1.5.dp.toPx(), at)
    if (hollow) drawCircle(color, radius.toPx() - 1.25.dp.toPx(), at, style = Stroke(LINE.toPx())) else drawCircle(color, radius.toPx(), at)
}
