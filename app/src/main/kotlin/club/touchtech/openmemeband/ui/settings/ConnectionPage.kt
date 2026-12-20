package club.touchtech.openmemeband.ui.settings

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandLinkHistory
import club.touchtech.openmemeband.data.CompanionLink
import club.touchtech.openmemeband.health.BandSyncPlan
import club.touchtech.openmemeband.service.BandService
import club.touchtech.openmemeband.ui.LocalSnackbar
import club.touchtech.openmemeband.ui.band.errorTitle
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.setup.SetupUiState
import club.touchtech.openmemeband.ui.setup.SetupViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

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
internal fun ConnectionPage(setup: SetupViewModel = viewModel()) {
    val navigator = nav
    val setupState by setup.state.collectAsStateWithLifecycle()
    val history = LocalContext.current.bandManager.history
    val attempts by history.attempts.collectAsStateWithLifecycle()
    var clearHistory by remember { mutableStateOf(false) }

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
        }
        settingsSection(R.string.traxk_band_sync_plans) {
            row { SyncBatteryRow() }
            row { MorningSyncRow() }
            row { MorningDaysRow() }
        }

        settingsSection(R.string.traxk_link_history) {
            if (attempts.isEmpty()) row { BodyNote(stringResource(R.string.traxk_link_history_empty)) }
            for (entry in attempts) {
                row {
                    val time = DateUtils.formatDateTime(
                        LocalContext.current, entry.endedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
                    )
                    val duration = DateUtils.formatElapsedTime(entry.durationMillis / 1000)
                    val phase = stringResource(
                        when (entry.phase) {
                            BandLinkHistory.Phase.OPENING -> R.string.traxk_link_history_open
                            BandLinkHistory.Phase.SIGN_IN -> R.string.traxk_link_history_login
                            BandLinkHistory.Phase.CONNECTED -> R.string.traxk_link_history_connected
                        },
                        duration,
                    )
                    SettingsCard(stringResource(errorTitle(entry.error))) {
                        BodyNote(stringResource(R.string.today_sub, time, phase))
                    }
                }
            }
            if (attempts.isNotEmpty()) row {
                TextButton(onClick = { clearHistory = true }) { Text(stringResource(R.string.traxk_link_history_clear)) }
            }
        }
        item { Footnote(stringResource(R.string.settings_conn_footnote)) }
    }
    if (clearHistory) {
        AlertDialog(
            onDismissRequest = { clearHistory = false },
            title = { Text(stringResource(R.string.traxk_link_history_clear)) },
            text = { Text(stringResource(R.string.traxk_link_history_clear_detail)) },
            confirmButton = {
                TextButton(onClick = { history.clear(); clearHistory = false }) {
                    Text(stringResource(R.string.traxk_link_history_clear_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { clearHistory = false }) { Text(stringResource(R.string.perm_not_now)) }
            },
        )
    }
}

@Composable
private fun SyncBatteryRow() {
    val context = LocalContext.current
    var enabled by remember(context) { mutableStateOf(BandSyncPlan.reduceOnLowBattery(context)) }
    SettingsSwitchRow(
        stringResource(R.string.traxk_band_low_battery_sync),
        stringResource(R.string.traxk_band_low_battery_sync_sub),
        checked = enabled,
        icon = R.drawable.ic_sync,
    ) {
        BandSyncPlan.setLowBatteryReduction(context, it)
        enabled = it
    }
}

@Composable
private fun MorningSyncRow() {
    val context = LocalContext.current
    var wake by remember(context) { mutableStateOf(BandSyncPlan.wakeAt(context)) }
    val locale = LocalConfiguration.current.locales[0]
    val time = wake
    SettingsSwitchRow(
        stringResource(R.string.traxk_band_morning_sync),
        if (time != null) stringResource(
            R.string.traxk_band_morning_time,
            time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)),
        ) else stringResource(R.string.traxk_band_morning_off),
        checked = time != null,
        icon = R.drawable.ic_sync,
        onRowClick = {
            val initial = time ?: BandSyncPlan.defaultWake()
            TimePickerDialog(
                context, { _, hour, minute ->
                    val selected = LocalTime.of(hour, minute)
                    BandSyncPlan.setWakeAt(context, selected)
                    wake = selected
                }, initial.hour, initial.minute, android.text.format.DateFormat.is24HourFormat(context),
            ).show()
        },
    ) { enabled ->
        val selected = if (enabled) BandSyncPlan.defaultWake() else null
        BandSyncPlan.setWakeAt(context, selected)
        wake = selected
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

@Composable
internal fun ScheduleDaysRow(title: String, hint: String, days: Int, onSave: (Int) -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    var draft by remember { mutableIntStateOf(days) }
    var editing by remember { mutableStateOf(false) }
    SettingsNavRow(
        title,
        stringResource(R.string.traxk_band_morning_days_selected, Integer.bitCount(days)),
        icon = R.drawable.ic_sync,
    ) { draft = days; editing = true }
    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(hint)
                    DayOfWeek.values().forEach { day ->
                        val bit = 1 shl (day.value - 1)
                        Row(Modifier.fillMaxWidth().toggleable(value = draft and bit != 0, role = Role.Checkbox, onValueChange = { selected ->
                                draft = if (selected) draft or bit else draft and bit.inv()
                            }), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = draft and bit != 0, onCheckedChange = null)
                            Text(day.getDisplayName(TextStyle.FULL_STANDALONE, locale), Modifier.padding(start = 4.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = draft != 0, onClick = {
                    onSave(draft)
                    editing = false
                }) { Text(stringResource(R.string.alarms_save)) }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.perm_not_now)) } },
        )
    }
}

@Composable
private fun CompanionRow(address: String?) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val tick = rememberSettingsResumeTick()
    var refresh by remember { mutableIntStateOf(0) }
    val associated = remember(address, tick, refresh) { address != null && runCatching { CompanionLink.isAssociated(context, address) }.getOrDefault(false) }
    var asking by remember { mutableStateOf(false) }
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
                    onFailed = { error -> scope.launch { snackbar.showSnackbar(resources.getString(R.string.companion_failed, error?.toString() ?: "?")) } },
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
        onRowClick = open,
    ) { open() }
}
