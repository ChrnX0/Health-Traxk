package club.touchtech.openmemeband.ui.weight

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.lineHeight
import club.touchtech.openmemeband.ui.pressure.DOT
import club.touchtech.openmemeband.ui.settings.ChartDays
import club.touchtech.openmemeband.ui.settings.daysText
import club.touchtech.openmemeband.ui.settings.externalName
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.settings.number
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.trends.axisStyle
import kotlin.math.ceil
import kotlin.math.floor

/**
 * The part of a scale that a chart shows: all of the [values] and at least [least] around their middle, or a few hundred grams of water would look like a cliff.
 * A tenth of it is spare over the highest and under the lowest.
 */
internal class ChartSpan(values: List<Double>, least: Double) {
    private val middle = (values.min() + values.max()) / 2
    private val height = maxOf(values.max() - values.min(), least) * 1.2
    private val top = middle + height / 2

    /** How far down the chart [value] is, from 0 to 1. */
    fun down(value: Double): Float = ((top - value) / height).toFloat()

    class Marks(val numbers: List<Double>, val decimals: Int)

    /** The round numbers that get a line, from the top down: at least [APART] from each other and [edge] from both ends, as parts of the height. */
    fun marks(edge: Float): Marks {
        val step = STEPS.firstOrNull { it / height >= APART } ?: STEPS.last()
        val first = floor((top - height * edge) / step).toInt()
        val last = ceil((top - height * (1 - edge)) / step).toInt()
        return Marks((first downTo last).map { ScaleTrend.tenths(it * step) }, if (step < 1) 1 else 0)
    }

    companion object {
        private val STEPS = listOf(0.1, 0.2, 0.5, 1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0)

        /** Of the 180 dp of the chart these are 36, and a number beside it is 32 dp tall in the largest letters. */
        const val APART = 0.2f

        /**
         * For the [points] of a [kind], of which at least one has a value, and their trend, which may be over or under all of them. A change that may be water, or an
         * error of the scale, never takes up half of it.
         */
        fun of(kind: String, points: List<ExternalDays.Point?>): ChartSpan {
            val told = points.filterNotNull().flatMap { listOfNotNull(it.value, it.second) }
            return ChartSpan(told, least = 2 * if (kind == WEIGHT) told.max() * ScaleTrend.WATER else ScaleTrend.FAT_POINTS)
        }
    }
}

/** Over how many days without a weighing the trend is still drawn: whoever weighs once a month has a line, and a longer time is one that nobody knows of. */
private const val JOINED = 42

/** Places of the [points] that the line of the trend joins with each other. One that is too far from all others stands alone. */
internal fun runs(points: List<ExternalDays.Point?>): List<List<Int>> = points.indices.filter { points[it] != null }.fold(mutableListOf<MutableList<Int>>()) { runs, i ->
    val before = runs.lastOrNull()?.last()?.let(points::get)
    if (before != null && points[i]!!.to - before.to <= JOINED) runs.last() += i else runs += mutableListOf(i)
    runs
}

private val HEIGHT = 180.dp

/** A [chart] of a [span] of some scale: the numbers that it draws a line for stand at its end, each at its height, and [under] it goes what tells its places. */
@Composable
internal fun BesideNumbers(span: ChartSpan, under: @Composable (Modifier) -> Unit, chart: @Composable (Modifier, List<Double>) -> Unit) {
    val line = lineHeight(axisStyle)
    val marks = span.marks(edge = line / 4 / HEIGHT)
    val numbers = marks.numbers.map { number(it, marks.decimals) }
    val gutter = labelWidth(numbers, axisStyle) + 6.dp
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            chart(Modifier.weight(1f).height(HEIGHT), marks.numbers)
            Box(Modifier.width(gutter).height(HEIGHT)) {
                marks.numbers.forEachIndexed { i, mark ->
                    val from = (HEIGHT * span.down(mark) - line / 2).coerceIn(0.dp, HEIGHT - line)
                    Text(numbers[i], Modifier.align(Alignment.TopEnd).offset(y = from).forTheEye(), style = axisStyle, color = Omb.colors.textSecondary)
                }
            }
        }
        under(Modifier.padding(end = gutter))
    }
}

private const val DOT_ALPHA = 0.4f

/**
 * What the scale told on each day of the [points], or on average in each week, as a dot, and through them the trend as a line, once it [hasTrend]. At least one
 * of the points has a value. The dots are [each] by name.
 */
@Composable
internal fun ScaleChart(kind: String, points: List<ExternalDays.Point?>, hasTrend: Boolean, each: String) {
    val c = Omb.colors
    val span = ChartSpan.of(kind, points)
    val runs = if (hasTrend) runs(points) else emptyList()
    BesideNumbers(span, under = { ChartDays(points, it) }) { place, marks ->
        ChartScrub(
            slots = points.size,
            name = externalName(kind),
            tip = { i ->
                points[i]?.let { p ->
                    val trend = p.second?.takeIf { hasTrend }?.let { stringResource(R.string.wt_tip_trend, externalText(kind, ScaleTrend.tenths(it), null)) }
                    listOfNotNull(daysText(p), externalText(kind, ScaleTrend.tenths(p.value), null), trend).joinToString(DOT)
                }
            },
            modifier = place,
            guide = c.text,
        ) { picked ->
            Canvas(Modifier.fillMaxSize()) {
                val slot = size.width / points.size
                fun x(i: Int) = slot * (i + 0.5f)
                fun y(value: Double) = size.height * span.down(value)
                marks.forEach { drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, y(it)), Offset(size.width, y(it)), 1f) }
                val dot = if (hasTrend) c.primary.copy(alpha = DOT_ALPHA) else c.primary
                points.forEachIndexed { i, p ->
                    if (p != null) drawCircle(dot.dimmedUnless(picked == i, picked != null), (if (picked == i) 5.dp else 3.dp).toPx(), Offset(x(i), y(p.value)))
                }
                val stroke = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                for (run in runs) {
                    val on = run.mapNotNull { i -> points[i]?.second?.let { Offset(x(i), y(it)) } }
                    // What stands alone is a short stroke, wider than its dot, which is at the same height or close to it.
                    val half = Offset(6.dp.toPx(), 0f)
                    val ends = on.singleOrNull()?.let { listOf(it - half, it + half) } ?: on
                    val path = Path().apply { ends.forEachIndexed { i, at -> if (i == 0) moveTo(at.x, at.y) else lineTo(at.x, at.y) } }
                    drawPath(path, c.primary, style = stroke)
                }
                picked?.let(points::getOrNull)?.second?.takeIf { hasTrend }?.let { drawCircle(c.primary, 4.dp.toPx(), Offset(x(picked), y(it))) }
            }
        }
    }
    if (hasTrend) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LegendItem(c.primary.copy(alpha = DOT_ALPHA), each)
            LegendItem(c.primary, stringResource(R.string.wt_trend), line = true)
        }
    }
}
