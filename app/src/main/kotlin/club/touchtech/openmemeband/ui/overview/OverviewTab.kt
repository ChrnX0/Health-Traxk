package club.touchtech.openmemeband.ui.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.Training.Vo2Rating
import club.touchtech.openmemeband.protocol.discovery.DayNumbers
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.overview.AreaView
import club.touchtech.openmemeband.protocol.overview.Change
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.overview.Overview
import club.touchtech.openmemeband.protocol.overview.Place
import club.touchtech.openmemeband.protocol.overview.Reason
import club.touchtech.openmemeband.protocol.overview.Standing
import club.touchtech.openmemeband.protocol.overview.Urgent
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.TabHeader
import club.touchtech.openmemeband.ui.components.TabScreen
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.OnFirstLine
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.settings.externalName
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.asNote
import club.touchtech.openmemeband.ui.today.insideText
import kotlinx.coroutines.delay

/** So many parts are named in the headline. More than these are counted. */
private const val NAMED = 3

/** What answers sooner is never told to be on its way: the note would be gone before it could be read. */
private const val SAY_SO_MS = 400L

/** Each of the numbers of other apps is at most this old when a page of the overview opens. */
private const val OTHERS_GAP_S = 5 * 60L

/** The user's health as a whole in the last four weeks, whoever measured it: what needs attention, what changed, and where they are of what is recommended to every adult. */
@Composable
fun OverviewTab(model: OverviewViewModel = viewModel(), health: HealthViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    var all by rememberSaveable { mutableStateOf(false) }
    KeepOthersUpToDate(health)
    val open = { area: HealthArea -> navigator.push(Route.HealthArea(area)) }
    TabScreen(gap = 0.dp) {
        item(key = "header") { TabHeader(stringResource(R.string.ov_title), stringResource(R.string.ov_period), subtitleIcon = null) }
        val s = state
        if (s == null) {
            item(key = "reading") { Reading() }
            return@TabScreen
        }
        val overview = s.overview
        val missing = overview.areas.filter { it.state == AreaView.State.MISSING }
        overview.areas.forEach { view -> urgent(view, s.history, open) }
        if (overview.headline == Overview.Headline.NOTHING) {
            card("empty") {
                if (missing.any { it.old.isNotEmpty() }) EmptyCard(stringResource(R.string.ov_state_missing), stringResource(R.string.ov_empty_old))
                else EmptyCard(stringResource(R.string.ov_empty_title), stringResource(R.string.ov_empty_body))
            }
        } else {
            card("hero") { Hero(overview, open) }
            (AreaView.State.entries - AreaView.State.MISSING).forEach { of ->
                val areas = overview.areas.filter { it.state == of }
                if (areas.isEmpty()) return@forEach
                card("title-$of") { StateTitle(of) }
                rowItems(areas, key = { "area-${it.area}" }, gap = CARD_GAP) { AreaRow(it, s.vo2) { open(it.area) } }
            }
            changes(overview.changes, all, onAll = { all = it }, open)
            advice(overview.standings, open)
        }
        if (missing.isNotEmpty()) {
            // With nothing at all, the card over them has just said it.
            if (overview.headline != Overview.Headline.NOTHING) card("title-${AreaView.State.MISSING}") { StateTitle(AreaView.State.MISSING) }
            rowItems(missing, key = { "area-${it.area}" }, gap = CARD_GAP) { AreaRow(it, vo2 = null) { open(it.area) } }
        }
        card("links-title") { SectionTitle(stringResource(R.string.ov_links)) }
        card("links") {
            RowGroup {
                row { NavRow(stringResource(R.string.disc_title), stringResource(R.string.disc_row_sub), R.drawable.ic_search) { navigator.push(Route.Discoveries) } }
                row { NavRow(stringResource(R.string.explore_title), stringResource(R.string.explore_row_sub), R.drawable.ic_nav_trends) { navigator.push(Route.Explorer) } }
            }
        }
        card("how") {
            val days = counted(R.plurals.count_days, DayNumbers.MIN_DAYS)
            Explain(
                stringResource(R.string.ov_how_all), stringResource(R.string.ov_how_lead, days), stringResource(R.string.ov_how_attention),
                stringResource(R.string.ov_how_mean), stringResource(R.string.ov_how_change, days), stringResource(R.string.traxk_exp_how_sure),
                stringResource(R.string.ov_plot_how), stringResource(R.string.ov_how_score), stringResource(R.string.ov_how_doctor),
                modifier = Modifier.onPage(),
            )
        }
    }
}

/** Asks Health Connect for what other apps have written since, each time that the page comes to the front. */
@Composable
internal fun KeepOthersUpToDate(health: HealthViewModel) {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    LaunchedEffect(lifecycle) { if (lifecycle.isAtLeast(Lifecycle.State.RESUMED)) health.readOthers(minGapSeconds = OTHERS_GAP_S) }
}

/** Says that the data are being read, where that takes long enough to wonder. */
@Composable
internal fun Reading() {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SAY_SO_MS)
        late = true
    }
    if (late) Box(Modifier.padding(top = CARD_GAP)) { SettingsCard(null) { BodyNote(stringResource(R.string.ov_reading)) } }
}

// ---------------------------------------------------------------- What can't wait

/** One banner for each thing of the area that can't wait. It opens the page of the area, unless that is where it stands. */
internal fun LazyListScope.urgent(view: AreaView, history: NightHistory, onOpen: ((HealthArea) -> Unit)?) = view.reasons.forEach { reason ->
    val urgent = (reason as? Reason.Now)?.urgent ?: return@forEach
    card("urgent-${urgent.key}") {
        StatusBanner(
            Tone.ERROR, Indicator.ATTENTION, urgentTitle(urgent), urgentSentences(urgent, history).asNote(), action = null, onAction = {},
            onClick = onOpen?.let { { it(view.area) } },
        )
    }
}

private val Urgent.key: String
    get() = when (this) {
        is Urgent.Night -> "night"
        is Urgent.Pressure -> "pressure"
        is Urgent.Fever -> "fever"
        is Urgent.Glucose -> "glucose"
    }

// ---------------------------------------------------------------- At first sight

@Composable
private fun Hero(overview: Overview, onOpen: (HealthArea) -> Unit) {
    val c = Omb.colors
    val (ground, ink) = if (overview.headline == Overview.Headline.ATTENTION) c.sunContainer to c.onSunContainer else c.primaryContainer to c.onPrimaryContainer
    Column(Modifier.fillMaxWidth().clip(OmbShapes.hero).background(ground).padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = 20.dp).saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WholeText(headline(overview), Omb.text.hero, ink)
            WholeText(known(overview), Omb.text.rowSub, ink)
        }
        Strip(overview.areas, ground, onOpen)
    }
}

/** "Sono e pressão arterial pedem atenção". */
@Composable
private fun headline(overview: Overview): String {
    if (overview.headline == Overview.Headline.LEARNING) return stringResource(R.string.ov_head_learning)
    val asking = overview.areas.filter { it.state == AreaView.State.ATTENTION }
    if (asking.isEmpty()) return stringResource(R.string.ov_head_calm)
    if (asking.size > NAMED) return pluralStringResource(R.plurals.ov_head_areas, asking.size, asking.size)
    val names = asking.mapIndexed { i, view -> view.asks().let { if (i > 0) it.insideText() else it } }
    return pluralStringResource(R.plurals.ov_head_needs, asking.size, listed(names))
}

/** What of an area needs attention, by a name that can stand beside others in a sentence: those of some areas have an "and" of their own. */
@Composable
private fun AreaView.asks(): String = when ((foremost as? Reason.Now)?.urgent) {
    is Urgent.Night -> stringResource(R.string.readiness_title)
    is Urgent.Fever -> externalName("body_temp")
    is Urgent.Glucose -> externalName("glucose")
    is Urgent.Pressure, null -> stringResource(area.title)
}

/** "9 de 11 áreas com dados · 2 mudaram". */
@Composable
private fun known(overview: Overview): String {
    val known = stringResource(R.string.ov_head_known, overview.known.size, overview.areas.size)
    val changed = overview.areas.count { view -> view.numbers.any { it.change?.told == true } }
    return if (changed == 0) known else stringResource(R.string.today_sub, known, pluralStringResource(R.plurals.ov_head_changed, changed, changed))
}

/** All parts of the health side by side, each with its state. A finger finds a page in it; for a screen reader it is one sentence, and the rows below open the same pages. */
@Composable
private fun Strip(areas: List<AreaView>, ground: Color, onOpen: (HealthArea) -> Unit) {
    val said = AreaView.State.entries.mapNotNull { state ->
        val of = areas.filter { it.state == state }.map { stringResource(it.area.title).insideText() }
        if (of.isEmpty()) null else stringResource(R.string.control_value, stringResource(state.word), listed(of))
    }.joinToString(". ")
    // What a finger needs around a disc reaches into the margin, so the discs themselves begin and end where the words do.
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 20.dp - (TOUCH - DISC) / 2).clearAndSetSemantics { contentDescription = said }) {
        val across = (maxWidth / TOUCH).toInt().coerceIn(1, STRIP_LINE)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            areas.chunked(across).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    line.forEach { view -> AreaDisc(view, ground) { onOpen(view.area) } }
                    repeat(across - line.size) { Spacer(Modifier.size(TOUCH)) }
                }
            }
        }
    }
}

/** With eleven of them, two lines of six where there is room. */
private const val STRIP_LINE = 6
private val TOUCH = 48.dp
private val DISC = 40.dp

/** The icon of an area with the mark of its state on the edge, cut out of the disc by a ring of the [ground] that it lies on. */
@Composable
private fun AreaDisc(view: AreaView, ground: Color, onOpen: () -> Unit) {
    val c = Omb.colors
    val missing = view.state == AreaView.State.MISSING
    Box(Modifier.size(TOUCH), contentAlignment = Alignment.Center) {
        val disc = if (missing) Modifier.border(1.5.dp, c.textSecondary.copy(alpha = 0.35f), CircleShape) else Modifier.background(c.surfaceContainer, CircleShape)
        Box(Modifier.size(DISC).then(disc), contentAlignment = Alignment.Center) {
            Icon(painterResource(view.area.icon), null, Modifier.size(22.dp), tint = if (missing) c.textSecondary.copy(alpha = 0.6f) else view.area.ink())
        }
        // Beside the mark and not around it: what is pressed is cut to its own round shape.
        Box(Modifier.matchParentSize().clip(CircleShape).clickable(onClick = onOpen))
        if (view.state.marked) StateMark(view.state, Modifier.align(Alignment.BottomEnd).background(ground, CircleShape).padding(2.dp), 16.dp)
    }
}

// ---------------------------------------------------------------- The areas

/** The title of the areas in one state, with the mark that they have in the strip. */
@Composable
private fun StateTitle(state: AreaView.State) = Row(Modifier.onPage().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OnFirstLine(Omb.text.cardTitle) { StateMark(state, size = 20.dp) }
    WholeText(stringResource(state.word), Omb.text.cardTitle, Omb.colors.text, Modifier.semantics { heading() })
}

/** Whether a state has a mark on a disc: one of which there is nothing to say has none. */
private val AreaView.State.marked: Boolean get() = this != AreaView.State.STEADY && this != AreaView.State.MISSING

@Composable
internal fun AreaView.State.ink(): Color = when (this) {
    AreaView.State.ATTENTION -> Omb.colors.energy
    AreaView.State.CHANGED -> Omb.colors.primary
    AreaView.State.RECOMMENDED -> Omb.colors.move
    AreaView.State.STEADY, AreaView.State.LEARNING, AreaView.State.MISSING -> Omb.colors.textSecondary
}

/** A state as a small disc. The word for it is always near. */
@Composable
internal fun StateMark(state: AreaView.State, modifier: Modifier = Modifier, size: Dp = 20.dp) = Box(
    modifier.size(size).background(state.ink(), CircleShape), contentAlignment = Alignment.Center,
) {
    Icon(painterResource(state.icon), null, Modifier.size(size * 0.7f), tint = Omb.colors.surfaceContainer)
}

/** An area, what there is to say of it first and, under its figure, the weeks that led there. */
@Composable
private fun AreaRow(view: AreaView, vo2: Vo2Rating?, onOpen: () -> Unit) {
    val c = Omb.colors
    val missing = view.state == AreaView.State.MISSING
    val ink = if (missing) c.textSecondary else view.area.ink()
    val told = if (missing && view.old.isEmpty()) Told(null, listOf(stringResource(view.area.bring)).asNote()) else view.told(vo2)
    val figure: (@Composable () -> Unit)? = told.figure?.let { { WholeText(it, Omb.text.figureS, c.text) } }
    val weeks = view.lead?.takeIf { it.hasLine }
    val below = largeText
    ListRow(
        stringResource(view.area.title), told.line, onClick = onOpen,
        leading = { IconTile(view.area.icon, c.surface, ink) },
        mark = figure?.takeIf { below }, markAtEnd = true,
        trailing = {
            if (!below) Column(horizontalAlignment = Alignment.End) {
                figure?.invoke()
                weeks?.let { WeekLine(it, ink) }
            }
            Chevron()
        },
    )
}

// ---------------------------------------------------------------- What changed

/** The numbers that surely changed, the furthest first, or [all] that could be held against the four weeks before. */
private fun LazyListScope.changes(changes: List<Change>, all: Boolean, onAll: (Boolean) -> Unit, onOpen: (HealthArea) -> Unit) {
    val told = changes.filter { it.told }
    card("changes-title") {
        Column {
            SectionTitle(stringResource(R.string.ov_changes))
            WholeLines(stringResource(R.string.ov_changes_sub), Omb.text.rowSub, Omb.colors.textSecondary, Modifier.onPage())
        }
    }
    val shown = if (all) changes else told
    rowItems(shown, key = { "change-${it.kind.key}" }, gap = CARD_GAP) { ChangeRow(it, last = it === shown.last()) { onOpen(it.kind.area) } }
    card("compared") {
        Column(Modifier.onPage(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WholeLines(compared(changes), Omb.text.rowSub, Omb.colors.textSecondary)
            if (told.size < changes.size) {
                PillButton(stringResource(if (all) R.string.ov_changes_told else R.string.ov_changes_all), { onAll(!all) }, Modifier.inLine(), PillStyle.TEXT)
            }
        }
    }
}

/** How many were compared and what became of those that aren't told of. */
@Composable
private fun compared(changes: List<Change>): String {
    if (changes.isEmpty()) return stringResource(R.string.traxk_sleep_cmp_need_more, counted(R.plurals.count_days, DayNumbers.MIN_DAYS))
    val alike = changes.count { it.answer == Habits.Answer.ALIKE }
    val unknown = changes.count { it.answer == Habits.Answer.UNKNOWN }
    val counts = listOfNotNull(
        pluralStringResource(R.plurals.ov_compared, changes.size, changes.size),
        if (alike > 0) stringResource(R.string.ov_compared_alike, alike) else null,
        if (unknown > 0) stringResource(R.string.ov_compared_unknown, unknown) else null,
    ).reduce { one, next -> stringResource(R.string.today_sub, one, next) }
    return if (changes.any { it.told }) counts else "${stringResource(R.string.ov_changes_none)} $counts"
}

/** A number beside itself four weeks before. The [last] of them also says which way is which: all stand on the same scale. */
@Composable
private fun ChangeRow(change: Change, last: Boolean, onOpen: () -> Unit) {
    val c = Omb.colors
    val ink = change.kind.ink()
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(change.kind.icon, c.surface, ink)
            Column(Modifier.weight(1f)) {
                WholeText(if (change.told) changeText(change) else numberName(change.kind), Omb.text.rowTitle, c.text)
                WholeLines(if (change.told) listOf(marginText(change)).asNote() else changeSentences(change).asNote(), Omb.text.rowSub, c.textSecondary)
            }
            Chevron()
        }
        ChangePlot(change, ink)
        if (last) LabelsAlong(listOf(stringResource(R.string.ov_plot_less), stringResource(R.string.ov_plot_more)), Omb.text.meta, c.textSecondary, Modifier.forTheEye())
    }
}

// ---------------------------------------------------------------- What is recommended

private fun LazyListScope.advice(standings: List<Standing>, onOpen: (HealthArea) -> Unit) {
    if (standings.isEmpty()) return
    card("advice-title") { SectionTitle(stringResource(R.string.ov_advice)) }
    rowItems(standings, key = { "advice-${it.key}" }, gap = CARD_GAP) { standing ->
        val open = { onOpen(standing.area) }
        Row(
            Modifier.fillMaxWidth().clickable(onClick = open).padding(16.dp, 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StandingFigure(standing, Modifier.weight(1f))
            Chevron()
        }
    }
}

private val Standing.key: String
    get() = when (this) {
        is Standing.Sleep -> "sleep"
        is Standing.Activity -> "activity"
        is Standing.Strength -> "strength"
        is Standing.Pressure -> "pressure"
        is Standing.Cpap -> "cpap"
        is Standing.RestingHr -> "resting"
        is Standing.Oxygen -> "oxygen"
    }

/** Something published for every adult: what it is, what the person has of it, how far on the way that is and, in a word and unless it is near already, where they stand. */
@Composable
internal fun StandingFigure(standing: Standing, modifier: Modifier = Modifier, withVerdict: Boolean = true) {
    val c = Omb.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextWithSide(Modifier.fillMaxWidth(), side = { standingValue(standing)?.let { WholeText(it, Omb.text.figureS, c.text) } }) {
            Column {
                WholeText(standingName(standing), Omb.text.rowTitle, c.text)
                standing.goal?.let { WholeText(stringResource(it), Omb.text.rowSub, c.textSecondary) }
            }
        }
        standing.way?.let { WayTrack(it) }
        if (withVerdict) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OnFirstLine(Omb.text.rowSub) { StateMark(standing.state, size = 18.dp) }
                WholeText(stringResource(standing.verdict), Omb.text.rowSub, c.text)
            }
        }
    }
}

/** The mark that says where one stands: that of the state it would put its area in. */
private val Standing.state: AreaView.State
    get() = when {
        asks -> AreaView.State.ATTENTION
        place == Place.MET -> AreaView.State.RECOMMENDED
        place == Place.UNKNOWN -> AreaView.State.LEARNING
        else -> AreaView.State.STEADY
    }
