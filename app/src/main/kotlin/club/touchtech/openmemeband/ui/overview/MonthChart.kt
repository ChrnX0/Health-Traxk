package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.ui.components.lowWindow
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.SubjectLook
import club.touchtech.openmemeband.ui.theme.lerp
import java.time.format.TextStyle
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

/** A finger that stays this long is there to read the days, and not to go on to another subject. */
private const val HOLD_MS = 220L

/** The place and the size of one day on one subject. */
private class Spot(val x: Float, val y: Float, val w: Float, val h: Float, val alpha: Float = 1f, val strong: Float = 0f)

/** From the value at the foot of a subject to the one at its top. */
private class Scale(val low: Float, val high: Float)

private fun scaleOf(subject: Subject, month: List<MonthDay>): Scale {
    fun around(values: List<Number>, room: Float, least: Float): Scale {
        val low = values.minOfOrNull { it.toFloat() } ?: 0f
        val high = values.maxOfOrNull { it.toFloat() } ?: 1f
        val more = maxOf(0f, least - (high - low)) / 2
        return Scale(low - room - more, high + room + more)
    }
    return when (subject) {
        // The clock goes down: the evening at the top.
        Subject.SLEEP -> Scale((month.mapNotNull { it.wake }.maxOrNull() ?: 480).coerceAtLeast(360) + 30f, minOf(month.mapNotNull { it.bed }.minOrNull() ?: 0, 0) - 30f)
        Subject.HEART -> around(month.mapNotNull { it.heart } + month.mapNotNull { it.heartUsual }.flatMap { listOf(it.first, it.last) }, 2f, 8f)
        Subject.MOVEMENT -> Scale(0f, (month.mapNotNull { it.active }.maxOrNull() ?: 0).coerceAtLeast(30).toFloat())
        Subject.PRESSURE -> around(month.flatMap { listOfNotNull(it.systolic, it.diastolic) } + HomePressure.SYSTOLIC_LIMIT + HomePressure.DIASTOLIC_LIMIT, 6f, 40f)
        // On less than two kilos a hundred grams would look like a cliff.
        Subject.WEIGHT -> around(month.mapNotNull { it.weight }, 0.2f, 2f)
        Subject.MONTH -> Scale(40f, 90f)
    }
}

/** The words of the drawing, measured once for each size of it. */
private class Labels(
    val days: List<TextLayoutResult>, val hours: List<Pair<Int, TextLayoutResult>>, val usual: List<Pair<Int, TextLayoutResult>>,
    val limits: List<Pair<Int, TextLayoutResult>>, val weeks: List<TextLayoutResult>, val weights: List<Pair<Int, TextLayoutResult>>,
)

/**
 * The 28 days of [month] as the subject in sight draws them, and on their way to the next one while the finger pulls. A tap makes a day jump and shows its
 * numbers, and a second one opens it ([onOpen]); held, the finger goes along the days.
 */
@Composable
internal fun MonthChart(stage: Stage, month: List<MonthDay>, looks: List<SubjectLook>, said: String?, onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val axis = Omb.text.axis
    val locale = LocalConfiguration.current.locales[0]
    val scales = remember(month, stage.subjects) { stage.subjects.map { scaleOf(it, month) } }
    val letters = remember(month, locale) { (0 until 7).map { month[it].date.dayOfWeek.getDisplayName(TextStyle.NARROW, locale).uppercase(locale) } }
    val sums = month.chunked(7).map { week -> if (week.any { it.active != null }) numberText(ACTIVE, week.sumOf { it.active ?: 0 }.toDouble()) else "" }
    val weighed = month.indices.filter { month[it].weight != null }.let { listOfNotNull(it.firstOrNull(), it.lastOrNull()).distinct() }
    val weights = weighed.map { it to numberText(HealthNumbers.WEIGHT, month[it].weight!!) }
    val hours = listOf(0, 360).map { it to stringResource(R.string.month_hour, it / 60) }
    val haptics = LocalHapticFeedback.current
    val open by rememberUpdatedState(onOpen)
    val name = stringResource(R.string.month_chart, stringResource(stage.subject.title))
    val next = stringResource(R.string.chart_next_value)
    val previous = stringResource(R.string.chart_previous_value)
    val whole = stringResource(R.string.month_open_this)

    fun step(by: Int): Boolean {
        stage.stop()
        val day = stage.day?.plus(by) ?: stage.subject.first(month)
        if (day !in month.indices) return false
        stage.show(day)
        return true
    }
    Spacer(
        modifier.fillMaxWidth().height(if (lowWindow) 220.dp else 288.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = name
                if (said != null) stateDescription = said
                customActions = listOf(CustomAccessibilityAction(next) { step(1) }, CustomAccessibilityAction(previous) { step(-1) })
                onClick(whole) { open(stage.day ?: stage.subject.first(month)); true }
            }
            .pointerInput(stage, month) {
                fun day(at: Offset): Int = if (stage.subject == Subject.MONTH) {
                    val top = WEEKDAYS.toPx()
                    val row = ((at.y - top) / ((size.height - top) / 4)).toInt().coerceIn(0, 3)
                    row * 7 + (at.x / size.width * 7).toInt().coerceIn(0, 6)
                } else {
                    (at.x / room(stage.subject, size.width.toFloat(), SIDE.toPx() * fontScale.coerceAtLeast(1f)) * month.size).toInt().coerceIn(month.indices)
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    stage.stop()
                    var up: PointerInputChange? = null
                    val over = withTimeoutOrNull(HOLD_MS) {
                        up = waitForUpOrCancellation()
                        true
                    }
                    val lifted = up
                    if (over == null) {
                        var now = day(currentEvent.changes.firstOrNull { it.id == down.id }?.position ?: down.position)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        stage.show(now)
                        // Every move is taken here, so that the page stays where it is.
                        drag(down.id) { change ->
                            change.consume()
                            val then = day(change.position)
                            if (then != now) {
                                now = then
                                stage.show(now)
                                // A day outside the usual can be felt.
                                val off = stage.subject.off(month[now])
                                haptics.performHapticFeedback(if (off) HapticFeedbackType.LongPress else HapticFeedbackType.SegmentFrequentTick)
                            }
                        }
                        currentEvent.changes.forEach { it.consume() }
                    } else if (lifted != null) {
                        lifted.consume()
                        val now = day(lifted.position)
                        if (stage.day == now) open(now)
                        else {
                            stage.show(now)
                            stage.jump()
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    }
                }
            }
            .drawWithCache {
                fun of(text: String) = measurer.measure(text, axis)
                val band = month.mapNotNull { it.heartUsual }.lastOrNull()
                val labels = Labels(
                    letters.map(::of), hours.map { (at, text) -> at to of(text) }, band?.let { listOf(it.last, it.first) }.orEmpty().map { it to of("$it") },
                    listOf(HomePressure.SYSTOLIC_LIMIT, HomePressure.DIASTOLIC_LIMIT).map { it to of("$it") }, sums.map(::of), weights.map { (i, text) -> i to of(text) },
                )
                val side = SIDE.toPx() * fontScale.coerceAtLeast(1f)
                val spots = stage.subjects.mapIndexed { i, it -> month.indices.map { day -> place(it, day, month, scales[i], size, side) } }
                onDrawBehind { days(stage, month, spots, scales, looks, labels, side) }
            },
    )
}

internal val ACTIVE = HealthNumbers.ALL.first { it.key == "active" }

/** What the days of the week take over the month, the sums under the bars, and the words at the end of a line. */
private val WEEKDAYS = 24.dp
private val FOOT = 32.dp
private val SIDE = 34.dp
private val OVER = 16.dp

private fun room(subject: Subject, width: Float, side: Float) = if (subject == Subject.SLEEP || subject == Subject.HEART || subject == Subject.PRESSURE) width - side else width

private fun Field.y(scale: Scale, value: Float): Float = foot + (top - foot) * (value - scale.low) / (scale.high - scale.low)

/** The room between the top and the foot of a drawing. */
private class Field(val top: Float, val foot: Float)

private fun Density.field(size: Size) = Field(OVER.toPx(), size.height - FOOT.toPx())

private fun Density.place(subject: Subject, i: Int, month: List<MonthDay>, scale: Scale, size: Size, side: Float): Spot {
    val day = month[i]
    val strong = if (subject.off(day)) 1f else 0f
    if (subject == Subject.MONTH) {
        val cell = size.width / 7
        val top = WEEKDAYS.toPx()
        val high = (size.height - top) / 4
        val x = (i % 7 + 0.5f) * cell
        val y = top + (i / 7 + 0.5f) * high
        if (!subject.has(day)) return Spot(x, y, 5.dp.toPx(), 5.dp.toPx(), 0.45f)
        val most = min(cell, high) - 4.dp.toPx()
        // Without a score of that morning, a middling one: the day was lived, and that it has no number is said where it is read.
        val part = 0.47f + 0.53f * (((day.recovery ?: 60) - scale.low) / (scale.high - scale.low)).coerceIn(0f, 1f)
        return Spot(x, y, most * part, most * part, strong = strong)
    }
    val field = field(size)
    val step = room(subject, size.width, side) / month.size
    val x = (i + 0.5f) * step
    val wide = min(9.dp.toPx(), step * 0.68f)
    fun y(value: Number) = field.y(scale, value.toFloat())
    if (!subject.has(day)) return Spot(x, field.foot - 3.dp.toPx(), 3.5.dp.toPx(), 3.5.dp.toPx(), 0.45f)
    return when (subject) {
        Subject.SLEEP -> Spot(x, (y(day.bed!!) + y(day.wake!!)) / 2, wide, y(day.wake) - y(day.bed), strong = strong)
        Subject.HEART -> Spot(x, y(day.heart!!), wide + 1.dp.toPx(), wide + 1.dp.toPx(), strong = strong)
        Subject.MOVEMENT -> {
            val high = (field.foot - y(day.active ?: 0)).coerceAtLeast(wide)
            Spot(x, field.foot - high / 2, wide, high, if (day.active == 0) 0.6f else 1f)
        }
        Subject.PRESSURE -> Spot(x, (y(day.systolic!!) + y(day.diastolic!!)) / 2, wide + 3.dp.toPx(), y(day.diastolic) - y(day.systolic), strong = strong)
        else -> Spot(x, y(day.weight!!), wide + 5.dp.toPx(), wide + 5.dp.toPx())
    }
}

private fun mix(from: Float, to: Float, part: Float) = from + (to - from) * part

private fun DrawScope.days(stage: Stage, month: List<MonthDay>, spots: List<List<Spot>>, scales: List<Scale>, looks: List<SubjectLook>, labels: Labels, side: Float) {
    val page = stage.page.value.coerceIn(0f, stage.subjects.lastIndex.toFloat())
    val a = floor(page).toInt()
    val b = min(a + 1, stage.subjects.lastIndex)
    val part = page - a
    val look = lerp(looks[a], looks[b], part)
    val grown = stage.grown.value
    val lit = stage.lit.value
    val days = month.size - 1
    fun shown(subject: Subject): Float {
        val i = stage.subjects.indexOf(subject)
        return if (i < 0) 0f else (1f - abs(stage.page.value - i) * 2.4f).coerceIn(0f, 1f) * (grown * 2 - 1).coerceIn(0f, 1f)
    }
    stage.subjects.forEachIndexed { i, subject ->
        val alpha = shown(subject)
        if (alpha > 0f) behind(subject, month, spots[i], scales[i], look, labels, side, alpha)
    }
    val grid = stage.subjects[if (part < 0.5f) a else b] == Subject.MONTH
    val first = listOf(a, b).map { stage.subjects[it].takeIf(Subject::pointsAtFirst)?.first(month) }
    month.indices.forEach { i ->
        // One after another, so that they go as a flock and not as a board.
        val own = (part * 1.45f - 0.45f * i / days).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
        val from = spots[a][i]
        val to = spots[b][i]
        val near = if (grid) {
            (1f - hypot(i % 7 - stage.column.value, i / 7 - stage.row.value)).coerceIn(0f, 1f)
        } else {
            (i - stage.along.value).let { exp(-it * it / 2.2f) }
        }
        val come = (grown * 1.6f - 0.6f * i / days).coerceIn(0f, 1f)
        val jump = stage.hop.value * near
        var w = mix(from.w, to.w, own) * come * (1f + lit * near * (if (grid) 0.1f else 0.55f) + jump * 0.25f)
        var h = mix(from.h, to.h, own) * come
        if (grid || h < 16.dp.toPx()) h *= 1f + lit * near * (if (grid) 0.1f else 0.55f) + jump * 0.25f
        w = w.coerceAtLeast(0f)
        h = h.coerceAtLeast(0f)
        val pointed = maxOf(mix(from.strong, to.strong, own), mix(if (first[0] == i) 1f else 0f, if (first[1] == i) 1f else 0f, own))
        val colour = lerp(look.piece, look.strong, maxOf(pointed, lit * near).coerceIn(0f, 1f))
        val alpha = mix(from.alpha, to.alpha, own) * mix(1f, mix(0.55f, 1f, near), lit)
        val y = mix(from.y, to.y, own) - jump * 7.dp.toPx()
        drawRoundRect(colour, Offset(mix(from.x, to.x, own) - w / 2, y - h / 2), Size(w, h), CornerRadius(min(w, h) / 2), alpha = alpha.coerceIn(0f, 1f))
    }
}

/** What a subject has besides its days: what is usual, a limit, the hours, and the few words that say so. */
private fun DrawScope.behind(subject: Subject, month: List<MonthDay>, spots: List<Spot>, scale: Scale, look: SubjectLook, labels: Labels, side: Float, alpha: Float) {
    val field = field(size)
    val end = room(subject, size.width, side)
    fun words(text: TextLayoutResult, x: Float, y: Float, strength: Float = 0.85f) =
        drawText(text, look.ink, Offset(x.coerceIn(0f, (size.width - text.size.width).coerceAtLeast(0f)), y), alpha * strength)
    fun atEnd(text: TextLayoutResult, y: Float) = words(text, size.width - text.size.width, y - text.size.height / 2f)
    fun line(y: Float, strength: Float, dash: Boolean = false) = drawLine(
        look.ink, Offset(0f, y), Offset(end, y), 1.dp.toPx(), alpha = alpha * strength,
        pathEffect = if (dash) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 5.dp.toPx())) else null,
    )
    when (subject) {
        Subject.MONTH -> labels.days.forEachIndexed { i, it -> words(it, (i + 0.5f) * size.width / 7 - it.size.width / 2f, 0f, 0.8f) }
        Subject.SLEEP -> labels.hours.forEach { (minutes, text) -> field.y(scale, minutes.toFloat()).let { line(it, 0.28f); atEnd(text, it) } }
        Subject.HEART -> {
            val known = month.indices.filter { month[it].heartUsual != null }
            if (known.size > 1) {
                fun edge(of: (IntRange) -> Int) = known.map { Offset(spots[it].x, field.y(scale, of(month[it].heartUsual!!).toFloat())) }
                val path = Path().apply {
                    (edge { it.last } + edge { it.first }.reversed()).forEachIndexed { i, it -> if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
                    close()
                }
                drawPath(path, look.band, alpha)
            }
            labels.usual.forEach { (value, text) -> atEnd(text, field.y(scale, value.toFloat())) }
            joined(spots.filterIndexed { i, _ -> subject.has(month[i]) }, look.piece, alpha * 0.7f)
        }
        Subject.MOVEMENT -> labels.weeks.forEachIndexed { i, it ->
            val week = size.width / 4
            words(it, (i + 0.5f) * week - it.size.width / 2f, field.foot + 10.dp.toPx())
        }
        Subject.PRESSURE -> labels.limits.forEach { (limit, text) -> field.y(scale, limit.toFloat()).let { line(it, 0.6f, dash = true); atEnd(text, it) } }
        Subject.WEIGHT -> {
            joined(spots.filterIndexed { i, _ -> subject.has(month[i]) }, look.piece, alpha * 0.8f)
            labels.weights.forEach { (i, text) -> words(text, spots[i].x - text.size.width / 2f, spots[i].y - 12.dp.toPx() - text.size.height) }
        }
    }
}

private fun DrawScope.joined(spots: List<Spot>, colour: Color, alpha: Float) {
    if (spots.size < 2) return
    val path = Path().apply {
        moveTo(spots[0].x, spots[0].y)
        spots.zipWithNext { from, to -> ((from.x + to.x) / 2).let { cubicTo(it, from.y, it, to.y, to.x, to.y) } }
    }
    drawPath(path, colour, alpha, Stroke(1.5.dp.toPx()))
}
