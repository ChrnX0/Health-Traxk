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
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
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
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.cpapProofs
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.cpap.eventsAnHour
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.recordings.nightName
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.HeroStats
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.trends.DayBars
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.uiLocale
import club.touchtech.openmemeband.ui.workouts.Card
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** How many nights the page sums up. */
private const val LAST_NIGHTS = 30

/** A night of use that fills the chart, when none was longer. */
private const val FULL_NIGHT_MIN = 8 * 60

/** The nights of the CPAP, and what they come from: the machine itself, the account that it sends them to, or both. */
@Composable
internal fun CpapScreen(vm: CpapViewModel = viewModel()) {
    val navigator = nav
    val state by vm.state.collectAsStateWithLifecycle()
    val machine by vm.machine.state.collectAsStateWithLifecycle()
    val read by vm.nights.collectAsStateWithLifecycle()
    val deleted by vm.deleted.collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val signIn = retain { MyAirSignIn(vm) }
    val pairing = retain { MachinePairing(vm.machine) }
    var erasing by rememberSaveable { mutableStateOf(false) }
    var forgetting by rememberSaveable { mutableStateOf(false) }
    val zone = currentZone()
    val now = rememberMillis(60_000L)
    CollectBandMessages(vm.messages)

    val nights = read.orEmpty()
    val none = read?.isEmpty() == true
    val nightOf = { at: Instant -> MyAirSyncer.lastNight(at.atZone(zone)) }
    val lastNight = nightOf(Instant.ofEpochMilli(now))
    val months = remember(read) { nights.groupBy { YearMonth.from(it.evening.plusDays(1)) } }
    val off = !machine.paired && !state.signedIn
    val unproven = cpapProofs(machine.paired, state.signedIn) - proven

    PushedScreen(stringResource(R.string.cpap_title), onBack = { navigator.back() }, actions = { if (unproven.isNotEmpty()) TestingSeal() }, gap = 0.dp) {
        val newest = nights.firstOrNull()?.evening
        if (newest != null) card("newest") { Newest(nights.first()) { navigator.push(Route.CpapNight(newest)) } }
        if (none && (machine.readAt ?: state.readAt) != null) card("none") { NoNights(machine.readAt != null, deleted.isNotEmpty()) }
        if (!off) card("read") {
            val missing = lastNight.takeIf { newest != null && newest < it && it !in deleted }
            CpapReading(machine, state, missing, signIn, onPair = { pairing.open() }, onRead = { vm.readNow() })
        }
        if (newest != null) {
            val ending = maxOf(lastNight, newest)
            val recent = nights.filter { it.evening > ending.minusDays(LAST_NIGHTS.toLong()) }
            if (recent.isNotEmpty()) card("recent") {
                // Of one that it may not have written down yet it told nothing.
                val told = machine.readAt?.let { nightOf(Instant.ofEpochSecond(it)) }?.minusDays(if (machine.early) 1 else 0)
                LastNights(recent, ending) { evening -> evening !in deleted && told != null && evening <= told && machine.toldFrom?.let { evening >= it } == true }
            }
        }
        if (off && none) card("intro") { Text(stringResource(R.string.cpap_intro), Modifier.onPage(), style = Omb.text.body, color = Omb.colors.text) }
        if (machine.paired) card("machine") { Machine(machine) { forgetting = true } }
        if (state.signedIn) card("account") { Account(state, beside = machine.paired) { vm.signOut() } }
        if (!machine.paired) card("pair") { MachineOffer(main = off) { pairing.open() } }
        if (!state.signedIn) card("sign-in") { if (machine.paired) AccountToo { signIn.open() } else AccountOffer { signIn.open() } }
        if (off && newest != null) card("erase") { LineButton(stringResource(R.string.cpap_erase), { erasing = true }, Modifier.onPage(), erases = true) }
        card("notes") {
            val notes = listOfNotNull(
                R.string.airsense_note_key.takeIf { machine.paired || off }, R.string.cpap_note_password.takeIf { state.signedIn || off },
                if (machine.paired) R.string.airsense_note_reads else R.string.cpap_note_reads,
                R.string.cpap_note_kept, R.string.cpap_note_mean.takeIf { newest != null },
            ) + unproven.map { unseenNote(it) } + R.string.cpap_note_doctor
            Explain(*notes.map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works))
        }
        everyNight(months) { navigator.push(Route.CpapNight(it.evening)) }
    }

    if (pairing.open) MachinePairingSheet(pairing)
    if (signIn.step != null) MyAirSheet(signIn)
    if (forgetting) {
        ConfirmDialog(
            question = stringResource(R.string.airsense_forget_question),
            confirm = stringResource(R.string.omron_forget_do),
            onConfirm = {
                forgetting = false
                vm.forgetMachine()
            },
            onDismiss = { forgetting = false },
        )
    }
    if (erasing) {
        ConfirmDialog(
            question = stringResource(R.string.cpap_erase_question),
            confirm = stringResource(R.string.cpap_erase_do),
            onConfirm = {
                erasing = false
                vm.eraseNights()
            },
            onDismiss = { erasing = false },
        )
    }
}

/** Last, as after years of them nobody would get to what comes after. With more than one month their names are the titles. */
private fun LazyListScope.everyNight(months: Map<YearMonth, List<CpapSummary>>, onOpen: (CpapSummary) -> Unit) {
    months.forEach { (month, nights) ->
        card("$month") { SectionTitle(if (months.size > 1) monthName(month.atDay(1)) else stringResource(R.string.cpap_nights)) }
        rowItems(nights, key = { "night-${it.evening}" }, gap = CARD_GAP) { night -> NightRow(night) { onOpen(night) } }
    }
}

/** What was read to its end had no night. [own]: what was read is the CPAP itself. Of nights that the person [deleted] nobody says that there were none. */
@Composable
private fun NoNights(own: Boolean, deleted: Boolean) = EmptyCard(
    stringResource(R.string.cpap_none),
    if (deleted) null else stringResource(if (own) R.string.airsense_none_sub else R.string.cpap_none_sub),
    stringResource(if (own) R.string.airsense_none_next else R.string.cpap_none_next),
)

@Composable
private fun Newest(night: CpapSummary, onOpen: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(Omb.colors.sleepContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val on = Omb.colors.onSleepContainer
        Text(nightName(night.evening), Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = on)
        HeroStats(
            on,
            stringResource(R.string.cpap_use) to night.usageMinutes?.let { hm(it) },
            stringResource(R.string.cpap_events_hour) to night.ahi?.let { oneDecimal(it) },
        )
    }
    RowGroup {
        row {
            NavRow(
                stringResource(R.string.cpap_hour_by_hour), stringResource(R.string.cpap_hour_by_hour_sub), R.drawable.ic_air,
                iconContainer = Omb.colors.sleepContainer, iconContent = Omb.colors.onSleepContainer, onClick = onOpen,
            )
        }
    }
}

/**
 * The [nights] of the last thirty, up to the one that began on the evening [ending]: how much of each the CPAP was used for. Of the others, those that are
 * [known] are nights without it, as the CPAP itself told of them; of the rest nothing came, which can be for many reasons.
 */
@Composable
private fun LastNights(nights: List<CpapSummary>, ending: LocalDate, known: (LocalDate) -> Boolean) = Card {
    val c = Omb.colors
    val date = ShortDate.DAY.format(uiLocale())
    val evenings = (LAST_NIGHTS - 1L downTo 0L).map { ending.minusDays(it) }
    val of = nights.associateBy { it.evening }
    val used = nights.mapNotNull { it.usageMinutes }
    Text(stringResource(R.string.traxk_delete_range_30d), Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = c.text)
    HeroStats(
        c.text,
        stringResource(R.string.cpap_with) to nights.size.toString(),
        stringResource(R.string.cpap_use_mean) to if (used.isEmpty()) null else hm((used.sum() + used.size / 2) / used.size),
        stringResource(R.string.cpap_events_hour) to nights.eventsAnHour()?.let { oneDecimal(it) },
        container = c.surface,
    )
    val name = stringResource(R.string.cpap_use_chart)
    val unused = stringResource(R.string.cpap_unused)
    val none = stringResource(R.string.cpap_no_night)
    val unread = stringResource(R.string.no_data)
    val most = maxOf(FULL_NIGHT_MIN, used.maxOrNull() ?: 0).toFloat()
    Text(name, Modifier.padding(top = 6.dp), style = Omb.text.rowSub, color = c.textSecondary)
    DayBars(
        values = evenings.map { of[it]?.usageMinutes },
        name = name,
        height = 72.dp,
        gap = 2.dp,
        corner = 3.dp,
        scale = { it / most },
        color = { c.sleep },
        stub = c.sleep.copy(alpha = 0.18f),
    ) { i ->
        evenings.getOrNull(i)?.let { evening ->
            val said = if (evening in of) of[evening]?.usageMinutes?.let { hm(it) } ?: unread else if (known(evening)) unused else none
            stringResource(R.string.today_sub, date.format(evening.plusDays(1)), said)
        }
    }
    LabelsAlong(listOf(evenings.first(), evenings.last()).map { date.format(it.plusDays(1)) }, Omb.text.meta, c.textSecondary)
}

@Composable
private fun NightRow(night: CpapSummary, onClick: () -> Unit) {
    val use = night.usageMinutes?.let { hm(it) }
    val events = night.ahi?.let { oneDecimal(it) }
    val said = when {
        use != null && events != null -> stringResource(R.string.cpap_row, use, events)
        events != null -> stringResource(R.string.control_value, stringResource(R.string.cpap_events_hour), events)
        else -> use ?: stringResource(R.string.today_no_readings)
    }
    ListRow(
        nightName(night.evening), said, onClick = onClick,
        trailing = { Chevron() },
    )
}
