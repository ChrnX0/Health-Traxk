package club.touchtech.openmemeband.ui.settings

import android.app.Activity
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.backup.AppBackup
import club.touchtech.openmemeband.backup.DriveBackup
import club.touchtech.openmemeband.backup.DriveBackupApi
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dateTimeText
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class PasswordAction { ENABLE, RESTORE }

@Composable
internal fun DriveBackupPage() {
    val navigator = nav
    val context = LocalContext.current
    val drive = remember(context) { DriveBackup.get(context) }
    val status by drive.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }
    var passwordAction by remember { mutableStateOf<PasswordAction?>(null) }
    var copies by remember { mutableStateOf<List<DriveBackupApi.Copy>>(emptyList()) }
    var chosen by remember { mutableStateOf<DriveBackupApi.Copy?>(null) }
    var staged by remember { mutableStateOf<AppBackup.Summary?>(null) }

    fun run(action: suspend () -> Unit) {
        if (working) return
        working = true
        message = null
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiException) {
                message = if (failure.statusCode == 10) R.string.traxk_drive_oauth_missing else R.string.traxk_drive_authorize_failed
            } catch (_: DriveBackup.AuthorizationRequired) {
                message = R.string.traxk_drive_issue_auth
            } catch (failure: net.lingala.zip4j.exception.ZipException) {
                message = if (failure.type == net.lingala.zip4j.exception.ZipException.Type.WRONG_PASSWORD) {
                    R.string.traxk_drive_password_wrong
                } else {
                    R.string.traxk_drive_archive_corrupt
                }
            } catch (_: Exception) {
                message = R.string.traxk_drive_issue_connection
            } finally {
                working = false
            }
        }
    }

    val connect = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) run { drive.connect(drive.authorizationResult(result.data)) }
    }
    val email = status.email
    val enabled = !working && !status.busy

    PushedScreen(stringResource(R.string.traxk_drive_title), onBack = { navigator.back() }) {
        settingsSection(R.string.traxk_drive_account) {
            row {
                SettingsNavRow(
                    stringResource(if (email == null) R.string.traxk_drive_connect else R.string.traxk_drive_switch_account),
                    email ?: stringResource(R.string.traxk_drive_access),
                    icon = R.drawable.ic_shield_check,
                    enabled = enabled,
                ) {
                    run {
                        val result = drive.authorize()
                        val resolution = result.pendingIntent
                        if (result.hasResolution() && resolution != null) {
                            connect.launch(IntentSenderRequest.Builder(resolution.intentSender).build())
                        } else {
                            drive.connect(result)
                        }
                    }
                }
            }
            if (email != null) row {
                SettingsNavRow(
                    stringResource(R.string.traxk_drive_disconnect),
                    stringResource(R.string.traxk_drive_disconnect_sub),
                    enabled = enabled,
                ) { run { drive.disconnect() } }
            }
        }
        if (email != null) settingsSection(R.string.traxk_drive_copies) {
            row {
                SettingsNavRow(
                    stringResource(if (status.automatic) R.string.traxk_drive_turn_off else R.string.traxk_drive_turn_on),
                    stringResource(R.string.traxk_drive_daily),
                    icon = R.drawable.ic_sync,
                    enabled = enabled,
                ) {
                    if (status.automatic) run { drive.disable() }
                    else passwordAction = PasswordAction.ENABLE
                }
            }
            if (status.automatic) row {
                SettingsNavRow(stringResource(R.string.traxk_drive_upload), null, enabled = enabled) {
                    drive.enqueueNow()
                    message = R.string.traxk_drive_queued
                }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_drive_restore),
                    stringResource(R.string.traxk_drive_restore_sub),
                    icon = R.drawable.ic_download,
                    enabled = enabled,
                ) {
                    run {
                        val found = drive.copies()
                        when (found.size) {
                            0 -> message = R.string.traxk_drive_no_copy
                            1 -> { chosen = found.single(); passwordAction = PasswordAction.RESTORE }
                            else -> copies = found
                        }
                    }
                }
            }
        }
        item {
            SettingsCard(null) {
                Text(stringResource(R.string.traxk_drive_scope), style = Omb.text.body, color = Omb.colors.text)
                status.lastUpload?.let {
                    val whenSaved = dateTimeText(context, it, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
                    BodyNote(stringResource(R.string.traxk_drive_last, whenSaved))
                }
                if (status.busy || working) BodyNote(stringResource(R.string.traxk_drive_working))
                val issue = when (status.issue) {
                    DriveBackup.Issue.AUTHORIZATION -> R.string.traxk_drive_issue_auth
                    DriveBackup.Issue.PASSWORD -> R.string.traxk_drive_issue_password
                    DriveBackup.Issue.CONNECTION -> R.string.traxk_drive_issue_connection
                    DriveBackup.Issue.EMPTY_HISTORY -> R.string.traxk_drive_issue_empty
                    DriveBackup.Issue.STORAGE_FULL -> R.string.traxk_drive_issue_full
                    null -> null
                }
                issue?.let { BodyNote(stringResource(it)) }
                message?.let { BodyNote(stringResource(it)) }
            }
        }
    }

    passwordAction?.let { action ->
        DrivePasswordSheet(action, onDismiss = { passwordAction = null }) { password ->
            passwordAction = null
            run {
                if (action == PasswordAction.ENABLE) {
                    drive.enable(password)
                } else {
                    val copy = chosen ?: return@run
                    when (val checked = drive.restore(copy, password)) {
                        is AppBackup.RestoreResult.Staged -> staged = checked.summary
                        AppBackup.RestoreResult.TooNew -> message = R.string.restore_too_new
                        AppBackup.RestoreResult.NotABackup -> message = R.string.restore_not_a_backup
                    }
                }
            }
        }
    }
    if (copies.isNotEmpty()) {
        OmbSheet(onDismiss = { copies = emptyList() }) {
            Text(stringResource(R.string.traxk_drive_choose), style = Omb.text.sheetTitle, color = Omb.colors.text)
            BodyNote(stringResource(R.string.traxk_drive_choose_help))
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                copies.forEach { copy ->
                    val made = dateTimeText(
                        context, copy.modifiedAt,
                        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME,
                    )
                    SettingsNavRow(made, Formatter.formatShortFileSize(context, copy.size)) {
                        chosen = copy
                        copies = emptyList()
                        passwordAction = PasswordAction.RESTORE
                    }
                }
            }
        }
    }
    staged?.let { summary ->
        val cancel = {
            staged = null
            AppBackup.cancelStaged(context)
        }
        OmbSheet(onDismiss = cancel) {
            Text(stringResource(R.string.restore_confirm_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            val made = dateTimeText(context, summary.createdAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
            BodyNote(stringResource(R.string.restore_confirm_from, made, summary.versionName))
            BodyNote(stringResource(R.string.restore_confirm_body))
            PillButton(stringResource(R.string.restore_confirm_button), { AppBackup.confirmAndRestart(context) }, Modifier.fillMaxWidth(), large = true)
            PillButton(stringResource(R.string.perm_not_now), cancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
}

@Composable
private fun DrivePasswordSheet(action: PasswordAction, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val password = remember { TextFieldState() }
    val repeated = remember { TextFieldState() }
    val creating = action == PasswordAction.ENABLE
    val pwText = password.text.toString()
    val repText = repeated.text.toString()
    val valid = if (creating) {
        pwText.length <= 256 && pwText.trim().length >= DriveBackup.MIN_PASSWORD && repText == pwText
    } else {
        pwText.isNotEmpty() && pwText.length <= 256
    }
    val dismiss = {
        password.clearText()
        repeated.clearText()
        onDismiss()
    }
    OmbSheet(onDismiss = dismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(if (creating) R.string.traxk_drive_turn_on else R.string.traxk_drive_restore),
                style = Omb.text.sheetTitle, color = Omb.colors.text,
            )
            if (creating) BodyNote(stringResource(R.string.traxk_drive_password_help, DriveBackup.MIN_PASSWORD))
            PasswordField(password, stringResource(R.string.traxk_drive_password))
            if (creating) PasswordField(repeated, stringResource(R.string.traxk_drive_password_repeat))
            PillButton(
                stringResource(if (creating) R.string.traxk_drive_turn_on else R.string.traxk_drive_check_copy),
                {
                    val chosen = password.text.toString()
                    password.clearText()
                    repeated.clearText()
                    onConfirm(chosen)
                },
                Modifier.fillMaxWidth(),
                enabled = valid,
                large = true,
            )
        }
    }
}

@Composable
private fun PasswordField(state: TextFieldState, label: String) {
    OutlinedSecureTextField(
        state = state,
        label = { Text(label) },
        modifier = Modifier.fillMaxWidth(),
        textObfuscationMode = TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
}
