package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.health.ExternalKind
import club.touchtech.openmemeband.protocol.activity.ActiveWeek
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.FourWeeks
import club.touchtech.openmemeband.protocol.overview.HealthLimits
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbColors
import club.touchtech.openmemeband.ui.today.shortDate
import java.time.LocalDate

/** What isn't of the four weeks up to today, beside what is. */
private const val BEFORE = 0.38f

// ---------------------------------------------------------------- Eight weeks, at the end of a row

/** Whether the weeks of a number make a line: of what is only counted, or known in a single week, there is none. */
internal val NumberView.hasLine: Boolean get() = kind.told != NumberKind.Told.DAYS && weeks.count { it != null } > 1

/** The weekly averages of a number that [hasLine], those before the four weeks up to today paler. Only for the eye: the words beside it say what there is to it. */
@Composable
internal fun WeekLine(number: NumberView, ink: Color, modifier: Modifier = Modifier) {
    val weeks = number.weeks
    val span = remember(number.kind, weeks) { FourWeeks.span(number.kind, weeks.filterNotNull()) } ?: return
    Canvas(modifier.size(64.dp, 28.dp)) {
        val pad = 4.dp.toPx()
        val before = weeks.size / 2
        val at = weeks.mapIndexed { i, week ->
            week?.let { Offset(pad + (size.width - 2 * pad) * i / (weeks.size - 1), pad + (size.height - 2 * pad) * ((span.endInclusive - it) / (span.endInclusive - span.start)).toFloat()) }
        }
        fun tint(i: Int) = if (i >= before) ink else ink.copy(alpha = ink.alpha * BEFORE)
        for (i in 1..at.lastIndex) {
            val from = at[i - 1] ?: continue
            drawLine(tint(i), from, at[i] ?: continue, 2.dp.toPx(), StrokeCap.Round)
        }
        // A week between two that nobody measured would leave no mark.
        at.forEachIndexed { i, week -> if (week != null && at.getOrNull(i - 1) == null && at.getOrNull(i + 1) == null) drawCircle(tint(i), 1.5.dp.toPx(), week) }
        at.lastOrNull { it != null }?.let { drawCircle(ink, 3.5.dp.toPx(), it) }
    }
}

// ---------------------------------------------------------------- Day by day

/**
 * What the drawing of a [NumberView] is made of: its days from [first] on, those of the four weeks up to today from the place [began] on, and from where to where
 * they go. A number that adds up over a day stands on [low], which is none of it.
 */
internal class DayPlot private constructor(
    val first: Long,
    val slots: Int,
    val began: Int,
    val days: Map<Int, Double>,
    val low: Double,
    val high: Double,
    /** What the days of [averaged] are on average, as it is drawn: a bedtime past midnight is over 24 hours. Null for what is told by its last day or counted. */
    val average: Double?,
    /** The places of those days: all of the four weeks, or fewer where the page of a number goes by less. */
    val averaged: IntRange,
    /** Null where it is so far from all days that they would lie flat. */
    val limit: Double?,
) {
    /** How far down the drawing [value] is, from 0 to 1. */
    fun down(value: Double): Float = ((high - value) / (high - low)).toFloat()

    companion object {
        /** [limit] is what is published for every adult, and [over] are the days that the average of [number] is of where those aren't the four weeks. */
        fun of(number: NumberView, today: Long, limit: Double? = null, over: LongRange? = null): DayPlot {
            val kind = number.kind
            val weeks = FourWeeks.of(kind, today)
            // Whoever has only begun sees the four weeks alone, and no empty ones before them.
            val slots = if (number.days.any { it.day < weeks.last - FourWeeks.DAYS + 1 }) FourWeeks.BOTH else FourWeeks.DAYS
            val first = weeks.last - slots + 1
            val began = slots - FourWeeks.DAYS
            val averaged = over?.let { ((it.first - first).toInt().coerceAtLeast(began)..(it.last - first).toInt()) } ?: (began until slots)
            val days = FourWeeks.drawn(kind, number.days).associate { (it.day - first).toInt() to it.value }
            val lately = days.filterKeys { first + it in weeks }.values
            val average = when {
                kind.told != NumberKind.Told.AVERAGE || lately.size < 2 -> null
                kind.ofClock -> lately.average()
                else -> number.value
            }
            val all = days.values.toList() + listOfNotNull(average)
            if (kind.addsUp) {
                val most = all.maxOrNull()?.takeIf { it > 0 } ?: 1.0
                val near = limit?.takeIf { it <= 2 * most }
                return DayPlot(first, slots, began, days, 0.0, maxOf(most, near ?: 0.0), average, averaged, near)
            }
            val span = FourWeeks.span(kind, all) ?: 0.0..1.0
            val height = span.endInclusive - span.start
            val near = limit?.takeIf { it in span.start - height..span.endInclusive + height }
            return DayPlot(first, slots, began, days, minOf(span.start, near ?: span.start), maxOf(span.endInclusive, near ?: span.endInclusive), average, averaged, near)
        }
    }
}

/** Whether a day of it is a sum, which is drawn from none of it up: twice the steps are twice as tall. */
internal val NumberKind.addsUp: Boolean get() = told == NumberKind.Told.DAYS || key in SUMS || external.addsUp

private val ExternalKind?.addsUp: Boolean get() = this?.day == ExternalDays.Rule.TOTAL
private val SUMS = setOf("bright_light", "cpap_use", "steps", "active", "standing", "movement", "effort", "exercise", "protein", "carbs")

/**
 * What is published for every adult of a number of this area that is drawn day by day. A pulse at rest and an oxygen are only spoken of where they are far from
 * normal: elsewhere the line would look like something to stay near.
 */
internal fun AreaView.limit(kind: NumberKind): Double? {
    val standings = reasons.mapNotNull { (it as? Reason.Limit)?.standing }
    return when (kind.key) {
        "sleep" -> HealthLimits.SLEEP_MINUTES
        "systolic" -> HomePressure.SYSTOLIC_LIMIT
        "diastolic" -> HomePressure.DIASTOLIC_LIMIT
        "cpap_use" -> HealthLimits.CPAP_MINUTES
        "resting_hr" -> HealthLimits.RESTING_HR.takeIf { standings.any { it is Standing.RestingHr } }
        "spo2" -> HealthLimits.OXYGEN.takeIf { standings.any { it is Standing.Oxygen } }
        else -> null
    }?.toDouble()
}

/**
 * The days of a [plot] as [ChartScrub] has them, with the first and the last under it. [name] is what they are of, and [tip] says a day and its value. On a card
 * that opens a page a finger has to be held on a day to pick it, and [onOpen] gives the page of that one.
 */
@Composable
internal fun DayStrip(
    plot: DayPlot, kind: NumberKind, ink: Color, name: String, tip: @Composable (day: Long, value: Double) -> String, onOpen: ((day: Long) -> Unit)? = null,
    height: Dp = 72.dp,
) {
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ChartScrub(
            slots = plot.slots,
            name = name,
            tip = { i -> plot.days[i]?.let { tip(plot.first + i, it) } },
            modifier = Modifier.fillMaxWidth().height(height),
            tapToPick = onOpen == null,
            guide = if (kind.addsUp) null else c.text,
            onOpen = onOpen?.let { open -> { i -> open(plot.first + i) } },
        ) { picked -> Canvas(Modifier.fillMaxSize()) { drawDays(plot, kind, ink, c, picked) } }
        val last = plot.first + plot.slots - 1
        // The one in the middle is the day on which the four weeks begin.
        LabelsAlong(listOfNotNull(plot.first, (plot.first + plot.began).takeIf { plot.began > 0 }, last).map { shortDate(LocalDate.ofEpochDay(it)) }, Omb.text.meta, c.textSecondary)
    }
}

/** The days of a [plot], for a screen or for paper, in the colours that [c] has for it. The one that is [picked] stands out. */
internal fun DrawScope.drawDays(plot: DayPlot, kind: NumberKind, ink: Color, c: OmbColors, picked: Int? = null) {
    val bars = kind.addsUp
    val slot = size.width / plot.slots
    val pad = if (bars) 0f else 6.dp.toPx()
    fun x(i: Int) = slot * (i + 0.5f)
    fun y(value: Double) = pad + (size.height - 2 * pad) * plot.down(value)
    fun tint(i: Int) = (if (i >= plot.began) ink else ink.copy(alpha = ink.alpha * BEFORE)).dimmedUnless(picked == i, picked != null)
    // The four weeks that the words speak of have a ground of their own.
    if (plot.began > 0) drawRoundRect(ink.copy(alpha = 0.08f), Offset(slot * plot.began, 0f), Size(size.width - slot * plot.began, size.height), CornerRadius(8.dp.toPx()))
    if (bars) drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
    // What is measured once in a while is joined, for the eye to go from one to the next.
    if (kind.told == NumberKind.Told.LATEST) {
        plot.days.keys.sorted().zipWithNext { a, b ->
            drawLine(ink.copy(alpha = 0.35f), Offset(x(a), y(plot.days.getValue(a))), Offset(x(b), y(plot.days.getValue(b))), 2.dp.toPx(), StrokeCap.Round)
        }
    }
    plot.days.forEach { (i, value) ->
        if (bars) {
            val width = (slot * 0.7f).coerceAtMost(12.dp.toPx())
            val top = y(value).coerceAtMost(size.height - 1.dp.toPx())
            drawRoundRect(tint(i), Offset(x(i) - width / 2, top), Size(width, size.height - top), CornerRadius(width / 3))
        } else {
            drawCircle(tint(i), (if (picked == i) 5.dp else 2.5.dp).toPx(), Offset(x(i), y(value)))
        }
    }
    plot.average?.let { drawLine(c.text, Offset(slot * plot.averaged.first, y(it)), Offset(slot * (plot.averaged.last + 1), y(it)), 1.5.dp.toPx()) }
    plot.limit?.let {
        val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        drawLine(c.textSecondary, Offset(0f, y(it)), Offset(size.width, y(it)), 1.5.dp.toPx(), pathEffect = dashes)
    }
}

// ---------------------------------------------------------------- What changed, side by side

/** Beyond this many times the smallest difference worth a word a drawing only says that it goes on. */
private const val REACH = 6.0

/**
 * Where the difference of a number should be. All numbers share one scale, on which the smallest difference worth a word is the ground around the line of none:
 * steps and minutes of sleep stand side by side. Only for the eye.
 */
@Composable
internal fun ChangePlot(change: Change, ink: Color, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Canvas(modifier.fillMaxWidth().height(20.dp)) {
        // Beyond the scale there is room for an arrow, which no dot covers.
        val room = 18.dp.toPx()
        val middle = size.height / 2
        fun x(value: Double) = size.width / 2 + (value / change.noticeable).coerceIn(-REACH, REACH).toFloat() / REACH.toFloat() * (size.width / 2 - room)
        val least = x(change.noticeable) - x(0.0)
        drawRoundRect(c.textSecondary.copy(alpha = 0.14f), Offset(size.width / 2 - least, 0f), Size(2 * least, size.height), CornerRadius(4.dp.toPx()))
        drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        drawLine(c.textSecondary, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.dp.toPx())
        val tint = if (change.told) ink else c.textSecondary
        drawLine(tint, Offset(x(change.by.low), middle), Offset(x(change.by.high), middle), 3.dp.toPx(), StrokeCap.Round)
        for ((value, way) in listOf(change.by.low to -1, change.by.high to 1)) {
            if (value * way <= REACH * change.noticeable) continue
            val tip = Offset(size.width / 2 + way * (size.width / 2 - 1.dp.toPx()), middle)
            drawLine(tint, Offset(x(value), middle), tip, 3.dp.toPx(), StrokeCap.Round)
            for (side in listOf(-1, 1)) drawLine(tint, tip, tip + Offset(-way * 5.dp.toPx(), side * 5.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        }
        drawCircle(c.surfaceContainer, 7.dp.toPx(), Offset(x(change.by.value), middle))
        drawCircle(tint, 5.dp.toPx(), Offset(x(change.by.value), middle))
    }
}

// ---------------------------------------------------------------- What is recommended

/** Where somebody is on the way to what is recommended: [at] and [goal] go from 0 to 1, and what is recommended is up to the goal ([upTo]) or from it on. */
internal class Way(val at: Float, val goal: Float, val upTo: Boolean = false)

/** Null where there is nothing to place, or nothing recommended. */
internal val Standing.way: Way?
    get() {
        fun from(value: Double, least: Double, most: Double, goal: Number) = Way(((value - least) / (most - least)).toFloat().coerceIn(0f, 1f), ((goal.toDouble() - least) / (most - least)).toFloat())
        return when (this) {
            is Standing.Sleep -> from(average.value, 4 * 60.0, 10 * 60.0, HealthLimits.SLEEP_MINUTES)
            is Standing.Activity -> from(points.toDouble(), 0.0, ActiveWeek.RANGE_END.toDouble(), ActiveWeek.MINIMUM)
            is Standing.Strength -> from(days, 0.0, 2.0 * ActiveWeek.STRENGTH_DAYS, ActiveWeek.STRENGTH_DAYS)
            is Standing.Cpap -> from(10.0 * long / nights, 0.0, 10.0, HealthLimits.CPAP_TENTHS)
            // Whichever of the two is worse, as parts of its limit.
            is Standing.Pressure -> period.all?.let {
                val part = maxOf(it.systolic / HomePressure.SYSTOLIC_LIMIT.toDouble(), it.diastolic / HomePressure.DIASTOLIC_LIMIT.toDouble())
                Way(((part - 0.6) / 0.8).toFloat().coerceIn(0f, 1f), 0.5f, upTo = true)
            }
            is Standing.RestingHr, is Standing.Oxygen -> null
        }
    }

/** A [way] as a track, of which what is recommended is tinted. Only for the eye. */
@Composable
internal fun WayTrack(way: Way, modifier: Modifier = Modifier) {
    val c = Omb.colors
    Canvas(modifier.fillMaxWidth().height(16.dp)) {
        val thick = 8.dp.toPx()
        val end = 7.dp.toPx()
        val top = (size.height - thick) / 2
        val long = size.width - 2 * end
        fun x(part: Float) = end + long * part
        val round = CornerRadius(thick / 2)
        drawRoundRect(c.textSecondary.copy(alpha = 0.18f), Offset(0f, top), Size(size.width, thick), round)
        val goal = x(way.goal)
        drawRoundRect(c.move.copy(alpha = 0.45f), if (way.upTo) Offset(0f, top) else Offset(goal, top), Size(if (way.upTo) goal else size.width - goal, thick), round)
        drawLine(c.textSecondary, Offset(goal, 0f), Offset(goal, size.height), 2.dp.toPx(), StrokeCap.Round)
        val at = Offset(x(way.at), size.height / 2)
        drawCircle(c.surfaceContainer, 8.dp.toPx(), at)
        drawCircle(c.text, 6.dp.toPx(), at)
    }
}
