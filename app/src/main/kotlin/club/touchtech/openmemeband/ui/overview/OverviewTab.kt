package club.touchtech.openmemeband.ui.overview

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import club.touchtech.openmemeband.protocol.overview.NumberView
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.LocalBarLook
import club.touchtech.openmemeband.ui.theme.LocalOmbColors
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.SubjectLook
import club.touchtech.openmemeband.ui.theme.lerp
import club.touchtech.openmemeband.ui.theme.on
import kotlin.math.abs
import kotlin.math.roundToInt
import club.touchtech.openmemeband.ui.trends.leastToNotice
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.health.LabStore
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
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
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.HeaderButton
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.LineButton
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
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
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.TileChevron
import club.touchtech.openmemeband.ui.today.asNote
import club.touchtech.openmemeband.ui.today.insideText
import kotlinx.coroutines.delay

/** What answers sooner is never told to be on its way: the note would be gone before it could be read. */
private const val SAY_SO_MS = 400L

/** Each of the numbers of other apps is at most this old when a page of the overview opens. */
private const val OTHERS_GAP_S = 5 * 60L

/**
 * The user's health in the last four weeks, whoever measured it, one subject at a time: the month as a whole, the sleep, the heart. A finger from side to side
 * goes from one to the next, and the days, the colours and the words go along with it.
 */
@Composable
fun OverviewTab(model: OverviewViewModel = viewModel(), health: HealthViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    var report by rememberSaveable { mutableStateOf(false) }
    KeepOthersUpToDate(health)
    val open = { area: HealthArea -> navigator.push(Route.HealthArea(area)) }
    val s = state
    val subjects = remember(s?.month) { s?.month?.let(::subjectsOf).orEmpty() }
    if (s == null || subjects.isEmpty() || s.overview.headline == Overview.Headline.NOTHING) Undrawn(s, open) { report = true }
    else Drawn(s, subjects, open) { report = true }
    if (report) state?.let { OverviewReportSheet(it, health) { report = false } }
}

/** The tab where there is no day to draw: being read, empty, or with nothing but numbers that have no subject. */
@Composable
private fun Undrawn(s: OverviewViewModel.State?, open: (HealthArea) -> Unit, onReport: () -> Unit) {
    val folds = rememberFolds()
    TabScreen(gap = 0.dp) {
        item(key = "header") {
            TabHeader(stringResource(R.string.ov_title), stringResource(R.string.ov_period), subtitleIcon = null) {
                if (s?.overview?.areas?.any { it.hasAny } == true) HeaderButton(stringResource(R.string.ov_rep_open), R.drawable.ic_ios_share, onClick = onReport)
            }
        }
        if (s == null) {
            card("reading") { Reading() }
            return@TabScreen
        }
        s.overview.areas.forEach { view -> urgent(view, s.history, open) }
        if (s.overview.headline == Overview.Headline.NOTHING) {
            card("empty") {
                if (s.overview.areas.any { it.old.isNotEmpty() }) EmptyCard(stringResource(R.string.ov_state_missing), stringResource(R.string.ov_empty_old))
                else EmptyCard(stringResource(R.string.ov_empty_title), stringResource(R.string.ov_empty_body))
            }
        } else {
            card("hero") { Hero(s.overview) }
        }
        whole(s, folds, open)
    }
}

/** What is open on the page of the month. */
private class Folds(val all: MutableState<Boolean>, val changed: MutableState<Boolean>, val advised: MutableState<Boolean>)

@Composable
private fun rememberFolds(): Folds {
    val all = rememberSaveable { mutableStateOf(false) }
    val changed = rememberSaveable { mutableStateOf(false) }
    val advised = rememberSaveable { mutableStateOf(false) }
    return remember { Folds(all, changed, advised) }
}

@Composable
private fun Drawn(s: OverviewViewModel.State, subjects: List<Subject>, open: (HealthArea) -> Unit, onReport: () -> Unit) {
    val still = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val plain = Omb.colors
    val month = s.month
    val overview = s.overview
    var last by rememberSaveable { mutableStateOf(Subject.MONTH) }
    var grown by rememberSaveable { mutableStateOf(false) }
    // The day being read, by its date: at midnight it moves one place to the left.
    var read by rememberSaveable { mutableStateOf<Long?>(null) }
    val days by rememberUpdatedState(month)
    fun place() = read?.let { day -> days.indexOfFirst { it.date.toEpochDay() == day }.takeIf { it >= 0 } }
    val stage = remember(subjects, still) {
        val start = subjects.indexOf(last)
        Stage(subjects, start.coerceAtLeast(0), grown, still, scope, if (start >= 0) place() else null)
    }
    LaunchedEffect(stage) { snapshotFlow { stage.subject }.collect { last = it } }
    LaunchedEffect(stage, month.first().date) {
        if (stage.day != null && !stage.playing) place().let { if (it == null) stage.leave() else if (it != stage.day) stage.show(it) }
        snapshotFlow { stage.day }.collect { day -> read = day?.let { days[it].date.toEpochDay() } }
    }
    LaunchedEffect(stage) {
        stage.grow()
        grown = true
    }
    val looks = remember(subjects, plain) { subjects.map { it.palette.look(plain) } }
    val ground = { part: Float -> lookAt(stage, looks).let { lerp(it.ground, it.foot, part) } }
    val look = looks[stage.at]
    val colors = remember(look, plain) { plain.on(look) }
    val bar = LocalBarLook.current
    DisposableEffect(bar, stage, looks) {
        bar.ground = { ground(1f) }
        onDispose {
            bar.ground = null
            bar.colors = null
        }
    }
    SideEffect { bar.colors = colors }

    val folds = rememberFolds()
    var explained by rememberSaveable { mutableStateOf<String?>(null) }
    var whole by rememberSaveable { mutableStateOf<Int?>(null) }
    val resting = month.mapNotNull { it.heart }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val at = stage.subject
    val day = stage.day
    val openDay = { i: Int ->
        stage.stop()
        whole = i
    }
    CompositionLocalProvider(LocalOmbColors provides colors) {
        Box(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Brush.linearGradient(listOf(ground(0f), ground(1f)), Offset(size.width * 0.3f, 0f), Offset(size.width * 0.7f, size.height))) }
                .pages(stage),
        ) {
            TabScreen(gap = 0.dp, ground = Color.Transparent) {
                overview.areas.forEach { view -> urgent(view, s.history, open) }
                card("names") { SubjectNames(stage, look) }
                item(key = "heads") {
                    val heads = subjects.map { monthHead(it, overview, month) }
                    Box(Modifier.onPage().padding(top = 8.dp)) {
                        Heads(stage, looks, heads, if (day == null) heads[stage.at] else dayHead(at, month, day, resting)) { stage.play(month) }
                    }
                }
                item(key = "chart") {
                    val said = day?.let { dayHead(at, month, it, resting) }?.let { listOfNotNull(it.about, it.figure, it.sentence).joinToString(". ") }
                    MonthChart(stage, month, looks, said, openDay, Modifier.padding(top = 20.dp))
                }
                card("day") {
                    FlowRow(Modifier.onPage(), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LineButton(stringResource(if (day == null) R.string.month_open_one else R.string.month_open_this), { openDay(day ?: at.first(month)) })
                        if (day != null) LineButton(stringResource(R.string.month_back), {
                            stage.stop()
                            stage.leave()
                        })
                    }
                }
                with(Sliding(this, stage)) {
                    card("hint-$at") { WholeText(stringResource(at.hint), Omb.text.rowSub, Omb.colors.textSecondary, Modifier.onPage()) }
                    if (at == Subject.MONTH) {
                        card("touch") {
                            WholeText(stringResource(R.string.month_touch), Omb.text.rowSub, Omb.colors.textSecondary, Modifier.onPage())
                        }
                        whole(s, folds, open)
                        card("report") { PillButton(stringResource(R.string.ov_rep_open), onReport, Modifier.fillMaxWidth(), style = PillStyle.TONAL, icon = R.drawable.ic_ios_share) }
                    } else {
                        overview.areas.firstOrNull { it.area == at.area }?.let { view ->
                            facts(at, view, explained, onExplain = { explained = if (explained == it) null else it }) { open(view.area) }
                        }
                    }
                }
            }
        }
        whole?.let { i ->
            DaySheet(month, subjects, i, resting, onDay = { whole = it }, onSubject = {
                whole = null
                stage.go(it, i)
            }) { whole = null }
        }
    }
}

/** The look on the way between two subjects, read as it is drawn. */
private fun lookAt(stage: Stage, looks: List<SubjectLook>): SubjectLook {
    val page = stage.page.value.coerceIn(0f, looks.lastIndex.toFloat())
    val from = page.toInt()
    return lerp(looks[from], looks[minOf(from + 1, looks.lastIndex)], page - from)
}

/** From side to side a finger goes through the subjects, wherever on the page it is. */
private fun Modifier.pages(stage: Stage): Modifier = composed {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var wide by remember { mutableIntStateOf(1) }
    onSizeChanged { wide = it.width.coerceAtLeast(1) }.draggable(
        rememberDraggableState { stage.pull(-it / (wide * PAGE)) }, Orientation.Horizontal, reverseDirection = rtl,
        onDragStarted = { stage.hold() }, onDragStopped = { stage.release(-it / (wide * PAGE)) },
    )
}

/** The part of the width that takes one to the next subject. */
private const val PAGE = 0.86f

/** What stands under the drawing belongs to one subject: it goes out with it and the next comes in from the other side. */
private class Sliding(private val list: LazyListScope, private val stage: Stage) : LazyListScope by list {
    private val slides = Modifier.graphicsLayer {
        val away = stage.at - stage.page.value
        alpha = (1f - 2f * abs(away)).coerceIn(0f, 1f)
        if (!stage.still) translationX = away * size.width * 0.5f
    }

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) =
        list.item(key, contentType) { Box(this@Sliding.slides) { this@item.content() } }

    override fun items(count: Int, key: ((index: Int) -> Any)?, contentType: (index: Int) -> Any?, itemContent: @Composable LazyItemScope.(index: Int) -> Unit) =
        list.items(count, key, contentType) { Box(this@Sliding.slides) { this@items.itemContent(it) } }
}

/** So many of the other numbers of a subject stand on its page. The rest is one tap away, with them. */
private const val FACTS = 4

/** The other numbers of a subject, each of which opens what it is and how it lies beside the weeks before, and the way to all of them. */
private fun LazyListScope.facts(subject: Subject, view: AreaView, explained: String?, onExplain: (String) -> Unit, onAll: () -> Unit) {
    val main = when (subject) {
        Subject.SLEEP -> setOf("sleep")
        Subject.HEART -> setOf("resting_hr")
        Subject.PRESSURE -> setOf("systolic", "diastolic")
        Subject.WEIGHT -> setOf("weight")
        Subject.MONTH, Subject.MOVEMENT -> emptySet()
    }
    val numbers = view.numbers.filter { it.kind.key !in main }.take(FACTS)
    if (numbers.isNotEmpty()) card("facts-title-$subject") { SectionTitle(stringResource(R.string.month_facts)) }
    rowItems(numbers + null, key = { "fact-$subject-${it?.kind?.key}" }, gap = CARD_GAP) { number ->
        if (number == null) NavRow(stringResource(R.string.month_all), onClick = onAll)
        else FactRow(number, view, explained == number.kind.key) { onExplain(number.kind.key) }
    }
}

@Composable
private fun FactRow(number: NumberView, view: AreaView, open: Boolean, onToggle: () -> Unit) {
    val state = stringResource(if (open) R.string.ux_fold_open else R.string.ux_fold_closed)
    Column {
        ListRow(
            numberName(number.kind), null, Modifier.semantics { stateDescription = state }, onClick = onToggle,
            mark = number.figure()?.let { { WholeText(it, Omb.text.figureS, Omb.colors.text) } }, markAtEnd = true,
            trailing = { Icon(painterResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more), null, tint = Omb.colors.textSecondary) },
        )
        AnimatedVisibility(open) {
            val what = about(number.kind.key)?.let { stringResource(it) }
            val said = listOfNotNull(what, number.origin(view.period(number.kind))) + beside(number, view)
            WholeLines(said.joinToString("\n"), Omb.text.rowSub, Omb.colors.textSecondary, Modifier.padding(16.dp, 0.dp, 16.dp, 16.dp))
        }
    }
}

/** All that there is besides the subjects: the other parts of the health by their state, what is missing, what changed, what is recommended, and where to go on. */
private fun LazyListScope.whole(s: OverviewViewModel.State, folds: Folds, open: (HealthArea) -> Unit) {
    val overview = s.overview
    val missing = overview.areas.filter { it.state == AreaView.State.MISSING }
    val nothing = overview.headline == Overview.Headline.NOTHING
    if (!nothing) {
        // What has no subject of its own, by its state.
        val drawn = inMonth(s.month)
        val rest = overview.areas.filter { it.area !in drawn && it.state != AreaView.State.MISSING }
        if (drawn.isNotEmpty() && rest.isNotEmpty()) card("title-also") { SectionTitle(stringResource(R.string.month_also)) }
        if (drawn.isNotEmpty()) card("parts") { WholeText(knownParts(overview), Omb.text.rowSub, Omb.colors.textSecondary, Modifier.onPage()) }
        (AreaView.State.entries - AreaView.State.MISSING).forEach { of ->
            val areas = rest.filter { it.state == of }
            if (areas.isEmpty()) return@forEach
            card("title-$of") { StateTitle(of) }
            rowItems(areas, key = { "area-${it.area}" }, gap = CARD_GAP) { AreaRow(it, s.vo2) { open(it.area) } }
        }
    }
    if (missing.isNotEmpty()) {
        // With nothing at all, the card over them has just said it.
        if (!nothing) card("title-${AreaView.State.MISSING}") { StateTitle(AreaView.State.MISSING) }
        rowItems(missing, key = { "area-${it.area}" }, gap = CARD_GAP) { AreaRow(it, vo2 = null) { open(it.area) } }
    }
    if (!nothing) {
        var changed by folds.changed
        var advised by folds.advised
        card("changes-fold") {
            FoldGroup(stringResource(R.string.ov_changes), stringResource(R.string.month_changes_sub), R.drawable.ic_swap_vert, changed, { changed = !changed }) {}
        }
        if (changed) changes(overview.changes, folds.all.value, onAll = { folds.all.value = it }, open)
        if (overview.standings.isNotEmpty()) {
            card("advice-fold") {
                FoldGroup(stringResource(R.string.ov_advice), stringResource(R.string.month_advice_sub), R.drawable.ic_check, advised, { advised = !advised }) {}
            }
            if (advised) advice(overview.standings, open)
        }
    }
    card("links-title") { SectionTitle(stringResource(R.string.ov_links)) }
    card("links") { Links(!nothing) }
    card("how") {
        val days = counted(R.plurals.count_days, DayNumbers.MIN_DAYS)
        Explain(
            stringResource(R.string.ov_how_all), stringResource(R.string.ov_how_lead, days), stringResource(R.string.ov_how_attention),
            stringResource(R.string.ov_how_mean), stringResource(R.string.ov_how_change, days), stringResource(R.string.traxk_exp_how_sure), leastToNotice(),
            stringResource(R.string.ov_plot_how), stringResource(R.string.ov_how_score), stringResource(R.string.ov_how_doctor),
            modifier = Modifier.onPage(),
        )
    }
}

/** Everything else that the tab opens, as words side by side: eight rows with an icon each weighed more than the health they stood under. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Links(notes: Boolean) {
    val navigator = nav
    val links = listOfNotNull(
        (R.string.notes_title to Route.DayNotes).takeIf { notes },
        R.string.ask_title to Route.Ask,
        R.string.disc_title to Route.Discoveries,
        R.string.movers_title to Route.HeartMovers,
        R.string.links_title to Route.HealthLinks,
        R.string.side_title to Route.HealthWeeks,
        R.string.le8_title to Route.HealthHeart,
        R.string.field_title to Route.RibbonField,
        R.string.explore_title to Route.Explorer,
        R.string.home_tests to Route.HomeTests,
        R.string.labs_title to Route.Labs,
    )
    FlowRow(Modifier.fillMaxWidth().onPage(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        links.forEach { (name, route) -> LineButton(stringResource(name), { navigator.push(route) }) }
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
    if (late) SettingsCard(null) { BodyNote(stringResource(R.string.ov_reading)) }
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

/** The answer, on the page itself as in Hoje: a ground of its own only where something asks for attention, so that the colour says it. */
@Composable
private fun Hero(overview: Overview) {
    val c = Omb.colors
    val asks = overview.headline == Overview.Headline.ATTENTION
    val (ground, ink) = if (asks) c.sunContainer to c.onSunContainer else c.surface to c.text
    // On the page it begins where the title of the page does, in a ground of its own where the words of its cards do.
    val side = if (asks) 20.dp else 4.dp
    val card = if (asks) Modifier.fillMaxWidth().clip(OmbShapes.hero).background(ground).padding(vertical = 20.dp) else Modifier.fillMaxWidth().padding(vertical = 8.dp)
    Column(card, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(horizontal = side).saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            WholeText(headline(overview), Omb.text.hero, ink)
            WholeText(knownParts(overview), Omb.text.rowSub, if (asks) ink else c.textSecondary)
        }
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
    // Colour only where it says something: a part with a mark has its week in the mark's colour.
    val ink = if (view.state.marked) view.state.ink() else c.textSecondary
    val told = if (missing && view.old.isEmpty()) Told(null, listOf(stringResource(view.area.bring)).asNote()) else view.told(vo2)
    val figure: (@Composable () -> Unit)? = told.figure?.let { { WholeText(it, Omb.text.figureS, c.text) } }
    val weeks = view.lead?.takeIf { it.hasLine }
    val below = largeText
    ListRow(
        stringResource(view.area.title), told.line, onClick = onOpen,
        leading = { IconTile(view.area.icon, c.surface, c.textSecondary) },
        mark = figure?.takeIf { below }, markAtEnd = true,
        trailing = {
            // The arrow stands 4 dp from the figure, not the row's 12, or "Condicionamento" loses its place beside them and both go under it.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!below) Column(horizontalAlignment = Alignment.End) {
                    figure?.invoke()
                    weeks?.let { WeekLine(it, ink) }
                }
                Chevron()
            }
        },
    )
}

// ---------------------------------------------------------------- What changed

/** The numbers that surely changed, the furthest first, or [all] that could be held against the four weeks before. */
private fun LazyListScope.changes(changes: List<Change>, all: Boolean, onAll: (Boolean) -> Unit, onOpen: (HealthArea) -> Unit) {
    val told = changes.filter { it.told }
    val shown = if (all) changes else told
    rowItems(shown, key = { "change-${it.kind.key}" }, gap = CARD_GAP) { ChangeRow(it, last = it === shown.last()) { onOpen(it.kind.area) } }
    card("compared") {
        Column(Modifier.onPage(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WholeLines(compared(changes), Omb.text.rowSub, Omb.colors.textSecondary)
            if (told.size < changes.size) {
                LineButton(stringResource(if (all) R.string.ov_changes_told else R.string.ov_changes_all), { onAll(!all) })
            }
        }
    }
}

/** A number beside itself four weeks before. The [last] of them also says which way is which: all stand on the same scale. */
@Composable
private fun ChangeRow(change: Change, last: Boolean, onOpen: () -> Unit) {
    val c = Omb.colors
    val ink = c.text
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // As high as a card, so its arrow stands where that of a card does: at the end of the title's line.
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconTile(change.kind.icon, c.surface, c.textSecondary)
            Column(Modifier.weight(1f)) {
                WholeText(if (change.told) changeText(change) else numberName(change.kind), Omb.text.rowTitle, c.text)
                WholeLines(if (change.told) listOf(marginText(change)).asNote() else changeSentences(change).asNote(), Omb.text.rowSub, c.textSecondary)
            }
            OnFirstLine(Omb.text.rowTitle) { TileChevron(c.textSecondary) }
        }
        ChangePlot(change, ink)
        if (last) LabelsAlong(listOf(stringResource(R.string.ov_plot_less), stringResource(R.string.ov_plot_more)), Omb.text.meta, c.textSecondary, Modifier.forTheEye())
    }
}

// ---------------------------------------------------------------- What is recommended

private fun LazyListScope.advice(standings: List<Standing>, onOpen: (HealthArea) -> Unit) {
    if (standings.isEmpty()) return
    rowItems(standings, key = { "advice-${it.key}" }, gap = CARD_GAP) { standing ->
        val open = { onOpen(standing.area) }
        Row(Modifier.fillMaxWidth().clickable(onClick = open).padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StandingFigure(standing, Modifier.weight(1f))
            OnFirstLine(Omb.text.rowTitle) { TileChevron(Omb.colors.textSecondary) }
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
