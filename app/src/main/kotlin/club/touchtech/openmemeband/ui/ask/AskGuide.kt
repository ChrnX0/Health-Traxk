package club.touchtech.openmemeband.ui.ask

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.overview.OverviewViewModel
import club.touchtech.openmemeband.ui.overview.noteName
import club.touchtech.openmemeband.ui.overview.urgentTitle
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * The answer to "what should I do?": what the data asks attention for now, the most pressing first, by the rules of the day's notes. Nothing is made up
 * for the occasion, and of medicine or a doctor it says that it can't tell, never that all is well.
 */
@Composable
internal fun Guidance(medical: Boolean, model: OverviewViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    val overview = state?.overview ?: return Footnote(stringResource(R.string.ask_guide_reading))
    val urgent = overview.areas.flatMap { view -> view.reasons.filterIsInstance<Reason.Now>().map { view.area to it.urgent } }
    val notes = DayNotes.candidates(overview).take(DayNotes.MOST)
    if (medical) Text(stringResource(R.string.ask_guide_medical), style = Omb.text.body, color = Omb.colors.text)
    val nothing = urgent.isEmpty() && notes.isEmpty()
    Text(
        stringResource(
            when {
                overview.headline == Overview.Headline.NOTHING -> R.string.ask_guide_no_data
                nothing -> R.string.ask_guide_nothing
                else -> R.string.ask_guide_now
            },
        ),
        style = Omb.text.body, color = Omb.colors.text,
    )
    if (!nothing) {
        RowGroup {
            urgent.forEach { (area, what) -> row { NavRow(urgentTitle(what)) { navigator.push(Route.HealthArea(area)) } } }
            notes.forEach { note -> row { NavRow(noteName(note)) { navigator.push(Route.HealthArea(note.area)) } } }
        }
        Footnote(stringResource(R.string.ask_guide_more))
        RowGroup { row { NavRow(stringResource(R.string.notes_title)) { navigator.push(Route.DayNotes) } } }
    }
}
