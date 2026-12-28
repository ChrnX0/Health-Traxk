package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.NightPauses
import club.touchtech.openmemeband.protocol.activity.PauseNight
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.bySign
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.cpap.EventsRow
import club.touchtech.openmemeband.ui.cpap.LaneNames
import club.touchtech.openmemeband.ui.cpap.eventsIn
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * Where in the [night] the beats carry the sign of pauses in the breathing, over its [hours], and what the [cpap] counted there when it told of its
 * events one by one. It is "being tested" until nights of a CPAP bear it out. There is no number of pauses here and nothing about other nights:
 * neither came out right often enough when the sign was tried (spec-hrv-vo2-load.md §8.4).
 */
@Composable
internal fun NightPausesCard(night: PauseNight, hours: Span, cpap: CpapNight?, zone: ZoneId) {
    val c = Omb.colors
    val clock = timeFormat().withZone(zone)
    val signs = night.signs
    val quality = NightPauses.quality(night.stretches.size, night.due)
    // Events without an hour have no place in the strip.
    val placed = cpap?.takeIf { it.timed && it.events.any { event -> event.time != null } }
    DetailCard {
        val title = stringResource(R.string.truth_pauses)
        TextWithSide(Modifier.fillMaxWidth(), gap = 8.dp, oneLine = true, under = Alignment.Start, side = { TestingSeal() }) {
            TileTitle(R.drawable.ic_waves, title, c.sleep, c.text)
        }
        Column(Modifier.saidAsOne()) {
            val figure = if (signs.isEmpty()) stringResource(R.string.truth_pauses_none) else lengthOf((signs.sumOf { it.seconds } / 60).toInt())
            Text(figure, Modifier.semantics { contentDescription = "$title, $figure" }, style = Omb.text.figureL, color = c.text)
            val beside = when (signs.size) {
                0 -> null
                1 -> stringResource(R.string.truth_pauses_when, signs.single().let { stringResource(R.string.today_time_range, clock.at(it.start), clock.at(it.end)) })
                else -> counted(R.plurals.truth_pauses_parts, signs.size)
            }
            beside?.let { WholeText(it, style = noteStyle(), color = c.textSecondary) }
        }
        val meaning = when {
            signs.isEmpty() -> R.string.truth_pauses_none_means
            night.many -> R.string.truth_pauses_many_means
            else -> R.string.truth_pauses_some_means
        }
        WholeText(stringResource(meaning), style = Omb.text.body, color = c.text)
        if (quality.grade != MetricQuality.Grade.GOOD) WholeText(stringResource(R.string.truth_pauses_read, quality.coveragePercent), style = Omb.text.body, color = c.text)

        PausesStrip(night, hours, placed, zone, clock)
        if (placed != null) EventsBesideSigns(night, hours, placed) else SignColors(night, hours)
        if (cpap != null && cpap.timed && cpap.events.isEmpty()) WholeText(stringResource(R.string.cpap_quiet), style = Omb.text.body, color = c.text)

        Explain(
            *listOfNotNull(
                stringResource(R.string.truth_pauses_how),
                stringResource(R.string.truth_pauses_how_learned),
                stringResource(R.string.truth_pauses_how_tested),
                stringResource(R.string.truth_pauses_how_limits),
                if (placed != null) stringResource(R.string.truth_pauses_how_cpap) else null,
                stringResource(R.string.truth_pauses_how_band),
            ).toTypedArray(),
        )
    }
}

private fun DateTimeFormatter.at(time: Long) = format(Instant.ofEpochSecond(time))

/** The colour of a stretch that was read and has no sign. */
@Composable
private fun clearColor() = Omb.colors.sleep.copy(alpha = 0.35f)

/** The colour of the ground line, which is all there is where the person was awake or the beats weren't clear. */
@Composable
private fun groundColor() = Omb.colors.textSecondary.copy(alpha = 0.3f)

/** Whether enough of the [hours] has nothing over the ground line for anybody to ask why. */
private fun PauseNight.gaps(hours: Span) = hours.seconds - stretches.sumOf { it.end - it.start } >= NightPauses.STRETCH_S

/** A bar for each stretch that could be read, tall with the sign and low without it, and under them one for each event that the [cpap] counted. */
@Composable
private fun PausesStrip(night: PauseNight, hours: Span, cpap: CpapNight?, zone: ZoneId, clock: DateTimeFormatter) {
    val c = Omb.colors
    val sign = c.sleep
    val clear = clearColor()
    val ground = groundColor()
    val events = remember(cpap, hours) { cpap?.counted.orEmpty().filter { it.over in hours.start until hours.end } }
    val inStretch = remember(night, events) { events.groupingBy { night.at(it.over!!) }.eachCount() }
    val machine = stringResource(R.string.cpap_machine)
    val lanes = if (events.isEmpty()) emptyList() else listOf(stringResource(R.string.live_workout_band), machine)
    val names = if (lanes.isEmpty()) 0.dp else labelWidth(lanes, Omb.text.meta).coerceIn(64.dp, 140.dp) + 4.dp
    val lane = stageLaneHeight() * if (lanes.isEmpty()) 1.5f else 1f
    fun at(time: Long) = ((time - hours.start).toFloat() / hours.seconds).coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            LaneNames(lanes, lane, names)
            ChartScrub(
                slots = night.stretches.size,
                name = stringResource(R.string.truth_pauses_chart),
                tip = { i ->
                    night.stretches.getOrNull(i)?.let { stretch ->
                        val state = stringResource(if (stretch.sign) R.string.truth_pauses_key_sign else R.string.truth_pauses_key_clear)
                        val noted = inStretch[stretch]?.let { "\u00A0· $machine: ${counted(R.plurals.cpap_events, it)}" }.orEmpty()
                        stringResource(R.string.move_bar, state, clock.at(stretch.start), clock.at(stretch.end)) + noted
                    }
                },
                modifier = Modifier.weight(1f),
                center = { i -> night.stretches[i].let { (at(it.start) + at(it.end)) / 2 } },
                slotAt = { f -> night.stretches.indices.minBy { i -> night.stretches[i].let { maxOf(at(it.start) - f, f - at(it.end), 0f) } } },
                lead = names,
            ) { picked ->
                Canvas(Modifier.fillMaxWidth().height(lane * maxOf(lanes.size, 1))) {
                    val row = size.height / maxOf(lanes.size, 1)
                    // As the other lanes of the page: 26 of these tall, and the ground line at the 23rd.
                    val unit = row / 26
                    // On whole pixels, for stretches that touch to leave no seam between them.
                    fun x(time: Long) = (size.width * at(time)).roundToInt().toFloat()
                    repeat(maxOf(lanes.size, 1)) { drawRect(ground, Offset(0f, it * row + 23 * unit), Size(size.width, unit)) }
                    night.stretches.forEachIndexed { i, stretch ->
                        val tall = (if (stretch.sign) 20 else 7) * unit
                        val color = if (stretch.sign) sign else clear
                        drawRect(color.dimmedUnless(i == picked, picked != null), Offset(x(stretch.start), 23 * unit - tall), Size(x(stretch.end) - x(stretch.start), tall))
                    }
                    val wide = 3.dp.toPx()
                    events.forEach { event ->
                        val here = picked != null && night.at(event.over!!) == night.stretches[picked]
                        val from = (size.width * at(event.over!!) - wide / 2).coerceIn(0f, size.width - wide)
                        drawRoundRect(c.text.dimmedUnless(here, picked != null), Offset(from, row + 9 * unit), Size(wide, 14 * unit), CornerRadius(1.dp.toPx()))
                    }
                }
            }
        }
        TimeAxis(hours.start, hours.end, zone, clock, Modifier.fillMaxWidth().padding(start = names))
    }
}

/** When it was over, by which it belongs to a stretch, as when the sign was tried. */
private val BreathingEvent.over: Long? get() = end ?: start

@Composable
private fun SignColors(night: PauseNight, hours: Span) {
    val c = Omb.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (night.stretches.any { it.sign }) LegendItem(c.sleep, stringResource(R.string.truth_pauses_key_sign))
        if (night.stretches.any { !it.sign }) LegendItem(clearColor(), stringResource(R.string.truth_pauses_key_clear))
        if (night.gaps(hours)) LegendItem(groundColor(), stringResource(R.string.truth_pauses_key_unread), line = true)
    }
}

/** The same colours, each with how many events the [cpap] counted there and for how long its mask was on. */
@Composable
private fun EventsBesideSigns(night: PauseNight, hours: Span, cpap: CpapNight) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val c = Omb.colors
    val found = remember(night, hours, cpap) { cpap.bySign(night, hours) }
    val hourless = cpap.counted.count { it.time == null }
    Text(stringResource(R.string.truth_pauses_cpap), Modifier.semantics { heading() }, style = Omb.text.tileLabel, color = c.text)
    if (night.stretches.any { it.sign }) EventsRow(stringResource(R.string.truth_pauses_key_sign), c.sleep, eventsIn(found.signed.events, found.signed.worn))
    if (night.stretches.any { !it.sign }) EventsRow(stringResource(R.string.truth_pauses_key_clear), clearColor(), eventsIn(found.unsigned.events, found.unsigned.worn))
    if (found.elsewhere > 0 || night.gaps(hours)) EventsRow(stringResource(R.string.truth_pauses_key_unread), groundColor(), eventsIn(found.elsewhere, null), line = true)
    if (hourless > 0) EventsRow(stringResource(R.string.cpap_hourless), null, eventsIn(hourless, null))
}
