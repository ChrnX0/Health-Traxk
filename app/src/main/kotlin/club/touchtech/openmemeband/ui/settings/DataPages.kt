package club.touchtech.openmemeband.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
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
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.RecordCount
import club.touchtech.openmemeband.health.RecordKind
import club.touchtech.openmemeband.health.RecordTime
import club.touchtech.openmemeband.health.localizedHealthExport
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.today.ago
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
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.launch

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
    WholeLines(text, Omb.text.rowSub, if (error) Omb.colors.error else Omb.colors.textSecondary, modifier)
}

/** "Last export 4 min ago", or that nothing went out yet, a history is on its way or the last try failed. */
@Composable
internal fun lastExportLine(status: HealthConnectExport.Status, history: HealthConnectExport.History?): String =
    if (status.failed || history?.failed == true) {
        stringResource(R.string.settings_hc_last_failed)
    } else if (history != null) {
        historyTitle(history)
    } else if (status.lastExportMillis == null) {
        stringResource(R.string.settings_hc_never)
    } else {
        stringResource(
            R.string.settings_hc_last,
            ago(status.lastExportMillis),
        )
    }

// ------------------------------------------------------------------ Data & backups hub

/** What the phone keeps, as the rows that open it say it: "312 files · 41 sleep periods · 18 workouts". */
@Composable
internal fun keptSummary(counts: Map<String, Int>): String = listOf(
    counted(R.plurals.count_files, counts["raw_files"] ?: 0),
    counted(R.plurals.count_sleeps, counts["sleep"] ?: 0),
    counted(R.plurals.count_workouts, counts["workouts"] ?: 0),
).joinToString("\u00A0· ")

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
                    counts?.let { keptSummary(it) },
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
                    driveBackupLine(),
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
        item { Footnote(stringResource(R.string.backup_note)) }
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
                    CountTile(R.plurals.count_files, c?.get("raw_files"))
                    CountTile(R.plurals.count_minutes, c?.get("minutes"))
                    CountTile(R.plurals.count_sleeps, c?.get("sleep"))
                    CountTile(R.plurals.count_workouts, c?.get("workouts"))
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
        item { GranularDeleteCard(health) }
    }
}

@get:StringRes
private val RecordKind.label: Int
    get() = when (this) {
        RecordKind.SLEEP -> R.string.traxk_delete_cat_sleep
        RecordKind.WORKOUTS -> R.string.traxk_delete_cat_workouts
        RecordKind.OMRON -> R.string.traxk_delete_cat_omron
        RecordKind.DIARY -> R.string.traxk_delete_cat_diary
        RecordKind.CONNECTIONS -> R.string.traxk_delete_cat_conn
    }

@get:StringRes
private val RecordTime.label: Int
    get() = when (this) {
        RecordTime.LAST_7D -> R.string.traxk_delete_range_7d
        RecordTime.LAST_30D -> R.string.traxk_delete_range_30d
        RecordTime.OLDER_90D -> R.string.traxk_delete_range_older90
        RecordTime.ALL -> R.string.traxk_delete_range_all
    }

/** What is asked to be deleted, counted at that moment: the question and the deletion are about this, whatever is picked meanwhile. */
private class Deletion(val kind: RecordKind, val time: RecordTime, val count: RecordCount)

@Composable
private fun GranularDeleteCard(health: HealthViewModel) {
    val scope = retainScope()
    // Kept when the phone turns: back at the first choice, the button would delete other records than those picked.
    var kind by rememberSaveable { mutableStateOf(RecordKind.SLEEP) }
    var time by rememberSaveable { mutableStateOf(RecordTime.LAST_30D) }
    var asked by retain { mutableStateOf<Deletion?>(null) }

    SettingsCard(stringResource(R.string.traxk_delete_title)) {
        BodyNote(stringResource(R.string.traxk_delete_body))
        DeleteChoice(RecordKind.entries, kind, { it.label }) { kind = it; asked = null }
        if (kind != RecordKind.CONNECTIONS) DeleteChoice(RecordTime.entries, time, { it.label }) { time = it; asked = null }
        PillButton(stringResource(R.string.traxk_delete_action), { scope.launch { asked = Deletion(kind, time, health.countRecords(kind, time)) } }, style = PillStyle.TONAL)
        if (asked?.count?.all == 0) BodyNote(stringResource(R.string.traxk_delete_none))
    }

    asked?.takeIf { it.count.all > 0 }?.let { picked ->
        OmbSheet(onDismiss = { asked = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(counted(R.plurals.traxk_delete_question, picked.count.all), style = Omb.text.sheetTitle, color = Omb.colors.text)
                val chosen = listOfNotNull(picked.kind.label, picked.time.label.takeIf { picked.kind != RecordKind.CONNECTIONS }).map { stringResource(it) }
                Text(chosen.joinToString("\u00A0· "), style = Omb.text.cardTitle, color = Omb.colors.text)
                BodyNote(stringResource(if (picked.kind == RecordKind.OMRON) R.string.omron_delete_warning else R.string.traxk_delete_confirm_warning))
                if (picked.count.cpap > 0) BodyNote(stringResource(R.string.cpap_with_sleep_deleted))
                PillButton(
                    stringResource(R.string.traxk_delete_confirm_button),
                    {
                        asked = null
                        health.deleteRecords(picked.kind, picked.time)
                    },
                    Modifier.fillMaxWidth(),
                    large = true,
                    container = Omb.colors.onRoseContainer,
                    content = Omb.colors.roseContainer,
                )
                PillButton(stringResource(R.string.cancel), { asked = null }, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> DeleteChoice(options: List<T>, selected: T, label: (T) -> Int, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(stringResource(label(option))) })
        }
    }
}

/** The number over its noun, which goes with it: "1" over "treino", "2" over "treinos". */
@Composable
private fun CountTile(@PluralsRes noun: Int, n: Int?) = CountTile(n, counted(noun, n ?: 0).substringAfter('\u00A0'))

@Composable
private fun CountTile(value: Int?, label: String) {
    Column(Modifier.clip(OmbShapes.inner).background(Omb.colors.surface).saidAsOne().padding(14.dp)) {
        FigureText(value?.let { "%,d".format(it) }, Omb.text.figureM, Omb.colors.text)
        Text(label, style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

// ------------------------------------------------------------------ Mi Fitness import

@Composable
internal fun ImportMiFitnessPage(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val state by health.importState.collectAsStateWithLifecycle()
    var picked by retain { mutableStateOf<List<Uri>>(emptyList()) }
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
    val history by health.history.collectAsStateWithLifecycle()
    if (!enabled) return
    // One kind alone leaves the rest of the import behind.
    history?.takeIf { it.only == null }?.let {
        Text(stringResource(R.string.hcx_history_import), style = Omb.text.rowTitle, color = Omb.colors.text)
        HistoryProgress(it)
        return
    }
    BodyNote(stringResource(R.string.h_import_hc))
    PillButton(stringResource(R.string.h_hc_export_all), { health.sendHistory() }, Modifier.fillMaxWidth(), style = PillStyle.TONAL, enabled = !status.running)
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
            listOf(
                counted(R.plurals.count_tables, report.tablesFound),
                counted(R.plurals.count_files_ignored, report.ignoredFiles),
                counted(R.plurals.traxk_share_rows, report.totalRows),
            ).joinToString("\u00A0· "),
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
    // Turning the phone keeps it, and it never goes to the saved state on disk.
    val password = retain { TextFieldState() }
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
