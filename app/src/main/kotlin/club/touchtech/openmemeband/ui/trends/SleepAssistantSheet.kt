package club.touchtech.openmemeband.ui.trends

import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Route
import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.then
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.AssistantHistoryStore
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.AssistantWording
import club.touchtech.openmemeband.health.GuidancePrefs
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantHttpError
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.health.SleepReportExport
import club.touchtech.openmemeband.protocol.activity.AssistantAnswerComparison
import club.touchtech.openmemeband.protocol.activity.AssistantAnswerText
import club.touchtech.openmemeband.protocol.activity.AssistantCostEstimate
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.features.clipWords
import club.touchtech.openmemeband.ui.components.Button
import club.touchtech.openmemeband.ui.components.KeepFirst
import club.touchtech.openmemeband.ui.components.NoLineBreaks
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dateTimeText
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Key, model and save choice for one provider; a fresh one per provider, loaded from the vault. */
@Stable
private class ProviderCredentials(context: Context, val provider: SleepAssistantProvider, task: GuidancePrefs.Task) {
    val keyState = TextFieldState(AssistantVault.load(context, provider).orEmpty())
    var hasSavedKey by mutableStateOf(AssistantVault.hasKey(context, provider))
    var saveKey by mutableStateOf(false)
    var model by mutableStateOf(GuidancePrefs.choice(context, task)?.takeIf { it.provider == provider }?.model ?: provider.defaultModel)

    val cleanKey: String get() = keyState.text.toString().trim()
    val cleanModel: String get() = model.trim()
    val ready: Boolean get() = cleanKey.length <= 512 && SleepAssistant.valid(cleanKey, cleanModel)

    fun persistIfRequested(context: Context) {
        if (saveKey) runCatching { AssistantVault.save(context, provider, cleanKey) }.onSuccess { hasSavedKey = true }
    }
}

@Composable
private fun rememberCredentials(provider: SleepAssistantProvider, task: GuidancePrefs.Task): ProviderCredentials {
    val context = LocalContext.current
    // Kept while the screen turns, and never written out: a key only goes to the vault, when asked.
    return retain(provider) { ProviderCredentials(context, provider, task) }
}

/** Where a question runs. Turning the phone doesn't stop it; closing the sheet does. */
private class AskScope : RetainObserver {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onRetained() = Unit
    override fun onEnteredComposition() = Unit
    override fun onExitedComposition() = Unit
    override fun onRetired() = scope.cancel()
    override fun onUnused() = scope.cancel()
}

/** One provider's answer to a comparison, or the reason it failed. */
private data class ProviderOutcome(val provider: SleepAssistantProvider, val model: String, val answer: String?, val error: String?)

/** Both outcomes of a comparison and the reference of the question and data both received. */
private data class ComparisonOutcome(val first: ProviderOutcome, val second: ProviderOutcome, val reference: String)

@Composable
internal fun SleepAssistantSheet(night: SleepDays.Day<HealthStore.Sleep>, health: HealthViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val navigator = nav
    val scope = retain { AskScope() }.scope
    val guardExport = rememberSensitiveExport()
    val report by produceState<String?>(null, night) { value = health.sleepReport(night) }
    var provider by rememberSaveable { mutableStateOf(GuidancePrefs.choice(context, GuidancePrefs.Task.SLEEP)?.provider ?: SleepAssistantProvider.CLAUDE) }
    val primary = rememberCredentials(provider, GuidancePrefs.Task.SLEEP)
    var showLog by rememberSaveable { mutableStateOf(false) }
    var logEntries by remember { mutableStateOf(AssistantHistoryStore.list(context)) }
    val defaultQuestion = stringResource(R.string.traxk_ai_default_question)
    val generalQuestion = stringResource(R.string.traxk_ai_general_question)
    var question by rememberSaveable { mutableStateOf(if (provider.usesSleepReport) defaultQuestion else generalQuestion) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var busy by retain { mutableStateOf(false) }
    var reply by retain { mutableStateOf<String?>(null) }
    var error by retain { mutableStateOf<String?>(null) }
    var includeDates by rememberSaveable { mutableStateOf(false) }
    var stripSourceMeta by rememberSaveable { mutableStateOf(false) }
    // Comparison (053): off by default; only between providers that receive the same sleep data.
    var compare by rememberSaveable { mutableStateOf(false) }
    var secondProvider by rememberSaveable {
        val saved = GuidancePrefs.choice(context, GuidancePrefs.Task.SECOND_OPINION)?.provider ?: SleepAssistantProvider.GEMINI
        mutableStateOf(saved.takeIf { it.usesSleepReport && it != provider } ?: SleepAssistantProvider.entries.first { it.usesSleepReport && it != provider })
    }
    val second = rememberCredentials(secondProvider, GuidancePrefs.Task.SECOND_OPINION)
    var consentFirst by rememberSaveable(provider) { mutableStateOf(false) }
    var consentSecond by rememberSaveable(secondProvider) { mutableStateOf(false) }
    var comparison by retain { mutableStateOf<ComparisonOutcome?>(null) }
    var leftOut by rememberSaveable { mutableStateOf<Set<SleepReportExport.Category>>(emptySet()) }
    val baseData = remember(report, includeDates, stripSourceMeta, leftOut) {
        report?.let { raw ->
            val dated = if (includeDates) raw else SleepReportExport.withoutDates(raw)
            SleepReportExport.without(if (stripSourceMeta) SleepReportExport.stripMetadata(dated) else dated, leftOut)
        }
    }
    // Null while the data is as read. A change to what is included starts it over.
    var edited by rememberSaveable(includeDates, stripSourceMeta, leftOut) { mutableStateOf<String?>(null) }
    val editablePayload = edited ?: baseData.orEmpty()
    val currentPayload = editablePayload.takeIf { it.isNotBlank() && baseData != null }
    val canCompare = provider.usesSleepReport && baseData != null
    val comparing = compare && canCompare

    val wording = remember(resources) { AssistantWording.of(resources, GuidancePrefs.tone(context)) }

    fun recordAndRefresh(target: SleepAssistantProvider, model: String, asComparison: Boolean) {
        AssistantHistoryStore.record(context, target, model, includeDates, asComparison)
        logEntries = AssistantHistoryStore.list(context)
    }

    // Same question, same payload string, two providers at once; each failure stays with its provider.
    suspend fun ask(target: ProviderCredentials, payload: String, text: String): ProviderOutcome = try {
        ProviderOutcome(target.provider, target.cleanModel, SleepAssistant.ask(target.provider, target.cleanKey, target.cleanModel, text, payload, wording), null)
    } catch (failure: CancellationException) {
        throw failure
    } catch (failure: SleepAssistantHttpError) {
        ProviderOutcome(target.provider, target.cleanModel, null, resources.getString(R.string.traxk_ai_http, failure.status))
    } catch (_: Exception) {
        ProviderOutcome(target.provider, target.cleanModel, null, resources.getString(R.string.traxk_ai_failed))
    }

    OmbSheet(onDismiss = onDismiss) {
        Text(stringResource(R.string.traxk_ai_sleep), style = Omb.text.sheetTitle, color = Omb.colors.text)
        Text(stringResource(if (provider.usesSleepReport) R.string.traxk_ai_privacy else R.string.traxk_ai_general_privacy),
            style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        ProviderChips(SleepAssistantProvider.entries, provider, enabled = !busy) { option ->
            if (provider.usesSleepReport != option.usesSleepReport) {
                question = if (option.usesSleepReport) defaultQuestion else generalQuestion
            }
            provider = option
            if (secondProvider == option) secondProvider = SleepAssistantProvider.entries.first { it.usesSleepReport && it != option }
            reply = null
            error = null
            comparison = null
            expanded = false
        }
        val promptLength = question.length + (if (provider.usesSleepReport) editablePayload.length else 0)
        ProviderKeyFields(primary, busy, promptLength)
        OutlinedTextField(rememberHoistedTextFieldState(question) { question = it }, label = { Text(stringResource(R.string.traxk_ai_question)) },
            inputTransformation = KeepFirst(2000), enabled = !busy, modifier = Modifier.fillMaxWidth())
        if (baseData != null && provider.usesSleepReport) {
            SwitchLine(stringResource(R.string.traxk_ai_include_dates), includeDates, !busy) { includeDates = it }
            SwitchLine(stringResource(R.string.traxk_ai_strip_meta), stripSourceMeta, !busy) { stripSourceMeta = it }
            Text(stringResource(R.string.traxk_ai_categories), style = Omb.text.body, color = Omb.colors.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SleepReportExport.Category.entries.forEach { category ->
                    val kept = category !in leftOut
                    FilterChip(
                        selected = kept,
                        enabled = !busy,
                        label = { Text(stringResource(category.label())) },
                        onClick = { leftOut = if (kept) leftOut + category else leftOut - category },
                    )
                }
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.traxk_ai_hide_data else R.string.traxk_ai_preview))
            }
            if (expanded) {
                OutlinedTextField(
                    value = editablePayload,
                    onValueChange = { if (it.length <= 32_000) edited = it },
                    label = { Text(stringResource(R.string.traxk_ai_edit_preview_label)) },
                    enabled = !busy,
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (editablePayload != baseData) {
                    TextButton(onClick = { edited = null }, enabled = !busy) {
                        Text(stringResource(R.string.traxk_ai_reset_preview))
                    }
                }
            }
        }
        if (canCompare) {
            SwitchLine(stringResource(R.string.phase10_ai_compare_toggle), compare, !busy) {
                compare = it
                reply = null
                error = null
                comparison = null
            }
        }
        val reference = AssistantAnswerComparison.fingerprint(question.trim(), currentPayload)
        if (comparing) {
            Text(stringResource(R.string.phase10_ai_compare_intro, reference), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            ProviderChips(SleepAssistantProvider.entries.filter { it.usesSleepReport && it != provider }, secondProvider, enabled = !busy) {
                secondProvider = it
                comparison = null
            }
            ProviderKeyFields(second, busy, promptLength)
            ConsentLine(stringResource(R.string.phase10_ai_compare_consent, provider.label), consentFirst, !busy) { consentFirst = it }
            ConsentLine(stringResource(R.string.phase10_ai_compare_consent, secondProvider.label), consentSecond, !busy) { consentSecond = it }
        }
        Button(
            enabled = (!provider.usesSleepReport || currentPayload != null) && !busy && question.isNotBlank() && primary.ready &&
                (!comparing || (second.ready && consentFirst && consentSecond)),
            onClick = {
                val payload = currentPayload.takeIf { provider.usesSleepReport }
                if (provider.usesSleepReport && payload == null) return@Button
                val text = question.trim()
                // Sending measurements is an export (085); a question-only request carries none.
                val send: (() -> Unit) -> Unit = if (payload != null) guardExport else { action -> action() }
                send {
                    primary.persistIfRequested(context)
                    // The next question of this kind starts from the same choice (047).
                    GuidancePrefs.setChoice(context, GuidancePrefs.Task.SLEEP, GuidancePrefs.Choice(provider, primary.cleanModel))
                    busy = true
                    error = null
                    reply = null
                    comparison = null
                    if (comparing && payload != null) {
                        second.persistIfRequested(context)
                        GuidancePrefs.setChoice(context, GuidancePrefs.Task.SECOND_OPINION, GuidancePrefs.Choice(secondProvider, second.cleanModel))
                        val sentReference = AssistantAnswerComparison.fingerprint(text, payload)
                        scope.launch {
                            try {
                                recordAndRefresh(primary.provider, primary.cleanModel, asComparison = true)
                                recordAndRefresh(second.provider, second.cleanModel, asComparison = true)
                                comparison = coroutineScope {
                                    val a = async { ask(primary, payload, text) }
                                    val b = async { ask(second, payload, text) }
                                    ComparisonOutcome(a.await(), b.await(), sentReference)
                                }
                            } finally {
                                busy = false
                            }
                        }
                    } else {
                        scope.launch {
                            try {
                                recordAndRefresh(primary.provider, primary.cleanModel, asComparison = false)
                                reply = SleepAssistant.ask(primary.provider, primary.cleanKey, primary.cleanModel, text, payload, wording)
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
                    }
                }
            },
        ) {
            Text(when {
                busy -> stringResource(R.string.traxk_ai_asking)
                comparing -> stringResource(R.string.phase10_ai_compare_send, provider.label, secondProvider.label)
                else -> stringResource(R.string.traxk_ai_send, provider.label)
            })
        }
        error?.let { Text(it, style = Omb.text.body, color = Omb.colors.error) }
        reply?.let { answer ->
            AnswerText(answer)
            // Idea 044: the answer goes to the field to be cut down to the one thing worth trying.
            TextButton(onClick = {
                onDismiss()
                navigator.push(Route.Tips(AssistantAnswerText.plain(answer).clipWords(500)))
            }) { Text(stringResource(R.string.traxk_tip_add)) }
        }
        comparison?.let { ComparisonResults(it, currentReference = reference) }
        TextButton(onClick = {
            val payload = currentPayload ?: return@TextButton
            guardExport {
                scope.launch {
                    try {
                        SleepReportExport.shareWorkspace(context, payload)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        error = resources.getString(R.string.traxk_ai_failed)
                    }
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
                    val whenText = dateTimeText(
                        context, entry.timestampMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME,
                    )
                    val category = stringResource(
                        when (entry.category) {
                            AssistantHistoryStore.CATEGORY_SLEEP -> R.string.traxk_ai_log_cat_sleep
                            AssistantHistoryStore.CATEGORY_COMPARISON -> R.string.phase10_ai_log_cat_comparison
                            else -> R.string.traxk_ai_log_cat_question
                        },
                    )
                    val dates = stringResource(
                        if (entry.includedDates) R.string.traxk_ai_log_dates_yes else R.string.traxk_ai_log_dates_no,
                    )
                    Text(
                        stringResource(R.string.traxk_ai_log_entry, whenText, entry.provider, entry.model, "$category\u00A0· $dates"),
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

private fun SleepReportExport.Category.label(): Int = when (this) {
    SleepReportExport.Category.HEART_RATE -> R.string.traxk_ai_cat_heart
    SleepReportExport.Category.HRV -> R.string.traxk_ai_cat_hrv
    SleepReportExport.Category.OXYGEN -> R.string.traxk_ai_cat_oxygen
    SleepReportExport.Category.SCORE -> R.string.traxk_ai_cat_score
    SleepReportExport.Category.STAGES -> R.string.traxk_ai_cat_stages
}

@Composable
private fun ProviderChips(
    options: List<SleepAssistantProvider>,
    selected: SleepAssistantProvider,
    enabled: Boolean,
    onSelect: (SleepAssistantProvider) -> Unit,
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = selected == option,
                enabled = enabled,
                label = { Text(option.label) },
                onClick = { if (selected != option) onSelect(option) },
            )
        }
    }
}

/** API key (optional Keystore save), model and the cost estimate of one provider. */
@Composable
private fun ProviderKeyFields(credentials: ProviderCredentials, busy: Boolean, promptLength: Int) {
    val context = LocalContext.current
    OutlinedSecureTextField(
        state = credentials.keyState,
        label = { Text(stringResource(R.string.phase10_ai_key_for, credentials.provider.label)) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
        textObfuscationMode = TextObfuscationMode.Hidden,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
    )
    SwitchLine(stringResource(R.string.traxk_ai_save_key), credentials.saveKey || credentials.hasSavedKey, !busy) { checked ->
        credentials.saveKey = checked
        if (!checked && credentials.hasSavedKey) {
            AssistantVault.remove(context, credentials.provider)
            credentials.hasSavedKey = false
        }
    }
    if (credentials.hasSavedKey) {
        Text(stringResource(R.string.traxk_ai_saved_key), style = Omb.text.meta, color = Omb.colors.textSecondary)
        TextButton(onClick = {
            AssistantVault.remove(context, credentials.provider)
            credentials.hasSavedKey = false
            credentials.saveKey = false
            credentials.keyState.clearText()
        }, enabled = !busy) {
            Text(stringResource(R.string.traxk_ai_remove_key))
        }
    }
    OutlinedTextField(rememberHoistedTextFieldState(credentials.model) { credentials.model = it },
        label = { Text(stringResource(R.string.phase10_ai_model_for, credentials.provider.label)) },
        inputTransformation = NoLineBreaks.then(KeepFirst(100)), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        enabled = !busy, modifier = Modifier.fillMaxWidth())
    val estimate = remember(credentials.model, promptLength) { AssistantCostEstimate.estimate(credentials.cleanModel, promptLength) }
    estimate?.let { est ->
        Text(
            stringResource(R.string.traxk_ai_cost_estimate, est.estimatedUsd, est.inputTokens, est.maxOutputTokens),
            style = Omb.text.meta,
            color = Omb.colors.textSecondary,
        )
    }
}

@Composable
private fun SwitchLine(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = Omb.text.body)
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = label }, enabled = enabled)
    }
}

/** Explicit, per-provider authorization for a comparison; the whole line is one toggle for TalkBack. */
@Composable
private fun ConsentLine(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label, Modifier.weight(1f), style = Omb.text.body)
    }
}

/** Both answers in full, then the local word-overlap comparison, labeled as not checking facts. */
@Composable
private fun ComparisonResults(outcome: ComparisonOutcome, currentReference: String) {
    val first = outcome.first
    val second = outcome.second
    Text(stringResource(R.string.phase10_ai_compare_reference, outcome.reference), style = Omb.text.meta, color = Omb.colors.textSecondary)
    if (currentReference != outcome.reference) {
        Text(stringResource(R.string.phase10_ai_compare_changed), style = Omb.text.meta, color = Omb.colors.error)
    }
    listOf(first, second).forEach { result ->
        Text(stringResource(R.string.phase10_ai_compare_answer_title, result.provider.label, result.model),
            style = Omb.text.cardTitle, color = Omb.colors.text)
        result.error?.let { Text(it, style = Omb.text.body, color = Omb.colors.error) }
        result.answer?.let { AnswerText(it) }
    }
    val a = first.answer
    val b = second.answer
    if (a == null || b == null) return
    val result = remember(a, b) { AssistantAnswerComparison.compare(AssistantAnswerText.plain(a), AssistantAnswerText.plain(b)) }
    Text(stringResource(R.string.phase10_ai_compare_local_title), style = Omb.text.cardTitle, color = Omb.colors.text)
    Text(stringResource(R.string.phase10_ai_compare_disclaimer), style = Omb.text.meta, color = Omb.colors.textSecondary)
    Text(
        stringResource(R.string.phase10_ai_compare_overlap, (result.overallSimilarity * 100).roundToInt()),
        style = Omb.text.body, color = Omb.colors.text,
    )
    ComparisonList(stringResource(R.string.phase10_ai_compare_agree), result.agreements.map { it.first })
    ComparisonList(stringResource(R.string.phase10_ai_compare_only, first.provider.label), result.onlyFirst)
    ComparisonList(stringResource(R.string.phase10_ai_compare_only, second.provider.label), result.onlySecond)
    ComparisonList(stringResource(R.string.phase10_ai_compare_uncertain, first.provider.label), result.uncertainFirst)
    ComparisonList(stringResource(R.string.phase10_ai_compare_uncertain, second.provider.label), result.uncertainSecond)
}

@Composable
private fun ComparisonList(title: String, items: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = Omb.text.rowSub, color = Omb.colors.text)
        if (items.isEmpty()) {
            Text(stringResource(R.string.phase10_ai_compare_none), style = Omb.text.meta, color = Omb.colors.textSecondary)
        } else {
            items.forEach { Text("• $it", style = Omb.text.meta, color = Omb.colors.textSecondary) }
        }
    }
}
