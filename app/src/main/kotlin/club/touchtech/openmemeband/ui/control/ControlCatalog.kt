package club.touchtech.openmemeband.ui.control

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.airsense.AirSenseReader
import club.touchtech.openmemeband.data.CameraButton
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.BandPins
import club.touchtech.openmemeband.features.BandSettingsSync
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.FeatureHub
import club.touchtech.openmemeband.features.FeatureState
import club.touchtech.openmemeband.features.MiscSettingsFeed
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.features.PhoneSettings
import club.touchtech.openmemeband.features.SettingChange
import club.touchtech.openmemeband.features.SettingRecords
import club.touchtech.openmemeband.features.TraxkBandApp
import club.touchtech.openmemeband.health.DailySummary
import club.touchtech.openmemeband.health.LightCalc
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.health.cpapProofs
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.proof
import club.touchtech.openmemeband.protocol.features.BandMenu
import club.touchtech.openmemeband.protocol.features.GoalAlertSettings
import club.touchtech.openmemeband.protocol.features.GoalsShown
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.IrregularRhythmSettings
import club.touchtech.openmemeband.protocol.features.MiscSettings
import club.touchtech.openmemeband.protocol.features.NightRecordingSettings
import club.touchtech.openmemeband.protocol.features.OffWristLock
import club.touchtech.openmemeband.protocol.features.ScreenOnSettings
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SettingValues
import club.touchtech.openmemeband.protocol.features.SleepDiaryReminder
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Frequency
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StandingPause
import club.touchtech.openmemeband.protocol.features.StandingSettings
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.sounds.NIGHT_HEARD
import club.touchtech.openmemeband.tv.TvFeature
import club.touchtech.openmemeband.ui.alerts.Access
import club.touchtech.openmemeband.ui.band.awayText
import club.touchtech.openmemeband.ui.bandsettings.otherCities
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.movers.access
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.omron.icon
import club.touchtech.openmemeband.ui.omron.title
import club.touchtech.openmemeband.ui.recordings.RecordingNeed
import club.touchtech.openmemeband.ui.settings.heartRateSummary
import club.touchtech.openmemeband.ui.settings.profileSummary
import club.touchtech.openmemeband.ui.settings.sleepTrackingSummary
import club.touchtech.openmemeband.ui.settings.spo2Summary
import club.touchtech.openmemeband.ui.settings.stressSummary
import java.util.Locale

/** The sections of the Control tab, in order. */
internal enum class ControlGroup(@StringRes val title: Int, @StringRes val hint: Int, @DrawableRes val icon: Int) {
    SCREEN(R.string.control_group_screen, R.string.control_group_screen_sub, R.drawable.ic_watch),
    ALERTS(R.string.control_group_alerts, R.string.control_group_alerts_sub, R.drawable.ic_vibration),
    MEASURES(R.string.control_group_measures, R.string.control_group_measures_sub, R.drawable.ic_monitor_heart),
    CARRIES(R.string.control_group_carries, R.string.control_group_carries_sub, R.drawable.ic_event_note),
    YOU(R.string.control_group_you, R.string.control_group_you_sub, R.drawable.ic_accessibility),
    CONNECTION(R.string.control_group_connection, R.string.control_group_connection_sub, R.drawable.ic_bluetooth),
    APP(R.string.control_group_app, R.string.control_group_app_sub, R.drawable.ic_phone_android),
}

/** What the rows need to know, gathered once by the tab. */
internal class ControlFacts(
    val s: FeatureState,
    val live: Map<SettingKind, ByteArray>,
    val misc: MiscSettings,
    val records: SettingRecords,
    val support: Map<String, Boolean>,
    val connected: Boolean,
    val vibrationPatterns: Boolean,
    /** False once the band has said that its alarms don't go by days off. */
    val daysOff: Boolean,
    /** What Android keeps from the app. */
    val denied: Set<Access>,
    /** The myAir account. */
    val cpap: MyAirSyncer.State,
    /** The CPAP itself, when it is paired with this phone. */
    val airSense: AirSenseReader.State,
    /** The person's own scale and blood pressure monitor. */
    val omron: Map<OmronModel, OmronReader.State>,
) {
    /** What the band has now, or had when it was last read. */
    fun raw(kind: SettingKind): ByteArray? = live[kind] ?: records.lastRead(kind)

    /** The band's value as sent on this connection: the only thing a switch may write over. */
    fun now(kind: SettingKind): ByteArray? = live[kind]?.takeIf { connected }
}

/** A setting that is only on or off, so its row can carry the switch. [read] is null while it can't be changed. */
internal class Flip(val read: (ControlFacts) -> Boolean?, val write: (FeaturesViewModel, ControlFacts, Boolean) -> Unit)

/** Where tapping the row goes. */
internal sealed interface Opens {
    data class Screen(val route: Route) : Opens
    data object Goals : Opens
    data object Standing : Opens
    data object SleepMode : Opens
    data object SendLanguage : Opens
    data object EraseBand : Opens

    /** Nothing to open: the row flips its switch. */
    data object Nothing : Opens
}

internal class ControlItem(
    val id: String,
    @StringRes val title: Int,
    val group: ControlGroup,
    @DrawableRes val icon: Int,
    /** Other words people use for it, for the search. */
    @StringRes val words: Int,
    val opens: Opens = Opens.Nothing,
    /** Shown in its group. The others live on a screen that the group already lists, and turn up in the search. */
    val listed: Boolean = true,
    /** The band's own setting behind it, when there is one. */
    val kind: SettingKind? = null,
    /** Its key in the remembered values and the change history. */
    val key: String? = kind?.let(BandSupport::setting),
    /** Sent to the band with no way to read it back: its key in [SettingRecords.deliveries]. */
    val delivery: String? = null,
    /** The piece of the bytes this row is about, when one setting feeds several rows. */
    val part: ((ByteArray) -> Any?)? = null,
    /** Never seen working on this band's firmware; the seal goes once [SettingRecords.proven] has this key. */
    val proof: String? = null,
    /** The same for a row with more than one thing to prove: the seal stays until each has been. */
    val proofs: (ControlFacts) -> List<String> = { listOfNotNull(proof) },
    val visible: (ControlFacts) -> Boolean = { true },
    /** Why it is missing, for the search. */
    @StringRes val missing: Int = R.string.control_missing,
    val flip: Flip? = null,
    /** Where a band whose menu the app knows has it: such a band takes it only there. */
    val wrist: OnlyOnBand? = null,
    /** On, and still nothing comes of it: Android doesn't allow what it needs. The row says so instead of its value. */
    val blocked: (ControlFacts) -> Boolean = { false },
    val value: (@Composable (ControlFacts) -> String?)? = null,
) {
    val onPhone: Boolean get() = key != null && key in PhoneSettings.byKey

    fun testing(f: ControlFacts): Boolean = proofs(f).any { it !in f.records.proven }

    /** [wrist] on this band. */
    fun onWrist(f: ControlFacts): OnlyOnBand? = wrist?.takeIf { knowsMenu(f) }

    /** The last change that touched this row. */
    fun lastChange(f: ControlFacts): SettingChange? = f.records.changes.firstOrNull { it.key == key && (part == null || it.touches(part)) }
}

/** Whether this band's own menu is the one that the app knows line by line. */
private fun knowsMenu(f: ControlFacts): Boolean = f.support[BandSupport.OWN_MENU] == true

/** Whether this change was to what [part] reads. Several settings share one message, and a change to one isn't news about the others. */
internal fun SettingChange.touches(part: (ByteArray) -> Any?): Boolean = before == null || pieceOf(before, part) != pieceOf(after, part)

private fun pieceOf(hex: String, part: (ByteArray) -> Any?): Any? = hexBytes(hex)?.let { raw -> runCatching { part(raw) }.getOrNull() }

/** Whether the band had what [change] asked for when it was last read, in [part] or in all of it. Null when there is nothing to compare. */
internal fun SettingRecords.hasTaken(change: SettingChange, part: ((ByteArray) -> Any?)?): Boolean? {
    val now = values[change.key]?.value ?: return null
    val kind = settingKind(change.key) ?: return now == change.after
    if (part != null) return pieceOf(now, part) == pieceOf(change.after, part)
    return SettingValues.same(kind, hexBytes(now) ?: return null, hexBytes(change.after) ?: return null)
}

private fun page(p: SettingsPage) = Opens.Screen(Route.SettingsSub(p))

/** A setting that is [on] and has to wait for [access], for each one of them. */
private fun without(vararg access: Access, on: (FeatureState) -> Boolean): (ControlFacts) -> Boolean = { f -> access.any { it in f.denied } && on(f.s) }

/** A switch the phone keeps. */
private fun phoneFlip(key: String): Flip {
    val setting = PhoneSettings.byKey.getValue(key)
    return Flip({ setting.get(it.s).toBoolean() }) { vm, _, on -> vm.update { setting.set(it, on.toString()) } }
}

private fun bandFlip(kind: SettingKind, read: (ByteArray) -> Boolean?, write: (ByteArray, Boolean) -> ByteArray) =
    Flip({ f -> f.now(kind)?.let(read) }) { vm, _, on -> vm.changeSetting(kind) { write(it, on) } }

private fun miscFlip(read: (MiscSettings) -> Boolean?, change: (Boolean) -> MiscSettings) =
    Flip({ f -> read(f.misc)?.takeIf { f.connected } }) { vm, _, on -> vm.writeScreenOptions(change(on)) }

private fun bandValue(kind: SettingKind, text: @Composable (ByteArray) -> String): @Composable (ControlFacts) -> String? =
    { f -> f.raw(kind)?.let { text(it) } }

/** The first value of a setting that has only one worth a row. */
private fun oneValue(kind: SettingKind) = bandValue(kind) { bandDetails(kind, it).firstOrNull()?.second.orEmpty() }

/** One of the person's own devices. No switch turns it on: its page says first what that changes for the app that reads it today. */
private fun omronItem(model: OmronModel, @StringRes words: Int) = ControlItem(
    model.proof, model.title, ControlGroup.CONNECTION, model.icon, words, Opens.Screen(Route.Omron(model)), proof = model.proof,
    value = {
        val state = it.omron.getValue(model)
        when {
            state.trouble?.unpaired == true -> stringResource(R.string.omron_row_again)
            state.trouble == OmronTrouble.ASKS -> stringResource(R.string.omron_row_asks)
            state.paired && state.person == null -> stringResource(R.string.omron_row_person)
            else -> onOff(state.on)
        }
    },
)

private fun MiscSettings.text(key: String): String? = when (key) {
    MiscSettingsFeed.WAKE_SCREEN -> wakeScreen
    MiscSettingsFeed.ONLY_LOCKED -> onlyWhenLocked
    MiscSettingsFeed.ONLY_WORN -> onlyWhenWorn
    MiscSettingsFeed.WRIST_DOWN -> whenWristDown
    MiscSettingsFeed.WEARING -> wearingMode
    else -> null
}?.toString()

private fun miscValue(key: String): @Composable (ControlFacts) -> String? =
    { f -> (f.misc.text(key) ?: f.records.values[key]?.value)?.let { plainValue(key, it) } }

private fun offers(kind: SettingKind): (ControlFacts) -> Boolean = { it.raw(kind) != null || it.support[BandSupport.setting(kind)] == true }

/** Shown until it is known that the band has nothing of the kind. */
private fun unlessMissing(key: String): (ControlFacts) -> Boolean = { it.support[key] != false }

/** Every setting of the app and of the band, once each. */
internal object ControlCatalog {
    const val WAKE = "wake"
    const val THEME = "theme"
    const val HEALTH_CONNECT = "health_connect"
    const val GPS = "gps"
    const val SENSITIVE_LOCK = "app_lock"
    const val SLEEP_WIDGET = "sleep_widget"
    const val MORNING = "morning"
    const val UPDATES = "updates"
    const val CONNECTION = "connection"
    const val AUTOMATIONS = "automations"
    const val ALERTS = "alerts"
    const val WEATHER = "weather"
    const val TASKS = "tasks"
    const val CLOCKS = "clocks"
    const val DATA = "data"
    const val DEVELOPER = "developer"

    /** What the app changes, on this band or on others. */
    private val ours: List<ControlItem> = listOf(
        // ---------------------------------------------------------------- Screen
        ControlItem("faces", R.string.band_row_faces, ControlGroup.SCREEN, R.drawable.ic_nav_band, R.string.control_words_faces, Opens.Screen(Route.FacesApps), listed = false),
        ControlItem("photo_face", R.string.photo_face_title, ControlGroup.SCREEN, R.drawable.ic_image, R.string.control_words_photo_face, Opens.Screen(Route.PhotoFace), proof = BandListKeys.PHOTO_FACE),
        ControlItem(
            "layout", R.string.bandsettings_layout_title, ControlGroup.SCREEN, R.drawable.ic_tune, R.string.control_words_layout, Opens.Screen(Route.BandLayout),
            kind = SettingKind.APP_MENU,
            value = bandValue(SettingKind.APP_MENU) { raw ->
                val shown = BandMenu.read(raw).items.count { !it.hidden }
                counted(R.plurals.control_apps_shown, shown)
            },
        ),
        ControlItem(
            "workout_list", R.string.bandsettings_layout_workouts, ControlGroup.SCREEN, R.drawable.ic_fitness_center, R.string.control_words_workout_list, Opens.Screen(Route.BandLayout),
            listed = false, kind = SettingKind.WORKOUT_LIST,
            visible = unlessMissing(BandSupport.setting(SettingKind.WORKOUT_LIST)), missing = R.string.control_no_workout_list, value = oneValue(SettingKind.WORKOUT_LIST),
        ),
        ControlItem(
            "widgets", R.string.widgets_title, ControlGroup.SCREEN, R.drawable.ic_apps, R.string.control_words_widgets, Opens.Screen(Route.BandWidgets),
            kind = SettingKind.WIDGETS, proof = BandSupport.setting(SettingKind.WIDGETS),
            value = { f -> oneValue(SettingKind.WIDGETS)(f) ?: stringResource(R.string.control_widgets_sub) },
        ),
        ControlItem(
            "lock", R.string.set_lock, ControlGroup.SCREEN, R.drawable.ic_lock, R.string.control_words_lock, Opens.Screen(Route.DisplayLock),
            kind = SettingKind.OFF_WRIST_LOCK,
            visible = { it.support[BandSupport.PIN] != true },
            flip = bandFlip(SettingKind.OFF_WRIST_LOCK, { OffWristLock.read(it).enabled }) { raw, on -> OffWristLock.read(raw).withEnabled(on) },
            value = oneValue(SettingKind.OFF_WRIST_LOCK),
        ),
        // The same of a band that locks by having a PIN. No switch: on needs a PIN, and off throws it away.
        ControlItem(
            "pin", R.string.set_lock, ControlGroup.SCREEN, R.drawable.ic_lock, R.string.control_words_lock, Opens.Screen(Route.DisplayLock),
            kind = SettingKind.OFF_WRIST_LOCK, key = BandPins.KEY, proof = BandPins.PROOF,
            visible = { it.support[BandSupport.PIN] == true }, value = oneValue(SettingKind.OFF_WRIST_LOCK),
        ),
        ControlItem(
            "worn", R.string.bandsettings_worn_as, ControlGroup.SCREEN, R.drawable.ic_watch, R.string.control_words_worn, Opens.Screen(Route.DisplayLock),
            key = MiscSettingsFeed.WEARING, proof = MiscSettingsFeed.WEARING,
            visible = { MiscSettingsFeed.WEARING in it.records.values }, value = miscValue(MiscSettingsFeed.WEARING),
        ),
        ControlItem(
            "language", R.string.set_language, ControlGroup.SCREEN, R.drawable.ic_translate, R.string.control_words_language, Opens.SendLanguage,
            delivery = FeatureHub.LANGUAGE, value = { stringResource(R.string.control_language_sub) },
        ),
        ControlItem(
            "screenshots", R.string.band_shots_title, ControlGroup.SCREEN, R.drawable.ic_image, R.string.control_words_screenshots, Opens.Screen(Route.DisplayLock),
            key = PhoneSettings.SCREENSHOTS, proof = "screenshots",
            visible = unlessMissing(BandSupport.SCREENSHOTS), missing = R.string.control_no_screenshots, flip = phoneFlip(PhoneSettings.SCREENSHOTS),
        ),
        ControlItem(
            "raise", R.string.set_raise_title, ControlGroup.SCREEN, R.drawable.ic_brightness_high, R.string.control_words_raise, Opens.Screen(Route.DisplayLock),
            kind = SettingKind.RAISE_TO_WAKE, visible = offers(SettingKind.RAISE_TO_WAKE), wrist = OnlyOnBand.RAISE, value = oneValue(SettingKind.RAISE_TO_WAKE),
        ),
        ControlItem(
            "aod", R.string.bandsettings_aod_title, ControlGroup.SCREEN, R.drawable.ic_brightness_high, R.string.control_words_aod, Opens.Screen(Route.DisplayLock),
            kind = SettingKind.ALWAYS_ON_DISPLAY, visible = offers(SettingKind.ALWAYS_ON_DISPLAY), wrist = OnlyOnBand.ALWAYS_ON, value = oneValue(SettingKind.ALWAYS_ON_DISPLAY),
        ),
        // A Band 10 has none, on the wrist either: whoever looks for one is told of what comes closest.
        ControlItem(
            "night", R.string.control_night_title, ControlGroup.SCREEN, R.drawable.ic_dark_mode, R.string.control_words_night, listed = false,
            visible = ::knowsMenu, wrist = OnlyOnBand.DND, value = { stringResource(R.string.control_no_night) },
        ),
        ControlItem(
            "only_on_band", R.string.only_band_title, ControlGroup.SCREEN, R.drawable.ic_settings, R.string.control_words_only_on_band, Opens.Screen(Route.OnlyOnBand()),
            visible = ::knowsMenu, missing = R.string.only_band_unknown, value = { stringResource(R.string.only_band_sub) },
        ),

        // ---------------------------------------------------------------- Alerts and touch
        ControlItem(AUTOMATIONS, R.string.rules_title, ControlGroup.ALERTS, R.drawable.ic_bolt, R.string.control_words_automations, Opens.Screen(Route.Automations)),
        ControlItem("wrist_questions", R.string.wrist_title, ControlGroup.ALERTS, R.drawable.ic_check_circle, R.string.control_words_wrist, Opens.Screen(Route.WristQuestions), value = { stringResource(R.string.wrist_row_sub) }),
        ControlItem(
            "diary_reminder", R.string.diary_ask_title, ControlGroup.ALERTS, R.drawable.ic_event_note, R.string.control_words_diary_reminder, page(SettingsPage.DIARY_REMINDER),
            kind = SettingKind.SLEEP_DIARY_REMINDER, proof = BandSupport.setting(SettingKind.SLEEP_DIARY_REMINDER), visible = offers(SettingKind.SLEEP_DIARY_REMINDER),
            // Not by bandFlip: the first hour comes from the nights on the phone.
            flip = Flip({ it.now(SettingKind.SLEEP_DIARY_REMINDER)?.let { raw -> SleepDiaryReminder.read(raw).enabled } }) { features, _, on -> features.askForDiary(on) },
            value = oneValue(SettingKind.SLEEP_DIARY_REMINDER),
        ),
        ControlItem(ALERTS, R.string.band_row_alerts, ControlGroup.ALERTS, R.drawable.ic_notifications, R.string.control_words_alerts, Opens.Screen(Route.Alerts), blocked = without(Access.NOTIFICATIONS) { it.notificationsOn }),
        ControlItem("alarms", R.string.band_alarms, ControlGroup.ALERTS, R.drawable.ic_alarm, R.string.control_words_alarms, Opens.Screen(Route.Alarms), listed = false),
        ControlItem(
            "days_off", R.string.daysoff_title, ControlGroup.ALERTS, R.drawable.ic_calendar_today, R.string.control_words_days_off, Opens.Screen(Route.DaysOff), listed = false,
            proof = BandListKeys.DAYS_OFF, visible = { it.daysOff }, value = { stringResource(R.string.daysoff_row_sub) },
        ),
        ControlItem(
            WAKE, R.string.gaps_screen_on, ControlGroup.ALERTS, R.drawable.ic_brightness_high, R.string.control_words_screen_on, Opens.Screen(Route.Alerts),
            kind = SettingKind.SCREEN_ON_NOTIFICATIONS, proof = BandSupport.setting(SettingKind.SCREEN_ON_NOTIFICATIONS),
            visible = { it.raw(SettingKind.SCREEN_ON_NOTIFICATIONS) != null },
            flip = bandFlip(SettingKind.SCREEN_ON_NOTIFICATIONS, { ScreenOnSettings.read(it).enabled }) { raw, on -> ScreenOnSettings(on).applyTo(raw) },
            value = oneValue(SettingKind.SCREEN_ON_NOTIFICATIONS),
        ),
        // The same switch, on a band that keeps it with its general settings instead.
        ControlItem(
            "wake_misc", R.string.gaps_screen_on, ControlGroup.ALERTS, R.drawable.ic_brightness_high, R.string.control_words_screen_on, Opens.Screen(Route.Alerts),
            key = MiscSettingsFeed.WAKE_SCREEN, proof = MiscSettingsFeed.WAKE_SCREEN,
            visible = { it.raw(SettingKind.SCREEN_ON_NOTIFICATIONS) == null && MiscSettingsFeed.WAKE_SCREEN in it.records.values },
            flip = miscFlip({ it.wakeScreen }) { MiscSettings(wakeScreen = it) }, value = miscValue(MiscSettingsFeed.WAKE_SCREEN),
        ),
        ControlItem(
            "only_locked", R.string.gaps_only_locked, ControlGroup.ALERTS, R.drawable.ic_lock, R.string.control_words_only_locked, Opens.Screen(Route.Alerts),
            key = MiscSettingsFeed.ONLY_LOCKED, proof = MiscSettingsFeed.ONLY_LOCKED, visible = { MiscSettingsFeed.ONLY_LOCKED in it.records.values },
            flip = miscFlip({ it.onlyWhenLocked }) { MiscSettings(onlyWhenLocked = it) }, value = miscValue(MiscSettingsFeed.ONLY_LOCKED),
        ),
        ControlItem(
            "only_worn", R.string.gaps_only_worn, ControlGroup.ALERTS, R.drawable.ic_watch, R.string.control_words_only_worn, Opens.Screen(Route.Alerts),
            key = MiscSettingsFeed.ONLY_WORN, proof = MiscSettingsFeed.ONLY_WORN, visible = { MiscSettingsFeed.ONLY_WORN in it.records.values },
            flip = miscFlip({ it.onlyWhenWorn }) { MiscSettings(onlyWhenWorn = it) }, value = miscValue(MiscSettingsFeed.ONLY_WORN),
        ),
        ControlItem(
            "wrist_down", R.string.gaps_wrist_down, ControlGroup.ALERTS, R.drawable.ic_visibility_off, R.string.control_words_wrist_down, Opens.Screen(Route.Alerts),
            key = MiscSettingsFeed.WRIST_DOWN, proof = MiscSettingsFeed.WRIST_DOWN, visible = { MiscSettingsFeed.WRIST_DOWN in it.records.values },
            flip = miscFlip({ it.whenWristDown }) { MiscSettings(whenWristDown = it) }, value = miscValue(MiscSettingsFeed.WRIST_DOWN),
        ),
        ControlItem(
            "vibrations", R.string.vib_title, ControlGroup.ALERTS, R.drawable.ic_vibration, R.string.control_words_vibrations, Opens.Screen(Route.Vibrations),
            proof = BandListKeys.VIBRATIONS, visible = { it.vibrationPatterns }, missing = R.string.control_missing_offline, value = { stringResource(R.string.vib_row_sub) },
        ),
        ControlItem(
            "quiet", R.string.alerts_quiet, ControlGroup.ALERTS, R.drawable.ic_bedtime, R.string.control_words_quiet, Opens.Screen(Route.Alerts), listed = false,
            key = PhoneSettings.QUIET,
            flip = Flip({ it.s.quietHours.enabled }) { vm, _, on -> vm.update { it.copy(quietHours = it.quietHours.copy(enabled = on)) } },
            value = { plainValue(PhoneSettings.QUIET, PhoneSettings.byKey.getValue(PhoneSettings.QUIET).get(it.s)) },
        ),
        phoneSwitch("screen_off", R.string.alerts_screen_off, ControlGroup.ALERTS, R.drawable.ic_visibility_off, R.string.control_words_screen_off, PhoneSettings.SKIP_SCREEN_ON, Route.Alerts),
        phoneSwitch("dismiss", R.string.alerts_clear_phone, ControlGroup.ALERTS, R.drawable.ic_check_circle, R.string.control_words_dismiss, PhoneSettings.DISMISS, Route.Alerts),
        phoneSwitch("emoji_names", R.string.alerts_emoji_names, ControlGroup.ALERTS, R.drawable.ic_mood, R.string.control_words_emoji, PhoneSettings.EMOJI_NAMES, Route.Alerts),
        phoneSwitch("live_notices", R.string.alerts_live_notices, ControlGroup.ALERTS, R.drawable.ic_notifications_active, R.string.control_words_live, PhoneSettings.LIVE_NOTICES, Route.Alerts,
            proof = PhoneSettings.LIVE_NOTICES, visible = { it.support[BandSupport.LIVE_NOTICES] == true }),
        phoneSwitch("follow_dnd", R.string.alerts_follow_dnd, ControlGroup.ALERTS, R.drawable.ic_notifications, R.string.control_words_dnd, PhoneSettings.FOLLOW_DND, Route.Alerts),
        phoneSwitch("find_phone", R.string.alerts_find_phone, ControlGroup.ALERTS, R.drawable.ic_phone_android, R.string.control_words_find_phone, PhoneSettings.FIND_PHONE, Route.Alerts),
        // These need an Android permission, which their own screen asks for.
        phoneValue("calls", R.string.alerts_calls_on, ControlGroup.ALERTS, R.drawable.ic_phone, R.string.control_words_calls, PhoneSettings.CALLS, Route.Alerts, blocked = without(Access.CALLS) { it.callsOn }),
        phoneValue("app_calls", R.string.alerts_app_calls, ControlGroup.ALERTS, R.drawable.ic_phone, R.string.control_words_app_calls, PhoneSettings.APP_CALLS, Route.Alerts, blocked = without(Access.CALLS, Access.NOTIFICATIONS) { it.callsOn && it.appCallsOn }),
        phoneValue("answer", R.string.alerts_answer, ControlGroup.ALERTS, R.drawable.ic_phone, R.string.control_words_answer, PhoneSettings.ANSWER, Route.Alerts),
        phoneValue("phone_alarm", R.string.phonealarm_title, ControlGroup.ALERTS, R.drawable.ic_alarm, R.string.control_words_phone_alarm, PhoneSettings.PHONE_ALARM, Route.PhoneAlarm, proof = PhoneSettings.PHONE_ALARM),
        phoneValue("mute", R.string.alerts_mute, ControlGroup.ALERTS, R.drawable.ic_notifications_active, R.string.control_words_mute, PhoneSettings.SILENT, Route.Alerts),
        ControlItem("replies", R.string.alerts_quick_replies, ControlGroup.ALERTS, R.drawable.ic_sms, R.string.control_words_replies, Opens.Screen(Route.QuickReplies), listed = false),
        ControlItem("rules", R.string.alerts_rules_row_title, ControlGroup.ALERTS, R.drawable.ic_tune, R.string.control_words_rules, Opens.Screen(Route.AppRulesList), listed = false),
        ControlItem("sos", R.string.sos_title, ControlGroup.ALERTS, R.drawable.ic_shield, R.string.control_words_sos, Opens.Screen(Route.SosContacts), listed = false,
            visible = { it.support[BandSupport.SOS] == true }, missing = R.string.control_no_sos),
        ControlItem("off_wrist_rule", R.string.control_off_wrist_rule, ControlGroup.ALERTS, R.drawable.ic_watch, R.string.control_words_off_wrist_rule, Opens.Screen(Route.Automations), listed = false,
            visible = unlessMissing(BandSupport.OFF_WRIST), missing = R.string.control_no_off_wrist),

        // ---------------------------------------------------------------- What the band measures
        ControlItem(
            "heart", R.string.set_hr_title, ControlGroup.MEASURES, R.drawable.ic_favorite, R.string.control_words_heart, page(SettingsPage.HEART_RATE),
            kind = SettingKind.HEART_RATE, part = { HeartRateSettings.read(it) }, value = bandValue(SettingKind.HEART_RATE) { heartRateSummary(it) },
        ),
        ControlItem(
            "rhythm", R.string.set_hr_irregular, ControlGroup.MEASURES, R.drawable.ic_monitor_heart, R.string.control_words_rhythm, page(SettingsPage.HEART_RATE),
            kind = SettingKind.HEART_RATE, part = { IrregularRhythmSettings.read(it) }, proof = BandSettingsSync.IRREGULAR_RHYTHM,
            visible = { f -> f.raw(SettingKind.HEART_RATE)?.let { IrregularRhythmSettings.read(it) } != null },
            flip = bandFlip(SettingKind.HEART_RATE, { IrregularRhythmSettings.read(it)?.enabled }) { raw, on -> IrregularRhythmSettings(on).applyTo(raw) },
            value = bandValue(SettingKind.HEART_RATE) { onOff(IrregularRhythmSettings.read(it)?.enabled == true) },
        ),
        // The same on a band that takes it and never says whether it is on: what shows is the last choice made here.
        ControlItem(
            "rhythm_untold", R.string.set_hr_irregular, ControlGroup.MEASURES, R.drawable.ic_monitor_heart, R.string.control_words_rhythm, page(SettingsPage.HEART_RATE),
            key = BandSettingsSync.IRREGULAR_RHYTHM, delivery = BandSettingsSync.IRREGULAR_RHYTHM, proof = BandSettingsSync.IRREGULAR_RHYTHM,
            visible = { f -> checksUntold(f.support, f.raw(SettingKind.HEART_RATE)) },
            flip = Flip({ f -> f.now(SettingKind.HEART_RATE)?.let { f.records.chosen(BandSettingsSync.IRREGULAR_RHYTHM).toBoolean() } }) { vm, _, on -> vm.writeRhythm(on) },
            value = { f -> f.records.chosen(BandSettingsSync.IRREGULAR_RHYTHM)?.let { onOff(it.toBoolean()) } ?: stringResource(R.string.control_never_on) },
        ),
        ControlItem(
            "sleep", R.string.set_sleep_tracking_title, ControlGroup.MEASURES, R.drawable.ic_bedtime, R.string.control_words_sleep, page(SettingsPage.SLEEP_TRACKING),
            kind = SettingKind.HEART_RATE, part = { SleepTrackingSettings.read(it) }, value = bandValue(SettingKind.HEART_RATE) { sleepTrackingSummary(it) },
        ),
        // Without a switch: its page says what it costs, and what else has to be on.
        ControlItem(
            "night_recording", R.string.rec_title, ControlGroup.MEASURES, R.drawable.ic_waves, R.string.control_words_night_recording, Opens.Screen(Route.NightRecordings),
            kind = SettingKind.NIGHT_RECORDING, proof = RecordingSyncer.PROOF, visible = offers(SettingKind.NIGHT_RECORDING),
            value = { f ->
                f.raw(SettingKind.NIGHT_RECORDING)?.let { raw ->
                    val on = NightRecordingSettings.read(raw).enabled
                    RecordingNeed.entries.firstOrNull { on && it.missing(f::raw) }?.let { stringResource(it.title) } ?: onOff(on)
                }
            },
        ),
        ControlItem(
            "spo2", R.string.set_spo2_title, ControlGroup.MEASURES, R.drawable.ic_water_drop, R.string.control_words_spo2, page(SettingsPage.BLOOD_OXYGEN),
            kind = SettingKind.SPO2, part = { SpO2Settings.read(it) }, value = bandValue(SettingKind.SPO2) { spo2Summary(it) },
        ),
        ControlItem(
            "spo2_frequency", R.string.control_spo2_frequency, ControlGroup.MEASURES, R.drawable.ic_schedule, R.string.control_words_spo2_frequency, page(SettingsPage.BLOOD_OXYGEN), listed = false,
            kind = SettingKind.SPO2, part = { SpO2Frequency.read(it) }, proof = BandSettingsSync.SPO2_FREQUENCY,
            visible = { f -> f.raw(SettingKind.SPO2)?.let { SpO2Frequency.read(it) } != null },
            value = bandValue(SettingKind.SPO2) { raw -> SpO2Frequency.read(raw)?.let { stringResource(R.string.set_minutes, it.minutes) }.orEmpty() },
        ),
        ControlItem(
            "stress", R.string.set_stress_title, ControlGroup.MEASURES, R.drawable.ic_self_improvement, R.string.control_words_stress, page(SettingsPage.STRESS),
            kind = SettingKind.STRESS, value = bandValue(SettingKind.STRESS) { stressSummary(it) },
        ),
        // Without a switch: its page says what it costs.
        ControlItem(
            "light", R.string.light_title, ControlGroup.MEASURES, R.drawable.ic_light_mode, R.string.control_words_light, page(SettingsPage.LIGHT_MOVEMENT),
            kind = SettingKind.LIGHT_AND_MOVEMENT, proof = LightCalc.PROOF, visible = offers(SettingKind.LIGHT_AND_MOVEMENT), value = oneValue(SettingKind.LIGHT_AND_MOVEMENT),
        ),
        ControlItem(
            "standing", R.string.set_stand_title, ControlGroup.MEASURES, R.drawable.ic_directions_walk, R.string.control_words_standing, Opens.Standing,
            kind = SettingKind.STANDING, part = { StandingSettings.read(it) },
            flip = bandFlip(SettingKind.STANDING, { StandingSettings.read(it).enabled }) { raw, on -> StandingSettings.read(raw).copy(enabled = on).applyTo(raw) },
            value = oneValue(SettingKind.STANDING),
        ),
        ControlItem(
            "standing_pause", R.string.set_stand_pause, ControlGroup.MEASURES, R.drawable.ic_pause, R.string.control_words_standing_pause, Opens.Standing, listed = false,
            kind = SettingKind.STANDING, part = { StandingPause.read(it) }, proof = BandSettingsSync.STANDING_PAUSE,
            visible = { f -> f.raw(SettingKind.STANDING)?.let { StandingPause.read(it) } != null },
            value = bandValue(SettingKind.STANDING) { bandDetails(SettingKind.STANDING, it).last().second },
        ),
        ControlItem(
            "sleep_mode", R.string.set_sleep_on, ControlGroup.MEASURES, R.drawable.ic_dark_mode, R.string.control_words_sleep_mode, Opens.SleepMode,
            kind = SettingKind.SLEEP_MODE, visible = offers(SettingKind.SLEEP_MODE), wrist = OnlyOnBand.SLEEP_MODE, value = oneValue(SettingKind.SLEEP_MODE),
        ),
        phoneSwitch("send_sleep", R.string.sleep_to_band_title, ControlGroup.MEASURES, R.drawable.ic_bedtime, R.string.control_words_send_sleep, PhoneSettings.SEND_SLEEP, Route.SettingsSub(SettingsPage.SLEEP_TRACKING), proof = "send_sleep",
            visible = unlessMissing(BandSupport.SLEEP_BACK), missing = R.string.control_no_sleep_back),
        phoneSwitch("phone_use", R.string.phone_use_title, ControlGroup.MEASURES, R.drawable.ic_phone_android, R.string.control_words_phone_use, PhoneSettings.PHONE_USE, Route.SettingsSub(SettingsPage.SLEEP_TRACKING), proof = PhoneSettings.PHONE_USE),
        phoneSwitch("count_reps", R.string.traxk_count_title, ControlGroup.MEASURES, R.drawable.ic_repeat, R.string.control_words_count_reps, PhoneSettings.COUNT_REPS, Route.TraxkBand, proof = TraxkBandApp.COUNTED),
        ControlItem("briefing", R.string.traxk_sleep_briefing_title, ControlGroup.MEASURES, R.drawable.ic_notifications, R.string.control_words_briefing, page(SettingsPage.SLEEP_TRACKING), listed = false),
        ControlItem("sensors", R.string.traxk_sensor_title, ControlGroup.MEASURES, R.drawable.ic_tune, R.string.control_words_sensors, page(SettingsPage.SENSOR_PROFILES), value = { stringResource(R.string.traxk_sensor_row_sub) }),

        // ---------------------------------------------------------------- What the band carries
        ControlItem(TASKS, R.string.band_tasks_title, ControlGroup.CARRIES, R.drawable.ic_check_circle, R.string.control_words_tasks, Opens.Screen(Route.Tasks)),
        ControlItem(CLOCKS, R.string.wc_title, ControlGroup.CARRIES, R.drawable.ic_public, R.string.control_words_clocks, Opens.Screen(Route.WorldClocks)),
        ControlItem(WEATHER, R.string.band_row_weather, ControlGroup.CARRIES, R.drawable.ic_cloud, R.string.control_words_weather, Opens.Screen(Route.WeatherMusic)),
        ControlItem(
            "weather_cities", R.string.weather_cities_title, ControlGroup.CARRIES, R.drawable.ic_public, R.string.control_words_weather_cities, Opens.Screen(Route.WeatherMusic), listed = false,
            proof = BandListKeys.CITIES, value = { otherCities(it.s) },
        ),
        phoneSwitch("fahrenheit", R.string.bandsettings_weather_f, ControlGroup.CARRIES, R.drawable.ic_thermostat, R.string.control_words_fahrenheit, PhoneSettings.FAHRENHEIT, Route.WeatherMusic),
        phoneValue("music", R.string.bandsettings_music_title, ControlGroup.CARRIES, R.drawable.ic_music_note, R.string.control_words_music, PhoneSettings.MUSIC, Route.WeatherMusic, blocked = without(Access.NOTIFICATIONS) { it.musicOn }),
        ControlItem(
            "navigation", R.string.bandsettings_nav_title, ControlGroup.CARRIES, R.drawable.ic_navigation, R.string.control_words_navigation, Opens.Screen(Route.Navigation),
            key = PhoneSettings.NAVIGATION, flip = phoneFlip(PhoneSettings.NAVIGATION), blocked = without(Access.NOTIFICATIONS) { it.navOn },
            value = { stringResource(R.string.bandsettings_nav_send) },
        ),
        phoneSwitch("navigation_open", R.string.bandsettings_nav_auto, ControlGroup.CARRIES, R.drawable.ic_navigation, R.string.control_words_navigation, PhoneSettings.NAVIGATION_OPEN, Route.Navigation),
        ControlItem("qr", R.string.control_qr_title, ControlGroup.CARRIES, R.drawable.ic_qr_code, R.string.control_words_qr, Opens.Screen(Route.QrCodes), value = { stringResource(R.string.control_qr_sub) }),
        // The band's own remote: there is nothing to turn on, only Android's leave to see to.
        ControlItem("camera_button", R.string.camera_button_title, ControlGroup.CARRIES, R.drawable.ic_image, R.string.control_words_camera_button, page(SettingsPage.CAMERA_BUTTON),
            proof = CameraButton.PROOF, value = { stringResource(R.string.camera_button_sub) }),
        ControlItem("tv", R.string.tv_title, ControlGroup.CARRIES, R.drawable.ic_tv, R.string.control_words_tv, Opens.Screen(Route.TvRemote),
            proof = TvFeature.PROOF, value = { stringResource(R.string.tv_sub) }),
        phoneValue("calendar", R.string.alerts_calendar, ControlGroup.CARRIES, R.drawable.ic_calendar_today, R.string.control_words_calendar, PhoneSettings.CALENDAR, Route.Alerts, blocked = without(Access.CALENDAR) { it.calendarOn }),
        ControlItem(
            "favourites", R.string.alerts_favourites, ControlGroup.CARRIES, R.drawable.ic_contacts, R.string.control_words_favourites, Opens.Screen(Route.FavouriteContacts), listed = false,
            key = PhoneSettings.FAVOURITES, blocked = without(Access.CONTACTS) { it.favouritesOn },
            visible = unlessMissing(BandSupport.FAVOURITES), missing = R.string.control_no_favourites, value = { onOff(it.s.favouritesOn) },
        ),
        // No switch in the row: what goes can't be taken back, and the page says so and what it is.
        ControlItem(
            "wrist_records", R.string.wrist_records_title, ControlGroup.CARRIES, R.drawable.ic_trophy, R.string.control_words_wrist_records, page(SettingsPage.WRIST_RECORDS),
            key = PhoneSettings.SEND_RECORDS, proof = "send_records", value = { onOff(it.s.sendRecordsToBand) },
        ),
        ControlItem(
            "cycle", R.string.cycle_title, ControlGroup.CARRIES, R.drawable.ic_water_drop, R.string.control_words_cycle, Opens.Screen(Route.Cycle),
            visible = { FeatureHub.cycleAllowed(it.s) }, missing = R.string.control_no_cycle,
        ),

        // ---------------------------------------------------------------- You
        ControlItem(
            "goals", R.string.settings_daily_goals, ControlGroup.YOU, R.drawable.ic_target, R.string.control_words_goals, Opens.Goals,
            key = PhoneSettings.GOALS, value = { plainValue(PhoneSettings.GOALS, PhoneSettings.byKey.getValue(PhoneSettings.GOALS).get(it.s)) },
        ),
        ControlItem(
            "profile", R.string.settings_profile, ControlGroup.YOU, R.drawable.ic_accessibility, R.string.control_words_profile, page(SettingsPage.PROFILE),
            delivery = FeatureHub.PROFILE, value = { profileSummary(it.s.profile) },
        ),
        ControlItem(
            "goal_alert", R.string.prof_goal_alert, ControlGroup.YOU, R.drawable.ic_vibration, R.string.control_words_goal_alert, page(SettingsPage.PROFILE),
            kind = SettingKind.GOAL_ALERT,
            flip = bandFlip(SettingKind.GOAL_ALERT, { GoalAlertSettings.read(it).enabled }) { raw, on -> GoalAlertSettings.read(raw).copy(enabled = on).applyTo(raw) },
            value = oneValue(SettingKind.GOAL_ALERT),
        ),
        ControlItem(
            "goals_shown", R.string.gaps_goal_shown_title, ControlGroup.YOU, R.drawable.ic_flag, R.string.control_words_goals_shown, page(SettingsPage.PROFILE),
            kind = SettingKind.GOALS_SHOWN, proof = BandSupport.setting(SettingKind.GOALS_SHOWN),
            visible = { f -> f.raw(SettingKind.GOALS_SHOWN)?.let { GoalsShown.read(it).canChoose } == true }, value = oneValue(SettingKind.GOALS_SHOWN),
        ),
        ControlItem(
            "vitality", R.string.gaps_vitality_title, ControlGroup.YOU, R.drawable.ic_bolt, R.string.control_words_vitality, page(SettingsPage.PROFILE),
            kind = SettingKind.VITALITY, proof = BandSupport.setting(SettingKind.VITALITY), visible = { it.raw(SettingKind.VITALITY) != null },
            value = bandValue(SettingKind.VITALITY) { raw -> bandDetails(SettingKind.VITALITY, raw).map { (name, value) -> stringResource(R.string.control_value, name, value) }.joinToString("\u00A0· ") },
        ),
        ControlItem(
            "send_goals", R.string.today_goals_send, ControlGroup.YOU, R.drawable.ic_send, R.string.control_words_send_goals, Opens.Goals, listed = false,
            key = PhoneSettings.SEND_GOALS, value = { onOff(it.s.sendGoalsToBand) },
        ),
        ControlItem("intake", R.string.intake_title, ControlGroup.YOU, R.drawable.ic_local_cafe, R.string.control_words_intake, Opens.Screen(Route.Intake)),
        ControlItem("health_links", R.string.links_title, ControlGroup.YOU, R.drawable.ic_straighten, R.string.control_words_links, Opens.Screen(Route.HealthLinks)),
        ControlItem("health_weeks", R.string.side_title, ControlGroup.YOU, R.drawable.ic_calendar_today, R.string.control_words_side, Opens.Screen(Route.HealthWeeks)),
        ControlItem("health_heart", R.string.le8_title, ControlGroup.YOU, R.drawable.ic_favorite, R.string.le8_control_words, Opens.Screen(Route.HealthHeart)),
        ControlItem("life_modes", R.string.mode_title, ControlGroup.YOU, R.drawable.ic_event_note, R.string.control_words_mode, Opens.Screen(Route.LifeModes), value = { stringResource(R.string.mode_row_sub) }),
        ControlItem(
            "heart_movers", R.string.movers_title, ControlGroup.YOU, R.drawable.ic_favorite, R.string.control_words_movers, Opens.Screen(Route.HeartMovers),
            value = { f -> stringResource(R.string.movers_sources_on, MomentSource.entries.count { it in f.s.moments && it.access !in f.denied }, MomentSource.entries.size) },
        ),
        momentItem(MomentSource.CALENDAR, R.drawable.ic_calendar_today, R.string.control_words_movers_calendar),
        momentItem(MomentSource.CALLS, R.drawable.ic_phone, R.string.control_words_movers_calls),
        momentItem(MomentSource.MESSAGES, R.drawable.ic_sms, R.string.control_words_movers_messages),
        momentItem(MomentSource.MUSIC, R.drawable.ic_music_note, R.string.control_words_movers_music),
        momentItem(MomentSource.APPS, R.drawable.ic_apps, R.string.control_words_movers_apps),
        momentItem(MomentSource.PLACES, R.drawable.ic_gps_fixed, R.string.control_words_movers_places),
        ControlItem("goal_pauses", R.string.control_goal_pauses, ControlGroup.YOU, R.drawable.ic_pause, R.string.control_words_goal_pauses, Opens.Screen(Route.GoalPauses), listed = false),

        // ---------------------------------------------------------------- Connection and data
        ControlItem(CONNECTION, R.string.settings_connection_hub_title, ControlGroup.CONNECTION, R.drawable.ic_bluetooth, R.string.control_words_connection, page(SettingsPage.CONNECTION)),
        ControlItem(HEALTH_CONNECT, R.string.h_hc_title, ControlGroup.CONNECTION, R.drawable.ic_sync, R.string.control_words_health_connect, page(SettingsPage.HEALTH_CONNECT)),
        ControlItem("other_apps", R.string.hcx_others_title, ControlGroup.CONNECTION, R.drawable.ic_apps, R.string.control_words_other_apps, page(SettingsPage.OTHER_APPS), value = { stringResource(R.string.control_other_apps_sub) }),
        ControlItem(
            "night_sounds", R.string.sounds_title, ControlGroup.MEASURES, R.drawable.ic_graphic_eq, R.string.control_words_night_sounds, Opens.Screen(Route.NightSounds),
            proofs = { listOf(NIGHT_HEARD) },
        ),
        ControlItem(
            "cpap", R.string.cpap_title, ControlGroup.CONNECTION, R.drawable.ic_air, R.string.control_words_cpap, Opens.Screen(Route.Cpap),
            proofs = { cpapProofs(it.airSense.paired, it.cpap.signedIn) },
            value = {
                when {
                    it.airSense.trouble?.unpaired == true -> stringResource(R.string.omron_row_again)
                    it.cpap.signedIn && it.cpap.trouble?.stops == true -> stringResource(R.string.cpap_row_again)
                    else -> onOff(it.airSense.paired || it.cpap.signedIn)
                }
            },
        ),
        omronItem(OmronModel.SCALE, R.string.control_words_omron_scale),
        omronItem(OmronModel.PRESSURE, R.string.control_words_omron_monitor),
        ControlItem(DATA, R.string.settings_data_hub_title, ControlGroup.CONNECTION, R.drawable.ic_history, R.string.control_words_data, page(SettingsPage.DATA_BACKUPS)),
        ControlItem("drive", R.string.traxk_drive_title, ControlGroup.CONNECTION, R.drawable.ic_upload_file, R.string.control_words_drive, page(SettingsPage.DRIVE_BACKUP), listed = false),
        ControlItem("import", R.string.h_import_title, ControlGroup.CONNECTION, R.drawable.ic_download, R.string.control_words_import, page(SettingsPage.IMPORT_MI_FITNESS), listed = false),
        ControlItem("condition", R.string.traxk_band_state_title, ControlGroup.CONNECTION, R.drawable.ic_battery_charging, R.string.control_words_condition, page(SettingsPage.BAND_CONDITION), value = { stringResource(R.string.traxk_band_state_row_sub) }),
        ControlItem(
            "band_use", R.string.band_use_title, ControlGroup.CONNECTION, R.drawable.ic_watch, R.string.control_words_band_use, page(SettingsPage.BAND_USE),
            proof = BandListKeys.USAGE, value = { stringResource(R.string.band_use_row_sub) },
        ),
        ControlItem("answers", R.string.traxk_fwmap_title, ControlGroup.CONNECTION, R.drawable.ic_check_circle, R.string.control_words_answers, page(SettingsPage.FIRMWARE_MAP), value = { stringResource(R.string.traxk_fwmap_row_sub) }),
        // Its row in the group is a card of its own, below the others.
        ControlItem(
            "erase", R.string.band_erase_row, ControlGroup.CONNECTION, R.drawable.ic_delete_outline, R.string.control_words_erase, Opens.EraseBand, listed = false,
            value = { if (it.connected) stringResource(R.string.band_erase_row_sub) else awayText(R.string.band_connect_to_erase) },
        ),

        // ---------------------------------------------------------------- The app
        ControlItem(THEME, R.string.settings_theme, ControlGroup.APP, R.drawable.ic_dark_mode, R.string.control_words_theme),
        ControlItem("contrast", R.string.traxk_contrast, ControlGroup.APP, R.drawable.ic_visibility, R.string.control_words_contrast, flip = phoneFlip(PhoneSettings.CONTRAST), value = { stringResource(R.string.traxk_contrast_sub) }),
        ControlItem("motion", R.string.traxk_motion, ControlGroup.APP, R.drawable.ic_waves, R.string.control_words_motion, flip = phoneFlip(PhoneSettings.MOTION), value = { stringResource(R.string.traxk_motion_sub) }),
        ControlItem("today_list", R.string.day_set_list, ControlGroup.APP, R.drawable.ic_event_note, R.string.control_words_day_list, flip = phoneFlip(PhoneSettings.TODAY_LIST).let { flip -> Flip({ f -> flip.read(f).takeIf { !f.s.todayClassic } }, flip.write) }, value = { stringResource(if (it.s.todayClassic) R.string.day_set_list_unused else R.string.day_set_list_sub) }),
        ControlItem("today_classic", R.string.day_set_classic, ControlGroup.APP, R.drawable.ic_nav_today, R.string.control_words_day_classic, flip = phoneFlip(PhoneSettings.TODAY_CLASSIC), value = { stringResource(R.string.day_set_classic_sub) }),
        ControlItem(SENSITIVE_LOCK, R.string.phase10_lock_title, ControlGroup.APP, R.drawable.ic_lock, R.string.control_words_app_lock),
        ControlItem(SLEEP_WIDGET, R.string.traxk_widget_setting, ControlGroup.APP, R.drawable.ic_visibility, R.string.control_words_sleep_widget),
        ControlItem(MORNING, R.string.traxk_morning_notif_title, ControlGroup.APP, R.drawable.ic_bedtime, R.string.control_words_morning),
        ControlItem(
            "daily_summary", R.string.daily_row, ControlGroup.APP, R.drawable.ic_event_note, R.string.control_words_daily_summary, Opens.Screen(Route.NoteSettings),
            value = { stringResource(if (DailySummary.enabled(LocalContext.current)) R.string.daily_on else R.string.daily_off) },
        ),
        ControlItem(
            "note_notice", R.string.notes_notice_switch, ControlGroup.APP, R.drawable.ic_notifications_active, R.string.control_words_note_notice, Opens.Screen(Route.NoteSettings),
            listed = false,
        ),
        ControlItem(GPS, R.string.h_gps_title, ControlGroup.APP, R.drawable.ic_gps_fixed, R.string.control_words_gps),
        ControlItem("guidance", R.string.traxk_guide_title, ControlGroup.APP, R.drawable.ic_help_outline, R.string.control_words_guidance, page(SettingsPage.GUIDANCE), value = { stringResource(R.string.traxk_guide_sub) }),
        ControlItem(UPDATES, R.string.upd_section, ControlGroup.APP, R.drawable.ic_download, R.string.control_words_updates, page(SettingsPage.UPDATES)),
        ControlItem(DEVELOPER, R.string.settings_developer_hub_title, ControlGroup.APP, R.drawable.ic_tune, R.string.control_words_developer, page(SettingsPage.DEVELOPER)),
    )

    /** What only the band changes, for the search: after all of [ours], for among equals what can be done here comes first. */
    private val theirs: List<ControlItem> = OnlyOnBand.entries.filter { thing -> ours.none { it.kind != null && it.wrist == thing } }.map { thing ->
        ControlItem(
            "only_" + thing.name.lowercase(Locale.ROOT), thing.row, thing.group, thing.icon, thing.words, listed = false,
            visible = ::knowsMenu, missing = R.string.only_band_unknown, wrist = thing, value = { stringResource(thing.what) },
        )
    }

    val items: List<ControlItem> = ours + theirs

    /** What the search goes through: everything, once per name. */
    fun searchable(f: ControlFacts, updates: Boolean): List<ControlItem> = items
        .filter { (it.id != UPDATES || updates) }
        .groupBy { it.title }
        .values
        .map { same -> same.firstOrNull { it.visible(f) } ?: same.first() }

    private fun phoneSwitch(
        id: String, title: Int, group: ControlGroup, icon: Int, words: Int, key: String, route: Route, proof: String? = null,
        visible: (ControlFacts) -> Boolean = { true }, missing: Int = R.string.control_missing,
    ) = ControlItem(id, title, group, icon, words, Opens.Screen(route), listed = false, key = key, proof = proof, visible = visible, missing = missing, flip = phoneFlip(key))

    /** What the pulse is compared with. */
    private fun momentItem(source: MomentSource, icon: Int, words: Int) = PhoneSettings.moment(source).let { key ->
        phoneValue("moments_" + source.name.lowercase(Locale.ROOT), changeTitle(key), ControlGroup.YOU, icon, words, key, Route.HeartMovers, blocked = without(source.access) { source in it.moments })
    }

    private fun phoneValue(
        id: String, title: Int, group: ControlGroup, icon: Int, words: Int, key: String, route: Route, proof: String? = null, blocked: (ControlFacts) -> Boolean = { false },
    ) = ControlItem(
        id, title, group, icon, words, Opens.Screen(route), listed = false, key = key, proof = proof, blocked = blocked,
        value = { plainValue(key, PhoneSettings.byKey.getValue(key).get(it.s)) },
    )
}
