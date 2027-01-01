package club.touchtech.openmemeband.ui.ask

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import club.touchtech.openmemeband.health.AssistantWording
import club.touchtech.openmemeband.health.IntakeStore
import club.touchtech.openmemeband.health.OnPhone
import club.touchtech.openmemeband.health.OnPhoneAi
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantHttpError
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.protocol.ask.About
import club.touchtech.openmemeband.protocol.ask.Amount
import club.touchtech.openmemeband.protocol.ask.Answer
import club.touchtech.openmemeband.protocol.ask.Answers
import club.touchtech.openmemeband.protocol.ask.Figure
import club.touchtech.openmemeband.protocol.ask.Grain
import club.touchtech.openmemeband.protocol.ask.QuestionReader
import club.touchtech.openmemeband.protocol.ask.Said
import club.touchtech.openmemeband.protocol.ask.Understood
import club.touchtech.openmemeband.protocol.data.ExternalDays
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SearchField
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.overview.OverviewChanges
import club.touchtech.openmemeband.ui.overview.about
import club.touchtech.openmemeband.ui.settings.DaysChart
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.settings.daysText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.AnswerText
import java.time.LocalDate
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** How many rows of a table an answer shows before it only counts the rest. */
private const val ROWS = 8

/** One thing that was typed, what it was taken for, and what there is to say. */
internal class Exchange(val text: String, val understood: Understood, val answers: List<Answer>)

/** What the AI said about one answer, or that it is being asked, or the reason it wasn't had. */
internal data class Explained(val model: String, val busy: Boolean = false, val text: String? = null, val status: Int? = null)

internal class Asked(val exchanges: List<Exchange>, val sports: SportNames, val usualNights: NightHistory? = null)

@OptIn(ExperimentalCoroutinesApi::class)
internal class AskViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store

    /** The questions so far, oldest first: each is read after the one before it, which "and last month?" leans on. */
    val texts = MutableStateFlow(emptyList<String>())

    /** By what was sent: an answer that has changed since has no explanation yet. Gone with the page, as the questions are. */
    val explained = MutableStateFlow(emptyMap<String, Explained>())

    /** [sent] is what leaves; [about] is the same answer with its dates, which is what the page knows the explanation by. */
    /** What the phone's own model can do. Looked at only while the explanations are on. */
    val phone = MutableStateFlow(OnPhone.NONE)

    /** The one look at the model, or fetch of it, that is going on. */
    private var looking: Job? = null

    /** One question at a time: AICore refuses a second one while it writes. */
    private val writing = Mutex()

    fun lookAtPhone() {
        if (looking?.isActive == true) return
        looking = viewModelScope.launch { follow() }
    }

    fun download() {
        looking?.cancel()
        phone.value = OnPhone.DOWNLOADING
        looking = viewModelScope.launch {
            orNone {
                OnPhoneAi.model.download()
                OnPhone.READY
            }
            follow()
        }
    }

    /** A download that Android began on its own, or for another app, tells nobody here when it ends: asked again until it does. */
    private suspend fun follow() {
        while (true) {
            phone.value = orNone { OnPhoneAi.model.status() }
            if (phone.value != OnPhone.DOWNLOADING) return
            delay(5_000)
        }
    }

    /** A phone without the library's services throws instead of answering. */
    private suspend fun orNone(look: suspend () -> OnPhone): OnPhone = try {
        look()
    } catch (failure: CancellationException) {
        throw failure
    } catch (_: Exception) {
        OnPhone.NONE
    }

    /** Written by the phone's own model: nothing leaves, so nothing is shown first or logged as sent. */
    fun explainOnPhone(about: String, answers: String) {
        if (explained.value[about]?.busy == true) return
        val prompt = phonePrompt(getApplication<Application>().resources.getString(R.string.ask_ai_phone_instructions), answers)
        explained.update { it + (about to Explained(ON_PHONE, busy = true)) }
        viewModelScope.launch {
            val result = try {
                Explained(ON_PHONE, text = writing.withLock { OnPhoneAi.model.write(prompt) })
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                Explained(ON_PHONE)
            }
            explained.update { it + (about to result) }
        }
    }

    fun explain(about: String, sent: String, dates: Boolean, model: String, key: String) {
        if (explained.value[about]?.busy == true) return
        val told = getApplication<Application>().resources
        val wording = AssistantWording(
            told.getString(R.string.ask_ai_instructions), "", told.getString(R.string.ask_ai_instructions_question),
            told.getString(R.string.ask_ai_instructions_data), "",
        )
        explained.update { it + (about to Explained(model, busy = true)) }
        AssistantHistoryStore.record(getApplication(), SleepAssistantProvider.CLAUDE, model, includedDates = dates, category = AssistantHistoryStore.CATEGORY_HISTORY)
        viewModelScope.launch {
            val result = try {
                Explained(model, text = SleepAssistant.ask(SleepAssistantProvider.CLAUDE, key, model, told.getString(R.string.ask_ai_task), sent, wording))
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: SleepAssistantHttpError) {
                Explained(model, status = failure.status)
            } catch (_: Exception) {
                Explained(model)
            }
            explained.update { it + (about to result) }
        }
    }

    private val person = hub.store.state.map { Triple(it.weights.now, it.profile?.maxHeartRate, it.dailyGoals) }.distinctUntilChanged()

    /** Null until the first answer is ready. The history is read again only after something new was stored or said. */
    /** What else changes an answer: what is said and set, the diary, what was taken, what is left out of the records and the day itself. */
    private val said = combine(OverviewChanges.flow, SleepDiaryStore.changes, IntakeStore.changes, RecordsStore.changes, PhoneDay.current) { values: Array<Any> -> values.toList() }

    val asked = combine(store.changes, store.copied, said, person) { _, _, _, person -> person }
        .mapLatest { (weight, maxHeartRate, goals) ->
            val zone = ZoneId.systemDefault()
            AskHistory(getApplication(), store, weight, maxHeartRate, goals, LocalDate.now(zone), zone)
        }
        .let { histories -> combine(histories, texts) { history, texts -> history to texts } }
        .mapLatest { (history, texts) -> answer(history, texts) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun answer(history: AskHistory, texts: List<String>): Asked {
        val language = if (getApplication<Application>().resources.configuration.locales[0].language == "pt") QuestionReader.PORTUGUESE else QuestionReader.ENGLISH
        val reader = QuestionReader(language).knowing(history.names)
        val answers = Answers(history)
        var before: Understood.Asked? = null
        val exchanges = texts.map { text ->
            val read = reader.read(text, history.now, before)
            if (read is Understood.Asked) before = read
            Exchange(text, read, (read as? Understood.Asked)?.questions.orEmpty().map(answers::of))
        }
        val whole = exchanges.any { exchange -> exchange.answers.any { it.said is Said.Health } }
        return Asked(exchanges, history.sportNames, if (whole) history.usualNights else null)
    }
}

/** The question in the person's own words, answered from what this phone has stored. Nothing that is typed is kept once the page is gone, and it leaves the phone only where the person turned the AI on and sends it. */
@Composable
internal fun AskScreen(viewModel: AskViewModel = viewModel()) {
    val navigator = nav
    var typed by rememberSaveable { mutableStateOf("") }
    var texts by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    LaunchedEffect(texts) { viewModel.texts.value = texts.toList() }
    val asked by viewModel.asked.collectAsStateWithLifecycle()
    val explained by viewModel.explained.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var ai by remember { mutableStateOf(AskAiPrefs.on(context)) }
    val phone by viewModel.phone.collectAsStateWithLifecycle()
    val online = rememberOnline()
    // Again when the network goes or comes: the model may have arrived in between.
    LaunchedEffect(ai, online) { if (ai) viewModel.lookAtPhone() }
    // Which question's sheet is open, by its number: what would be sent is health data, and isn't saved with the state of the page.
    var sending by rememberSaveable { mutableStateOf<Int?>(null) }
    var dates by rememberSaveable { mutableStateOf(false) }
    fun ask(text: String) {
        if (text.isBlank()) return
        texts = ArrayList((texts + text.trim()).takeLast(20))
        typed = ""
    }
    val suggestions = listOf(R.string.ask_q_sleep, R.string.ask_q_steps, R.string.ask_q_weight, R.string.ask_q_run, R.string.ask_q_causes)
        .map { stringResource(it) }
    val followUps = listOf(R.string.ask_next_week, R.string.ask_next_month, R.string.ask_next_year).map { stringResource(it) }
    CompositionLocalProvider(LocalUsualNights provides asked?.usualNights) {
        PushedScreen(stringResource(R.string.ask_title), onBack = { navigator.back() }) {
            item(key = "field") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchField(typed, { typed = it }, label = stringResource(R.string.ask_field), onSearch = { ask(typed) })
                    PillButton(stringResource(R.string.ask_send), { ask(typed) }, Modifier.fillMaxWidth(), large = true, enabled = typed.isNotBlank())
                    Footnote(stringResource(if (ai) R.string.ask_intro_ai else R.string.ask_intro))
                    RowGroup {
                        row {
                            SwitchListRow(stringResource(R.string.ask_ai_switch), stringResource(R.string.ask_ai_switch_sub), ai) {
                                ai = it
                                AskAiPrefs.setOn(context, it)
                            }
                        }
                    }
                    if (ai && online) {
                        PillButton(stringResource(R.string.chat_open), { navigator.push(Route.AskChat) }, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
                    }
                    // Fetched while there is internet, so that it is there when there is none.
                    if (ai && online && phone == OnPhone.TO_DOWNLOAD) {
                        PillButton(stringResource(R.string.ask_ai_phone_download), { viewModel.download() }, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
                    }
                    if (ai && phone == OnPhone.DOWNLOADING) Footnote(stringResource(R.string.ask_ai_phone_downloading))
                }
            }
            val exchanges = asked?.exchanges.orEmpty()
            val sports = asked?.sports.orEmpty()
            // The newest first: it is the one that was just asked, and it is right under the field.
            exchanges.asReversed().forEachIndexed { i, exchange ->
                val n = exchanges.size - i
                item(key = "asked-$n") {
                    ExchangeCards(exchange, sports, followUps.takeIf { i == 0 }.orEmpty(), explanation = {
                        // Nothing to explain is nothing to pay for.
                    if (ai && exchange.answers.any { it.explainable }) {
                            val about = sentText(exchange, sports)
                            // The dates go with it: the phone's model reads them where they already are.
                            val forPhone = sentText(exchange, sports, PHONE_ROWS)
                            Explanation(explained[about], online, phone == OnPhone.READY, onPhone = { viewModel.explainOnPhone(about, forPhone) }) {
                                dates = false
                                sending = n
                            }
                        }
                    }) { ask(it) }
                }
            }
            if (texts.isEmpty()) {
                item(key = "try") { SectionTitle(stringResource(R.string.ask_try)) }
                item(key = "suggestions") { Suggestions(suggestions) { ask(it) } }
            }
        }
        sending?.let { n ->
            // None while the answers are being read again, after Android closed the app under the open sheet.
            val exchange = asked?.exchanges?.getOrNull(n - 1) ?: return@let
            val sports = asked?.sports.orEmpty()
            val about = sentText(exchange, sports)
            CompositionLocalProvider(LocalDateless provides !dates) {
                val sent = sentText(exchange, sports)
                AskAiSheet(
                    sent,
                    onSend = { model, key ->
                        sending = null
                        viewModel.explain(about, sent, dates, model, key)
                    },
                    onDismiss = { sending = null }, dates = dates, onDates = { dates = it },
                )
            }
        }
    }
}

/** Whether the answer has anything of the person's data in it, for an AI to explain. */
private val Answer.explainable: Boolean
    get() = when (val said = said) {
        is Said.Nothing -> false
        is Said.Health -> said.overview.hasNumbers
        else -> true
    }

/**
 * With internet, the button that opens what would be sent to Claude; without it, or when Claude couldn't be reached, the one that asks the phone's own model.
 * What came of it says who is speaking: these are not the app's own words.
 */
@Composable
private fun Explanation(explained: Explained?, online: Boolean, phoneReady: Boolean, onPhone: () -> Unit, onClaude: () -> Unit) {
    when {
        explained?.busy == true -> Footnote(stringResource(R.string.traxk_ai_asking))
        explained?.text != null -> {
            val by = if (explained.model == ON_PHONE) {
                stringResource(R.string.ask_ai_by_phone)
            } else {
                stringResource(R.string.ask_ai_by, AskAiPrefs.MODELS.firstOrNull { it.first == explained.model }?.second ?: explained.model)
            }
            SettingsCard(by) { AnswerText(explained.text) }
            // The internet is back: Claude can still be asked about what only the phone has explained.
            if (explained.model == ON_PHONE && online) PillButton(stringResource(R.string.ask_ai_explain), onClaude, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
        }
        else -> {
            if (explained != null) {
                Footnote(
                    when {
                        explained.model == ON_PHONE -> stringResource(R.string.ask_ai_phone_failed)
                        explained.status != null -> stringResource(R.string.traxk_ai_http, explained.status)
                        else -> stringResource(R.string.traxk_ai_failed)
                    },
                )
            }
            if (online) PillButton(stringResource(R.string.ask_ai_explain), onClaude, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
            // No answer at all from Claude, with a network that says it is there: the same as none.
            val unreached = explained != null && explained.model != ON_PHONE && explained.status == null
            if (phoneReady && (!online || unreached || explained?.model == ON_PHONE)) {
                PillButton(stringResource(R.string.ask_ai_phone_explain), onPhone, Modifier.fillMaxWidth(), style = PillStyle.TONAL)
            }
            if (!online && !phoneReady) Footnote(stringResource(R.string.ask_ai_phone_none))
        }
    }
}

/** Whether there is internet, followed as it goes and comes while the page is open. */
@Composable
internal fun rememberOnline(): Boolean {
    val context = LocalContext.current
    var online by remember { mutableStateOf(OnPhoneAi.online(context)) }
    DisposableEffect(context) {
        val networks = context.getSystemService(ConnectivityManager::class.java)
        val watch = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                online = OnPhoneAi.online(context)
            }

            override fun onLost(network: Network) {
                online = OnPhoneAi.online(context)
            }
        }
        networks.registerDefaultNetworkCallback(watch)
        onDispose { networks.unregisterNetworkCallback(watch) }
    }
    return online
}

/** Whole questions, one under the other: beside each other they would be buttons of two lines. */
@Composable
private fun Suggestions(texts: List<String>, onPick: (String) -> Unit) {
    RowGroup {
        texts.forEach { text -> row { NavRow(text) { onPick(text) } } }
    }
}

@Composable
private fun Choices(texts: List<String>, onPick: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        texts.forEach { text -> PillButton(text, { onPick(text) }, style = PillStyle.TONAL) }
    }
}

@Composable
private fun ExchangeCards(exchange: Exchange, sports: SportNames, followUps: List<String>, explanation: @Composable () -> Unit, onAsk: (String) -> Unit) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(exchange.text)
        val understood = exchange.understood
        if (understood.unknown.isNotEmpty()) Footnote(stringResource(R.string.ask_unknown, understood.unknown.joinToString(", ")))
        understood.fixed.forEach { (typed, read) -> Footnote(stringResource(R.string.ask_fixed, typed, read)) }
        if (understood is Understood.Refused && (understood.why == Understood.Why.WHAT_TO_DO || understood.why == Understood.Why.ADVICE)) {
            Guidance(medical = understood.why == Understood.Why.ADVICE)
        } else if (understood is Understood.Refused) {
            EmptyCard(
                stringResource(
                    when (understood.why) {
                        Understood.Why.DIAGNOSIS -> R.string.ask_no_diagnosis
                        Understood.Why.ADVICE, Understood.Why.WHAT_TO_DO -> R.string.ask_no_idea
                        Understood.Why.FUTURE -> R.string.ask_no_future
                        Understood.Why.HOUR -> R.string.ask_no_hour
                        Understood.Why.NOTHING -> R.string.ask_no_idea
                    },
                ),
            )
        }
        exchange.answers.forEach { AnswerCard(it, sports) }
        explanation()
        if (followUps.isNotEmpty() && exchange.answers.isNotEmpty()) Choices(followUps, onAsk)
    }
}

@Composable
private fun AnswerCard(answer: Answer, sports: SportNames) {
    val told = told(answer, sports)
    SettingsCard(null) {
        // Heard as one: what was asked and the figure that answers it.
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Footnote(understood(answer.question, sports))
            told.headline?.let { Text(it, style = Omb.text.cardTitle, color = Omb.colors.text) }
            told.label?.let { Text(it, style = Omb.text.body, color = Omb.colors.textSecondary) }
        }
        told.lines.forEach { Text(it, style = Omb.text.body, color = Omb.colors.text) }
        if (answer.points.size > 1) AnswerChart(answer, sports)
        told.rows.take(ROWS).forEach { (name, value) ->
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                Text(name, style = Omb.text.footnote, color = Omb.colors.textSecondary)
                Text(value, style = Omb.text.body, color = Omb.colors.text)
            }
        }
        if (told.rows.size > ROWS) Footnote(stringResource(R.string.ask_more_rows, (told.rows.size - ROWS).toString()))
        basis(answer).forEach { Footnote(it) }
        // What the number is, for who never heard of it: folded, as on the pages of Saúde.
        (answer.question.about as? About.Number)?.let { about(it.key) }?.let { Explain(stringResource(it), label = stringResource(R.string.side_what)) }
    }
}

/** What an answer looked at: bars from zero for what adds up in a day, dots joined by a line for what is measured, with the days under them. */
@Composable
private fun AnswerChart(answer: Answer, sports: SportNames) {
    val about = answer.question.about
    val bars = when (about) {
        is About.Workouts -> about.figure?.let { it != Figure.PACE && it != Figure.HEART && it != Figure.PEAK } ?: true
        is About.Number -> about.key in SUMMED
        else -> false
    }
    val points = remember(answer) { spaced(answer.points, answer.question.by) }
    DaysChart(points, ink(about), bars, subjectText(about, sports)) { i ->
        points[i]?.let { "${daysText(it)}\u00A0· ${valueText(about, Amount(it.value, it.second))}" }
    }
}

/** [points] with a gap for each day, week or month nothing is known of, so that each stands where its days are. */
internal fun spaced(points: List<ExternalDays.Point>, by: Grain? = null): List<ExternalDays.Point?> {
    val longest = points.maxOfOrNull { it.to - it.from + 1 } ?: return emptyList()
    // What was asked for says it; otherwise the longest of them does, as the first and the last may be cut short.
    val grain = by?.takeIf { it == Grain.DAY || it == Grain.WEEK || it == Grain.MONTH || it == Grain.YEAR }
        ?: if (longest == 1L) Grain.DAY else if (longest <= 7) Grain.WEEK else if (longest <= 31) Grain.MONTH else Grain.YEAR
    fun after(day: Long): Long = when (grain) {
        Grain.WEEK -> day + 7
        Grain.MONTH -> LocalDate.ofEpochDay(day).plusMonths(1).toEpochDay()
        Grain.YEAR -> LocalDate.ofEpochDay(day).plusYears(1).toEpochDay()
        else -> day + 1
    }
    val all = ArrayList<ExternalDays.Point?>()
    var next = points.first().from
    for (point in points) {
        while (after(next) <= point.from) {
            all += null
            next = after(next)
        }
        all += point
        next = point.to + 1
    }
    return all
}

/** The app's one hue per subject. */
@Composable
private fun ink(about: About): Color = when (about) {
    is About.Workouts -> Omb.colors.move
    is About.Number -> when (about.key) {
        "sleep", "deep", "rem", "light", "awake", "bedtime", "wake", "bedtime_off", "rating", "sleep_score", "until_asleep", "moves", "wakeups", "naps",
        "evening_light", "night_light", "bright_light" -> Omb.colors.sleep
        "resting_hr", "sleep_hr", "night_low", "hrv", "heart_rate", "hr_max", "hr_min", "alerts", "pressure", "systolic", "diastolic" -> Omb.colors.heart
        "spo2", "breathing", "cpap_use", "cpap_events", "spo2_alerts" -> Omb.colors.water
        "steps", "active", "standing", "movement", "distance", "active_kcal", "total_kcal", "floors", "climb", "wheelchair", "vo2", "effort", "exercise",
        "speed", "cadence", "pedaling", "power", "planned" -> Omb.colors.move
        "readiness", "stress" -> Omb.colors.energy
        else -> Omb.colors.primary
    }
    else -> Omb.colors.primary
}

/** Numbers whose days add up to something: their chart begins at zero. */
private val SUMMED = setOf("steps", "distance", "active_kcal", "total_kcal", "active", "exercise", "water", "standing", "mindfulness")
