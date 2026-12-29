package club.touchtech.openmemeband.ui.movers

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.Estimate
import club.touchtech.openmemeband.protocol.discovery.HeartMovers
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.lineHeight
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.ScoreAxis
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.today.scoreStyle
import club.touchtech.openmemeband.ui.today.scoreWidth

/** How far the scale goes to both sides of what is usual, however little the pulse moves: a chart of next to nothing would look like a mountain. */
private const val LEAST_BEATS = 5

private const val QUARTER_MIN = 15

/** Whether there is a course to draw: one part alone goes nowhere, and without what is in the middle nothing leads from before to after. */
internal val HeartMovers.Course.drawn: Boolean get() = during.any { it != null } && (before + during + after).count { it != null } > 1

/** How the pulse goes from an hour before something to an hour after it, by how far it is from what is usual at that time. */
@Composable
internal fun CourseCard(course: HeartMovers.Course) {
    val c = Omb.colors
    val parts = course.before + course.during + course.after
    val beats = Beats.of(parts.filterNotNull(), LEAST_BEATS)
    val from = course.before.size
    val until = from + course.during.size
    val name = stringResource(R.string.movers_course)
    // The lines are where the middles of their numbers are, and large numbers make room for themselves.
    val line = lineHeight(scoreStyle)
    val height = (line * (beats.marks.size * 1.25f)).coerceAtLeast(140.dp)
    val marks = beats.marks.asReversed().map(::signed)
    val gap = 8.dp
    DetailCard {
        CardHeader(name)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            ScoreAxis(marks, height)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChartScrub(
                    parts.size, name, tip = { i -> parts[i]?.let { partText(course, i, it) } }, guide = c.heart.copy(alpha = 0.35f), lead = scoreWidth(marks) + gap,
                ) { picked ->
                    Canvas(Modifier.fillMaxWidth().height(height).padding(vertical = line / 2)) {
                        fun x(part: Float) = size.width * part / parts.size
                        fun y(value: Double) = size.height * (1 - beats.at(value))
                        drawRect(c.textSecondary.copy(alpha = 0.1f), Offset(x(from.toFloat()), 0f), Size(x(until.toFloat()) - x(from.toFloat()), size.height))
                        val hair = 1.dp.toPx()
                        for (mark in beats.marks) y(mark.toDouble()).let { drawLine(c.textSecondary.copy(alpha = 0.2f), Offset(0f, it), Offset(size.width, it), hair) }
                        drawLine(
                            c.textSecondary, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                        )
                        for (run in parts.runs()) {
                            fun middle(part: Int, value: Double) = Offset(x(part + 0.5f), y(value))
                            // One part by itself is as wide as it lasts, and still has a height to be seen by.
                            val top = run.map { (i, one) -> middle(i, one.high) }.widened(x(0.5f))
                            val bottom = run.map { (i, one) -> middle(i, one.low) }.widened(x(0.5f))
                            drawPath(Path().apply { (top + bottom.asReversed()).forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }, c.heart.copy(alpha = MARGIN_ALPHA))
                            run.map { (i, one) -> middle(i, one.value) }.widened(x(0.5f)).zipWithNext { a, b -> drawLine(c.heart, a, b, 2.dp.toPx(), StrokeCap.Round) }
                        }
                        val at = picked?.let { parts[it] } ?: return@Canvas
                        val dot = Offset(x(picked + 0.5f), y(at.value))
                        drawCircle(c.heart, 6.dp.toPx(), dot)
                        drawCircle(c.surfaceContainer, 3.dp.toPx(), dot)
                    }
                }
                Under((from + until) / 2f / parts.size)
            }
        }
        LegendItem(c.heart, stringResource(R.string.movers_legend_difference), line = true)
        LegendItem(c.textSecondary, stringResource(R.string.movers_legend_usual), line = true)
        LegendItem(c.heart.copy(alpha = MARGIN_ALPHA), stringResource(R.string.movers_legend_margin))
    }
}

/** The parts that follow one another without a gap, each with its place. */
internal fun List<Estimate?>.runs(): List<List<Pair<Int, Estimate>>> {
    val runs = mutableListOf<MutableList<Pair<Int, Estimate>>>()
    forEachIndexed { i, one ->
        if (one == null) return@forEachIndexed
        if (getOrNull(i - 1) == null) runs += mutableListOf<Pair<Int, Estimate>>()
        runs.last() += i to one
    }
    return runs
}

/** From the middle of the first part and of the last one on to where they begin and end, [by] to each side. */
private fun List<Offset>.widened(by: Float): List<Offset> = listOf(first().copy(x = first().x - by)) + this + last().copy(x = last().x + by)

/** "15 a 30 min antes · +3 bpm, deve ser de −1 a +7 bpm". */
@Composable
private fun partText(course: HeartMovers.Course, i: Int, one: Estimate): String {
    val from = course.before.size
    val until = from + course.during.size
    val (where, first, last) = when {
        i < from -> Triple(R.string.movers_part_before, (from - i - 1) * QUARTER_MIN, (from - i) * QUARTER_MIN)
        i < until -> Triple(R.string.movers_part_during, course.minutes * (i - from) / course.during.size, course.minutes * (i - from + 1) / course.during.size)
        else -> Triple(R.string.movers_part_after, (i - until) * QUARTER_MIN, (i - until + 1) * QUARTER_MIN)
    }
    return stringResource(R.string.movers_part, stringResource(where, rangeText(minutesText(first, last), minutesText(last, last))), difference(one.value), one.margin())
}

/** "45 min", and "60 min" with it: hours only come in once the [longest] of the two is more than one. */
@Composable
private fun minutesText(minutes: Int, longest: Int): String = if (longest <= 60) stringResource(R.string.set_minutes, minutes) else formatMinutes(minutes)

/** The hour before at the start, the hour after at the end, and what lies between them under its [middle], one line further down where they would touch. */
@Composable
private fun Under(middle: Float) {
    val labels = listOf(stringResource(R.string.movers_hour_before), stringResource(R.string.movers_during), stringResource(R.string.movers_hour_after))
    val texts = @Composable {
        labels.forEachIndexed { i, label -> Text(label, Modifier.forTheEye(), style = Omb.text.meta, color = Omb.colors.textSecondary, textAlign = if (i == labels.lastIndex) TextAlign.End else null) }
    }
    Layout(texts, Modifier.fillMaxWidth()) { all, constraints ->
        val width = constraints.maxWidth
        val gap = 6.dp.roundToPx()
        val (first, mid, last) = all.map { it.measure(Constraints(maxWidth = (width - gap) / 2)) }
        val at = (width * middle - mid.width / 2f).toInt().coerceIn(0, (width - mid.width).coerceAtLeast(0))
        val line = maxOf(first.height, last.height)
        val apart = at >= first.width + gap && at + mid.width + gap <= width - last.width
        layout(width, if (apart) maxOf(line, mid.height) else line + mid.height) {
            first.placeRelative(0, 0)
            mid.placeRelative(at, if (apart) 0 else line)
            last.placeRelative(width - last.width, 0)
        }
    }
}
