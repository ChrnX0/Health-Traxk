package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightMoves
import club.touchtech.openmemeband.health.anHour
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MotionBar
import club.touchtech.openmemeband.protocol.activity.MotionStretch
import club.touchtech.openmemeband.protocol.activity.clockMinutes
import club.touchtech.openmemeband.protocol.activity.motionBars
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.min
import kotlin.math.roundToInt

/** Seconds of movement that fill a bar of five minutes. This app's choice: turning over takes a few, and being up takes them all. */
private const val FULL_S = 30

/** How often the arm moved in the night beside what is usual, for how long in all, and the longest time it was still. [lane] says whether [MotionLane] is on the page too. */
@Composable
internal fun NightMotionCard(found: NightMoves, lane: Boolean, zone: ZoneId) {
    val c = Omb.colors
    val clock = timeFormat().withZone(zone)
    val usual = found.usual
    DetailCard {
        SealedTitle(R.drawable.ic_vibration, stringResource(R.string.move_title), c.sleep, found.quality)
        Column(Modifier.saidAsOne()) {
            Text(timesAnHour(found.night.anHour), style = Omb.text.figureL, color = c.text)
            WholeText(
                when (found.position) {
                    null -> stringResource(R.string.low_learning, PersonalRange.MIN_NIGHTS)
                    PersonalRange.Position.WITHIN -> stringResource(R.string.move_within, usual!!.first, usual.last)
                    PersonalRange.Position.ABOVE -> stringResource(R.string.move_above, usual!!.first, usual.last)
                    PersonalRange.Position.BELOW -> stringResource(R.string.move_below, usual!!.first, usual.last)
                },
                style = noteStyle(), color = c.textSecondary,
            )
        }
        NightDots(found.recent, usual?.let { it.first.toDouble()..it.last.toDouble() }, c.sleep, R.string.move_dots)
        val total = stringResource(R.string.move_total, lengthOf(minutes(found.night.moving)))
        val still = found.stillest?.let {
            stringResource(R.string.move_still, lengthOf(clockMinutes(it.start, it.end)), clock.format(Instant.ofEpochSecond(it.start)), clock.format(Instant.ofEpochSecond(it.end)))
        } ?: stringResource(R.string.move_still_length, lengthOf(minutes(found.night.longestStill)))
        Text("$total $still", style = Omb.text.body, color = c.text)
        Explain(
            *listOfNotNull(
                stringResource(R.string.move_how),
                if (lane) stringResource(R.string.move_how_lane) else null,
                stringResource(R.string.move_how_seal),
                if (usual != null) stringResource(R.string.truth_breathing_how_usual) else null,
                stringResource(R.string.move_how_limits),
            ).toTypedArray(),
        )
    }
}

/**
 * When the arm moved, in a lane like those of the sleep stages above it: a bar for each five minutes of the clock, as tall as its seconds of
 * movement. Where the band recorded only stillness there is the ground line, and where it recorded nothing there is nothing.
 */
@Composable
internal fun MotionLane(stretches: List<MotionStretch>, session: HealthStore.Sleep, clock: DateTimeFormatter) {
    val bars = remember(stretches, session.start, session.end) { motionBars(stretches, session.start, session.end) }
    if (bars.none { it.moving != null }) return
    val c = Omb.colors
    val span = (session.end - session.start).toFloat()
    fun at(time: Long) = (time - session.start) / span
    val height = stageLaneHeight()
    val ground = c.textSecondary.copy(alpha = 0.3f)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.width(stageLaneWidth()).height(height), contentAlignment = Alignment.CenterStart) {
            Text(stringResource(R.string.move_lane), style = Omb.text.meta, color = c.textSecondary, maxLines = 1, softWrap = false)
        }
        ChartScrub(
            slots = bars.size,
            name = stringResource(R.string.move_chart),
            tip = { i -> bars.getOrNull(i)?.let { told(it, clock) } },
            modifier = Modifier.weight(1f),
            center = { i -> bars[i].let { (at(it.start) + at(it.end)) / 2 } },
            slotAt = { f -> bars.indexOfLast { at(it.start) <= f } },
            lead = stageLaneStart(),
        ) { picked ->
            Canvas(Modifier.fillMaxWidth().height(height)) {
                val unit = size.height / 26
                bars.forEachIndexed { i, bar ->
                    val moving = bar.moving ?: return@forEachIndexed
                    val from = size.width * at(bar.start)
                    val wide = size.width * at(bar.end) - from
                    drawRect(ground.dimmedUnless(i == picked, picked != null), Offset(from, 23 * unit), Size(wide, unit))
                    if (moving == 0) return@forEachIndexed
                    val tall = maxOf(3 * unit, 20 * unit * min(moving, FULL_S) / FULL_S)
                    drawRect(c.textSecondary.dimmedUnless(i == picked, picked != null), Offset(from, 23 * unit - tall), Size(wide - min(1.dp.toPx(), wide * 0.3f), tall))
                }
            }
        }
    }
}

@Composable
private fun told(bar: MotionBar, clock: DateTimeFormatter): String {
    val from = clock.format(Instant.ofEpochSecond(bar.start))
    val to = clock.format(Instant.ofEpochSecond(bar.end))
    val moving = bar.moving
    if (moving == null || moving == 0) {
        val what = stringResource(if (moving == null) R.string.move_unrecorded else R.string.move_none)
        return stringResource(R.string.sleep_stage_tip, what, from, to, lengthOf(clockMinutes(bar.start, bar.end)))
    }
    return stringResource(R.string.move_bar, stringResource(R.string.move_moved, if (moving < 60) stringResource(R.string.move_seconds, moving) else hm(minutes(moving))), from, to)
}

/** The nearest whole minute to [seconds] added up over a night, which no clock on the screen can contradict. */
private fun minutes(seconds: Int) = (seconds / 60.0).roundToInt()

@Composable
internal fun timesAnHour(times: Int) = if (times == 0) stringResource(R.string.move_under_one) else counted(R.plurals.move_an_hour, times)

/** How often the arm moved on each night of a week or a month. Nothing with too few nights. */
internal fun LazyListScope.motionPeriod(data: SleepPeriodData, today: LocalDate, selected: LocalDate?, onOpenDay: (LocalDate) -> Unit) {
    val nights = data.past.count { it.moves != null }
    val quality = MetricQuality.ofDays(nights, data.nightsDue(today), MIN_PERIOD_NIGHTS)
    val average = data.average { it.moves }
    if (!quality.usable || average == null) return
    item(key = "motion") {
        val c = Omb.colors
        DetailCard {
            SealedTitle(R.drawable.ic_vibration, stringResource(R.string.move_title), c.sleep, quality)
            Column(Modifier.saidAsOne()) {
                Text(timesAnHour(average), style = Omb.text.figureL, color = c.text)
                Text(stringResource(R.string.move_average, counted(R.plurals.count_nights, nights)), style = noteStyle(), color = c.textSecondary)
            }
            NightBars(
                data, { it.moves }, { c.sleep }, line = average, height = 96.dp,
                today = today, selected = selected, description = stringResource(R.string.move_nights), onOpenDay = onOpenDay, say = { timesAnHour(it) },
            )
            LegendItem(c.textSecondary.copy(alpha = 0.7f), stringResource(R.string.h_average), line = true)
            Explain(stringResource(R.string.move_how), stringResource(R.string.move_how_limits))
        }
    }
}
