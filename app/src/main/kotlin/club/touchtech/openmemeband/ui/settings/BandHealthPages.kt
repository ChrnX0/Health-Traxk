package club.touchtech.openmemeband.ui.settings

import club.touchtech.openmemeband.ui.alerts.rememberResumeTick
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandSettingsSync
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.SettingRecords
import club.touchtech.openmemeband.health.IrregularRhythmNotice
import club.touchtech.openmemeband.health.SleepBriefing
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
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
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.control.AnswerText
import club.touchtech.openmemeband.ui.control.HeartPart
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.checksUntold
import club.touchtech.openmemeband.ui.control.deliveryLine
import club.touchtech.openmemeband.ui.control.heartDetails
import club.touchtech.openmemeband.ui.control.lastRead
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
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
            BandSettingCard(stringResource(R.string.set_hr_title), SettingKind.HEART_RATE, features, { heartDetails(it, HeartPart.MEASURING) }, tellsAnswer = false) { raw ->
                val hr = HeartRateSettings.read(raw)
                fun save(v: HeartRateSettings) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_on), null, checked = hr.enabled) { save(hr.copy(enabled = it)) }
                }
                if (hr.enabled) {
                    ChoiceLabel(stringResource(R.string.set_hr_interval))
                    val intervals = (HeartRateSettings.INTERVALS + hr.intervalMinutes).distinct().sorted()
                    ChoicePills(
                        intervals.map { it to if (it == 0) stringResource(R.string.set_hr_smart) else stringResource(R.string.set_minutes, it) },
                        hr.intervalMinutes,
                    ) { save(hr.copy(intervalMinutes = it)) }
                }
                AnswerLine(SettingKind.HEART_RATE, features) { r -> HeartRateSettings.read(r).let { it.enabled to it.intervalMinutes } }
            }
        }
        item {
            BandSettingCard(stringResource(R.string.settings_hr_alerts), SettingKind.HEART_RATE, features, { heartDetails(it, HeartPart.ALERTS) }, tellsAnswer = false) { raw ->
                val hr = HeartRateSettings.read(raw)
                fun save(v: HeartRateSettings) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                if (hr.alertsStopped) {
                    // Turning the measuring on isn't enough when it would come back every 30 minutes.
                    val rare = hr.intervalMinutes > HeartRateSettings.ALERTS_EVERY
                    StatusBanner(
                        Tone.WARN,
                        Indicator.DOT,
                        stringResource(R.string.set_hr_alerts_stopped),
                        if (hr.enabled) stringResource(R.string.set_hr_alerts_rare, hr.intervalMinutes) else stringResource(R.string.set_hr_alerts_unmeasured),
                        if (rare) stringResource(R.string.set_hr_measure_every, HeartRateSettings.ALERTS_EVERY) else stringResource(R.string.set_hr_measure),
                        onAction = { save(hr.copy(enabled = true, intervalMinutes = if (rare) HeartRateSettings.ALERTS_EVERY else hr.intervalMinutes)) },
                        under = true,
                    )
                }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_high), stringResource(R.string.set_hr_high_sub), checked = hr.highAlert) { save(hr.copy(highAlert = it)) }
                }
                if (hr.highAlert) {
                    // The value the band has now is always there, even one that is no longer offered.
                    val options = (HeartRateSettings.HIGH_THRESHOLDS + hr.highThreshold).distinct().sorted()
                    ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, hr.highThreshold) { save(hr.copy(highThreshold = it)) }
                }
                AnswerLine(SettingKind.HEART_RATE, features) { r -> HeartRateSettings.read(r).let { it.highAlert to it.highThreshold } }
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_hr_low), null, checked = hr.lowAlert) { save(hr.copy(lowAlert = it)) }
                }
                if (hr.lowAlert) {
                    val options = (HeartRateSettings.LOW_THRESHOLDS + hr.lowThreshold).distinct().sorted()
                    ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, hr.lowThreshold) { save(hr.copy(lowThreshold = it)) }
                }
                AnswerLine(SettingKind.HEART_RATE, features) { r -> HeartRateSettings.read(r).let { it.lowAlert to it.lowThreshold } }
                // Shown only on a band that has it.
                WorkoutHeartRateAlert.read(raw)?.let { workout ->
                    fun save(v: WorkoutHeartRateAlert) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.control_workout_alert), stringResource(R.string.set_hr_workout_sub), checked = workout.enabled) { save(workout.copy(enabled = it)) }
                    }
                    if (workout.enabled) {
                        val options = (WorkoutHeartRateAlert.THRESHOLDS + workout.threshold).distinct().sorted()
                        ChoicePills(options.map { it to stringResource(R.string.set_bpm, it) }, workout.threshold) { save(workout.copy(threshold = it)) }
                    }
                    AnswerLine(SettingKind.HEART_RATE, features) { WorkoutHeartRateAlert.read(it) }
                }
                // Shown only on a band that offers the check.
                IrregularRhythmSettings.read(raw)?.let { rhythm ->
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.set_hr_irregular), stringResource(R.string.set_hr_irregular_sub), checked = rhythm.enabled) {
                            features.writeSetting(SettingKind.HEART_RATE, IrregularRhythmSettings(it).applyTo(raw))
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
    var permissionDenied by remember { mutableStateOf(false) }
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
            BandSettingCard(stringResource(R.string.set_sleep_tracking_title), SettingKind.HEART_RATE, features, { heartDetails(it, HeartPart.SLEEP) }, part = { SleepTrackingSettings.read(it) }) { raw ->
                val sleep = SleepTrackingSettings.read(raw)
                fun save(v: SleepTrackingSettings) = features.writeSetting(SettingKind.HEART_RATE, v.applyTo(raw))
                if (!sleep.anyOffered) {
                    BandStateRow(BandState.NOT_OFFERED, stringResource(R.string.set_unsupported_plain), stringResource(R.string.settings_state_not_offered_sub), null) {}
                } else {
                    InnerGroup {
                        var first = true
                        sleep.advanced?.let { on ->
                            first = false
                            InnerSwitch(stringResource(R.string.set_sleep_advanced), stringResource(R.string.set_sleep_advanced_sub), checked = on) { save(sleep.copy(advanced = it)) }
                        }
                        sleep.breathingQuality?.let { on ->
                            if (!first) InnerDivider()
                            first = false
                            InnerSwitch(stringResource(R.string.set_sleep_breathing), stringResource(R.string.set_sleep_breathing_sub), checked = on) { save(sleep.copy(breathingQuality = it)) }
                        }
                        sleep.respiratoryRate?.let { on ->
                            if (!first) InnerDivider()
                            InnerSwitch(stringResource(R.string.set_sleep_resp_rate), null, checked = on) { save(sleep.copy(respiratoryRate = it)) }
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
            BandSettingCard(stringResource(R.string.set_spo2_title), SettingKind.SPO2, features, tellsAnswer = false) { raw ->
                val spo2 = SpO2Settings.read(raw)
                fun save(v: SpO2Settings) = features.writeSetting(SettingKind.SPO2, v.applyTo(raw))
                val modes = SpO2Settings.modes(raw)
                val allDayOrNever = 1 !in modes
                if (allDayOrNever) {
                    InnerGroup {
                        InnerSwitch(stringResource(R.string.set_spo2_measure), stringResource(R.string.set_spo2_measure_sub), checked = spo2.mode != 0) {
                            save(spo2.copy(mode = if (it) 2 else 0))
                        }
                    }
                } else {
                    ChoiceLabel(stringResource(R.string.settings_spo2_when))
                    ChoicePills((modes + spo2.mode).distinct().sorted().map { it to stringResource(spo2ModeLabel(it)) }, spo2.mode) { save(spo2.copy(mode = it)) }
                }
                AnswerLine(SettingKind.SPO2, features) { SpO2Settings.read(it).mode }
                val frequency = SpO2Frequency.read(raw)
                if (spo2.mode != 0 && frequency != null) {
                    ChoiceLabel(stringResource(R.string.set_spo2_frequency))
                    val options = (SpO2Frequency.OPTIONS + frequency.minutes).distinct().sorted()
                    ChoicePills(options.map { it to stringResource(R.string.set_minutes, it) }, frequency.minutes) {
                        features.writeSetting(SettingKind.SPO2, SpO2Frequency(it).applyTo(raw))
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
                        save(spo2.copy(lowAlert = on, lowThreshold = limit ?: spo2.lowThreshold))
                    }
                }
                if (spo2.lowAlert && spo2.mode != 0) {
                    val options = (SpO2Settings.LOW_THRESHOLDS + spo2.lowThreshold).distinct().sorted()
                    ChoicePills(options.map { it to stringResource(R.string.set_percent, it) }, spo2.lowThreshold) { save(spo2.copy(lowThreshold = it)) }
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
            BandSettingCard(stringResource(R.string.set_stress_title), SettingKind.STRESS, features) { raw ->
                val stress = StressSettings.read(raw)
                fun save(v: StressSettings) = features.writeSetting(SettingKind.STRESS, v.applyTo(raw))
                InnerGroup {
                    InnerSwitch(stringResource(R.string.set_stress_all_day), null, checked = stress.allDay) { save(stress.copy(allDay = it)) }
                    InnerDivider()
                    InnerSwitch(
                        stringResource(R.string.set_stress_relax),
                        stringResource(R.string.set_stress_relax_sub),
                        checked = stress.relaxReminder,
                        enabled = stress.allDay,
                    ) { save(stress.copy(relaxReminder = it)) }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Stand-up and sleep-mode times

/** Which schedule sheet is open from the Settings rows. */
internal enum class ScheduleSheet { STANDING, SLEEP_MODE }

/** The times (and switch) of a scheduled band setting, in a sheet over Settings. */
@Composable
internal fun ScheduleTimesSheet(which: ScheduleSheet, features: FeaturesViewModel, onDismiss: () -> Unit) {
    val kind = if (which == ScheduleSheet.STANDING) SettingKind.STANDING else SettingKind.SLEEP_MODE
    val (state, raw) = rememberBandSetting(kind, features)
    OmbSheet(onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                stringResource(if (which == ScheduleSheet.STANDING) R.string.set_stand_title else R.string.set_sleep_on),
                style = Omb.text.sheetTitle,
                color = Omb.colors.text,
            )
            Text(
                stringResource(if (which == ScheduleSheet.STANDING) R.string.set_stand_on_sub else R.string.set_sleep_on_sub),
                style = Omb.text.body,
                color = Omb.colors.textSecondary,
            )
        }
        if (raw == null) {
            when (state) {
                BandValueState.NO_ANSWER -> BandStateRow(
                    BandState.DIDNT_ANSWER,
                    stringResource(R.string.settings_state_no_answer),
                    stringResource(R.string.settings_state_no_answer_sub),
                    stringResource(R.string.set_try_again),
                ) { features.retrySetting(kind) }
                BandValueState.REFUSED -> RefusedRow { features.retrySetting(kind) }
                BandValueState.READING, BandValueState.CONNECTING -> BandStateRow(BandState.LOADING, stringResource(R.string.set_reading), null, null) {}
                else -> ConnectFirstRow()
            }
        } else if (which == ScheduleSheet.STANDING) {
            val stand = StandingSettings.read(raw)
            fun save(v: StandingSettings) = features.writeSetting(kind, v.applyTo(raw))
            InnerGroupOnSheet {
                InnerSwitch(stringResource(R.string.set_stand_on), null, checked = stand.enabled) { save(stand.copy(enabled = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_from), stand.start, enabled = stand.enabled) { save(stand.copy(start = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_until), stand.end, enabled = stand.enabled) { save(stand.copy(end = it)) }
            }
            AnswerLine(kind, features) { StandingSettings.read(it) }
            // Shown only on a band that sent the pause times.
            StandingPause.read(raw)?.let { pause ->
                fun savePause(v: StandingPause) = features.writeSetting(kind, v.applyTo(raw))
                InnerGroupOnSheet {
                    InnerSwitch(
                        stringResource(R.string.set_stand_pause),
                        stringResource(R.string.set_stand_pause_sub),
                        checked = pause.enabled,
                        enabled = stand.enabled,
                    ) { savePause(pause.copy(enabled = it)) }
                    InnerDivider()
                    TimePickRow(stringResource(R.string.set_from), pause.start, enabled = stand.enabled && pause.enabled) { savePause(pause.withStart(it)) }
                    InnerDivider()
                    TimePickRow(stringResource(R.string.set_until), pause.end, enabled = stand.enabled && pause.enabled) { savePause(pause.withEnd(it)) }
                }
                AnswerLine(kind, features) { StandingPause.read(it) }
            }
        } else {
            val sleep = SleepModeSettings.read(raw)
            fun save(v: SleepModeSettings) = features.writeSetting(kind, v.applyTo(raw))
            InnerGroupOnSheet {
                InnerSwitch(stringResource(R.string.set_sleep_on), null, checked = sleep.enabled) { save(sleep.copy(enabled = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_from), sleep.start, enabled = sleep.enabled) { save(sleep.copy(start = it)) }
                InnerDivider()
                TimePickRow(stringResource(R.string.set_until), sleep.end, enabled = sleep.enabled) { save(sleep.copy(end = it)) }
            }
            AnswerLine(kind, features) { SleepModeSettings.read(it) }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** On a sheet (surface) the inner group sits on the container colour instead. */
@Composable
private fun InnerGroupOnSheet(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(OmbShapes.inner).background(Omb.colors.surfaceContainer)) {
        CompositionLocalProvider(LocalInnerDivider provides Omb.colors.surface) { content() }
    }
}
