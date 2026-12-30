package club.touchtech.openmemeband.ui.hometest

import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.weight.ChartSpan
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.hometest.ChairStand
import club.touchtech.openmemeband.protocol.hometest.ChairTry
import club.touchtech.openmemeband.ui.components.*
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.*
import club.touchtech.openmemeband.ui.workouts.*
import kotlin.math.abs
import kotlin.math.ceil

/** Five rises from a chair: how the last test went for the person's age, what changed since the one before, and every test there is. */
@Composable
internal fun ChairTestScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    val zone = currentZone()
    val pages = remember(vm, zone) { vm.chair(zone) }
    val page by pages.collectAsStateWithLifecycle(null)
    // The second at which the test in sight was begun.
    var shown by rememberSaveable { mutableStateOf<Long?>(null) }
    PushedScreen(stringResource(R.string.chair_title), onBack = { n.back() }) {
        val p = page ?: return@PushedScreen
        val latest = p.newest.firstOrNull()
        item(key = "latest") {
            if (latest == null) EmptyCard(stringResource(R.string.home_tests_none), stringResource(R.string.chair_none_about)) else LatestChair(p, latest)
        }
        item(key = "next") { PillButton(stringResource(R.string.home_tests_do), { n.push(Route.ChairTry) }, Modifier.fillMaxWidth(), large = true) }
        if (p.profile == null) {
            item(key = "no-profile") {
                RowGroup { row { HintRow(stringResource(R.string.balance_profile), stringResource(R.string.effort_open_profile)) { n.push(Route.SettingsSub(SettingsPage.PROFILE)) } } }
            }
        }
        if (p.newest.size > 1) item(key = "chart") { ChairChart(p) }
        item(key = "how") {
            Explain(
                *listOf(R.string.chair_how_what, R.string.chair_how_place, R.string.chair_how_weak, R.string.chair_how_chance, R.string.chair_how_limits)
                    .map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(),
            )
        }
        titledRows("tests", R.string.home_tests_all, p.newest) { _, tried ->
            ListRow(whenText(tried.at, zone), secondsOf(tried.seconds), onClick = { shown = tried.at }, trailing = { Chevron() })
        }
    }
    val tried = page?.tries?.firstOrNull { it.at == shown } ?: return
    ConfirmDialog(
        question = stringResource(R.string.chair_delete_q, secondsOf(tried.seconds)),
        confirm = stringResource(R.string.alarms_delete),
        onConfirm = {
            shown = null
            vm.deleteChair(tried.at)
        },
        onDismiss = { shown = null },
    )
}

@Composable
private fun LatestChair(p: ChairPage, tried: ChairTry) = Card {
    val c = Omb.colors
    CardHead(stringResource(R.string.home_tests_latest), dayName(tried.at, p.zone), R.drawable.ic_chair, c.move)
    Column(Modifier.fillMaxWidth().saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Amount(oneDecimal(tried.seconds), stringResource(R.string.balance_seconds_unit))
        chairStanding(p, tried)?.let { WholeText(it, style = Omb.text.body, color = c.text) }
    }
    if (ChairStand.weak(tried.seconds)) Note(stringResource(R.string.chair_weak, ChairStand.WEAK_S))
    p.change(tried)?.let {
        Note(chairChange(it))
        if (it.by != 0.0 && !it.sure) Note(stringResource(R.string.chair_by_chance))
    }
}

@Composable
private fun ChairChart(p: ChairPage) = DetailCard {
    val c = Omb.colors
    TileTitle(R.drawable.ic_chair, stringResource(R.string.home_tests_results), c.move, c.text)
    val charted = p.charted
    // In tens of seconds, from nothing to above the longest.
    val top = maxOf(20.0, ceil(charted.maxOf { it.seconds } / 10) * 10)
    ResultsChart(
        stringResource(R.string.chair_chart), charted.map { it.at }, p.zone,
        listOf(ResultLine(stringResource(R.string.chair_title), c.move, charted.map { it.seconds })), ChartSpan(listOf(0.0, top), top),
    ) { secondsOf(charted[it].seconds) }
    Note(stringResource(R.string.chair_chart_about))
}

/** "12,3 s": unlike a time on one leg it has its tenth past a minute too. */
@Composable
internal fun secondsOf(seconds: Double): String = stringResource(R.string.balance_seconds, oneDecimal(seconds))

/** How the time is for the age. Null without a profile, or at an age that nobody measured. */
@Composable
internal fun chairStanding(p: ChairPage, tried: ChairTry): String? {
    val place = p.place(tried) ?: return null
    val people = stringResource(if (p.profile?.sex == WOMAN) R.string.balance_women else R.string.balance_men)
    return when {
        place.least != place.most && place.most == 100 -> stringResource(R.string.chair_place_best, place.least, people)
        place.least != place.most -> stringResource(R.string.chair_place_worst, 100 - place.most, people)
        else -> stringResource(R.string.chair_place, place.least, people)
    }
}

@Composable
internal fun chairChange(change: Change): String {
    val day = dayName(change.since, inside = true)
    return when {
        change.by == 0.0 -> stringResource(R.string.home_tests_same, day)
        change.by > 0 -> stringResource(R.string.chair_slower, secondsOf(change.by), day)
        else -> stringResource(R.string.chair_quicker, secondsOf(abs(change.by)), day)
    }
}

private const val WOMAN = 2
