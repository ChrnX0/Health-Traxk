package club.touchtech.openmemeband.ui.movers

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.band.searchKey
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SearchField
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard

/** From this many things on, one of them is looked up by its name. */
private const val SEARCH_FROM = 10

/** All that was compared, also what makes no difference and what can't be told yet. */
@Composable
internal fun HeartMoversAllScreen(model: HeartMoversViewModel = viewModel()) {
    val navigator = nav
    val state = model.seen()
    var chosen by rememberSaveable { mutableStateOf(Topic.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val searched = state?.takeIf { query.isNotBlank() }?.named(query)
    PushedScreen(stringResource(R.string.movers_all), onBack = { navigator.back() }, gap = 0.dp) {
        val s = state
        if (s == null) {
            card("loading") { SettingsCard(null) { BodyNote(stringResource(R.string.movers_loading)) } }
            return@PushedScreen
        }
        if (s.movers.size >= SEARCH_FROM) card("search") { SearchField(query, { query = it }, stringResource(R.string.movers_search)) }
        val topics = s.topics.keys
        val topic = chosen.takeIf { it in topics } ?: Topic.ALL
        // All of them and one more would be the same twice.
        if (topics.size > 2 && searched == null) card("topics") { ChoicePills(topics.map { it to stringResource(it.title) }, topic) { chosen = it } }
        val told = searched ?: s.topics[topic] ?: return@PushedScreen
        if (!told.any) card("none") { Footnote(stringResource(R.string.movers_search_none, query.trim())) }
        val lists = listOf(R.string.movers_speeds to told.faster, R.string.movers_calms to told.calmer, R.string.movers_same to told.alike, R.string.movers_open to told.unknown)
        val estimates = lists.flatMap { (_, all) -> all.mapNotNull { it.found.by } }
        val beats = Beats.of(estimates)
        if (estimates.isNotEmpty()) card("scale") { RowGroup { row { Box(Modifier.padding(horizontal = 16.dp)) { BeatsLine(beats) } } } }
        for ((title, all) in lists) {
            if (all.isEmpty()) continue
            card("title-$title") { SectionTitle(stringResource(title)) }
            rowItems(all, key = { it.mover.id }, gap = CARD_GAP) { one -> MoverRow(one, beats) { navigator.push(one.mover.route) } }
        }
    }
}

/** What there is to tell of those with [query] in their name. */
@Composable
private fun MoversState.named(query: String): Told {
    val looked = searchKey(query.trim())
    // A phone number is found however its spaces and dashes are typed.
    val number = if (looked.any(Char::isLetter)) "" else looked.filter(Char::isDigit)
    val named = movers.values.filter { one ->
        val name = searchKey(one.called()).replace(HOLD, "")
        looked in name || number.isNotEmpty() && number in name.filter(Char::isDigit)
    }
    return remember(named) { Told(named) }
}
