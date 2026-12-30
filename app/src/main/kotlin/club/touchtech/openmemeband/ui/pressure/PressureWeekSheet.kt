package club.touchtech.openmemeband.ui.pressure

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Labelled
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WayOut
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

    SheetHead(stringResource(if (under == null) R.string.bp_week else R.string.bp_week_change_title))
    Labelled(stringResource(R.string.bp_week_days)) { ChoicePills(lengths.map { it to counted(R.plurals.count_days, it) }, days) { days = it } }
    val clock = timeFormat()
    val fits = PressureWeek.fits(Part.MORNING, morning) && PressureWeek.fits(Part.EVENING, evening)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val hours = listOf(morning, evening).map { it.format(clock) }
        AdaptiveFields(
            hours, Omb.text.rowTitle, gap = 8.dp, inset = 62.dp, labels = listOf(stringResource(R.string.bp_morning), stringResource(R.string.bp_evening)),
            first = { PickerField(stringResource(R.string.bp_morning), hours[0], R.drawable.ic_schedule, { picking = Part.MORNING }, it) },
            second = { PickerField(stringResource(R.string.bp_evening), hours[1], R.drawable.ic_schedule, { picking = Part.EVENING }, it) },
        )
        val parts = listOf(HomePressure.DAY_STARTS, HomePressure.MORNING_ENDS, HomePressure.EVENING_STARTS).map { it.format(clock) }
        BodyNote(stringResource(R.string.bp_week_hours, *parts.toTypedArray()), Modifier.saidWhenChanged(), error = !fits)
    }
    RowGroup {
        row { SwitchListRow(stringResource(R.string.bp_week_remind), stringResource(R.string.bp_week_remind_sub), reminds) { reminds = it } }
        if (reminds && !notices.given) row { HintRow(stringResource(R.string.rest_tell_band_only), stringResource(R.string.alerts_allow)) { notices.ask(true) } }
    }
    if (under == null) BodyNote(stringResource(if (from == now.toLocalDate()) R.string.bp_week_today else R.string.bp_week_tomorrow))
    SheetFoot(
        stringResource(if (under == null) R.string.bp_week_begin else R.string.bp_week_save), { onKeep(Week(Plan(from, days, morning, evening), reminds)) }, enabled = fits,
    ) {
        if (under != null) WayOut(stringResource(R.string.bp_week_end)) { ending = true }
        Cancel(onDismiss)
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
