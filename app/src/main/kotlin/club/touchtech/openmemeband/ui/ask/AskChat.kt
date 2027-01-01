package club.touchtech.openmemeband.ui.ask

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.AskAiPrefs
import club.touchtech.openmemeband.health.AssistantHistoryStore
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.ChatLookup
import club.touchtech.openmemeband.health.ClaudeChat
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantHttpError
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.protocol.ask.Answers
import club.touchtech.openmemeband.protocol.ask.QuestionReader
import club.touchtech.openmemeband.protocol.ask.Said
import club.touchtech.openmemeband.protocol.ask.Understood
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SearchField
import club.touchtech.openmemeband.ui.components.SecretField
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.AnswerText
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class ChatWho { YOU, CLAUDE, APP }

/** [forgotten] where it left and was shown, but the person then stopped that question, so it no longer goes along. */
internal data class ChatLine(val who: ChatWho, val text: String, val forgotten: Boolean = false)

/** What Claude asked for, each with the app's answer to it, waiting to be seen and sent. */
internal class ChatAnswered(val asked: List<Pair<ChatLookup, Exchange>>, val about: Asked)

/** Why the last sending brought nothing: an HTTP [status], an answer cut short, a refusal, or no answer at all. */
internal data class ChatFailure(val status: Int? = null, val cut: Boolean = false, val refused: Boolean = false)

internal data class Chat(
    val model: String? = null,
    val lines: List<ChatLine> = emptyList(),
    /** What was typed and waits to be sent. */
    val draft: String? = null,
    /** What Claude asked and waits to be sent back. */
    val answered: ChatAnswered? = null,
    val busy: Boolean = false,
    val failure: ChatFailure? = null,
    val spentUsd: Double = 0.0,
)

/** The conversation lives as long as the page: nothing of it is written down. */
internal class AskChatViewModel(application: Application) : AndroidViewModel(application) {
    val chat = MutableStateFlow(Chat())

    /** What Claude has been sent and has answered, word for word. */
    private var messages = JSONArray()

    /** Where [messages] stood before the question that is being answered, to go back to if the person stops it. */
    private var before = 0

    /** The same for the lines of the page, and for [dated]. */
    private var linesBefore = 0
    private var datedBefore = false

    /** Whether something in [messages] has dates in it: then every sending of them does. */
    private var dated = false

    /** How many times in a row Claude has asked the app. */
    private var rounds = 0

    private var going: Job? = null

    private val words get() = getApplication<Application>().resources

    fun write(text: String) {
        if (text.isBlank()) return
        chat.update { it.copy(draft = text.trim(), failure = null) }
    }

    fun restart() {
        going?.cancel()
        messages = JSONArray()
        before = 0
        linesBefore = 0
        datedBefore = false
        dated = false
        rounds = 0
        chat.value = Chat()
    }

    /** Nothing goes: a question of Claude's that is left unanswered takes the turn that asked it away. */
    fun stop() {
        val dropped = chat.value.answered != null
        if (dropped) {
            messages = JSONArray().apply { for (i in 0 until before) put(messages.get(i)) }
            dated = datedBefore
        }
        chat.update { now ->
            val lines = if (dropped) now.lines.mapIndexed { i, line -> if (i < linesBefore) line else line.copy(forgotten = true) } else now.lines
            now.copy(lines = lines, draft = null, answered = null, failure = null)
        }
    }

    /** [message] on top of what was already answered. */
    private fun with(message: JSONObject): JSONArray = JSONArray().apply {
        for (i in 0 until messages.length()) put(messages.get(i))
        put(message)
    }

    private fun request(model: String, message: JSONObject, lookUp: Boolean): JSONObject = ClaudeChat.request(
        model, words.getString(R.string.chat_instructions), words.getString(R.string.chat_tool), words.getString(R.string.chat_tool_question), with(message), lookUp,
    )

    /** The most that sending [message] can cost. */
    fun atMost(model: String, message: JSONObject): Double? = ClaudeChat.atMost(model, request(model, message, true))

    /** What waits to leave, as Claude would get it; [texts] are the app's answers as the page shows them. */
    fun outgoing(texts: List<String>): JSONObject? {
        val now = chat.value
        now.draft?.let { return ClaudeChat.said(it) }
        return now.answered?.let { ClaudeChat.results(it.asked.map { (lookup, _) -> lookup }.zip(texts)) }
    }

    fun send(model: String, key: String, texts: List<String>, dates: Boolean) {
        val now = chat.value
        if (now.busy) return
        val message = outgoing(texts) ?: return
        val typed = now.draft
        if (typed != null) {
            before = messages.length()
            linesBefore = now.lines.size
            datedBefore = dated
            rounds = 0
        }
        val request = request(model, message, typed != null || rounds < ClaudeChat.MAX_ROUNDS - 1)
        if (now.spentUsd + (ClaudeChat.atMost(model, request) ?: 0.0) > ClaudeChat.CAP_USD) return
        chat.update { it.copy(model = model, busy = true, failure = null) }
        val withDates = dated || typed == null && dates
        AssistantHistoryStore.record(getApplication(), SleepAssistantProvider.CLAUDE, model, includedDates = withDates, category = AssistantHistoryStore.CATEGORY_HISTORY)
        going = viewModelScope.launch {
            try {
                val reply = ClaudeChat.reply(model, ClaudeChat.post(key, request))
                val spent = now.spentUsd + reply.costUsd
                // Counted at once: it was paid for, whatever comes of it.
                chat.update { it.copy(spentUsd = spent) }
                val cut = reply.stop == "max_tokens"
                val refused = reply.stop == "refusal"
                if (cut || refused || reply.text.isEmpty() && reply.lookups.isEmpty()) {
                    chat.update { it.copy(busy = false, spentUsd = spent, failure = ChatFailure(cut = cut, refused = refused)) }
                    return@launch
                }
                val answered = if (reply.lookups.isEmpty()) null else lookUp(reply.lookups)
                messages = with(message).put(ClaudeChat.heard(reply))
                dated = withDates
                if (typed == null) rounds++
                val lines = listOfNotNull(
                    typed?.let { ChatLine(ChatWho.YOU, it) } ?: ChatLine(ChatWho.APP, texts.joinToString("\n\n")),
                    reply.text.takeIf { it.isNotEmpty() }?.let { ChatLine(ChatWho.CLAUDE, it) },
                )
                chat.update { it.copy(busy = false, draft = null, answered = answered, lines = it.lines + lines, spentUsd = spent) }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: SleepAssistantHttpError) {
                chat.update { it.copy(busy = false, failure = ChatFailure(status = failure.status)) }
            } catch (_: Exception) {
                chat.update { it.copy(busy = false, failure = ChatFailure()) }
            }
        }
    }

    /** Each question answered as the page of questions answers it, from what this phone has stored. */
    private suspend fun lookUp(lookups: List<ChatLookup>): ChatAnswered = withContext(Dispatchers.IO) {
        val application = getApplication<Application>()
        val hub = application.features
        val person = hub.store.state.first()
        val zone = ZoneId.systemDefault()
        val history = AskHistory(application, hub.health.store, person.weights.now, person.profile?.maxHeartRate, person.dailyGoals, LocalDate.now(zone), zone)
        val language = if (words.configuration.locales[0].language == "pt") QuestionReader.PORTUGUESE else QuestionReader.ENGLISH
        val reader = QuestionReader(language).knowing(history.names)
        val answers = Answers(history)
        val asked = lookups.map { lookup ->
            val read = reader.read(lookup.question, history.now, null)
            lookup to Exchange(lookup.question, read, (read as? Understood.Asked)?.questions.orEmpty().map(answers::of))
        }
        val whole = asked.any { (_, exchange) -> exchange.answers.any { it.said is Said.Health } }
        ChatAnswered(asked, Asked(asked.map { it.second }, history.sportNames, if (whole) history.usualNights else null))
    }
}

/** Dollars as the language writes them, up to the next cent, as it is the most that it may be. */
@Composable
private fun dollars(usd: Double): String = String.format(uiLocale(), "%.2f", ceil(usd * 100) / 100)

/** Talking with Claude about one's own health. Everything that leaves is on the page before it does. */
@Composable
internal fun AskChatScreen(viewModel: AskChatViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val chat by viewModel.chat.collectAsStateWithLifecycle()
    var typed by rememberSaveable { mutableStateOf("") }
    var dates by rememberSaveable { mutableStateOf(false) }
    var model by remember { mutableStateOf(AskAiPrefs.model(context)) }
    // A conversation stays with the model it began with: its thinking can't be handed to another.
    val chosen = chat.model ?: model
    val online = rememberOnline()

    PushedScreen(stringResource(R.string.chat_title), onBack = { navigator.back() }) {
        item(key = "intro") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Footnote(stringResource(R.string.chat_intro, dollars(ClaudeChat.CAP_USD)))
                if (chat.model == null) ChoicePills(AskAiPrefs.MODELS, model) {
                    model = it
                    AskAiPrefs.setModel(context, it)
                }
            }
        }
        chat.lines.forEachIndexed { i, line ->
            item(key = "line-$i") {
                val who = when (line.who) {
                    ChatWho.YOU -> stringResource(R.string.chat_you)
                    ChatWho.CLAUDE -> stringResource(R.string.ask_ai_by, AskAiPrefs.MODELS.firstOrNull { it.first == chosen }?.second ?: chosen)
                    ChatWho.APP -> stringResource(R.string.chat_sent_app)
                }
                SettingsCard(who) {
                    if (line.who == ChatWho.CLAUDE) AnswerText(line.text) else Text(line.text, style = Omb.text.footnote, color = Omb.colors.text)
                    if (line.forgotten) Text(stringResource(R.string.chat_forgotten), style = Omb.text.footnote, color = Omb.colors.textSecondary)
                }
            }
        }
        item(key = "next") {
            Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                chat.failure?.let { failure ->
                    Footnote(
                        when {
                            failure.cut -> stringResource(R.string.chat_failed_cut)
                            failure.refused -> stringResource(R.string.chat_refused)
                            failure.status != null -> stringResource(R.string.traxk_ai_http, failure.status)
                            else -> stringResource(R.string.traxk_ai_failed)
                        },
                    )
                }
                val answered = chat.answered
                when {
                    !online -> Footnote(stringResource(R.string.chat_offline))
                    chat.busy -> Footnote(stringResource(R.string.traxk_ai_asking))
                    chat.draft != null || answered != null -> {
                        if (answered == null) {
                            Outgoing(viewModel, chat, chosen, emptyList(), dates) { dates = it }
                        } else {
                            // The app's answers, in the very words that will leave.
                            CompositionLocalProvider(LocalDateless provides !dates, LocalUsualNights provides answered.about.usualNights) {
                                val texts = answered.about.exchanges.map { exchange ->
                                    val text = sentText(exchange, answered.about.sports)
                                    if (exchange.answers.isEmpty()) "$text\n${stringResource(R.string.chat_not_read)}" else text
                                }
                                Outgoing(viewModel, chat, chosen, texts, dates) { dates = it }
                            }
                        }
                    }
                    else -> {
                        SearchField(typed, { typed = it }, label = stringResource(R.string.chat_field), onSearch = {
                            viewModel.write(typed)
                            typed = ""
                        })
                        PillButton(stringResource(R.string.chat_write), {
                            viewModel.write(typed)
                            typed = ""
                        }, Modifier.fillMaxWidth(), large = true, enabled = typed.isNotBlank())
                    }
                }
                if (chat.spentUsd > 0) Footnote(stringResource(R.string.chat_spent, dollars(chat.spentUsd), dollars(ClaudeChat.CAP_USD)))
                if (chat.lines.isNotEmpty()) {
                    PillButton(stringResource(R.string.chat_new), { viewModel.restart() }, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
                }
            }
        }
    }
}

/** What is about to leave, with what it can cost at the most, and the two things that can be done with it. */
@Composable
private fun Outgoing(viewModel: AskChatViewModel, chat: Chat, model: String, texts: List<String>, dates: Boolean, onDates: (Boolean) -> Unit) {
    val context = LocalContext.current
    val guardExport = rememberSensitiveExport()
    val provider = SleepAssistantProvider.CLAUDE
    var saved by remember { mutableStateOf(AssistantVault.hasKey(context, provider)) }
    var keep by remember { mutableStateOf(false) }
    // Kept while the screen turns, and never written out: a key only goes to the vault, when asked.
    val key = retain { TextFieldState() }
    val answered = chat.answered != null
    SettingsCard(stringResource(if (answered) R.string.chat_asks else R.string.chat_outgoing)) {
        Text(chat.draft ?: texts.joinToString("\n\n"), style = Omb.text.footnote, color = Omb.colors.text)
    }
    if (chat.lines.isNotEmpty()) Footnote(stringResource(R.string.chat_along))
    if (!saved) SecretField(stringResource(R.string.phase10_ai_key_for, provider.label), key)
    RowGroup {
        if (answered) row { SwitchListRow(stringResource(R.string.ask_ai_dates), stringResource(R.string.ask_ai_dates_sub), dates, onChange = onDates) }
        row {
            SwitchListRow(stringResource(R.string.traxk_ai_save_key), if (saved) stringResource(R.string.traxk_ai_saved_key) else null, keep || saved) { on ->
                keep = on
                // Turning it off forgets a saved key.
                if (!on && saved) {
                    AssistantVault.remove(context, provider)
                    saved = false
                }
            }
        }
    }
    val atMost = viewModel.outgoing(texts)?.let { viewModel.atMost(model, it) }
    val capped = atMost != null && chat.spentUsd + atMost > ClaudeChat.CAP_USD
    atMost?.let { Footnote(stringResource(R.string.chat_cost_next, dollars(it))) }
    if (capped) Footnote(stringResource(R.string.chat_capped))
    PillButton(
        stringResource(R.string.chat_send),
        {
            guardExport {
                val use = if (saved) runCatching { AssistantVault.load(context, provider) }.getOrNull().orEmpty() else key.text.toString().trim()
                if (keep && !saved) runCatching { AssistantVault.save(context, provider, use) }
                viewModel.send(model, use, texts, dates)
            }
        },
        Modifier.fillMaxWidth(), large = true, enabled = !capped && (saved || SleepAssistant.valid(key.text.toString().trim(), model)),
    )
    PillButton(stringResource(R.string.chat_stop), { viewModel.stop() }, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
}
