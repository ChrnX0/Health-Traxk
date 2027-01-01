package club.touchtech.openmemeband.ui.overview

import android.app.Application
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.AssistantHistoryStore
import club.touchtech.openmemeband.health.AssistantWording
import club.touchtech.openmemeband.health.DailySummary
import club.touchtech.openmemeband.health.DailySummaryStore
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantHttpError
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.protocol.activity.AssistantAnswerText
import club.touchtech.openmemeband.protocol.discovery.DayLinks
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.Judged
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** How the portrait reaches Claude. Tests put a made answer here: no test goes to the internet. */
internal object Judge {
    var ask: suspend (key: String, model: String, portrait: String, wording: AssistantWording, task: String) -> String =
        { key, model, portrait, wording, task -> SleepAssistant.ask(SleepAssistantProvider.CLAUDE, key, model, task, portrait, wording, shape()) }

    private fun text(type: String) = JSONObject().put("type", type)

    private fun closed(properties: JSONObject) = JSONObject().put("type", "object").put("additionalProperties", false)
        .put("properties", properties).put("required", JSONArray(properties.keys().asSequence().toList()))

    /** The form the answer comes in. */
    fun shape(): JSONObject = closed(
        JSONObject().put(
            "messages",
            JSONObject().put("type", "array")
                .put("items", closed(JSONObject().put("item", text("integer")).put("text", text("string")).put("why", text("string")).put("tip", text("string")))),
        ),
    )

    /** Null where the answer isn't in that form. */
    fun read(answer: String): List<Judged.Message>? = runCatching {
        val list = JSONObject(answer.substring(answer.indexOf('{'), answer.lastIndexOf('}') + 1)).getJSONArray("messages")
        List(list.length()) { i ->
            val o = list.getJSONObject(i)
            // A model writes Markdown even when nobody asks, and these go into plain notes.
            fun words(text: String) = AssistantAnswerText.plain(text).trim()
            Judged.Message(o.getInt("item"), words(o.getString("text")), words(o.getString("why")), words(o.optString("tip")))
        }
    }.getOrNull()
}

/** One thing of the portrait: the part of the health it belongs to and what the app says of it, which is all that goes about it. */
internal data class PortraitItem(val area: HealthArea?, val text: String, val action: NoteAction? = null)

/**
 * The answer, with the items it was about and what was [sent]: the portrait may change after it, and each message stays beside what it was told.
 */
internal data class Judgement(
    val day: Long, val sent: String, val busy: Boolean = false, val items: List<PortraitItem> = emptyList(), val kept: Judged.Kept? = null, val status: Int? = null,
)

internal class JudgeViewModel(application: Application) : AndroidViewModel(application) {
    /** Kept while the app runs, so that an answer that cost money isn't lost by leaving the page. */
    val state = MutableStateFlow<Judgement?>(null)

    /** Today's answer to the summary that went on its own, shown where an answer asked for would be. */
    fun ofDaily(sent: DailySummaryStore.Sent, now: List<PortraitItem>) = Judgement(
        sent.day, sent.sent, status = sent.status, kept = sent.kept,
        items = sent.items.map { (area, text) -> PortraitItem(area, text, now.firstOrNull { it.text == text }?.action) },
    )

    /** The first one, right after it was allowed, so that the user sees what it brings. */
    fun sendDaily() {
        viewModelScope.launch { DailySummary.run(getApplication()) }
    }

    fun ask(day: Long, items: List<PortraitItem>, portrait: String, model: String, key: String) {
        if (state.value?.busy == true) return
        val told = getApplication<Application>().resources
        val wording = AssistantWording(
            told.getString(R.string.notes_ai_instructions), "", told.getString(R.string.ask_ai_instructions_question),
            told.getString(R.string.notes_ai_data), "",
        )
        val task = told.getString(R.string.notes_ai_task)
        state.value = Judgement(day, portrait, busy = true)
        AssistantHistoryStore.record(
            getApplication(), SleepAssistantProvider.CLAUDE, model, includedDates = false, category = AssistantHistoryStore.CATEGORY_NOTES,
        )
        viewModelScope.launch {
            state.value = try {
                val said = Judge.read(Judge.ask(key, model, portrait, wording, task))
                Judgement(day, portrait, items = items, kept = said?.let { Judged.check(items.map(PortraitItem::text), it) })
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: SleepAssistantHttpError) {
                Judgement(day, portrait, status = failure.status)
            } catch (_: Exception) {
                Judgement(day, portrait)
            }
        }
    }
}

/**
 * The day's portrait, as the app words it: what could be said today, without what was said lately or found of no help, and the patterns that went beyond
 * chance. No dates and nothing the app didn't work out. What can't wait is left out: it has its own banner and never depends on an AI.
 */
@Composable
internal fun portrait(overview: Overview, page: DayNotes.Page, links: List<DayLinks.Link>): List<PortraitItem> {
    val notes = page.told + page.quiet.filter { it.why == DayNotes.Why.OTHERS_FIRST }.map { it.note }
    val items = mutableListOf<PortraitItem>()
    for (note in notes) {
        val lines = mutableListOf(stringResource(note.area.title))
        when (val reason = note.reason) {
            is Reason.Changed -> {
                lines += changeText(reason.change)
                lines += changeSentences(reason.change)
                overview.areas.first { it.area == note.area }.numbers.firstOrNull { it.kind == reason.change.kind }?.let { number ->
                    restsOn(number)?.let { lines += it }
                }
            }
            is Reason.Limit -> {
                val standing = reason.standing
                lines += listOfNotNull(standingName(standing), standingValue(standing)).joinToString(": ")
                standing.goal?.let { lines += stringResource(it) }
                lines += stringResource(standing.verdict)
                // The pressure's note names the days it was measured on.
                if (standing !is club.touchtech.openmemeband.protocol.overview.Standing.Pressure) standingNote(standing)?.let { lines += it }
            }
            is Reason.Now -> continue
        }
        items += PortraitItem(note.area, lines.joinToString(". ") { it.trimEnd('.') }, noteAction(note))
    }
    links.filter { it.answer == Habits.Answer.HIGHER || it.answer == Habits.Answer.LOWER }.forEach { link ->
        val (title, sides) = linkSentences(link)
        items += PortraitItem(null, listOf(stringResource(R.string.notes_patterns), title, sides, stringResource(R.string.notes_patterns_sure)).joinToString(". ") { it.trimEnd('.') })
    }
    return items
}

/** The part of the page where an AI may say what deserves attention, only when asked and only after what leaves has been seen. */
internal fun LazyListScope.judged(
    on: Boolean, onSwitch: (Boolean) -> Unit, today: Long, judgement: Judgement?, portrait: String, onAct: (NoteAction) -> Unit,
    /** The answer is the one of the daily summary, which shows also with the asking switched off. */
    onItsOwn: Boolean = false, onAsk: () -> Unit,
) {
    card("ai-title") { SectionTitle(stringResource(R.string.notes_ai)) }
    card("ai-switch") {
        RowGroup { row { SwitchListRow(stringResource(R.string.ask_ai_switch), stringResource(R.string.notes_ai_switch_sub), on, onChange = onSwitch) } }
    }
    if (!on && !onItsOwn) return
    val now = judgement?.takeIf { it.day == today }
    if (now?.busy == true) {
        card("ai-busy") { Footnote(stringResource(R.string.traxk_ai_asking)) }
        return
    }
    val kept = now?.kept
    if (now != null && kept != null) {
        kept.messages.forEach { message ->
            val item = now.items[message.item - 1]
            card("ai-${message.item}") {
                SettingsCard(item.area?.let { stringResource(it.title) } ?: stringResource(R.string.notes_patterns)) {
                    Text(message.text, style = Omb.text.rowTitle, color = Omb.colors.text)
                    BodyNote(stringResource(R.string.notes_ai_why, message.why))
                    if (message.tip.isNotBlank()) BodyNote(stringResource(R.string.notes_ai_tip, message.tip))
                    BodyNote(stringResource(R.string.notes_ai_rests, item.text))
                    item.action?.let { action -> LineButton(stringResource(action.label), { onAct(action) }) }
                }
            }
        }
        if (kept.messages.isEmpty() && kept.refused == 0) card("ai-none") { Footnote(stringResource(R.string.notes_ai_none)) }
        if (kept.refused > 0) card("ai-refused") { Footnote(counted(R.plurals.notes_ai_refused, kept.refused)) }
        // A sync or a correction since: what would go now is something else.
        if (on && portrait.isNotEmpty() && portrait != now.sent) {
            card("ai-again") { PillButton(stringResource(R.string.notes_ai_again), onAsk, Modifier.fillMaxWidth(), style = PillStyle.TONAL) }
        }
    } else {
        if (now != null) {
            card("ai-failed") {
                Footnote(now.status?.let { stringResource(R.string.traxk_ai_http, it) } ?: stringResource(R.string.traxk_ai_failed))
            }
        }
        if (!on) return
        if (portrait.isNotEmpty()) {
            card("ai-ask") { PillButton(stringResource(R.string.notes_ai_ask), onAsk, Modifier.fillMaxWidth(), style = PillStyle.TONAL) }
        } else {
            card("ai-nothing") { Footnote(stringResource(R.string.notes_ai_nothing)) }
        }
    }
}
