package club.touchtech.openmemeband.ui.settings

import androidx.compose.foundation.layout.heightIn
import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SensitiveLock
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.MorningNotification
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.formatInt
import club.touchtech.openmemeband.widget.HomeWidgets
import kotlinx.coroutines.launch

// ------------------------------------------------------------------ Theme

/*
 * Settings of the app with a row of their own in the Control tab: they ask Android for something,
 * or show more than a switch.
 */

/** The theme choice as a row of the App group: title, then three equal pills. */
@Composable
internal fun ThemeRow(selected: ThemeMode, onSelect: (ThemeMode) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.settings_theme), style = Omb.text.rowTitle, color = Omb.colors.text)
        val options: @Composable (Modifier) -> Unit = { m ->
            ThemeOption(R.drawable.ic_light_mode, stringResource(R.string.settings_theme_light), selected == ThemeMode.LIGHT, m) { onSelect(ThemeMode.LIGHT) }
            ThemeOption(R.drawable.ic_dark_mode, stringResource(R.string.settings_theme_dark), selected == ThemeMode.DARK, m) { onSelect(ThemeMode.DARK) }
            ThemeOption(R.drawable.ic_brightness_auto, stringResource(R.string.settings_theme_system), selected == ThemeMode.SYSTEM, m) { onSelect(ThemeMode.SYSTEM) }
        }
        if (largeText) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { options(Modifier.fillMaxWidth()) }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { options(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ThemeOption(@DrawableRes icon: Int, label: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    val bg = if (on) c.primary else c.surface
    val fg = if (on) c.onPrimary else c.text
    Row(
        modifier
            .heightIn(min = 44.dp)
            .clip(OmbShapes.inner)
            .background(bg)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = on },
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, Modifier.size(18.dp), tint = fg)
        Text(label, style = Omb.text.rowSub.copy(fontWeight = Omb.text.chip.fontWeight), color = fg)
    }
}

// ------------------------------------------------------------------ Goals

/** "Calories 600 · sleep 8 h · 1 workout". */
@Composable
internal fun dailyGoalsSummary(goals: List<DailyGoal>): String {
    if (goals.isEmpty()) return stringResource(R.string.settings_goals_none)
    val parts = goals.map { g ->
        when (g.kind) {
            GoalKind.CALORIES -> stringResource(R.string.settings_goal_calories, formatInt(g.target))
            GoalKind.SLEEP -> stringResource(R.string.settings_goal_sleep, g.target)
            GoalKind.WORKOUT -> pluralStringResource(R.plurals.settings_goal_workouts, g.target, g.target)
            GoalKind.STEPS -> stringResource(R.string.settings_goal_steps, formatInt(g.target))
            GoalKind.STANDING -> stringResource(R.string.settings_goal_standing, g.target)
            GoalKind.DISTANCE -> stringResource(R.string.settings_goal_distance, g.target)
        }
    }
    return parts.joinToString(" · ").replaceFirstChar { it.titlecase() }
}

// ------------------------------------------------------------------ Health Connect and GPS

/** Health Connect at a glance: whether it's on, exporting, partly allowed, or not set up. Opens its page. */
@Composable
internal fun HealthConnectHubRow(health: HealthViewModel) {
    val navigator = nav
    val enabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val status by health.healthConnect.collectAsStateWithLifecycle()
    val tick = rememberSettingsResumeTick()
    val availability = remember(tick) { health.healthConnectAvailability() }
    val available = availability == HealthConnectExport.Availability.AVAILABLE
    val wanted by produceState(emptySet<String>(), available) { value = if (available) health.healthConnectWanted() else emptySet() }
    val granted by produceState(emptySet<String>(), tick, status, available, wanted) {
        // Android can keep a permission for a kind this Health Connect doesn't have yet.
        value = if (available) runCatching { health.healthConnectGranted().intersect(wanted) }.getOrDefault(emptySet()) else emptySet()
    }
    val all = wanted.size
    val sub = when {
        !available -> stringResource(R.string.settings_hc_unavailable)
        status.running -> stringResource(R.string.settings_hc_status_exporting)
        enabled && granted.isNotEmpty() ->
            if (granted.size < all) {
                stringResource(R.string.settings_hc_status_on_partial, granted.size, all, lastExportLine(status.lastExportMillis))
            } else {
                stringResource(R.string.settings_hc_status_on, lastExportLine(status.lastExportMillis))
            }
        granted.isEmpty() -> stringResource(R.string.settings_hc_status_setup)
        else -> stringResource(R.string.settings_hc_status_off)
    }
    SettingsNavRow(
        stringResource(R.string.h_hc_title),
        sub,
        icon = R.drawable.ic_sync,
        iconContainer = if (available) Omb.colors.mintContainer else Omb.colors.surface,
        iconContent = if (available) Omb.colors.onMintContainer else Omb.colors.textSecondary,
    ) { navigator.push(Route.SettingsSub(SettingsPage.HEALTH_CONNECT)) }
}

@Composable
internal fun PhoneGpsRow(health: HealthViewModel) {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val enabled by health.phoneGpsEnabledFlow.collectAsStateWithLifecycle()
    var refresh by remember { mutableIntStateOf(0) }
    var asking by remember { mutableStateOf(false) }
    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        refresh++
        // Android only offers "all the time" once "while in use" is granted.
        if (result[Manifest.permission.ACCESS_FINE_LOCATION] == true) {
            health.phone.checkLocation()
            runCatching { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }.onFailure { context.openAppDetails() }
        }
    }
    val fine = remember(tick, refresh) { context.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) }
    val background = remember(tick, refresh) { context.hasPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }
    val sub = when {
        !enabled -> stringResource(R.string.settings_gps_off)
        fine && background -> stringResource(R.string.settings_gps_always)
        fine -> stringResource(R.string.settings_gps_in_use)
        else -> stringResource(R.string.h_gps_need_location)
    }
    SettingsSwitchRow(
        stringResource(R.string.h_gps_title),
        sub,
        // Without the permission nothing can be recorded, so the switch isn't shown as on.
        checked = enabled && fine,
        icon = R.drawable.ic_gps_fixed,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
        onRowClick = { if (enabled && !background) asking = true else health.setPhoneGps(!enabled) },
    ) { on ->
        health.setPhoneGps(on)
        if (on && !background) asking = true
    }
    if (asking) {
        PermissionSheet(
            locationPermissionSpec(),
            onAllow = {
                asking = false
                if (!fine) {
                    fineLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                } else {
                    runCatching { backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) }.onFailure { context.openAppDetails() }
                }
            },
            onDismiss = { asking = false },
        )
    }
}

/** Optional lock of sensitive data (085). Turning it on or off asks for the lock itself first. */
@Composable
internal fun SensitiveLockRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = rememberSettingsResumeTick()
    var enabled by remember { mutableStateOf(SensitiveLock.isEnabled(context)) }
    val available = remember(tick) { SensitiveLock.isAvailable(context) }
    val title = stringResource(R.string.phase10_lock_prompt_title)
    val subtitle = stringResource(R.string.phase10_lock_prompt_change)
    val sub = when {
        !available && enabled -> stringResource(R.string.phase10_lock_inactive)
        !available -> stringResource(R.string.phase10_lock_unavailable)
        enabled -> stringResource(R.string.phase10_lock_on)
        else -> stringResource(R.string.phase10_lock_off)
    }
    SettingsSwitchRow(
        stringResource(R.string.phase10_lock_title),
        sub,
        checked = enabled && available,
        icon = R.drawable.ic_lock,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
        enabled = available || enabled,
    ) { on ->
        val activity = context.findActivity() ?: return@SettingsSwitchRow
        if (!available) {
            // Screen lock removed since: turning the setting off needs no prompt that cannot be shown.
            if (!on) {
                SensitiveLock.setEnabled(activity, false)
                enabled = false
            }
            return@SettingsSwitchRow
        }
        scope.launch {
            if (SensitiveLock.authenticate(activity, title, subtitle)) {
                SensitiveLock.setEnabled(activity, on)
                enabled = on
            }
        }
    }
}

/** Whether the home-screen sleep widget shows its values (080). The app's own lock always hides them. */
@Composable
internal fun SleepWidgetRow() {
    val context = LocalContext.current
    var shown by remember { mutableStateOf(HomeWidgets.showsSleep(context)) }
    SettingsSwitchRow(
        stringResource(R.string.traxk_widget_setting),
        stringResource(R.string.traxk_widget_setting_sub),
        checked = shown,
        icon = R.drawable.ic_visibility,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
    ) {
        HomeWidgets.setShowsSleep(context, it)
        shown = it
    }
}

@Composable
internal fun MorningNotificationRow() {
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    var enabled by remember { mutableStateOf(MorningNotification.isEnabled(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    val notifPermission = Manifest.permission.POST_NOTIFICATIONS
    val hasPerm = remember(tick, refresh) {
        Build.VERSION.SDK_INT < 33 || context.hasPermission(notifPermission)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            MorningNotification.setEnabled(context, true)
            enabled = true
        } else {
            enabled = false
        }
        refresh++
    }
    val sub = when {
        enabled && hasPerm -> stringResource(R.string.traxk_morning_notif_on)
        enabled && !hasPerm -> stringResource(R.string.traxk_morning_notif_need_perm)
        else -> stringResource(R.string.traxk_morning_notif_off)
    }
    SettingsSwitchRow(
        stringResource(R.string.traxk_morning_notif_title),
        sub,
        checked = enabled && hasPerm,
        icon = R.drawable.ic_bedtime,
        iconContainer = Omb.colors.primaryContainer,
        iconContent = Omb.colors.onPrimaryContainer,
    ) { on ->
        if (on) {
            if (Build.VERSION.SDK_INT >= 33 && !hasPerm) {
                launcher.launch(notifPermission)
            } else {
                MorningNotification.setEnabled(context, true)
                enabled = true
            }
        } else {
            MorningNotification.setEnabled(context, false)
            enabled = false
        }
    }
}
