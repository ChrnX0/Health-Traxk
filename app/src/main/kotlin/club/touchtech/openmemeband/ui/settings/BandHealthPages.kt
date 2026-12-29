package club.touchtech.openmemeband.ui.settings

import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandSettingsSync
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.SettingRecords
import club.touchtech.openmemeband.health.IrregularRhythmNotice
import club.touchtech.openmemeband.health.LightCalc
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.LightMovementSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepDiaryReminder
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Frequency
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingPause
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.WorkoutHeartRateAlert
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.rememberNoticeAccess
import club.touchtech.openmemeband.ui.components.BandCard
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.Labelled
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.control.AnswerText
import club.touchtech.openmemeband.ui.control.HeartPart
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.checksUntold
import club.touchtech.openmemeband.ui.control.deliveryLine
import club.touchtech.openmemeband.ui.control.heartDetails
import club.touchtech.openmemeband.ui.control.lastRead
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

// ------------------------------------------------------------------ Summaries for the Settings rows

@Composable
internal fun heartRateSummary(raw: ByteArray): String {
    val hr = HeartRateSettings.read(raw)
    if (!hr.enabled) return stringResource(R.string.settings_off)
    val every = if (hr.intervalMinutes == 0) stringResource(R.string.settings_hr_smart_summary) else stringResource(R.string.settings_hr_every, hr.intervalMinutes)
    return when {
        hr.alertsStopped -> stringResource(R.string.today_sub, every, stringResource(R.string.today_alerts_stopped))
        hr.highAlert -> stringResource(R.string.settings_hr_summary_alert, every, hr.highThreshold)
        else -> every
    }
}

@Composable
internal fun sleepTrackingSummary(raw: ByteArray): String {
    val s = SleepTrackingSettings.read(raw)
    if (!s.anyOffered) return stringResource(R.string.set_unsupported_plain)
    val parts = listOfNotNull(
        s.advanced?.let { stringResource(if (it) R.string.settings_sleep_advanced_short else R.string.settings_sleep_standard_short) },
        s.breathingQuality?.let { stringResource(if (it) R.string.settings_sleep_breathing_on else R.string.settings_sleep_breathing_off) },
    )
    return parts.joinToString("\u00A0· ").ifEmpty { stringResource(R.string.set_sleep_resp_rate) }
}

@Composable
internal fun spo2Summary(raw: ByteArray): String {
    val s = SpO2Settings.read(raw)
    val mode = stringResource(spo2ModeLabel(s.mode))
    return if (s.mode != 0 && s.lowAlert) stringResource(R.string.settings_spo2_summary_alert, mode, s.lowThreshold) else mode
}

internal fun spo2ModeLabel(mode: Int) = when (mode) {
    1 -> R.string.set_spo2_sleep
    2 -> R.string.set_spo2_all_day
    else -> R.string.set_spo2_off
}

@Composable
internal fun stressSummary(raw: ByteArray): String {
    val s = StressSettings.read(raw)
    if (!s.allDay) return stringResource(R.string.settings_off)
    return stringResource(if (s.relaxReminder) R.string.settings_stress_summary_relax else R.string.settings_stress_summary)
}

// ------------------------------------------------------------------ Pages

@Composable
internal fun HeartRatePage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val support by features.bandSupport.collectAsStateWithLifecycle()
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val live by features.bandSettings.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.set_hr_title), onBack = { navigator.back() }) {
        item {
            BandSettingCard(stringResource(R.string.set_measuring), SettingKind.HEART_RATE, features, { heartDetails(it, HeartPart.MEASURING) }, tellsAnswer = false) { raw ->
                val hr = HeartRateSettings.read(raw)
                fun save(change: (HeartRateSettings) -> HeartRateSettings) = features.changeSetting(SettingKind.HEART_RATE) { change(HeartRateSettings.read(it)).applyTo(it) }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_on), null, checked = hr.enabled) { on -> save { it.copy(enabled = on) } }
                }
                if (hr.enabled) {
                    val intervals = (HeartRateSettings.INTERVALS + hr.intervalMinutes).distinct().sorted()
                    Labelled(stringResource(R.string.set_hr_interval)) {
                        ChoicePills(
                            intervals.map { it to if (it == 0) stringResource(R.string.set_hr_smart) else stringResource(R.string.set_minutes, it) },
                            hr.intervalMinutes,
                        ) { minutes -> save { it.copy(intervalMinutes = minutes) } }
                    }
                }
                AnswerLine(SettingKind.HEART_RATE, features) { r -> HeartRateSettings.read(r).let { it.enabled to it.intervalMinutes } }
            }
        }
        item {
            BandSettingCard(stringResource(R.string.settings_hr_alerts), SettingKind.HEART_RATE, features, { heartDetails(it, HeartPart.ALERTS) }, tellsAnswer = false) { raw ->
                val hr = HeartRateSettings.read(raw)
                fun save(change: (HeartRateSettings) -> HeartRateSettings) = features.changeSetting(SettingKind.HEART_RATE) { change(HeartRateSettings.read(it)).applyTo(it) }
                if (hr.alertsStopped) {
                    // Turning the measuring on isn't enough when it would come back every 30 minutes.
                    val rare = hr.intervalMinutes > HeartRateSettings.ALERTS_EVERY
                    StatusBanner(
                        Tone.WARN,
                        Indicator.ATTENTION,
                        stringResource(R.string.set_hr_alerts_stopped),
                        if (hr.enabled) stringResource(R.string.set_hr_alerts_rare, hr.intervalMinutes) else stringResource(R.string.set_hr_alerts_unmeasured),
                        if (rare) stringResource(R.string.set_hr_measure_every, HeartRateSettings.ALERTS_EVERY) else stringResource(R.string.set_hr_measure),
                        onAction = { save { it.copy(enabled = true, intervalMinutes = minOf(it.intervalMinutes, HeartRateSettings.ALERTS_EVERY)) } },
                        under = true,
                    )
                }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_high), stringResource(R.string.set_hr_high_sub), checked = hr.highAlert) { on -> save { it.copy(highAlert = on) } }
                }
                if (hr.highAlert) {
                    // The value the band has now is always there, even one that is no longer offered.
                    val options = (HeartRateSettings.HIGH_THRESHOLDS + hr.highThreshold).distinct().sorted()
                    Labelled(stringResource(R.string.set_alert_limit)) {
                        ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, hr.highThreshold) { bpm -> save { it.copy(highThreshold = bpm) } }
                    }
                }
                AnswerLine(SettingKind.HEART_RATE, features) { r -> HeartRateSettings.read(r).let { it.highAlert to it.highThreshold } }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_low), null, checked = hr.lowAlert) { on -> save { it.copy(lowAlert = on) } }
                }
                if (hr.lowAlert) {
                    val options = (HeartRateSettings.LOW_THRESHOLDS + hr.lowThreshold).distinct().sorted()
                    Labelled(stringResource(R.string.set_alert_limit)) {
                        ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, hr.lowThreshold) { bpm -> save { it.copy(lowThreshold = bpm) } }
                    }
                }
                AnswerLine(SettingKind.HEART_RATE, features) { r -> HeartRateSettings.read(r).let { it.lowAlert to it.lowThreshold } }
                // Shown only on a band that has it.
                WorkoutHeartRateAlert.read(raw)?.let { workout ->
                    fun save(change: (WorkoutHeartRateAlert) -> WorkoutHeartRateAlert) = features.changeSetting(SettingKind.HEART_RATE) {
                        change(WorkoutHeartRateAlert.read(it) ?: workout).applyTo(it)
                    }
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.control_workout_alert), stringResource(R.string.set_hr_workout_sub), checked = workout.enabled) { on -> save { it.copy(enabled = on) } }
                    }
                    if (workout.enabled) {
                        val options = (WorkoutHeartRateAlert.THRESHOLDS + workout.threshold).distinct().sorted()
                        Labelled(stringResource(R.string.set_alert_limit)) {
                            ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, workout.threshold) { bpm -> save { it.copy(threshold = bpm) } }
                        }
                    }
                    AnswerLine(SettingKind.HEART_RATE, features) { WorkoutHeartRateAlert.read(it) }
                }
                // Shown only on a band that offers the check.
                IrregularRhythmSettings.read(raw)?.let { rhythm ->
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.set_hr_irregular), stringResource(R.string.set_hr_irregular_sub), checked = rhythm.enabled) { on ->
                            features.changeSetting(SettingKind.HEART_RATE) { IrregularRhythmSettings(on).applyTo(it) }
                        }
                    }
                    AnswerLine(SettingKind.HEART_RATE, features) { IrregularRhythmSettings.read(it) }
                }
            }
        }
        if (checksUntold(support, live[SettingKind.HEART_RATE] ?: records.lastRead(SettingKind.HEART_RATE))) item { IrregularRhythmCard(records, features) }
    }
}

/**
 * The check for an irregular heart rhythm, on a band that takes it and never says whether it is on: the switch is the last choice made here.
 * Out of reach it stays in sight; the cards above say how to change it.
 */
@Composable
private fun IrregularRhythmCard(records: SettingRecords, features: FeaturesViewModel) {
    val key = BandSettingsSync.IRREGULAR_RHYTHM
    val (state, _) = rememberBandSetting(SettingKind.HEART_RATE, features)
    val on = records.chosen(key).toBoolean()
    val notices = rememberNoticeAccess(IrregularRhythmNotice::allowed)
    BandCard(stringResource(R.string.occ_rhythm), mark = { if (key !in records.proven) TestingSeal() }) {
        InnerGroup {
            InnerSwitch(stringResource(R.string.set_hr_irregular), stringResource(R.string.occ_check_sub), checked = on, enabled = state == BandValueState.READY) {
                features.writeRhythm(it)
                if (it && !notices.given) notices.ask(false)
            }
            // The band says nothing by itself, so without this nobody would know.
            if (on && !notices.given) HintRow(stringResource(R.string.occ_check_allow), stringResource(R.string.alerts_allow)) { notices.ask(true) }
        }
        records.deliveries[key]?.let { AnswerText(deliveryLine(key, it), key, features) }
        Explain(
            stringResource(R.string.occ_rhythm_how_check),
            stringResource(R.string.occ_check_how_battery),
            stringResource(R.string.occ_check_how_hidden),
            stringResource(R.string.occ_check_how_untold),
            stringResource(R.string.occ_check_how_false),
            label = stringResource(R.string.ux_how_it_works),
        )
    }
}

@Composable
internal fun SleepTrackingPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val support by features.bandSupport.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var briefing by remember { mutableStateOf(SleepBriefing.enabled(context)) }
    var briefingDays by remember { mutableIntStateOf(SleepBriefing.days(context)) }
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    // Taken back in Android's settings, nothing would arrive: then the switch is off as well.
    val resume = rememberResumeTick()
    val allowed = remember(resume, briefing, permissionDenied) { SleepBriefing.hasPermission(context) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Refused before, Android no longer asks: only its settings can turn it on.
        if (!granted && permissionDenied) context.openAppDetails()
        permissionDenied = !granted
        if (granted) {
            SleepBriefing.setEnabled(context, true)
            briefing = true
        }
    }
    PushedScreen(stringResource(R.string.set_sleep_tracking_title), onBack = { navigator.back() }) {
        item {
            // Sleep tracking switches live in the heart-rate settings; only the ones this band offers are shown.
            BandSettingCard(stringResource(R.string.set_measuring), SettingKind.HEART_RATE, features, { heartDetails(it, HeartPart.SLEEP) }, part = { SleepTrackingSettings.read(it) }) { raw ->
                val sleep = SleepTrackingSettings.read(raw)
                fun save(change: (SleepTrackingSettings) -> SleepTrackingSettings) = features.changeSetting(SettingKind.HEART_RATE) { change(SleepTrackingSettings.read(it)).applyTo(it) }
                if (!sleep.anyOffered) {
                    BandStateRow(BandState.NOT_OFFERED, stringResource(R.string.set_unsupported_plain), stringResource(R.string.settings_state_not_offered_sub), null) {}
                } else {
                    InnerGroup {
                        var first = true
                        sleep.advanced?.let { now ->
                            first = false
                            InnerSwitch(stringResource(R.string.set_sleep_advanced), stringResource(R.string.set_sleep_advanced_sub), checked = now) { on -> save { it.copy(advanced = on) } }
                        }
                        sleep.breathingQuality?.let { now ->
                            if (!first) InnerDivider()
                            first = false
                            InnerSwitch(stringResource(R.string.set_sleep_breathing), stringResource(R.string.set_sleep_breathing_sub), checked = now) { on -> save { it.copy(breathingQuality = on) } }
                        }
                        sleep.respiratoryRate?.let { now ->
                            if (!first) InnerDivider()
                            InnerSwitch(stringResource(R.string.set_sleep_resp_rate), null, checked = now) { on -> save { it.copy(respiratoryRate = on) } }
                        }
                    }
                }
            }
        }
        settingsSection(R.string.sleep_to_band_section) {
            if (support[BandSupport.SLEEP_BACK] != false) row {
                val state by features.settings.collectAsStateWithLifecycle()
                SettingsSwitchRow(
                    stringResource(R.string.sleep_to_band_title),
                    stringResource(R.string.sleep_to_band_sub),
                    checked = state.sendSleepToBand,
                    icon = R.drawable.ic_bedtime,
                ) { on -> features.update { it.copy(sendSleepToBand = on) } }
            }
            row {
                val state by features.settings.collectAsStateWithLifecycle()
                val records by features.settingRecords.collectAsStateWithLifecycle()
                SettingsSwitchRow(
                    stringResource(R.string.phone_use_title),
                    stringResource(R.string.phone_use_sub),
                    checked = state.phoneUseAtBedtime,
                    icon = R.drawable.ic_phone_android,
                    mark = if (PhoneSettings.PHONE_USE in records.proven) null else ({ TestingSeal() }),
                ) { on -> features.update { it.copy(phoneUseAtBedtime = on) } }
            }
            if (support[BandSupport.setting(SettingKind.SLEEP_DIARY_REMINDER)] == true) row {
                SettingsNavRow(stringResource(R.string.diary_ask_title), stringResource(R.string.diary_ask_row_sub), R.drawable.ic_event_note) {
                    navigator.push(Route.SettingsSub(SettingsPage.DIARY_REMINDER))
                }
            }
        }
        settingsSection(R.string.traxk_sleep_briefing_section) {
            row {
                SettingsSwitchRow(
                    stringResource(R.string.traxk_sleep_briefing_title),
                    stringResource(if (permissionDenied || briefing && !allowed) R.string.traxk_sleep_briefing_permission else R.string.traxk_sleep_briefing_subtitle),
                    checked = briefing && allowed,
                    icon = R.drawable.ic_notifications,
                ) { enabled ->
                    if (enabled && !SleepBriefing.hasPermission(context)) {
                        permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        SleepBriefing.setEnabled(context, enabled)
                        briefing = enabled
                        permissionDenied = false
                    }
                }
            }
            row {
                ScheduleDaysRow(
                    title = stringResource(R.string.traxk_sleep_briefing_days),
                    hint = stringResource(R.string.traxk_sleep_briefing_days_hint),
                    days = briefingDays,
                ) { selected -> SleepBriefing.setDays(context, selected); briefingDays = selected }
            }
        }
    }
}

@Composable
internal fun BloodOxygenPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    PushedScreen(stringResource(R.string.set_spo2_title), onBack = { navigator.back() }) {
        item {
            BandSettingCard(null, SettingKind.SPO2, features, tellsAnswer = false) { raw ->
                val spo2 = SpO2Settings.read(raw)
                fun save(change: (SpO2Settings) -> SpO2Settings) = features.changeSetting(SettingKind.SPO2) { change(SpO2Settings.read(it)).applyTo(it) }
                val modes = SpO2Settings.modes(raw)
                val allDayOrNever = 1 !in modes
                if (allDayOrNever) {
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.set_spo2_measure), stringResource(R.string.set_spo2_measure_sub), checked = spo2.mode != 0) { on ->
                            save { it.copy(mode = if (on) 2 else 0) }
                        }
                    }
                } else {
                    Labelled(stringResource(R.string.settings_spo2_when)) {
                        ChoicePills((modes + spo2.mode).distinct().sorted().map { it to stringResource(spo2ModeLabel(it)) }, spo2.mode) { mode -> save { it.copy(mode = mode) } }
                    }
                }
                AnswerLine(SettingKind.SPO2, features) { SpO2Settings.read(it).mode }
                val frequency = SpO2Frequency.read(raw)
                if (spo2.mode != 0 && frequency != null) {
                    val options = (SpO2Frequency.OPTIONS + frequency.minutes).distinct().sorted()
                    Labelled(stringResource(R.string.set_spo2_frequency)) {
                        ChoicePills(options.map { it to stringResource(R.string.set_minutes, it) }, frequency.minutes) { minutes ->
                            features.changeSetting(SettingKind.SPO2) { SpO2Frequency(minutes).applyTo(it) }
                        }
                    }
                    AnswerLine(SettingKind.SPO2, features) { SpO2Frequency.read(it) }
                }
                // A Band 10 tells no limit while the alert is off: back on, it has the one it had here.
                var limit by rememberSaveable { mutableStateOf<Int?>(null) }
                InnerGroup {
                    val needs = when {
                        spo2.mode == 0 -> R.string.set_spo2_low_unmeasured
                        // Read in the program of a Band 10; nobody has read another band's.
                        allDayOrNever -> R.string.set_spo2_low_awake
                        else -> null
                    }
                    InnerSwitch(stringResource(R.string.set_spo2_low), needs?.let { stringResource(it) }, checked = spo2.lowAlert, enabled = spo2.mode != 0) { on ->
                        if (!on) limit = spo2.lowThreshold
                        save { it.copy(lowAlert = on, lowThreshold = limit ?: it.lowThreshold) }
                    }
                }
                if (spo2.lowAlert && spo2.mode != 0) {
                    val options = (SpO2Settings.LOW_THRESHOLDS + spo2.lowThreshold).distinct().sorted()
                    Labelled(stringResource(R.string.set_alert_limit)) {
                        ChoicePills(options.map { it to stringResource(R.string.set_percent, it) }, spo2.lowThreshold) { percent -> save { it.copy(lowThreshold = percent) } }
                    }
                }
                AnswerLine(SettingKind.SPO2, features) { r -> SpO2Settings.read(r).let { s -> s.lowAlert to s.lowThreshold.takeIf { s.lowAlert } } }
            }
        }
    }
}

@Composable
internal fun StressPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    PushedScreen(stringResource(R.string.set_stress_title), onBack = { navigator.back() }) {
        item {
            BandSettingCard(null, SettingKind.STRESS, features) { raw ->
                val stress = StressSettings.read(raw)
                fun save(change: (StressSettings) -> StressSettings) = features.changeSetting(SettingKind.STRESS) { change(StressSettings.read(it)).applyTo(it) }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_stress_all_day), null, checked = stress.allDay) { on -> save { it.copy(allDay = on) } }
                    InnerDivider()
                    InnerSwitch(
                        stringResource(R.string.set_stress_relax),
                        stringResource(R.string.set_stress_relax_sub),
                        checked = stress.relaxReminder,
                        enabled = stress.allDay,
                    ) { on -> save { it.copy(relaxReminder = on) } }
                }
            }
        }
    }
}

/** The switch that has the band measure the light and the movement of each minute. What it measured has a page of its own. */
@Composable
internal fun LightMovementPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val proven = LightCalc.PROOF in records.proven
    PushedScreen(stringResource(R.string.light_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        item(key = "switch") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BandSettingCard(null, SettingKind.LIGHT_AND_MOVEMENT, features) { raw ->
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.light_on), stringResource(R.string.light_on_sub), LightMovementSettings.read(raw).enabled) { on ->
                            features.changeSetting(SettingKind.LIGHT_AND_MOVEMENT) { LightMovementSettings(on).applyTo(it) }
                        }
                    }
                }
                Footnote(stringResource(R.string.light_intro))
            }
        }
        item(key = "measured") {
            RowGroup {
                row {
                    NavRow(stringResource(R.string.light_measured), stringResource(R.string.light_measured_sub), R.drawable.ic_light_mode) {
                        navigator.turnTo(Route.LightMovement()) { it is Route.LightMovement }
                    }
                }
            }
        }
        item(key = "notes") {
            val notes = listOfNotNull(R.string.light_note_when, R.string.light_note_sleeve, R.string.light_note_program, R.string.light_note_unseen.takeIf { !proven })
            Explain(*notes.map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works))
        }
    }
}

/** The hours at which the band asks by itself, every day, whether to fill in the sleep diary. It tells nobody what was tapped: the diary is filled in here. */
@Composable
internal fun DiaryReminderPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val records by features.settingRecords.collectAsStateWithLifecycle()
    val proven = BandSupport.setting(SettingKind.SLEEP_DIARY_REMINDER) in records.proven
    PushedScreen(stringResource(R.string.diary_ask_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        item(key = "hours") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BandSettingCard(null, SettingKind.SLEEP_DIARY_REMINDER, features) { raw -> AskTimes(SleepDiaryReminder.read(raw), features) }
                Footnote(stringResource(R.string.diary_ask_intro))
            }
        }
        item(key = "diary") {
            RowGroup {
                row {
                    NavRow(stringResource(R.string.diary_ask_open), stringResource(R.string.diary_ask_open_sub), R.drawable.ic_bedtime) {
                        navigator.turnTo(Route.Sleep()) { it is Route.Sleep }
                    }
                }
            }
        }
        item(key = "notes") {
            Explain(
                stringResource(R.string.diary_ask_how_buttons),
                stringResource(R.string.diary_ask_how_later),
                stringResource(R.string.diary_ask_how_asleep),
                stringResource(R.string.diary_ask_how_off),
                stringResource(R.string.diary_ask_how_known),
                modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works),
            )
        }
    }
}

/** The switch, and while it is on the hours that go with it. */
@Composable
private fun AskTimes(reminder: SleepDiaryReminder, features: FeaturesViewModel) {
    // The hour being moved, as a minute of the day, or [NO_HOUR] for one to add. Not its place in the list: the band can tell another
    // list while the clock is open.
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    fun put(out: DayTime?, into: DayTime?) {
        if (reminder.replacing(out, into) == reminder) return
        features.changeSetting(SettingKind.SLEEP_DIARY_REMINDER) { SleepDiaryReminder.read(it).replacing(out, into).applyTo(it) }
    }
    InnerGroup {
        InnerSwitch(stringResource(R.string.diary_ask_on), stringResource(R.string.diary_ask_on_sub), reminder.enabled) { features.askForDiary(it) }
        if (reminder.enabled) reminder.times.forEach { time ->
            val hour = formatDayTime(time)
            InnerDivider()
            InnerRow(
                Modifier.heightIn(min = 56.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.set_pick_time)) { picking = time.hour * 60 + time.minute },
                side = { if (reminder.times.size > 1) RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.diary_ask_remove, hour)) { put(time, null) } },
            ) { Text(hour, style = Omb.text.figureS, color = Omb.colors.primary) }
        }
    }
    if (reminder.enabled) {
        if (reminder.times.size < SleepDiaryReminder.MOST) {
            PillButton(stringResource(R.string.diary_ask_add), { picking = NO_HOUR }, style = PillStyle.TONAL, icon = R.drawable.ic_add)
        } else {
            Footnote(stringResource(R.string.diary_ask_full, counted(R.plurals.diary_ask_times, SleepDiaryReminder.MOST)))
        }
    }
    picking?.let { minute ->
        val moved = if (minute == NO_HOUR) null else DayTime(minute / 60, minute % 60)
        val proposed = moved ?: reminder.times.lastOrNull()?.let { DayTime((it.hour + 1) % 24, it.minute) } ?: SleepDiaryReminder.firstTime(null)
        OmbTimePickerDialog(
            hour = proposed.hour,
            minute = proposed.minute,
            onPick = { h, m ->
                picking = null
                put(moved, DayTime(h, m))
            },
            onDismiss = { picking = null },
        )
    }
}

/** What [AskTimes] picks when it is an hour to add. */
private const val NO_HOUR = -1

// ------------------------------------------------------------------ Stand-up and sleep-mode times

/** Which schedule sheet is open from the Settings rows. */
internal enum class ScheduleSheet { STANDING, SLEEP_MODE }

/** The times (and switch) of a scheduled band setting, in a sheet over Settings. */
@Composable
internal fun ScheduleTimesSheet(which: ScheduleSheet, features: FeaturesViewModel, onDismiss: () -> Unit) {
    val kind = if (which == ScheduleSheet.STANDING) SettingKind.STANDING else SettingKind.SLEEP_MODE
    val (state, raw) = rememberBandSetting(kind, features)
    OmbSheet(onDismiss) {
        SheetHead(
            stringResource(if (which == ScheduleSheet.STANDING) R.string.set_stand_title else R.string.set_sleep_on),
            stringResource(if (which == ScheduleSheet.STANDING) R.string.set_stand_on_sub else R.string.set_sleep_on_sub),
        )
        if (raw == null) {
            Box(Modifier.clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp)) {
                when (state) {
                    BandValueState.NO_ANSWER -> BandStateRow(
                        BandState.DIDNT_ANSWER,
                        stringResource(R.string.settings_state_no_answer),
                        stringResource(R.string.settings_state_no_answer_sub),
                        stringResource(R.string.set_try_again),
                    ) { features.retrySetting(kind) }
                    BandValueState.REFUSED -> RefusedRow { features.retrySetting(kind) }
                    BandValueState.READING -> BandStateRow(BandState.LOADING, stringResource(R.string.set_reading), null, null) {}
                    else -> ConnectFirstRow()
                }
            }
        } else if (which == ScheduleSheet.STANDING) {
            val stand = StandingSettings.read(raw)
            fun save(change: (StandingSettings) -> StandingSettings) = features.changeSetting(kind) { change(StandingSettings.read(it)).applyTo(it) }
            InnerGroupOnSheet {
                InnerSwitch(stringResource(R.string.set_stand_on), null, checked = stand.enabled) { on -> save { it.copy(enabled = on) } }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_from), stand.start, enabled = stand.enabled) { time -> save { it.copy(start = time) } }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_until), stand.end, enabled = stand.enabled) { time -> save { it.copy(end = time) } }
            }
            AnswerLine(kind, features) { StandingSettings.read(it) }
            // Shown only on a band that sent the pause times.
            StandingPause.read(raw)?.let { pause ->
                fun savePause(change: (StandingPause) -> StandingPause) = features.changeSetting(kind) { change(StandingPause.read(it) ?: pause).applyTo(it) }
                InnerGroupOnSheet {
                    InnerSwitch(
                        stringResource(R.string.set_stand_pause),
                        stringResource(R.string.set_stand_pause_sub),
                        checked = pause.enabled,
                        enabled = stand.enabled,
                    ) { on -> savePause { it.copy(enabled = on) } }
                    InnerDivider()
                    TimePickRow(stringResource(R.string.set_from), pause.start, enabled = stand.enabled && pause.enabled) { time -> savePause { it.withStart(time) } }
                    InnerDivider()
                    TimePickRow(stringResource(R.string.set_until), pause.end, enabled = stand.enabled && pause.enabled) { time -> savePause { it.withEnd(time) } }
                }
                AnswerLine(kind, features) { StandingPause.read(it) }
            }
        } else {
            val sleep = SleepModeSettings.read(raw)
            fun save(change: (SleepModeSettings) -> SleepModeSettings) = features.changeSetting(kind) { change(SleepModeSettings.read(it)).applyTo(it) }
            InnerGroupOnSheet {
                InnerSwitch(stringResource(R.string.set_sleep_on), null, checked = sleep.enabled) { on -> save { it.copy(enabled = on) } }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_from), sleep.start, enabled = sleep.enabled) { time -> save { it.copy(start = time) } }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_until), sleep.end, enabled = sleep.enabled) { time -> save { it.copy(end = time) } }
            }
            AnswerLine(kind, features) { SleepModeSettings.read(it) }
        }
    }
}

/** On a sheet the group is a card itself, on the container colour. */
@Composable
private fun InnerGroupOnSheet(content: @Composable InnerRows.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer)) {
        CompositionLocalProvider(LocalInnerDivider provides Omb.colors.surface, LocalInnerMargin provides 16.dp) { InnerRows.content() }
    }
}
