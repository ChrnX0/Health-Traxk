package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.DayRibbon.MomentKind
import club.touchtech.openmemeband.protocol.activity.RibbonLabels
import club.touchtech.openmemeband.protocol.activity.RibbonScale
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.ribbon.drawRibbon
import club.touchtech.openmemeband.ui.ribbon.momentText
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.sportName
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** What a tap on the day leads to. */
internal sealed interface DayItem {
    val at: Long

    data class Past(val moment: DayRibbon.Moment, override val at: Long = moment.start) : DayItem

    data class Next(val item: DayAhead.Item) : DayItem {
        override val at: Long get() = item.start
    }

    data class Now(override val at: Long) : DayItem
}

/** Moving the band's alarm along the ribbon. [note] is what the time under the finger leaves for sleep. */
internal class AlarmMove(
    val note: String?,
    /** Five-minute steps away from where the alarm is set. */
    val onSteps: (Int) -> Unit,
    val onDrop: () -> Unit,
    val onCancel: () -> Unit,
)

/** A moment beside the ribbon: its name, then when it was and how long. [tint] is the hue of its subject. */
private class Label(val item: DayItem, val title: String, val note: String?, val rank: Int, @param:DrawableRes val icon: Int, val tint: Color)

private const val PAST_DP_PER_HOUR = 22f
private const val AHEAD_DP_PER_HOUR = 11f

/** How the ribbon of [day] is laid out, in dp. [now] is null for a day that is over. */
internal fun ribbonScale(day: DayRibbon.Day, now: Long?, ahead: List<DayAhead.Item>): RibbonScale {
    val turn = (now ?: day.end).coerceIn(day.start, maxOf(day.end, now ?: day.end))
    val midnight = day.date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val end = if (now == null) turn else maxOf(turn, midnight, ahead.maxOfOrNull { it.start + 1_800L } ?: 0L)
    return RibbonScale(day.start, turn, end, PAST_DP_PER_HOUR, AHEAD_DP_PER_HOUR)
}

/** The day top to bottom: what was read as the ribbon, "now", and what already has a time as a dashed line. */
@Composable
internal fun LivingRibbon(
    day: DayRibbon.Day,
    sports: Map<Long, Int>,
    ahead: List<DayAhead.Item>,
    now: Long?,
    nowText: String,
    modifier: Modifier = Modifier,
    alarm: AlarmMove? = null,
    nowNote: String? = null,
    onOpen: (DayItem) -> Unit,
) {
    val c = Omb.colors
    val colors = ribbonColors()
    val clock = rememberClock()
    val scale = ribbonScale(day, now, ahead)
    val density = LocalDensity.current
    // Two measured lines: what sp grows by differs from one text size to the next.
    val measurer = rememberTextMeasurer()
    val lines = remember(density, measurer) { listOf(Omb.text.chip, Omb.text.meta).sumOf { measurer.measure("Ág", it).size.height } }
    val row = maxOf(44f, with(density) { lines.toDp() }.value + 4f)
    val hourWidth = labelWidth(remember(clock) { listOf(clock.ofDay(day.date, 0), clock.ofDay(day.date, 12 * 60), clock.ofDay(day.date, 21 * 60)) }, Omb.text.meta) + 8.dp
    val ribbonWidth = 84.dp
    val labels = labelsOf(day, sports, ahead, now, nowText, nowNote, clock)
    val kept = RibbonLabels.keep(labels.map { it.rank }, (scale.length / row).toInt().coerceAtLeast(1)).map { labels[it] }
    val tops = RibbonLabels.place(kept.map { scale.at(it.item.at) - row / 2 }, row, maxOf(scale.length, row))
    val height = maxOf(scale.length, (tops.lastOrNull() ?: 0f) + row).dp
    val hours = generateSequence(scale.start - Math.floorMod(scale.start, 3600L) + 3600L) { it + 3600L }.takeWhile { it < scale.end }
        .filter { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).let { t -> t.minute == 0 && t.hour % (if (now != null && it > now) 6 else 3) == 0 } }.toList()
    val labelLeft = hourWidth + ribbonWidth + 14.dp

    val alarmAt = kept.indexOfFirst { it.item.isAlarm }.takeIf { it >= 0 }?.let { tops[it] }
    Box(modifier.fillMaxWidth().height(height).alarmDrag(alarm, alarmAt, row)) {
        hours.forEach { at ->
            Text(
                clock.at(at), Modifier.offset(y = scale.at(at).dp - 9.dp).clearAndSetSemantics {},
                style = Omb.text.meta, color = c.textSecondary, maxLines = 1,
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            val left = hourWidth.toPx()
            val middle = left + ribbonWidth.toPx() / 2
            fun y(at: Long) = scale.at(at).dp.toPx()
            // The hours asleep lie on the sleep colour, so night and day tell apart before any label is read.
            day.moments.filter { it.kind == MomentKind.SLEEP || it.kind == MomentKind.NAP }.forEach {
                val top = y(it.start.coerceIn(day.start, scale.now))
                val bottom = y(it.end.coerceIn(day.start, scale.now))
                if (bottom > top) drawRoundRect(c.sleepContainer, Offset(left, top), Size(ribbonWidth.toPx(), bottom - top), CornerRadius(14.dp.toPx()))
            }
            if (now != null && scale.end > scale.now) {
                drawLine(
                    c.textSecondary, Offset(middle, y(scale.now)), Offset(middle, y(scale.end)), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx())),
                )
            }
            ahead.forEach { item ->
                val end = item.end
                if (end != null && end > item.start) {
                    drawLine(c.primary.copy(alpha = 0.35f), Offset(middle, y(item.start)), Offset(middle, y(minOf(end, scale.end))), 14.dp.toPx())
                }
                drawCircle(c.surfaceContainer, 6.dp.toPx(), Offset(middle, y(item.start)))
                drawCircle(c.primary, 6.dp.toPx(), Offset(middle, y(item.start)), style = Stroke(2.5.dp.toPx()))
            }
            if (now != null) drawLine(c.primary, Offset(left, y(scale.now)), Offset(left + ribbonWidth.toPx(), y(scale.now)), 2.dp.toPx())
            // Thin leaders keep a label that had to move tied to its moment.
            kept.forEachIndexed { i, label ->
                val from = Offset(left + ribbonWidth.toPx(), y(label.item.at))
                drawLine(c.textSecondary.copy(alpha = 0.45f), from, Offset(labelLeft.toPx() - 5.dp.toPx(), (tops[i] + row / 2).dp.toPx()), 1.dp.toPx())
            }
        }
        Canvas(Modifier.offset(x = hourWidth).width(ribbonWidth).fillMaxSize()) {
            drawRibbon(day, colors) { scale.at(it).dp.toPx() }
        }
        kept.forEachIndexed { i, label ->
            val open = label.item !is DayItem.Now
            val move = alarm?.takeIf { label.item.isAlarm }
            val earlier = stringResource(R.string.day_alarm_earlier)
            val later = stringResource(R.string.day_alarm_later)
            Box(
                Modifier.padding(start = labelLeft).offset(y = tops[i].dp).fillMaxWidth().height(row.dp)
                    .then(if (open) Modifier.clickable(role = Role.Button) { onOpen(label.item) } else Modifier)
                    .then(
                        if (move == null) {
                            Modifier
                        } else {
                            // Without a finger on the ribbon: a quarter of an hour at a time.
                            Modifier.semantics {
                                customActions = listOf(earlier to -NUDGE_STEPS, later to NUDGE_STEPS).map { (name, steps) ->
                                    CustomAccessibilityAction(name) { move.onSteps(steps); move.onDrop(); true }
                                }
                            }
                        },
                    ),
                contentAlignment = Alignment.CenterStart,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // With large text the words need the room more than the icon.
                    if (!largeText) {
                        Box(Modifier.size(26.dp).clip(CircleShape).background(label.tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                            Icon(painterResource(label.icon), null, Modifier.size(15.dp), tint = label.tint)
                        }
                    }
                    Column {
                        // While the alarm moves, what the new time leaves for sleep takes the second line.
                        val note = if (move?.note != null) move.note else label.note
                        Text(
                            if (move?.note != null) "${label.title} ${clock.at(label.item.at)}" else label.title,
                            style = Omb.text.chip, color = if (open) c.text else c.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (note != null) Text(note, style = Omb.text.meta, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private val DayItem.isAlarm: Boolean get() = this is DayItem.Next && item.kind == DayAhead.Kind.ALARM

/**
 * Press and hold the alarm's label, then slide. Read on the whole ribbon, which stays put while the label moves:
 * on the label itself every move would shift the ground it is measured from.
 */
@Composable
private fun Modifier.alarmDrag(move: AlarmMove?, top: Float?, row: Float): Modifier {
    val now by rememberUpdatedState(move)
    val at by rememberUpdatedState(top)
    val haptics = LocalHapticFeedback.current
    if (move == null) return this
    return pointerInput(row) {
        var held = false
        var moved = 0f
        detectDragGesturesAfterLongPress(
            onDragStart = { start ->
                val from = at
                held = from != null && start.y.toDp().value in from..from + row
                moved = 0f
                if (held) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            },
            onDragEnd = { if (held) now?.onDrop?.invoke() },
            onDragCancel = { if (held) now?.onCancel?.invoke() },
        ) { change, by ->
            if (held) {
                change.consume()
                moved += by.y
                now?.onSteps?.invoke((moved / STEP_DP.dp.toPx()).roundToInt())
            }
        }
    }
}

/** Five minutes ahead are about 1 dp on the ribbon, too fine for a finger: it slides this much for them. */
private const val STEP_DP = 7
private const val NUDGE_STEPS = 3

@Composable
private fun labelsOf(
    day: DayRibbon.Day,
    sports: Map<Long, Int>,
    ahead: List<DayAhead.Item>,
    now: Long?,
    nowText: String,
    nowNote: String?,
    clock: Clock,
): List<Label> {
    val c = Omb.colors
    return buildList {
        day.moments.forEach { m ->
            val lasted = "${clock.at(m.start)} · ${formatMinutes(m.minutes)}"
            when (m.kind) {
                MomentKind.SLEEP, MomentKind.NAP -> {
                    if (m.start >= day.start) add(Label(DayItem.Past(m), stringResource(R.string.day_label_asleep), clock.at(m.start), 5, R.drawable.ic_bedtime, c.sleep))
                    if (m.end <= day.end) {
                        val slept = "${clock.at(m.end)} · ${formatMinutes(m.minutes)}"
                        add(Label(DayItem.Past(m, m.end), stringResource(R.string.day_label_awake), slept, 1, R.drawable.ic_sunny, c.sleep))
                    }
                }
                MomentKind.WORKOUT -> add(Label(DayItem.Past(m), sportName(sports[m.start] ?: 0), lasted, 1, R.drawable.ic_directions_run, c.move))
                MomentKind.WALK -> add(Label(DayItem.Past(m), stringResource(R.string.day_steps, formatInt(m.steps)), lasted, 6, R.drawable.ic_directions_walk, c.water))
                MomentKind.PULSE_HIGH -> add(Label(DayItem.Past(m), stringResource(R.string.day_label_pulse), lasted, 4, R.drawable.ic_favorite, c.heart))
                // The ribbon breaking says it already; the list spells it out.
                MomentKind.NO_READING -> Unit
            }
        }
        if (now != null) add(Label(DayItem.Now(now), nowText.capital(), nowNote, 0, R.drawable.ic_schedule, c.primary))
        ahead.forEach {
            val tint = if (it.kind == DayAhead.Kind.BEDTIME) c.sleep else if (it.kind == DayAhead.Kind.WORKOUT) c.move else c.primary
            add(Label(DayItem.Next(it), aheadText(it).capital(), clock.at(it.start), if (it.kind == DayAhead.Kind.ALARM) 1 else 3, it.kind.icon, tint))
        }
    }.sortedBy { it.item.at }
}

private fun String.capital() = replaceFirstChar { it.titlecase() }

@get:DrawableRes
internal val DayAhead.Kind.icon: Int
    get() = when (this) {
        DayAhead.Kind.ALARM -> R.drawable.ic_alarm
        DayAhead.Kind.BEDTIME -> R.drawable.ic_bedtime
        DayAhead.Kind.WORKOUT -> R.drawable.ic_directions_run
        DayAhead.Kind.MEETING -> R.drawable.ic_calendar_today
    }

@Composable
internal fun aheadText(item: DayAhead.Item): String = when (item.kind) {
    DayAhead.Kind.MEETING -> item.title.ifBlank { stringResource(R.string.day_meeting) }
    DayAhead.Kind.WORKOUT -> stringResource(R.string.day_planned, sportName(item.sport ?: 0))
    DayAhead.Kind.BEDTIME -> stringResource(R.string.day_bedtime)
    DayAhead.Kind.ALARM -> stringResource(if (item.onPhone) R.string.day_alarm_phone else R.string.day_alarm)
}

/** The same day as a list, every moment spelled out. */
@Composable
internal fun LivingList(
    day: DayRibbon.Day,
    sports: Map<Long, Int>,
    ahead: List<DayAhead.Item>,
    now: Long?,
    nowText: String,
    modifier: Modifier = Modifier,
    onOpen: (DayItem) -> Unit,
) {
    val c = Omb.colors
    val clock = rememberClock()
    val timeWidth = with(LocalDensity.current) { 64.sp.toDp() }
    val lines = buildList<Pair<DayItem, String>> {
        day.moments.forEach { add(DayItem.Past(it) to momentText(it, sports[it.start] ?: 0)) }
        if (now != null) add(DayItem.Now(now) to nowText)
        ahead.forEach { add(DayItem.Next(it) to aheadText(it)) }
    }.sortedBy { it.first.at }
    Column(modifier.fillMaxWidth()) {
        if (day.moments.isEmpty()) Text(stringResource(R.string.ribbon_list_empty), style = Omb.text.body, color = c.textSecondary)
        lines.forEach { (item, text) ->
            val isNow = item is DayItem.Now
            val opens = !isNow && (item as? DayItem.Past)?.moment?.kind != MomentKind.NO_READING
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .then(if (opens) Modifier.clickable(role = Role.Button) { onOpen(item) } else Modifier).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(clock.at(item.at), Modifier.width(timeWidth), style = Omb.text.rowSub, color = if (isNow) c.primary else c.textSecondary)
                Text(text, Modifier.weight(1f), style = Omb.text.rowTitle, color = if (isNow) c.primary else c.text)
            }
        }
    }
}
