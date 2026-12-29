package club.touchtech.openmemeband.ui.movers

import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Group
import club.touchtech.openmemeband.ui.alerts.Access
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.rememberDenied
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PrivacyNote
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.titledRows
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.shortDate
import club.touchtech.openmemeband.ui.trends.uiLocale
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.Instant

/** With this many minutes between two readings, a small difference takes twice as many days to tell as with one every minute. */
private const val SELDOM_MIN = 10

/** What the pulse of this person goes along with: people, events, apps, places, music. The answer comes first, then the last times, then where it comes from. */
@Composable
internal fun HeartMoversScreen(model: HeartMoversViewModel = viewModel()) {
    val navigator = nav
    val denied = rememberDenied()
    val state = model.seen(denied)
    val on by model.on.collectAsStateWithLifecycle()
    var asking by rememberSaveable { mutableStateOf<MomentSource?>(null) }
    var erasing by rememberSaveable { mutableStateOf(false) }
    val open = { mover: Mover -> navigator.push(mover.route) }

    PushedScreen(stringResource(R.string.movers_title), onBack = { navigator.back() }) {
        val s = state
        if (s == null) {
            item(key = "loading") { SettingsCard(null) { BodyNote(stringResource(R.string.movers_loading)) } }
            return@PushedScreen
        }
        item(key = "answer") { Answer(s, on) }
        val missing = MomentSource.entries.filter { it in on && it.access in denied }
        if (missing.isNotEmpty()) item(key = "access") { AccessBanner(missing) { asking = it } }
        val beats = Beats.of((s.faster + s.calmer).mapNotNull { it.found.by })
        titledRows("faster", R.string.movers_speeds, s.faster, last = { BeatsLine(beats) }) { _, one -> MoverRow(one, beats) { open(one) } }
        titledRows("calmer", R.string.movers_calms, s.calmer, last = { BeatsLine(beats, explained = s.faster.isEmpty()) }) { _, one -> MoverRow(one, beats) { open(one) } }
        if (s.every >= SELDOM_MIN) item(key = "seldom") { Seldom(s.every) { navigator.push(Route.SettingsSub(SettingsPage.HEART_RATE)) } }
        titledRows("latest", R.string.movers_latest, s.latest, last = { LatestNote() }) { _, one -> LatestRow(one) { open(one.mover) } }
        if (s.movers.isNotEmpty()) item(key = "all") { All(s) { navigator.push(Route.HeartMoversAll) } }
        sources(on, denied, turn = model::turn, ask = { asking = it })
        if (s.noted.any) item(key = "noted") { Footnote(told(s.noted)) }
        if (s.leftOut.isNotEmpty()) item(key = "left-out") { LeftOuts(s.leftOut) { model.takeBack(it) } }
        item(key = "privacy") { PrivacyNote(stringResource(R.string.movers_privacy), Modifier.onPage()) }
        item(key = "how") { How() }
        if (s.noted.any) item(key = "erase") { LineButton(stringResource(R.string.movers_erase), { erasing = true }, Modifier.onPage(), erases = true) }
    }

    MomentAccessSheet(asking) { asking = it }
    if (erasing) {
        ConfirmDialog(
            question = stringResource(R.string.movers_erase_q),
            confirm = stringResource(R.string.cpap_erase_do),
            onConfirm = {
                erasing = false
                model.erase()
            },
            onDismiss = { erasing = false },
        )
    }
}

// ------------------------------------------------------------------ The answer

@Composable
private fun Answer(s: MoversState, on: Set<MomentSource>) = when {
    on.isEmpty() -> EmptyCard(stringResource(R.string.movers_none_on), stringResource(R.string.movers_none_on_sub))
    s.every == 0 -> EmptyCard(stringResource(R.string.movers_no_pulse), stringResource(R.string.movers_no_pulse_sub))
    s.compared == 0 -> EmptyCard(stringResource(R.string.movers_open), stringResource(R.string.movers_need))
    else -> {
        val faster = s.faster.size
        val calmer = s.calmer.size
        val title = when {
            faster > 0 && calmer > 0 -> stringResource(R.string.movers_both, counted(R.plurals.movers_faster, faster), counted(R.plurals.movers_and_calmer, calmer))
            faster > 0 -> counted(R.plurals.movers_faster, faster)
            calmer > 0 -> counted(R.plurals.movers_calmer, calmer)
            else -> stringResource(R.string.movers_none_told)
        }
        Answered(title, counted(R.plurals.movers_compared, s.compared))
    }
}

/** What is on and knows nothing, because Android doesn't let it. */
@Composable
private fun AccessBanner(missing: List<MomentSource>, ask: (MomentSource) -> Unit) = StatusBanner(
    Tone.INFO, Indicator.KEY, counted(R.plurals.movers_access, missing.size), listed(missing.map { stringResource(it.title) }),
    stringResource(R.string.alerts_allow), onAction = { ask(missing.first()) },
)

/** "Chamadas, músicas e lugares", as the phone's language puts a list together. */
@Composable
private fun listed(all: List<String>): String = ListFormatter.getInstance(uiLocale()).format(all)

@Composable
private fun Seldom(every: Int, change: () -> Unit) = RowGroup {
    row { HintRow(stringResource(R.string.movers_seldom, every), stringResource(R.string.bp_week_change), change) }
}

// ------------------------------------------------------------------ The last times

@Composable
private fun LatestRow(one: Latest, onClick: () -> Unit) {
    val at = whenText(one.moment.span.start)
    FigureRow(
        one.mover.called(),
        listOfNotNull(one.mover.about()?.let { stringResource(R.string.today_sub, at, it) } ?: at, one.moment.place()).joinToString("\n"),
        one.moment.pulse?.let { beatsText(it) },
        onClick = onClick,
        leading = { MoverIcon(one.mover) },
    )
}

@Composable
private fun LatestNote() =
    Text(stringResource(R.string.movers_latest_note), Modifier.padding(vertical = 12.dp), style = Omb.text.rowSub, color = Omb.colors.textSecondary)

@Composable
private fun All(s: MoversState, onClick: () -> Unit) = RowGroup {
    row { NavRow(stringResource(R.string.movers_all), stringResource(R.string.movers_all_sub, s.alike.size, s.unknown.size), R.drawable.ic_straighten, onClick = onClick) }
}

// ------------------------------------------------------------------ Where it comes from

@get:StringRes
private val MomentSource.title: Int
    get() = when (this) {
        MomentSource.CALENDAR -> R.string.movers_source_calendar
        MomentSource.CALLS -> R.string.movers_source_calls
        MomentSource.MESSAGES -> R.string.movers_source_messages
        MomentSource.MUSIC -> R.string.movers_source_music
        MomentSource.APPS -> R.string.movers_source_apps
        MomentSource.PLACES -> R.string.movers_source_places
    }

@get:StringRes
private val MomentSource.about: Int
    get() = when (this) {
        MomentSource.CALENDAR -> R.string.movers_source_calendar_sub
        MomentSource.CALLS -> R.string.movers_source_calls_sub
        MomentSource.MESSAGES -> R.string.movers_source_messages_sub
        MomentSource.MUSIC -> R.string.movers_source_music_sub
        MomentSource.APPS -> R.string.movers_source_apps_sub
        MomentSource.PLACES -> R.string.movers_source_places_sub
    }

@get:StringRes
private val Access.missing: Int
    get() = when (this) {
        Access.CALENDAR -> R.string.movers_missing_calendar
        Access.CALL_LOG -> R.string.movers_missing_calls
        Access.APPS_USED -> R.string.movers_missing_apps
        Access.PLACES -> R.string.movers_missing_places
        else -> R.string.movers_missing_notices
    }

private fun LazyListScope.sources(on: Set<MomentSource>, denied: Set<Access>, turn: (MomentSource, Boolean) -> Unit, ask: (MomentSource) -> Unit) {
    item(key = "sources-title") { SectionTitle(stringResource(R.string.movers_sources)) }
    item(key = "sources") {
        RowGroup {
            MomentSource.entries.forEach { source ->
                row {
                    SwitchListRow(stringResource(source.title), stringResource(source.about), source in on) {
                        turn(source, it)
                        if (it && source.access in denied) ask(source)
                    }
                }
                // Two that wait for the same are told of once, under the last of them.
                val waits = source in on && source.access in denied && on.none { it > source && it.access == source.access }
                if (waits) row { HintRow(stringResource(source.access.missing), stringResource(R.string.alerts_allow)) { ask(source) } }
            }
        }
    }
}

/** "Anotado desde 29 dez.: 1.240 mensagens, 3 chamadas de apps e 40 músicas". */
@Composable
private fun told(noted: MomentLog.Noted): String {
    val counts = listOf(
        R.plurals.movers_noted_messages to noted.messages, R.plurals.movers_noted_calls to noted.calls, R.plurals.movers_noted_music to noted.played,
        R.plurals.movers_noted_apps to noted.apps, R.plurals.movers_noted_places to noted.visits,
    ).filter { it.second > 0 }.map { (what, count) -> counted(what, count) }
    return stringResource(R.string.movers_noted, shortDate(Instant.ofEpochSecond(noted.since ?: 0).atZone(currentZone()).toLocalDate()), listed(counts))
}

@get:StringRes
private val Group.word: Int
    get() = when (this) {
        Group.GENERAL, Group.MEETING -> R.string.movers_kind_meeting
        Group.PERSON -> R.string.movers_kind_person
        Group.APP -> R.string.movers_kind_app
        Group.PLACE -> R.string.movers_kind_place
        Group.ARTIST -> R.string.movers_kind_artist
    }

/** What the person didn't want to be compared, each with the way back. */
@Composable
private fun LeftOuts(all: List<MomentLog.LeftOut>, takeBack: (MomentLog.LeftOut) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    FoldGroup(stringResource(R.string.movers_left_out), all.joinToString { it.name }, R.drawable.ic_visibility_off, open, { open = !open }) {
        RowGroup {
            all.forEach { one ->
                row { ListRow(one.name, stringResource(one.group.word), action = { PillButton(stringResource(R.string.own_face_bring_back), { takeBack(one) }, style = PillStyle.TONAL) }) }
            }
        }
    }
}

/** How it is reckoned, and what it can't tell. */
@Composable
private fun How() = Explain(
    stringResource(R.string.movers_how_compared), stringResource(R.string.movers_how_steps), stringResource(R.string.movers_how_counts), stringResource(R.string.movers_how_chance),
    stringResource(R.string.movers_how_why), stringResource(R.string.movers_how_tried), modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works),
)
