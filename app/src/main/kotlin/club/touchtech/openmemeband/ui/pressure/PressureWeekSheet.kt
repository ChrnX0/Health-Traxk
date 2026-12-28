package club.touchtech.openmemeband.ui.pressure

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.HomePressure.Part
import club.touchtech.openmemeband.protocol.activity.PressureWeek
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.NoticeAccess
import club.touchtech.openmemeband.ui.alerts.TimePickerDialog
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.AdaptiveFields
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OptionPill
import club.touchtech.openmemeband.ui.components.Options
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidWhenChanged
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * How a week of measurements is to go: its days, the hours of its measurements and whether the app reminds. It changes the one [under] way, or ends it.
 * Without one it begins another by [now], with the hours and the reminder of the one [before] it, if there was any.
 */
@Composable
internal fun WeekSheet(under: WeekSoFar?, before: Week?, now: LocalDateTime, notices: NoticeAccess, onKeep: (Week?) -> Unit, onDismiss: () -> Unit) = OmbSheet(onDismiss) {
    val like = under?.week ?: before
    var days by rememberSaveable { mutableIntStateOf(under?.week?.plan?.days ?: DAYS) }
    var morning by rememberSaveable { mutableStateOf(like?.plan?.morning ?: LocalTime.of(7, 0)) }
    var evening by rememberSaveable { mutableStateOf(like?.plan?.evening ?: LocalTime.of(20, 0)) }
    var reminds by rememberSaveable { mutableStateOf(like?.reminds ?: true) }
    var picking by rememberSaveable { mutableStateOf<Part?>(null) }
    var ending by rememberSaveable { mutableStateOf(false) }
    val from = under?.week?.plan?.from ?: PressureWeek.firstDay(now)
    // One under way can't be over before today, and one that got more days keeps them.
    val lengths = PressureWeek.LENGTHS.let { usual ->
        if (under == null) usual else maxOf(usual.first, under.progress.number ?: 1)..maxOf(usual.last, under.week.plan.days)
    }

    Text(stringResource(if (under == null) R.string.bp_week else R.string.bp_week_change_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.bp_week_days), style = Omb.text.rowTitle, color = Omb.colors.text)
        Options { for (n in lengths) OptionPill(counted(R.plurals.count_days, n), days == n) { days = n } }
    }
    val clock = timeFormat()
    val fits = PressureWeek.fits(Part.MORNING, morning) && PressureWeek.fits(Part.EVENING, evening)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val hours = listOf(morning, evening).map { it.format(clock) }
        AdaptiveFields(
            hours, Omb.text.rowTitle.copy(fontSize = 16.sp), gap = 8.dp, inset = 62.dp,
            { PickerField(stringResource(R.string.bp_morning), hours[0], R.drawable.ic_schedule, { picking = Part.MORNING }, it) },
            { PickerField(stringResource(R.string.bp_evening), hours[1], R.drawable.ic_schedule, { picking = Part.EVENING }, it) },
        )
        val parts = listOf(HomePressure.DAY_STARTS, HomePressure.MORNING_ENDS, HomePressure.EVENING_STARTS).map { it.format(clock) }
        BodyNote(stringResource(R.string.bp_week_hours, *parts.toTypedArray()), Modifier.saidWhenChanged(), error = !fits)
    }
    RowGroup {
        row { SwitchListRow(stringResource(R.string.bp_week_remind), stringResource(R.string.bp_week_remind_sub), reminds) { reminds = it } }
        if (reminds && !notices.given) row { HintRow(stringResource(R.string.rest_tell_band_only), stringResource(R.string.alerts_allow)) { notices.ask(true) } }
    }
    if (under == null) BodyNote(stringResource(if (from == now.toLocalDate()) R.string.bp_week_today else R.string.bp_week_tomorrow))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(
            stringResource(if (under == null) R.string.bp_week_begin else R.string.bp_week_save),
            { onKeep(Week(Plan(from, days, morning, evening), reminds)) },
            Modifier.fillMaxWidth(), large = true, enabled = fits,
        )
        if (under != null) PillButton(stringResource(R.string.bp_week_end), { ending = true }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
    }
    picking?.let { part ->
        TimePickerDialog(
            (if (part == Part.MORNING) morning else evening).toSecondOfDay() / 60,
            onPick = {
                val at = LocalTime.of(it / 60, it % 60)
                if (part == Part.MORNING) morning = at else evening = at
                picking = null
            },
            onDismiss = { picking = null },
        )
    }
    if (ending) {
        ConfirmDialog(stringResource(R.string.bp_week_end_question), stringResource(R.string.bp_week_close), onConfirm = { onKeep(null) }, onDismiss = { ending = false })
    }
}

/** How many are offered first: between the fewest that the guidelines take and the most they ask for. */
private const val DAYS = 5
