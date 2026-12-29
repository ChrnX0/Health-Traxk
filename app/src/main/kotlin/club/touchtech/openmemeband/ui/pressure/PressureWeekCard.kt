package club.touchtech.openmemeband.ui.pressure

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.protocol.activity.PressureWeek
import club.touchtech.openmemeband.ui.alerts.NoticeAccess
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.TextWithAction
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.datePattern
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.weekdayLetter
import club.touchtech.openmemeband.ui.trends.uiLocale
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** The week of measurements that goes on, or has just ended, and how far it is by now. */
internal class WeekSoFar(val week: Week, val progress: PressureWeek.Progress)

/** Why one would measure for a week, before there is any. */
@Composable
internal fun WeekOffer(onBegin: () -> Unit) = SettingsCard(stringResource(R.string.bp_week)) {
    BodyNote(stringResource(R.string.bp_week_why))
    PillButton(stringResource(R.string.bp_week_begin), onBegin, style = PillStyle.TONAL)
}

/** What the card of a week can lead to: its sheet for a change or for [another] one, the page of the monitor, or what becomes of the week. */
internal class WeekSteps(val change: () -> Unit, val another: () -> Unit, val monitor: () -> Unit, val keep: (Week?) -> Unit)

/** Whether the own monitor is read by itself, can be read, has to be paired first or, where another app brings the readings, isn't needed. */
internal enum class Monitor { ALONE, READ, PAIR, NOT_NEEDED }

/** The week under way: what to measure now or next, and what there is of each day. At its end, whether that is enough. */
@Composable
internal fun WeekCard(so: WeekSoFar, now: LocalDateTime, monitor: Monitor, notices: NoticeAccess, steps: WeekSteps) = SettingsCard(null) {
    val plan = so.week.plan
    val progress = so.progress
    val number = progress.number
    CardHeader(
        stringResource(R.string.bp_week),
        when {
            progress.over -> dateRange(plan.from, plan.to)
            number == null -> stringResource(R.string.bp_week_begins, dayName(plan.from, inside = true))
            else -> stringResource(R.string.bp_week_number, number, plan.days)
        },
    )
    if (!progress.over) ToMeasure(progress, now)
    WeekGrid(progress.days, number?.let { progress.days[it - 1].day })
    if (progress.over) {
        Ended(so, steps)
        return@SettingsCard
    }
    if (so.week.reminds && !notices.given) {
        TextWithAction(action = { PillButton(stringResource(R.string.alerts_allow), { notices.ask(true) }, style = PillStyle.TONAL) }) {
            TextWithIcon(R.drawable.ic_error, Omb.colors.textSecondary, stringResource(R.string.rest_tell_band_only), Omb.text.rowSub, Omb.colors.textSecondary)
        }
    }
    if (monitor == Monitor.ALONE) BodyNote(stringResource(R.string.bp_week_alone))
    Steps {
        when (monitor) {
            // Still there: a reading by hand is what is left when the monitor didn't call.
            Monitor.ALONE -> PillButton(stringResource(R.string.bp_week_read), steps.monitor, style = PillStyle.TONAL)
            Monitor.READ -> PillButton(stringResource(R.string.bp_week_read), steps.monitor, icon = R.drawable.ic_sync)
            Monitor.PAIR -> PillButton(stringResource(R.string.bp_week_pair), steps.monitor)
            Monitor.NOT_NEEDED -> {}
        }
        PillButton(stringResource(R.string.bp_week_change), steps.change, style = PillStyle.TONAL)
    }
}

/** Once the hour of a turn has come, or its first measurement is there, what it still takes. Until then the day and the hour of the next one. */
@Composable
private fun ToMeasure(progress: PressureWeek.Progress, now: LocalDateTime) {
    val due = progress.due
    if (due != null && (due.left < PressureWeek.EACH || due.turn.at <= now)) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val says = if (due.left == PressureWeek.EACH) stringResource(R.string.bp_week_now) else counted(R.plurals.bp_week_now_left, due.left)
            Text(says, style = Omb.text.rowTitle, color = Omb.colors.text)
            BodyNote(stringResource(R.string.bp_week_remind_how))
        }
        return
    }
    val next = (due?.turn ?: progress.next)?.at ?: return
    BothEnds(
        Modifier.saidAsOne(),
        start = { Text(stringResource(R.string.bp_week_next), style = Omb.text.body, color = Omb.colors.text) },
        end = { Text(whenText(next.atZone(currentZone()).toEpochSecond()), style = Omb.text.rowTitle, color = Omb.colors.text) },
    )
}

/** What there is to do with a week that is over. */
@Composable
private fun Ended(so: WeekSoFar, steps: WeekSteps) {
    val more = so.progress.more
    val says = when {
        so.progress.enough -> R.string.bp_week_enough
        more != null -> R.string.bp_week_missing
        else -> R.string.bp_week_too_late
    }
    BodyNote(stringResource(says))
    Steps {
        when {
            so.progress.enough -> PillButton(stringResource(R.string.bp_week_done), { steps.keep(null) }, style = PillStyle.TONAL)
            more != null -> PillButton(counted(R.plurals.bp_week_more, more.days), { steps.keep(so.week.copy(plan = more.plan)) })
            else -> PillButton(stringResource(R.string.bp_week_another), steps.another)
        }
        if (!so.progress.enough) PillButton(stringResource(R.string.bp_week_close), { steps.keep(null) }, style = PillStyle.TONAL)
    }
}

@Composable
private fun Steps(buttons: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }

/** As a pill box: a column for each day, the morning over the evening, and in both a dot for each of the three measurements, filled once it is there. */
@Composable
private fun WeekGrid(days: List<PressureWeek.Day>, today: LocalDate?) {
    val c = Omb.colors
    val locale = uiLocale()
    val whole = remember(locale) { DateTimeFormatter.ofPattern(datePattern(locale, "EEEEdMMMM"), locale) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.padding(end = 6.dp, bottom = AROUND)) {
            for (icon in listOf(R.drawable.ic_sunny, R.drawable.ic_bedtime)) {
                Box(Modifier.height(LINE), contentAlignment = Alignment.Center) { Icon(painterResource(icon), null, Modifier.size(18.dp), tint = c.textSecondary) }
            }
        }
        for (day in days) {
            val morning = day.morning.coerceAtMost(PressureWeek.EACH)
            val evening = day.evening.coerceAtMost(PressureWeek.EACH)
            val said = stringResource(R.string.bp_week_day, whole.format(day.day), morning, evening, PressureWeek.EACH)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Column(
                    Modifier
                        .width(46.dp)
                        .then(if (day.day == today) Modifier.background(c.tonal, OmbShapes.inner) else Modifier)
                        .clearAndSetSemantics { contentDescription = said }
                        .padding(vertical = AROUND),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(weekdayLetter(day.day), style = Omb.text.meta, color = c.textSecondary)
                    Text(day.day.dayOfMonth.toString(), style = Omb.text.rowSub.copy(fontWeight = Omb.text.rowTitle.fontWeight), color = c.text)
                    Dots(morning)
                    Dots(evening)
                }
            }
        }
    }
}

@Composable
private fun Dots(filled: Int) = Row(Modifier.height(LINE), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
    val hue = Omb.colors.heart
    repeat(PressureWeek.EACH) {
        Box(Modifier.size(7.dp).then(if (it < filled) Modifier.background(hue, CircleShape) else Modifier.border(1.dp, hue, CircleShape)))
    }
}

/** How tall the line of a morning or an evening is, for its dots to stand beside their icon. */
private val LINE = 20.dp

/** What the ground of the day under way has over its letter and under its dots. */
private val AROUND = 6.dp
