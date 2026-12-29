package club.touchtech.openmemeband.ui.today

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.DayRibbon.MomentKind
import club.touchtech.openmemeband.protocol.activity.RibbonLabels
import club.touchtech.openmemeband.protocol.activity.RibbonScale
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.drawnAt
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.wordWidth
import club.touchtech.openmemeband.ui.ribbon.drawRibbon
import club.touchtech.openmemeband.ui.ribbon.momentText
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.sportIcon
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

/** A moment beside the ribbon: its name, on [lines] at most, then when it was and how long. [tint] is the hue of its subject. */
@Immutable
private data class Label(
    val item: DayItem, val title: String, val note: String?, val rank: Int, @param:DrawableRes val icon: Int, val tint: Color, val lines: Int = Int.MAX_VALUE,
)

/** Where a [label] stands beside the ribbon and how much of it that takes, in dp. Told by what it says: one that stayed as it was isn't drawn again. */
@Immutable
private data class Placed(val label: Label, val top: Float, val size: Float)

/** The least a label takes: what a finger needs, and two lines of text at the usual size. */
private const val LABEL_DP = 44f
private const val PAST_DP_PER_HOUR = 22f
private const val AHEAD_DP_PER_HOUR = 11f

/** How the ribbon of [day] is laid out, in dp, [stretch] times as long as at the usual text size. [now] is null for a day that is over. */
private fun ribbonScale(day: DayRibbon.Day, now: Long?, ahead: List<DayAhead.Item>, stretch: Float): RibbonScale {
    val turn = (now ?: day.end).coerceIn(day.start, maxOf(day.end, now ?: day.end))
    val midnight = day.date.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
    val end = if (now == null) turn else maxOf(turn, midnight, ahead.maxOfOrNull { it.start + 1_800L } ?: 0L)
    return RibbonScale(day.start, turn, end, PAST_DP_PER_HOUR * stretch, AHEAD_DP_PER_HOUR * stretch)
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
) = BoxWithConstraints(modifier.fillMaxWidth()) { Ribbon(day, sports, ahead, now, nowText, maxWidth, alarm, nowNote, onOpen) }

@Composable
private fun Ribbon(
    day: DayRibbon.Day,
    sports: Map<Long, Int>,
    ahead: List<DayAhead.Item>,
    now: Long?,
    nowText: String,
    width: Dp,
    alarm: AlarmMove?,
    nowNote: String?,
    onOpen: (DayItem) -> Unit,
) {
    val c = Omb.colors
    val clock = rememberClock()
    val density = LocalDensity.current
    // Measured lines: what sp grows by differs from one text size to the next.
    val measurer = rememberTextMeasurer()
    val (nameLine, noteLine) = remember(density, measurer) {
        listOf(Omb.text.chip, Omb.text.meta).map { with(density) { measurer.measure("Ág", it).size.height.toDp() } }
    }
    // Larger words need a longer ribbon, or fewer moments would find room beside it.
    val scale = remember(day, now, ahead, nameLine, noteLine) { ribbonScale(day, now, ahead, maxOf(1f, ((nameLine + noteLine).value + 4f) / LABEL_DP)) }
    val hourWidth = labelWidth(remember(clock) { listOf(clock.ofDay(day.date, 0), clock.ofDay(day.date, 12 * 60), clock.ofDay(day.date, 21 * 60)) }, Omb.text.meta) + 8.dp
    val labels = labelsOf(day, sports, ahead, now, nowText, nowNote, alarm?.note, clock)
    val iconRoom = if (largeText) 0.dp else ICON + ICON_GAP
    val longest = maxOf(wordWidth(labels.map { it.title }, Omb.text.chip), wordWidth(labels.mapNotNull { it.note }, Omb.text.meta))
    // With large text the words need the room more than the icons and the ribbon, which always gives them what the longest one asks for.
    val ribbonWidth = (width - hourWidth - 14.dp - iconRoom - longest).coerceIn(36.dp, if (largeText) 60.dp else 84.dp)
    val labelLeft = hourWidth + ribbonWidth + 14.dp
    val room = with(density) { (width - labelLeft - iconRoom).roundToPx() }
    // All of them smaller where that is not enough, down to the usual text size.
    val share = with(density) { (room / longest.toPx()).coerceIn(minOf(1f, Omb.text.chip.fontSize.value * density.density / Omb.text.chip.fontSize.toPx()), 1f) }
    val title = Omb.text.chip.drawnAt(share, density)
    val note = Omb.text.meta.drawnAt(share, density)
    fun height(text: String, style: TextStyle, lines: Int = Int.MAX_VALUE) =
        measurer.measure(text, style, TextOverflow.Ellipsis, maxLines = lines, constraints = Constraints(maxWidth = maxOf(0, room))).size.height
    // The pulse of now is another one every second: the others keep the size they were found to have.
    val sizes = labels.map { label ->
        key(label.item) {
            remember(label.title, label.note, label.lines, room, share, density, measurer) {
                val words = height(label.title, title, label.lines) + (label.note?.let { height(it, note) } ?: 0)
                maxOf(LABEL_DP, with(density) { words.toDp() }.value + 4f)
            }
        }
    }
    val which = RibbonLabels.keep(labels.map { it.rank }, sizes, scale.length)
    val tops = RibbonLabels.place(which.map { scale.at(labels[it].item.at) - sizes[it] / 2 }, which.map { sizes[it] }, scale.length)
    val kept = which.mapIndexed { i, label -> Placed(labels[label], tops[i], sizes[label]) }
    val height = maxOf(scale.length, kept.lastOrNull()?.let { it.top + it.size } ?: 0f).dp
    // Midnight too, when the ribbon begins there.
    val hours = generateSequence(scale.start + Math.floorMod(-scale.start, 3600L)) { it + 3600L }.takeWhile { it < scale.end }
        .filter { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).let { t -> t.minute == 0 && t.hour % (if (now != null && it > now) 6 else 3) == 0 } }.toList()

    Box(Modifier.fillMaxWidth().height(height).alarmDrag(alarm, kept.firstOrNull { it.label.item.isAlarm }?.let { it.top..it.top + it.size })) {
        hours.forEach { at ->
            Text(
                clock.at(at), Modifier.offset(y = (scale.at(at).dp - noteLine / 2).coerceAtLeast(0.dp)).clearAndSetSemantics {},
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
            kept.forEach {
                val from = Offset(left + ribbonWidth.toPx(), y(it.label.item.at))
                drawLine(c.textSecondary.copy(alpha = 0.45f), from, Offset(labelLeft.toPx() - 5.dp.toPx(), (it.top + it.size / 2).dp.toPx()), 1.dp.toPx())
            }
        }
        Drawn(day, scale, Modifier.offset(x = hourWidth).width(ribbonWidth).fillMaxSize())
        kept.forEach { Beside(it, title, note, labelLeft, alarm?.takeIf { _ -> it.label.item.isAlarm }, onOpen) }
    }
}

/**
 * The ribbon itself, up to three hundred pieces. It has a layer of its own, or each new number written beside it, one a second with the
 * band near, would have all of them drawn again.
 */
@Composable
private fun Drawn(day: DayRibbon.Day, scale: RibbonScale, modifier: Modifier) {
    val colors = ribbonColors()
    Canvas(modifier.graphicsLayer()) { drawRibbon(day, colors) { scale.at(it).dp.toPx() } }
}

/** A label [left] of the edge, its words in [title] and [note], with [move] when it is the alarm's and can be moved. */
@Composable
private fun Beside(placed: Placed, title: TextStyle, note: TextStyle, left: Dp, move: AlarmMove?, onOpen: (DayItem) -> Unit) {
    val c = Omb.colors
    val label = placed.label
    val open = label.item !is DayItem.Now
    val earlier = stringResource(R.string.day_alarm_earlier)
    val later = stringResource(R.string.day_alarm_later)
    Box(
        Modifier.padding(start = left).offset(y = placed.top.dp).fillMaxWidth().height(placed.size.dp)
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
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(ICON_GAP)) {
            if (!largeText) {
                Box(Modifier.size(ICON).clip(CircleShape).background(label.tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(label.icon), null, Modifier.size(15.dp), tint = label.tint)
                }
            }
            Column {
                Text(label.title, style = title, color = if (open) c.text else c.primary, maxLines = label.lines, overflow = TextOverflow.Ellipsis)
                if (label.note != null) Text(label.note, style = note, color = c.textSecondary)
            }
        }
    }
}

private val ICON = 26.dp
private val ICON_GAP = 8.dp

private val DayItem.isAlarm: Boolean get() = this is DayItem.Next && item.kind == DayAhead.Kind.ALARM

/**
 * Press and hold the alarm's label, then slide. Read on the whole ribbon, which stays put while the label moves:
 * on the label itself every move would shift the ground it is measured from.
 */
@Composable
private fun Modifier.alarmDrag(move: AlarmMove?, label: ClosedFloatingPointRange<Float>?): Modifier {
    val now by rememberUpdatedState(move)
    val at by rememberUpdatedState(label)
    val haptics = LocalHapticFeedback.current
    if (move == null) return this
    return pointerInput(Unit) {
        var held = false
        var moved = 0f
        detectDragGesturesAfterLongPress(
            onDragStart = { start ->
                held = at?.contains(start.y.toDp().value) == true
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
    alarmNote: String?,
    clock: Clock,
): List<Label> {
    val c = Omb.colors
    return buildList {
        day.moments.forEach { m ->
            val lasted = "${clock.at(m.start)}\u00A0· ${formatMinutes(m.minutes)}"
            when (m.kind) {
                MomentKind.SLEEP, MomentKind.NAP -> {
                    if (m.start >= day.start) add(Label(DayItem.Past(m), stringResource(R.string.day_label_asleep), clock.at(m.start), 5, R.drawable.ic_bedtime, c.sleep))
                    if (m.end <= day.end) {
                        val slept = "${clock.at(m.end)}\u00A0· ${formatMinutes(m.minutes)}"
                        add(Label(DayItem.Past(m, m.end), stringResource(R.string.day_label_awake), slept, 1, R.drawable.ic_sunny, c.sleep))
                    }
                }
                MomentKind.WORKOUT -> add(Label(DayItem.Past(m), sportName(sports[m.start] ?: 0), lasted, 1, sportIcon(sports[m.start]), c.move))
                MomentKind.WALK -> add(Label(DayItem.Past(m), stringResource(R.string.day_steps, formatInt(m.steps)), lasted, 6, R.drawable.ic_directions_walk, c.water))
                MomentKind.PULSE_HIGH -> add(Label(DayItem.Past(m), stringResource(R.string.day_label_pulse), lasted, 4, R.drawable.ic_favorite, c.heart))
                // The ribbon breaking says it already, and the list spells it out. Only what is known of it has a name here.
                MomentKind.NO_READING -> m.missing?.why?.let { add(Label(DayItem.Past(m), stringResource(it.title), lasted, 7, it.icon, c.textSecondary)) }
            }
        }
        if (now != null) add(Label(DayItem.Now(now), nowText.capital(), nowNote, 0, R.drawable.ic_schedule, c.primary))
        ahead.forEach {
            val tint = if (it.kind == DayAhead.Kind.BEDTIME) c.sleep else if (it.kind == DayAhead.Kind.WORKOUT) c.move else c.primary
            val name = aheadText(it).capital()
            val at = clock.at(it.start)
            // While the alarm moves, what the new time leaves for sleep takes the second line.
            val moved = alarmNote.takeIf { _ -> it.kind == DayAhead.Kind.ALARM }
            // Every name of ours is told whole; one written in the calendar can be of any length.
            val lines = if (it.kind == DayAhead.Kind.MEETING) 2 else Int.MAX_VALUE
            add(Label(DayItem.Next(it), if (moved != null) "$name $at" else name, moved ?: at, if (it.kind == DayAhead.Kind.ALARM) 1 else 3, it.icon, tint, lines))
        }
    }.sortedBy { it.item.at }
}

private fun String.capital() = replaceFirstChar { it.titlecase() }

@get:DrawableRes
internal val DayAhead.Item.icon: Int
    get() = when (kind) {
        DayAhead.Kind.ALARM -> R.drawable.ic_alarm
        DayAhead.Kind.BEDTIME -> R.drawable.ic_bedtime
        DayAhead.Kind.WORKOUT -> sportIcon(sport)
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
    val lines = buildList<Pair<DayItem, String>> {
        day.moments.forEach { add(DayItem.Past(it) to momentText(it, sports[it.start] ?: 0)) }
        if (now != null) add(DayItem.Now(now) to nowText.capital())
        ahead.forEach { add(DayItem.Next(it) to aheadText(it).capital()) }
    }.sortedBy { it.first.at }
    val timeWidth = labelWidth(lines.map { clock.at(it.first.at) }, Omb.text.rowSub)
    Column(modifier.fillMaxWidth()) {
        if (day.moments.isEmpty()) Text(stringResource(R.string.ribbon_list_empty), style = Omb.text.body, color = c.textSecondary)
        lines.forEach { (item, text) ->
            val isNow = item is DayItem.Now
            val opens = !isNow && (item as? DayItem.Past)?.moment?.let { it.kind == MomentKind.NO_READING && it.missing == null } != true
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .then(if (opens) Modifier.clickable(role = Role.Button) { onOpen(item) } else Modifier.saidAsOne()).padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(clock.at(item.at), Modifier.width(timeWidth), style = Omb.text.rowSub, color = if (isNow) c.primary else c.textSecondary)
                WholeText(text, style = Omb.text.rowTitle, color = if (isNow) c.primary else c.text, modifier = Modifier.weight(1f))
                if (opens) Chevron() else Spacer(Modifier.size(20.dp))
            }
        }
    }
}
