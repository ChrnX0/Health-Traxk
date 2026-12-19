package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantHttpError
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.health.SleepReportExport
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SleepAssistantSheet(sleep: HealthStore.Sleep, health: HealthViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val report by produceState<String?>(null, sleep) { value = health.sleepReport(sleep) }
    var provider by remember { mutableStateOf(SleepAssistantProvider.CLAUDE) }
    var model by remember { mutableStateOf(provider.defaultModel) }
    var key by remember { mutableStateOf("") }
    val defaultQuestion = stringResource(R.string.traxk_ai_default_question)
    val generalQuestion = stringResource(R.string.traxk_ai_general_question)
    var question by remember { mutableStateOf(defaultQuestion) }
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var includeDates by remember { mutableStateOf(false) }
    val data = remember(report, includeDates) {
        report?.let { if (includeDates) it else SleepReportExport.withoutDates(it) }
    }

    OmbSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.traxk_ai_sleep), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(if (provider.usesSleepReport) R.string.traxk_ai_privacy else R.string.traxk_ai_general_privacy),
            style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SleepAssistantProvider.entries.forEach { option ->
                FilterChip(
                    selected = provider == option,
                    enabled = !busy,
                    label = { Text(option.label) },
                    onClick = {
                        if (provider == option) return@FilterChip
                        if (provider.usesSleepReport != option.usesSleepReport) {
                            question = if (option.usesSleepReport) defaultQuestion else generalQuestion
                        }
                        provider = option
                        model = option.defaultModel
                        key = ""
                        reply = null
                        error = null
                        expanded = false
                    },
                )
            }
        }
        OutlinedTextField(key, { if (it.length <= 512) key = it }, label = { Text(stringResource(R.string.traxk_ai_key)) },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            visualTransformation = PasswordVisualTransformation())
        OutlinedTextField(model, { if (it.length <= 100) model = it }, label = { Text(stringResource(R.string.traxk_ai_model)) },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(question, { if (it.length <= 2000) question = it }, label = { Text(stringResource(R.string.traxk_ai_question)) },
            enabled = !busy, modifier = Modifier.fillMaxWidth())
        if (data != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.traxk_ai_include_dates), Modifier.weight(1f), style = Omb.text.body)
                Switch(checked = includeDates, onCheckedChange = { includeDates = it }, enabled = !busy)
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(when {
                    expanded -> R.string.traxk_ai_hide_data
                    provider.usesSleepReport -> R.string.traxk_ai_preview
                    else -> R.string.traxk_ai_preview_report
                }))
            }
            if (expanded) SelectionContainer { Text(data, style = Omb.text.meta, color = Omb.colors.textSecondary) }
        }
        Button(
            enabled = (!provider.usesSleepReport || data != null) && !busy && question.isNotBlank() &&
                SleepAssistant.valid(key.trim(), model.trim()),
            onClick = {
                val payload = data.takeIf { provider.usesSleepReport }
                if (provider.usesSleepReport && payload == null) return@Button
                busy = true
                error = null
                reply = null
                scope.launch {
                    try {
                        reply = SleepAssistant.ask(provider, key.trim(), model.trim(), question.trim(), payload)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: SleepAssistantHttpError) {
                        error = context.getString(R.string.traxk_ai_http, failure.status)
                    } catch (_: Exception) {
                        error = context.getString(R.string.traxk_ai_failed)
                    } finally {
                        busy = false
                    }
                }
            },
        ) {
            Text(if (busy) stringResource(R.string.traxk_ai_asking) else stringResource(R.string.traxk_ai_send, provider.label))
        }
        error?.let { Text(it, style = Omb.text.body, color = Omb.colors.error) }
        reply?.let { SelectionContainer { Text(it, style = Omb.text.body, color = Omb.colors.text) } }
        TextButton(onClick = {
            val payload = data ?: return@TextButton
            scope.launch {
                try {
                    SleepReportExport.shareWorkspace(context, payload)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    error = context.getString(R.string.traxk_ai_failed)
                }
            }
        }, enabled = data != null && !busy) {
            Text(stringResource(R.string.traxk_ai_share_workspace))
        }
    }
}
