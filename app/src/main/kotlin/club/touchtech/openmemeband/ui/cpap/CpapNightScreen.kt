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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import kotlin.math.roundToInt
import club.touchtech.openmemeband.ui.trends.lengthOf
import club.touchtech.openmemeband.protocol.cpap.Spread
import club.touchtech.openmemeband.protocol.cpap.CpapMinute
import club.touchtech.openmemeband.protocol.airsense.TherapyMode
import club.touchtech.openmemeband.protocol.airsense.MaskKind
import club.touchtech.openmemeband.protocol.airsense.AirSenseSettings
import club.touchtech.openmemeband.health.CpapWithSleep
import club.touchtech.openmemeband.health.PausePulse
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
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** What the page shows: [both] is null when the night isn't on the phone. */
private class Read(val both: CpapWithSleep?, val minutes: List<CpapMinute> = emptyList(), val settings: AirSenseSettings? = null, val pulses: Map<BreathingEvent, PausePulse> = emptyMap())

/** One night of the CPAP, by the [evening] it began. */
@Composable
internal fun CpapNightScreen(evening: LocalDate, vm: CpapViewModel = viewModel()) {
    val navigator = nav
    val here = currentZone()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val changes by vm.changes.collectAsStateWithLifecycle()
    val recorded by vm.recorded.collectAsStateWithLifecycle()
    val read by produceState<Read?>(null, evening, here, changes, recorded) { value = vm.night(evening, here).let { Read(it, if (it?.detail == null) emptyList() else vm.minutes(it), if (it?.detail == null) null else vm.settings(it), if (it == null) emptyMap() else vm.pulses(it)) } }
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
        val minutes = read?.minutes.orEmpty()
        val settings = read?.settings
        if (minutes.isNotEmpty()) card("minutes") {
            DetailCard {
                Heading(stringResource(R.string.cpap_by_minute))
                CpapMinutes(both, minutes, settings, zone)
            }
        }
        if (night.events.isNotEmpty()) card("kinds") { Kinds(night.events) }
        numbers(both, settings, zone)
        settings?.let { card("settings") { Settings(it) } }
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
        if (night.events.isNotEmpty()) each(both, zone, read?.pulses.orEmpty(), eachOpen) { eachOpen = !eachOpen }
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
    val use = both.useText()
    val mask = both.mask.text(zone)?.let { stringResource(R.string.cpap_mask) to it }
    val lead = index ?: use
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(Omb.colors.sleepContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (lead != null) Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(lead.first, style = Omb.text.chip, color = on)
            // As close together as the figures of a time are, a comma would lie under both its neighbours.
            Text(lead.second, style = Omb.text.figureHero, color = on)
        }
        if (index == null) Text(stringResource(R.string.cpap_no_index), style = Omb.text.body, color = on)
        val rest = listOfNotNull(use, mask).filter { it != lead }
        if (rest.isNotEmpty()) HeroStats(on, *rest.toTypedArray())
        Elsewhere(both, on)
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

/**
 * What else is said of the night, and when the mask went on and came off. Only what was given: myAir tells less than the CPAP itself, whose
 * measures take the place of myAir's of the same thing.
 */
private fun LazyListScope.numbers(both: CpapWithSleep, settings: AirSenseSettings?, zone: ZoneId) {
    val night = both.night
    val detail = both.detail
    // Without myAir's own count, that of the times listed right under it.
    val times = night.maskTimes ?: night.mask.size.takeIf { it > 0 }
    val spreads = listOfNotNull(detail?.inspiratory, detail?.expiratory, detail?.leak, detail?.breaths, detail?.volume, detail?.obstructive, detail?.central, detail?.unclassified)
    if (night.apneas == null && night.hypopneas == null && night.apneaSeconds == null && night.leak == null && times == null && spreads.isEmpty()) return
    card("numbers") {
        DetailCard {
            Heading(stringResource(R.string.cpap_numbers))
            night.apneas?.let { Figure(stringResource(R.string.cpap_apneas_hour), oneDecimal(it)) }
            detail?.obstructive?.let { Figure(stringResource(R.string.cpap_obstructive_hour), oneDecimal(it)) }
            detail?.central?.let { Figure(stringResource(R.string.cpap_central_hour), oneDecimal(it)) }
            detail?.unclassified?.takeIf { it > 0 }?.let { Figure(stringResource(R.string.cpap_unclassified_hour), oneDecimal(it)) }
            night.hypopneas?.let { Figure(stringResource(R.string.cpap_hypopneas_hour), oneDecimal(it)) }
            night.apneaSeconds?.let { Figure(stringResource(R.string.cpap_apnea_time), secondsText(it)) }
            detail?.cheyneStokes?.takeIf { it >= 1 }?.let { Figure(stringResource(R.string.cpap_cheyne), lengthOf(it.roundToInt())) }
            detail?.inspiratory?.let { Measure(R.string.cpap_pressure_in, it, R.string.cpap_pressure_value, byMost = true) }
            detail?.expiratory?.let { Measure(R.string.cpap_pressure_out, it, R.string.cpap_pressure_value, byMost = true) }
            val leak = detail?.leak?.takeIf { it.most != null }
            if (leak != null) {
                Measure(R.string.cpap_leak_95, leak, R.string.cpap_air_value, byMost = true, named = true)
                val limit = leakLimit(settings)
                if (limit != null && leak.most!! >= limit) Text(stringResource(R.string.cpap_large_leak), style = Omb.text.rowSub, color = Omb.colors.text)
            } else {
                night.leak?.let { Figure(stringResource(R.string.cpap_leak), stringResource(R.string.cpap_leak_rate, oneDecimal(it))) }
            }
            detail?.breaths?.let { Measure(R.string.cpap_breaths_median, it, R.string.cpap_breaths_value, byMost = false) }
            detail?.volume?.let { Measure(R.string.cpap_volume_median, it, R.string.cpap_litres, byMost = false) }
            if (times != null) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Figure(stringResource(R.string.cpap_mask_times), counted(R.plurals.alerts_rules_times, times))
                night.mask.forEach { Text(it.text(zone), style = Omb.text.rowSub, color = Omb.colors.textSecondary) }
            }
        }
    }
}

/**
 * A measure of the night: the value under which 95% of it stayed or, [byMost] being false, half of it, with the others beside. [named] says that the
 * name already tells which part of the night the value is of.
 */
@Composable
private fun Measure(name: Int, spread: Spread, unit: Int, byMost: Boolean, named: Boolean = false) {
    val value = (if (byMost) spread.most else spread.median) ?: return
    val other = if (byMost) spread.median else spread.most
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Figure(stringResource(name), stringResource(unit, oneDecimal(value)))
        val top = spread.top
        if (other != null && top != null) Text(
            stringResource(if (named) R.string.cpap_half else if (byMost) R.string.cpap_95_half else R.string.cpap_spread, stringResource(unit, oneDecimal(other)), stringResource(unit, oneDecimal(top))),
            style = Omb.text.rowSub, color = Omb.colors.textSecondary,
        )
    }
}

/** How the CPAP was set when the night ended, in the words of ResMed's guide. */
@Composable
private fun Settings(set: AirSenseSettings) = DetailCard {
    Heading(stringResource(R.string.cpap_settings))
    @Composable
    fun pressure(name: Int, value: Double?) = value?.let { Figure(stringResource(name), stringResource(R.string.cpap_pressure_value, oneDecimal(it))) }
    set.mode?.let {
        val name = when (it) {
            TherapyMode.AUTOSET -> R.string.cpap_mode_autoset
            TherapyMode.AUTOSET_FOR_HER -> R.string.cpap_mode_her
            TherapyMode.CPAP -> R.string.cpap_mode_cpap
        }
        Figure(stringResource(R.string.cpap_mode), stringResource(name))
    }
    if (set.mode == TherapyMode.CPAP) pressure(R.string.cpap_set_pressure, set.least) else {
        pressure(R.string.cpap_set_min, set.least)
        pressure(R.string.cpap_set_max, set.greatest)
    }
    pressure(R.string.cpap_set_first, set.first)
    set.relief?.let { relief ->
        val value = if (relief == 0.0) stringResource(R.string.cpap_set_off) else stringResource(R.string.cpap_pressure_value, oneDecimal(relief))
        Figure(stringResource(R.string.cpap_set_relief), if (relief > 0 && set.reliefOnlyInRamp == true) stringResource(R.string.cpap_set_relief_ramp, value) else value)
    }
    when {
        set.rampByItself == true -> Figure(stringResource(R.string.cpap_set_ramp), stringResource(R.string.cpap_set_auto))
        set.ramp == 0 -> Figure(stringResource(R.string.cpap_set_ramp), stringResource(R.string.cpap_set_off))
        set.ramp != null -> Figure(stringResource(R.string.cpap_set_ramp), stringResource(R.string.cpap_set_min_value, set.ramp!!.toString()))
    }
    set.mask?.let {
        val name = when (it) {
            MaskKind.PILLOWS -> R.string.cpap_set_pillows
            MaskKind.FULL_FACE -> R.string.cpap_set_full
            MaskKind.NASAL -> R.string.cpap_set_nasal
            MaskKind.PEDIATRIC -> R.string.cpap_set_child
        }
        Figure(stringResource(R.string.cpap_set_mask), stringResource(name))
    }
    if (set.climateByItself == true) Figure(stringResource(R.string.cpap_set_climate), stringResource(R.string.cpap_set_auto))
    set.humidity?.let { Figure(stringResource(R.string.cpap_set_humidity), if (it == 0) stringResource(R.string.cpap_set_off) else it.toString()) }
    set.tube?.let { Figure(stringResource(R.string.cpap_set_tube), stringResource(R.string.cpap_set_degrees, oneDecimal(it))) }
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
                end = { Text(stringResource(R.string.cpap_points, points, most), style = Omb.text.note, color = Omb.colors.textSecondary) },
            )
            Track(points / most.toFloat(), Omb.colors.textSecondary.copy(alpha = 0.12f), Omb.colors.sleep, 10.dp)
        }
    }
    Text(stringResource(R.string.cpap_score_sub), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

/** Every event in order, under a row that opens them; those that nobody knows the hour of come last. */
private fun LazyListScope.each(both: CpapWithSleep, zone: ZoneId, pulses: Map<BreathingEvent, PausePulse>, open: Boolean, onToggle: () -> Unit) {
    val events = both.night.events.sortedWith(compareBy(nullsLast()) { it.time })
    card("each") {
        val count = counted(R.plurals.cpap_events, events.size)
        val says = if (pulses.isEmpty()) count else stringResource(R.string.cpap_pulse_with, count)
        FoldGroup(stringResource(R.string.cpap_each), says, R.drawable.ic_schedule, open, onToggle) {}
    }
    // What the traces are, and are not, is said before the first of them.
    if (open && pulses.isNotEmpty()) card("each-how") { Footnote(stringResource(R.string.cpap_pulse_how)) }
    if (open) rowItems(events.withIndex().toList(), key = { "event-${it.index}" }, gap = CARD_GAP) { (_, event) ->
        Column {
            ListRow(event.title(), event.facts(both.stages, zone))
            pulses[event]?.let { PauseTrace(it) }
        }
    }
}
