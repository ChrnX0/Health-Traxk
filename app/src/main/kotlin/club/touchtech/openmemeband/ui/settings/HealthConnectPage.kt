package club.touchtech.openmemeband.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalKinds
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.health.HealthPrivacyActivity
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ago
import club.touchtech.openmemeband.ui.today.dayName
import java.time.Instant
import java.time.ZoneId

/** What Health Connect takes on this phone, and what the user allowed of it: null when it gave no answer, which isn't the same as nothing. */
internal class HealthConnectAllowed(val wanted: Set<String>, val granted: Set<String>?)

/**
 * Asked when a page opens and whenever one of [again] changes. The answer comes a moment later: until then this is null, and the page says
 * neither that it is off nor what is missing, or it would ask for what was allowed long ago.
 */
@Composable
internal fun healthConnectAllowed(health: HealthViewModel, available: Boolean, vararg again: Any?): HealthConnectAllowed? {
    val allowed by produceState<HealthConnectAllowed?>(null, available, *again) {
        if (!available) return@produceState
        val wanted = health.healthConnectWanted()
        // The cycle import asks for its own and doesn't count here. Android can also keep a permission for a kind this Health Connect doesn't have yet.
        value = HealthConnectAllowed(wanted, health.healthConnectGranted()?.intersect(wanted))
    }
    return allowed
}

/** Health Connect: whether both ways work, what is missing, then every kind that goes out or comes in. */
@Composable
internal fun HealthConnectPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val status by health.healthConnect.collectAsStateWithLifecycle()
    val others by health.others.collectAsStateWithLifecycle()
    val tick = rememberSettingsResumeTick()
    val enabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val availability = remember(tick) { health.healthConnectAvailability() }
    val available = availability == HealthConnectExport.Availability.AVAILABLE
    var asked by remember { mutableIntStateOf(0) }
    val allowed = healthConnectAllowed(health, available, tick, status, others, asked)
    val wanted = allowed?.wanted.orEmpty()
    val granted = allowed?.granted.orEmpty()
    val counts by produceState(emptyMap<String, Int>(), others.version) { value = health.otherAppsCounts() }
    var asking by rememberSaveable { mutableStateOf(false) }
    var showWrites by rememberSaveable { mutableStateOf(false) }
    var showReads by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { result ->
        if (result.isNotEmpty()) {
            health.setHealthConnect(true)
            health.readOthers(minGapSeconds = 0L)
        }
    }
    val on = enabled && granted.isNotEmpty()
    LaunchedEffect(tick, on) { if (on) health.readOthers() }

    PushedScreen(stringResource(R.string.h_hc_title), onBack = { navigator.back() }) {
        if (!available) {
            item { NoHealthConnect() }
            return@PushedScreen
        }
        if (allowed == null) return@PushedScreen
        if (allowed.granted == null) {
            item {
                SettingsCard(null) {
                    BodyNote(stringResource(R.string.hcx_no_answer))
                    PillButton(stringResource(R.string.band_retry), { asked++ })
                }
            }
            return@PushedScreen
        }
        val writes = HealthConnectExport.WRITE_PERMISSIONS.filter { it in wanted }
        val reads = ExternalKinds.ALL.filter { it.permission in wanted }
        item { HealthConnectSummary(health, on, granted, writes, reads.map { it.permission }) }
        item {
            RowGroup {
                row {
                    SettingsSwitchRow(
                        stringResource(R.string.h_hc_switch), stringResource(R.string.h_hc_switch_sub), checked = on,
                        icon = R.drawable.ic_sync, iconContainer = Omb.colors.mintContainer, iconContent = Omb.colors.onMintContainer,
                    ) { turnOn -> if (turnOn && granted.isEmpty()) asking = true else health.setHealthConnect(turnOn) }
                }
                val missing = (wanted - granted).size
                if (missing > 0) {
                    row {
                        SettingsNavRow(
                            stringResource(R.string.hcx_missing_title), pluralStringResource(R.plurals.hcx_missing_sub, missing, missing),
                            icon = R.drawable.ic_shield_check, iconContainer = Omb.colors.sunContainer, iconContent = Omb.colors.onSunContainer,
                        ) { asking = true }
                    }
                }
                row {
                    SettingsNavRow(
                        stringResource(R.string.hcx_others_title),
                        if (counts.isEmpty()) stringResource(R.string.hcx_others_none) else pluralStringResource(R.plurals.hcx_others_some, counts.size, counts.size),
                        icon = R.drawable.ic_apps,
                    ) { navigator.push(Route.SettingsSub(SettingsPage.OTHER_APPS)) }
                }
                row { SkipSharedRow(status, granted) }
            }
        }
        item {
            FoldGroup(
                stringResource(R.string.hcx_writes_title), stringResource(R.string.hcx_allowed, writes.count { it in granted }, writes.size),
                R.drawable.ic_upload_file, showWrites, { showWrites = !showWrites },
            ) { WrittenKinds(health, status, granted, on) }
        }
        item {
            FoldGroup(
                stringResource(R.string.hcx_reads_title), stringResource(R.string.hcx_allowed, reads.count { it.permission in granted }, reads.size),
                R.drawable.ic_download, showReads, { showReads = !showReads },
            ) {
                RowGroup {
                    reads.forEach { kind ->
                        row {
                            val count = counts[kind.key] ?: 0
                            ListRow(
                                externalName(kind.key),
                                when {
                                    kind.permission !in granted -> stringResource(R.string.hcx_state_off)
                                    count == 0 -> stringResource(R.string.hcx_state_empty)
                                    else -> stringResource(R.string.hcx_records, number(count.toDouble(), 0))
                                },
                                onClick = if (count > 0) ({ navigator.push(Route.OtherAppMetric(kind.key)) }) else null,
                                leading = { ExternalTile(kind) },
                                trailing = { if (count > 0) Chevron() },
                            )
                        }
                    }
                }
            }
        }
        item {
            RowGroup {
                row {
                    SettingsNavRow(stringResource(R.string.traxk_sources_title), stringResource(R.string.traxk_sources_sub), icon = R.drawable.ic_tune) {
                        navigator.push(Route.SettingsSub(SettingsPage.COMPARE_SOURCES))
                    }
                }
                row {
                    SettingsNavRow(stringResource(R.string.h_hc_open), stringResource(R.string.settings_hc_open_sub), icon = R.drawable.ic_open_in_new) {
                        context.openSafely(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
                    }
                }
                row {
                    SettingsNavRow(stringResource(R.string.hc_privacy_title), stringResource(R.string.hc_privacy_sub), icon = R.drawable.ic_lock) {
                        context.startActivity(Intent(context, HealthPrivacyActivity::class.java))
                    }
                }
            }
        }
        item {
            Explain(
                stringResource(R.string.hcx_why_month), stringResource(R.string.hcx_why_twice), stringResource(R.string.hcx_why_intensity),
                stringResource(R.string.hcx_why_notes), stringResource(R.string.hcx_why_devices), stringResource(R.string.hcx_why_apart),
                modifier = Modifier.onPage(),
            )
        }
    }
    if (asking) {
        PermissionSheet(
            healthConnectPermissionSpec(),
            onAllow = {
                asking = false
                launcher.launch(wanted)
            },
            onDismiss = { asking = false },
        )
    }
}

/** The state of both ways in one card, with the buttons that move them. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HealthConnectSummary(health: HealthViewModel, on: Boolean, granted: Set<String>, writes: List<String>, reads: List<String>) {
    val status by health.healthConnect.collectAsStateWithLifecycle()
    val others by health.others.collectAsStateWithLifecycle()
    val pending by health.pendingHealthFiles.collectAsStateWithLifecycle()
    val asked by health.history.collectAsStateWithLifecycle()
    val history = asked?.takeIf { on }
    val lastRead = others.lastReadMillis
    SettingsCard(
        when {
            !on -> stringResource(R.string.hcx_off)
            status.issue != null || status.failed || others.failed.isNotEmpty() || history?.failed == true -> stringResource(R.string.hcx_failed)
            history != null -> historyTitle(history)
            status.lastExportMillis == null || lastRead == null -> stringResource(R.string.hcx_waiting)
            else -> stringResource(R.string.hcx_on)
        },
    ) {
        Text(
            stringResource(R.string.hcx_counts, writes.count { it in granted }, writes.size, reads.count { it in granted }, reads.size),
            style = Omb.text.body, color = Omb.colors.text,
        )
        if (on) {
            // What went of a history is said below.
            val sent = status.lastExportMillis?.let { stringResource(R.string.hcx_sent_last, ago(it)) } ?: stringResource(R.string.settings_hc_never).takeIf { history == null }
            val read = if (lastRead == null) stringResource(R.string.hcx_read_never) else stringResource(R.string.hcx_read_last, ago(lastRead))
            BodyNote(listOfNotNull(sent, read).joinToString("\n"))
        }
        when (status.issue) {
            HealthConnectExport.Issue.NO_WRITE_PERMISSION -> BodyNote(stringResource(R.string.traxk_hc_permissions), error = true)
            HealthConnectExport.Issue.PROVIDER_UNAVAILABLE -> BodyNote(stringResource(R.string.h_hc_missing), error = true)
            null -> if (status.failed) BodyNote(stringResource(R.string.traxk_hc_failed), error = true)
        }
        if (others.failed.isNotEmpty()) BodyNote(stringResource(R.string.hcx_read_failed, others.failed.map { externalName(it) }.joinToString()), error = true)
        pending?.takeIf { it > 0 && on }?.let { BodyNote(pluralStringResource(R.plurals.traxk_hc_pending_files, it, it)) }
        val busy = status.running || others.running
        if (history != null) {
            HistoryProgress(history)
        } else if (busy) {
            LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.hcx_now), { health.exportNow() }, enabled = on && !busy)
            if (history == null) {
                PillButton(stringResource(R.string.h_hc_export_all), { health.sendHistory() }, style = PillStyle.TONAL, enabled = on && !busy)
            } else {
                PillButton(stringResource(R.string.hcx_history_stop), health::stopHistory, style = PillStyle.TONAL)
            }
        }
    }
}

/** Which history is on its way: all of it or, by its name, one kind. */
@Composable
internal fun historyTitle(history: HealthConnectExport.History): String =
    history.only?.let { stringResource(R.string.hcx_kind_history, stringResource(healthMetricLabel(it))) } ?: stringResource(R.string.hcx_history)

/** The day that the history got to, once some of it went. */
@Composable
private fun reachedDay(history: HealthConnectExport.History): String? = history.next?.takeIf { it > history.from }
    ?.let { dayName(Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate(), inside = true) }

/** How far the history got, by the day that it got to. */
@Composable
internal fun HistoryProgress(history: HealthConnectExport.History) {
    val day = reachedDay(history)
    BodyNote(
        when {
            history.failed && day != null -> stringResource(R.string.hcx_history_failed, day)
            history.failed -> stringResource(R.string.hcx_history_failed_early)
            day != null -> stringResource(R.string.hcx_history_reached, day)
            else -> stringResource(R.string.hcx_history_begun)
        },
        error = history.failed,
    )
    LinearProgressIndicator({ history.done }, Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
}

@Composable
private fun WrittenKinds(health: HealthViewModel, status: HealthConnectExport.Status, granted: Set<String>, on: Boolean) {
    val history by health.history.collectAsStateWithLifecycle()
    val kinds = remember(status, history, granted) { health.healthConnectTypeStatuses() }
    RowGroup {
        kinds.forEach { kind ->
            row {
                val allowed = kind.permission in granted
                val going = history?.takeIf { on && it.only == kind.key }
                Column {
                    ListRow(
                        stringResource(healthMetricLabel(kind.key)),
                        when {
                            !allowed -> stringResource(R.string.hcx_state_off)
                            // Where it stopped is said at the top of the page.
                            going?.failed == true -> stringResource(R.string.settings_hc_last_failed)
                            going != null -> reachedDay(going)?.let { stringResource(R.string.hcx_kind_reached, it) } ?: stringResource(R.string.hcx_kind_begun)
                            kind.lastExportMillis == null && kind.held == 0 -> stringResource(R.string.hcx_state_waiting)
                            else -> listOfNotNull(
                                kind.lastExportMillis?.let { counted(R.plurals.traxk_hc_type_last, kind.lastCount ?: 0, ago(it)) },
                                kind.held.takeIf { it > 0 }?.let { counted(R.plurals.hcx_state_held, it) },
                            ).joinToString("\n")
                        },
                        // The route goes with its workout. One history goes at a time.
                        trailing = if (going != null) ({
                            TextButton(health::stopHistory, Modifier.inLine()) { Text(stringResource(R.string.hcx_kind_stop)) }
                        }) else if (on && allowed && kind.key != "route") ({
                            TextButton({ health.sendHistory(kind.key) }, Modifier.inLine(), enabled = !status.running && history == null) { Text(stringResource(R.string.hcx_send_again)) }
                        }) else null,
                        problem = going?.failed == true,
                    )
                }
            }
        }
    }
}

/** The name of what goes out, by its key in [HealthConnectExport.typeStatuses]. */
@StringRes
internal fun healthMetricLabel(key: String): Int = when (key) {
    "steps" -> R.string.traxk_hc_type_steps
    "distance" -> R.string.traxk_hc_type_distance
    "active kcal" -> R.string.traxk_hc_type_active_kcal
    "heart rate" -> R.string.traxk_hc_type_hr
    "resting HR" -> R.string.traxk_hc_type_rhr
    "SpO2" -> R.string.traxk_hc_type_spo2
    "sleep" -> R.string.traxk_hc_type_sleep
    "workout" -> R.string.traxk_hc_type_workout
    "route" -> R.string.traxk_hc_type_route
    "VO₂ max" -> R.string.traxk_hc_type_vo2
    "HRV" -> R.string.traxk_hc_type_hrv
    "speed" -> R.string.traxk_hc_type_speed
    "cadence" -> R.string.traxk_hc_type_cadence
    "climb" -> R.string.traxk_hc_type_climb
    "breathing" -> R.string.traxk_hc_type_breathing
    "intensity" -> R.string.traxk_hc_type_intensity
    "planned" -> R.string.traxk_hc_type_planned
    "mindfulness" -> R.string.traxk_hc_type_mindfulness
    "weight" -> R.string.hcx_k_weight
    "height" -> R.string.hcx_k_height
    "body_fat" -> R.string.hcx_k_body_fat
    "bmr" -> R.string.hcx_k_bmr
    "pressure" -> R.string.hcx_k_pressure
    else -> error(key)
}

/** All that a page which needs Health Connect can say on a phone without it: that, and where it comes from. */
@Composable
internal fun NoHealthConnect() {
    val context = LocalContext.current
    SettingsCard(null) {
        BandStateRow(
            BandState.NOT_OFFERED, stringResource(R.string.h_hc_missing), null,
            if (HealthConnectExport.builtIn) null else stringResource(R.string.h_hc_get),
        ) {
            context.openSafely(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.apps.healthdata")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
