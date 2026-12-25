package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.unit.sp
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
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.AdaptiveFields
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
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.periodLabel
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.LocalDate

/**
 * Sick, travelling or on shifts: goals, silence, alarms and measuring change together, always with a last day. Days that went by
 * can be marked too, which changes only what the app works out; [asked] are those that another page already knows.
 */
@Composable
internal fun LifeModesScreen(asked: Route.MarkDays? = null, features: FeaturesViewModel = viewModel()) {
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
    val yesterday = today.minusDays(1)
    val day = today.toEpochDay()
    val active = LifeModes.active(periods, day)
    val owed = LifeModes.toPutBack(periods, day)
    val over = LifeModes.over(periods, day)
    val connected = link is LinkState.Connected
    val busy = status == LifeModeSwitch.Status.WORKING
    var mode by rememberSaveable { mutableStateOf(asked?.mode) }
    // Null until they are chosen: then they follow what day it is.
    var first by rememberSaveable { mutableStateOf(asked?.from) }
    var last by rememberSaveable { mutableStateOf(asked?.to) }
    var marking by rememberSaveable { mutableStateOf(asked != null) }
    var silence by rememberSaveable { mutableStateOf(false) }
    var alarms by rememberSaveable { mutableStateOf(false) }
    var measure by rememberSaveable { mutableStateOf(false) }
    var all by rememberSaveable { mutableStateOf(false) }
    var unmarking by rememberSaveable { mutableStateOf<String?>(null) }
    // One mode at a time has the band. Until it is over and the band is as before, there are only days gone by to mark.
    val onlyPast = active != null || owed != null
    val to = (last ?: if (onlyPast) yesterday else today.plusDays(USUAL_DAYS)).let { if (onlyPast) minOf(it, yesterday) else it }
    val from = minOf(first ?: if (onlyPast) to else today, to)
    val past = to < today
    val form = !onlyPast || marking
    val on = book?.alarms.orEmpty().count { it.enabled && it.id != null }
    // With a profile already in use, putting back would undo that choice too.
    val profileInUse = remember(profiles, seen) { seen.bandKey?.let { SensorProfileStore.read(context, it) } != null }
    val canMeasure = connected && !profileInUse && SensorProfiles.snapshot(values).isNotEmpty() && SensorProfiles.kinds.none { it in unknown }
    // With another band on, there is nothing on it to put back.
    val changedAnother = { p: LifeModes.Period -> p.band != null && p.band != seen.bandKey }
    DisposableEffect(Unit) { onDispose { switch.shown() } }
    ReadWhileOpen(connected && !busy) { hub.alarms.readAgain() }
    // The form is empty again for the next days.
    val done = {
        mode = null
        first = null
        last = null
        marking = false
    }
    // Asked for by another page, it goes back there as soon as the days are marked, and stays as it was on its way out.
    var left by remember { mutableStateOf(false) }

    fun LazyListScope.choice() {
        if (form) {
            item(key = "new") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionTitle(stringResource(if (past) R.string.mode_what_was else R.string.ux_mode_what))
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
                    val latest = if (onlyPast) yesterday else today
                    DayFields(from, to, firstUntil = latest, lastFrom = null, lastUntil = if (onlyPast) yesterday else today.plusDays(MAX_DAYS)) { a, b ->
                        first = a
                        last = b
                    }
                    RowGroup {
                        row { Always(R.string.ux_mode_goals) }
                        row { Always(R.string.ux_mode_nights) }
                        if (!past) {
                            row { SwitchListRow(stringResource(R.string.mode_silence), stringResource(R.string.mode_silence_sub), silence) { silence = it } }
                            if (connected && on > 0) {
                                row { SwitchListRow(stringResource(R.string.mode_alarms), pluralStringResource(R.plurals.mode_alarms_sub, on, on), alarms) { alarms = it } }
                            }
                            if (canMeasure) {
                                row { SwitchListRow(stringResource(R.string.mode_measure), stringResource(mode?.let(::measureText) ?: R.string.mode_measure_any), measure) { measure = it } }
                            }
                        }
                    }
                    val chosen = mode
                    if (past) {
                        val marked = !left && chosen != null && LifeModes.covered(periods, chosen, from.toEpochDay(), to.toEpochDay())
                        if (marked) BodyNote(stringResource(R.string.mode_marked_already))
                        PillButton(
                            stringResource(R.string.mode_mark, daysText(from, to)),
                            {
                                if (chosen != null) {
                                    left = asked != null
                                    switch.mark(chosen, from, to)
                                    if (asked != null) n.back() else done()
                                }
                            },
                            Modifier.fillMaxWidth(), large = true, enabled = chosen != null && !marked,
                        )
                    } else {
                        PillButton(
                            stringResource(R.string.mode_start, lastDayName(to)),
                            {
                                if (chosen != null) {
                                    features.changeMode { start(chosen, to, silence, alarms && connected && on > 0, measure && canMeasure, from) }
                                    done()
                                }
                            },
                            Modifier.fillMaxWidth(), large = true, enabled = chosen != null && !busy,
                        )
                    }
                }
            }
        }
        if (!form || !past) {
            item(key = "past") {
                PillButton(
                    stringResource(R.string.mode_mark_past),
                    {
                        first = minOf(from, yesterday)
                        last = yesterday
                        marking = true
                    },
                    Modifier.fillMaxWidth(), style = PillStyle.OUTLINED, large = true,
                )
            }
        }
    }

    PushedScreen(stringResource(R.string.mode_title), onBack = { n.back() }) {
        val said = when (status) {
            LifeModeSwitch.Status.WORKING -> R.string.mode_working
            LifeModeSwitch.Status.CONFIRMED -> R.string.mode_confirmed
            LifeModeSwitch.Status.NOT_CONFIRMED, LifeModeSwitch.Status.ALARMS_CHANGED -> status.problem
            LifeModeSwitch.Status.IDLE -> null
        }
        if (said != null) item(key = "status") { BodyNote(stringResource(said), Modifier.tellsEndOf(FeaturesViewModel.LIFE_MODE, features)) }
        if (asked != null) choice()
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
                    DayFields(LocalDate.ofEpochDay(active.from), LocalDate.ofEpochDay(active.to), firstUntil = today, lastFrom = today, lastUntil = today.plusDays(MAX_DAYS)) { a, b ->
                        switch.move(active, a, b)
                    }
                    BodyNote(stringResource(if (active.silence) R.string.mode_goals_and_silence else R.string.mode_goals_only))
                    // While the band is being asked, only the line above: what it takes isn't known yet.
                    if (active.owed && !busy) BodyNote(changedOnBand(active))
                    PillButton(
                        stringResource(R.string.mode_end), { features.changeMode { end(active, putBack = connected && !changedAnother(active)) } },
                        Modifier.fillMaxWidth(), style = PillStyle.TONAL, enabled = !busy,
                    )
                }
            }
        }
        if (asked == null) choice()
        if (over.isNotEmpty()) {
            item(key = "marked") {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionTitle(stringResource(R.string.mode_marked))
                    RowGroup {
                        over.take(if (all) over.size else SHOWN).forEach { p ->
                            row {
                                val days = daysText(p)
                                ListRow(
                                    stringResource(LifeModeSwitch.name(p.mode)), days,
                                    leading = { IconTile(p.mode.icon()) },
                                    trailing = { RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.mode_unmark, days)) { unmarking = p.id } },
                                )
                            }
                        }
                    }
                    if (!all && over.size > SHOWN) PillButton(stringResource(R.string.mode_marked_all, over.size), { all = true }, style = PillStyle.OUTLINED)
                }
            }
        }
        if (form) item(key = "about") { Footnote(stringResource(if (past) R.string.mode_about_past else R.string.mode_about)) }
    }
    over.firstOrNull { it.id == unmarking }?.let { p ->
        ConfirmDialog(
            stringResource(R.string.mode_unmark_q, stringResource(LifeModeSwitch.name(p.mode)), daysText(p)), stringResource(R.string.mode_unmark_yes),
            onConfirm = {
                switch.unmark(p)
                unmarking = null
            },
            onDismiss = { unmarking = null },
        )
    }
}

/** How long a mode is on unless another last day is chosen. */
private const val USUAL_DAYS = 2L
private const val MAX_DAYS = 60L

/** Stretches of marked days listed before all are asked for. */
private const val SHOWN = 5

/** The first and the last of some days, each with its calendar: the first up to [firstUntil], the last from [lastFrom] to [lastUntil]. */
@Composable
private fun DayFields(from: LocalDate, to: LocalDate, firstUntil: LocalDate, lastFrom: LocalDate?, lastUntil: LocalDate, onChange: (LocalDate, LocalDate) -> Unit) {
    var pickingFirst by rememberSaveable { mutableStateOf(false) }
    var pickingLast by rememberSaveable { mutableStateOf(false) }
    val days = listOf(dayWithYear(from), dayWithYear(to))
    // The icon, the space beside it and the sides of a field.
    AdaptiveFields(
        days, Omb.text.rowTitle.copy(fontSize = 16.sp), gap = 10.dp, inset = 62.dp,
        { PickerField(stringResource(R.string.mode_first_day), days[0], R.drawable.ic_calendar_today, { pickingFirst = true }, it) },
        { PickerField(stringResource(R.string.mode_last_day), days[1], R.drawable.ic_calendar_today, { pickingLast = true }, it) },
    )
    val years = minOf(from.year, lastUntil.year - YEARS_BACK)..lastUntil.year
    // One end goes along with the other when it has to, so that the day just chosen always counts.
    if (pickingFirst) PickDateDialog(from, { onChange(it, maxOf(to, it)) }, { pickingFirst = false }, latest = firstUntil, years = years)
    if (pickingLast) PickDateDialog(to, { onChange(minOf(from, it), it) }, { pickingLast = false }, earliest = lastFrom, latest = lastUntil, years = years)
}

private const val YEARS_BACK = 10

/** [dayName], with the year where it isn't this one. */
@Composable
private fun dayWithYear(day: LocalDate): String = if (day.year == currentDate().year) dayName(day) else ShortDate.YEAR.format(uiLocale()).format(day)

/** [dayName] inside a sentence: "Turn on until today". */
@Composable
private fun lastDayName(day: LocalDate): String = if (day == currentDate()) stringResource(R.string.trends_today_lower) else dayWithYear(day)

@Composable
private fun daysText(p: LifeModes.Period): String = daysText(LocalDate.ofEpochDay(p.from), LocalDate.ofEpochDay(p.to))

/** "21 Dec" or "8 – 21 Dec", with the year where it isn't this one. */
@Composable
private fun daysText(first: LocalDate, last: LocalDate): String = when {
    first != last -> periodLabel(first, last, currentDate(), uiLocale())
    first.year == currentDate().year -> ShortDate.DAY.format(uiLocale()).format(first)
    else -> ShortDate.YEAR.format(uiLocale()).format(first)
}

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
        active?.let { row { NavRow(stringResource(LifeModeSwitch.name(it.mode)), stringResource(R.string.mode_until, lastDayName(LocalDate.ofEpochDay(it.to))), R.drawable.ic_event_note, onClick = onOpen) } }
    }
}
