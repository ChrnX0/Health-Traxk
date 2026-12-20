package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedSecureTextField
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import android.text.format.DateUtils
import club.touchtech.openmemeband.health.AssistantHistoryStore
import club.touchtech.openmemeband.health.AssistantVault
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
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val report by produceState<String?>(null, sleep) { value = health.sleepReport(sleep) }
    var provider by remember { mutableStateOf(SleepAssistantProvider.CLAUDE) }
    var model by remember { mutableStateOf(provider.defaultModel) }
    var hasSavedKey by remember(provider) { mutableStateOf(AssistantVault.hasKey(context, provider)) }
    val keyState = remember(provider) { TextFieldState(AssistantVault.load(context, provider).orEmpty()) }
    var saveKey by remember(provider) { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var logEntries by remember { mutableStateOf(AssistantHistoryStore.list(context)) }
    val defaultQuestion = stringResource(R.string.traxk_ai_default_question)
    val generalQuestion = stringResource(R.string.traxk_ai_general_question)
    var question by remember { mutableStateOf(defaultQuestion) }
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var reply by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var includeDates by remember { mutableStateOf(false) }
    var stripSourceMeta by remember { mutableStateOf(false) }
    val baseData = remember(report, includeDates, stripSourceMeta) {
        report?.let { raw ->
            val dated = if (includeDates) raw else SleepReportExport.withoutDates(raw)
            if (stripSourceMeta) SleepReportExport.stripMetadata(dated) else dated
        }
    }
    var editablePayload by remember(baseData) { mutableStateOf(baseData.orEmpty()) }
    val currentPayload = editablePayload.takeIf { it.isNotBlank() && baseData != null }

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
                        reply = null
                        error = null
                        expanded = false
                    },
                )
            }
        }
        OutlinedSecureTextField(
            state = keyState,
            label = { Text(stringResource(R.string.traxk_ai_key)) },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            textObfuscationMode = TextObfuscationMode.Hidden,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.traxk_ai_save_key), Modifier.weight(1f), style = Omb.text.rowSub)
            Switch(checked = saveKey || hasSavedKey, onCheckedChange = { checked ->
                saveKey = checked
                if (!checked && hasSavedKey) {
                    AssistantVault.remove(context, provider)
                    hasSavedKey = false
                }
            }, enabled = !busy)
        }
        if (hasSavedKey) {
            Text(stringResource(R.string.traxk_ai_saved_key), style = Omb.text.meta, color = Omb.colors.textSecondary)
            TextButton(onClick = {
                AssistantVault.remove(context, provider)
                hasSavedKey = false
                saveKey = false
                keyState.clearText()
            }, enabled = !busy) {
                Text(stringResource(R.string.traxk_ai_remove_key))
            }
        }
        OutlinedTextField(model, { if (it.length <= 100) model = it }, label = { Text(stringResource(R.string.traxk_ai_model)) },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        val costEstimate = remember(model, question, editablePayload, provider) {
            val promptLen = question.length + (if (provider.usesSleepReport) editablePayload.length else 0)
            club.touchtech.openmemeband.protocol.activity.AssistantCostEstimate.estimate(model.trim(), promptLen)
        }
        costEstimate?.let { est ->
            Text(
                stringResource(R.string.traxk_ai_cost_estimate, est.estimatedUsd, est.inputTokens, est.maxOutputTokens),
                style = Omb.text.meta,
                color = Omb.colors.textSecondary,
            )
        }
        OutlinedTextField(question, { if (it.length <= 2000) question = it }, label = { Text(stringResource(R.string.traxk_ai_question)) },
            enabled = !busy, modifier = Modifier.fillMaxWidth())
        if (baseData != null && provider.usesSleepReport) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.traxk_ai_include_dates), Modifier.weight(1f), style = Omb.text.body)
                Switch(checked = includeDates, onCheckedChange = { includeDates = it }, enabled = !busy)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.traxk_ai_strip_meta), Modifier.weight(1f), style = Omb.text.body)
                Switch(checked = stripSourceMeta, onCheckedChange = { stripSourceMeta = it }, enabled = !busy)
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.traxk_ai_hide_data else R.string.traxk_ai_preview))
            }
            if (expanded) {
                OutlinedTextField(
                    value = editablePayload,
                    onValueChange = { if (it.length <= 32_000) editablePayload = it },
                    label = { Text(stringResource(R.string.traxk_ai_edit_preview_label)) },
                    enabled = !busy,
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (editablePayload != baseData) {
                    TextButton(onClick = { editablePayload = baseData }, enabled = !busy) {
                        Text(stringResource(R.string.traxk_ai_reset_preview))
                    }
                }
            }
        }
        val cleanKey = keyState.text.toString().trim()
        Button(
            enabled = (!provider.usesSleepReport || currentPayload != null) && !busy && question.isNotBlank() &&
                cleanKey.length <= 512 && SleepAssistant.valid(cleanKey, model.trim()),
            onClick = {
                val payload = currentPayload.takeIf { provider.usesSleepReport }
                if (provider.usesSleepReport && payload == null) return@Button
                val cleanModel = model.trim()
                if (saveKey) {
                    runCatching { AssistantVault.save(context, provider, cleanKey) }
                        .onSuccess { hasSavedKey = true }
                }
                busy = true
                error = null
                reply = null
                scope.launch {
                    try {
                        AssistantHistoryStore.record(context, provider, cleanModel, includeDates)
                        logEntries = AssistantHistoryStore.list(context)
                        reply = SleepAssistant.ask(provider, cleanKey, cleanModel, question.trim(), payload)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (failure: SleepAssistantHttpError) {
                        error = resources.getString(R.string.traxk_ai_http, failure.status)
                    } catch (_: Exception) {
                        error = resources.getString(R.string.traxk_ai_failed)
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
            val payload = currentPayload ?: return@TextButton
            scope.launch {
                try {
                    SleepReportExport.shareWorkspace(context, payload)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (_: Exception) {
                    error = resources.getString(R.string.traxk_ai_failed)
                }
            }
        }, enabled = currentPayload != null && !busy) {
            Text(stringResource(R.string.traxk_ai_share_workspace))
        }
        TextButton(onClick = { showLog = !showLog }) {
            Text(stringResource(R.string.traxk_ai_log_title))
        }
        if (showLog) {
            if (logEntries.isEmpty()) {
                Text(stringResource(R.string.traxk_ai_log_empty), style = Omb.text.meta, color = Omb.colors.textSecondary)
            } else {
                logEntries.take(10).forEach { entry ->
                    val whenText = DateUtils.formatDateTime(
                        context, entry.timestampMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
                    )
                    val category = stringResource(
                        if (entry.category == "sleep_session") R.string.traxk_ai_log_cat_sleep
                        else R.string.traxk_ai_log_cat_question,
                    )
                    val dates = stringResource(
                        if (entry.includedDates) R.string.traxk_ai_log_dates_yes else R.string.traxk_ai_log_dates_no,
                    )
                    Text(
                        stringResource(R.string.traxk_ai_log_entry, whenText, entry.provider, entry.model, "$category · $dates"),
                        style = Omb.text.meta,
                        color = Omb.colors.textSecondary,
                    )
                }
                TextButton(onClick = {
                    AssistantHistoryStore.clear(context)
                    logEntries = emptyList()
                }) {
                    Text(stringResource(R.string.traxk_ai_log_clear))
                }
            }
        }
    }
}
