package club.touchtech.openmemeband.ui.settings

import androidx.compose.ui.platform.LocalResources
import club.touchtech.openmemeband.ui.components.counted
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LastSeen
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.BatteryLogStore
import club.touchtech.openmemeband.health.FirmwareAnswersStore
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SensorProfileStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.usageChanges
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.BandUse
import club.touchtech.openmemeband.protocol.data.BatteryDrain
import club.touchtech.openmemeband.protocol.features.SensorField
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.ui.band.serialTail
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.READ_SETTING_MS
import club.touchtech.openmemeband.ui.components.ReadWhileOpen
import club.touchtech.openmemeband.ui.features.FeaturesViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.Collator
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DAY_MS = 86_400_000L

// ------------------------------------------------------------------ Sensor profiles (092)

@StringRes
private fun profileName(profile: SensorProfile) = when (profile) {
    SensorProfile.SLEEP -> R.string.traxk_sensor_sleep
    SensorProfile.TRAINING -> R.string.traxk_sensor_training
    SensorProfile.ENDURANCE -> R.string.traxk_sensor_endurance
}

@StringRes
private fun profileBody(profile: SensorProfile) = when (profile) {
    SensorProfile.SLEEP -> R.string.traxk_sensor_sleep_body
    SensorProfile.TRAINING -> R.string.traxk_sensor_training_body
    SensorProfile.ENDURANCE -> R.string.traxk_sensor_endurance_body
}

@StringRes
private fun fieldName(field: SensorField) = when (field) {
    SensorField.HEART_RATE_INTERVAL -> R.string.set_hr_title
    SensorField.SLEEP_ADVANCED -> R.string.set_sleep_advanced
    SensorField.SLEEP_BREATHING -> R.string.set_sleep_breathing
    SensorField.SLEEP_RESPIRATORY -> R.string.set_sleep_resp_rate
    SensorField.SPO2_MODE -> R.string.set_spo2_title
    SensorField.SPO2_FREQUENCY -> R.string.traxk_sensor_spo2_every
    SensorField.STRESS -> R.string.set_stress_title
}

@Composable
private fun fieldValue(field: SensorField, value: Int): String = when (field) {
    SensorField.HEART_RATE_INTERVAL -> when (value) {
        SensorField.OFF -> stringResource(R.string.settings_off)
        0 -> stringResource(R.string.settings_hr_smart_summary)
        else -> stringResource(R.string.settings_hr_every, value)
    }
    SensorField.SPO2_MODE -> stringResource(spo2ModeLabel(value))
    SensorField.SPO2_FREQUENCY -> stringResource(R.string.settings_hr_every, value)
    else -> stringResource(if (value == 1) R.string.traxk_sensor_on else R.string.settings_off)
}

/** What the open sheet would send: a profile, or null for the values from before it. */
private data class Pending(val profile: SensorProfile?, val changes: List<SensorProfiles.Change>)

@Composable
internal fun SensorProfilesPage(features: FeaturesViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val link by context.bandManager.link.collectAsStateWithLifecycle()
    val seen by context.lastSeen.value.collectAsStateWithLifecycle()
    val values by features.bandSettings.collectAsStateWithLifecycle()
    val unknown by features.unknownSettings.collectAsStateWithLifecycle()
    val writing by features.profileOnItsWay.collectAsStateWithLifecycle()
    val saves by SensorProfileStore.changes.collectAsStateWithLifecycle()
    val key = seen.bandKey
    val applied by produceState<SensorProfileStore.Applied?>(null, key, saves) {
        value = withContext(Dispatchers.IO) { key?.let { SensorProfileStore.read(context, it) } }
    }
    var pending by retain { mutableStateOf<Pending?>(null) }
    val connected = link is LinkState.Connected
    ReadWhileOpen(connected, READ_SETTING_MS) { features.readAgain(*SensorProfiles.kinds.toTypedArray()) }
    // With part of the settings still to come, a profile would show as in use, or go out in part.
    val readable = connected && SensorProfiles.snapshot(values).isNotEmpty() && SensorProfiles.kinds.none { it in unknown }

    PushedScreen(stringResource(R.string.traxk_sensor_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.traxk_sensor_intro)) }
        if (!connected) {
            item { ConnectFirstRow() }
        } else if (!readable) {
            item { Footnote(stringResource(R.string.set_reading)) }
        }
        SensorProfile.entries.forEach { profile ->
            item {
                SettingsCard(stringResource(profileName(profile))) {
                    BodyNote(stringResource(profileBody(profile)))
                    val changes = SensorProfiles.changes(SensorProfiles.wanted(profile, applied?.before.orEmpty()), values)
                    val inUse = readable && changes.isEmpty()
                    PillButton(
                        stringResource(if (inUse) R.string.traxk_sensor_in_use else R.string.traxk_sensor_use),
                        { pending = Pending(profile, changes) },
                        Modifier.fillMaxWidth(),
                        style = PillStyle.TONAL,
                        enabled = readable && !inUse && !writing,
                    )
                }
            }
        }
        applied?.let { current ->
            item {
                SettingsCard(stringResource(R.string.traxk_sensor_mine)) {
                    BodyNote(stringResource(R.string.traxk_sensor_mine_body, stringResource(profileName(current.profile)), dateTime(context, current.at)))
                    PillButton(
                        stringResource(R.string.traxk_sensor_restore),
                        { pending = Pending(null, SensorProfiles.changes(current.before, values)) },
                        Modifier.fillMaxWidth(),
                        style = PillStyle.OUTLINED,
                        enabled = readable && !writing,
                    )
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_sensor_note)) }
    }

    pending?.let { p ->
        OmbSheet(onDismiss = { pending = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(p.profile?.let { profileName(it) } ?: R.string.traxk_sensor_restore),
                    style = Omb.text.sheetTitle,
                    color = Omb.colors.text,
                )
                BodyNote(stringResource(if (p.changes.isEmpty()) R.string.traxk_sensor_nothing else R.string.traxk_sensor_will_change))
                p.changes.forEach { change ->
                    val from = fieldValue(change.field, change.from)
                    val to = fieldValue(change.field, change.to)
                    ListRow(title = stringResource(fieldName(change.field)), subtitle = stringResource(R.string.traxk_sensor_from_to, from, to))
                }
                PillButton(
                    stringResource(R.string.traxk_sensor_send),
                    {
                        features.useSensorProfile(p.profile)
                        pending = null
                    },
                    Modifier.fillMaxWidth(),
                    large = true,
                    enabled = readable,
                )
                PillButton(stringResource(R.string.cancel), { pending = null }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
            }
        }
    }
}

// ------------------------------------------------------------------ The band's condition (093)

@Composable
internal fun BandConditionPage() {
    val navigator = nav
    val context = LocalContext.current
    val seen by context.lastSeen.value.collectAsStateWithLifecycle()
    val sync by context.features.health.syncer.status.collectAsStateWithLifecycle()
    val logs by BatteryLogStore.changes.collectAsStateWithLifecycle()
    val notes by context.features.usage.version.collectAsStateWithLifecycle()
    val log by produceState<List<BatteryDrain.Sample>>(emptyList(), seen.bandKey, seen.address, logs, notes) {
        value = withContext(Dispatchers.IO) { context.batteryLog(seen) }
    }
    val connections by ConnectionHistoryStore.changes.collectAsStateWithLifecycle()
    val drops by produceState(0, connections) {
        value = withContext(Dispatchers.IO) {
            val week = System.currentTimeMillis() - 7 * DAY_MS
            ConnectionHistoryStore.list(context).count { !it.connected && it.timestampMillis >= week }
        }
    }
    val unknown = stringResource(R.string.traxk_band_state_unknown)
    val rate = remember(log) { BatteryDrain.rate(log, since = System.currentTimeMillis() - 30 * DAY_MS) }
    val oneDecimal = rememberDecimals()

    PushedScreen(stringResource(R.string.traxk_band_state_title), onBack = { navigator.back() }) {
        settingsSection(R.string.traxk_band_state_now) {
            row { ListRow(stringResource(R.string.traxk_band_state_model), listOfNotNull(seen.model, serialTail(seen.serialTail)).joinToString("\u00A0· ").ifEmpty { unknown }) }
            row { ListRow(stringResource(R.string.traxk_firmware_title), seen.firmware ?: unknown) }
            row {
                val level = seen.battery
                val at = seen.batteryAt
                ListRow(
                    stringResource(R.string.traxk_band_state_battery),
                    if (level == null) unknown else if (at == null) "$level%" else stringResource(R.string.traxk_band_state_battery_at, level, dateTime(context, at)),
                )
            }
            row { ListRow(stringResource(R.string.traxk_band_state_sync), sync.lastSyncMillis?.let { dateTime(context, it) } ?: stringResource(R.string.h_never_synced)) }
            row {
                SettingsNavRow(stringResource(R.string.traxk_band_state_drops), counted(R.plurals.traxk_band_state_drops_sub, drops)) {
                    navigator.push(Route.SettingsSub(SettingsPage.CONNECTION))
                }
            }
            row {
                SettingsNavRow(stringResource(R.string.band_use_title), stringResource(R.string.band_use_row_sub)) {
                    navigator.push(Route.SettingsSub(SettingsPage.BAND_USE))
                }
            }
        }
        settingsSection(R.string.traxk_band_state_drain) {
            row {
                ListRow(
                    stringResource(R.string.traxk_band_state_rate),
                    rate?.let { stringResource(R.string.traxk_band_state_rate_sub, oneDecimal.format(it.perDay), oneDecimal.format(it.hours / 24)) }
                        ?: stringResource(R.string.traxk_band_state_rate_none),
                )
            }
            val level = seen.battery
            if (rate != null && level != null) {
                row { ListRow(stringResource(R.string.traxk_band_state_left), stringResource(R.string.traxk_band_state_left_sub, oneDecimal.format(rate.daysLeft(level)))) }
            }
            BatteryDrain.lastCharge(log)?.let { at ->
                row { ListRow(stringResource(R.string.traxk_band_state_charged), dateTime(context, at)) }
            }
            SensorProfile.entries.forEach { profile ->
                BatteryDrain.rate(log) { it.profile == profile.name }?.let { r ->
                    row {
                        ListRow(
                            stringResource(profileName(profile)),
                            stringResource(R.string.traxk_band_state_rate_sub, oneDecimal.format(r.perDay), oneDecimal.format(r.hours / 24)),
                        )
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_band_state_note)) }
    }
}

/** The levels that the [seen] band told, with the charges that it noted by itself while the phone was away. */
private fun Context.batteryLog(seen: LastSeen): List<BatteryDrain.Sample> {
    val log = seen.bandKey?.let { BatteryLogStore.list(this, it) }.orEmpty()
    val address = seen.address
    if (log.isEmpty() || address == null) return log
    val store = features.health.store
    return BatteryDrain.withCharges(log, BandUse.charges(store.usageChanges(store.bandNumber(address), log.first().at / 1_000, Long.MAX_VALUE)))
}

@Composable
internal fun rememberDecimals(): NumberFormat {
    val locale = LocalConfiguration.current.locales[0]
    return remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 } }
}

// ------------------------------------------------------------------ What each firmware answers (012, 091)

@StringRes
private fun answerName(key: String): Int? = when (key) {
    BandSupport.SOS -> R.string.traxk_fwmap_sos
    BandSupport.CAMERA_REMOTE -> R.string.traxk_fwmap_camera
    BandSupport.FAVOURITES -> R.string.alerts_favourites
    BandSupport.SCREENSHOTS -> R.string.band_shots_section
    else -> when (SettingKind.entries.firstOrNull { BandSupport.setting(it) == key }) {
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
        SettingKind.NIGHT_MODE -> R.string.traxk_fwmap_night
        SettingKind.VITALITY -> R.string.gaps_vitality_title
        SettingKind.GOALS_SHOWN -> R.string.gaps_goal_shown_title
        SettingKind.SCREEN_ON_NOTIFICATIONS -> R.string.traxk_fwmap_screen_on
        SettingKind.NIGHT_RECORDING -> R.string.rec_title
        SettingKind.LIGHT_AND_MOVEMENT -> R.string.light_title
        SettingKind.SLEEP_DIARY_REMINDER -> R.string.diary_ask_title
        null -> null
    }
}

@StringRes
private fun measuredName(measured: HealthStore.Measured) = when (measured) {
    HealthStore.Measured.STEPS -> R.string.traxk_fwmap_steps
    HealthStore.Measured.HEART_RATE -> R.string.set_hr_title
    HealthStore.Measured.SPO2 -> R.string.set_spo2_title
    HealthStore.Measured.STRESS -> R.string.set_stress_title
    HealthStore.Measured.SLEEP -> R.string.traxk_fwmap_sleep
    HealthStore.Measured.HRV -> R.string.trends_hrv_title
    HealthStore.Measured.VO2 -> R.string.trends_vo2
    HealthStore.Measured.WORKOUT -> R.string.traxk_fwmap_workout
    HealthStore.Measured.VITALITY -> R.string.gaps_vitality_title
}

@Composable
internal fun FirmwareMapPage() {
    val navigator = nav
    val context = LocalContext.current
    val seen by context.lastSeen.value.collectAsStateWithLifecycle()
    val changes by FirmwareAnswersStore.changes.collectAsStateWithLifecycle()
    val firmwares by produceState<List<FirmwareAnswersStore.Firmware>?>(null, changes) {
        value = withContext(Dispatchers.IO) { FirmwareAnswersStore.list(context) }
    }
    val stored by HealthStore.get(context).changes.collectAsStateWithLifecycle()
    val measured by produceState<Map<HealthStore.Measured, Long>?>(null, stored) {
        value = withContext(Dispatchers.IO) { HealthStore.get(context).lastMeasured() }
    }
    val yes = stringResource(R.string.traxk_fwmap_yes)
    val no = stringResource(R.string.traxk_fwmap_no)

    PushedScreen(stringResource(R.string.traxk_fwmap_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.traxk_fwmap_intro)) }
        if (firmwares?.isEmpty() == true) item { Footnote(stringResource(R.string.traxk_fwmap_empty)) }
        firmwares?.forEach { firmware ->
            item {
                val resources = LocalResources.current
                val locale = uiLocale()
                // They are kept in the order in which the band answered, which says nothing.
                val answers = remember(firmware, resources, locale) {
                    firmware.answers.map { a -> (answerName(a.key)?.let(resources::getString) ?: a.key) to a }.sortedWith(compareBy(Collator.getInstance(locale)) { it.first })
                }
                Section("${firmware.model}\u00A0· ${firmware.version}") {
                    answers.forEach { (name, a) ->
                        row { ListRow(name, stringResource(R.string.today_sub, if (a.offered) yes else no, dateTime(context, a.at))) }
                    }
                }
            }
        }
        val never = BandSupport.neverFor(seen.model).mapNotNull(::answerName)
        if (never.isNotEmpty()) {
            item {
                SettingsCard(stringResource(R.string.traxk_fwmap_never)) {
                    BodyNote(never.map { stringResource(it) }.joinToString(", "))
                    BodyNote(stringResource(R.string.traxk_fwmap_never_note))
                }
            }
        }
        measured?.let { map ->
            settingsSection(R.string.traxk_fwmap_measured) {
                HealthStore.Measured.entries.forEach { m ->
                    row { ListRow(stringResource(measuredName(m)), map[m]?.let { dateTime(context, it * 1000) } ?: stringResource(R.string.traxk_fwmap_not_measured)) }
                }
            }
        }
    }
}
