package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardCapitalization
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OptionPill
import club.touchtech.openmemeband.ui.components.Options
import club.touchtech.openmemeband.ui.components.Pick
import club.touchtech.openmemeband.ui.components.SecretField
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.nav.Route
import android.content.Context
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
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
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Labelled
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.TickRow
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.dateTimeText
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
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
        if (saveKey || hasSavedKey) runCatching { AssistantVault.save(context, provider, cleanKey) }.onSuccess { hasSavedKey = true }
    }

    /** The key that was kept leaves its field too: from here on that has an eye, which would show it. One typed since then stays, to be used once. */
    fun keep(context: Context, on: Boolean) {
        saveKey = on
        if (on || !hasSavedKey) return
        if (cleanKey == AssistantVault.load(context, provider)) keyState.clearText()
        AssistantVault.remove(context, provider)
        hasSavedKey = false
    }
}

@Composable
private fun rememberCredentials(provider: SleepAssistantProvider, task: GuidancePrefs.Task): ProviderCredentials {
    val context = LocalContext.current
    // Kept while the screen turns, and never written out: a key only goes to the vault, when asked.
    return retain(provider) { ProviderCredentials(context, provider, task) }
}

/** One provider's answer to a comparison, or the reason it failed. */
internal data class ProviderOutcome(val provider: SleepAssistantProvider, val model: String, val answer: String?, val error: String?)

/** Both outcomes of a comparison and the reference of the question and data both received. */
internal data class ComparisonOutcome(val first: ProviderOutcome, val second: ProviderOutcome, val reference: String)

@Composable
internal fun SleepAssistantSheet(night: SleepDays.Day<HealthStore.Sleep>, health: HealthViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val navigator = nav
    // Turning the phone doesn't stop a question under way; closing the sheet does.
    val scope = retainScope()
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

    fun send() {
        val payload = currentPayload.takeIf { provider.usesSleepReport }
        if (provider.usesSleepReport && payload == null) return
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
    }

    fun share(payload: String) = guardExport {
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

    OmbSheet(onDismiss = onDismiss) {
        SheetHead(stringResource(R.string.traxk_ai_sleep), stringResource(if (provider.usesSleepReport) R.string.traxk_ai_privacy else R.string.traxk_ai_general_privacy))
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
        OmbField(stringResource(R.string.traxk_ai_question), question, { question = it }, enabled = !busy, max = 2000, breaks = true)
        if (baseData != null && provider.usesSleepReport) {
            RowGroup {
                row { SwitchListRow(stringResource(R.string.traxk_ai_include_dates), null, includeDates, !busy) { includeDates = it } }
                row { SwitchListRow(stringResource(R.string.traxk_ai_strip_meta), null, stripSourceMeta, !busy) { stripSourceMeta = it } }
            }
            Labelled(stringResource(R.string.traxk_ai_categories)) {
                Options {
                    SleepReportExport.Category.entries.forEach { category ->
                        val kept = category !in leftOut
                        OptionPill(stringResource(category.label()), kept, Pick.ANY, enabled = !busy) { leftOut = if (kept) leftOut + category else leftOut - category }
                    }
                }
            }
            FoldGroup(stringResource(R.string.traxk_ai_preview), null, R.drawable.ic_visibility, expanded, { expanded = !expanded }) {
                OmbField(
                    stringResource(R.string.traxk_ai_edit_preview_label), editablePayload, { edited = it }, enabled = !busy, max = 32_000, breaks = true,
                    lines = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 10),
                )
                if (editablePayload != baseData) {
                    PillButton(stringResource(R.string.traxk_ai_reset_preview), { edited = null }, Modifier.inLine(), PillStyle.TEXT, enabled = !busy)
                }
            }
        }
        if (canCompare) {
            RowGroup {
                row {
                    SwitchListRow(stringResource(R.string.phase10_ai_compare_toggle), null, compare, !busy) {
                        compare = it
                        reply = null
                        error = null
                        comparison = null
                    }
                }
            }
        }
        val reference = AssistantAnswerComparison.fingerprint(question.trim(), currentPayload)
        if (comparing) {
            BodyNote(stringResource(R.string.phase10_ai_compare_intro, reference))
            ProviderChips(SleepAssistantProvider.entries.filter { it.usesSleepReport && it != provider }, secondProvider, enabled = !busy) {
                secondProvider = it
                comparison = null
            }
            ProviderKeyFields(second, busy, promptLength)
            RowGroup {
                row { TickRow(stringResource(R.string.phase10_ai_compare_consent, provider.label), consentFirst, enabled = !busy) { consentFirst = it } }
                row { TickRow(stringResource(R.string.phase10_ai_compare_consent, secondProvider.label), consentSecond, enabled = !busy) { consentSecond = it } }
            }
        }
        RowGroup {
            row {
                ListRow(
                    stringResource(R.string.traxk_ai_share_workspace), enabled = currentPayload != null && !busy, onClick = { currentPayload?.let(::share) },
                    leading = { IconTile(R.drawable.ic_ios_share) },
                )
            }
        }
        FoldGroup(stringResource(R.string.traxk_ai_log_title), null, R.drawable.ic_history, showLog, { showLog = !showLog }) {
            Requests(logEntries) {
                AssistantHistoryStore.clear(context)
                logEntries = emptyList()
            }
        }
        // Right over the button that asked: what comes of it is read from where the finger was.
        error?.let { BodyNote(it, error = true) }
        reply?.let { answer ->
            AnswerText(answer)
            // Idea 044: the answer goes to the field to be cut down to the one thing worth trying.
            PillButton(stringResource(R.string.traxk_tip_add), {
                onDismiss()
                navigator.push(Route.Tips(AssistantAnswerText.plain(answer).clipWords(500)))
            }, Modifier.inLine(), PillStyle.TEXT)
        }
        comparison?.let { ComparisonResults(it, currentReference = reference) }
        SheetFoot(
            when {
                busy -> stringResource(R.string.traxk_ai_asking)
                comparing -> stringResource(R.string.phase10_ai_compare_send, provider.label, secondProvider.label)
                else -> stringResource(R.string.traxk_ai_send, provider.label)
            },
            { send() },
            enabled = (!provider.usesSleepReport || currentPayload != null) && !busy && question.isNotBlank() && primary.ready &&
                (!comparing || (second.ready && consentFirst && consentSecond)),
        ) { Cancel(onDismiss) }
    }
}

/** The last questions that left the phone: to whom, when, and with what. */
@Composable
private fun Requests(sent: List<AssistantHistoryStore.Entry>, onClear: () -> Unit) {
    if (sent.isEmpty()) return BodyNote(stringResource(R.string.traxk_ai_log_empty))
    val context = LocalContext.current
    RowGroup {
        sent.take(10).forEach { entry ->
            row {
                val whenText = dateTimeText(context, entry.timestampMillis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
                val what = stringResource(
                    when (entry.category) {
                        AssistantHistoryStore.CATEGORY_SLEEP -> R.string.traxk_ai_log_cat_sleep
                        AssistantHistoryStore.CATEGORY_COMPARISON -> R.string.phase10_ai_log_cat_comparison
                        else -> R.string.traxk_ai_log_cat_question
                    },
                )
                val dates = stringResource(if (entry.includedDates) R.string.traxk_ai_log_dates_yes else R.string.traxk_ai_log_dates_no)
                ListRow(stringResource(R.string.phase10_ai_compare_answer_title, entry.provider, entry.model), listOf(whenText, what, dates).joinToString("\u00A0· "))
            }
        }
    }
    PillButton(stringResource(R.string.traxk_ai_log_clear), onClear, Modifier.inLine(), PillStyle.TEXT, content = Omb.colors.onRoseContainer)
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
    ChoicePills(options.map { it to it.label }, selected, enabled, onSelect)
}

/** API key (optional Keystore save), model and the cost estimate of one provider. */
@Composable
private fun ProviderKeyFields(credentials: ProviderCredentials, busy: Boolean, promptLength: Int) {
    val context = LocalContext.current
    SecretField(stringResource(R.string.phase10_ai_key_for, credentials.provider.label), credentials.keyState, enabled = !busy, showable = !credentials.hasSavedKey)
    RowGroup {
        row {
            SwitchListRow(
                stringResource(R.string.traxk_ai_save_key), if (credentials.hasSavedKey) stringResource(R.string.traxk_ai_saved_key) else null,
                credentials.saveKey || credentials.hasSavedKey, !busy,
            ) { credentials.keep(context, it) }
        }
    }
    val cost = remember(credentials.model, promptLength) { AssistantCostEstimate.estimate(credentials.cleanModel, promptLength, SleepAssistant.MAX_TOKENS) }
    OmbField(
        stringResource(R.string.phase10_ai_model_for, credentials.provider.label), credentials.model, { credentials.model = it }, enabled = !busy, max = 100,
        capitalization = KeyboardCapitalization.None,
        // Up to the next cent, as it is the most that it may be.
        hint = cost?.let { stringResource(R.string.traxk_ai_cost_estimate, ceil(it.estimatedUsd * 100) / 100, it.inputTokens, it.maxOutputTokens) },
    )
}

/** Both answers in full, then the local word-overlap comparison, labeled as not checking facts. */
@Composable
internal fun ComparisonResults(outcome: ComparisonOutcome, currentReference: String) {
    val first = outcome.first
    val second = outcome.second
    BodyNote(stringResource(R.string.phase10_ai_compare_reference, outcome.reference))
    if (currentReference != outcome.reference) BodyNote(stringResource(R.string.phase10_ai_compare_changed), error = true)
    listOf(first, second).forEach { result ->
        SettingsCard(stringResource(R.string.phase10_ai_compare_answer_title, result.provider.label, result.model)) {
            result.error?.let { BodyNote(it, error = true) }
            result.answer?.let { AnswerText(it) }
        }
    }
    val a = first.answer
    val b = second.answer
    if (a == null || b == null) return
    val result = remember(a, b) { AssistantAnswerComparison.compare(AssistantAnswerText.plain(a), AssistantAnswerText.plain(b)) }
    SettingsCard(stringResource(R.string.phase10_ai_compare_local_title)) {
        BodyNote(stringResource(R.string.phase10_ai_compare_disclaimer))
        WholeText(stringResource(R.string.phase10_ai_compare_overlap, (result.overallSimilarity * 100).roundToInt()), style = Omb.text.body, color = Omb.colors.text)
        ComparisonList(stringResource(R.string.phase10_ai_compare_agree), result.agreements.map { it.first })
        ComparisonList(stringResource(R.string.phase10_ai_compare_only, first.provider.label), result.onlyFirst)
        ComparisonList(stringResource(R.string.phase10_ai_compare_only, second.provider.label), result.onlySecond)
        ComparisonList(stringResource(R.string.phase10_ai_compare_uncertain, first.provider.label), result.uncertainFirst)
        ComparisonList(stringResource(R.string.phase10_ai_compare_uncertain, second.provider.label), result.uncertainSecond)
    }
}

@Composable
private fun ComparisonList(title: String, items: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    WholeText(title, style = Omb.text.rowTitle, color = Omb.colors.text)
    if (items.isEmpty()) BodyNote(stringResource(R.string.phase10_ai_compare_none))
    items.forEach { AnswerBlock(AssistantAnswerText.Block(it, mark = "•")) }
}
