package club.touchtech.openmemeband.ui.hometest

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import club.touchtech.openmemeband.protocol.hometest.OneLegSession
import club.touchtech.openmemeband.protocol.hometest.OneLegStand
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SheetLabel
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.titledRows
import club.touchtech.openmemeband.ui.hometest.BalancePage.Held
import club.touchtech.openmemeband.ui.hometest.BalancePage.Next
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.weight.ChartSpan
import club.touchtech.openmemeband.ui.workouts.Amount
import club.touchtech.openmemeband.ui.workouts.Card
import club.touchtech.openmemeband.ui.workouts.CardHead
import club.touchtech.openmemeband.ui.workouts.Note
import club.touchtech.openmemeband.ui.workouts.count
import club.touchtech.openmemeband.ui.workouts.dayName
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.ZoneId
import kotlin.math.abs

/** Standing on one leg: how the last test went for the person's age, what changed since the ones before it, and every try there is. */
@Composable
internal fun BalanceTestScreen(vm: HomeTestsViewModel = viewModel()) {
    val n = nav
    val zone = currentZone()
    val pages = remember(vm, zone) { vm.balance(zone) }
    val page by pages.collectAsStateWithLifecycle(null)
    val now = rememberMillis(60_000) / 1000
    // The second at which one of the tries of the test in sight was begun.
    var shown by rememberSaveable { mutableStateOf<Long?>(null) }
    PushedScreen(stringResource(R.string.balance_title), onBack = { n.back() }) {
        val p = page ?: return@PushedScreen
        val latest = p.sessions.firstOrNull()
        item(key = "latest") {
            if (latest == null) EmptyCard(stringResource(R.string.home_tests_none), stringResource(R.string.balance_none_about)) else LatestBalance(p, latest)
        }
        item(key = "next") {
            when (val next = p.next(now)) {
                Next.Begin, Next.GoOn -> PillButton(
                    stringResource(if (next == Next.GoOn) R.string.home_tests_go_on else R.string.home_tests_do), { n.push(Route.BalanceTry) }, Modifier.fillMaxWidth(), large = true,
                )
                is Next.Rest -> Footnote(stringResource(R.string.balance_complete, timeOfDay(next.until, zone)))
            }
        }
        if (p.profile == null) {
            item(key = "no-profile") {
                RowGroup { row { HintRow(stringResource(R.string.balance_profile), stringResource(R.string.effort_open_profile)) { n.push(Route.SettingsSub(SettingsPage.PROFILE)) } } }
            }
        }
        if (p.sessions.size > 1) item(key = "chart") { BalanceChart(p) }
        val swayed = if (latest == null) emptyList() else Eyes.entries.mapNotNull { eyes -> p.swayed(latest, eyes)?.let { eyes to it } }
        if (swayed.isNotEmpty()) {
            item(key = "sway-title") { SectionTitle(stringResource(R.string.balance_sway)) }
            item(key = "sway") {
                RowGroup {
                    swayed.forEach { (eyes, sway) ->
                        row {
                            val before = if (sway.before == null || sway.since == null) null
                            else stringResource(R.string.balance_sway_before, swayText(sway.before), dayName(sway.since, inside = true))
                            FigureRow(stringResource(eyes.label()), before, swayText(sway.now))
                        }
                    }
                }
            }
            item(key = "sway-about") { Footnote(stringResource(R.string.balance_sway_about)) }
        }
        item(key = "how") {
            Explain(
                *listOf(
                    R.string.balance_how_what, R.string.balance_how_tries, R.string.balance_how_place, R.string.balance_how_ten, R.string.balance_how_sway,
                    R.string.balance_how_chance, R.string.balance_how_limits,
                ).map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(),
            )
        }
        titledRows("tests", R.string.home_tests_all, p.sessions) { _, session ->
            ListRow(whenText(session.at, zone), bestText(session), onClick = { shown = session.at }, trailing = { Chevron() })
        }
    }
    val session = page?.sessions?.firstOrNull { s -> s.tries.any { it.at == shown } } ?: return
    SessionSheet(session, zone, onDismiss = { shown = null }) { begun ->
        // The test stays in sight while there is something left of it.
        if (shown in begun) shown = session.tries.firstOrNull { it.at !in begun }?.at
        vm.deleteTries(begun)
    }
}

@Composable
private fun LatestBalance(p: BalancePage, session: OneLegSession) = Card {
    CardHead(stringResource(R.string.home_tests_latest), dayName(session.at, p.zone), R.drawable.ic_one_leg, Omb.colors.move)
    val held = Eyes.entries.mapNotNull { p.held(session, it) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { held.forEach { HeldResult(it, p.profile?.sex) } }
    if (held.any { it.change != null && it.change.by != 0.0 && !it.change.sure }) Note(stringResource(R.string.balance_by_chance))
}

/** The best try with open or closed eyes: its time, how that is for the age, and what it was before. */
@Composable
private fun HeldResult(held: Held, sex: Int?) = Column(Modifier.fillMaxWidth().saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val c = Omb.colors
    val eyes = held.tried.eyes
    TextWithIcon(eyes.icon(), c.textSecondary, stringResource(eyes.label()), Omb.text.rowSub, c.textSecondary)
    Amount(figure(held.tried.seconds), stringResource(R.string.balance_seconds_unit))
    standing(held, sex)?.let { WholeText(it, style = Omb.text.body, color = c.text) }
    // Of the whole minute it would say nothing new.
    val unable = held.unable?.takeIf { held.tried.seconds < OneLegStand.LONGEST_S }
    if (unable != null) Note(stringResource(if (held.tried.seconds >= 10) R.string.balance_ten_over else R.string.balance_ten_under, unable))
    held.change?.let { Note(secondsChange(it)) }
}

/** The best of each of the last tests. */
@Composable
private fun BalanceChart(p: BalancePage) = DetailCard {
    val c = Omb.colors
    TileTitle(R.drawable.ic_one_leg, stringResource(R.string.home_tests_results), c.move, c.text)
    val charted = p.charted
    val lines = Eyes.entries.map { eyes ->
        val open = eyes == Eyes.OPEN
        ResultLine(stringResource(eyes.label()), if (open) c.move else c.sleep, charted.map { it.best(eyes)?.seconds }, hollow = open)
    }.filter { line -> line.values.any { it != null } }
    val whole = OneLegStand.LONGEST_S.toDouble()
    ResultsChart(stringResource(R.string.balance_chart), charted.map { it.at }, p.zone, lines, ChartSpan(listOf(0.0, whole), whole)) { bestText(charted[it]).insideText() }
}

/** One test with all its tries, in the order they were made. Each of them, or all, can be deleted with [onDelete], by the seconds at which they were begun. */
@Composable
private fun SessionSheet(session: OneLegSession, zone: ZoneId, onDismiss: () -> Unit, onDelete: (Set<Long>) -> Unit) {
    // What is asked about before it is deleted: one try, or the whole test.
    var one by rememberSaveable { mutableStateOf<Long?>(null) }
    var all by rememberSaveable { mutableStateOf(false) }
    OmbSheet(onDismiss) {
        SheetHead(whenText(session.at, zone))
        Eyes.entries.forEach { eyes ->
            val tries = session.tries.filter { it.eyes == eyes }
            if (tries.isNotEmpty()) {
                SheetLabel(stringResource(eyes.label()), Omb.colors.textSecondary)
                RowGroup { tries.forEach { row { TryRow(it) { one = it.at } } } }
            }
        }
        Ways { WayOut(stringResource(R.string.home_tests_delete), erases = true) { all = true } }
    }
    session.tries.firstOrNull { it.at == one }?.let { tried ->
        ConfirmDialog(
            question = stringResource(R.string.balance_try_delete_q, secondsText(tried.seconds)),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                one = null
                onDelete(setOf(tried.at))
            },
            onDismiss = { one = null },
        )
    }
    if (all) {
        ConfirmDialog(
            question = stringResource(R.string.balance_delete_q),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                all = false
                onDelete(session.tries.mapTo(HashSet()) { it.at })
            },
            onDismiss = { all = false },
        )
    }
}

@Composable
private fun TryRow(tried: OneLegTry, onDelete: () -> Unit) {
    val time = secondsText(tried.seconds)
    val leg = stringResource(tried.leg.label())
    val sway = tried.sway?.let { stringResource(R.string.balance_try_sway, swayText(it)) }
    ListRow(
        time, if (sway == null) leg else stringResource(R.string.today_sub, leg, sway),
        trailing = { RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.balance_try_delete, time), onDelete) },
    )
}

// ---------------------------------------------------------------- Words

@StringRes
internal fun Eyes.label(): Int = if (this == Eyes.OPEN) R.string.balance_open else R.string.balance_closed

@DrawableRes
internal fun Eyes.icon(): Int = if (this == Eyes.OPEN) R.drawable.ic_visibility else R.drawable.ic_visibility_off

@StringRes
internal fun Leg.label(): Int = if (this == Leg.LEFT) R.string.balance_left else R.string.balance_right

/** "23,4", and "60" for the whole minute: where the test ends there are no tenths. */
internal fun figure(seconds: Double): String = if (seconds >= OneLegStand.LONGEST_S) count(OneLegStand.LONGEST_S) else oneDecimal(seconds)

@Composable
internal fun secondsText(seconds: Double): String = stringResource(R.string.balance_seconds, figure(seconds))

/** From the m/s² of `Sway`, in units that need no zeros. */
@Composable
private fun swayText(sway: Double): String = stringResource(R.string.balance_sway_value, oneDecimal(sway * 100))

/** "Olhos abertos 41,2 s · fechados 12,3 s" */
@Composable
internal fun bestText(session: OneLegSession): String {
    val (open, closed) = listOf(Eyes.OPEN, Eyes.CLOSED).map { eyes -> session.best(eyes)?.let { secondsText(it.seconds) } }
    return when {
        open == null -> stringResource(R.string.balance_closed_only, closed.orEmpty())
        closed == null -> stringResource(R.string.balance_open_only, open)
        else -> stringResource(R.string.balance_both, open, closed)
    }
}

/** How a time is for the age: among people of the same sex, or beside an average. Null without a profile, or at an age that nobody measured. */
@Composable
internal fun standing(held: Held, sex: Int?): String? {
    val place = held.place
    val average = held.average
    return when {
        place != null -> {
            val people = stringResource(if (sex == WOMAN) R.string.balance_women else R.string.balance_men)
            val span = rangeText("${place.least}", "${place.most}")
            when {
                held.tried.seconds >= OneLegStand.LONGEST_S -> stringResource(R.string.balance_place_whole, span, people)
                place.least == place.most -> stringResource(R.string.balance_place, place.least, people)
                place.least == 0 -> stringResource(R.string.balance_place_lowest, 100 - place.most, people)
                else -> stringResource(R.string.balance_place_range, span, people)
            }
        }
        average != null -> {
            val ages = rangeText("${average.ages.first}", "${average.ages.last}")
            val time = secondsText(average.seconds)
            if (held.tried.eyes == Eyes.OPEN) stringResource(R.string.balance_average_stopped, ages, time, OneLegStand.STOPPED_S) else stringResource(R.string.balance_average, ages, time)
        }
        else -> null
    }
}

/** As the profile and the studies tell the sexes apart: 1 is a man. */
private const val WOMAN = 2

@Composable
internal fun secondsChange(change: Change): String {
    val day = dayName(change.since, inside = true)
    return when {
        change.by == 0.0 -> stringResource(R.string.home_tests_same, day)
        change.by > 0 -> stringResource(R.string.home_tests_more, secondsText(change.by), day)
        else -> stringResource(R.string.home_tests_less, secondsText(abs(change.by)), day)
    }
}
