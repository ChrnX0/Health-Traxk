package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.QualityMark
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.activity.DayAhead
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightStages
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.nameOfCell
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.wordWidth
import club.touchtech.openmemeband.ui.discoveries.amount
import club.touchtech.openmemeband.ui.ribbon.drawRibbon
import club.touchtech.openmemeband.ui.ribbon.momentText
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.abs

/** One of the three rings. [figure] and [fraction] are null when there is nothing to show yet. */
private class Dial(
    val name: String,
    val figure: String?,
    val note: String,
    val fraction: Float?,
    val color: Color,
    val spoken: String? = figure,
    val onClick: () -> Unit,
)

@Composable
private fun Dial.said(): String = "$name: ${listOf(spoken ?: stringResource(R.string.no_data), note).distinct().joinToString(", ")}"

/** Sleep, recovery and steps side by side: the morning's three questions answered before any scrolling. They head the day's card. */
@Composable
internal fun GlanceDials(extras: DayExtras?, steps: Int?, stepGoal: Int, onSleep: () -> Unit, onRecovery: () -> Unit, onSteps: () -> Unit) {
    val c = Omb.colors
    val none = stringResource(R.string.no_data)
    val slept = extras?.inputs?.sleepMin
    val night = extras?.nightScore
    val score = extras?.readiness?.score
    val dials = listOf(
        Dial(
            stringResource(R.string.h_sleep),
            // The app's own estimate never passes for the band's score.
            night?.let { if (it.estimated) "~${it.value}" else it.value.toString() },
            slept?.let { formatMinutes(it) } ?: extras?.inBedMin?.let { stringResource(R.string.ux_dial_in_bed, formatMinutes(it)) } ?: none, night?.let { it.value / 100f }, c.sleep,
            spoken = night?.let { if (it.estimated) stringResource(R.string.ux_dial_estimate, it.value) else it.value.toString() },
            onClick = onSleep,
        ),
        Dial(
            stringResource(R.string.ux_dial_recovery), score?.value?.toString(),
            when (score?.level) {
                Readiness.Level.READY -> stringResource(R.string.ux_dial_good)
                Readiness.Level.STEADY -> stringResource(R.string.ux_dial_steady)
                Readiness.Level.TAKE_IT_EASY -> stringResource(R.string.ux_dial_low)
                null -> if (extras?.readiness?.hasHrv == true) stringResource(R.string.ux_dial_learning) else none
            },
            score?.let { it.value / 100f }, if (score?.level == Readiness.Level.TAKE_IT_EASY) c.energy else c.move, onClick = onRecovery,
        ),
        Dial(
            stringResource(R.string.h_steps), steps?.let { formatInt(it) }, stringResource(R.string.ux_dial_of, formatInt(stepGoal)),
            steps?.let { it.toFloat() / stepGoal.coerceAtLeast(1) }, c.water, onClick = onSteps,
        ),
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val names = wordWidth(dials.map { it.name }, Omb.text.chip)
        val notes = wordWidth(dials.map { it.note }, Omb.text.rowSub)
        if (largeText || maxOf(names, notes) > maxWidth / dials.size) DialList(dials) else DialRow(dials)
    }
}

/** One under the other, where a name has no room under its ring. */
@Composable
private fun DialList(dials: List<Dial>) {
    val c = Omb.colors
    Column(Modifier.fillMaxWidth()) {
        dials.forEach { d ->
            val said = d.said()
            Row(
                Modifier.fillMaxWidth().clip(OmbShapes.small).clickable(role = Role.Button, onClick = d.onClick).padding(10.dp)
                    .clearAndSetSemantics { contentDescription = said },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Ring(d.fraction, d.color, Modifier.size(48.dp))
                TextWithSide(Modifier.weight(1f), gap = 14.dp, side = { FigureText(d.figure, Omb.text.figureM, c.text) }) {
                    Column {
                        WholeText(d.name, style = Omb.text.rowTitle, color = c.text)
                        WholeText(d.note, style = Omb.text.rowSub, color = c.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun DialRow(dials: List<Dial>) {
    val c = Omb.colors
    Row(Modifier.fillMaxWidth()) {
        dials.forEach { d ->
            val said = d.said()
            Column(
                Modifier.weight(1f).clip(OmbShapes.small).clickable(role = Role.Button, onClick = d.onClick).padding(vertical = 10.dp)
                    .clearAndSetSemantics { contentDescription = said },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Ring(d.fraction, d.color, Modifier.size(84.dp))
                    FigureText(d.figure, if ((d.figure?.length ?: 0) > 5) Omb.text.figureS else Omb.text.figureM, c.text, maxLines = 1)
                }
                Text(d.name, Modifier.padding(top = 8.dp), style = Omb.text.chip, color = c.text, textAlign = TextAlign.Center)
                Text(d.note, style = Omb.text.rowSub, color = c.textSecondary, textAlign = TextAlign.Center)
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

/** Where a number falls in this person's own range, in words. */
@get:StringRes
internal val PersonalRange.Position?.place: Int
    get() = when (this) {
        PersonalRange.Position.WITHIN -> R.string.ux_vital_within
        PersonalRange.Position.ABOVE -> R.string.ux_vital_above
        PersonalRange.Position.BELOW -> R.string.ux_vital_below
        null -> R.string.ux_vital_learning
    }

/** Outside the usual, which asks for a second look: in the "take care" colour, and in words. */
internal val PersonalRange.Position?.out: Boolean get() = this != null && this != PersonalRange.Position.WITHIN

/**
 * Where the [average] of some nights falls in what is [usual] for one, as a line under it. Nothing while that isn't known. On a coloured card it is
 * written in its [ink], as the colour that asks for a second look can't be read there.
 */
@Composable
internal fun AveragePlace(usual: PersonalRange?, average: Double?, style: TextStyle = Omb.text.meta, ink: Color? = null) {
    if (usual == null || average == null) return
    val position = usual.position(average)
    val words = when (position) {
        PersonalRange.Position.WITHIN -> R.string.usual_average_within
        PersonalRange.Position.ABOVE -> R.string.usual_average_above
        PersonalRange.Position.BELOW -> R.string.usual_average_below
    }
    WholeText(stringResource(words, usual.ends()), style = style, color = ink ?: if (position.out) Omb.colors.energy else Omb.colors.textSecondary)
}

@Composable
private fun PersonalRange.ends(): String = rangeText(amount(metric, low), amount(metric, high))

/** [all] that stood out in a night, a sentence each, and the [first] of it said by itself. */
internal class StoodOut(val all: List<String>, val first: String)

/**
 * What stood out in a night: the numbers of the body, the furthest from this person's usual first, and then the stages. The band
 * measures the body and only works out the stages, so those come after. When none did, one sentence says whether all were in their usual or some
 * just out of it, as its tile shows. Null while nothing has a usual.
 */
@Composable
internal fun stoodOut(vitals: List<Vital>, stages: NightStages?): StoodOut? {
    val body = vitals.filter { it.metric != NightMetric.SLEEP_MINUTES && it.range != null }
    if (body.isEmpty() && stages?.usual.isNullOrEmpty()) return null
    val far = body.filter { it.range!!.standsOut(it.value) }.sortedByDescending { abs(it.range!!.deviation(it.value)) }
    val told = far.map { outOfUsual(it.position, stringResource(it.metric.title), amount(it.metric, it.value)) } +
        stages?.run { stoodOut.map { outOfUsual(position(it), stringResource(it.title), formatMinutes(minutes.of(it) ?: 0)) } }.orEmpty()
    if (told.isNotEmpty()) return StoodOut(told, stringResource(R.string.day_why_out, told.first()))
    val near = body.any { it.position.out } || stages?.run { usual.keys.any { position(it).out } } == true
    return stringResource(if (near) R.string.day_why_near else R.string.day_why_calm).let { StoodOut(listOf(it), it) }
}

@Composable
private fun outOfUsual(position: PersonalRange.Position?, name: String, value: String): String =
    stringResource(if (position == PersonalRange.Position.ABOVE) R.string.day_why_above else R.string.day_why_below, name, value)

@get:StringRes
private val SleepStage.title: Int
    get() = when (this) {
        SleepStage.DEEP -> R.string.day_stage_deep
        SleepStage.REM -> R.string.day_stage_rem
        SleepStage.AWAKE -> R.string.day_stage_awake
        else -> R.string.day_stage_light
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
        if (shown.any { it.position != null }) {
            Text(stringResource(R.string.ux_vital_reference), Modifier.padding(horizontal = 4.dp), style = Omb.text.meta, color = Omb.colors.textSecondary)
        }
        EvenColumns(most = if (largeText) 1 else 2, gap = CARD_GAP) { shown.forEach { v -> VitalTile(v, onOpen?.let { { it(v.metric) } }) } }
    }
}

@Composable
private fun VitalTile(v: Vital, onClick: (() -> Unit)?) {
    val c = Omb.colors
    val range = v.range
    Column(
        Modifier.clip(OmbShapes.tile).background(c.surfaceContainer)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier.saidAsOne()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TextWithIcon(
            v.metric.icon, v.metric.tint(), stringResource(v.metric.shortTitle), Omb.text.rowSub, c.textSecondary, Modifier.nameOfCell(), size = 16.dp,
            end = onClick?.let { { TileChevron(c.textSecondary) } },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(amount(v.metric, v.value), Modifier.weight(1f), style = Omb.text.figureM, color = c.text)
            v.quality?.let { QualityMark(it, label = false) }
        }
        if (range != null) {
            RangeBar(v.value, range.low, range.high, v.metric.tint())
        }
        Text(stringResource(v.position.place), style = Omb.text.meta, color = if (v.position.out) c.energy else c.textSecondary)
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
        HourAxis(c.textSecondary, Modifier.clearAndSetSemantics {})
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
                    painterResource(item.kind.icon), null, Modifier.size(18.dp), tint = c.primary,
                )
                TextWithSide(Modifier.weight(1f), gap = 10.dp, below = 0.dp, side = { Text(clock.at(item.start), style = Omb.text.figureS, color = c.text) }) {
                    WholeText(aheadText(item).replaceFirstChar { it.titlecase() }, style = Omb.text.body, color = c.text)
                }
                Chevron()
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
        TextWithSide(Modifier.fillMaxWidth(), gap = 8.dp, below = 8.dp, side = { PillButton(stringResource(R.string.ux_goals_edit), onEdit, style = PillStyle.TONAL) }) {
            WholeText(headline, style = Omb.text.cardTitle, color = c.text)
        }
        progress.forEach { p ->
            val tint = p.goal.kind.tint()
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                    Icon(painterResource(if (p.met) R.drawable.ic_check else p.goal.kind.icon), null, Modifier.size(18.dp), tint = tint)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextWithSide(
                        Modifier.fillMaxWidth(), gap = 8.dp, below = 0.dp, oneLine = true, under = Alignment.Start,
                        side = { Text(p.text(), style = Omb.text.rowSub, color = c.textSecondary) },
                    ) {
                        WholeText(stringResource(p.goal.kind.label), style = Omb.text.chip, color = c.text)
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

/** Three or four things one tap away, each an icon over its name (icon, name, action); two a row where a name has no room. */
@Composable
internal fun Shortcuts(tools: List<Triple<Int, Int, () -> Unit>>) {
    val c = Omb.colors
    EvenColumns(most = if (largeText) 2 else tools.size, gap = CARD_GAP) {
        tools.forEach { (icon, label, onClick) ->
            Column(
                Modifier.clip(OmbShapes.tile).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(icon), null, Modifier.size(24.dp), tint = c.primary)
                Text(stringResource(label), style = Omb.text.meta, color = c.text, textAlign = TextAlign.Center)
            }
        }
    }
}
