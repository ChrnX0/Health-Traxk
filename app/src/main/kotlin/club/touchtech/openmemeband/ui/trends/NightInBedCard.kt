package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.NightInBed
import club.touchtech.openmemeband.health.asOne
import club.touchtech.openmemeband.health.timeInBed
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.SleepSegment
import club.touchtech.openmemeband.protocol.activity.TimeInBed
import club.touchtech.openmemeband.protocol.activity.TimeInBed.State
import club.touchtech.openmemeband.protocol.activity.clockMinutes
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** How long sleep took to come, the night from lying down to waking up, and how much of it was sleep. */
@Composable
internal fun NightInBedCard(found: NightInBed, night: SleepNight, zone: ZoneId) {
    val c = Omb.colors
    val inBed = found.night
    val parts = remember(inBed, night.stages) { inBed.parts(night.stages.map { SleepSegment(it.start, it.end, it.stage) }) }
    DetailCard {
        val title = stringResource(R.string.bed_title)
        val took = lengthOf(inBed.untilAsleep)
        SealedTitle(R.drawable.ic_schedule, title, c.sleep, found.quality)
        Column(Modifier.saidAsOne()) {
            Text(took, Modifier.semantics { contentDescription = "$title, $took" }, style = Omb.text.figureL, color = c.text)
            found.usualUntilAsleep?.let { Text(stringResource(R.string.bed_usual, lengthOf(it)), style = noteStyle(), color = c.textSecondary) }
        }
        Text(stringResource(R.string.bed_times, clock(inBed.lay, zone), clock(inBed.asleep, zone)), style = Omb.text.body, color = c.text)
        InBedStrip(inBed, parts, zone)
        val efficiency = inBed.efficiency
        val slept = inBed.slept
        if (efficiency != null && slept != null) {
            Column(Modifier.saidAsOne()) {
                Text(stringResource(R.string.bed_slept, efficiency), style = Omb.text.cardTitle, color = c.text)
                Text(stringResource(R.string.bed_slept_of, hm(slept), hm(inBed.minutes)), style = Omb.text.body, color = c.text)
                found.usualEfficiency?.let { Text(stringResource(R.string.bed_slept_usual, it), style = noteStyle(), color = c.textSecondary) }
            }
        } else {
            Text(stringResource(R.string.bed_slept_unknown), style = Omb.text.rowSub, color = c.textSecondary)
        }
        Explain(
            *listOfNotNull(
                stringResource(if (night.session.recorded == null) R.string.bed_how_times else R.string.bed_how_times_yours),
                if (found.quality != null) stringResource(R.string.bed_how_seal) else null,
                if (efficiency != null) stringResource(R.string.bed_how_slept) else null,
                stringResource(R.string.bed_how_good),
                if (found.usualUntilAsleep != null) stringResource(R.string.bed_how_usual) else null,
                stringResource(R.string.bed_how_limits),
            ).toTypedArray(),
        )
    }
}

private val SleepPeriodDay.inBed: TimeInBed? get() = night?.asOne?.timeInBed

/** Fewer nights than this say nothing of a week or a month. This app's choice. */
internal const val MIN_PERIOD_NIGHTS = 3

/** Falling asleep within this many minutes is a sign of good sleep: National Sleep Foundation (Ohayon et al. 2017). */
private const val GOOD_MINUTES = 30

/** How long sleep took to come on each night of a week or a month, and how much of the time in bed was sleep. Nothing with too few nights. */
internal fun LazyListScope.inBedPeriod(data: SleepPeriodData, today: LocalDate, selected: LocalDate?, onOpenDay: (LocalDate) -> Unit) {
    val quality = MetricQuality.ofDays(data.past.count { it.inBed != null }, data.nightsDue(today), MIN_PERIOD_NIGHTS)
    val average = data.average { it.inBed?.untilAsleep }
    if (!quality.usable || average == null) return
    item(key = "inBed") {
        val c = Omb.colors
        DetailCard {
            SealedTitle(R.drawable.ic_schedule, stringResource(R.string.bed_title), c.sleep, quality)
            Column(Modifier.saidAsOne()) {
                Text(lengthOf(average), style = Omb.text.figureL, color = c.text)
                Text(stringResource(R.string.sleep_avg_per_night), style = noteStyle(), color = c.textSecondary)
            }
            NightBars(
                data, { it.inBed?.untilAsleep }, { c.energy }, line = GOOD_MINUTES, height = 96.dp,
                today = today, selected = selected, description = stringResource(R.string.bed_nights), onOpenDay = onOpenDay,
            )
            LegendItem(c.textSecondary.copy(alpha = 0.7f), stringResource(R.string.bed_key_good, hm(GOOD_MINUTES)), line = true)
            val shares = data.past.count { it.inBed?.efficiency != null }
            if (shares >= MIN_PERIOD_NIGHTS) {
                Text(stringResource(R.string.bed_slept_average, data.average { it.inBed?.efficiency } ?: 0, counted(R.plurals.count_nights, shares)), style = Omb.text.body, color = c.text)
            }
            Explain(
                *listOfNotNull(
                    stringResource(R.string.bed_how_average),
                    stringResource(R.string.bed_how_times),
                    if (data.past.any { it.inBed != null && it.night?.asOne?.recorded != null }) stringResource(R.string.bed_how_times_some) else null,
                    if (shares >= MIN_PERIOD_NIGHTS) stringResource(R.string.bed_how_slept) else null,
                    stringResource(R.string.bed_how_good),
                    stringResource(R.string.bed_how_limits),
                ).toTypedArray(),
            )
        }
    }
}

/** Asleep within the minute is a time too: "0 min" would read as nothing measured. */
@Composable
internal fun lengthOf(minutes: Int): String = if (minutes == 0) stringResource(R.string.bed_under_a_minute) else hm(minutes)

/** One strip from lying down to waking up. A short waking stays wide enough to be seen. */
@Composable
private fun InBedStrip(night: TimeInBed, parts: List<TimeInBed.Part>, zone: ZoneId) {
    if (parts.isEmpty()) return
    val c = Omb.colors
    val clock = timeFormat().withZone(zone)
    val span = (night.up - night.lay).toFloat()
    fun at(time: Long) = (time - night.lay) / span
    val unknown = c.textSecondary.copy(alpha = 0.25f)
    fun colorOf(state: State) = when (state) {
        State.AWAKE -> c.energy
        State.ASLEEP -> c.sleep
        State.UNKNOWN -> unknown
    }
    val names = mapOf(
        State.AWAKE to stringResource(R.string.sleep_awake),
        State.ASLEEP to stringResource(R.string.sleep_asleep),
        State.UNKNOWN to stringResource(R.string.traxk_sleep_stage_missing),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ChartScrub(
            slots = parts.size,
            name = stringResource(R.string.bed_chart),
            tip = { i ->
                parts.getOrNull(i)?.let {
                    stringResource(
                        R.string.sleep_stage_tip, names.getValue(it.state), clock.format(Instant.ofEpochSecond(it.start)), clock.format(Instant.ofEpochSecond(it.end)),
                        lengthOf(clockMinutes(it.start, it.end)),
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
            center = { i -> parts[i].let { (at(it.start) + at(it.end)) / 2 } },
            slotAt = { f -> parts.indexOfLast { at(it.start) <= f } },
        ) { picked ->
            Canvas(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(6.dp))) {
                val gap = 2.dp.toPx()
                parts.forEachIndexed { i, part ->
                    val from = size.width * at(part.start)
                    val to = size.width * at(part.end)
                    drawRect(colorOf(part.state).dimmedUnless(i == picked, picked != null), Offset(from, 0f), Size(to - from, size.height))
                }
                // The time awake last, with room around it: a minute is a hair's breadth here.
                parts.forEachIndexed { i, part ->
                    if (part.state != State.AWAKE) return@forEachIndexed
                    val from = size.width * at(part.start)
                    val wide = (size.width * at(part.end) - from).coerceAtLeast(gap)
                    drawRect(c.surfaceContainer, Offset(from - gap / 2, 0f), Size(wide + gap, size.height))
                    drawRect(c.energy.dimmedUnless(i == picked, picked != null), Offset(from, 0f), Size(wide, size.height))
                }
            }
        }
        TimeAxis(night.lay, night.up, zone, clock, Modifier.fillMaxWidth())
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        State.entries.filter { state -> parts.any { it.state == state } }.forEach { LegendItem(colorOf(it), names.getValue(it)) }
    }
}
