package club.touchtech.openmemeband.ui.today

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.LocalOpenedFrom
import club.touchtech.openmemeband.ui.components.TextWithSide
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayLine
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.discoveries.amount
import club.touchtech.openmemeband.ui.health.NIGHT_ORDER
import club.touchtech.openmemeband.ui.health.title
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.theme.LineInk
import club.touchtech.openmemeband.ui.theme.lineInk
import club.touchtech.openmemeband.ui.theme.words
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The night that ended on this day, as the line draws it. */
@Immutable
internal class LineNight(val start: Long, val end: Long, val stages: List<SleepSegment>) {
    private fun minutes(vararg of: SleepStage) = stages.filter { it.stage in of }.sumOf { it.end - it.start }.toInt() / 60
    val deep get() = minutes(SleepStage.DEEP)
    val rem get() = minutes(SleepStage.REM)
    val light get() = minutes(SleepStage.LIGHT, SleepStage.SLEEPING)
}

/** A day of pulse beside what is usual at each time, see [DayLine]. [dayStart] is its midnight. */
@Immutable
internal class LineData(val dayStart: Long, val pulse: FloatArray, val usual: DayLine.Usual, val night: LineNight?)

/** A workout of the day with the fastest its pulse went, null without one. */
internal class LineWorkout(val name: String, val start: Long, val minutes: Int, val top: Int?)

/** What stands beside the line, each at its hour. */
internal class LineNumbers(
    val sleptMinutes: Int?,
    /** A night the band recorded without its stages: only how long in bed is known. */
    val inBedMinutes: Int? = null,
    val recovery: Int?,
    val recoveryWord: String?,
    val steps: Int?,
    /** -1 below, 0 within and 1 above the usual steps at this hour, null while that isn't known. */
    val stepsPlace: Int?,
    val workouts: List<LineWorkout>,
    val vitals: List<Vital>,
)

/** Where the column of numbers begins, as a share of the width. */
private const val COLUMN = 0.535f
private const val LARGE_COLUMN = 0.42f
/** Large letters on a narrow screen: the line gives room, or a time is torn. */
private const val NARROW_LARGE_COLUMN = 0.28f

/** At least this much room for an hour; the day grows when its labels need more. */
private val HOUR = 24.5.dp

private const val DRAW_MS = 700

/** Under this the numbers of the night go below the line, where their names have room. */
private const val NARROW_DP = 360

/** How long an hour picked without a finger stays on show. */
private const val STEPPED_MS = 8_000L

/** Whether the night's figures go under the line, and not beside it: the one answer for both places. */
@Composable
internal fun nightBelow(): Boolean = LocalDensity.current.fontScale > 1.25f || LocalConfiguration.current.screenWidthDp < NARROW_DP

/**
 * The day as one fine line: down is the hour, right is a faster pulse. Beside it each number at its hour. It draws itself the first time a day
 * is seen and then only grows by what arrived; holding it reads any hour. [now] is null on a day that is over.
 */
@Composable
internal fun PulseDay(
    data: LineData,
    numbers: LineNumbers,
    now: Long?,
    timeOf: (Long) -> String,
    onSleep: () -> Unit,
    onRecovery: () -> Unit,
    onSteps: () -> Unit,
    onWorkout: (Long) -> Unit,
    onNight: (NightMetric) -> Unit,
) {
    val colors = Omb.colors
    val ink = lineInk()
    val density = LocalDensity.current
    val narrow = LocalConfiguration.current.screenWidthDp < NARROW_DP
    val still = LocalReduceMotion.current
    val bigLetters = density.fontScale > 1.25f
    val large = nightBelow()

    // The line in pieces of five minutes: how far it goes now, and how far it has been drawn.
    val end = if (now == null) DayLine.STEPS else ((now - data.dayStart) / 300 + 1).coerceIn(0, DayLine.STEPS.toLong()).toInt()
    val pulse = remember(data) { DayLine.smooth(data.pulse, 0.8f) }
    val last = remember(pulse, end) { (end - 1 downTo 0).firstOrNull { !pulse[it].isNaN() } }
    var played by rememberSaveable(data.dayStart) { mutableStateOf(0) }
    val drawn = remember(data.dayStart) { Animatable(if (still) end.toFloat() else played.toFloat()) }
    LaunchedEffect(data.dayStart, end, still) {
        if (still) {
            drawn.snapTo(end.toFloat())
        } else {
            drawn.animateTo(end.toFloat(), tween(DRAW_MS, easing = FastOutSlowInEasing))
        }
        played = end
    }
    var finger by remember(data.dayStart) { mutableStateOf<Int?>(null) }
    val rhythm = remember(data) { DayLine.rhythm(data.pulse) }
    // Picked by a screen reader or a keyboard, hour by hour; with no finger to lift, it goes by itself.
    var stepped by remember(data.dayStart) { mutableIntStateOf(0) }
    LaunchedEffect(stepped) {
        if (stepped > 0) {
            delay(STEPPED_MS)
            finger = null
        }
    }
    val hourly = remember(pulse, end) { (0 until end).filter { !pulse[it].isNaN() }.distinctBy { it / 12 } }
    fun step(by: Int) {
        val from = finger
        val next = if (from == null) {
            if (by > 0) hourly.firstOrNull() else hourly.lastOrNull()
        } else {
            if (by > 0) hourly.firstOrNull { it / 12 > from / 12 } else hourly.lastOrNull { it / 12 < from / 12 }
        }
        if (next != null) {
            finger = next
            stepped++
        }
    }
    val nextLabel = stringResource(R.string.chart_next_value)
    val previousLabel = stringResource(R.string.chart_previous_value)
    val picked = finger?.let { at -> "${timeOf(data.dayStart + at * 300L)}, ${readingWords(data, pulse, at).joinToString()}" }

    val (low, high) = remember(data) {
        val all = data.pulse.asSequence() + data.usual.low.asSequence() + data.usual.high.asSequence()
        val read = all.filter { !it.isNaN() }.toList()
        min(48f, (read.minOrNull() ?: 48f) - 2f) to max(125f, (read.maxOrNull() ?: 125f) + 4f)
    }
    val asleep = data.night?.let { n -> ((n.start - data.dayStart) / 300f).coerceAtLeast(0f) to ((n.end - data.dayStart) / 300f).coerceAtMost(288f) }
    // The slowest pulse of the night, said beside it.
    val lowest = remember(data) {
        asleep?.let { (a, b) -> (a.toInt() until b.toInt()).filter { !data.pulse[it].isNaN() }.minByOrNull { data.pulse[it] } }
    }
    val measurer = rememberTextMeasurer()
    val hourStyle = words(12).copy(color = colors.textSecondary)
    val lowestStyle = words(13, 600).copy(color = colors.text)
    val lowestText = lowest?.let { stringResource(R.string.line_lowest, data.pulse[it].roundToInt()) }
    val lowestWhen = lowest?.let { stringResource(R.string.line_at, timeOf(data.dayStart + it * 300L)) }
    val spoken = remember(data) { data.pulse.filter { !it.isNaN() }.let { if (it.isEmpty()) null else it.min().roundToInt() to it.max().roundToInt() } }
    val said = spoken?.let { stringResource(R.string.line_spoken, it.first, it.second) }.orEmpty()

    val labels = labels(data, numbers, now, timeOf, ink, large, onSleep, onRecovery, onSteps, onWorkout, onNight)
    val haptic = LocalHapticFeedback.current
    val lastNow by rememberUpdatedState(last)

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val column = maxWidth * if (!large) COLUMN else if (narrow && bigLetters) NARROW_LARGE_COLUMN else LARGE_COLUMN
        val reading by remember { derivedStateOf { finger != null } }
        Layout(
            content = {
                // The chart as a screen reader has it: one stop over the drawing, with its values hour by hour.
                Box(
                    Modifier.semantics(mergeDescendants = true) {
                        if (said.isNotEmpty()) {
                            contentDescription = said
                            customActions = listOf(
                                CustomAccessibilityAction(nextLabel) { step(1); true },
                                CustomAccessibilityAction(previousLabel) { step(-1); true },
                            )
                            picked?.let { stateDescription = it }
                        }
                    },
                )
                // A label shows once the line has passed its hour.
                labels.forEach { label ->
                    Box(Modifier.graphicsLayer { alpha = if (reading) 0f else ((drawn.value - label.at * 12) / 12f + 1f).coerceIn(0f, 1f).let { if (drawn.value >= end) 1f else it } }) {
                        label.content()
                    }
                }
                Box(Modifier) { finger?.let { Reading(data, pulse, it, timeOf, ink) } }
            },
            modifier = Modifier.fillMaxWidth()
                .drawWithCache {
                    val left = 56.dp.toPx()
                    val right = column.toPx() - 14.dp.toPx()
                    val tall = size.height
                    fun x(v: Float) = left + (v - low) / (high - low) * (right - left)
                    fun y(i: Float) = i / DayLine.STEPS * tall
                    val band = Path()
                    var i = 0
                    while (i < DayLine.STEPS) {
                        if (data.usual.low[i].isNaN()) {
                            i++
                            continue
                        }
                        var j = i
                        while (j + 1 < DayLine.STEPS && !data.usual.low[j + 1].isNaN()) j++
                        band.moveTo(x(data.usual.low[i]), y(i.toFloat()))
                        for (k in i..j) band.lineTo(x(data.usual.low[k]), y(k.toFloat()))
                        for (k in j downTo i) band.lineTo(x(data.usual.high[k]), y(k.toFloat()))
                        band.close()
                        i = j + 1
                    }
                    val line = Path()
                    val over = Path()
                    var open = false
                    var gap = 0
                    for (k in 0 until DayLine.STEPS) {
                        val v = pulse[k]
                        if (v.isNaN()) {
                            gap++
                            continue
                        }
                        // A silence stays a gap. A reading alone is still a dot, by the round end of the stroke.
                        if (!open || gap > rhythm) line.moveTo(x(v), y(k.toFloat()))
                        line.lineTo(x(v), y(k.toFloat()))
                        open = true
                        gap = 0
                    }
                    var k = 0
                    while (k < DayLine.STEPS) {
                        fun above(i: Int) = !pulse[i].isNaN() && !data.usual.high[i].isNaN() && pulse[i] > data.usual.high[i]
                        if (!above(k)) {
                            k++
                            continue
                        }
                        var j = k
                        var most = 0f
                        while (j < DayLine.STEPS && above(j)) {
                            most = max(most, pulse[j] - data.usual.high[j])
                            j++
                        }
                        // A beat or two above is inside the noise of a wrist.
                        if (most > 8f) {
                            over.moveTo(x(data.usual.high[k]), y(k.toFloat()))
                            for (m in k until j) over.lineTo(x(pulse[m]), y(m.toFloat()))
                            for (m in j - 1 downTo k) over.lineTo(x(data.usual.high[m]), y(m.toFloat()))
                            over.close()
                        }
                        k = j
                    }
                    val stroke = Stroke(2.25.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    val hours = (0..24 step 3).map { it to measurer.measure("${it}h", hourStyle) }
                    val note = lowest?.takeIf { lowestText != null }?.let { at ->
                        val from = x(max(data.pulse[at], data.usual.high[at].takeUnless { it.isNaN() } ?: data.pulse[at])) + 9.dp.toPx()
                        val room = (column.toPx() - from - 4.dp.toPx()).toInt()
                        val first = measurer.measure(lowestText!!, lowestStyle, softWrap = false)
                        if (first.size.width > room) null else Triple(Offset(from, max(0f, y(at.toFloat()) - first.size.height)), first, measurer.measure(lowestWhen!!, hourStyle))
                    }
                    onDrawBehind {
                        data.night?.stages?.forEach { s ->
                            val from = y(((s.start - data.dayStart) / 300f).coerceAtLeast(0f))
                            val to = y(((s.end - data.dayStart) / 300f).coerceIn(0f, 288f))
                            val color = when (s.stage) {
                                SleepStage.DEEP -> ink.deep
                                SleepStage.REM -> ink.rem
                                SleepStage.LIGHT, SleepStage.SLEEPING -> ink.light
                                else -> null
                            }
                            if (color != null && to > from) drawRect(color, Offset(38.dp.toPx(), from), Size(9.dp.toPx(), to - from))
                        }
                        val nightFrom = asleep?.let { y(it.first) } ?: 0f
                        val nightTo = asleep?.let { y(it.second) } ?: 0f
                        drawPath(band, colors.text.copy(alpha = 0.09f))
                        if (asleep != null) clipRect(top = nightFrom, bottom = nightTo) { drawPath(band, ink.nightBand) }
                        val reach = y(drawn.value)
                        clipRect(top = 0f, bottom = reach + 1f) {
                            drawPath(over, ink.over)
                            drawPath(line, ink.line, style = stroke)
                            if (asleep != null) clipRect(top = nightFrom, bottom = nightTo) { drawPath(line, ink.nightLine, style = stroke) }
                        }
                        for ((h, text) in hours) {
                            val at = y(h * 12f) - text.size.height / 2f
                            drawText(text, topLeft = Offset(8.dp.toPx(), at.coerceIn(0f, tall - text.size.height)))
                        }
                        val touched = finger
                        val dot = touched ?: lastNow?.takeIf { now != null }?.coerceAtMost(drawn.value.toInt())
                        if (dot != null && !pulse[dot].isNaN()) {
                            val p = Offset(x(pulse[dot]), y(dot.toFloat()))
                            if (touched != null) drawLine(colors.textSecondary, Offset(left, p.y), Offset(right, p.y), 1.dp.toPx())
                            drawCircle(colors.surface, (if (touched != null) 10f else 7.5f).dp.toPx(), p)
                            drawCircle(ink.line, (if (touched != null) 7f else 5f).dp.toPx(), p)
                        }
                        if (note != null && lowest != null && lowest < drawn.value && touched == null) {
                            drawCircle(ink.nightLine, 4.5.dp.toPx(), Offset(x(data.pulse[lowest]), y(lowest.toFloat())))
                            drawText(note.second, topLeft = note.first)
                            drawText(note.third, topLeft = note.first + Offset(0f, note.second.size.height.toFloat()))
                        }
                    }
                }
                .pointerInput(data.dayStart) {
                    // Between two readings of the band's own rhythm, the finger reads the nearer one.
                    fun at(y: Float): Int {
                        val under = (y / size.height * DayLine.STEPS).toInt().coerceIn(0, lastNow ?: 0)
                        return (0..rhythm).flatMap { listOf(under - it, under + it) }.firstOrNull { it in pulse.indices && !pulse[it].isNaN() } ?: under
                    }
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            if (it.x < column.toPx() && lastNow != null) {
                                finger = at(it.y)
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }
                        },
                        onDragEnd = { finger = null },
                        onDragCancel = { finger = null },
                    ) { change, _ ->
                        val was = finger ?: return@detectDragGesturesAfterLongPress
                        change.consume()
                        val next = at(change.position.y)
                        // One tick for each whole hour passed, as the notches of a ruler.
                        if (next / 12 != was / 12) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        finger = next
                    }
                },
        ) { parts, limits ->
            val x = column.roundToPx()
            val room = Constraints(maxWidth = limits.maxWidth - x)
            val all = parts.drop(1).map { it.measure(room) }
            val placed = all.take(labels.size)
            val gap = 12.dp.roundToPx()
            val height = max((HOUR * 24).roundToPx(), placed.sumOf { it.height + gap })
            val tops = placeAtHours(placed.map { it.height }, labels.map { it.at }, height, gap, (12 * fontScale).dp.roundToPx())
            val chart = parts.first().measure(Constraints.fixed(x, height))
            layout(limits.maxWidth, height) {
                chart.place(0, 0)
                placed.forEachIndexed { i, p -> p.place(x, tops[i]) }
                all.last().let { p -> p.place(x, (height * (finger ?: 0) / DayLine.STEPS - p.height / 2).coerceIn(0, max(0, height - p.height))) }
            }
        }
    }
}

/** The top of each label: at its hour, or under the one before it when that is still running. The last ones are pushed up to fit. */
internal fun placeAtHours(heights: List<Int>, at: List<Float>, height: Int, gap: Int, lead: Int): IntArray {
    val tops = IntArray(heights.size)
    for (i in heights.indices) {
        val wanted = (height * at[i] / 24f).roundToInt() - lead
        tops[i] = max(wanted, if (i == 0) 0 else tops[i - 1] + heights[i - 1] + gap)
    }
    var floor = height
    for (i in heights.indices.reversed()) {
        tops[i] = min(tops[i], floor - heights[i]).coerceAtLeast(0)
        floor = tops[i] - gap
    }
    return tops
}

private class Spot(val at: Float, val content: @Composable () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun labels(
    data: LineData,
    n: LineNumbers,
    now: Long?,
    timeOf: (Long) -> String,
    ink: LineInk,
    large: Boolean,
    onSleep: () -> Unit,
    onRecovery: () -> Unit,
    onSteps: () -> Unit,
    onWorkout: (Long) -> Unit,
    onNight: (NightMetric) -> Unit,
): List<Spot> {
    fun hour(at: Long) = ((at - data.dayStart) / 3600f).coerceIn(0f, 24f)
    val sleptName = stringResource(R.string.line_slept)
    val sleepName = stringResource(R.string.h_sleep)
    val inBed = n.inBedMinutes?.takeIf { n.sleptMinutes == null }?.let { stringResource(R.string.ux_dial_in_bed, formatMinutes(it)) }
    val recoveryName = stringResource(R.string.readiness_title)
    val noScore = stringResource(R.string.line_no_score)
    val stepsName = stringResource(if (now != null) R.string.line_steps_so_far else R.string.h_steps)
    val night = data.night
    return buildList {
        n.sleptMinutes?.let { slept ->
            add(Spot(0f) {
                Number(sleptName, formatMinutes(slept), night?.let { stringResource(R.string.line_from_to, timeOf(it.start), timeOf(it.end)) }, onSleep)
            })
        }
        inBed?.let { value ->
            add(Spot(0f) { Number(sleepName, value, night?.let { stringResource(R.string.line_from_to, timeOf(it.start), timeOf(it.end)) }, onSleep) })
        }
        // Without a score the name stays, so that what it needs can still be asked.
        add(Spot(night?.let { hour(it.end) } ?: 7f) {
            val score = n.recovery
            if (score != null) Number(recoveryName, "$score", n.recoveryWord, onRecovery) else Unscored(recoveryName, noScore, onRecovery)
        })
        n.workouts.forEach { w ->
            add(Spot(hour(w.start)) {
                Column(tap { onWorkout(w.start) }) {
                    Text(stringResource(R.string.line_workout, w.name, formatMinutes(w.minutes)), style = words(16, 600), color = Omb.colors.text)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        w.top?.let { Text(stringResource(R.string.line_up_to, it), style = words(14, 600), color = ink.overText) }
                        Text(stringResource(R.string.line_at, timeOf(w.start)), style = words(14), color = Omb.colors.textSecondary)
                    }
                }
            })
        }
        val shown = n.vitals.filter { it.metric != NightMetric.SLEEP_MINUTES }
        if (!large && (night?.stages?.isNotEmpty() == true || shown.isNotEmpty())) add(Spot(10.5f) { NightBlock(night, shown, ink, onNight) })
        n.steps?.let { steps ->
            add(Spot(now?.let { hour(it) } ?: 24f) {
                val place = when (n.stepsPlace) {
                    1 -> stringResource(R.string.line_above_usual)
                    -1 -> stringResource(R.string.line_below_usual)
                    0 -> stringResource(R.string.line_within_usual)
                    // Said outright: a bare figure says nothing of whether it is much.
                    else -> stringResource(R.string.line_no_usual)
                }
                Number(stepsName, formatInt(steps), place, onSteps, if (n.stepsPlace == 1) ink.overText else null)
            })
        }
    }.sortedBy { it.at }
}

/** A number that opens its page, which grows out of it. */
@Composable
private fun tap(onClick: () -> Unit): Modifier {
    val from = LocalOpenedFrom.current
    var at by remember { mutableStateOf<Rect?>(null) }
    return Modifier.fillMaxWidth().heightIn(min = 48.dp).onGloballyPositioned { at = it.boundsInRoot() }
        .clickable(role = Role.Button) {
            from.next = at
            onClick()
        }.padding(end = 4.dp)
}

@Composable
private fun Number(name: String, value: String, note: String?, onClick: () -> Unit, noteColor: Color? = null) {
    Column(tap(onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = words(15, 500), color = Omb.colors.textSecondary)
            Chevron()
        }
        val style = words(42, 700, -0.045f, 1.05f).copy(color = Omb.colors.text)
        BasicText(value, style = style, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(20.sp, 42.sp, 1.sp))
        if (note != null) Text(note, style = words(14, if (noteColor != null) 600 else 400), color = noteColor ?: Omb.colors.textSecondary)
    }
}

@Composable
private fun Unscored(name: String, why: String, onClick: () -> Unit) {
    // The arrow stands beside both lines: the second one is the longer, and alone it would hide that this opens.
    Row(tap(onClick), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, style = words(15, 500), color = Omb.colors.textSecondary)
            Text(why, style = words(14), color = Omb.colors.textSecondary)
        }
        Chevron()
    }
}

/** The night's stages and the body's numbers of it, each by its full name. */
@Composable
internal fun NightBlock(night: LineNight?, vitals: List<Vital>, ink: LineInk, onNight: (NightMetric) -> Unit) {
    val above = stringResource(R.string.line_above_usual)
    val below = stringResource(R.string.line_below_usual)
    Column(Modifier.fillMaxWidth()) {
        val title: @Composable (Boolean) -> Unit = { opens ->
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.line_night), Modifier.weight(1f), style = words(14, 700), color = Omb.colors.text)
                if (opens) Chevron()
            }
        }
        if (night != null && night.stages.isNotEmpty()) {
            Column(Modifier.clickable(role = Role.Button) { onNight(NightMetric.SLEEP_MINUTES) }) {
                title(true)
                NightRow(stringResource(R.string.line_deep), formatMinutes(night.deep), ink.deep)
                NightRow(stringResource(R.string.line_rem), formatMinutes(night.rem), ink.rem)
                NightRow(stringResource(R.string.line_light), formatMinutes(night.light), ink.light)
            }
            Spacer(Modifier.size(6.dp))
        } else {
            title(false)
        }
        vitals.sortedBy { NIGHT_ORDER.indexOf(it.metric) }.forEach { v ->
            val name = stringResource(v.metric.title)
            val value = amount(v.metric, v.value)
            val note = when (v.position) {
                PersonalRange.Position.ABOVE -> above
                PersonalRange.Position.BELOW -> below
                else -> null
            }
            Column(Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable(role = Role.Button) { onNight(v.metric) }, verticalArrangement = Arrangement.Center) {
                NightRow(name, value, null, opens = true)
                if (note != null) Text(note, style = words(12, 600), color = if (v.position == PersonalRange.Position.ABOVE) ink.overText else Omb.colors.text)
            }
        }
    }
}

@Composable
private fun NightRow(name: String, value: String, key: Color?, opens: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        if (key != null) {
            Box(Modifier.size(9.dp).background(key))
            Spacer(Modifier.width(6.dp))
        }
        // The value goes under the name where a word of it has no room beside it.
        TextWithSide(Modifier.weight(1f), gap = 6.dp, side = { Text(value, style = words(14, 700), color = Omb.colors.text) }) {
            Text(name, style = words(14), color = Omb.colors.textSecondary)
        }
        if (opens) Chevron()
    }
}

/** What the finger is on: the hour, the pulse of it and how far from the usual. */
/** What is said of one piece of the day: the pulse read there, and how it stands against the usual of that hour. */
@Composable
private fun readingWords(data: LineData, pulse: FloatArray, at: Int): List<String> {
    val v = pulse[at]
    if (v.isNaN()) return listOf(stringResource(R.string.line_hour_none))
    val bpm = stringResource(R.string.line_bpm, "${v.roundToInt()}")
    val low = data.usual.low[at]
    val high = data.usual.high[at]
    if (low.isNaN()) return listOf(bpm)
    val over = (v - high).roundToInt()
    val under = (low - v).roundToInt()
    return listOf(
        bpm,
        when {
            over > 0 -> stringResource(R.string.line_hour_above, over)
            under > 0 -> stringResource(R.string.line_hour_below, under)
            else -> stringResource(R.string.line_hour_usual)
        },
    )
}

@Composable
private fun Reading(data: LineData, pulse: FloatArray, at: Int, timeOf: (Long) -> String, ink: LineInk) {
    val said = readingWords(data, pulse, at)
    val over = pulse[at] - data.usual.high[at]
    Column(Modifier.clip(OmbShapes.small).background(Omb.colors.surface)) {
        Text(timeOf(data.dayStart + at * 300L), Modifier.forTheEye(), style = words(15, 600), color = Omb.colors.textSecondary)
        if (pulse[at].isNaN()) {
            Text(said[0], Modifier.forTheEye(), style = words(14), color = Omb.colors.textSecondary)
            return@Column
        }
        Text(said[0], Modifier.forTheEye(), style = words(34, 700, -0.04f, 1.1f), color = Omb.colors.text)
        if (said.size > 1) Text(said[1], Modifier.forTheEye(), style = words(14, if (abs(over) > 8) 600 else 400), color = if (over >= 0.5f) ink.overText else Omb.colors.textSecondary)
    }
}
