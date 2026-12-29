package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.ActiveDay
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.StandingDay
import club.touchtech.openmemeband.protocol.activity.StandingDay.Hour
import club.touchtech.openmemeband.protocol.activity.Usual
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.SealedTitle

/**
 * A day's hours on one's feet: how many, which, and how many are [usual]. [count] is the newest the band said and
 * [synced] what it had at the last sync, whose hours are [day], null when nobody knows which they were.
 */
@Composable
internal fun StandingCard(count: Int, synced: Int?, day: StandingDay?, usual: Usual?, goal: Int) {
    val c = Omb.colors
    val clock = rememberClock()
    val waiting = count - (day?.standing ?: synced ?: 0)
    val hours = if (waiting > 0) day?.behind() else day
    DetailCard {
        SealedTitle(hours?.quality) { Text(stringResource(R.string.prof_standing), style = Omb.text.cardTitle, color = c.text) }
        Column {
            // The goal isn't a total: past it, "18 of 12 h" reads as a mistake.
            if (count > goal) {
                FigureOf(stringResource(R.string.trends_hours, count), stringResource(R.string.today_goal_value, stringResource(R.string.trends_hours, goal)), c.text, Omb.text.figureXL)
            } else {
                FigureOf(count.toString(), stringResource(R.string.today_of_hours, goal), c.text, Omb.text.figureXL)
            }
            if (usual != null) Text(stringResource(usual.of.usualText, usual.value), style = Omb.text.note, color = c.textSecondary)
        }
        if (hours != null) StandingStrip(hours, clock)
        hours?.longestStill?.let {
            Text(stringResource(R.string.stand_longest, clock.hour(it.first), clock.hour((it.last + 1) % 24)), style = Omb.text.body, color = c.text)
        }
        val note = when {
            hours == null -> stringResource(if (waiting > 0 || synced == null) R.string.stand_waiting_all else R.string.stand_count_only)
            waiting > 0 -> counted(R.plurals.stand_waiting, waiting)
            else -> null
        }
        if (note != null) Text(note, style = Omb.text.rowSub, color = c.textSecondary)
        Explain(
            *listOfNotNull(
                stringResource(R.string.stand_how_mark),
                if (hours != null) stringResource(R.string.stand_how_hours) else null,
                if (usual != null) stringResource(R.string.stand_how_usual) else null,
                if (usual?.of != null) stringResource(R.string.stand_how_kinds) else null,
            ).toTypedArray(),
        )
    }
}

private val DayKind?.usualText: Int
    get() = when (this) {
        null -> R.string.stand_usual
        DayKind.WORK -> R.string.stand_usual_work
        DayKind.OFF -> R.string.stand_usual_off
    }

/** The 24 hours: a full bar for one with its mark, a low one for a waking hour without, the sleep shaded behind. */
@Composable
private fun StandingStrip(day: StandingDay, clock: Clock) {
    val c = Omb.colors
    val still = c.textSecondary.copy(alpha = 0.5f)
    val asleep = c.sleep.copy(alpha = 0.22f)
    ChartWithAxis(c.textSecondary) {
        Box {
            day.runs(Hour.ASLEEP).forEach { SpanBehind(it.first * 3600, (it.last + 1) * 3600, asleep, STRIP) }
            val bars = day.hours.map {
                when (it) {
                    Hour.STANDING -> Bar(1f, c.move)
                    Hour.STILL -> Bar(0.2f, still)
                    Hour.AHEAD -> Bar(null, c.textSecondary.copy(alpha = 0.2f))
                    Hour.ASLEEP, Hour.UNKNOWN -> Bar(null, Color.Transparent)
                }
            }
            Bars(bars, STRIP, stringResource(R.string.stand_chart)) { h -> day.hours[h].word()?.let { hourTip(clock, h, stringResource(it)) } }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (Hour.STANDING in day.hours) LegendItem(c.move, stringResource(R.string.stand_key_standing))
        if (Hour.STILL in day.hours) LegendItem(still, stringResource(R.string.stand_key_still))
        if (Hour.ASLEEP in day.hours) LegendItem(asleep, stringResource(R.string.stand_key_asleep))
    }
}

private val STRIP = 36.dp

/** What a touched hour says; one still to come says nothing. */
private fun Hour.word(): Int? = when (this) {
    Hour.STANDING -> R.string.stand_standing
    Hour.STILL -> R.string.stand_still
    Hour.ASLEEP -> R.string.stand_asleep
    Hour.UNKNOWN -> R.string.stand_unknown
    Hour.AHEAD -> null
}

/** At what hours of the day one is usually on one's feet, over a week or a month. Nothing with too few days to say. */
internal fun LazyListScope.standingPeriod(x: PeriodContext) {
    val count: (PeriodDay) -> Int? = { d -> d.standingHours?.takeIf { (d.standing?.measured ?: 0) >= ActiveDay.WHOLE_DAY_HOURS } }
    val days = x.past.filter { count(it) != null }
    val quality = MetricQuality.ofDays(days.size, x.daysDue { count(it) != null }, StandingDay.MIN_DAYS)
    if (!quality.usable) return
    item(key = "standing") {
        val c = Omb.colors
        val clock = rememberClock()
        val shares = StandingDay.byHour(days.mapNotNull { it.standing })
        DetailCard {
            SealedTitle(quality) { Text(stringResource(R.string.prof_standing), style = Omb.text.cardTitle, color = c.text) }
            Column {
                FigureOf((x.dailyAverage(count) ?: 0).toString(), stringResource(R.string.stand_a_day), c.text, Omb.text.figureXL)
                // The figure says it is of a day; an average without today says that too.
                val label = x.averageLabel(count)
                if (label != R.string.today_avg_a_day) Text(stringResource(label), style = Omb.text.note, color = c.textSecondary)
            }
            val bars = shares.map {
                when {
                    it.known == 0 -> Bar(null, Color.Transparent)
                    it.stood == 0 -> Bar(null, c.move.copy(alpha = 0.3f))
                    else -> Bar(it.stood / it.known.toFloat(), c.move)
                }
            }
            ChartWithAxis(c.textSecondary) {
                Bars(bars, 72.dp, stringResource(R.string.stand_by_hour)) { h ->
                    shares[h].takeIf { it.known > 0 }?.let { hourTip(clock, h, stringResource(R.string.stand_share, it.stood, counted(R.plurals.count_days, it.known))) }
                }
            }
            Text(stringResource(R.string.stand_full_bar), style = Omb.text.note, color = c.textSecondary)
            StandingDay.rareStretch(shares)?.let {
                Text(stringResource(R.string.stand_rare, clock.hour(it.first), clock.hour((it.last + 1) % 24)), style = Omb.text.body, color = c.text)
            }
            Explain(stringResource(R.string.stand_how_mark), stringResource(R.string.stand_how_share), stringResource(R.string.stand_how_average))
        }
    }
}
