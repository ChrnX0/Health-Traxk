package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.CpapWithSleep
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.OfPart
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.trends.StageLook
import club.touchtech.openmemeband.ui.trends.TimeAxis
import club.touchtech.openmemeband.ui.trends.everyStageLook
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.lengthOf
import club.touchtech.openmemeband.ui.trends.stageLaneHeight
import java.time.ZoneId
import kotlin.math.min
import kotlin.math.roundToInt

/** An event of this many seconds, or more, fills its lane. */
private const val FULL_S = 60

/** How much of its lane the shortest one takes, so that nobody misses it. */
private const val LEAST = 0.3f

/**
 * A night of the CPAP hour by hour, in a card: each event and the mask over the band's stages of sleep, and how many events began in each stage.
 * What myAir didn't tell is said, for it not to pass for a night without events.
 */
@Composable
internal fun ColumnScope.CpapHours(both: CpapWithSleep, zone: ZoneId) {
    val c = Omb.colors
    val placed = both.events.isNotEmpty()
    val quiet = both.night.timed && !placed && both.night.events.all { it.time != null }
    if (!placed) Text(stringResource(if (quiet) R.string.cpap_quiet else R.string.cpap_untimed), style = Omb.text.body, color = c.text)
    if (!placed && both.mask.isEmpty()) return
    CpapChart(both, zone)
    val looks = everyStageLook().values.filter { look -> both.stages.any { it.stage == look.stage } }
    val byStage = looks.isNotEmpty() && (placed || quiet)
    when {
        looks.isEmpty() -> Text(stringResource(R.string.cpap_no_stages), style = Omb.text.rowSub, color = c.textSecondary)
        byStage -> ByStage(both, looks)
        else -> FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) { looks.forEach { LegendItem(it.color, stringResource(it.label)) } }
    }
    val notes = listOfNotNull(R.string.cpap_how_chart.takeIf { placed }, R.string.cpap_how_stage.takeIf { byStage }, R.string.cpap_how_clock.takeIf { placed && byStage })
    if (notes.isNotEmpty()) Explain(*notes.map { stringResource(it) }.toTypedArray())
}

/**
 * From the top down, a lane for each kind of event there was, with a bar where each began, as tall as it lasted; when the mask was on; and the stages
 * of the band's sleep. A touch tells of an event or, in a night without any, of the mask.
 */
@Composable
private fun CpapChart(both: CpapWithSleep, zone: ZoneId) {
    val hours = both.hours ?: return
    val c = Omb.colors
    val events = both.events
    val mask = both.mask
    val kinds = remember(both) { events.map { it.kind }.distinct().sorted() }
    val lanes = kinds.map { stringResource(it.lane) } + listOfNotNull(
        if (mask.isEmpty()) null else stringResource(R.string.cpap_mask), if (both.stages.isEmpty()) null else stringResource(R.string.cpap_lane_sleep),
    )
    val lane = stageLaneHeight()
    val names = labelWidth(lanes, Omb.text.meta).coerceIn(64.dp, 140.dp)
    val maskName = stringResource(R.string.cpap_mask)
    val looks = everyStageLook()
    val ground = c.textSecondary.copy(alpha = 0.3f)
    val maskColor = c.textSecondary.copy(alpha = 0.35f)
    val span = (hours.end - hours.start).toFloat()
    fun at(time: Long) = (time - hours.start) / span
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            LaneNames(lanes, lane, names)
            ChartScrub(
                slots = if (events.isEmpty()) mask.size else events.size,
                name = stringResource(R.string.cpap_chart),
                tip = { i ->
                    if (events.isEmpty()) mask.getOrNull(i)?.let { "$maskName\u00A0· ${it.text(zone)}" } else events.getOrNull(i)?.let { "${it.title()}\u00A0· ${it.facts(both.stages, zone)}" }
                },
                modifier = Modifier.weight(1f),
                center = { i -> if (events.isEmpty()) mask[i].let { (at(it.start) + at(it.end ?: hours.end)) / 2 } else at(events[i].time!!) },
                slotAt = if (events.isEmpty()) ({ f -> mask.indexOfLast { at(it.start) <= f } }) else null,
                guide = if (events.isEmpty()) null else c.text.copy(alpha = 0.5f),
                lead = names + 4.dp,
            ) { picked ->
                Canvas(Modifier.fillMaxWidth().height(lane * lanes.size)) {
                    // Each lane is 26 of these tall, as those of the sleep page.
                    val unit = size.height / (26 * lanes.size)
                    fun band(row: Int, from: Long, to: Long, tall: Int, color: Color, corner: Float) {
                        val x = size.width * at(from)
                        // A hair of the card between two that touch.
                        val wide = (size.width * at(to) - x).let { it - min(1.dp.toPx(), it * 0.3f) }
                        drawRoundRect(color, Offset(x, (26 * row + 13 - tall / 2f) * unit), Size(wide, tall * unit), CornerRadius(corner))
                    }
                    kinds.indices.forEach { drawRect(ground, Offset(0f, (26 * it + 23) * unit), Size(size.width, unit)) }
                    events.forEachIndexed { i, event ->
                        val lasted = event.length ?: 0
                        val wide = maxOf(3.dp.toPx(), size.width * lasted / span)
                        val tall = 20 * unit * (LEAST + (1 - LEAST) * min(lasted, FULL_S) / FULL_S)
                        val x = (size.width * at(event.time!!)).coerceIn(0f, (size.width - wide).coerceAtLeast(0f))
                        val color = if (event.kind.counts) c.text else c.textSecondary
                        drawRoundRect(color.dimmedUnless(i == picked, picked != null), Offset(x, (26 * kinds.indexOf(event.kind) + 23) * unit - tall), Size(wide, tall), CornerRadius(1.dp.toPx()))
                    }
                    mask.forEachIndexed { i, on ->
                        // Fainter where nobody knows that it was still on.
                        val color = if (on.end == null) maskColor.copy(alpha = maskColor.alpha / 2) else maskColor
                        band(kinds.size, on.start, on.end ?: hours.end, 12, color.dimmedUnless(i == picked, events.isEmpty() && picked != null), 3.dp.toPx())
                    }
                    both.stages.forEach { band(lanes.lastIndex, it.start, it.end, 16, looks.getValue(it.stage).color, 0f) }
                }
            }
        }
        TimeAxis(hours.start, hours.end, zone, timeFormat().withZone(zone), Modifier.fillMaxWidth().padding(start = names + 4.dp))
    }
}

/** The name of each lane beside it, [lane] tall, in a column [wide] enough for the longest. */
@Composable
internal fun LaneNames(names: List<String>, lane: Dp, wide: Dp) = Column(Modifier.width(wide)) {
    names.forEach {
        Box(Modifier.height(lane), contentAlignment = Alignment.CenterStart) {
            Text(it, style = Omb.text.meta, color = Omb.colors.textSecondary, maxLines = 1, softWrap = false)
        }
    }
}

/** For how long the mask was on in the night, with its name. Null when the CPAP didn't tell. */
@Composable
internal fun CpapWithSleep.useText(): Pair<String, String>? = use?.let { stringResource(if (elsewhere > 0) R.string.cpap_use_night else R.string.cpap_use) to hm(it) }

/** What the CPAP counted besides this night, so that nobody misses it here or adds it up elsewhere. */
@Composable
internal fun Elsewhere(both: CpapWithSleep, color: Color = Omb.colors.textSecondary) {
    val all = both.night.usageMinutes ?: return
    if (both.elsewhere > 0) Text(stringResource(R.string.cpap_use_elsewhere, hm(both.elsewhere), hm(all)), style = Omb.text.rowSub, color = color)
}

/** How many events began in each stage and for how long the mask was on in it, and those that belong to none. */
@Composable
private fun ByStage(both: CpapWithSleep, looks: List<StageLook>) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val hourless = both.night.counted.count { it.time == null }
    Text(stringResource(R.string.cpap_by_stage), Modifier.semantics { heading() }, style = Omb.text.tileLabel, color = Omb.colors.text)
    // A mask that never came off was on for nobody knows how long, and the events of that time have none to go with.
    val timed = both.mask.isNotEmpty() && both.mask.all { it.end != null }
    looks.forEach { EventsRow(stringResource(it.label), it.color, eventsIn(both.counted[it.stage] ?: 0, if (timed) both.worn[it.stage] ?: 0 else null)) }
    both.counted[null]?.let { EventsRow(stringResource(R.string.cpap_outside), null, eventsIn(it, null)) }
    if (hourless > 0) EventsRow(stringResource(R.string.cpap_hourless), null, eventsIn(hourless, null))
}

/** What the CPAP counted in one part of a night. [color] is the one that part has in the chart above, where it may be a [line]. */
@Composable
internal fun EventsRow(name: String, color: Color?, value: String, line: Boolean = false) = OfPart(color, line) {
    // With large text the events go under the name, and begin where it does.
    BothEnds(
        Modifier.weight(1f),
        start = { WholeText(name, style = Omb.text.rowTitle, color = Omb.colors.text) },
        end = { Text(value, style = Omb.text.note, color = Omb.colors.textSecondary) },
    )
}

/** "2 events in 1h 30m": [count] of them, and for how many [seconds] the mask was on there, null when nobody knows. */
@Composable
internal fun eventsIn(count: Int, seconds: Long?): String = when {
    seconds != null && seconds > 0 -> lengthOf((seconds / 60.0).roundToInt()).let { worn ->
        if (count > 0) counted(R.plurals.cpap_events_in, count, worn) else stringResource(R.string.cpap_none_in, worn)
    }
    count > 0 -> counted(R.plurals.cpap_events, count)
    else -> stringResource(if (seconds == null) R.string.cpap_no_events else R.string.cpap_mask_off)
}
