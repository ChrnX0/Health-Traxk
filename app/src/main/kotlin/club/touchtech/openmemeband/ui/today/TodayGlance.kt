package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.ui.components.QualityMark
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.ribbon.drawRibbon
import club.touchtech.openmemeband.ui.ribbon.momentText
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.theme.Omb

/** One of the three rings. [fraction] is null when there is nothing to show yet. */
private class Dial(
    val name: String,
    val figure: String,
    val note: String,
    val fraction: Float?,
    val color: Color,
    val spoken: String = figure,
    val onClick: () -> Unit,
)

/** Sleep, recovery and steps side by side: the morning's three questions answered before any scrolling. */
@Composable
internal fun GlanceDials(extras: DayExtras?, steps: Int?, stepGoal: Int, onSleep: () -> Unit, onRecovery: () -> Unit, onSteps: () -> Unit) {
    val c = Omb.colors
    val none = stringResource(R.string.ux_dial_none)
    val slept = extras?.inputs?.sleepMin
    val night = extras?.nightScore
    val score = extras?.readiness?.score
    val dials = listOf(
        Dial(
            stringResource(R.string.h_sleep),
            // The app's own estimate never passes for the band's score.
            night?.let { if (it.estimated) "~${it.value}" else it.value.toString() } ?: "—",
            slept?.let { formatMinutes(it) } ?: none, night?.let { it.value / 100f }, c.sleep,
            spoken = night?.let { if (it.estimated) stringResource(R.string.ux_dial_estimate, it.value) else it.value.toString() } ?: none,
            onClick = onSleep,
        ),
        Dial(
            stringResource(R.string.ux_dial_recovery), score?.value?.toString() ?: "—",
            when (score?.level) {
                Readiness.Level.READY -> stringResource(R.string.ux_dial_good)
                Readiness.Level.STEADY -> stringResource(R.string.ux_dial_steady)
                Readiness.Level.TAKE_IT_EASY -> stringResource(R.string.ux_dial_low)
                null -> if (extras?.readiness?.hasHrv == true) stringResource(R.string.ux_dial_learning) else none
            },
            score?.let { it.value / 100f }, if (score?.level == Readiness.Level.TAKE_IT_EASY) c.energy else c.move, onClick = onRecovery,
        ),
        Dial(
            stringResource(R.string.h_steps), steps?.let { formatInt(it) } ?: "—", stringResource(R.string.ux_dial_of, formatInt(stepGoal)),
            steps?.let { it.toFloat() / stepGoal.coerceAtLeast(1) }, c.water, onClick = onSteps,
        ),
    )
    if (largeText) {
        Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(6.dp)) {
            dials.forEach { d ->
                Row(
                    Modifier.fillMaxWidth().clip(OmbShapes.small).clickable(role = Role.Button, onClick = d.onClick).padding(10.dp)
                        .clearAndSetSemantics { contentDescription = "${d.name}: ${d.spoken}, ${d.note}" },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Ring(d.fraction, d.color, Modifier.size(48.dp))
                    Column(Modifier.weight(1f)) {
                        Text(d.name, style = Omb.text.rowTitle, color = c.text)
                        Text(d.note, style = Omb.text.rowSub, color = c.textSecondary)
                    }
                    Text(d.figure, style = Omb.text.figureM, color = c.text)
                }
            }
        }
        return
    }
    Row(Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(6.dp)) {
        dials.forEach { d ->
            Column(
                Modifier.weight(1f).clip(OmbShapes.small).clickable(role = Role.Button, onClick = d.onClick).padding(vertical = 10.dp)
                    .clearAndSetSemantics { contentDescription = "${d.name}: ${d.spoken}, ${d.note}" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Ring(d.fraction, d.color, Modifier.size(84.dp))
                    Text(d.figure, style = if (d.figure.length > 5) Omb.text.figureS else Omb.text.figureM, color = c.text, maxLines = 1)
                }
                Text(d.name, Modifier.padding(top = 8.dp), style = Omb.text.chip, color = c.text, maxLines = 1)
                Text(d.note, style = Omb.text.rowSub, color = c.textSecondary, maxLines = 1)
            }
        }
    }
}

/** A ring from 12 o'clock on a track of its own colour. */
@Composable
internal fun Ring(fraction: Float?, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val stroke = size.minDimension * 0.095f
        val inset = stroke / 2
        drawCircle(color.copy(alpha = 0.16f), (size.minDimension - stroke) / 2, style = Stroke(stroke))
        if (fraction != null && fraction > 0f) {
            drawArc(
                color, -90f, 360f * fraction.coerceIn(0.02f, 1f), useCenter = false, topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke), style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
    }
}

@get:DrawableRes
private val NightMetric.icon: Int
    get() = when (this) {
        NightMetric.RESTING_HR -> R.drawable.ic_favorite
        NightMetric.HRV -> R.drawable.ic_monitor_heart
        NightMetric.SPO2 -> R.drawable.ic_water_drop
        NightMetric.BREATHING -> R.drawable.ic_waves
        NightMetric.SLEEP_MINUTES -> R.drawable.ic_bedtime
    }

private val NightMetric.shortTitle: Int
    get() = when (this) {
        NightMetric.RESTING_HR -> R.string.ux_vital_resting
        NightMetric.HRV -> R.string.ux_vital_hrv
        NightMetric.SPO2 -> R.string.ux_vital_oxygen
        NightMetric.BREATHING -> R.string.ux_vital_breathing
        NightMetric.SLEEP_MINUTES -> R.string.h_sleep
    }

@Composable
internal fun NightMetric.tint(): Color = when (this) {
    NightMetric.RESTING_HR, NightMetric.HRV -> Omb.colors.heart
    NightMetric.SPO2 -> Omb.colors.water
    NightMetric.BREATHING, NightMetric.SLEEP_MINUTES -> Omb.colors.sleep
}

/** The night's numbers two by two, each with where it falls in this person's own range. */
@Composable
internal fun VitalGrid(vitals: List<Vital>, onOpen: ((NightMetric) -> Unit)? = null) {
    val body = vitals.filter { it.metric != NightMetric.SLEEP_MINUTES }
    // The night's length has its ring above; here it only fills the last place of an uneven grid.
    val shown = (if (body.size % 2 == 1) vitals else body).sortedBy { NIGHT_ORDER.indexOf(it.metric) }
    if (shown.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.ux_vital_section))
        shown.chunked(if (largeText) 1 else 2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { v -> VitalTile(v, Modifier.weight(1f).fillMaxHeight(), onOpen?.let { { it(v.metric) } }) }
            }
        }
    }
}

@Composable
private fun VitalTile(v: Vital, modifier: Modifier, onClick: (() -> Unit)?) {
    val c = Omb.colors
    val range = v.range
    // Outside the usual asks for a second look, in the "take care" colour and in words. Inside stays quiet.
    val out = v.position != null && v.position != PersonalRange.Position.WITHIN
    Column(
        modifier.clip(OmbShapes.tile).background(c.surfaceContainer)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(painterResource(v.metric.icon), null, Modifier.size(16.dp), tint = v.metric.tint())
            Text(stringResource(v.metric.shortTitle), Modifier.weight(1f), style = Omb.text.rowSub, color = c.textSecondary)
            v.quality?.let { QualityMark(it, label = false) }
        }
        Text(v.metric.text(v.value), style = Omb.text.figureM, color = c.text)
        if (range != null) {
            RangeBar(v.value, range.low, if (v.metric == NightMetric.SPO2) minOf(range.high, 100.0) else range.high, v.metric.tint())
        }
        Text(
            stringResource(
                when (v.position) {
                    PersonalRange.Position.WITHIN -> R.string.ux_vital_within
                    PersonalRange.Position.ABOVE -> R.string.ux_vital_above
                    PersonalRange.Position.BELOW -> R.string.ux_vital_below
                    null -> R.string.ux_vital_learning
                },
            ),
            style = Omb.text.meta, color = if (out) c.energy else c.textSecondary,
        )
    }
}

/** The day lying down, midnight to midnight: what was read, and dashed what is still to come. */
@Composable
internal fun DayStrip(day: DayRibbon.Day, sports: Map<Long, Int>, ahead: List<DayAhead.Item>, now: Long?) {
    val c = Omb.colors
    val colors = ribbonColors()
    val clock = rememberClock()
    val end = day.date.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toEpochSecond()
    val span = (end - day.start).coerceAtLeast(1L).toFloat()
    val spoken = day.moments.map { "${clock.at(it.start)}, ${momentText(it, sports[it.start] ?: 0)}" }.joinToString(". ")
    Column(Modifier.semantics { contentDescription = spoken }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(72.dp)) {
            fun x(at: Long) = size.width * (at - day.start) / span
            for (hour in 0..24 step 6) {
                val at = size.width * hour / 24f
                drawLine(c.textSecondary.copy(alpha = 0.18f), Offset(at, 0f), Offset(at, size.height), 1.dp.toPx())
            }
            if (now != null && now < end) {
                drawLine(
                    c.textSecondary.copy(alpha = 0.6f), Offset(x(now), size.height / 2), Offset(size.width, size.height / 2), 2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 5.dp.toPx())),
                )
            }
            drawRibbon(day, colors, across = true, at = ::x)
            ahead.filter { it.start < end }.forEach {
                drawCircle(c.surfaceContainer, 5.dp.toPx(), Offset(x(it.start), size.height / 2))
                drawCircle(c.primary, 5.dp.toPx(), Offset(x(it.start), size.height / 2), style = Stroke(2.5.dp.toPx()))
            }
            if (now != null && now < end) drawLine(c.primary, Offset(x(now), 0f), Offset(x(now), size.height), 2.dp.toPx(), StrokeCap.Round)
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}, horizontalArrangement = Arrangement.SpaceBetween) {
            for (hour in listOf(0, 6, 12, 18, 24)) Text(clock.hour(hour % 24), style = Omb.text.meta, color = c.textSecondary, maxLines = 1)
        }
    }
}

/** What already has a time, soonest first. */
@Composable
internal fun ComingUp(ahead: List<DayAhead.Item>, onOpen: (DayItem) -> Unit) {
    if (ahead.isEmpty()) return
    val c = Omb.colors
    val clock = rememberClock()
    Column {
        Text(stringResource(R.string.ux_day_next), style = Omb.text.chip, color = c.textSecondary)
        ahead.take(3).forEach { item ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(OmbShapes.small).clickable(role = Role.Button) { onOpen(DayItem.Next(item)) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    painterResource(
                        when (item.kind) {
                            DayAhead.Kind.ALARM -> R.drawable.ic_alarm
                            DayAhead.Kind.BEDTIME -> R.drawable.ic_bedtime
                            DayAhead.Kind.WORKOUT -> R.drawable.ic_directions_run
                            DayAhead.Kind.MEETING -> R.drawable.ic_calendar_today
                        },
                    ),
                    null, Modifier.size(18.dp), tint = c.primary,
                )
                Text(aheadText(item).replaceFirstChar { it.titlecase() }, Modifier.weight(1f), style = Omb.text.body, color = c.text)
                Text(clock.at(item.start), style = Omb.text.figureS, color = c.text)
            }
        }
    }
}

@Composable
private fun GoalKind.tint(): Color = when (this) {
    GoalKind.CALORIES -> Omb.colors.move
    GoalKind.SLEEP -> Omb.colors.sleep
    GoalKind.STEPS, GoalKind.DISTANCE -> Omb.colors.water
    GoalKind.WORKOUT, GoalKind.STANDING -> Omb.colors.move
}

/** The day's goals as bars: the conclusion on top, then how far each one is. */
@Composable
internal fun GoalBars(progress: List<GoalProgress>, headline: String, onEdit: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(headline, Modifier.weight(1f), style = Omb.text.cardTitle, color = c.text)
            PillButton(stringResource(R.string.ux_goals_edit), onEdit, style = PillStyle.TONAL)
        }
        progress.forEach { p ->
            val tint = p.goal.kind.tint()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(if (p.met) R.drawable.ic_check else p.goal.kind.icon), null, Modifier.size(18.dp), tint = tint)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (largeText) {
                        Text(stringResource(p.goal.kind.label), style = Omb.text.chip, color = c.text)
                        Text(stringResource(R.string.ux_goal_line, p.figure(), goalOf(p.goal)), style = Omb.text.rowSub, color = c.textSecondary)
                    } else {
                        Row {
                            Text(stringResource(p.goal.kind.label), Modifier.weight(1f), style = Omb.text.chip, color = c.text)
                            Text(stringResource(R.string.ux_goal_line, p.figure(), goalOf(p.goal)), style = Omb.text.rowSub, color = c.textSecondary)
                        }
                    }
                    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                        val y = size.height / 2
                        val r = size.height / 2
                        drawLine(tint.copy(alpha = 0.16f), Offset(r, y), Offset(size.width - r, y), size.height, StrokeCap.Round)
                        if (p.fraction > 0f) drawLine(tint, Offset(r, y), Offset(r + (size.width - 2 * r) * p.fraction, y), size.height, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

/** The tools used most, one tap away, and the way to the rest. */
@Composable
internal fun ToolShortcuts(onBreathe: () -> Unit, onSymptom: () -> Unit, onRest: () -> Unit, onAll: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.ux_tools))
        Shortcuts(
            listOf(
                Triple(R.drawable.ic_self_improvement, R.string.ux_tool_breathe, onBreathe),
                Triple(R.drawable.ic_event_note, R.string.ux_tool_symptom, onSymptom),
                Triple(R.drawable.ic_monitor_heart, R.string.ux_tool_rest, onRest),
                Triple(R.drawable.ic_apps, R.string.ux_tool_all, onAll),
            ),
        )
    }
}

/** Three or four things one tap away, each an icon over its name (icon, name, action); two a row with large text. */
@Composable
internal fun Shortcuts(tools: List<Triple<Int, Int, () -> Unit>>) {
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        tools.chunked(if (largeText) 2 else tools.size).forEach { line ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                line.forEach { (icon, label, onClick) ->
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(OmbShapes.tile).background(c.surfaceContainer)
                            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(painterResource(icon), null, Modifier.size(24.dp), tint = c.primary)
                        Text(stringResource(label), style = Omb.text.meta, color = c.text, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
