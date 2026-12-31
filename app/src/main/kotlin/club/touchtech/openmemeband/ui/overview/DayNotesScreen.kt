package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DayNoteStore
import club.touchtech.openmemeband.protocol.discovery.DayLinks
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.asNote
import club.touchtech.openmemeband.ui.today.dayName
import java.time.LocalDate

/**
 * What is worth saying today of all that the tab Saúde knows: a few things at most, none said twice in a week; the person's patterns over the last year,
 * with how much of them may be chance; and what was left unsaid with the reason. The app chooses by fixed rules, on the phone; nothing is sent anywhere.
 */
@Composable
internal fun DayNotesScreen(model: OverviewViewModel = viewModel(), health: HealthViewModel = viewModel(), linked: LinksViewModel = viewModel()) {
    val navigator = nav
    val context = LocalContext.current
    val state by model.state.collectAsStateWithLifecycle()
    val links by linked.state.collectAsStateWithLifecycle()
    val changed by DayNoteStore.changes.collectAsStateWithLifecycle()
    KeepOthersUpToDate(health)
    val said = remember(changed) { DayNoteStore.all(context) }
    val overview = state?.overview
    val page = remember(overview, said) { overview?.let { DayNotes.pick(it, said) } }
    // Being on the page is what counts as said.
    LaunchedEffect(page) {
        if (overview != null && page != null) DayNoteStore.said(context, overview.today, page.told.map { it.id })
    }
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
            card("told-${note.id}") {
                NoteCard(
                    note, answer,
                    onAnswer = { DayNoteStore.answer(context, note.id, today, it) },
                    onOpen = { navigator.push(Route.HealthArea(note.area)) },
                )
            }
        }
        patterns(links) { navigator.push(Route.Discoveries) }
        if (page.quiet.isNotEmpty()) {
            card("quiet-title") { SectionTitle(stringResource(R.string.notes_quiet)) }
            card("quiet") {
                RowGroup {
                    page.quiet.forEach { quiet ->
                        row {
                            ListRow(noteName(quiet.note), whyQuiet(quiet), onClick = { navigator.push(Route.HealthArea(quiet.note.area)) })
                        }
                    }
                }
            }
        }
        card("how") {
            Explain(stringResource(R.string.notes_how), stringResource(R.string.notes_how_quiet), stringResource(R.string.notes_how_here), modifier = Modifier.onPage())
        }
    }
}

/** What went along with what in the person's own year. Only what went beyond what chance gives is told as a pattern, and none as a cause. */
private fun LazyListScope.patterns(links: List<DayLinks.Link>?, onNights: () -> Unit) {
    card("patterns-title") { SectionTitle(stringResource(R.string.notes_patterns)) }
    if (links == null) {
        card("patterns-reading") { Reading() }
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

/** One thing said: what it is, how sure it is or what is advised, and whether it helped. */
@Composable
private fun NoteCard(note: DayNotes.Note, helpful: Boolean?, onAnswer: (Boolean?) -> Unit, onOpen: () -> Unit) {
    SettingsCard(stringResource(note.area.title)) {
        when (val reason = note.reason) {
            is Reason.Changed -> {
                WholeText(changeText(reason.change), Omb.text.rowTitle, Omb.colors.text)
                BodyNote(changeSentences(reason.change).asNote())
            }
            is Reason.Limit -> {
                StandingFigure(reason.standing)
                standingNote(reason.standing)?.let { BodyNote(it) }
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
            LineButton(stringResource(R.string.notes_open, stringResource(note.area.title)), onOpen)
        }
    }
}

@Composable
private fun noteName(note: DayNotes.Note): String = when (val reason = note.reason) {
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
