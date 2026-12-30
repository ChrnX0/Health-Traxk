package club.touchtech.openmemeband.ui.recordings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.features.SettingRecords
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.protocol.activity.KeptRecording
import club.touchtech.openmemeband.protocol.features.NightRecordingSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.hexBytes
import club.touchtech.openmemeband.ui.control.momentText
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BandSettingCard
import club.touchtech.openmemeband.ui.settings.InnerGroup
import club.touchtech.openmemeband.ui.settings.InnerSwitch
import club.touchtech.openmemeband.ui.today.monthName
import java.time.YearMonth

/** With the switch on for this long and no night here, the band may not be one that records. */
private const val LATE_MS = 48 * 3_600_000L

/** What else has to be on for the band to record the night, and the page that has it. */
internal enum class RecordingNeed(@StringRes val title: Int, val page: SettingsPage, private val kind: SettingKind, private val isOff: (ByteArray) -> Boolean) {
    ADVANCED_SLEEP(R.string.rec_needs_advanced, SettingsPage.SLEEP_TRACKING, SettingKind.HEART_RATE, { SleepTrackingSettings.read(it).advanced == false }),
    BLOOD_OXYGEN(R.string.rec_needs_oxygen, SettingsPage.BLOOD_OXYGEN, SettingKind.SPO2, { SpO2Settings.read(it).mode == 0 }),
    ;

    /** Whether it is off, by what the band says of its settings, which [read] gives. What it hasn't said is not missing. */
    fun missing(read: (SettingKind) -> ByteArray?): Boolean = read(kind)?.let(isOff) == true
}

/** The switch that has the band record the night for the study of apnea, and the nights it recorded. */
@Composable
internal fun NightRecordingsScreen(vm: NightRecordingsViewModel = viewModel(), features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val protect = rememberSensitiveExport()
    val recordings by vm.recordings.collectAsStateWithLifecycle()
    val coming by vm.coming.collectAsStateWithLifecycle()
    val exporting by vm.exporting.collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val band by features.bandSettings.collectAsStateWithLifecycle()
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val now = rememberMillis(60_000L)
    CollectBandMessages(vm.messages)

    val on = band[SettingKind.NIGHT_RECORDING]?.let { NightRecordingSettings.read(it).enabled }
    val missing = RecordingNeed.entries.filter { on == true && it.missing(band::get) }
    val since = records.turnedOnAt()?.takeIf { on != false }
    val late = !proven && since != null && now - since >= LATE_MS && missing.isEmpty() && recordings?.all?.none { it.id.timestamp * 1000 >= since } == true

    PushedScreen(stringResource(R.string.rec_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }, gap = 0.dp) {
        if (coming.receiving != null) {
            card("receiving") {
                StatusBanner(Tone.INFO, Indicator.SPINNER, stringResource(R.string.rec_receiving), stringResource(R.string.rec_receiving_sub, coming.percent), null, {})
            }
        }
        when (coming.problem) {
            RecordingSyncer.Problem.NO_SPACE -> card("space") {
                StatusBanner(
                    Tone.ERROR, Indicator.ATTENTION, stringResource(R.string.rec_no_space), stringResource(R.string.rec_no_space_sub),
                    stringResource(R.string.traxk_sync_now), onAction = vm::syncNow,
                )
            }
            RecordingSyncer.Problem.NO_ANSWER -> card("silent") {
                StatusBanner(Tone.WARN, Indicator.BAND, stringResource(R.string.rec_no_answer), stringResource(R.string.rec_no_answer_sub), null, {})
            }
            null -> Unit
        }
        missing.forEach { need ->
            card(need.name) {
                StatusBanner(
                    Tone.WARN, Indicator.ATTENTION, stringResource(need.title), stringResource(R.string.rec_needs_sub),
                    stringResource(R.string.settings_perms_open), onAction = { navigator.push(Route.SettingsSub(need.page)) }, under = true,
                )
            }
        }
        if (late) {
            card("late") {
                StatusBanner(Tone.WARN, Indicator.CLOCK, stringResource(R.string.rec_late), stringResource(R.string.rec_late_sub, momentText(since)), null, {})
            }
        }
        card("switch") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BandSettingCard(null, SettingKind.NIGHT_RECORDING, features) { raw ->
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.rec_on), stringResource(R.string.rec_on_sub), NightRecordingSettings.read(raw).enabled) { on ->
                            features.changeSetting(SettingKind.NIGHT_RECORDING) { NightRecordingSettings(on).applyTo(it) }
                        }
                    }
                }
                Footnote(stringResource(R.string.rec_intro))
            }
        }
        card("notes") {
            val notes = listOfNotNull(R.string.rec_note_needs, R.string.rec_note_unseen.takeIf { !proven }, R.string.rec_note_room, R.string.rec_note_file, R.string.rec_note_doctor)
            Explain(*notes.map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage())
        }
        // Last, as after years of them nobody would get to what comes after.
        recordings?.let { recordings ->
            val all = recordings.all
            val shown = recordings.nights
            card("nights") { SectionTitle(stringResource(R.string.rec_nights)) }
            if (shown.isEmpty()) {
                card("none") { EmptyCard(stringResource(R.string.rec_none), stringResource(R.string.rec_none_sub)) }
            }
            val empty = all.size - shown.size
            if (empty > 0) card("empty") { Footnote(counted(R.plurals.rec_left_out, empty)) }
            if (all.isNotEmpty()) {
                card("export") {
                    PillButton(
                        stringResource(if (exporting) R.string.settings_hc_status_exporting else R.string.rec_export_all), { protect { vm.export(all) } },
                        Modifier.fillMaxWidth(), PillStyle.TONAL, enabled = !exporting, icon = R.drawable.ic_ios_share,
                    )
                }
            }
            val months = shown.groupBy { YearMonth.from(it.woke) }
            months.forEach { (month, ofMonth) ->
                if (months.size > 1) card("$month") { SectionTitle(monthName(month.atDay(1))) }
                rowItems(ofMonth, key = { it.key }, gap = CARD_GAP) { night -> NightRow(night) { navigator.push(Route.NightRecording(night.key)) } }
            }
        }
    }
}

@Composable
private fun NightRow(night: KeptRecording, onClick: () -> Unit) {
    val facts = nightFacts(night)
    val open = night.head?.finished != true
    ListRow(nightName(night), if (open) stringResource(R.string.today_sub, facts, stringResource(R.string.rec_row_open)) else facts, onClick = onClick, trailing = { Chevron() })
}

/** When the switch was turned on from this phone, Unix milliseconds; null when what was last asked of the band is to be off. */
private fun SettingRecords.turnedOnAt(): Long? {
    val change = lastChange(BandSupport.setting(SettingKind.NIGHT_RECORDING))?.takeIf { it.outcome == SettingOutcome.CONFIRMED } ?: return null
    return change.at.takeIf { hexBytes(change.after)?.let(NightRecordingSettings::read)?.enabled == true }
}
