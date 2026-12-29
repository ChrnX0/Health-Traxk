package club.touchtech.openmemeband.ui.omron

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.OwnReading
import club.touchtech.openmemeband.health.kinds
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.PhoneOmronAir
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronReading
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.ScreenStaysOn
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.externalName
import club.touchtech.openmemeband.ui.settings.healthConnectAllowed
import club.touchtech.openmemeband.ui.settings.rememberSettingsResumeTick
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.HeroStats
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.workouts.StatGrid
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.YearMonth
import kotlin.math.abs

/** A clock that is wrong by less than this many minutes is one that somebody set by hand. */
private const val CLOCK_WRONG_MIN = 10

private const val DAY_MIN = 24 * 60

/** One of the person's own devices: whether it is paired here, how it is read, and all that it measured. */
@Composable
internal fun OmronScreen(model: OmronModel, vm: OmronViewModel = viewModel()) {
    val navigator = nav
    val reader = remember(vm, model) { vm.reader(model) }
    val state by reader.state.collectAsStateWithLifecycle()
    val read by vm.readings(model).collectAsStateWithLifecycle()
    val byConnect by vm.byOmronConnect(model).collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val provenAlone by vm.provenAlone.collectAsStateWithLifecycle()
    val pairing = retain(model) { OmronPairing(reader) }
    var shown by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    CollectBandMessages(vm.messages)
    ScreenStaysOn(state.step != null)

    val readings = read.orEmpty()
    val none = read?.isEmpty() == true
    val months = remember(read) { readings.groupBy { YearMonth.from(it.reading.at) } }
    val unsent = notAllowed(model)
    val alone = state.on && PhoneOmronAir.canWait

    PushedScreen(stringResource(model.title), onBack = { navigator.back() }, actions = { if (model !in proven) TestingSeal() }, gap = 0.dp) {
        readings.firstOrNull()?.let { newest -> card("newest") { Newest(newest) } }
        if (state.paired) {
            if (state.on || state.trouble != null) {
                if (none) card("none") { EmptyCard(stringResource(R.string.omron_none), stringResource(R.string.omron_none_sub)) }
                card("read") { Read(reader, state, onPair = { pairing.open() }) }
                if (alone) card("alone") { OmronAlone(vm, reader, state) }
            } else {
                card("person") {
                    StatusBanner(
                        Tone.WARN, Indicator.ATTENTION, stringResource(R.string.omron_row_person), stringResource(R.string.omron_no_person_sub),
                        stringResource(R.string.omron_choose), { pairing.open() }, under = true,
                    )
                }
            }
            clock(state)
            // The page of the blood pressure has the week of measurements, which is there to begin with.
            if (readings.isNotEmpty() || model == OmronModel.PRESSURE) overTime(model, unsent, navigator::push)
            card("device") { Device(model, state, onPerson = { pairing.open() }, onForget = { forgetting = true }) }
        } else {
            if (readings.isNotEmpty()) overTime(model, unsent, navigator::push)
            if (none) card("intro") { Text(stringResource(model.pick(R.string.omron_scale_intro, R.string.omron_monitor_intro)), Modifier.onPage(), style = Omb.text.body, color = Omb.colors.text) }
            card("risk") { StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(R.string.omron_risk), stringResource(R.string.omron_risk_sub), null, {}) }
            card("pair") { PillButton(stringResource(R.string.omron_pair), { pairing.open() }, Modifier.fillMaxWidth(), large = true) }
            card("other-way") { OtherWay(byConnect) { navigator.push(if (byConnect == null) Route.SettingsSub(SettingsPage.OTHER_APPS) else Route.OtherAppMetric(model.kinds.first())) } }
        }
        card("notes") { Notes(model, proven = model in proven, alone, provenAlone = model in provenAlone) }
        measured(months, onOpen = { shown = it.id })
    }

    if (pairing.open) OmronPairingSheet(pairing)
    readings.firstOrNull { it.id == shown }?.let { own ->
        ReadingSheet(own, onDelete = { deleting = true }, onDismiss = { shown = null })
        if (deleting) {
            ConfirmDialog(
                question = stringResource(R.string.omron_delete_question, own.reading.figure()),
                confirm = stringResource(R.string.alarms_delete),
                onConfirm = {
                    deleting = false
                    shown = null
                    vm.delete(model, own.id)
                },
                onDismiss = { deleting = false },
            )
        }
    }
    if (forgetting) {
        ConfirmDialog(
            question = stringResource(R.string.omron_forget_question),
            confirm = stringResource(R.string.omron_forget_do),
            onConfirm = {
                forgetting = false
                vm.forget(model)
            },
            onDismiss = { forgetting = false },
        )
    }
}

/** What came last, all of it: it is what the person stepped on the scale for. */
@Composable
private fun Newest(newest: OwnReading<OmronReading>) {
    val (container, on) = Omb.colors.run { if (newest.reading is BodyReading) primaryContainer to onPrimaryContainer else roseContainer to onRoseContainer }
    val figures = newest.reading.figures()
    Column(Modifier.fillMaxWidth().clip(OmbShapes.hero).background(container).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(newest.moment(), Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = on)
        HeroStats(on, *figures.take(2).toTypedArray())
        if (figures.size > 2) StatGrid(figures.drop(2), 2, on, on, 12.dp)
        (newest.reading as? PressureReading)?.warnings?.forEach { Text(stringResource(it), style = Omb.text.body, color = on) }
    }
}

/** What stood in the way of the last reading, how far the one that is going on is, and the button that begins one. */
@Composable
private fun Read(reader: OmronReader, state: OmronReader.State, onPair: () -> Unit) {
    val model = reader.model
    val read = rememberOmronWay { reader.readNow() }
    val step = state.step
    val trouble = state.trouble
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
        if (step != null) OmronVisit(step, model, pairing = false, onLeave = { reader.stop() }) else {
            if (trouble != null) OmronTroubleBanner(trouble, trouble.why(model))
            if (trouble?.unpaired == true) {
                PillButton(stringResource(R.string.omron_again), onPair, Modifier.fillMaxWidth(), large = true)
            } else {
                PillButton(stringResource(R.string.cpap_read_now), read, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_sync)
            }
        }
        state.readAt?.let { at ->
            val last = stringResource(R.string.cpap_read_at, momentText(at * 1000))
            val new = state.brought?.let { if (it == 0) stringResource(R.string.omron_new_none) else counted(R.plurals.omron_new, it) }
            Footnote(if (new == null) last else stringResource(R.string.today_sub, last, new))
        }
    }
}

/** What is wrong with the device's clock: the hour of all that it measures comes from there. */
private fun LazyListScope.clock(state: OmronReader.State) {
    if (state.clockUnset) {
        card("clock-unset") { StatusBanner(Tone.WARN, Indicator.CLOCK, stringResource(R.string.omron_clock_unset), stringResource(R.string.omron_clock_unset_sub), null, {}) }
    }
    val ahead = state.clockAhead ?: return
    if (abs(ahead) < CLOCK_WRONG_MIN) return
    card("clock") {
        val by = if (abs(ahead) < DAY_MIN) hm(abs(ahead)) else counted(R.plurals.count_days, abs(ahead) / DAY_MIN)
        StatusBanner(
            Tone.WARN, Indicator.CLOCK, stringResource(R.string.omron_clock_wrong),
            stringResource(if (ahead > 0) R.string.omron_clock_ahead else R.string.omron_clock_behind, by), null, {},
        )
    }
}

/**
 * The kinds of [model] that the user hasn't allowed Health Connect to get, though it is on: the app learned to send them after the others were allowed.
 * None while it is off, and until Health Connect answers: no answer isn't the same as nothing allowed.
 */
@Composable
private fun notAllowed(model: OmronModel, health: HealthViewModel = viewModel()): List<String> {
    val tick = rememberSettingsResumeTick()
    val on by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val available = remember(tick) { health.healthConnectAvailability() } == HealthConnectExport.Availability.AVAILABLE
    val granted = healthConnectAllowed(health, on && available, tick)?.granted ?: return emptyList()
    return remember(model, granted) { health.healthConnectTypeStatuses().filter { it.key in model.kinds && it.permission !in granted }.map { it.key } }
}

/** The way to the chart of each measure, where other apps' measurements of the same are too, and to Health Connect while it can't get the ones [unsent]. */
private fun LazyListScope.overTime(model: OmronModel, unsent: List<String>, onOpen: (Route) -> Unit) {
    card("over-time") {
        Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
            SectionTitle(stringResource(R.string.omron_over_time))
            val about = if (model == OmronModel.PRESSURE) stringResource(R.string.bp_week_leads) else null
            RowGroup { model.kinds.forEach { kind -> row { NavRow(externalName(kind), about) { onOpen(Route.OtherAppMetric(kind)) } } } }
        }
    }
    if (unsent.isNotEmpty()) card("send") {
        RowGroup {
            row {
                NavRow(stringResource(R.string.omron_send), stringResource(R.string.omron_send_missing, unsent.map { externalName(it) }.joinToString())) {
                    onOpen(Route.SettingsSub(SettingsPage.HEALTH_CONNECT))
                }
            }
        }
    }
}

@Composable
private fun Device(model: OmronModel, state: OmronReader.State, onPerson: () -> Unit, onForget: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.omron_device))
    RowGroup {
        row {
            val battery = state.battery?.let { stringResource(R.string.control_value, stringResource(R.string.traxk_band_state_battery), stringResource(R.string.today_percent, it)) }
            ListRow(state.name ?: model.code, battery)
        }
        // While it has to be paired again, that comes first, and asks for the person anyway.
        val person = state.person?.takeIf { state.trouble?.unpaired != true }
        if (person != null) row { NavRow(stringResource(R.string.omron_you), stringResource(R.string.omron_user, person + 1), onClick = onPerson) }
    }
    if (state.future > 0) Footnote(counted(R.plurals.omron_future, state.future))
    if (state.spoiled > 0) Footnote(counted(R.plurals.omron_spoiled, state.spoiled))
    LineButton(stringResource(R.string.omron_forget), onForget, Modifier.onPage())
    Footnote(stringResource(R.string.omron_forget_sub))
}

/** For whoever would rather leave the pairing with the official app. [last]: when something of it last came by Health Connect, Unix seconds. */
@Composable
private fun OtherWay(last: Long?, onOpen: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.omron_other_way))
    if (last == null) Text(stringResource(R.string.omron_other_way_sub), Modifier.onPage(), style = Omb.text.body, color = Omb.colors.text)
    RowGroup {
        row {
            if (last == null) NavRow(stringResource(R.string.hcx_others_title), stringResource(R.string.omron_others_sub), onClick = onOpen)
            else NavRow(stringResource(R.string.omron_comes), stringResource(R.string.omron_comes_last, whenText(last, inside = true)), onClick = onOpen)
        }
    }
}

/** How it works. [alone]: the page has the switch that has the device read by itself. */
@Composable
private fun Notes(model: OmronModel, proven: Boolean, alone: Boolean, provenAlone: Boolean) {
    val notes = listOfNotNull(
        R.string.omron_note_weight.takeIf { model == OmronModel.SCALE },
        R.string.omron_note_reads, R.string.omron_note_kept, model.pick(R.string.omron_note_scale, R.string.omron_note_monitor), R.string.omron_note_clock,
        R.string.omron_note_alone.takeIf { alone }, R.string.omron_note_unseen.takeIf { !proven }, R.string.omron_note_alone_unseen.takeIf { alone && !provenAlone },
        model.pick(R.string.omron_note_estimates, R.string.omron_note_doctor),
    )
    Explain(*notes.map { stringResource(it) }.toTypedArray(), label = stringResource(R.string.ux_how_it_works), modifier = Modifier.onPage())
}

/** Last, as after years of them nobody would get to what comes after. With more than one month their names are the titles. */
private fun LazyListScope.measured(months: Map<YearMonth, List<OwnReading<OmronReading>>>, onOpen: (OwnReading<OmronReading>) -> Unit) {
    months.forEach { (month, readings) ->
        card("$month") { SectionTitle(if (months.size > 1) monthName(month.atDay(1)) else stringResource(R.string.omron_measured)) }
        rowItems(readings, key = { "reading-${it.id}" }, gap = CARD_GAP) { own ->
            FigureRow(own.moment(), own.reading.beside(), own.reading.figure(), onClick = { onOpen(own) })
        }
    }
}

/** One measurement, with what the device noticed while it was taken. */
@Composable
private fun ReadingSheet(own: OwnReading<OmronReading>, onDelete: () -> Unit, onDismiss: () -> Unit) = OmbSheet(onDismiss) {
    SheetHead(own.moment())
    val figures = own.reading.figures()
    RowGroup { figures.forEach { (label, value) -> row { FigureRow(label, null, value) } } }
    (own.reading as? PressureReading)?.warnings?.forEach { StatusBanner(Tone.WARN, Indicator.ATTENTION, stringResource(it), null, null, {}) }
    Ways { WayOut(stringResource(R.string.omron_delete), erases = true, onClick = onDelete) }
}
