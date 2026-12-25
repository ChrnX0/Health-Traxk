package club.touchtech.openmemeband.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.DiscoveryStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.localizedHealthExport
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.today.ago
import java.time.LocalDate
import java.time.ZoneId
import club.touchtech.openmemeband.ui.components.BandState
import club.touchtech.openmemeband.ui.components.BandStateRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PermissionSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb

/** A card on the container colour with a title, as the sub-pages use. */
@Composable
internal fun SettingsCard(title: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) Text(title, style = Omb.text.cardTitle, color = Omb.colors.text)
        content()
    }
}

@Composable
internal fun BodyNote(text: String, modifier: Modifier = Modifier, error: Boolean = false) {
    Text(text, modifier, style = Omb.text.rowSub, color = if (error) Omb.colors.error else Omb.colors.textSecondary)
}

/** "Last export 4 min ago", or that nothing went out yet or the last try failed. */
@Composable
internal fun lastExportLine(status: HealthConnectExport.Status): String =
    if (status.failed) {
        stringResource(R.string.settings_hc_last_failed)
    } else if (status.lastExportMillis == null) {
        stringResource(R.string.settings_hc_never)
    } else {
        stringResource(
            R.string.settings_hc_last,
            ago(status.lastExportMillis),
        )
    }

// ------------------------------------------------------------------ Data & backups hub

/** Settings → Data & backups: what's on the phone, backups, and moving data in and out. */
@Composable
internal fun DataBackupsPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val changes by health.changes.collectAsStateWithLifecycle()
    val counts by produceState<Map<String, Int>?>(null, changes) { value = health.counts("raw_files", "sleep", "workouts") }
    val importState by health.importState.collectAsStateWithLifecycle()
    val guardExport = rememberSensitiveExport()
    PushedScreen(stringResource(R.string.settings_data_hub_title), onBack = { navigator.back() }) {
        settingsSection(R.string.settings_data_section_phone) {
            row {
                SettingsNavRow(
                    stringResource(R.string.h_data_title),
                    counts?.let { stringResource(R.string.settings_data_summary, it["raw_files"] ?: 0, it["sleep"] ?: 0, it["workouts"] ?: 0) },
                    icon = R.drawable.ic_history,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.SYNCED_DATA)) }
            }
        }
        settingsSection(R.string.settings_data_section_backup) {
            row { BackupRow() }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_drive_title),
                    stringResource(R.string.traxk_drive_row),
                    icon = R.drawable.ic_shield_check,
                    iconContainer = Omb.colors.mintContainer,
                    iconContent = Omb.colors.onMintContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.DRIVE_BACKUP)) }
            }
            row { RestoreRow() }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_move_title),
                    stringResource(R.string.traxk_move_sub),
                    icon = R.drawable.ic_phone_android,
                ) { navigator.push(Route.SettingsSub(SettingsPage.MOVE_PHONE)) }
            }
            row { PreferencesExportRow() }
            row { PreferencesImportRow() }
        }
        settingsSection(R.string.traxk_control_section) {
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_perm_title),
                    stringResource(R.string.traxk_perm_sub),
                    icon = R.drawable.ic_shield_check,
                ) { navigator.push(Route.SettingsSub(SettingsPage.PERMISSION_HISTORY)) }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_keep_title),
                    stringResource(R.string.traxk_keep_sub),
                    icon = R.drawable.ic_schedule,
                ) { navigator.push(Route.SettingsSub(SettingsPage.RETENTION)) }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_share_title),
                    stringResource(R.string.traxk_share_sub),
                    icon = R.drawable.ic_lock,
                ) { navigator.push(Route.SettingsSub(SettingsPage.SHARED_ACCESS)) }
            }
        }
        settingsSection(R.string.settings_data_section_transfer) {
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_google_data),
                    stringResource(R.string.traxk_google_data_sub),
                    icon = R.drawable.ic_history,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.HEALTH_CONNECT)) }
            }
            if (health.healthConnectAvailability() == HealthConnectExport.Availability.AVAILABLE) {
                row {
                    SettingsNavRow(
                        stringResource(R.string.traxk_google_system),
                        stringResource(R.string.traxk_google_system_sub),
                        icon = R.drawable.ic_open_in_new,
                    ) { context.openSafely(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
                }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_integrations_title),
                    stringResource(R.string.traxk_integrations_sub),
                    icon = R.drawable.ic_sync,
                ) { navigator.push(Route.SettingsSub(SettingsPage.SYNC_INTEGRATIONS)) }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.h_data_csv),
                    stringResource(R.string.settings_csv_sub),
                    icon = R.drawable.ic_ios_share,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { guardExport { health.shareCsv() } }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.h_import_title),
                    if (importState.running) importState.step ?: stringResource(R.string.settings_import_running) else stringResource(R.string.settings_import_sub),
                    icon = R.drawable.ic_upload_file,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.IMPORT_MI_FITNESS)) }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_tracks_title),
                    stringResource(R.string.traxk_tracks_sub),
                    icon = R.drawable.ic_gps_fixed,
                    iconContainer = Omb.colors.primaryContainer,
                    iconContent = Omb.colors.onPrimaryContainer,
                ) { navigator.push(Route.SettingsSub(SettingsPage.IMPORT_TRACKS)) }
            }
        }
    }
}

// ------------------------------------------------------------------ Synced data

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SyncedDataPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val changes by health.changes.collectAsStateWithLifecycle()
    val counts by produceState<Map<String, Int>?>(null, changes) { value = health.counts("raw_files", "minutes", "sleep", "workouts", "cpap_nights") }
    val guardExport = rememberSensitiveExport()
    PushedScreen(stringResource(R.string.h_data_title), onBack = { navigator.back() }) {
        item {
            SettingsCard(null) {
                val c = counts
                EvenColumns(most = 2, gap = 8.dp, lineGap = 12.dp) {
                    CountTile(c?.get("raw_files"), stringResource(R.string.settings_data_files))
                    CountTile(c?.get("minutes"), stringResource(R.string.settings_data_minutes))
                    CountTile(c?.get("sleep"), stringResource(R.string.settings_data_sleeps))
                    CountTile(c?.get("workouts"), stringResource(R.string.settings_data_workouts))
                }
                BodyNote(stringResource(R.string.h_data_body))
            }
        }
        item {
            SettingsCard(stringResource(R.string.h_data_csv)) {
                BodyNote(stringResource(R.string.h_data_csv_note))
                PillButton(stringResource(R.string.h_data_csv), { guardExport(health::shareCsv) })
            }
        }
        item {
            SettingsCard(stringResource(R.string.traxk_json_export)) {
                BodyNote(stringResource(R.string.traxk_json_note))
                PillButton(stringResource(R.string.traxk_json_export), { guardExport(health::shareJson) })
            }
        }
        item {
            SettingsCard(stringResource(R.string.settings_data_files_title)) {
                BodyNote(stringResource(R.string.settings_data_files_body))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.h_data_reparse), health::reparse, style = PillStyle.TONAL)
                    PillButton(stringResource(R.string.h_data_share), { guardExport(health::shareRawFiles) }, style = PillStyle.TONAL)
                }
            }
        }
        item { GranularDeleteCard(health, cpap = (counts?.get("cpap_nights") ?: 0) > 0) }
    }
}

private enum class DeleteCategory { SLEEP, WORKOUTS, DIARY, CONNECTION_LOG }
private enum class DeleteRange { LAST_7D, LAST_30D, OLDER_90D, ALL }

/** With nights of the CPAP here, [cpap], whoever deletes their sleep is told that those go with it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GranularDeleteCard(health: HealthViewModel, cpap: Boolean) {
    val context = LocalContext.current
    val resources = LocalResources.current
    var category by remember { mutableStateOf(DeleteCategory.SLEEP) }
    var range by remember { mutableStateOf(DeleteRange.LAST_30D) }
    var confirming by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<String?>(null) }

    SettingsCard(stringResource(R.string.traxk_delete_title)) {
        BodyNote(stringResource(R.string.traxk_delete_body))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            DeleteCategory.entries.forEach { cat ->
                FilterChip(
                    selected = category == cat,
                    onClick = { category = cat; feedback = null },
                    label = {
                        Text(
                            stringResource(
                                when (cat) {
                                    DeleteCategory.SLEEP -> R.string.traxk_delete_cat_sleep
                                    DeleteCategory.WORKOUTS -> R.string.traxk_delete_cat_workouts
                                    DeleteCategory.DIARY -> R.string.traxk_delete_cat_diary
                                    DeleteCategory.CONNECTION_LOG -> R.string.traxk_delete_cat_conn
                                },
                            ),
                        )
                    },
                )
            }
        }
        if (category != DeleteCategory.CONNECTION_LOG) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DeleteRange.entries.forEach { r ->
                    FilterChip(
                        selected = range == r,
                        onClick = { range = r; feedback = null },
                        label = {
                            Text(
                                stringResource(
                                    when (r) {
                                        DeleteRange.LAST_7D -> R.string.traxk_delete_range_7d
                                        DeleteRange.LAST_30D -> R.string.traxk_delete_range_30d
                                        DeleteRange.OLDER_90D -> R.string.traxk_delete_range_older90
                                        DeleteRange.ALL -> R.string.traxk_delete_range_all
                                    },
                                ),
                            )
                        },
                    )
                }
            }
        }
        PillButton(stringResource(R.string.traxk_delete_action), { confirming = true }, style = PillStyle.TONAL)
        feedback?.let { BodyNote(it) }
    }

    if (confirming) {
        OmbSheet(onDismiss = { confirming = false }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.traxk_delete_confirm_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
                BodyNote(stringResource(R.string.traxk_delete_confirm_warning))
                if (cpap && category == DeleteCategory.SLEEP) BodyNote(stringResource(R.string.cpap_with_sleep_deleted))
                PillButton(
                    stringResource(R.string.traxk_delete_confirm_button),
                    {
                        confirming = false
                        val now = System.currentTimeMillis() / 1000L
                        val zone = ZoneId.systemDefault()
                        val todayDay = LocalDate.now(zone).toEpochDay()
                        val (fromSec, toSec) = when (range) {
                            DeleteRange.LAST_7D -> (now - 7 * 86_400L) to (now + 86_400L)
                            DeleteRange.LAST_30D -> (now - 30 * 86_400L) to (now + 86_400L)
                            DeleteRange.OLDER_90D -> 0L to (now - 90 * 86_400L)
                            DeleteRange.ALL -> 0L to (now + 86_400L)
                        }
                        val (fromDay, toDay) = when (range) {
                            DeleteRange.LAST_7D -> (todayDay - 7L) to (todayDay + 1L)
                            DeleteRange.LAST_30D -> (todayDay - 30L) to (todayDay + 1L)
                            DeleteRange.OLDER_90D -> Long.MIN_VALUE to (todayDay - 90L)
                            DeleteRange.ALL -> Long.MIN_VALUE to Long.MAX_VALUE
                        }
                        when (category) {
                            DeleteCategory.SLEEP -> {
                                health.deleteSleepData(fromSec, toSec)
                                feedback = resources.getString(R.string.traxk_delete_requested)
                            }
                            DeleteCategory.WORKOUTS -> {
                                health.deleteWorkoutData(fromSec, toSec)
                                feedback = resources.getString(R.string.traxk_delete_requested)
                            }
                            DeleteCategory.DIARY -> {
                                val count = SleepDiaryStore.deleteRange(context, fromDay, toDay) + DiscoveryStore.deleteReasons(context, fromDay, toDay)
                                feedback = resources.getString(R.string.traxk_delete_done_count, count)
                            }
                            DeleteCategory.CONNECTION_LOG -> {
                                ConnectionHistoryStore.clear(context)
                                feedback = resources.getString(R.string.traxk_delete_conn_cleared)
                            }
                        }
                    },
                    Modifier.fillMaxWidth(),
                    large = true,
                    container = Omb.colors.onRoseContainer,
                    content = Omb.colors.roseContainer,
                )
                PillButton(stringResource(R.string.cancel), { confirming = false }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
            }
        }
    }
}

@Composable
private fun CountTile(value: Int?, label: String) {
    Column(Modifier.clip(OmbShapes.inner).background(Omb.colors.surface).padding(14.dp)) {
        Text(value?.let { "%,d".format(it) } ?: "–", style = Omb.text.figureM, color = Omb.colors.text)
        Text(label, style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

// ------------------------------------------------------------------ Mi Fitness import

@Composable
internal fun ImportMiFitnessPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val state by health.importState.collectAsStateWithLifecycle()
    var picked by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            health.cancelMiFitnessAudit()
            picked = uris
        }
    }
    PushedScreen(stringResource(R.string.h_import_title), onBack = { navigator.back() }) {
        item {
            SettingsCard(null) {
                Text(stringResource(R.string.settings_import_lead), style = Omb.text.cardTitle, color = Omb.colors.text)
                BodyNote(stringResource(R.string.h_import_body))
            }
        }
        val report = state.audit
        if (report != null && !state.running) {
            item {
                ImportAuditCard(
                    report = report,
                    onConfirm = health::confirmMiFitnessImport,
                    onCancel = health::cancelMiFitnessAudit,
                )
            }
        }
        item {
            SettingsCard(null) {
                if (state.running) {
                    Text(state.step ?: stringResource(R.string.settings_import_running), style = Omb.text.rowTitle, color = Omb.colors.text)
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                    BodyNote(
                        if (state.auditing) stringResource(R.string.traxk_import_audit_progress, state.records)
                        else counted(R.plurals.h_import_progress, state.records),
                    )
                } else {
                    state.result?.let {
                        Text(it, style = Omb.text.rowTitle, color = Omb.colors.text)
                        SendImportedRow(health)
                    }
                    state.error?.let { BodyNote(it, error = true) }
                    PillButton(
                        stringResource(R.string.h_import_choose),
                        {
                            launcher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "text/csv", "text/comma-separated-values"))
                        },
                        large = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        item { Footnote(stringResource(R.string.settings_import_privacy)) }
    }
    if (picked.isNotEmpty()) {
        ImportPasswordSheet(
            onStart = { password ->
                health.auditMiFitness(picked, password)
                picked = emptyList()
            },
            onDismiss = { picked = emptyList() },
        )
    }
}

/** An import holds years, and only the last month of it goes to Health Connect by itself. */
@Composable
private fun SendImportedRow(health: HealthViewModel) {
    val enabled by health.healthConnectEnabledFlow.collectAsStateWithLifecycle()
    val status by health.healthConnect.collectAsStateWithLifecycle()
    if (!enabled) return
    BodyNote(stringResource(R.string.h_import_hc))
    PillButton(stringResource(R.string.h_hc_export_all), health::exportAllHistory, Modifier.fillMaxWidth(), style = PillStyle.TONAL, enabled = !status.running)
}

@Composable
private fun ImportAuditCard(
    report: club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Report,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    SettingsCard(stringResource(R.string.traxk_import_audit_title)) {
        BodyNote(stringResource(R.string.traxk_import_audit_no_write))
        EvenColumns(most = 2, gap = 8.dp, lineGap = 12.dp) {
            CountTile(report.validRecords, stringResource(R.string.traxk_import_audit_valid))
            CountTile(report.pendingRecords, stringResource(R.string.traxk_import_audit_pending))
            CountTile(report.duplicateRecords, stringResource(R.string.traxk_import_audit_duplicates))
            CountTile(report.incompatibleRecords, stringResource(R.string.traxk_import_audit_incompatible))
        }
        if (report.categories.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                report.categories.forEach { cat ->
                    Text(
                        stringResource(
                            R.string.traxk_import_audit_category_row,
                            stringResource(importCategoryLabel(cat.category)),
                            cat.pending,
                            cat.duplicate,
                        ),
                        style = Omb.text.rowSub,
                        color = Omb.colors.text,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.traxk_import_audit_meta, report.tablesFound, report.ignoredFiles, report.totalRows),
            style = Omb.text.meta,
            color = Omb.colors.textSecondary,
        )
        if (report.unknownKeyCounts.isNotEmpty()) {
            val topUnknown = report.unknownKeyCounts.entries
                .sortedByDescending { it.value }
                .take(5)
                .joinToString(", ") { "${it.key} (${it.value})" }
            Text(
                stringResource(R.string.traxk_import_audit_unknown_keys, topUnknown),
                style = Omb.text.meta,
                color = Omb.colors.textSecondary,
            )
        }
        when {
            report.tablesFound == 0 -> BodyNote(stringResource(R.string.traxk_import_no_tables))
            !report.hasPending -> BodyNote(stringResource(R.string.traxk_import_audit_nothing_pending))
        }
        PillButton(
            text = stringResource(R.string.traxk_import_audit_confirm),
            onClick = onConfirm,
            modifier = Modifier.fillMaxWidth(),
            enabled = report.hasPending,
            large = true,
        )
        PillButton(
            text = stringResource(R.string.cancel),
            onClick = onCancel,
            modifier = Modifier.fillMaxWidth(),
            style = PillStyle.TEXT,
        )
    }
}

private fun importCategoryLabel(category: club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category): Int =
    when (category) {
        club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category.MINUTES -> R.string.traxk_import_cat_minutes
        club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category.DAILY_SUMMARIES -> R.string.traxk_import_cat_daily
        club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category.SLEEP -> R.string.traxk_import_cat_sleep
        club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category.SLEEP_SCORES -> R.string.traxk_import_cat_sleep_scores
        club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category.WORKOUTS -> R.string.traxk_import_cat_workouts
        club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category.MANUAL -> R.string.traxk_import_cat_manual
        club.touchtech.openmemeband.protocol.mifitness.MiFitnessImportAudit.Category.VO2_MAX -> R.string.traxk_import_cat_vo2
    }

/** The export's password: used for this one import, never stored or logged. */
@Composable
private fun ImportPasswordSheet(onStart: (CharArray) -> Unit, onDismiss: () -> Unit) {
    // Plain remember, not rememberSaveable: the password must not end up in saved state.
    val password = remember { TextFieldState() }
    OmbSheet(onDismiss = { password.clearText(); onDismiss() }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.h_import_password_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.h_import_password_body), style = Omb.text.body, color = Omb.colors.textSecondary)
        }
        OutlinedSecureTextField(
            state = password,
            label = { Text(stringResource(R.string.h_import_password)) },
            textObfuscationMode = TextObfuscationMode.Hidden,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            shape = OmbShapes.small,
            modifier = Modifier.fillMaxWidth(),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.traxk_import_audit_start), {
                val chars = password.text.toString().toCharArray()
                password.clearText()
                onStart(chars)
            }, Modifier.fillMaxWidth(), large = true)
            PillButton(stringResource(R.string.cancel), { password.clearText(); onDismiss() }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}
