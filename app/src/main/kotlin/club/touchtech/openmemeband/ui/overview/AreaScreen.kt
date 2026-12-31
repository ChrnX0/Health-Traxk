package club.touchtech.openmemeband.ui.overview

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.HealthNumbers
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.NumberKind
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.ui.trends.leastToNotice
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.FigureText
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OnFirstLine
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithIcon
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.asNote
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.trends.TileTitle
import java.time.LocalDate

/** One part of the user's health in the last four weeks: what there is to say of it first, then each of its numbers day by day, with the way to the page that has all of it. */
@Composable
internal fun AreaScreen(area: HealthArea, model: OverviewViewModel = viewModel(), health: HealthViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    var report by rememberSaveable { mutableStateOf(false) }
    KeepOthersUpToDate(health)
    val open = { route: Route -> navigator.push(route) }
    PushedScreen(stringResource(area.title), onBack = { navigator.back() }, subtitle = stringResource(R.string.ov_period), gap = 0.dp) {
        val s = state
        if (s == null) {
            card("reading") { Reading() }
            return@PushedScreen
        }
        val view = s.overview.areas.first { it.area == area }
        urgent(view, s.history, onOpen = null)
        // What can't wait has its own banner.
        val rest = view.reasons.filter { it !is Reason.Now }
        if (view.state == AreaView.State.MISSING) {
            card("missing") { EmptyCard(stringResource(R.string.ov_state_missing), stringResource(area.bring)) }
        } else if (rest.isNotEmpty() || view.reasons.isEmpty()) {
            card("answer") { Answer(view, rest) }
        }
        view.numbers.forEach { number -> card("number-${number.kind.key}") { NumberCard(number, view, s.overview.today, s.vo2.takeIf { number.kind == HealthNumbers.VO2 }, open) } }
        others(view, open)
        lastRecords(view.old, open)
        lacking(view)
        meanings(view)
        links(view, open)
        if (view.hasAny) card("report") { PillButton(stringResource(R.string.bp_report), { report = true }, Modifier.fillMaxWidth(), style = PillStyle.TONAL, icon = R.drawable.ic_ios_share) }
        card("how") { How(view) }
    }
    if (report) state?.let { OverviewReportSheet(it, health, area) { report = false } }
}

// ---------------------------------------------------------------- What there is to say

/** How the area is in a word, and why: each of the [reasons] with all that is known of it. */
@Composable
private fun Answer(view: AreaView, reasons: List<Reason>) {
    val c = Omb.colors
    SettingsCard(null) {
        // The word would be that of the banner over it.
        if (reasons.size == view.reasons.size) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OnFirstLine(Omb.text.cardTitle) { StateMark(view.state) }
                WholeText(stringResource(view.state.word), Omb.text.cardTitle, c.text, Modifier.semantics { heading() })
            }
        }
        reasons.forEachIndexed { i, reason ->
            when (reason) {
                is Reason.Now -> Unit
                is Reason.Limit -> {
                    // Each has several lines of its own.
                    if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.surface))
                    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Alone, it is what the card has just said of the area.
                        val said = view.reasons.size == 1 && stringResource(reason.standing.verdict) == stringResource(view.state.word)
                        StandingFigure(reason.standing, withVerdict = !said)
                        standingNote(reason.standing)?.let { BodyNote(it) }
                    }
                }
                is Reason.Changed -> TextWithIcon(reason.change.kind.icon, reason.change.kind.ink(), changeText(reason.change), Omb.text.rowTitle, c.text)
            }
        }
        closing(view)?.let { BodyNote(it) }
    }
}

/** What there is to say of the four weeks before where no number changed. */
@Composable
internal fun closing(view: AreaView): String? = when {
    view.reasons.any { it is Reason.Changed || it is Reason.Now } -> null
    // A limit that nobody can tell of yet has just said how much is missing.
    view.state == AreaView.State.LEARNING -> if (view.reasons.isEmpty()) stringResource(R.string.ov_said_learning) else null
    view.numbers.any { it.change != null } -> stringResource(R.string.ov_said_steady)
    view.numbers.any { it.kind.compared != NumberKind.Compared.OWN } -> stringResource(R.string.traxk_sleep_cmp_need_more, counted(R.plurals.count_days, DayNumbers.MIN_DAYS))
    else -> null
}

// ---------------------------------------------------------------- Its numbers

/** One number: what it is, of what and by whom, its days one by one, and how they lie beside those before them. [rating] is how a VO₂ max stands. */
@Composable
private fun NumberCard(number: NumberView, view: AreaView, today: Long, rating: Vo2Rating?, onOpen: (Route) -> Unit) {
    val c = Omb.colors
    val kind = number.kind
    val ink = kind.ink()
    val page = number.page()
    val period = view.period(kind)
    val plot = remember(number, view, today) { view.plot(number, today) }
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(c.surfaceContainer)
            .then(if (page != null) Modifier.clickable { onOpen(page) } else Modifier.saidAsOne()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TileTitle(kind.icon, numberName(kind), ink, c.text, opens = page != null)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            FigureText(number.figure(), Omb.text.figureL, c.text, told = true)
            WholeText(number.origin(period), Omb.text.meta, c.textSecondary)
            rating?.let { WholeText(ratingText(it), Omb.text.rowSub, c.text) }
        }
        if (plot.days.size > 1) {
            DayStrip(
                plot, kind, ink, numberName(kind),
                tip = { day, value ->
                    val says = stringResource(R.string.today_sub, dayName(LocalDate.ofEpochDay(day)), ofDay(kind, value, number.source))
                    // The arrow says that a tap on it opens the day.
                    if (page == null) says else "$says ›"
                },
                onOpen = if (page == null) null else ({ day -> onOpen(number.page(LocalDate.ofEpochDay(day)) ?: page) }),
            )
            plot.limit?.let { WholeLines(limitText(kind, it), Omb.text.rowSub, c.textSecondary) }
        }
        val said = beside(number, view)
        if (said.isNotEmpty()) {
            val changed = number.change?.told == true
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (changed) OnFirstLine(Omb.text.rowSub) { StateMark(AreaView.State.CHANGED, size = 18.dp) }
                WholeLines(said.asNote(), Omb.text.rowSub, if (changed) c.text else c.textSecondary)
            }
        }
    }
}

/** What there is to say of a [number] beside the four weeks before, in sentences. */
@Composable
internal fun beside(number: NumberView, view: AreaView): List<String> {
    val change = number.change
    return when {
        change != null -> changeSentences(change)
        // Where none can be held against the weeks before, the answer has said it for all.
        number.kind.compared != NumberKind.Compared.OWN && view.numbers.any { it.change != null } -> listOf(stringResource(R.string.ov_few))
        else -> emptyList()
    }
}

/** The days that the average of a pressure is of, as its page has them. Null of any other [kind]. */
internal fun AreaView.period(kind: NumberKind): HomePressure.Period? =
    if (kind != HealthNumbers.SYSTOLIC && kind != HealthNumbers.DIASTOLIC) null
    else reasons.firstNotNullOfOrNull { ((it as? Reason.Limit)?.standing as? Standing.Pressure)?.period }

/** What the drawing of a [number] of this area is made of. */
internal fun AreaView.plot(number: NumberView, today: Long): DayPlot =
    DayPlot.of(number, today, limit(number.kind), period(number.kind)?.let { it.from.toEpochDay()..it.to.toEpochDay() })

/** The same numbers by whoever else measured them. */
private fun LazyListScope.others(view: AreaView, onOpen: (Route) -> Unit) {
    val others = view.numbers.flatMap { it.others }
    if (others.isEmpty()) return
    card("others-title") { SectionTitle(stringResource(R.string.ov_others)) }
    rowItems(others, key = { "other-${it.kind.key}-${it.source}" }, gap = CARD_GAP) { other ->
        FigureRow(numberName(other.kind), other.origin(), other.figure(), onClick = other.page()?.let { { onOpen(it) } })
    }
}

/** What was measured before these weeks, or only today. */
private fun LazyListScope.lastRecords(old: List<Known>, onOpen: (Route) -> Unit) {
    if (old.isEmpty()) return
    card("old-title") { SectionTitle(stringResource(R.string.ov_old)) }
    rowItems(old, key = { "old-${it.kind.key}" }, gap = CARD_GAP) { known ->
        FigureRow(numberName(known.kind), known.origin(), known.told().figure, onClick = known.page()?.let { { onOpen(it) } })
    }
}

/** What else has its place here and nobody ever told. */
private fun LazyListScope.lacking(view: AreaView) {
    val there = view.numbers.map { it.kind } + view.old.map { it.kind }
    // Where only the days are counted that had one, such as a warning, none is good news.
    val lacking = HealthNumbers.ALL.filter { kind -> kind.area == view.area && kind.told != NumberKind.Told.DAYS && there.none { it.key == kind.key } }
    if (lacking.isEmpty()) return
    card("lacking") {
        SettingsCard(stringResource(R.string.ov_lacking)) {
            val names = lacking.map { numberName(it, inside = true) }
            BodyNote("${listed(names).firstInText()}. ${stringResource(R.string.ov_lacking_sub)}")
        }
    }
}

// ---------------------------------------------------------------- What the numbers are

/** What each number of the page is, for somebody who never heard of it: folded, so it is there only for who asks. */
private fun LazyListScope.meanings(view: AreaView) {
    val notes = (view.numbers.map { it.kind.key } + view.old.map { it.kind.key }).distinct().mapNotNull(::meaning)
    if (notes.isEmpty()) return
    card("meanings") { Explain(*notes.map { it.words() }.toTypedArray(), modifier = Modifier.onPage(), label = stringResource(R.string.ux_numbers_what)) }
}

/** A home test is told in the words of its own page, after its name. */
private fun meaning(key: String): Source? = when (key) {
    "walk6" -> Source(R.string.walk6_how_what, of = R.string.walk6_title)
    "balance_open", "balance_closed" -> Source(R.string.balance_how_what, of = R.string.balance_title)
    "chair5" -> Source(R.string.chair_how_what, of = R.string.chair_title)
    "stand_rise" -> Source(R.string.stand_how_what, of = R.string.stand_title)
    else -> about(key)?.let { Source(it) }
}

// ---------------------------------------------------------------- Where to go on

private fun LazyListScope.links(view: AreaView, onOpen: (Route) -> Unit) {
    val links = linksOf(view.area, view.numbers.mapNotNullTo(HashSet()) { it.page() })
    // Two apps side by side, hour by hour, there are only of these.
    val twice = view.numbers.any { it.kind.key in SIDE_BY_SIDE && it.others.isNotEmpty() }
    if (links.isEmpty() && !twice) return
    card("links-title") { SectionTitle(stringResource(R.string.ov_more)) }
    card("links") {
        RowGroup {
            links.forEach { link -> row { NavRow(stringResource(link.title), icon = link.icon) { onOpen(link.route) } } }
            if (twice) {
                row {
                    NavRow(stringResource(R.string.traxk_sources_title), stringResource(R.string.traxk_sources_sub), R.drawable.ic_tune) {
                        onOpen(Route.SettingsSub(SettingsPage.COMPARE_SOURCES))
                    }
                }
            }
        }
    }
}

private val SIDE_BY_SIDE = setOf("steps", "heart_rate")

@Composable
private fun How(view: AreaView) {
    val notes = listOf(
        stringResource(R.string.ov_how_drawing), stringResource(R.string.ov_how_mean),
        stringResource(R.string.ov_how_change, counted(R.plurals.count_days, DayNumbers.MIN_DAYS)), stringResource(R.string.traxk_exp_how_sure),
        leastToNotice(),
    ) + sources(view.area).map { it.words() } + stringResource(R.string.ov_how_doctor)
    Explain(*notes.toTypedArray(), modifier = Modifier.onPage())
}

/** A sentence on where what is said of an area comes from, or on what its numbers can't tell. One that doesn't name what it is about has that in [of]. */
internal class Source(@param:StringRes val text: Int, @param:StringRes val of: Int? = null)

@Composable
internal fun Source.words(): String = stringResource(text).let { if (of == null) it else stringResource(R.string.control_value, stringResource(of), it.insideText()) }

internal fun sources(area: HealthArea): List<Source> = when (area) {
    HealthArea.SLEEP -> listOf(Source(R.string.ov_how_sleep), Source(R.string.stage_how_limits), Source(R.string.traxk_exp_how_stages), Source(R.string.traxk_sleep_cmp_how_off))
    HealthArea.HEART -> listOf(Source(R.string.ov_how_resting), Source(R.string.info_hrv_what), Source(R.string.info_hrv_how), Source(R.string.low_how_limits, of = R.string.low_title))
    HealthArea.PRESSURE -> listOf(Source(R.string.bp_calc_limit), Source(R.string.bp_calc_out), Source(R.string.bp_calc_wrist))
    HealthArea.BREATHING -> listOf(Source(R.string.ov_how_oxygen), Source(R.string.ov_how_cpap), Source(R.string.cpap_note_mean), Source(R.string.cpap_note_doctor))
    HealthArea.MOVEMENT -> listOf(Source(R.string.active_how_who), Source(R.string.active_how_band), Source(R.string.active_how_strength), Source(R.string.ov_how_unworn))
    HealthArea.FITNESS -> listOf(Source(R.string.effort_how_points, of = R.string.effort_title), Source(R.string.ov_how_vo2), Source(R.string.vo2_how_band), Source(R.string.vo2_how_vary))
    HealthArea.BODY -> listOf(Source(R.string.wt_calc_water), Source(R.string.wt_calc_fat))
    HealthArea.RECOVERY -> listOf(Source(R.string.info_readiness_what, of = R.string.readiness_title), Source(R.string.info_readiness_how), Source(R.string.ov_how_night))
    HealthArea.METABOLISM -> listOf(Source(R.string.ov_how_fever), Source(R.string.ov_how_glucose))
    HealthArea.FOOD, HealthArea.MIND -> emptyList()
}
