package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.sleepTimeline
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.roundToInt

/** One bar of a bar chart: its height as 0..1 of the chart, or null for a flat placeholder. */
data class Bar(val fraction: Float?, val color: Color)

/**
 * The bars of a day by the hour. An hour of zero keeps its stub in [none] and one still to come a fainter one in
 * [ahead]; an hour nobody measured is left empty, because it isn't a zero.
 */
internal fun hourBars(values: List<Int?>, now: Int?, ahead: Color, none: Color, color: (Int) -> Color): List<Bar> {
    val max = values.filterNotNull().maxOrNull()?.coerceAtLeast(1) ?: 1
    return values.mapIndexed { h, v ->
        when {
            now != null && h > now -> Bar(null, ahead)
            v == null -> Bar(null, Color.Transparent)
            v <= 0 -> Bar(null, none)
            else -> Bar(v / max.toFloat(), color(h))
        }
    }
}

/**
 * A row of rounded bars sharing the width (the hourly charts). A null fraction draws the 4 dp
 * "nothing here" stub, fully rounded, in [Bar.color]; real bars never go below 4 dp.
 *
 * With [tip] the bars can be touched: a tap, or a hold and slide, picks a bar and shows what [tip]
 * says about it. [tapToPick] false keeps plain taps for a tile underneath.
 */
@Composable
fun Bars(
    bars: List<Bar>,
    height: Dp,
    description: String,
    modifier: Modifier = Modifier,
    gap: Dp = 3.dp,
    radius: Dp = 2.dp,
    tapToPick: Boolean = true,
    tip: (@Composable (Int) -> String?)? = null,
) {
    if (tip == null) {
        BarsCanvas(bars, height, modifier.semantics { contentDescription = description }, gap, radius, picked = null)
    } else {
        ChartScrub(slots = bars.size, name = description, tip = tip, modifier = modifier.fillMaxWidth(), tapToPick = tapToPick) { picked ->
            BarsCanvas(bars, height, Modifier, gap, radius, picked)
        }
    }
}

@Composable
private fun BarsCanvas(bars: List<Bar>, height: Dp, modifier: Modifier, gap: Dp, radius: Dp, picked: Int?) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (bars.isEmpty()) return@Canvas
        val g = gap.toPx()
        val w = (size.width - g * (bars.size - 1)) / bars.size
        val stub = 4.dp.toPx()
        bars.forEachIndexed { i, b ->
            val x = i * (w + g)
            val h = if (b.fraction == null) stub else (size.height * b.fraction).coerceAtLeast(stub)
            val r = if (b.fraction == null) stub / 2 else radius.toPx()
            drawRoundRect(b.color.dimmedUnless(i == picked, picked != null), Offset(x, size.height - h), Size(w, h), CornerRadius(r))
        }
    }
}

/** The hours under a day-long chart. */
@Composable
fun HourAxis(color: Color, modifier: Modifier = Modifier) = LabelsAlong(axisHours(), Omb.text.meta, color, modifier)

/**
 * A small line of a day's readings, averaged into half-hour buckets and stretched over the time
 * the readings cover (the tiles' sparklines). Its bottom is the lowest of them, unless [from] says where it is.
 * It says nothing to a screen reader: the tile has said its name and value.
 */
@Composable
fun Sparkline(points: List<Pair<Int, Int>>, color: Color, modifier: Modifier = Modifier, height: Dp = 34.dp, minRange: Int = 10, from: Int? = null) {
    val buckets = remember(points) {
        points.groupBy { it.first / 1800 }.toSortedMap().map { (k, v) -> k to v.map { it.second }.average().toFloat() }
    }
    Canvas(modifier.fillMaxWidth().height(height)) {
        if (buckets.isEmpty()) return@Canvas
        val x0 = buckets.first().first
        val x1 = buckets.last().first.coerceAtLeast(x0 + 1)
        val lo = from?.toFloat() ?: buckets.minOf { it.second }
        val hi = buckets.maxOf { it.second }.coerceAtLeast(lo + minRange)
        val pad = 2.dp.toPx()
        var previous: Offset? = null
        var previousBucket = -2
        buckets.forEachIndexed { i, (k, v) ->
            val x = if (buckets.size == 1) size.width / 2 else pad + (size.width - 2 * pad) * (k - x0) / (x1 - x0).toFloat()
            val y = pad + (size.height - 2 * pad) * (1 - (v - lo) / (hi - lo))
            val here = Offset(x, y)
            if (previousBucket == k - 1) previous?.let { drawLine(color, it, here, 2.dp.toPx(), StrokeCap.Round) }
            if (previousBucket != k - 1 && buckets.getOrNull(i + 1)?.first != k + 1) {
                drawCircle(color, 2.dp.toPx(), here)
            }
            previous = here
            previousBucket = k
        }
    }
}

/** The Today goal ring: a 5 dp track and an arc from 12 o'clock. */
@Composable
fun GoalRing(fraction: Float, track: Color, arc: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(56.dp)) {
        val stroke = 5.dp.toPx()
        val r = 24.dp.toPx()
        val topLeft = Offset(center.x - r, center.y - r)
        drawCircle(track, r, style = Stroke(stroke))
        if (fraction > 0f) {
            drawArc(arc, -90f, 360f * fraction, useCenter = false, topLeft = topLeft, size = Size(2 * r, 2 * r), style = Stroke(stroke, cap = StrokeCap.Round))
        }
    }
}

/** Stage colours as the sleep designs use them. */
@Composable
fun stageColor(stage: SleepStage): Color = when (stage) {
    SleepStage.AWAKE, SleepStage.OUT_OF_BED -> Omb.colors.energy
    SleepStage.REM -> Omb.colors.water
    SleepStage.LIGHT, SleepStage.SLEEPING -> Omb.colors.sleep.copy(alpha = 0.4f)
    SleepStage.DEEP -> Omb.colors.sleep
}

/** The sleep tile's hypnogram, leaving unrecorded intervals blank. How long each stage was is for the sleep page to tell. */
@Composable
fun MiniHypnogram(stages: List<HealthStore.Stage>, start: Long, end: Long, slices: Int = 20) {
    if (stages.isEmpty() || end <= start) return
    val picked = remember(stages, start, end, slices) {
        sleepTimeline(stages.map { SleepSegment(it.start, it.end, it.stage) }, start, end, slices)
    }
    Row(
        Modifier.fillMaxWidth().height(34.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        picked.forEach { stage ->
            val h = when (stage) {
                SleepStage.AWAKE, SleepStage.OUT_OF_BED -> 34.dp
                SleepStage.LIGHT, SleepStage.SLEEPING -> 28.dp
                SleepStage.DEEP -> 20.dp
                SleepStage.REM -> 10.dp
                null -> 0.dp
            }
            val bar = Modifier.weight(1f).height(h)
            Box(if (stage == null) bar else bar.clip(RoundedCornerShape(3.dp)).background(stageColor(stage)))
        }
    }
}

/**
 * A day-long line (x = seconds since midnight) with optional fill under it and dashed lines
 * across, at [reference] and at each of [limits]. Breaks where readings are more than
 * [LineSeries.gap] seconds apart.
 * What is [usual] in each hour since midnight is a ribbon behind it, with a gap at an hour that has none.
 *
 * With [tip] the first series can be touched: a tap, or a hold and slide, picks the nearest point
 * and shows what [tip] says about it (its second of the day and value). [lead] is the room that the
 * names beside the chart take, for a bubble wider than the chart.
 */
@Composable
fun DayLine(
    series: List<LineSeries>,
    lo: Float,
    hi: Float,
    height: Dp,
    description: String,
    modifier: Modifier = Modifier,
    reference: Float? = null,
    referenceColor: Color = Color.Transparent,
    limits: List<Float> = emptyList(),
    grid: Color? = null,
    marks: List<DayMark> = emptyList(),
    lead: Dp = 0.dp,
    usual: List<ClosedRange<Double>?> = emptyList(),
    usualColor: Color = Color.Transparent,
    tip: (@Composable (second: Int, value: Int) -> String?)? = null,
) {
    val lines = remember(series) { series.map { it to it.bucketed() } }
    val ribbon = remember(usual) { usual.ribbon() }
    val range = (hi - lo).takeIf { it > 0 } ?: 1f
    val markFill = Omb.colors.surface
    val card = Omb.colors.surfaceContainer
    val chart: @Composable (Pair<Int, Float>?) -> Unit = { mark ->
        Canvas(Modifier.fillMaxWidth().height(height)) {
            fun x(t: Int) = size.width * t / 86_400f
            fun y(v: Float) = size.height * (1 - (v - lo) / range)
            ribbon.forEach { edge ->
                fun point(second: Int, v: Double) = Offset(x(second), y(v.toFloat().coerceIn(lo, hi)))
                val around = edge.map { (second, r) -> point(second, r.endInclusive) } + edge.asReversed().map { (second, r) -> point(second, r.start) }
                drawPath(Path().apply { around.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }, usualColor)
            }
            if (grid != null) {
                val stroke = 1.dp.toPx()
                val half = stroke / 2f
                drawLine(grid, Offset(0f, half), Offset(size.width, half), stroke)
                drawLine(grid, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), stroke)
                drawLine(grid, Offset(0f, size.height - half), Offset(size.width, size.height - half), stroke)
            }
            (listOfNotNull(reference) + limits).forEach { value ->
                drawLine(
                    referenceColor, Offset(0f, y(value)), Offset(size.width, y(value)), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                )
            }
            lines.forEach { (s, _) ->
                val color = s.range ?: return@forEach
                val wide = (size.width * s.bucket / 86_400f * 0.8f).coerceAtLeast(1f)
                s.ranges().forEach { (at, low, high) ->
                    drawRoundRect(color, Offset(x(at) - wide / 2, y(high.toFloat())), Size(wide, y(low.toFloat()) - y(high.toFloat())), CornerRadius(wide / 2))
                }
            }
            lines.forEach { (s, pts) -> drawSeries(s, pts, ::x, ::y) }
            val first = lines.firstOrNull()?.first
            if (first != null) marks.forEach { drawDayMark(Offset(x(it.second), y(it.value.toFloat())), first.color, card, it.filled) }
            // The picked point, ringed in the line's colour.
            if (mark != null && first != null) {
                val at = Offset(x(mark.first), y(mark.second).coerceIn(0f, size.height))
                drawCircle(first.color, first.width.toPx() * 2.2f, at)
                drawCircle(markFill, first.width.toPx() * 1.1f, at)
            }
        }
    }
    val points = lines.firstOrNull()?.second.orEmpty()
    if (tip == null || points.isEmpty()) {
        Box(modifier.semantics { contentDescription = description }) { chart(null) }
    } else {
        ChartScrub(
            slots = points.size,
            name = description,
            tip = { i -> points.getOrNull(i)?.let { tip(it.first, it.second.roundToInt()) } },
            modifier = modifier.fillMaxWidth(),
            center = { i -> (points.getOrNull(i)?.first ?: 0) / 86_400f },
            guide = lines.first().first.color.copy(alpha = 0.35f),
            lead = lead,
        ) { picked -> chart(picked?.let(points::getOrNull)) }
    }
}

/** Each run of hours in a row that have a range, as the points of its edges: the middle of each hour, and flat from there to where the run begins and ends. */
internal fun List<ClosedRange<Double>?>.ribbon(): List<List<Pair<Int, ClosedRange<Double>>>> {
    val runs = mutableListOf<MutableList<Pair<Int, ClosedRange<Double>>>>()
    forEachIndexed { hour, range ->
        if (range == null) return@forEachIndexed
        if (getOrNull(hour - 1) == null) runs += mutableListOf(hour * 3600 to range)
        runs.last() += hour * 3600 + 1800 to range
        if (getOrNull(hour + 1) == null) runs.last() += (hour + 1) * 3600 to range
    }
    return runs
}

/** A single reading marked on a [DayLine], in its first line's colour: a dot, or a ring when not [filled]. */
data class DayMark(val second: Int, val value: Int, val filled: Boolean)

/** [DayMark] as it is drawn, with the [card] showing around it where it lies on the line. */
internal fun DrawScope.drawDayMark(at: Offset, color: Color, card: Color, filled: Boolean) {
    val radius = 4.5.dp.toPx()
    val ring = 2.dp.toPx()
    drawCircle(card, radius + ring, at)
    drawCircle(color, radius, at)
    if (!filled) drawCircle(card, radius - ring, at)
}

/** One line on a [DayLine]. */
data class LineSeries(
    val points: List<Pair<Int, Int>>,
    val color: Color,
    val width: Dp = 2.5.dp,
    val dashed: Boolean = false,
    val fill: Color? = null,
    val gap: Int = 45 * 60,
    /** Draws the lowest to highest reading of each bucket behind the line, which only has their average. */
    val range: Color? = null,
    /** Averages readings into buckets this many seconds wide, to calm all-day lines. */
    val bucket: Int = 15 * 60,
)

/** The series as it is drawn: (second of the day, average) per [LineSeries.bucket], in time order. */
private fun LineSeries.bucketed(): List<Pair<Int, Float>> =
    points.groupBy { it.first / bucket }.toSortedMap().map { (k, v) -> (k * bucket + bucket / 2) to v.map { it.second }.average().toFloat() }

/** The lowest and highest reading of each bucket with more than one value, at the bucket's middle. */
internal fun LineSeries.ranges(): List<Triple<Int, Int, Int>> = points.groupBy { it.first / bucket }.toSortedMap()
    .map { (k, v) -> Triple(k * bucket + bucket / 2, v.minOf { it.second }, v.maxOf { it.second }) }.filter { it.second < it.third }

/**
 * Seconds apart from which readings are not joined: three times the usual wait between them, so that a band
 * measuring every half hour still has a line and one measuring every minute shows where it stopped.
 */
internal fun readingGap(points: List<Pair<Int, Int>>): Int {
    val waits = points.map { it.first }.zipWithNext { a, b -> b - a }.sorted()
    return if (waits.isEmpty()) 30 * 60 else (waits[waits.size / 2] * 3).coerceIn(30 * 60, 95 * 60)
}

private fun DrawScope.drawSeries(s: LineSeries, pts: List<Pair<Int, Float>>, x: (Int) -> Float, y: (Float) -> Float) {
    if (pts.isEmpty()) return
    val runs = mutableListOf(mutableListOf(pts.first()))
    pts.drop(1).forEach { p -> if (p.first - runs.last().last().first > s.gap) runs += mutableListOf(p) else runs.last() += p }
    runs.forEach { run ->
        if (run.size == 1) {
            drawCircle(s.color, s.width.toPx() * 1.2f, Offset(x(run[0].first), y(run[0].second)))
            return@forEach
        }
        val line = Path().apply {
            moveTo(x(run[0].first), y(run[0].second))
            run.drop(1).forEach { lineTo(x(it.first), y(it.second)) }
        }
        if (s.fill != null) {
            val area = Path().apply {
                addPath(line)
                lineTo(x(run.last().first), size.height)
                lineTo(x(run.first().first), size.height)
                close()
            }
            drawPath(area, s.fill)
        }
        drawPath(
            line, s.color,
            style = Stroke(
                s.width.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round,
                pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null,
            ),
        )
    }
}

/** A thin rounded progress track. */
@Composable
fun Track(fraction: Float, track: Color, fill: Color, height: Dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(height).clip(CircleShape).background(track)) {
        if (fraction > 0f) Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(fill))
    }
}

/** A bar split into coloured shares (stress levels, calorie sources), 2–3 dp apart. With nothing to share out there is none, nor room left for it. */
@Composable
fun ShareBar(shares: List<Pair<Float, Color>>, height: Dp, gap: Dp, roundEach: Boolean, modifier: Modifier = Modifier) {
    val visible = shares.filter { it.first > 0f }
    if (visible.isEmpty()) return
    Row(modifier.fillMaxWidth().height(height).clip(CircleShape), horizontalArrangement = Arrangement.spacedBy(gap)) {
        visible.forEach { (share, color) ->
            Box(Modifier.weight(share).fillMaxHeight().then(if (roundEach) Modifier.clip(CircleShape) else Modifier).background(color))
        }
    }
}

/** A small square colour key with a label. */
@Composable
fun Swatch(color: Color, size: Dp = 12.dp, line: Boolean = false) {
    if (line) {
        Box(Modifier.width(14.dp).height(3.dp).clip(CircleShape).background(color))
    } else {
        Box(Modifier.size(size).clip(RoundedCornerShape(3.dp)).background(color))
    }
}

/** Column helper so callers can stack a chart and its axis with the designs' 6 dp gap. */
@Composable
fun ChartWithAxis(axisColor: Color, modifier: Modifier = Modifier, chart: @Composable () -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        chart()
        HourAxis(axisColor)
    }
}
