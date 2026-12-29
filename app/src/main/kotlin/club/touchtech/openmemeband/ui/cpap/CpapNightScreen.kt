package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.CpapWithSleep
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.recordings.nightName
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.HeroStats
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** What the page shows: [both] is null when the night isn't on the phone. */
private class Read(val both: CpapWithSleep?)

/** One night of the CPAP, by the [evening] it began. */
@Composable
internal fun CpapNightScreen(evening: LocalDate, vm: CpapViewModel = viewModel()) {
    val navigator = nav
    val here = currentZone()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val changes by vm.changes.collectAsStateWithLifecycle()
    val read by produceState<Read?>(null, evening, here, changes) { value = Read(vm.night(evening, here)) }
    var eachOpen by rememberSaveable { mutableStateOf(false) }

    val both = read?.both
    val untried = both != null && both.proof !in proven
    PushedScreen(
        stringResource(R.string.cpap_title), onBack = { navigator.back() }, subtitle = nightName(evening), actions = { if (untried) TestingSeal() }, gap = 0.dp,
    ) {
        if (read != null && both == null) card("gone") { Footnote(stringResource(R.string.cpap_gone)) }
        if (both == null) return@PushedScreen
        val night = both.night
        // The clock of where the person slept, as on the page of that sleep.
        val zone = both.sleep?.session?.tz?.let { ZoneOffset.ofTotalSeconds(it) } ?: here
        card("hero") { Hero(both, zone) }
        card("hours") {
            DetailCard {
                Heading(stringResource(R.string.cpap_hour_by_hour))
                CpapHours(both, zone)
            }
        }
        if (night.events.isNotEmpty()) card("kinds") { Kinds(night.events) }
        numbers(both, zone)
        night.score?.let { score -> card("score") { Score(night, score) } }
        both.day?.takeUnless { both.sleep?.session?.nap == true }?.let { day ->
            card("sleep") {
                RowGroup {
                    row {
                        NavRow(stringResource(R.string.rec_see_sleep), icon = R.drawable.ic_bedtime, iconContainer = Omb.colors.sleepContainer, iconContent = Omb.colors.onSleepContainer) {
                            // Whichever day its route names, a sleep page just below is the one this was opened from, and is still on this night.
                            navigator.turnTo(Route.Sleep(day)) { it is Route.Sleep }
                        }
                    }
                }
            }
        }
        if (night.events.isNotEmpty()) each(both, zone, eachOpen) { eachOpen = !eachOpen }
        card("notes") {
            Explain(
                *listOfNotNull(R.string.cpap_note_doctor, unseenNote(both.proof).takeIf { untried }).map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works),
            )
        }
    }
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = Omb.colors.text)

/** The events an hour and the use or, when myAir gave no events an hour, the use alone. */
@Composable
private fun Hero(both: CpapWithSleep, zone: ZoneId) {
    val on = Omb.colors.onSleepContainer
    val index = both.night.ahi?.let { stringResource(R.string.cpap_events_hour) to oneDecimal(it) }
    val use = both.night.usageMinutes?.let { stringResource(R.string.cpap_use) to hm(it) }
    val mask = both.mask.text(zone)?.let { stringResource(R.string.cpap_mask) to it }
    val lead = index ?: use
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(Omb.colors.sleepContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (lead != null) Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(lead.first, style = Omb.text.chip, color = on)
            // As close together as the figures of a time are, a comma would lie under both its neighbours.
            Text(lead.second, style = Omb.text.figureHero.copy(lineHeight = 50.sp, letterSpacing = if (index == null) (-0.05).em else 0.em), color = on)
        }
        if (index == null) Text(stringResource(R.string.cpap_no_index), style = Omb.text.body, color = on)
        val rest = listOfNotNull(use, mask).filter { it != lead }
        if (rest.isNotEmpty()) HeroStats(on, *rest.toTypedArray())
    }
}

/** What each kind of these [events] is, and how many there were. */
@Composable
private fun Kinds(events: List<BreathingEvent>) = DetailCard {
    Heading(stringResource(R.string.cpap_kinds))
    events.groupBy { it.name }.values.sortedBy { it.first().kind }.forEach { same ->
        TextWithSide(
            Modifier.fillMaxWidth().saidAsOne(),
            side = { Text(counted(R.plurals.alerts_rules_times, same.size), style = Omb.text.figureS, color = Omb.colors.text) },
        ) {
            Column {
                Text(same.first().title(), style = Omb.text.rowTitle, color = Omb.colors.text)
                Text(stringResource(same.first().kind.meaning), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
        }
    }
}

/** What else myAir says of the night, and when the mask went on and came off. Only what it gave. */
private fun LazyListScope.numbers(both: CpapWithSleep, zone: ZoneId) {
    val night = both.night
    // Without myAir's own count, that of the times listed right under it.
    val times = night.maskTimes ?: both.mask.size.takeIf { it > 0 }
    if (night.apneas == null && night.hypopneas == null && night.apneaSeconds == null && night.leak == null && times == null) return
    card("numbers") {
        DetailCard {
            Heading(stringResource(R.string.cpap_numbers))
            night.apneas?.let { Figure(stringResource(R.string.cpap_apneas_hour), oneDecimal(it)) }
            night.hypopneas?.let { Figure(stringResource(R.string.cpap_hypopneas_hour), oneDecimal(it)) }
            night.apneaSeconds?.let { Figure(stringResource(R.string.cpap_apnea_time), secondsText(it)) }
            night.leak?.let { Figure(stringResource(R.string.cpap_leak), stringResource(R.string.cpap_leak_rate, oneDecimal(it))) }
            if (times != null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Figure(stringResource(R.string.cpap_mask_times), counted(R.plurals.alerts_rules_times, times))
                both.mask.forEach { Text(it.text(zone), style = Omb.text.rowSub, color = Omb.colors.textSecondary) }
            }
        }
    }
}

@Composable
private fun Figure(name: String, value: String) = BothEnds(
    Modifier.saidAsOne(),
    start = { Text(name, style = Omb.text.rowTitle, color = Omb.colors.text) },
    end = { Text(value, style = Omb.text.figureS, color = Omb.colors.text) },
)

/** The [score] that myAir gives the night, of 100, and the parts that it adds up, each of its own maximum. */
@Composable
private fun Score(night: CpapNight, score: Int) = DetailCard {
    Heading(stringResource(R.string.cpap_score))
    Text(stringResource(R.string.trends_goal_count, score, 100), style = Omb.text.figureL, color = Omb.colors.text)
    listOf(
        Triple(R.string.cpap_use, night.usageScore, 70), Triple(R.string.cpap_score_leak, night.leakScore, 20),
        Triple(R.string.cpap_events_hour, night.ahiScore, 5), Triple(R.string.cpap_score_mask, night.maskScore, 5),
    ).forEach { (name, points, most) ->
        if (points != null) Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BothEnds(
                start = { Text(stringResource(name), style = Omb.text.rowTitle, color = Omb.colors.text) },
                end = { Text(stringResource(R.string.cpap_points, points, most), style = noteStyle(), color = Omb.colors.textSecondary) },
            )
            Track(points / most.toFloat(), Omb.colors.textSecondary.copy(alpha = 0.12f), Omb.colors.sleep, 10.dp)
        }
    }
    Text(stringResource(R.string.cpap_score_sub), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

/** Every event in order, under a row that opens them; those that nobody knows the hour of come last. */
private fun LazyListScope.each(both: CpapWithSleep, zone: ZoneId, open: Boolean, onToggle: () -> Unit) {
    val events = both.events + both.night.events.filter { it.time == null }
    card("each") {
        FoldGroup(stringResource(R.string.cpap_each), counted(R.plurals.cpap_events, events.size), R.drawable.ic_schedule, open, onToggle) {}
    }
    if (open) rowItems(events.withIndex().toList(), key = { "event-${it.index}" }, gap = CARD_GAP) { (_, event) ->
        ListRow(event.title(), event.facts(both.stages, zone))
    }
}
