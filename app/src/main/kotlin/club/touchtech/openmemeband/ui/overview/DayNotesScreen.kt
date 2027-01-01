package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.AskAiPrefs
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.DailySummary
import club.touchtech.openmemeband.health.DailySummaryStore
import club.touchtech.openmemeband.health.DayNoteStore
import club.touchtech.openmemeband.health.NoteNotice
import club.touchtech.openmemeband.health.SleepAssistant
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.protocol.discovery.DayLinks
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.FollowUp
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.ui.alerts.rememberNoticeAccess
import club.touchtech.openmemeband.ui.ask.AskAiSheet
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.settings.SettingsSwitchRow
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.BedtimeRoutineSheet
import club.touchtech.openmemeband.ui.today.asNote
import club.touchtech.openmemeband.ui.today.dayName
import java.time.LocalDate
import kotlin.math.ceil

/**
 * What is worth saying today of all that the tab Saúde knows: a few things at most, none said twice in a week; the person's patterns over the last year,
 * with how much of them may be chance; and what was left unsaid with the reason. The app chooses by fixed rules, on the phone.
 * Only if the person asks, after seeing what would leave, does an AI say which of it deserves attention.
 */
@Composable
internal fun DayNotesScreen(model: OverviewViewModel = viewModel(), health: HealthViewModel = viewModel(), linked: LinksViewModel = viewModel(), judge: JudgeViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val links by linked.state.collectAsStateWithLifecycle()
    val changed by DayNoteStore.changes.collectAsStateWithLifecycle()
    val judgement by judge.state.collectAsStateWithLifecycle()
    var ai by remember { mutableStateOf(AskAiPrefs.on(context)) }
    var sending by rememberSaveable { mutableStateOf(false) }
    var bedtime by rememberSaveable { mutableStateOf(false) }
    var daily by remember { mutableStateOf(DailySummary.enabled(context)) }
    var authorizing by rememberSaveable { mutableStateOf(false) }
    var history by rememberSaveable { mutableStateOf(false) }
    val dailyChanged by DailySummaryStore.changes.collectAsStateWithLifecycle()
    val summaries = remember(dailyChanged) { DailySummaryStore.all(context) }
    KeepOthersUpToDate(health)
    val said = remember(changed) { DayNoteStore.all(context) }
    val overview = state?.overview
    val page = remember(overview, said) { overview?.let { DayNotes.pick(it, said) } }
    // Being on the page is what counts as said.
    LaunchedEffect(page) {
        if (overview != null && page != null) DayNoteStore.said(context, overview.today, page.told)
    }
    val items = if ((ai || daily || authorizing) && overview != null && page != null) portrait(overview, page, links.orEmpty()) else emptyList()
    val sent = items.mapIndexed { i, item -> "[${i + 1}] ${item.text}" }.joinToString("\n\n")
    val act = { action: NoteAction -> action.route?.let { navigator.push(it) } ?: run { bedtime = true } }
    PushedScreen(stringResource(R.string.notes_title), onBack = { navigator.back() }) {
        val s = state
        if (s == null || page == null) {
            card("reading") { Reading() }
            return@PushedScreen
        }
        val today = s.overview.today
        s.overview.areas.forEach { view -> urgent(view, s.history) { navigator.push(Route.HealthArea(it)) } }
        val urgent = s.overview.areas.any { view -> view.reasons.any { it is Reason.Now } }
        if (s.overview.headline == Overview.Headline.NOTHING) {
            card("empty") { EmptyCard(stringResource(R.string.ov_empty_title), stringResource(R.string.ov_empty_body)) }
        } else if (page.told.isEmpty() && !urgent) {
            card("empty") { EmptyCard(stringResource(R.string.notes_none), stringResource(R.string.notes_none_body)) }
        }
        page.told.forEach { note ->
            val answer = said.firstOrNull { it.id == note.id && it.day == today }?.helpful
            val number = (note.reason as? Reason.Changed)?.change?.let { change ->
                s.overview.areas.first { it.area == note.area }.numbers.firstOrNull { it.kind == change.kind }
            }
            card("told-${note.id}") {
                NoteCard(
                    note, number, answer,
                    onAnswer = { DayNoteStore.answer(context, note, today, it) },
                    onOpen = { navigator.push(Route.HealthArea(note.area)) },
                    onAct = {
                        DayNoteStore.acted(context, note, today)
                        act(it)
                    },
                )
            }
        }
        followed(FollowUp.of(s.overview, said)) { navigator.push(Route.HealthArea(it)) }
        card("notice") { RowGroup { row { NoteNoticeRow() } } }
        val asked = judgement?.takeIf { it.day == today }
        val own = summaries.firstOrNull { it.day == today }
        judged(
            ai,
            onSwitch = {
                ai = it
                AskAiPrefs.setOn(context, it)
            },
            today, asked ?: own?.let { judge.ofDaily(it, items) }, sent, act, onItsOwn = asked == null && own != null,
        ) { sending = true }
        card("daily") {
            RowGroup {
                row {
                    val keyGone = daily && !AssistantVault.hasKey(context, SleepAssistantProvider.CLAUDE)
                    SwitchListRow(stringResource(R.string.daily_switch), stringResource(if (keyGone) R.string.daily_no_key else R.string.daily_switch_sub), daily) { on ->
                        // Turning it on sends nothing yet: first what leaves is shown.
                        if (on) authorizing = true else {
                            DailySummary.setEnabled(context, false)
                            daily = false
                        }
                    }
                }
                if (summaries.isNotEmpty()) row { NavRow(stringResource(R.string.daily_history), spent(summaries), R.drawable.ic_event_note) { history = true } }
            }
        }
        patterns(links) { navigator.push(Route.Discoveries) }
        if (page.quiet.isNotEmpty()) {
            card("quiet-title") { SectionTitle(stringResource(R.string.notes_quiet)) }
            card("quiet") {
                RowGroup {
                    page.quiet.forEach { quiet ->
                        row {
                            ListRow(noteName(quiet.note), whyQuiet(quiet), onClick = { navigator.push(Route.HealthArea(quiet.note.area)) }, trailing = { Chevron() })
                        }
                    }
                }
            }
        }
        card("how") {
            Explain(
                stringResource(R.string.notes_how), stringResource(R.string.notes_how_quiet), stringResource(R.string.notes_how_here),
                stringResource(R.string.notes_how_ai), modifier = Modifier.onPage(),
            )
        }
    }
    if (bedtime) BedtimeRoutineSheet(health) { bedtime = false }
    if (history) DailyHistorySheet(summaries) { history = false }
    if (authorizing && overview != null) {
        AskAiSheet(
            sent.ifEmpty { stringResource(R.string.notes_ai_nothing) },
            onSend = { model, key ->
                authorizing = false
                if (SleepAssistant.valid(key, model)) {
                    DailySummary.setEnabled(context, true, model)
                    daily = true
                    DailySummary.sendNow(context)
                }
            },
            onDismiss = { authorizing = false },
            note = stringResource(R.string.daily_sheet_note), instructions = stringResource(R.string.notes_ai_instructions),
            repeats = stringResource(R.string.daily_allow),
        )
    }
    if (sending && overview != null && items.isNotEmpty()) {
        AskAiSheet(
            sent,
            onSend = { model, key ->
                sending = false
                judge.ask(overview.today, items, sent, model, key)
            },
            onDismiss = { sending = false },
            note = stringResource(R.string.notes_ai_sheet_note), instructions = stringResource(R.string.notes_ai_instructions),
        )
    }
}

/** What the sendings may have cost at most, all together. */
@Composable
private fun spent(summaries: List<DailySummaryStore.Sent>): String =
    stringResource(R.string.daily_spent, counted(R.plurals.daily_count, summaries.size), ceil(summaries.sumOf { it.costUsd } * 100) / 100)

/** Everything that went on its own, word for word, and what came back of it. */
@Composable
private fun DailyHistorySheet(summaries: List<DailySummaryStore.Sent>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    OmbSheet(onDismiss = onDismiss) {
        SheetHead(stringResource(R.string.daily_history), stringResource(R.string.daily_history_note))
        summaries.forEach { entry ->
            SettingsCard(dayName(LocalDate.ofEpochDay(entry.day))) {
                Text(entry.sent, style = Omb.text.footnote, color = Omb.colors.text)
                val kept = entry.kept
                when {
                    kept == null -> BodyNote(entry.status?.let { stringResource(R.string.traxk_ai_http, it) } ?: stringResource(R.string.daily_no_answer))
                    kept.messages.isEmpty() -> BodyNote(stringResource(R.string.notes_ai_none))
                    else -> kept.messages.forEach { BodyNote(stringResource(R.string.daily_said, it.text)) }
                }
            }
        }
        LineButton(stringResource(R.string.daily_erase), {
            DailySummaryStore.clear(context)
            onDismiss()
        }, erases = true)
    }
}

/** What became of what was said some weeks ago. */
private fun LazyListScope.followed(told: List<FollowUp.Told>, onOpen: (HealthArea) -> Unit) {
    if (told.isEmpty()) return
    card("followed-title") { SectionTitle(stringResource(R.string.notes_followed)) }
    card("followed") {
        val resources = LocalResources.current
        RowGroup {
            told.forEach { one ->
                row {
                    val name = one.number?.kind?.nameIn(resources) ?: one.standing?.let { standingName(it) } ?: stringResource(one.area.title)
                    val day = dayName(LocalDate.ofEpochDay(one.since), inside = true)
                    val how = stringResource(if (!one.back) R.string.notes_followed_still else if (one.number != null) R.string.notes_followed_usual else R.string.notes_followed_limit, day)
                    val used = if (one.acted) " " + stringResource(R.string.notes_followed_used) else ""
                    ListRow(name, how + " " + followedFigures(one) + used, onClick = { onOpen(one.area) }, trailing = { Chevron() })
                }
            }
        }
    }
    card("followed-how") { Footnote(stringResource(R.string.notes_followed_how)) }
}

/** What the word of a follow-up rests on: what is measured now beside what it is held against. */
@Composable
private fun followedFigures(one: FollowUp.Told): String {
    val number = one.number
    val now = number?.average?.value
    val was = one.was
    if (number != null && now != null && was != null) {
        return stringResource(R.string.notes_followed_figures, numberText(number.kind, was, number.source), numberText(number.kind, now, number.source))
    }
    val standing = one.standing ?: return ""
    return listOfNotNull(standingValue(standing), standing.goal?.let { stringResource(it) }).joinToString(". ") { it.trimEnd('.') } + "."
}

/** Whether a note is told without the app being opened. Asks Android for its permission when turned on. */
@Composable
private fun NoteNoticeRow() {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(NoteNotice.enabled(context)) }
    val access = rememberNoticeAccess(NoteNotice::allowed)
    SettingsSwitchRow(
        stringResource(R.string.notes_notice_switch),
        stringResource(if (enabled && !access.given) R.string.notes_notice_need_permission else R.string.notes_notice_sub),
        checked = enabled && access.given,
    ) { on ->
        NoteNotice.setEnabled(context, on)
        enabled = on
        // Blocked in Android, by the permission or the channel: it asks, or opens where that is undone.
        if (on && !access.given) access.ask(true)
    }
}

/** What went along with what in the person's own year. Only what went beyond what chance gives is told as a pattern, and none as a cause. */
private fun LazyListScope.patterns(links: List<DayLinks.Link>?, onNights: () -> Unit) {
    card("patterns-title") { SectionTitle(stringResource(R.string.notes_patterns)) }
    if (links == null) {
        card("patterns-reading") { Reading() }
        return
    }
    // Nothing could be compared yet: that isn't the same as nothing found.
    if (links.isEmpty()) {
        card("patterns-none") { EmptyCard(stringResource(R.string.links_none_yet), stringResource(R.string.links_need)) }
        return
    }
    val told = links.filter { it.answer == Habits.Answer.HIGHER || it.answer == Habits.Answer.LOWER }
    val unsure = links.count { it.answer == Habits.Answer.UNKNOWN }
    card("patterns-sure") {
        SettingsCard(null) {
            BodyNote(stringResource(if (told.isEmpty()) R.string.notes_patterns_none else R.string.notes_patterns_sure))
            if (unsure > 0) BodyNote(counted(R.plurals.links_unsure, unsure))
        }
    }
    told.forEach { link -> card("link-${link.cause}-${link.effect}") { LinkCard(link) } }
    card("patterns-nights") {
        RowGroup { row { NavRow(stringResource(R.string.disc_title), stringResource(R.string.notes_patterns_nights), R.drawable.ic_search, onClick = onNights) } }
    }
}

/** One thing said: what it is, why it is said, on what of the person's own data it rests, and whether it helped. */
@Composable
private fun NoteCard(
    note: DayNotes.Note, number: NumberView?, helpful: Boolean?, onAnswer: (Boolean?) -> Unit, onOpen: () -> Unit, onAct: (NoteAction) -> Unit,
) {
    SettingsCard(stringResource(note.area.title)) {
        when (val reason = note.reason) {
            is Reason.Changed -> {
                WholeText(changeText(reason.change), Omb.text.rowTitle, Omb.colors.text)
                BodyNote(changeSentences(reason.change).asNote())
                BodyNote(stringResource(R.string.notes_why_changed))
                number?.let { restsOn(it) }?.let { BodyNote(it) }
            }
            is Reason.Limit -> {
                StandingFigure(reason.standing, Modifier.saidAsOne())
                standingNote(reason.standing)?.let { BodyNote(it) }
                BodyNote(stringResource(R.string.notes_why_short))
            }
            // What can't wait has a banner of its own, over the notes.
            is Reason.Now -> Unit
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(true to R.string.notes_helped, false to R.string.notes_not_helped).forEach { (value, words) ->
                val on = helpful == value
                // A second touch takes the answer back.
                LineButton(
                    stringResource(words), { onAnswer(if (on) null else value) }, Modifier.semantics { selected = on },
                    icon = if (on) R.drawable.ic_check else null,
                )
            }
            noteAction(note)?.let { action -> LineButton(stringResource(action.label), { onAct(action) }) }
            LineButton(stringResource(R.string.notes_open, stringResource(note.area.title)), onOpen)
        }
    }
}

/** The person's own number behind a change: what it is now, and from how many days or nights. */
@Composable
internal fun restsOn(number: NumberView): String? {
    val figure = number.figure() ?: return null
    return when (number.kind.told) {
        NumberKind.Told.AVERAGE -> stringResource(R.string.notes_data_average, figure, daysOf(number.kind, number.known))
        NumberKind.Told.LATEST -> stringResource(R.string.notes_data_last, figure)
        NumberKind.Told.DAYS -> null
    }
}

@Composable
internal fun noteName(note: DayNotes.Note): String = when (val reason = note.reason) {
    is Reason.Changed -> changeText(reason.change)
    is Reason.Limit -> standingName(reason.standing)
    is Reason.Now -> urgentTitle(reason.urgent)
}

@Composable
private fun whyQuiet(quiet: DayNotes.Quiet): String {
    val day = quiet.day?.let { dayName(LocalDate.ofEpochDay(it), inside = true) }.orEmpty()
    return when (quiet.why) {
        DayNotes.Why.SAID_BEFORE -> stringResource(R.string.notes_said, day)
        DayNotes.Why.NOT_HELPFUL -> stringResource(R.string.notes_refused, day)
        DayNotes.Why.OTHERS_FIRST -> stringResource(R.string.notes_others)
    }
}
