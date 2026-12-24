package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.LifeModeSwitch
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.SensorProfileStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.features.tellsEndOf
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.LocalDate

/** Sick, travelling or on shifts: goals, silence, alarms and measuring change together, always with a last day. */
@Composable
internal fun LifeModesScreen(features: FeaturesViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val hub = context.features
    val switch = hub.lifeModes
    val changed by LifeModeStore.changes.collectAsStateWithLifecycle()
    val periods = remember(changed) { LifeModeStore.periods(context) }
    val status by switch.status.collectAsStateWithLifecycle()
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val book by hub.alarms.book.collectAsStateWithLifecycle()
    val values by hub.bandSettings.values.collectAsStateWithLifecycle()
    val unknown by hub.bandSettings.unknown.collectAsStateWithLifecycle()
    val seen by context.lastSeen.value.collectAsStateWithLifecycle()
    val profiles by SensorProfileStore.changes.collectAsStateWithLifecycle()
    val today = currentDate()
    val day = today.toEpochDay()
    val active = LifeModes.active(periods, day)
    val owed = LifeModes.toPutBack(periods, day)
    val connected = link is LinkState.Connected
    val busy = status == LifeModeSwitch.Status.WORKING
    var mode by rememberSaveable { mutableStateOf<LifeMode?>(null) }
    var until by rememberSaveable { mutableLongStateOf(day + 2) }
    var silence by rememberSaveable { mutableStateOf(false) }
    var alarms by rememberSaveable { mutableStateOf(false) }
    var measure by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val on = book?.alarms.orEmpty().count { it.enabled && it.id != null }
    // With a profile already in use, putting back would undo that choice too.
    val profileInUse = remember(profiles, seen) { seen.bandKey?.let { SensorProfileStore.read(context, it) } != null }
    val canMeasure = connected && !profileInUse && SensorProfiles.snapshot(values).isNotEmpty() && SensorProfiles.kinds.none { it in unknown }
    // With another band on, there is nothing on it to put back.
    val changedAnother = { p: LifeModes.Period -> p.band != null && p.band != seen.bandKey }
    DisposableEffect(Unit) { onDispose { switch.shown() } }
    ReadWhileOpen(connected && !busy) { hub.alarms.readAgain() }

    PushedScreen(stringResource(R.string.mode_title), onBack = { n.back() }) {
        val said = when (status) {
            LifeModeSwitch.Status.WORKING -> R.string.mode_working
            LifeModeSwitch.Status.CONFIRMED -> R.string.mode_confirmed
            LifeModeSwitch.Status.NOT_CONFIRMED, LifeModeSwitch.Status.ALARMS_CHANGED -> status.problem
            LifeModeSwitch.Status.IDLE -> null
        }
        if (said != null) item(key = "status") { BodyNote(stringResource(said), Modifier.tellsEndOf(FeaturesViewModel.LIFE_MODE, features)) }
        if (owed != null) {
            item(key = "owed") {
                SettingsCard(stringResource(R.string.mode_owed_title, stringResource(LifeModeSwitch.name(owed.mode)))) {
                    BodyNote(changedOnBand(owed))
                    val elsewhere = connected && changedAnother(owed)
                    PillButton(
                        stringResource(R.string.mode_put_back), { features.changeMode { putBack(owed) } }, Modifier.fillMaxWidth(), enabled = connected && !elsewhere && !busy,
                    )
                    if (!connected) BodyNote(stringResource(R.string.band_not_connected))
                    if (elsewhere) BodyNote(stringResource(R.string.mode_other_band))
                    TextButton(onClick = { features.changeMode { forget(owed) } }, enabled = !busy) { Text(stringResource(R.string.mode_forget)) }
                }
            }
        }
        if (active != null) {
            item(key = "active") {
                SettingsCard(stringResource(LifeModeSwitch.name(active.mode))) {
                    BodyNote(stringResource(R.string.mode_until, dayName(LocalDate.ofEpochDay(active.to))))
                    BodyNote(stringResource(if (active.silence) R.string.mode_goals_and_silence else R.string.mode_goals_only))
                    // While the band is being asked, only the line above: what it takes isn't known yet.
                    if (active.owed && !busy) BodyNote(changedOnBand(active))
                    PillButton(
                        stringResource(R.string.mode_end), { features.changeMode { end(active, putBack = connected && !changedAnother(active)) } },
                        Modifier.fillMaxWidth(), style = PillStyle.TONAL, enabled = !busy,
                    )
                }
            }
        } else if (owed == null) {
            item(key = "new") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionTitle(stringResource(R.string.ux_mode_what))
                    RowGroup {
                        LifeMode.entries.forEach { m ->
                            row {
                                ListRow(
                                    stringResource(LifeModeSwitch.name(m)), stringResource(m.about()),
                                    Modifier.selectable(selected = m == mode, role = Role.RadioButton) { mode = m },
                                    leading = { IconTile(m.icon()) },
                                    trailing = { if (m == mode) Icon(painterResource(R.drawable.ic_check_circle), null, tint = Omb.colors.primary) },
                                )
                            }
                        }
                    }
                    SectionTitle(stringResource(R.string.ux_mode_changes))
                    PickerField(stringResource(R.string.mode_last_day), dayName(LocalDate.ofEpochDay(until)), R.drawable.ic_calendar_today, { picking = true }, Modifier.fillMaxWidth())
                    RowGroup {
                        row { Always(R.string.ux_mode_goals) }
                        row { Always(R.string.ux_mode_nights) }
                        row { SwitchListRow(stringResource(R.string.mode_silence), stringResource(R.string.mode_silence_sub), silence) { silence = it } }
                        if (connected && on > 0) {
                            row { SwitchListRow(stringResource(R.string.mode_alarms), pluralStringResource(R.plurals.mode_alarms_sub, on, on), alarms) { alarms = it } }
                        }
                        if (canMeasure) {
                            row { SwitchListRow(stringResource(R.string.mode_measure), stringResource(mode?.let(::measureText) ?: R.string.mode_measure_any), measure) { measure = it } }
                        }
                    }
                    PillButton(
                        stringResource(R.string.mode_start, dayName(LocalDate.ofEpochDay(until))),
                        { mode?.let { chosen -> features.changeMode { start(chosen, LocalDate.ofEpochDay(until), silence, alarms && connected && on > 0, measure && canMeasure) } } },
                        Modifier.fillMaxWidth(), large = true, enabled = mode != null && !busy && until >= day,
                    )
                }
            }
            item(key = "about") { Footnote(stringResource(R.string.mode_about)) }
        }
    }
    if (picking) PickDateDialog(LocalDate.ofEpochDay(until), { until = it.toEpochDay() }, { picking = false }, earliest = today, latest = today.plusDays(MAX_DAYS))
}

private const val MAX_DAYS = 60L

/** Something every mode does, so it has a tick and no switch. */
@Composable
private fun Always(title: Int) = ListRow(stringResource(title), trailing = { Icon(painterResource(R.drawable.ic_check), null, tint = Omb.colors.primary) })

private fun LifeMode.icon(): Int = when (this) {
    LifeMode.SICK -> R.drawable.ic_thermostat
    LifeMode.TRAVEL -> R.drawable.ic_public
    LifeMode.SHIFT -> R.drawable.ic_dark_mode
}

private fun LifeMode.about(): Int = when (this) {
    LifeMode.SICK -> R.string.ux_mode_sick_sub
    LifeMode.TRAVEL -> R.string.ux_mode_travel_sub
    LifeMode.SHIFT -> R.string.ux_mode_shift_sub
}

@Composable
private fun changedOnBand(p: LifeModes.Period): String = listOfNotNull(
    p.alarms.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.mode_alarms_off, it, it) },
    stringResource(R.string.mode_sensors_changed).takeIf { p.sensors },
).joinToString(" ")

private fun measureText(mode: LifeMode): Int = when (mode) {
    LifeMode.SICK -> R.string.mode_measure_sick
    LifeMode.TRAVEL -> R.string.mode_measure_travel
    LifeMode.SHIFT -> R.string.mode_measure_shift
}

/** On Today: the mode going on, or what it left changed on the band. Nothing on ordinary days. */
@Composable
internal fun LifeModeRow(onOpen: () -> Unit) {
    val context = LocalContext.current
    val changed by LifeModeStore.changes.collectAsStateWithLifecycle()
    val periods = remember(changed) { LifeModeStore.periods(context) }
    val day = currentDate().toEpochDay()
    val active = LifeModes.active(periods, day)
    val owed = LifeModes.toPutBack(periods, day)
    if (active == null && owed == null) return
    RowGroup {
        owed?.let { row { NavRow(stringResource(R.string.mode_owed_title, stringResource(LifeModeSwitch.name(it.mode))), changedOnBand(it), R.drawable.ic_error, onClick = onOpen) } }
        active?.let { row { NavRow(stringResource(LifeModeSwitch.name(it.mode)), stringResource(R.string.mode_until, dayName(LocalDate.ofEpochDay(it.to))), R.drawable.ic_event_note, onClick = onOpen) } }
    }
}
