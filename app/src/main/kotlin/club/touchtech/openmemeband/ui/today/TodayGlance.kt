package club.touchtech.openmemeband.ui.today

import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.QualityMark
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.protocol.activity.DayAhead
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
import club.touchtech.openmemeband.ui.discoveries.amount
import club.touchtech.openmemeband.ui.health.meaning
import club.touchtech.openmemeband.ui.health.NIGHT_ORDER
import club.touchtech.openmemeband.ui.health.icon
import club.touchtech.openmemeband.ui.health.metricName
import club.touchtech.openmemeband.ui.health.tint
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.abs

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
    val told = far.map { outOfUsual(it.position, metricName(it.metric), amount(it.metric, it.value)) } +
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
        // In plain words what each of the numbers shown is, and only those.
        val what = shown.mapNotNull { it.metric.meaning }.map { stringResource(it) }
        val bar = if (shown.any { it.range != null }) stringResource(R.string.ux_numbers_bar) else null
        Explain(*(what + listOfNotNull(bar)).toTypedArray(), label = stringResource(R.string.ux_numbers_what))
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
            v.metric.icon, v.metric.tint(), metricName(v.metric), Omb.text.rowSub, c.textSecondary, Modifier.nameOfCell(), size = 16.dp,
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
                    painterResource(item.icon), null, Modifier.size(18.dp), tint = c.primary,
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
            // The sentence alone ("Faltam 595 kcal") doesn't say that the card is about goals.
            Column {
                Text(stringResource(R.string.goals_of_the_day), style = Omb.text.rowSub, color = c.textSecondary)
                WholeText(headline, style = Omb.text.cardTitle, color = c.text)
            }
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
internal fun ToolShortcuts(onNote: () -> Unit, onBreathe: () -> Unit, onSymptom: () -> Unit, onRest: () -> Unit, onAll: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(stringResource(R.string.ux_tools))
        RowGroup { row { NavRow(stringResource(R.string.intake_title), stringResource(R.string.intake_row_sub), R.drawable.ic_local_cafe, onClick = onNote) } }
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
internal fun Shortcuts(tools: List<Triple<Int, Int, () -> Unit>>, side: Dp = 6.dp) {
    val c = Omb.colors
    EvenColumns(most = if (largeText) 2 else tools.size, gap = CARD_GAP) {
        tools.forEach { (icon, label, onClick) ->
            Column(
                Modifier.clip(OmbShapes.tile).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(horizontal = side, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(painterResource(icon), null, Modifier.size(24.dp), tint = c.primary)
                Text(stringResource(label), style = Omb.text.meta, color = c.text, textAlign = TextAlign.Center)
            }
        }
    }
}
