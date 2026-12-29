package club.touchtech.openmemeband.ui.control

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.BandPins
import club.touchtech.openmemeband.features.BandSettingsSync
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.ListEdit
import club.touchtech.openmemeband.features.MiscSettingsFeed
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.PinEdit
import club.touchtech.openmemeband.features.SettingChange
import club.touchtech.openmemeband.features.SettingRecords
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.protocol.features.AodSettings
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.BandWidget
import club.touchtech.openmemeband.protocol.features.DayTime
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.GoalsShown
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.LightMovementSettings
import club.touchtech.openmemeband.protocol.features.NightRecordingSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.RaiseToWakeSettings
import club.touchtech.openmemeband.protocol.features.ScreenOnSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SettingValues
import club.touchtech.openmemeband.protocol.features.SleepDiaryReminder
import club.touchtech.openmemeband.protocol.features.SleepModeSettings
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Frequency
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingPause
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.protocol.features.VitalitySettings
import club.touchtech.openmemeband.protocol.features.WidgetList
import club.touchtech.openmemeband.protocol.features.WorkoutHeartRateAlert
import club.touchtech.openmemeband.protocol.features.WorkoutList
import club.touchtech.openmemeband.ui.alerts.clockText
import club.touchtech.openmemeband.ui.band.wornAs
import club.touchtech.openmemeband.ui.settings.dailyGoalsSummary
import club.touchtech.openmemeband.ui.settings.formatDayTime
import club.touchtech.openmemeband.ui.settings.spo2ModeLabel
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.Instant

@Composable
internal fun onOff(on: Boolean): String = stringResource(if (on) R.string.control_on else R.string.settings_off)

/** When something was, inside a sentence on how things stand: "14:02" today, "yesterday, 14:02" or "Mon 21 Dec, 14:02" on another day. */
@Composable
internal fun momentText(millis: Long): String {
    val at = millis / 1000
    val today = Instant.ofEpochSecond(at).atZone(currentZone()).toLocalDate() == currentDate()
    return if (today) timeOfDay(at) else whenText(at, inside = true)
}

@Composable
private fun range(on: Boolean, start: DayTime, end: DayTime): String =
    if (on) stringResource(R.string.today_time_range, formatDayTime(start), formatDayTime(end)) else stringResource(R.string.settings_off)

/** The parts of the heart-rate setting, which three cards share. */
internal enum class HeartPart { MEASURING, ALERTS, SLEEP }

@Composable
internal fun heartDetails(raw: ByteArray, part: HeartPart): List<Pair<String, String>> {
    val own = when (part) {
        HeartPart.MEASURING -> setOf(R.string.set_hr_on, R.string.set_hr_interval)
        HeartPart.ALERTS -> setOf(R.string.set_hr_high, R.string.set_hr_low, R.string.control_workout_alert, R.string.set_hr_irregular)
        HeartPart.SLEEP -> setOf(R.string.set_sleep_advanced, R.string.set_sleep_breathing, R.string.set_sleep_resp_rate)
    }.map { stringResource(it) }
    return bandDetails(SettingKind.HEART_RATE, raw).filter { it.first in own }
}

/** Everything the app can read in one band setting, as name and value. The history shows the lines that differ. */
@Composable
internal fun bandDetails(kind: SettingKind, raw: ByteArray): List<Pair<String, String>> = when (kind) {
    SettingKind.HEART_RATE -> buildList {
        val hr = HeartRateSettings.read(raw)
        add(stringResource(R.string.set_hr_on) to onOff(hr.enabled))
        add(stringResource(R.string.set_hr_interval) to if (hr.intervalMinutes == 0) stringResource(R.string.set_hr_smart) else stringResource(R.string.set_minutes, hr.intervalMinutes))
        add(stringResource(R.string.set_hr_high) to if (hr.highAlert) stringResource(R.string.set_bpm, hr.highThreshold) else stringResource(R.string.settings_off))
        add(stringResource(R.string.set_hr_low) to if (hr.lowAlert) stringResource(R.string.set_bpm, hr.lowThreshold) else stringResource(R.string.settings_off))
        WorkoutHeartRateAlert.read(raw)?.let {
            add(stringResource(R.string.control_workout_alert) to if (it.enabled) stringResource(R.string.set_bpm, it.threshold) else stringResource(R.string.settings_off))
        }
        val sleep = SleepTrackingSettings.read(raw)
        sleep.advanced?.let { add(stringResource(R.string.set_sleep_advanced) to onOff(it)) }
        sleep.breathingQuality?.let { add(stringResource(R.string.set_sleep_breathing) to onOff(it)) }
        sleep.respiratoryRate?.let { add(stringResource(R.string.set_sleep_resp_rate) to onOff(it)) }
        IrregularRhythmSettings.read(raw)?.let { add(stringResource(R.string.set_hr_irregular) to onOff(it.enabled)) }
    }
    SettingKind.SPO2 -> buildList {
        val spo2 = SpO2Settings.read(raw)
        add(stringResource(R.string.settings_spo2_when) to stringResource(spo2ModeLabel(spo2.mode)))
        SpO2Frequency.read(raw)?.let { add(stringResource(R.string.set_spo2_frequency) to stringResource(R.string.set_minutes, it.minutes)) }
        add(stringResource(R.string.set_spo2_low) to if (spo2.lowAlert) stringResource(R.string.set_percent, spo2.lowThreshold) else stringResource(R.string.settings_off))
    }
    SettingKind.STRESS -> StressSettings.read(raw).let {
        listOf(stringResource(R.string.set_stress_all_day) to onOff(it.allDay), stringResource(R.string.set_stress_relax) to onOff(it.relaxReminder))
    }
    SettingKind.STANDING -> buildList {
        val stand = StandingSettings.read(raw)
        add(stringResource(R.string.set_stand_title) to range(stand.enabled, stand.start, stand.end))
        StandingPause.read(raw)?.let { add(stringResource(R.string.set_stand_pause) to range(it.enabled, it.start, it.end)) }
    }
    SettingKind.RAISE_TO_WAKE -> RaiseToWakeSettings.read(raw).let {
        val value = when (it.mode) {
            0 -> stringResource(R.string.set_raise_always)
            1 -> range(true, it.start, it.end)
            else -> stringResource(R.string.settings_off)
        }
        listOf(stringResource(R.string.set_raise_title) to value)
    }
    SettingKind.SLEEP_MODE -> SleepModeSettings.read(raw).let { listOf(stringResource(R.string.set_sleep_on) to range(it.enabled, it.start, it.end)) }
    SettingKind.GOAL_ALERT -> listOf(stringResource(R.string.prof_goal_alert) to onOff(GoalAlertSettings.read(raw).enabled))
    SettingKind.OFF_WRIST_LOCK -> listOf(stringResource(R.string.set_lock) to onOff(OffWristLock.read(raw).enabled))
    SettingKind.ALWAYS_ON_DISPLAY -> AodSettings.read(raw).let {
        listOf(stringResource(R.string.bandsettings_aod_title) to if (it.mode == AodSettings.SCHEDULED) range(true, it.start, it.end) else onOff(it.mode != AodSettings.OFF))
    }
    SettingKind.APP_MENU -> {
        val shown = BandMenu.read(raw).items.count { !it.hidden }
        listOf(stringResource(R.string.bandsettings_layout_apps) to pluralStringResource(R.plurals.control_shown, shown, shown))
    }
    SettingKind.WORKOUT_LIST -> {
        val shown = WorkoutList.read(raw).shownCount
        listOf(stringResource(R.string.bandsettings_layout_workouts) to pluralStringResource(R.plurals.control_shown, shown, shown))
    }
    SettingKind.WIDGETS -> {
        val names = WidgetList.read(raw).widgets.map { widgetName(it) }
        listOf(stringResource(R.string.widgets_title) to names.joinToString().ifEmpty { stringResource(R.string.bandsettings_layout_none) })
    }
    SettingKind.NIGHT_MODE -> emptyList() // no screen of ours changes it
    SettingKind.VITALITY -> VitalitySettings.read(raw).let {
        listOf(stringResource(R.string.gaps_vitality_week) to onOff(it.sevenDay), stringResource(R.string.gaps_vitality_day) to onOff(it.daily))
    }
    SettingKind.GOALS_SHOWN -> {
        val chosen = GoalsShown.read(raw).chosen
        val name = when (chosen) {
            GoalsShown.MOVING -> stringResource(R.string.gaps_goal_moving)
            GoalsShown.STANDING -> stringResource(R.string.gaps_goal_standing)
            else -> stringResource(R.string.no_data)
        }
        listOf(stringResource(R.string.gaps_goal_shown_title) to name)
    }
    SettingKind.SCREEN_ON_NOTIFICATIONS -> listOf(stringResource(R.string.gaps_screen_on) to onOff(ScreenOnSettings.read(raw).enabled))
    SettingKind.NIGHT_RECORDING -> listOf(stringResource(R.string.rec_title) to onOff(NightRecordingSettings.read(raw).enabled))
    SettingKind.LIGHT_AND_MOVEMENT -> listOf(stringResource(R.string.light_title) to onOff(LightMovementSettings.read(raw).enabled))
    SettingKind.SLEEP_DIARY_REMINDER -> SleepDiaryReminder.read(raw).let {
        val times = it.times.map { time -> formatDayTime(time) }.takeIf { all -> it.enabled && all.isNotEmpty() }
        listOf(stringResource(R.string.diary_ask_title) to (times?.joinToString() ?: onOff(it.enabled)))
    }
}

/** The band's own name for [widget], or its number when it has none. */
@Composable
internal fun widgetName(widget: BandWidget): String = widget.name ?: stringResource(R.string.widgets_unnamed, widget.id ushr 16, widget.id and 0xFFFF)

/**
 * The name of what [change] changed. One of the band's settings can hold several of the app's:
 * when only one of those moved, it gets its own name.
 */
internal fun changeTitle(change: SettingChange): Int {
    val general = changeTitle(change.key)
    val old = change.before?.let(::hexBytes) ?: return general
    val new = hexBytes(change.after) ?: return general
    val parts: List<Pair<Int, (ByteArray) -> Any?>> = when (settingKind(change.key)) {
        SettingKind.HEART_RATE -> listOf(
            R.string.set_hr_title to HeartRateSettings::read,
            R.string.set_hr_irregular to IrregularRhythmSettings::read,
            R.string.set_sleep_tracking_title to SleepTrackingSettings::read,
            R.string.control_workout_alert to WorkoutHeartRateAlert::read,
        )
        SettingKind.STANDING -> listOf(R.string.set_stand_title to StandingSettings::read, R.string.set_stand_pause to StandingPause::read)
        else -> return general
    }
    return runCatching { parts.filter { (_, read) -> read(old) != read(new) } }.getOrDefault(emptyList()).singleOrNull()?.first ?: general
}

/** The name of a setting by its [key]. */
internal fun changeTitle(key: String): Int = when (key) {
    PhoneSettings.NOTIFICATIONS -> R.string.control_notifications
    PhoneSettings.SKIP_SCREEN_ON -> R.string.alerts_screen_off
    PhoneSettings.DISMISS -> R.string.alerts_clear_phone
    PhoneSettings.EMOJI_NAMES -> R.string.alerts_emoji_names
    PhoneSettings.LIVE_NOTICES -> R.string.alerts_live_notices
    PhoneSettings.QUIET -> R.string.alerts_quiet
    PhoneSettings.FOLLOW_DND -> R.string.alerts_follow_dnd
    PhoneSettings.CALLS -> R.string.alerts_calls_on
    PhoneSettings.APP_CALLS -> R.string.alerts_app_calls
    PhoneSettings.ANSWER -> R.string.alerts_answer
    PhoneSettings.FIND_PHONE -> R.string.alerts_find_phone
    PhoneSettings.PHONE_ALARM -> R.string.phonealarm_title
    PhoneSettings.SILENT -> R.string.alerts_mute
    PhoneSettings.CALENDAR -> R.string.alerts_calendar
    PhoneSettings.FAVOURITES -> R.string.alerts_favourites
    PhoneSettings.WEATHER -> R.string.bandsettings_weather_on
    PhoneSettings.FAHRENHEIT -> R.string.bandsettings_weather_f
    PhoneSettings.MUSIC -> R.string.bandsettings_music_title
    PhoneSettings.NAVIGATION -> R.string.bandsettings_nav_send
    PhoneSettings.NAVIGATION_OPEN -> R.string.bandsettings_nav_auto
    PhoneSettings.GOALS -> R.string.settings_daily_goals
    PhoneSettings.SEND_GOALS -> R.string.today_goals_send
    PhoneSettings.SEND_SLEEP -> R.string.sleep_to_band_title
    PhoneSettings.SEND_RECORDS -> R.string.wrist_records_title
    PhoneSettings.PHONE_USE -> R.string.phone_use_title
    PhoneSettings.SCREENSHOTS -> R.string.band_shots_title
    PhoneSettings.THEME -> R.string.settings_theme
    PhoneSettings.CONTRAST -> R.string.traxk_contrast
    PhoneSettings.MOTION -> R.string.traxk_motion
    PhoneSettings.TODAY_CLASSIC -> R.string.day_set_classic
    PhoneSettings.TODAY_LIST -> R.string.day_set_list
    PhoneSettings.TODAY_TONE -> R.string.day_set_tone
    PhoneSettings.COUNT_REPS -> R.string.traxk_count_title
    PhoneSettings.moment(MomentSource.CALENDAR) -> R.string.movers_compare_calendar
    PhoneSettings.moment(MomentSource.CALLS) -> R.string.movers_compare_calls
    PhoneSettings.moment(MomentSource.MESSAGES) -> R.string.movers_compare_messages
    PhoneSettings.moment(MomentSource.MUSIC) -> R.string.movers_compare_music
    PhoneSettings.moment(MomentSource.APPS) -> R.string.movers_compare_apps
    PhoneSettings.moment(MomentSource.PLACES) -> R.string.movers_compare_places
    MiscSettingsFeed.WAKE_SCREEN -> R.string.gaps_screen_on
    MiscSettingsFeed.ONLY_LOCKED -> R.string.gaps_only_locked
    MiscSettingsFeed.ONLY_WORN -> R.string.gaps_only_worn
    MiscSettingsFeed.WEARING -> R.string.bandsettings_worn_as
    MiscSettingsFeed.WRIST_DOWN -> R.string.gaps_wrist_down
    BandSettingsSync.IRREGULAR_RHYTHM -> R.string.set_hr_irregular
    BandPins.KEY -> R.string.pin_title
    FeatureHub.LANGUAGE -> R.string.set_language
    FeatureHub.PROFILE -> R.string.settings_profile
    BandListKeys.ALARMS -> R.string.band_alarms
    BandListKeys.DAYS_OFF -> R.string.daysoff_title
    BandListKeys.TASKS -> R.string.band_tasks_title
    BandListKeys.CLOCKS -> R.string.wc_title
    BandListKeys.VIBRATIONS -> R.string.vib_title
    BandListKeys.REPLIES -> R.string.alerts_quick_replies
    BandListKeys.SOS -> R.string.sos_title
    else -> when (settingKind(key)) {
        SettingKind.HEART_RATE -> R.string.set_hr_title
        SettingKind.SPO2 -> R.string.set_spo2_title
        SettingKind.STRESS -> R.string.set_stress_title
        SettingKind.STANDING -> R.string.set_stand_title
        SettingKind.RAISE_TO_WAKE -> R.string.set_raise_title
        SettingKind.SLEEP_MODE -> R.string.set_sleep_on
        SettingKind.GOAL_ALERT -> R.string.settings_goal_alert_title
        SettingKind.OFF_WRIST_LOCK -> R.string.set_lock
        SettingKind.ALWAYS_ON_DISPLAY -> R.string.bandsettings_aod_title
        SettingKind.APP_MENU -> R.string.bandsettings_layout_apps
        SettingKind.WORKOUT_LIST -> R.string.bandsettings_layout_workouts
        SettingKind.WIDGETS -> R.string.widgets_title
        SettingKind.NIGHT_MODE -> R.string.control_night_title
        SettingKind.VITALITY -> R.string.gaps_vitality_title
        SettingKind.GOALS_SHOWN -> R.string.gaps_goal_shown_title
        SettingKind.SCREEN_ON_NOTIFICATIONS -> R.string.gaps_screen_on
        SettingKind.NIGHT_RECORDING -> R.string.rec_title
        SettingKind.LIGHT_AND_MOVEMENT -> R.string.light_title
        SettingKind.SLEEP_DIARY_REMINDER -> R.string.diary_ask_title
        null -> R.string.control_other
    }
}

internal fun settingKind(key: String): SettingKind? = SettingKind.entries.firstOrNull { BandSupport.setting(it) == key }

internal fun hexBytes(text: String): ByteArray? = runCatching { text.hexToByteArray() }.getOrNull()

/** What the band had for [kind] when it was last read. */
internal fun SettingRecords.lastRead(kind: SettingKind): ByteArray? =
    values[BandSupport.setting(kind)]?.let { hexBytes(it.value) }?.takeIf { SettingValues.readable(kind, it) }

/** Whether the band takes the irregular rhythm check and never says if it is on, going by its [heart] rate settings. */
internal fun checksUntold(support: Map<String, Boolean>, heart: ByteArray?): Boolean =
    support[BandSettingsSync.IRREGULAR_RHYTHM] == true && heart != null && IrregularRhythmSettings.read(heart) == null

private val LISTS = setOf(
    BandListKeys.ALARMS, BandListKeys.DAYS_OFF, BandListKeys.TASKS, BandListKeys.CLOCKS, BandListKeys.VIBRATIONS, BandListKeys.REPLIES, BandListKeys.SOS,
)

/** A remembered value in words, for anything that isn't one of the band's byte settings. */
@Composable
internal fun plainValue(key: String, value: String): String = when (key) {
    PhoneSettings.QUIET -> PhoneSettings.quiet(value)?.let { q ->
        if (q.enabled) stringResource(R.string.today_time_range, clockText(q.startMinute), clockText(q.endMinute)) else stringResource(R.string.settings_off)
    } ?: value
    PhoneSettings.GOALS -> dailyGoalsSummary(DailyGoal.decode(value))
    PhoneSettings.THEME -> stringResource(
        when (value) {
            ThemeMode.LIGHT.name -> R.string.settings_theme_light
            ThemeMode.DARK.name -> R.string.settings_theme_dark
            else -> R.string.settings_theme_system
        },
    )
    in LISTS -> stringResource(
        when (value) {
            ListEdit.DELETE.name -> R.string.control_list_deleted
            ListEdit.RESTORE.name -> R.string.control_list_restored
            else -> R.string.control_list_saved
        },
    )
    BandPins.KEY -> stringResource(
        when (PinEdit.valueOf(value)) {
            PinEdit.CREATE -> R.string.pin_created
            PinEdit.CHANGE -> R.string.pin_changed
            PinEdit.REMOVE -> R.string.pin_removed
        },
    )
    MiscSettingsFeed.WEARING -> value.toIntOrNull()?.let { stringResource(wornAs(it)) } ?: value
    else -> onOff(value.toBoolean())
}

/** What a change did, one line per value that moved: "How often: 10 min → 1 min". */
@Composable
internal fun changeLines(key: String, before: String?, after: String): List<String> {
    val kind = settingKind(key)
    if (kind == null) {
        val now = plainValue(key, after)
        return listOf(if (before == null) now else stringResource(R.string.control_from_to, plainValue(key, before), now))
    }
    // Composables can't be called inside runCatching, so check first that the bytes read.
    val new = hexBytes(after)?.takeIf { SettingValues.readable(kind, it) } ?: return emptyList()
    val old = before?.let(::hexBytes)?.takeIf { SettingValues.readable(kind, it) }
    val was = old?.let { bandDetails(kind, it) }.orEmpty().toMap()
    val lines = bandDetails(kind, new).mapNotNull { (name, value) ->
        when {
            was[name] == value -> null
            else -> stringResource(R.string.control_value, name, was[name]?.let { stringResource(R.string.control_from_to, it, value) } ?: value)
        }
    }
    // The order of the band's lists changed, not how many are shown.
    return lines.ifEmpty { listOf(stringResource(R.string.control_reordered)) }
}
