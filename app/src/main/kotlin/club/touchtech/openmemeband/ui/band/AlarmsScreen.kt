package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.DaysOffFeed
import club.touchtech.openmemeband.health.DaysOffStore
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.HolidayYear
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbSwitch
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

@Composable
fun AlarmsScreen(vm: AlarmsViewModel = viewModel(), setup: SetupViewModel = viewModel(), off: DaysOffViewModel = viewModel(), phone: PhoneAlarmViewModel = viewModel()) {
    val navigator = nav
    val book by vm.book.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val setupState by setup.state.collectAsStateWithLifecycle()
    val refused by vm.readRefused.collectAsStateWithLifecycle()
    val daysOff by vm.daysOff.collectAsStateWithLifecycle()
    val daysOffState by off.state.collectAsStateWithLifecycle()
    val daysOffProven by off.proven.collectAsStateWithLifecycle()
    val settings by phone.settings.collectAsStateWithLifecycle()
    val (phase, retry) = rememberListPhase(link, setupState.isReady, book != null, refused)
    val connect = rememberConnectAction(setup)
    var editing by rememberSaveable { mutableStateOf<BandAlarm?>(null) }
    var pickingNewTime by rememberSaveable { mutableStateOf(false) }
    CollectBandMessages(vm.messages)
    ReadWhileOpen(phase == ListPhase.READY) { vm.readAgain() }

    val current = book
    val max = current?.max ?: 0
    val full = current != null && max > 0 && current.alarms.size >= max

    Box(Modifier.fillMaxSize()) {
        PushedScreen(
            title = stringResource(R.string.band_alarms),
            onBack = { navigator.back() },
            actions = { if (current != null && max > 0) CapacityChip(stringResource(R.string.band_capacity, current.alarms.size, max)) },
        ) {
            if (phase != ListPhase.READY || current == null) {
                item {
                    ListStateCard(stringResource(R.string.alarms_title), phase, onConnect = connect) {
                        vm.refresh()
                        retry()
                    }
                }
            } else {
                if (current.alarms.isEmpty()) item { Footnote(stringResource(R.string.alarms_none)) }
                items(current.alarms) { alarm ->
                    AlarmCard(alarm, daysOff, onEdit = { editing = alarm }, onToggle = { vm.setEnabled(alarm, it) })
                }
                if (full) item { Footnote(stringResource(R.string.band_full, max)) }
            }
            // Also out of the band's reach: both are kept here.
            item {
                RowGroup {
                    if (daysOffState != DaysOffFeed.State.NOT_OFFERED) {
                        row { NavRow(stringResource(R.string.daysoff_title), daysOffStatus(off), R.drawable.ic_calendar_today) { navigator.push(Route.DaysOff) } }
                    }
                    row {
                        val on = stringResource(if (settings.phoneAlarm) R.string.control_on else R.string.settings_off)
                        NavRow(stringResource(R.string.phonealarm_title), on, R.drawable.ic_alarm) { navigator.push(Route.PhoneAlarm) }
                    }
                }
            }
            if (phase == ListPhase.READY) item { Spacer(Modifier.height(72.dp)) }
        }
        if (phase == ListPhase.READY) {
            ExtendedFab(
                stringResource(R.string.band_new_alarm),
                R.drawable.ic_add,
                onClick = { if (full) vm.full(max) else pickingNewTime = true },
                modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.navigationBars).padding(end = 16.dp, bottom = 24.dp),
                dimmed = full,
            )
        }
    }

    // A new alarm starts with the time picker; the sheet with repeat and smart wake follows.
    if (pickingNewTime) {
        OmbTimePickerDialog(
            hour = NEW_ALARM_HOUR,
            minute = 0,
            onPick = { h, m ->
                pickingNewTime = false
                editing = BandAlarm(null, h, m, AlarmRepeat.ONCE, 0, enabled = true, smart = false)
            },
            onDismiss = { pickingNewTime = false },
        )
    }

    editing?.let { alarm ->
        // Keyed by the alarm, so the sheet always starts from the alarm that was tapped.
        key(alarm) {
            AlarmEditorSheet(
                alarm = alarm,
                byDaysOff = current?.calendar == true,
                proven = daysOffProven,
                onSeeDaysOff = { navigator.push(Route.DaysOff) },
                onSave = {
                    vm.saveOwn(it)
                    editing = null
                },
                onDelete = {
                    vm.delete(alarm)
                    editing = null
                },
                onDismiss = { editing = null },
            )
        }
    }
}

/** The hour the time picker opens on for a new alarm. */
private const val NEW_ALARM_HOUR = 7

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmCard(alarm: BandAlarm, daysOff: List<HolidayYear>, onEdit: () -> Unit, onToggle: (Boolean) -> Unit) {
    val c = Omb.colors
    val on = alarm.enabled
    val fg = if (on) c.onPrimaryContainer else c.textSecondary
    val clock = clockText(alarm.hour, alarm.minute, is24Hour(), locale())
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(if (on) c.primaryContainer else c.surfaceContainer)
            .clickable(onClick = onEdit)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(clock.time, style = BandType.alarmTime, color = fg)
                if (clock.amPm != null) Text(" " + clock.amPm, style = Omb.text.figureM, color = fg, modifier = Modifier.padding(bottom = 4.dp))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                alarmRepeatText(alarm)?.let { Text(it, style = Omb.text.chip.copy(fontWeight = Omb.text.meta.fontWeight), color = fg) }
                if (alarm.smart) IconChip(stringResource(R.string.alarms_smart), R.drawable.ic_bedtime, c.surface, c.onPrimaryContainer)
                if (alarm.repeat == AlarmRepeat.OTHER) IconChip(stringResource(R.string.alarms_other), null, c.sunContainer, c.onSunContainer)
                // Such an alarm goes by a list of days, and the band has none.
                if (on && alarm.goesByDaysOff && daysOff.all { it.off.isEmpty() }) {
                    val told = if (alarm.repeat == AlarmRepeat.WORKDAYS) R.string.daysoff_rings_on_holidays else R.string.daysoff_quiet_on_holidays
                    IconChip(stringResource(told), null, c.sunContainer, c.onSunContainer)
                }
            }
            if (alarm.goesByDaysOff) {
                alarm.nextRing(daysOff, rememberNow().toLocalDateTime())?.let {
                    Text(stringResource(R.string.daysoff_next_ring, shortDate(it.toLocalDate())), style = Omb.text.rowSub, color = fg)
                }
            }
        }
        OmbSwitch(clock.time + clock.amPm?.let { " $it" }.orEmpty(), on, onToggle)
    }
}

private val BandAlarm.goesByDaysOff: Boolean get() = repeat == AlarmRepeat.WORKDAYS || repeat == AlarmRepeat.DAYS_OFF

// ------------------------------------------------------------------ Editor

/** The days of the week the user has off, as a day mask. */
@Composable
private fun freeDays(): Int {
    val context = LocalContext.current
    val changed by WorkWeekStore.changes.collectAsStateWithLifecycle()
    return remember(changed) { WorkWeekStore.free(context).sumOf { it.bit() } }
}

/** Whether the user keeps their days off from the band, which then goes by its plain week. */
@Composable
private fun daysOffDeclined(): Boolean {
    val context = LocalContext.current
    val changed by DaysOffStore.changes.collectAsStateWithLifecycle()
    return remember(changed) { DaysOffStore.declined(context) }
}

/**
 * The alarm editor. Its fields start from [alarm] as the band has it; the time is changed with the
 * system-style time picker. An existing alarm can only be saved once something differs from it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlarmEditorSheet(
    alarm: BandAlarm,
    /** Whether the band has alarms that go by a list of days off. */
    byDaysOff: Boolean,
    /** Whether it has ever taken such a list. */
    proven: Boolean,
    onSeeDaysOff: () -> Unit,
    onSave: (BandAlarm) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val is24 = is24Hour()
    val loc = locale()
    var hour by rememberSaveable(alarm) { mutableIntStateOf(alarm.hour.coerceIn(0, 23)) }
    var minute by rememberSaveable(alarm) { mutableIntStateOf(alarm.minute.coerceIn(0, 59)) }
    var repeat by rememberSaveable(alarm) { mutableStateOf(alarm.repeat) }
    var mask by rememberSaveable(alarm) { mutableIntStateOf(alarm.dayMask) }
    var smart by rememberSaveable(alarm) { mutableStateOf(alarm.smart) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val declined = daysOffDeclined()
    val free = if (declined) ALL_DAYS xor WEEKDAYS else freeDays()
    val days = when (repeat) {
        AlarmRepeat.WORKDAYS -> ALL_DAYS xor free
        AlarmRepeat.DAYS_OFF -> free
        else -> mask
    }

    fun pick(mode: AlarmRepeat) {
        mask = when (mode) {
            AlarmRepeat.DAILY -> ALL_DAYS
            AlarmRepeat.MON_TO_FRI -> WEEKDAYS
            AlarmRepeat.ONCE -> 0
            else -> days
        }
        repeat = mode
    }

    fun toggle(bit: Int) {
        mask = days xor bit
        repeat = when (mask) {
            0 -> AlarmRepeat.ONCE
            ALL_DAYS -> AlarmRepeat.DAILY
            WEEKDAYS -> AlarmRepeat.MON_TO_FRI
            else -> AlarmRepeat.CUSTOM
        }
    }

    // The alarm as the sheet has it now. One that was off stays off: only its switch turns it on.
    val draft = alarm.copy(
        hour = hour,
        minute = minute,
        repeat = repeat,
        rawRepeat = alarm.rawRepeat, // only used for OTHER
        days = when (repeat) {
            AlarmRepeat.OTHER -> alarm.days
            AlarmRepeat.CUSTOM -> mask
            else -> 0
        },
        smart = smart,
    )
    // What the band has, in the same form: a custom alarm's days masked the way the sheet shows them.
    val asSaved = alarm.copy(
        hour = alarm.hour.coerceIn(0, 23),
        minute = alarm.minute.coerceIn(0, 59),
        days = when (alarm.repeat) {
            AlarmRepeat.OTHER -> alarm.days
            AlarmRepeat.CUSTOM -> alarm.dayMask
            else -> 0
        },
    )
    val changed = alarm.id == null || draft != asSaved
    val valid = repeat != AlarmRepeat.CUSTOM || mask != 0

    OmbSheet(onDismiss) {
        Text(stringResource(if (alarm.id == null) R.string.alarms_new else R.string.alarms_edit), style = BandType.sheetTitle, color = Omb.colors.text)
        val clock = clockText(hour, minute, is24, loc)
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Omb.colors.surfaceContainer)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.set_pick_time)) { pickingTime = true }
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Text(clock.time, style = BandType.editorTime, color = Omb.colors.text, maxLines = 1)
                if (clock.amPm != null) {
                    Text(" " + clock.amPm, style = Omb.text.figureM, color = Omb.colors.text, maxLines = 1, modifier = Modifier.padding(bottom = 14.dp))
                }
            }
            Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(22.dp), tint = Omb.colors.primary)
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(stringResource(R.string.band_repeat), Modifier.padding(top = 0.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(stringResource(R.string.alarms_once), repeat == AlarmRepeat.ONCE) { pick(AlarmRepeat.ONCE) }
                ChoiceChip(stringResource(R.string.band_every_day), repeat == AlarmRepeat.DAILY) { pick(AlarmRepeat.DAILY) }
                ChoiceChip(stringResource(R.string.band_mon_fri), repeat == AlarmRepeat.MON_TO_FRI) { pick(AlarmRepeat.MON_TO_FRI) }
                if (byDaysOff) {
                    ChoiceChip(stringResource(R.string.alarms_working_days), repeat == AlarmRepeat.WORKDAYS) { pick(AlarmRepeat.WORKDAYS) }
                    ChoiceChip(stringResource(R.string.alarms_days_off), repeat == AlarmRepeat.DAYS_OFF) { pick(AlarmRepeat.DAYS_OFF) }
                }
                ChoiceChip(stringResource(R.string.band_custom), repeat == AlarmRepeat.CUSTOM) { pick(AlarmRepeat.CUSTOM) }
            }
            DayCircles(days, loc, ::toggle)
            if (repeat == AlarmRepeat.OTHER) Footnote(stringResource(R.string.band_alarm_other_note))
            if (repeat == AlarmRepeat.WORKDAYS || repeat == AlarmRepeat.DAYS_OFF) {
                val work = repeat == AlarmRepeat.WORKDAYS
                if (!proven) TestingSeal()
                Footnote(
                    stringResource(
                        when {
                            declined -> if (work) R.string.daysoff_alarm_work_plain else R.string.daysoff_alarm_off_plain
                            else -> if (work) R.string.daysoff_alarm_work else R.string.daysoff_alarm_off
                        },
                    ),
                )
                PillButton(stringResource(R.string.daysoff_see), onSeeDaysOff, style = PillStyle.TEXT)
            }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(Omb.colors.surfaceContainer)
                .clickable { smart = !smart }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.alarms_smart), style = Omb.text.rowTitle, color = Omb.colors.text)
                Text(stringResource(R.string.band_smart_sub), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
            OmbSwitch(stringResource(R.string.alarms_smart), smart, { smart = it })
        }
        SheetActions(
            onDelete = if (alarm.id != null) ({ confirmDelete = true }) else null,
            onCancel = onDismiss,
            saveEnabled = valid && changed,
            onSave = { onSave(draft) },
        )
    }

    if (pickingTime) {
        OmbTimePickerDialog(
            hour = hour,
            minute = minute,
            onPick = { h, m ->
                hour = h
                minute = m
                pickingTime = false
            },
            onDismiss = { pickingTime = false },
            is24Hour = is24,
        )
    }

    if (confirmDelete) {
        ConfirmDialog(
            question = stringResource(R.string.band_delete_alarm_q, clockText(alarm.hour, alarm.minute, is24, loc).toString()),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
}
