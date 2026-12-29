package club.touchtech.openmemeband.ui.movers

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard

/** What somebody looks for among all of them. */
private enum class Topic(@StringRes val title: Int, vararg val kinds: Kind) {
    ALL(R.string.movers_topic_all, *Kind.entries.toTypedArray()),
    EVENTS(R.string.movers_topic_events, Kind.MEETINGS, Kind.MEETING),
    PEOPLE(R.string.movers_topic_people, Kind.CALLS, Kind.MESSAGES, Kind.MET, Kind.CALLED, Kind.WROTE, Kind.CHAT),
    APPS(R.string.movers_topic_apps, Kind.APP),
    PLACES(R.string.movers_topic_places, Kind.OUT, Kind.PLACE),
    MUSIC(R.string.movers_topic_music, Kind.MUSIC, Kind.ARTIST),
}

/** All that was compared, also what makes no difference and what can't be told yet. */
@Composable
internal fun HeartMoversAllScreen(model: HeartMoversViewModel = viewModel()) {
    val navigator = nav
    val state = model.seen()
    var chosen by rememberSaveable { mutableStateOf(Topic.ALL) }
    PushedScreen(stringResource(R.string.movers_all), onBack = { navigator.back() }, gap = 0.dp) {
        val s = state
        if (s == null) {
            card("loading") { SettingsCard(null) { BodyNote(stringResource(R.string.movers_loading)) } }
            return@PushedScreen
        }
        val topics = Topic.entries.filter { topic -> s.movers.keys.any { it.kind in topic.kinds } }
        val topic = chosen.takeIf { it in topics } ?: Topic.ALL
        // All of them and one more would be the same twice.
        if (topics.size > 2) card("topics") { ChoicePills(topics.map { it to stringResource(it.title) }, topic) { chosen = it } }
        val lists = listOf(R.string.movers_speeds to s.faster, R.string.movers_calms to s.calmer, R.string.movers_same to s.alike, R.string.movers_open to s.unknown)
            .map { (title, all) -> title to all.filter { it.thing.kind in topic.kinds } }
        val estimates = lists.flatMap { (_, all) -> all.mapNotNull { it.found.by } }
        val beats = Beats.of(estimates)
        if (estimates.isNotEmpty()) card("scale") { RowGroup { row { Box(Modifier.padding(horizontal = 16.dp)) { BeatsLine(beats) } } } }
        for ((title, all) in lists) {
            if (all.isEmpty()) continue
            card("title-$title") { SectionTitle(stringResource(title)) }
            rowItems(all, key = { it.id }, gap = CARD_GAP) { one -> MoverRow(one, beats) { navigator.push(one.route) } }
        }
    }
}
