package club.touchtech.openmemeband.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.ui.AppMessages
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.failed
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.noRoom
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Data: save the app's data to a file. */
@Composable
internal fun BackupRow(health: HealthViewModel = viewModel()) {
    val context = LocalContext.current.applicationContext
    val resources = LocalResources.current
    var busy by retain { mutableStateOf(false) }
    val guardExport = rememberSensitiveExport()
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        // Not of this row: the page may be left meanwhile, and a backup that failed can't go by in silence.
        health.viewModelScope.launch {
            val done = withContext(Dispatchers.IO) { runCatching { AppBackup.backup(context, uri) } }
            busy = false
            health.tell(done.fold({ files -> BandMessage(R.plurals.backup_saved, listOf(files), quantity = files) }) { context.failed(it, R.string.backup_failed, R.string.no_room_for_backup) })
        }
    }
    SettingsNavRow(
        stringResource(R.string.backup_title),
        stringResource(if (busy) R.string.backup_saving else R.string.backup_sub),
        icon = R.drawable.ic_download,
        iconContainer = Omb.colors.mintContainer,
        iconContent = Omb.colors.onMintContainer,
        enabled = !busy,
    ) { guardExport { create.launch("health-traxk-backup-${LocalDate.now()}.zip") } }
}

/** Settings → Data: pick a backup, see what's in it, then restart into it. */
@Composable
internal fun RestoreRow() {
    val (busy, launchRestore) = rememberRestoreBackupAction()
    SettingsNavRow(
        stringResource(R.string.restore_title),
        stringResource(if (busy) R.string.restore_reading else R.string.restore_sub),
        icon = R.drawable.ic_refresh,
        iconContainer = Omb.colors.sunContainer,
        iconContent = Omb.colors.onSunContainer,
        enabled = !busy,
        onClick = launchRestore,
    )
}

/**
 * Remembers the document picker, staging state and confirmation sheet for restoring a backup.
 * Returns `(busy, launch)` so both Settings → Data & backups and first-run onboarding share it.
 */
@Composable
internal fun rememberRestoreBackupAction(): Pair<Boolean, () -> Unit> {
    val context = LocalContext.current.applicationContext
    val resources = LocalResources.current
    val messages: AppMessages = viewModel()
    // A backup of years takes a while to read, and the phone may be turned meanwhile.
    val scope = retainScope()
    var busy by retain { mutableStateOf(false) }
    var staged by retain { mutableStateOf<AppBackup.Summary?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { AppBackup.stageRestore(context, uri) }.getOrDefault(AppBackup.RestoreResult.NotABackup) }
            busy = false
            when (result) {
                is AppBackup.RestoreResult.Staged -> staged = result.summary
                AppBackup.RestoreResult.NotABackup -> messages.show(resources.getString(R.string.restore_not_a_backup))
                AppBackup.RestoreResult.TooNew -> messages.show(resources.getString(R.string.restore_too_new))
                AppBackup.RestoreResult.NoRoom -> messages.show(context.noRoom(R.string.no_room_to_restore), resources)
            }
        }
    }

    staged?.let { summary ->
        RestoreConfirmSheet(summary) {
            staged = null
            AppBackup.cancelStaged(context)
        }
    }
    return busy to { pick.launch(arrayOf("application/zip", "application/octet-stream")) }
}

/** What a staged backup holds, and the last question before the app restarts into it. */
@Composable
internal fun RestoreConfirmSheet(summary: AppBackup.Summary, cancel: () -> Unit) {
    val context = LocalContext.current
    OmbSheet(onDismiss = cancel) {
        SheetHead(
            stringResource(R.string.restore_confirm_title),
            stringResource(R.string.restore_confirm_from, whenText(summary.createdAt / 1000, inside = true), summary.versionName),
            stringResource(R.string.restore_confirm_body),
        )
        if (summary.lacks) BodyNote(stringResource(R.string.restore_confirm_lacks), error = true)
        SheetFoot(stringResource(R.string.restore_confirm_button), { AppBackup.confirmAndRestart(context) }) {
            WayOut(stringResource(R.string.perm_not_now), onClick = cancel)
        }
    }
}
