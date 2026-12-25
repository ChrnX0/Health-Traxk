package club.touchtech.openmemeband.ui.settings

import club.touchtech.openmemeband.health.BandSyncPlan
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.LocalTime
import androidx.compose.material3.Text
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalConfiguration
import java.time.DayOfWeek
import java.time.format.TextStyle
import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.service.BandService
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.components.OmbTimePickerDialog
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb

/** "No band yet", "Band 10 · no key", or "Band 10 · key …a1b2": shared by Settings and this page. */
@Composable
internal fun bandConnectionSummary(state: SetupUiState): String {
    val band = state.band
    val key = state.savedKey
    return when {
        band == null -> stringResource(R.string.settings_band_none)
        key == null -> stringResource(R.string.settings_band_no_key, band.name ?: stringResource(R.string.band_unnamed))
        else -> stringResource(R.string.settings_band_key, band.name ?: stringResource(R.string.band_unnamed), key.toHex().takeLast(4))
    }
}

/** Band & connection: the paired band and key, and how the background link behaves. */
@Composable
internal fun ConnectionPage(setup: SetupViewModel = viewModel(), health: HealthViewModel = viewModel()) {
    val navigator = nav
    val setupState by setup.state.collectAsStateWithLifecycle()

    PushedScreen(stringResource(R.string.settings_connection_hub_title), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_conn_section_pairing) {
            row {
                SettingsNavRow(
                    stringResource(R.string.settings_band_and_key),
                    bandConnectionSummary(setupState),
                    icon = R.drawable.ic_bluetooth,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.Setup) }
            }
        }

        settingsSection(R.string.settings_conn_section_background) {
            row { CompanionRow(setupState.band?.address) }
            row { HideNotificationRow() }
            row { BatteryAdaptiveSyncRow(health) }
            row { MorningSyncRow() }
            row { MorningDaysRow() }
        }

        settingsSection(R.string.settings_conn_history_title) { row { ConnectionHistoryRow() } }

        item { Footnote(stringResource(R.string.settings_conn_footnote)) }
    }
}

@Composable
private fun BatteryAdaptiveSyncRow(health: HealthViewModel) {
    val enabled by health.batteryAdaptiveSync.collectAsStateWithLifecycle()
    SettingsSwitchRow(
        stringResource(R.string.traxk_battery_sync_title),
        stringResource(R.string.traxk_battery_sync_sub),
        checked = enabled,
        icon = R.drawable.ic_battery_charging,
        iconContainer = Omb.colors.sunContainer,
        iconContent = Omb.colors.onSunContainer,
    ) { health.setBatteryAdaptiveSync(it) }
}

/** Last Bluetooth connect/disconnect transitions (idea 008); tap to clear. */
@Composable
private fun ConnectionHistoryRow() {
    val context = LocalContext.current
    val changes by ConnectionHistoryStore.changes.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(false) }
    val events = remember(changes) { ConnectionHistoryStore.list(context) }

    val connectedLabel = stringResource(R.string.settings_conn_history_connected)
    val disconnectedLabel = stringResource(R.string.settings_conn_history_disconnected)
    fun line(ev: ConnectionHistoryStore.Event): String {
        val label = if (ev.connected) connectedLabel else disconnectedLabel
        // The app's own notes only repeat the state, in English.
        val note = ev.note.takeUnless { it.isBlank() || it in ConnectionHistoryStore.PLAIN_NOTES }
        return "${dateTime(context, ev.timestampMillis)}\u00A0· $label" + if (note != null) " ($note)" else ""
    }
    // Lost and back within a minute leaves lines that read the same. Each is told once here, and all of them in the window.
    val latest = events.asSequence().map { line(it) }.distinct().take(3).joinToString("\n")
    SettingsNavRow(
        stringResource(R.string.settings_conn_history_row),
        latest.ifEmpty { stringResource(R.string.settings_conn_history_empty) },
        icon = R.drawable.ic_bluetooth,
        enabled = events.isNotEmpty(),
    ) { open = true }
    if (open) {
        // Reading comes first; erasing takes a second, named step.
        var erasing by rememberSaveable { mutableStateOf(false) }
        OmbDialog(
            onDismiss = { open = false },
            title = { Text(stringResource(if (erasing) R.string.truth_conn_erase_title else R.string.settings_conn_history_row), style = Omb.text.cardTitle) },
            confirmButton = {
                PillButton(stringResource(if (erasing) R.string.truth_conn_erase else R.string.truth_close), {
                    if (erasing) ConnectionHistoryStore.clear(context)
                    open = false
                }, style = PillStyle.TEXT, content = if (erasing) Omb.colors.onRoseContainer else null)
            },
            dismissButton = { PillButton(stringResource(if (erasing) R.string.cancel else R.string.truth_conn_erase), { erasing = !erasing }, style = PillStyle.TEXT) },
        ) {
            BodyNote(if (erasing) pluralStringResource(R.plurals.truth_conn_erase_body, events.size, events.size) else events.joinToString("\n") { line(it) })
        }
    }
}

@Composable
private fun CompanionRow(address: String?) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val associated = remember(address, tick, refresh) { address != null && runCatching { CompanionLink.isAssociated(context, address) }.getOrDefault(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && address != null) {
            // Android 10–12 report the new association only through this result.
            CompanionLink.observe(context, address)
        }
        refresh++
    }
    SettingsSwitchRow(
        stringResource(R.string.companion_title),
        stringResource(if (address == null) R.string.settings_band_none else R.string.settings_companion_sub),
        checked = associated,
        icon = R.drawable.ic_watch,
        iconContainer = Omb.colors.mintContainer,
        iconContent = Omb.colors.onMintContainer,
        enabled = address != null,
    ) { on ->
        if (address == null) return@SettingsSwitchRow
        if (on) {
            asking = true
        } else {
            disassociateCompanion(context, address)
            refresh++
        }
    }
    if (asking && address != null) {
        PermissionSheet(
            companionPermissionSpec(),
            onAllow = {
                asking = false
                CompanionLink.associate(
                    activityContext = context,
                    address = address,
                    launch = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                    onDone = { refresh++ },
                    onFailed = { error -> messages.show(resources.getString(R.string.companion_failed, error?.toString() ?: "?")) },
                )
            },
            onDismiss = { asking = false },
        )
    }
}

/**
 * Android needs a notification for the background connection but lets the user switch its
 * channel off; the service keeps running. The switch shows whether it's off; either way the tap
 * opens the channel's settings, since only the user can change it.
 */
@Composable
private fun HideNotificationRow() {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val hidden = remember(tick) { connectionNotificationHidden(context) }
    val open = {
        context.openSafely(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, BandService.CHANNEL_ID),
        )
    }
    SettingsSwitchRow(
        stringResource(R.string.settings_hide_notification),
        stringResource(R.string.settings_hide_notification_sub),
        checked = hidden,
        icon = R.drawable.ic_visibility_off,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
    ) { open() }
}

@Composable
internal fun ScheduleDaysRow(title: String, hint: String, days: Int, onSave: (Int) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    var draft by rememberSaveable { mutableIntStateOf(days) }
    var editing by rememberSaveable { mutableStateOf(false) }
    SettingsNavRow(
        title,
        stringResource(R.string.traxk_band_morning_days_selected, Integer.bitCount(days)),
        icon = R.drawable.ic_calendar_today,
    ) { draft = days; editing = true }
    if (editing) {
        OmbDialog(
            onDismiss = { editing = false },
            title = { Text(title, style = Omb.text.cardTitle) },
            confirmButton = {
                PillButton(stringResource(R.string.alarms_save), {
                    onSave(draft)
                    editing = false
                }, enabled = draft != 0)
            },
            dismissButton = { PillButton(stringResource(R.string.perm_not_now), { editing = false }, style = PillStyle.TEXT) },
        ) {
            BodyNote(hint)
            Column {
                DayOfWeek.values().forEach { day ->
                    val bit = 1 shl (day.value - 1)
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = draft and bit != 0, role = Role.Checkbox, onValueChange = { selected ->
                            draft = if (selected) draft or bit else draft and bit.inv()
                        }), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = draft and bit != 0, onCheckedChange = null)
                        Text(day.getDisplayName(TextStyle.FULL_STANDALONE, locale).firstInText(), Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
}


@Composable
private fun MorningSyncRow() {
    val context = LocalContext.current
    var wake by remember(context) { mutableStateOf(BandSyncPlan.wakeAt(context)) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val locale = LocalConfiguration.current.locales[0]
    val time = wake
    SettingsSwitchRow(
        stringResource(R.string.traxk_band_morning_sync),
        if (time != null) stringResource(
            R.string.traxk_band_morning_time,
            time.format(timeFormat()),
        ) else stringResource(R.string.traxk_band_morning_off),
        checked = time != null,
        icon = R.drawable.ic_schedule,
        onRowClick = { picking = true },
    ) { enabled ->
        val selected = if (enabled) BandSyncPlan.defaultWake() else null
        BandSyncPlan.setWakeAt(context, selected)
        wake = selected
    }
    if (picking) {
        val initial = time ?: BandSyncPlan.defaultWake()
        OmbTimePickerDialog(
            initial.hour,
            initial.minute,
            onPick = { hour, minute ->
                val selected = LocalTime.of(hour, minute)
                BandSyncPlan.setWakeAt(context, selected)
                wake = selected
                picking = false
            },
            onDismiss = { picking = false },
        )
    }
}

@Composable
private fun MorningDaysRow() {
    val context = LocalContext.current
    var days by remember(context) { mutableIntStateOf(BandSyncPlan.wakeDays(context)) }
    ScheduleDaysRow(
        title = stringResource(R.string.traxk_band_morning_days),
        hint = stringResource(R.string.traxk_band_morning_days_hint),
        days = days,
    ) { selected -> BandSyncPlan.setWakeDays(context, selected); days = selected }
}
