package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.MyAirTrouble
import club.touchtech.openmemeband.protocol.cpap.CpapSummary
import club.touchtech.openmemeband.protocol.cpap.eventsAnHour
import club.touchtech.openmemeband.ui.band.CollectBandMessages
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.control.momentText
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

/** The account that the nights of the CPAP come from, and those nights. */
@Composable
internal fun CpapScreen(vm: CpapViewModel = viewModel()) {
    val navigator = nav
    val state by vm.state.collectAsStateWithLifecycle()
    val read by vm.nights.collectAsStateWithLifecycle()
    val proven by vm.proven.collectAsStateWithLifecycle()
    val signIn = retain { MyAirSignIn(vm) }
    var erasing by rememberSaveable { mutableStateOf(false) }
    val zone = currentZone()
    val now = rememberMillis(60_000L)
    CollectBandMessages(vm.messages)

    val nights = read.orEmpty()
    val none = read?.isEmpty() == true
    val lastNight = MyAirSyncer.lastNight(Instant.ofEpochMilli(now).atZone(zone))
    val months = remember(read) { nights.groupBy { YearMonth.from(it.evening.plusDays(1)) } }

    PushedScreen(stringResource(R.string.cpap_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }, gap = 0.dp) {
        state.trouble?.let { trouble -> card("trouble") { TroubleBanner(trouble, state, signIn, onRetry = { vm.readNow() }) } }
        if (none && state.running && state.trouble == null) {
            card("reading") { StatusBanner(Tone.INFO, Indicator.SPINNER, stringResource(R.string.cpap_reading), null, null, {}) }
        }
        nights.firstOrNull()?.let { newest ->
            // Only what was read once that night was over tells that myAir doesn't have it.
            val looked = state.readAt?.let { MyAirSyncer.lastNight(Instant.ofEpochSecond(it).atZone(zone)) == lastNight } == true
            if (looked && !state.running && state.trouble == null && newest.evening < lastNight) card("late") { Late(state.machine?.sent) }
            card("newest") { Newest(newest) { navigator.push(Route.CpapNight(newest.evening)) } }
            val ending = maxOf(lastNight, newest.evening)
            val recent = nights.filter { it.evening > ending.minusDays(LAST_NIGHTS.toLong()) }
            if (recent.isNotEmpty()) card("recent") { LastNights(recent, ending) }
        }
        if (state.signedIn) {
            if (none && !state.running && state.readAt != null) card("none") { Footnote(stringResource(R.string.cpap_none)) }
            card("account") { Account(state, onRead = { vm.readNow() }, onSignOut = { vm.signOut() }) }
        } else {
            if (none) card("intro") { Text(stringResource(R.string.cpap_intro), Modifier.padding(horizontal = 4.dp), style = Omb.text.body, color = Omb.colors.text) }
            card("risk") { StatusBanner(Tone.WARN, Indicator.DOT, stringResource(R.string.cpap_risk), stringResource(R.string.cpap_risk_sub), null, {}) }
            card("sign-in") { PillButton(stringResource(R.string.cpap_sign_in), { signIn.open() }, Modifier.fillMaxWidth(), large = true) }
            if (nights.isNotEmpty()) {
                card("erase") {
                    PillButton(stringResource(R.string.cpap_erase), { erasing = true }, Modifier.fillMaxWidth(), PillStyle.TEXT, large = true, content = Omb.colors.onRoseContainer)
                }
            }
        }
        card("notes") {
            val notes = listOfNotNull(
                R.string.cpap_note_password, R.string.cpap_note_reads, R.string.cpap_note_kept, R.string.cpap_note_mean.takeIf { nights.isNotEmpty() },
                R.string.cpap_note_unseen.takeIf { !proven }, R.string.cpap_note_doctor,
            )
            Explain(*notes.map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works))
        }
        everyNight(months) { navigator.push(Route.CpapNight(it.evening)) }
    }

    if (signIn.step != null) MyAirSheet(signIn)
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

/** Last, as after years of them nobody would get to what comes after. */
private fun LazyListScope.everyNight(months: Map<YearMonth, List<CpapSummary>>, onOpen: (CpapSummary) -> Unit) {
    if (months.isNotEmpty()) card("nights") { SectionTitle(stringResource(R.string.cpap_nights)) }
    months.forEach { (month, nights) ->
        if (months.size > 1) card("$month") { SectionTitle(monthName(month.atDay(1)).replaceFirstChar(Char::titlecase)) }
        rowItems(nights, key = { "night-${it.evening}" }, gap = CARD_GAP) { night -> NightRow(night) { onOpen(night) } }
    }
}

/** What stands in the way, with the one thing here that can move it on. */
@Composable
private fun TroubleBanner(trouble: MyAirTrouble, state: MyAirSyncer.State, signIn: MyAirSignIn, onRetry: () -> Unit) {
    val why = trouble.why(state.until)
    val (action, act) = when {
        state.running -> null to {}
        trouble == MyAirTrouble.CODE -> stringResource(R.string.cpap_get_code) to { signIn.openForCode() }
        trouble.stops -> stringResource(R.string.cpap_enter_again) to { signIn.open(state.email) }
        else -> stringResource(R.string.band_retry) to onRetry
    }
    StatusBanner(
        Tone.WARN, if (state.running) Indicator.SPINNER else Indicator.DOT, stringResource(trouble.title),
        if (trouble.stops) why else stringResource(R.string.cpap_by_itself, why), action, act, under = true,
    )
}

/** The CPAP sends a night some time after the mask comes off; [sent] is when it last did, Unix seconds. */
@Composable
private fun Late(sent: Long?) {
    val why = if (sent == null) stringResource(R.string.cpap_late_sub) else stringResource(R.string.cpap_late_sent, momentText(sent * 1000))
    StatusBanner(Tone.INFO, Indicator.DOT, stringResource(R.string.cpap_late), why, null, {})
}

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

/** The [nights] of the last thirty, up to the one that began on the evening [ending]: how much of each the CPAP was used for. */
@Composable
private fun LastNights(nights: List<CpapSummary>, ending: LocalDate) = Card {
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
            val said = if (evening in of) of[evening]?.usageMinutes?.let { hm(it) } ?: unread else none
            stringResource(R.string.today_sub, date.format(evening.plusDays(1)), said)
        }
    }
    LabelsAlong(listOf(evenings.first(), evenings.last()).map { date.format(it.plusDays(1)) }, Omb.text.meta, c.textSecondary)
}

@Composable
private fun Account(state: MyAirSyncer.State, onRead: () -> Unit, onSignOut: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    SectionTitle(stringResource(R.string.cpap_account))
    RowGroup {
        row {
            val read = if (state.running) stringResource(R.string.cpap_reading_now) else state.readAt?.let { stringResource(R.string.cpap_read_at, momentText(it * 1000)) }
            ListRow(state.email ?: stringResource(R.string.cpap_account), read)
        }
        state.machine?.let { machine ->
            row { ListRow(machine.name ?: stringResource(R.string.cpap_machine), machine.sent?.let { stringResource(R.string.cpap_sent_at, momentText(it * 1000)) }) }
        }
    }
    // Asking the same again gets nowhere until the person has done what the banner says.
    if (state.trouble?.stops != true) {
        PillButton(stringResource(R.string.cpap_read_now), onRead, Modifier.fillMaxWidth(), PillStyle.OUTLINED, enabled = !state.running, icon = R.drawable.ic_sync)
    }
    PillButton(stringResource(R.string.cpap_sign_out), onSignOut, Modifier.fillMaxWidth(), PillStyle.TEXT)
    Footnote(stringResource(R.string.cpap_sign_out_sub))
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
        trailing = { Icon(painterResource(R.drawable.ic_chevron_right), null, tint = Omb.colors.textSecondary) },
    )
}
