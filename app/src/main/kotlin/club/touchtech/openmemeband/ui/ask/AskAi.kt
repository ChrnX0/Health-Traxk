package club.touchtech.openmemeband.ui.ask

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.AskAiPrefs
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.protocol.activity.AssistantCostEstimate
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SecretField
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import kotlin.math.ceil

/** How many rows of a table go to the AI: enough for a month of days, and a bound on what a question costs. */
private const val SENT_ROWS = 40

/** The phone's model reads far less at once (about 4000 tokens), so it gets fewer rows and a bound on the text. */
internal const val PHONE_ROWS = 14
private const val PHONE_LETTERS = 8000

/** What the phone's model is given: what it is asked to do and, under it, the answers, cut at a whole line where they are too long. */
internal fun phonePrompt(instructions: String, answers: String): String =
    "$instructions\n\n" + if (answers.length <= PHONE_LETTERS) answers else answers.take(PHONE_LETTERS).substringBeforeLast('\n')

/** Who wrote an explanation that the phone's model wrote, in place of a Claude model's name. */
internal const val ON_PHONE = "nano"

/**
 * What leaves the phone for an explanation: the question and, word for word, what the page answers to it. The AI gets no other data, so every number in what it
 * says can be found on this page.
 */
@Composable
internal fun sentText(exchange: Exchange, sports: SportNames, rows: Int = SENT_ROWS): String {
    val parts = mutableListOf<String>()
    parts += stringResource(R.string.ask_ai_sent_question, exchange.text)
    if (exchange.understood.unknown.isNotEmpty()) parts += stringResource(R.string.ask_unknown, exchange.understood.unknown.joinToString(", "))
    exchange.answers.forEach { answer ->
        val told = told(answer, sports)
        val lines = mutableListOf(understood(answer.question, sports))
        told.headline?.let { lines += it }
        told.label?.let { lines += it }
        lines += told.lines
        told.rows.take(rows).forEach { (name, value) -> lines += "$name: $value" }
        if (told.rows.isEmpty()) dayValues(answer).takeLast(rows).forEach { (name, value) -> lines += "$name: $value" }
        lines += basis(answer)
        parts += lines.joinToString("\n")
    }
    return parts.joinToString("\n\n")
}

/**
 * Shows all that is about to leave, asks for the key where none is saved, and sends when told to. [onSend] gets the model and the key; the key lives only as
 * long as the page, unless it was asked to be saved.
 */
@Composable
internal fun AskAiSheet(
    sent: String,
    onSend: (model: String, key: String) -> Unit,
    onDismiss: () -> Unit,
    note: String = stringResource(R.string.ask_ai_sheet_note),
    instructions: String = stringResource(R.string.ask_ai_instructions),
    /** Null where what is sent has no dates to leave out. */
    dates: Boolean? = null,
    onDates: (Boolean) -> Unit = {},
    /** For a sending that repeats on its own: the key has to be kept, and the button says what is being allowed. */
    repeats: String? = null,
) {
    val context = LocalContext.current
    val guardExport = rememberSensitiveExport()
    val provider = SleepAssistantProvider.CLAUDE
    var model by remember { mutableStateOf(AskAiPrefs.model(context)) }
    var saved by remember { mutableStateOf(AssistantVault.hasKey(context, provider)) }
    var keep by remember { mutableStateOf(false) }
    // Kept while the screen turns, and never written out: a key only goes to the vault, when asked.
    val typed = retain { TextFieldState() }
    val key = typed.text.toString().trim()
    val ready = saved || SleepAssistant.valid(key, model)
    OmbSheet(onDismiss = onDismiss) {
        SheetHead(stringResource(R.string.ask_ai_sheet_title), note)
        SettingsCard(null) { Text(sent, style = Omb.text.footnote, color = Omb.colors.text) }
        ChoicePills(AskAiPrefs.MODELS, model) {
            model = it
            AskAiPrefs.setModel(context, it)
        }
        if (!saved) SecretField(stringResource(R.string.phase10_ai_key_for, provider.label), typed)
        RowGroup {
            dates?.let { row { SwitchListRow(stringResource(R.string.ask_ai_dates), stringResource(R.string.ask_ai_dates_sub), it, onChange = onDates) } }
            if (repeats == null) row {
                SwitchListRow(
                    stringResource(R.string.traxk_ai_save_key), if (saved) stringResource(R.string.traxk_ai_saved_key) else null, keep || saved,
                ) { on ->
                    keep = on
                    // Turning it off forgets a saved key.
                    if (!on && saved) {
                        AssistantVault.remove(context, provider)
                        saved = false
                    }
                }
            }
        }
        AssistantCostEstimate.estimate(model, sent.length + instructions.length, SleepAssistant.MAX_TOKENS)?.let {
            // Up to the next cent, as it is the most that it may be.
            Footnote(stringResource(R.string.traxk_ai_cost_estimate, ceil(it.estimatedUsd * 100) / 100, it.inputTokens, it.maxOutputTokens))
        }
        SheetFoot(
            repeats ?: stringResource(R.string.traxk_ai_send, provider.label),
            {
                guardExport {
                    val use = if (saved) runCatching { AssistantVault.load(context, provider) }.getOrNull().orEmpty() else key
                    if ((keep || repeats != null) && !saved) runCatching { AssistantVault.save(context, provider, key) }
                    typed.clearText()
                    onSend(model, use)
                }
            },
            enabled = ready,
        ) { Cancel(onDismiss) }
    }
}
