package club.touchtech.openmemeband.ui.settings

import club.touchtech.openmemeband.ui.band.ConfirmDialog
import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.SyncIntegrations
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dateTimeText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SyncIntegrationsPage() {
    val navigator = nav
    val context = LocalContext.current
    val integrations = remember(context) { SyncIntegrations.get(context) }
    val status by integrations.status.collectAsStateWithLifecycle()
    val scope = retainScope()
    var editing by retain { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    PushedScreen(stringResource(R.string.traxk_integrations_title), onBack = { navigator.back() }) {
        settingsSection(R.string.traxk_integrations_automation) {
            row {
                SettingsSwitchRow(
                    stringResource(R.string.traxk_integrations_tasker),
                    stringResource(R.string.traxk_integrations_tasker_action, SyncIntegrations.ACTION),
                    checked = status.tasker,
                ) { integrations.setTasker(it) }
            }
            row {
                SettingsNavRow(
                    stringResource(R.string.traxk_integrations_webhook),
                    status.host ?: stringResource(R.string.traxk_integrations_configure),
                ) { editing = true }
            }
            if (status.host != null) row {
                SettingsNavRow(stringResource(R.string.traxk_integrations_remove), null) { removing = true }
            }
        }
        item {
            SettingsCard(null) {
                BodyNote(stringResource(R.string.traxk_integrations_privacy))
                status.lastDelivery?.let { time ->
                    val formatted = dateTimeText(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
                    BodyNote(stringResource(R.string.traxk_integrations_sent, formatted))
                }
                if (status.failure) BodyNote(stringResource(R.string.traxk_integrations_failed), error = true)
            }
        }
    }
    if (removing) {
        ConfirmDialog(
            question = stringResource(R.string.traxk_integrations_remove_q, status.host.orEmpty()),
            confirm = stringResource(R.string.traxk_integrations_remove),
            onConfirm = {
                removing = false
                integrations.clearWebhook()
            },
            onDismiss = { removing = false },
        )
    }
    if (editing) {
        // The address can hold a password of its own, so it's never written to disk.
        val url = retain { TextFieldState() }
        var rejectedUrl by retain { mutableStateOf<String?>(null) }
        var saving by retain { mutableStateOf(false) }
        val currentUrl = url.text.toString()
        val invalid = currentUrl == rejectedUrl || currentUrl.length > 2048
        OmbSheet(onDismiss = { if (!saving) editing = false }) {
            Text(stringResource(R.string.traxk_integrations_webhook), style = Omb.text.sheetTitle, color = Omb.colors.text)
            status.host?.let { BodyNote(stringResource(R.string.traxk_integrations_active, it)) }
            BodyNote(stringResource(R.string.traxk_integrations_privacy))
            OutlinedSecureTextField(
                state = url,
                enabled = !saving, isError = invalid, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                textObfuscationMode = TextObfuscationMode.Hidden,
                label = { Text(stringResource(R.string.traxk_integrations_url)) },
            )
            if (invalid) BodyNote(stringResource(R.string.traxk_integrations_invalid), error = true)
            PillButton(stringResource(R.string.traxk_integrations_enable), {
                saving = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { integrations.setWebhook(currentUrl) }
                        editing = false
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        rejectedUrl = currentUrl
                    } finally {
                        saving = false
                    }
                }
            }, Modifier.fillMaxWidth(), enabled = !saving && !invalid && currentUrl.isNotBlank(), large = true)
        }
    }
}
