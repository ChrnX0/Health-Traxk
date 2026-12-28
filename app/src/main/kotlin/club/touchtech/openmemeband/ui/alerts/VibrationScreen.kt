package club.touchtech.openmemeband.ui.alerts

import android.icu.text.ListFormatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.VibrationPreset
import club.touchtech.openmemeband.features.VibrationStatus
import club.touchtech.openmemeband.protocol.features.StoredVibration
import club.touchtech.openmemeband.protocol.features.Vibration
import club.touchtech.openmemeband.protocol.features.VibrationAssignment
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.protocol.features.VibrationSettings
import club.touchtech.openmemeband.ui.band.CapacityChip
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.band.ConnectFirstStateRow
import club.touchtech.openmemeband.ui.band.ExtendedFab
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.control.OnlyOnBand
import club.touchtech.openmemeband.ui.control.OnlyOnBandRow
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.uiLocale

/** A vibration that can be changed: on the band as [id], or only on the phone. */
private data class Listed(
    val id: Int?,
    val name: String,
    val title: String,
    val preset: VibrationPreset?,
    /** Null when it was made elsewhere: the band never says how one feels. */
    val rhythm: List<VibrationSegment>?,
    /** The kinds of alert that use it. */
    val events: List<Int>,
) {
    /** Another name, or none in the list any more, closes what was open about it. */
    val key get() = "$id $name"
}

/** The vibration the band uses for each kind of alert, and the rhythms the person made. */
@Composable
fun VibrationScreen() {
    val vm: VibrationsViewModel = viewModel()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val status by vm.status.collectAsStateWithLifecycle()
    val rhythms by vm.rhythms.collectAsStateWithLifecycle()
    val link by vm.link.collectAsStateWithLifecycle()
    val support by viewModel<FeaturesViewModel>().bandSupport.collectAsStateWithLifecycle()
    val connected = link is LinkState.Connected
    val navigator = nav
    var choosing by rememberSaveable { mutableStateOf<Int?>(null) }
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val saved by vm.saved.collectAsStateWithLifecycle()
    LaunchedEffect(connected) { if (connected) vm.refresh() }
    LaunchedEffect(saved) { if (saved) vm.saySaved() }
    CollectBandMessages(vm.messages)

    val s = settings
    val listed = if (s == null) emptyList() else listed(s, rhythms)
    val saving = status == VibrationStatus.SAVING

    fun create(event: Int?) {
        if (s != null && Vibration.freeId(s) == null) vm.full() else navigator.push(Route.VibrationEditor(event))
    }

    Box(Modifier.fillMaxSize()) {
        PushedScreen(stringResource(R.string.vib_title), onBack = { navigator.back() }, subtitle = stringResource(if (saving) R.string.vib_saving else R.string.stored_on_band)) {
            item(key = "intro") { Footnote(stringResource(R.string.vib_intro)) }
            if (s == null) {
                item(key = "state") { StateCard { NoListRow(connected, status, vm::refresh) } }
            } else {
                item(key = "events") {
                    RowGroup {
                        s.assignments.forEach { a ->
                            row { ListRow(eventName(a.eventType), patternName(a.patternId, s), enabled = !saving, onClick = { choosing = a.eventType }, trailing = { Chevron() }) }
                        }
                    }
                }
            }
            if (support[BandSupport.OWN_MENU] == true) item(key = "strength") { RowGroup { row { OnlyOnBandRow(OnlyOnBand.STRENGTH) } } }
            if (s != null) {
                item(key = "yours") {
                    SectionTitle(stringResource(R.string.vib_yours)) {
                        s.maxPatterns?.let { CapacityChip(stringResource(R.string.band_capacity, s.customIds.size, it)) }
                    }
                }
                item(key = "list") {
                    if (listed.isEmpty()) {
                        Footnote(stringResource(R.string.vib_none))
                    } else {
                        RowGroup {
                            listed.forEach { v ->
                                row {
                                    ListRow(
                                        title = v.title,
                                        subtitle = whereUsed(v),
                                        enabled = !saving,
                                        onClick = { opened = v.key },
                                        trailing = {
                                            if (v.rhythm != null && !largeText) RhythmBar(v.rhythm, Modifier.size(72.dp, 24.dp))
                                            Chevron()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "fab") { Spacer(Modifier.height(72.dp)) }
            }
        }
        if (s != null) {
            ExtendedFab(
                stringResource(R.string.vib_create),
                R.drawable.ic_add,
                onClick = { create(null) },
                modifier = Modifier.align(Alignment.BottomEnd),
                dimmed = Vibration.freeId(s) == null,
            )
        }
    }

    if (s == null) return
    s.assignments.firstOrNull { it.eventType == choosing }?.let { alert ->
        ChoiceSheet(alert, s, listed, vm, onCreate = { create(alert.eventType) }) { choosing = null }
    }
    listed.firstOrNull { it.key == opened }?.let { VibrationSheet(it, vm) { opened = null } }
}

@Composable
private fun NoListRow(connected: Boolean, status: VibrationStatus, onRetry: () -> Unit) = when {
    !connected -> ConnectFirstStateRow(stringResource(R.string.alerts_state_connect_sub))
    status == VibrationStatus.NO_ANSWER -> BandStateRow(
        BandState.DIDNT_ANSWER,
        stringResource(R.string.alerts_state_no_answer),
        stringResource(R.string.alerts_state_no_answer_sub),
        stringResource(R.string.set_try_again),
        onRetry,
    )
    status == VibrationStatus.REFUSED -> BandStateRow(
        BandState.DIDNT_ANSWER,
        stringResource(R.string.band_state_refused),
        stringResource(R.string.band_state_refused_sub),
        stringResource(R.string.set_try_again),
        onRetry,
    )
    else -> BandStateRow(BandState.LOADING, stringResource(R.string.alerts_state_reading), stringResource(R.string.alerts_state_reading_sub), null) {}
}

@Composable
private fun listed(settings: VibrationSettings, rhythms: Map<String, List<VibrationSegment>>): List<Listed> {
    val onBand = settings.patterns.filterNot { it.builtIn }.map { p ->
        val preset = VibrationPreset.of(p.name)
        Listed(p.id, p.name, patternName(p.id, settings), preset, preset?.rhythm ?: rhythms[p.name], settings.assignments.filter { it.patternId == p.id }.map { it.eventType })
    }
    val onPhone = rhythms.filterKeys { name -> onBand.none { it.name == name } }.map { (name, rhythm) -> Listed(null, name, name, null, rhythm, emptyList()) }
    return onBand + onPhone
}

@Composable
private fun whereUsed(v: Listed): String = when {
    v.id == null -> stringResource(R.string.vib_only_phone)
    v.events.isEmpty() -> stringResource(R.string.vib_unused)
    else -> eventNames(v.events)
}

/** "Incoming call and Alarm". */
@Composable
private fun eventNames(types: List<Int>): String = ListFormatter.getInstance(uiLocale()).format(types.map { eventName(it) })

/** What an alert can use: the band's default, what the band has for it, the person's rhythms and the ready-made ones. */
@Composable
private fun ChoiceSheet(alert: VibrationAssignment, settings: VibrationSettings, listed: List<Listed>, vm: VibrationsViewModel, onCreate: () -> Unit, onClose: () -> Unit) {
    val event = alert.eventType
    val own = listed.filter { it.preset == null }

    @Composable
    fun Choice(name: String, id: Int?, note: String? = null, onTest: (() -> Unit)? = null, onChoose: () -> Unit) {
        val testName = stringResource(R.string.vib_test_named, name)
        ListRow(
            title = name,
            subtitle = listOfNotNull(if (id == alert.patternId) stringResource(R.string.vib_in_use) else null, note).joinToString("\u00A0· ").ifEmpty { null },
            onClick = {
                onClose()
                onChoose()
            },
            trailing = onTest?.let { { PillButton(stringResource(R.string.vib_test), it, Modifier.semantics { contentDescription = testName }, style = PillStyle.TONAL) } },
        )
    }

    OmbSheet(onClose) {
        Text(eventName(event), style = Omb.text.sheetTitle, color = Omb.colors.text)
        RowGroup { row { Choice(stringResource(R.string.vib_default), 0) { vm.chooseStored(event, 0) } } }
        if (alert.builtIns.isNotEmpty()) {
            SectionTitle(stringResource(R.string.vib_group_band))
            RowGroup {
                alert.builtIns.forEach { id ->
                    row {
                        Choice(patternName(id, settings), id, onTest = if (id == Vibration.NO_VIBRATION) null else ({ vm.playStored(event, id) })) { vm.chooseStored(event, id) }
                    }
                }
            }
        }
        SectionTitle(stringResource(R.string.vib_yours))
        RowGroup {
            own.forEach { v ->
                row {
                    Choice(
                        v.title,
                        v.id,
                        note = if (v.id == null) stringResource(R.string.vib_only_phone) else null,
                        onTest = { if (v.rhythm != null) vm.play(v.rhythm) else if (v.id != null) vm.playStored(event, v.id) },
                    ) { if (v.id != null) vm.chooseStored(event, v.id) else vm.choose(event, v.name) }
                }
            }
            row {
                ListRow(
                    title = stringResource(R.string.vib_create),
                    onClick = {
                        onClose()
                        onCreate()
                    },
                    leading = { IconTile(R.drawable.ic_add) },
                )
            }
        }
        SectionTitle(stringResource(R.string.vib_group_ready))
        RowGroup {
            VibrationPreset.entries.forEach { preset ->
                row {
                    Choice(stringResource(presetName(preset)), listed.firstOrNull { it.preset == preset }?.id ?: NOT_STORED, onTest = { vm.play(preset.rhythm) }) { vm.choose(event, preset) }
                }
            }
        }
        if (alert.builtIns.isNotEmpty() || own.any { it.rhythm == null }) Footnote(stringResource(R.string.vib_test_stored))
    }
}

/** One vibration: how it feels, where it is used, and what can be done to it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VibrationSheet(v: Listed, vm: VibrationsViewModel, onClose: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    OmbSheet(onClose) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(v.title, style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(whereUsed(v), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        }
        if (v.rhythm != null) {
            val words = rhythmWords(v.rhythm)
            RhythmBar(v.rhythm, Modifier.fillMaxWidth().height(48.dp).semantics { contentDescription = words })
        } else {
            Footnote(stringResource(R.string.vib_unknown))
        }
        if (v.id == null && v.rhythm != null) {
            PillButton(
                stringResource(R.string.band_save_to_band),
                {
                    onClose()
                    vm.create(v.name, v.rhythm, null)
                },
                Modifier.fillMaxWidth(),
                large = true,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                stringResource(R.string.vib_test),
                { if (v.rhythm != null) vm.play(v.rhythm) else if (v.id != null) vm.playStored(v.events.firstOrNull() ?: APP_NOTIFICATION, v.id) },
                style = PillStyle.TONAL,
                icon = R.drawable.ic_play_arrow,
            )
            // The app finds its own ready-made ones by their names.
            if (v.id != null && v.preset == null) PillButton(stringResource(R.string.vib_rename), { renaming = true }, style = PillStyle.TONAL, icon = R.drawable.ic_edit)
            PillButton(stringResource(R.string.alarms_delete), { deleting = true }, style = PillStyle.TONAL, icon = R.drawable.ic_delete_outline, content = Omb.colors.onRoseContainer)
        }
        if (v.rhythm == null) Footnote(stringResource(R.string.vib_test_stored))
    }

    if (renaming && v.id != null) {
        RenameDialog(v.name, vm, onDismiss = { renaming = false }) {
            onClose()
            vm.rename(v.id, it)
        }
    }
    if (deleting) {
        ConfirmDialog(
            question = listOfNotNull(
                stringResource(R.string.vib_delete_q, v.title),
                if (v.events.isEmpty()) null else stringResource(R.string.vib_delete_back, eventNames(v.events)),
                if (v.rhythm == null) stringResource(R.string.vib_delete_final) else null,
            ).joinToString(" "),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                onClose()
                if (v.id != null) vm.delete(v.id) else vm.forget(v.name)
            },
            onDismiss = { deleting = false },
        )
    }
}

@Composable
private fun RenameDialog(old: String, vm: VibrationsViewModel, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(old) }
    val wanted = name.trim()
    val taken = wanted.isNotEmpty() && vm.taken(wanted, except = old)
    OmbDialog(
        onDismiss = onDismiss,
        title = { Text(stringResource(R.string.vib_rename), style = Omb.text.cardTitle, color = Omb.colors.text) },
        confirmButton = { PillButton(stringResource(R.string.band_save_to_band), { onRename(wanted) }, enabled = wanted.isNotEmpty() && wanted != old && !taken) },
        dismissButton = { PillButton(stringResource(R.string.cancel), onDismiss, style = PillStyle.TEXT) },
    ) {
        OmbField(stringResource(R.string.sos_name), name, { name = it }, error = if (taken) stringResource(R.string.vib_name_taken) else null, max = VIBRATION_NAME_MAX)
    }
}

/** Not an id: a ready-made vibration the band doesn't have yet. */
private const val NOT_STORED = -1

/** The kind of alert a vibration nobody uses is tried as. */
private const val APP_NOTIFICATION = 4

@Composable
private fun patternName(id: Int, settings: VibrationSettings): String {
    if (id == 0) return stringResource(R.string.vib_default)
    if (Vibration.isBuiltIn(id)) return builtInName(id)
    val pattern = settings.patterns.firstOrNull { it.id == id } ?: return stringResource(R.string.vib_pattern_number, id)
    VibrationPreset.of(pattern.name)?.let { return stringResource(presetName(it)) }
    return if (saysNothing(pattern, settings)) stringResource(R.string.vib_pattern_number, id) else pattern.name
}

@Composable
private fun builtInName(id: Int): String =
    stringArrayResource(R.array.vib_built_in).getOrNull(FIRST_BUILT_IN - id) ?: stringResource(R.string.vib_no_vibration)

/** The names go down from here. */
private const val FIRST_BUILT_IN = 255

/** The band's own "vibrate4", or a name several patterns share: the number tells them apart, the name doesn't. */
internal fun saysNothing(pattern: StoredVibration, settings: VibrationSettings): Boolean =
    pattern.name.isBlank() || RAW_NAME.matches(pattern.name.trim()) || settings.patterns.count { it.name == pattern.name } > 1

private val RAW_NAME = Regex("vibrate\\s*\\d*", RegexOption.IGNORE_CASE)

private fun presetName(preset: VibrationPreset): Int = when (preset) {
    VibrationPreset.SHORT -> R.string.vib_preset_short
    VibrationPreset.DOUBLE -> R.string.vib_preset_double
    VibrationPreset.TRIPLE -> R.string.vib_preset_triple
    VibrationPreset.LONG -> R.string.vib_preset_long
    VibrationPreset.HEARTBEAT -> R.string.vib_preset_heartbeat
}

/** Event types as in docs/protocol/spec-vibration.md §3. */
@Composable
internal fun eventName(type: Int): String = when (type) {
    1 -> stringResource(R.string.vib_event_call)
    2 -> stringResource(R.string.vib_event_task)
    3 -> stringResource(R.string.vib_event_alarm)
    4 -> stringResource(R.string.vib_event_app)
    5 -> stringResource(R.string.vib_event_stand)
    6 -> stringResource(R.string.vib_event_sms)
    7 -> stringResource(R.string.vib_event_goal)
    8 -> stringResource(R.string.vib_event_calendar)
    else -> stringResource(R.string.vib_event_other, type)
}
