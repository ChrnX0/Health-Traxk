package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RouteExport
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.NO_FIGURE
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.fitSideBySide
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.nameOfCell
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.formatKm
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.trends.FigureUnit
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt

// ---------------------------------------------------------------- Types

/** The workout's average pace, only for foot sports with a distance. */
internal fun HealthStore.Workout.shownPace(): Int? = avgPaceS?.takeIf { it > 0 && shownDistance() != null && Sports.of(this).pace }

// ---------------------------------------------------------------- Numbers

private val locale: Locale get() = Locale.getDefault()

/** 28:41, or 1:05:12 past an hour. */
internal fun clock(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return if (h > 0) String.format(locale, "%d:%02d:%02d", h, m, s) else String.format(locale, "%d:%02d", m, s)
}

/** 5:31 */
internal fun pace(secondsPerKm: Int): String = String.format(locale, "%d:%02d", secondsPerKm / 60, secondsPerKm % 60)

internal fun km(metres: Int, decimals: Int = 1): String = formatKm(metres, decimals)

internal fun count(n: Int): String = NumberFormat.getIntegerInstance().format(n)

internal fun oneDecimal(v: Double): String = String.format(locale, "%.1f", v)

internal fun twoDecimals(v: Double): String = String.format(locale, "%.2f", v)

// ---------------------------------------------------------------- Dates

private fun at(epoch: Long, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime = Instant.ofEpochSecond(epoch).atZone(zone)

/** The name of the day that [epoch] falls on in [zone]. */
@Composable
internal fun dayName(epoch: Long, zone: ZoneId = currentZone(), inside: Boolean = false): String {
    // Read for the change of day alone: in [zone] the date can be another one.
    currentDate()
    return dayName(at(epoch, zone).toLocalDate(), inside, LocalDate.now(zone))
}

@Composable
internal fun timeOfDay(epoch: Long, zone: ZoneId = currentZone()): String = timeFormat().format(at(epoch, zone))

/** "Today, 13:10", by the clock of [zone], and "today, 13:10" when it stands [inside] a sentence. */
@Composable
internal fun whenText(epoch: Long, zone: ZoneId = currentZone(), inside: Boolean = false): String =
    stringResource(R.string.workouts_day_at, dayName(epoch, zone, inside), timeOfDay(epoch, zone))

// ---------------------------------------------------------------- Layout

/** A small label above a value, as the stat grids use, and what is said about it under the value. */
@Composable
private fun StatCell(label: String, value: String, labelColor: Color, valueColor: Color, note: String?) {
    Column(Modifier.saidAsOne()) {
        Text(label, Modifier.nameOfCell(), style = Omb.text.meta, color = labelColor)
        Text(value, style = Omb.text.cardTitle, color = valueColor)
        if (note != null) Text(note, style = Omb.text.meta, color = labelColor)
    }
}

/** Lays [cells] out in rows of [maxColumns] equal columns, two at most with large text. */
@Composable
internal fun StatGrid(cells: List<Pair<String, String>>, maxColumns: Int, labelColor: Color, valueColor: Color, rowGap: Dp, colGap: Dp = 8.dp) =
    MeasureGrid(cells.map { (label, value) -> Measure(label, value) }, maxColumns, labelColor, valueColor, rowGap, colGap)

/** [StatGrid], for cells that can have something to say under the value. */
@Composable
internal fun MeasureGrid(cells: List<Measure>, maxColumns: Int, labelColor: Color, valueColor: Color, rowGap: Dp, colGap: Dp = 8.dp) =
    EvenColumns(if (largeText) minOf(maxColumns, 2) else maxColumns, colGap, lineGap = rowGap) {
        cells.forEach { StatCell(it.label, it.value, labelColor, valueColor, it.note) }
    }

/** A large [figure] with its [unit], which goes under it where there is no room beside. */
@Composable
internal fun Amount(figure: String, unit: String) = FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    WholeText(figure, style = Omb.text.figureL, color = Omb.colors.text, modifier = Modifier.alignByBaseline())
    FigureUnit(unit, Modifier.alignByBaseline())
}

/** One rung of a ladder, the highest on top: a bar at its side, its [name] and its [figure]. The one where the person stands says so in [here]. */
@Composable
internal fun LadderRung(name: String, figure: String, color: Color, here: String?) {
    val bar = if (here != null) color else color.copy(alpha = RUNG_ALPHA)
    BothEnds(
        Modifier.fillMaxWidth().saidAsOne().drawBehind {
            val wide = 6.dp.toPx()
            drawRoundRect(bar, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - wide else 0f, 0f), Size(wide, size.height), CornerRadius(wide / 2))
        }.padding(start = 18.dp, top = 8.dp, bottom = 8.dp),
        start = {
            Column {
                WholeText(name, style = Omb.text.rowTitle, color = Omb.colors.text)
                if (here != null) Text(here, style = Omb.text.meta, color = Omb.colors.textSecondary)
            }
        },
        end = { Text(figure, style = Omb.text.figureS, color = Omb.colors.text) },
    )
}

/** The bar of a rung where the person doesn't stand. */
private const val RUNG_ALPHA = 0.18f

/** A figure with its unit underneath ("28:41" over "time"). A screen reader has both at one stop, unless it is [said] otherwise. */
@Composable
internal fun Figure(
    value: String?, unit: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, align: Alignment.Horizontal = Alignment.Start, said: Modifier = Modifier.saidAsOne(),
) {
    Column(modifier.then(said), horizontalAlignment = align) {
        FigureText(value, style, color, maxLines = 1)
        Text(unit, style = Omb.text.meta, color = color)
    }
}

/**
 * [figures] side by side, or two to a row where one would be cut, such as the time of a workout of hours, or with large text. Inside a button each of them is [said]
 * as a part of it.
 */
@Composable
internal fun Figures(
    figures: List<Pair<String?, String>>, style: TextStyle, color: Color, gap: Dp, align: Alignment.Horizontal = Alignment.Start, said: (Int) -> Modifier = { Modifier.saidAsOne() },
) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val fit = fitSideBySide(figures.map { it.first ?: NO_FIGURE }, style, maxWidth, gap, counting = true, labels = figures.map { it.second })
    val columns = if (largeText || !fit) 2 else figures.size
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        figures.indices.chunked(columns).forEach { row ->
            // One alone has the whole line.
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { i -> Figure(figures[i].first, figures[i].second, style, color, Modifier.weight(1f), align, said(i)) }
            }
        }
    }
}

/** An outlined pill with the share icon: GPX / TCX / FIT. */
@Composable
internal fun ShareButton(label: String, color: Color, onClick: () -> Unit, horizontalPadding: Dp = 12.dp) {
    val description = stringResource(R.string.workouts_share_as, label)
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .clip(CircleShape)
            .border(BorderStroke(1.5.dp, color), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(R.drawable.ic_ios_share), null, Modifier.size(14.dp), tint = color)
        Text(label, Modifier.forTheEye(), style = Omb.text.note, color = color)
    }
}

/** The export buttons a workout offers, GPX only with a route; put them in a FlowRow. */
@Composable
internal fun ShareButtons(start: Long, hasRoute: Boolean, color: Color, onShare: (Long, RouteExport.Format) -> Unit, horizontalPadding: Dp = 12.dp) {
    if (hasRoute) ShareButton(stringResource(R.string.workouts_gpx), color, { onShare(start, RouteExport.Format.GPX) }, horizontalPadding)
    ShareButton(stringResource(R.string.workouts_tcx), color, { onShare(start, RouteExport.Format.TCX) }, horizontalPadding)
    ShareButton(stringResource(R.string.workouts_fit), color, { onShare(start, RouteExport.Format.FIT) }, horizontalPadding)
}

// ---------------------------------------------------------------- Charts

/**
 * Heart rate over the workout: an area under a line, scaled to the workout's own range. With
 * [zoneThresholds] (the bpm where each zone above the lowest starts) the line takes [zoneColors]
 * by zone. Touch it for the heart rate at a moment, timed from [workoutStart] (unix seconds; the
 * first reading if not given).
 */
@Composable
internal fun HeartChart(
    points: List<Pair<Long, Int>>,
    line: Color,
    fill: Color,
    height: Dp,
    description: String,
    modifier: Modifier = Modifier,
    zoneThresholds: List<Int>? = null,
    zoneColors: List<Color>? = null,
    workoutStart: Long? = null,
) {
    val data = remember(points) { downsample(points, 120) }
    val start = data.firstOrNull()?.first ?: 0L
    val zero = workoutStart ?: start
    val length = ((data.lastOrNull()?.first ?: 0L) - start).coerceAtLeast(1L)
    ChartScrub(
        slots = if (data.size < 2) 0 else data.size,
        name = description,
        // Time into the workout and the heart rate there.
        tip = { i ->
            data.getOrNull(i)?.let { (t, v) ->
                stringResource(R.string.workouts_value_level, clock((t - zero).coerceAtLeast(0).toInt()), stringResource(R.string.workouts_value_bpm, v.roundToInt()))
            }
        },
        modifier = modifier,
        center = { i -> data.getOrNull(i)?.let { (it.first - start) / length.toFloat() } ?: 0f },
        guide = line.copy(alpha = 0.5f),
    ) { picked ->
        Canvas(Modifier.fillMaxWidth().height(height)) {
            if (data.size < 2) return@Canvas
            val x0 = data.first().first
            val x1 = x0 + length
            val min = data.minOf { it.second }.toFloat()
            val max = data.maxOf { it.second }.toFloat()
            val span = (max - min).coerceAtLeast(10f)
            val lo = min - span * 0.15f
            val hi = max + span * 0.1f
            val stroke = 2.5.dp.toPx()
            fun x(t: Long) = size.width * (t - x0) / (x1 - x0).toFloat()
            fun y(v: Float) = stroke / 2 + (size.height - stroke) * (1 - (v - lo) / (hi - lo))
            val linePath = Path()
            data.forEachIndexed { i, (t, v) -> if (i == 0) linePath.moveTo(x(t), y(v)) else linePath.lineTo(x(t), y(v)) }
            val area = Path().apply {
                addPath(linePath)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(area, fill)
            val brush = if (zoneThresholds != null && zoneColors != null && zoneColors.size == zoneThresholds.size + 1) {
                // Hard colour bands: each threshold's y, top to bottom, ends one colour and starts the next.
                val stops = mutableListOf<Pair<Float, Color>>()
                stops += 0f to zoneColors.last()
                for (i in zoneThresholds.indices.reversed()) {
                    val f = (y(zoneThresholds[i].toFloat()) / size.height).coerceIn(0f, 1f)
                    stops += f to zoneColors[i + 1]
                    stops += f to zoneColors[i]
                }
                stops += 1f to zoneColors.first()
                Brush.verticalGradient(*stops.toTypedArray(), startY = 0f, endY = size.height)
            } else {
                SolidColor(line)
            }
            drawPath(linePath, brush, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            data.getOrNull(picked ?: -1)?.let { (t, v) -> drawCircle(line, 4.dp.toPx(), Offset(x(t), y(v))) }
        }
    }
}

/** Averages [points] into at most [n] time buckets. */
private fun downsample(points: List<Pair<Long, Int>>, n: Int): List<Pair<Long, Float>> {
    if (points.size <= n) return points.map { it.first to it.second.toFloat() }
    val x0 = points.first().first
    val span = (points.last().first - x0).coerceAtLeast(1)
    return points.groupBy { ((it.first - x0) * (n - 1) / span).toInt() }
        .toSortedMap()
        .map { (_, bucket) -> bucket.map { it.first }.average().toLong() to bucket.map { it.second }.average().toFloat() }
}

/**
 * The route as a line with start and end dots, fitted into the box with equal scale on both axes.
 * [grid] draws the detail screen's faint 4×3 grid behind it.
 */
@Composable
internal fun RouteDrawing(
    points: List<HealthStore.Point>,
    line: Color,
    startDot: Color,
    endDot: Color,
    stroke: Dp,
    dot: Dp,
    inset: Dp,
    description: String,
    modifier: Modifier = Modifier,
    grid: Color? = null,
) {
    val route = remember(points) { thin(points, 600) }
    Canvas(modifier.semantics { contentDescription = description }) {
        if (grid != null) {
            val g = 1.dp.toPx()
            for (i in 1..4) drawLine(grid, Offset(size.width * i / 5, 0f), Offset(size.width * i / 5, size.height), g)
            for (i in 1..3) drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4), g)
        }
        if (route.size < 2) return@Canvas
        val midLat = Math.toRadians(route.map { it.lat }.average())
        val xs = route.map { it.lon * cos(midLat) }
        val ys = route.map { it.lat }
        val minX = xs.min()
        val minY = ys.min()
        val w = (xs.max() - minX).coerceAtLeast(1e-6)
        val h = (ys.max() - minY).coerceAtLeast(1e-6)
        val pad = inset.toPx()
        val scale = minOf((size.width - 2 * pad) / w, (size.height - 2 * pad) / h)
        val ox = (size.width - w * scale) / 2
        val oy = (size.height - h * scale) / 2
        fun p(i: Int) = Offset((ox + (xs[i] - minX) * scale).toFloat(), (size.height - oy - (ys[i] - minY) * scale).toFloat())
        val path = Path().apply {
            moveTo(p(0).x, p(0).y)
            for (i in 1 until route.size) lineTo(p(i).x, p(i).y)
        }
        drawPath(path, line, style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(startDot, dot.toPx(), p(0))
        drawCircle(endDot, dot.toPx(), p(route.lastIndex))
    }
}

private fun thin(points: List<HealthStore.Point>, n: Int): List<HealthStore.Point> {
    if (points.size <= n) return points
    val step = points.size / n.toDouble()
    return (0 until n).map { points[(it * step).toInt()] } + points.last()
}
