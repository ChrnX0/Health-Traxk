package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.protocol.activity.Shares
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Measure.EFFORT
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Measure.FELT
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Measure.HARD_MINUTES
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Measure.MINUTES
import club.touchtech.openmemeband.protocol.activity.TrainingWeeks.Position
import club.touchtech.openmemeband.protocol.activity.WorkoutLog
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PageCards
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.ShareBar
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.Swatch
import club.touchtech.openmemeband.ui.today.TileChevron
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.shade
import club.touchtech.openmemeband.ui.today.startOfRange
import club.touchtech.openmemeband.ui.trends.DayBars
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The weeks of a chart: the one shown, and those before it that it is held against. */
internal const val WEEKS = 12

/** The weeks up to one of them, the last, with what it takes to say whether that one was usual. */
internal data class TrainingPage(
    val weeks: List<TrainingWeeks.Week>,
    /** The day of the first workout of all. */
    private val first: LocalDate?,
    private val unusual: Set<Long>,
    /** Workouts of these weeks whose heart rate is still to be read. */
    val unread: Int,
    /** Whether there is a maximum heart rate for the zones to come from. */
    val zonesKnown: Boolean,
) {
    val week: TrainingWeeks.Week get() = weeks.last()

    /** Whether all of them were read and none has a heart rate. */
    val silent: Boolean get() = unread == 0 && weeks.all { week -> week.workouts.all { it.heart == null } }

    /** What they can be looked at by. The user's own numbers show from the first one that they give. */
    val measures: List<TrainingWeeks.Measure>
        get() = TrainingWeeks.Measure.entries.filter { if (it == FELT) weeks.any { week -> week.rated > 0 } else it == MINUTES || !silent }

    fun usual(measure: TrainingWeeks.Measure): TrainingWeeks.Usual = TrainingWeeks.usual(weeks, weeks.lastIndex, measure, first, unusual)
}

/** The workouts as they are added up, each on the day it began in this [zone]. */
internal fun List<HealthStore.Workout>.log(zone: ZoneId): List<WorkoutLog.Entry> = map { w ->
    WorkoutLog.Entry(w.start, Instant.ofEpochSecond(w.start).atZone(zone).toLocalDate(), w.seconds(), w.shownDistance(), w.kcal?.takeIf { it > 0 })
}

// ---------------------------------------------------------------- Card of the tab

/** This week's training against the weeks before it, by its time, which every workout has. What is [unusual] is null until it is known. */
@Composable
internal fun WeekCard(log: List<WorkoutLog.Entry>, unusual: Set<Long>?, onOpen: () -> Unit) {
    val c = Omb.colors
    val today = currentDate()
    val weeks = remember(log, today) { TrainingWeeks.of(log, emptyMap(), today, Period.firstDayOfWeek(), WEEKS) }
    val usual = remember(weeks, unusual) { unusual?.let { TrainingWeeks.usual(weeks, weeks.lastIndex, MINUTES, log.minOfOrNull { e -> e.date }, it) } }
    val now = weeks.last()
    val most = weeks.maxOf { it.totals.seconds }.coerceAtLeast(1)
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.tile).clip(OmbShapes.tile).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onOpen).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { TileTitle(R.drawable.ic_nav_workouts, stringResource(R.string.today_this_week), c.move, c.text) }
            TileChevron(c.textSecondary)
        }
        if (now.workouts.isEmpty()) {
            Text(stringResource(R.string.ux_workouts_week_none), style = Omb.text.figureM, color = c.text)
        } else {
            Text(hm(now.totals.seconds / 60), style = Omb.text.figureL.copy(fontSize = 36.sp, lineHeight = 40.sp), color = c.text)
            Text(totalsLine(now.totals, withTime = false), style = Omb.text.rowSub, color = c.textSecondary)
        }
        // The line keeps its place until it is known.
        WholeText(usual?.let { verdict(now, running = true, MINUTES, it) } ?: " ", style = Omb.text.body, color = c.text)
        DayBars(
            values = weeks.map { w -> w.totals.seconds.takeIf { it > 0 } },
            name = stringResource(R.string.ux_workouts_weeks, WEEKS),
            height = 56.dp,
            gap = 5.dp,
            corner = 6.dp,
            scale = { it / most.toFloat() },
            color = { c.move.copy(alpha = 0.45f) },
            chosen = weeks.lastIndex,
            strong = c.move,
            stub = c.move.copy(alpha = 0.18f),
            modifier = Modifier.padding(top = 6.dp),
            tapToPick = false,
        ) { i ->
            weeks.getOrNull(i)?.takeIf { it.workouts.isNotEmpty() }?.let { w -> stringResource(R.string.today_sub, dates(w), totalsLine(w.totals, withTime = true)) }
        }
        FirstAndLast(weeks)
    }
}

/** The first and the last week, by the day they begin on. */
@Composable
private fun FirstAndLast(weeks: List<TrainingWeeks.Week>) =
    LabelsAlong(listOf(weeks.first(), weeks.last()).map { ShortDate.DAY.format(uiLocale()).format(it.window.start) }, Omb.text.meta, Omb.colors.textSecondary)

// ---------------------------------------------------------------- Page

/** A week of training held against the ones before it: how hard it was on the heart and to the user, how long, in which zones, and what each workout brought. */
@Composable
fun TrainingWeeksScreen(sport: String?, health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val all by health.workouts.collectAsStateWithLifecycle()
    val workouts = remember(all, sport) { all?.filter { sport == null || Sports.of(it).name == sport } }
    var measure by rememberSaveable { mutableStateOf(EFFORT) }
    PeriodPages(Period.WEEK, stringResource(R.string.weeks_title)) { first, running, onWeek ->
        val known = workouts ?: return@PeriodPages
        WeekPage(vm, known, sport, first, running, measure, { measure = it }, onWeek)
    }
}

@Composable
private fun WeekPage(
    vm: WorkoutsViewModel, workouts: List<HealthStore.Workout>, sport: String?, first: LocalDate, running: Boolean,
    chosen: TrainingWeeks.Measure, onMeasure: (TrainingWeeks.Measure) -> Unit, onWeek: (LocalDate) -> Unit,
) {
    val n = nav
    val today = currentDate()
    val zone = currentZone()
    val flow = remember(vm, workouts, first, zone) { vm.trainingWeeks(workouts, first, zone) }
    val page by flow.collectAsStateWithLifecycle(null)
    val byStart = remember(workouts) { workouts.associateBy { it.start } }
    PageCards {
        val p = page ?: return@PageCards
        if (p.weeks.all { it.workouts.isEmpty() }) {
            item(key = "empty") { DetailCard { Text(stringResource(R.string.weeks_empty, p.weeks.size), style = Omb.text.cardTitle, color = Omb.colors.text) } }
            return@PageCards
        }
        val measures = p.measures
        val measure = chosen.takeIf { it in measures } ?: measures.first()
        // Until every workout is read, what their heart rate adds up to isn't told.
        val reading = p.unread > 0 && measure.ofTheHeart
        if (measures.size > 1) item(key = "measure") { ChoicePills(measures.map { it to name(it) }, measure, onSelect = onMeasure) }
        item(key = "total") {
            DetailCard {
                val of = sport?.let { workouts.firstOrNull() }?.let(Sports::of)
                Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    TileTitle(of?.let { sportIcon(it) } ?: R.drawable.ic_nav_workouts, stringResource(of?.nameRes ?: R.string.weeks_all), Omb.colors.move, Omb.colors.text)
                    if (reading) Text(counted(R.plurals.weeks_unread, p.unread), style = Omb.text.body, color = Omb.colors.textSecondary) else Total(p.week, running, measure)
                }
                if (!reading) AgainstOthers(p, running, measure, onWeek)
            }
        }
        if (p.silent) item(key = "silent") { NoHeart(p.zonesKnown) { n.push(Route.SettingsSub(SettingsPage.PROFILE)) } }
        if (!p.silent && p.unread == 0) item(key = "zones") { ZonesCard(p.weeks, running) }
        val those = p.week.workouts.mapNotNull { w -> byStart[w.id]?.let { it to w } }
        if (those.isNotEmpty() && !reading) item(key = "workouts") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.weeks_workouts))
                RowGroup { those.sortedByDescending { (w, _) -> w.start }.forEach { (w, gave) -> row { Share(w, gave, measure) { n.push(Route.Workout(w.start)) } } } }
            }
        }
        item(key = "months") {
            RowGroup {
                row {
                    NavRow(stringResource(R.string.months_title), stringResource(R.string.months_page), R.drawable.ic_calendar_today) { n.push(Route.TrainingMonths(sport, if (running) today else first.plusDays(6))) }
                }
            }
        }
    }
}

/** What the [week] came to by this [measure]. */
@Composable
private fun Total(week: TrainingWeeks.Week, running: Boolean, measure: TrainingWeeks.Measure) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    val none = if (running) R.string.ux_workouts_week_none else R.string.weeks_none
    Text(if (week.workouts.isEmpty()) stringResource(none) else worth(week, measure), style = Omb.text.figureL, color = Omb.colors.text)
    if (week.workouts.isNotEmpty()) Text(totalsLine(week.totals, withTime = measure != MINUTES), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

/** Whether what the last of the weeks came to is usual, and the weeks before it. */
@Composable
private fun AgainstOthers(page: TrainingPage, running: Boolean, measure: TrainingWeeks.Measure, onWeek: (LocalDate) -> Unit) {
    val c = Omb.colors
    val week = page.week
    val usual = remember(page, measure) { page.usual(measure) }
    WholeText(verdict(week, running, measure, usual), style = Omb.text.body, color = c.text)
    if (measure.isPartOf(week)) {
        val known = if (measure == FELT) counted(R.plurals.weeks_partly_rated, week.rated, week.workouts.size) else stringResource(R.string.weeks_partial, week.readPercent)
        Text(known, style = Omb.text.rowSub, color = c.textSecondary)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Bars(page.weeks, measure, usual.range, onWeek)
        FirstAndLast(page.weeks)
    }
    if (usual.range != null) LegendItem(c.move.copy(alpha = USUAL_ALPHA), stringResource(R.string.low_legend_usual))
    val notes = when (measure) {
        EFFORT -> listOf(R.string.weeks_how_effort, R.string.weeks_how_basis, R.string.weeks_how_usual, R.string.weeks_how_unread, R.string.weeks_how_limits)
        HARD_MINUTES -> listOf(R.string.weeks_how_hard, R.string.weeks_how_usual, R.string.weeks_how_unread, R.string.weeks_how_limits_time)
        MINUTES -> listOf(R.string.weeks_how_usual, R.string.weeks_how_limits_time)
        FELT -> listOf(R.string.felt_how_points, R.string.weeks_how_usual, R.string.weeks_how_unrated, R.string.weeks_how_limits_time)
    }
    Explain(*notes.map { stringResource(it) }.toTypedArray())
}

/** The weeks up to this one, and what is [usual] in them. */
@Composable
private fun Bars(weeks: List<TrainingWeeks.Week>, measure: TrainingWeeks.Measure, usual: IntRange?, onWeek: (LocalDate) -> Unit) = PeriodBars(
    values = weeks.map(measure::of),
    name = stringResource(R.string.weeks_chart, name(measure)),
    says = { i ->
        weeks.getOrNull(i)?.let { week ->
            val worth = if (week.workouts.isEmpty()) stringResource(R.string.weeks_none) else worth(week, measure)
            stringResource(R.string.today_sub, dates(week), if (measure.isPartOf(week)) stringResource(R.string.weeks_at_least, worth) else worth)
        }
    },
    onOpen = { i -> onWeek(weeks[i].window.start) },
    usual = usual,
)

/** Why nothing is told of the heart rate, and what to do about it. */
@Composable
private fun NoHeart(zonesKnown: Boolean, onProfile: () -> Unit) = DetailCard {
    Text(stringResource(if (zonesKnown) R.string.weeks_only_time else R.string.effort_no_zones), style = Omb.text.body, color = Omb.colors.textSecondary)
    if (!zonesKnown) PillButton(stringResource(R.string.effort_open_profile), onProfile, style = PillStyle.TONAL)
}

/** The time in each zone, of the last of the [weeks] and of all of them. */
@Composable
private fun ZonesCard(weeks: List<TrainingWeeks.Week>, running: Boolean) {
    val c = Omb.colors
    val names = listOf(R.string.weeks_zones_below) + ZONE_NAMES + R.string.weeks_no_heart
    // The harder the darker, and what nobody read in grey.
    val colors = listOf(c.move.copy(alpha = 0.12f)) + ZONE_NAMES.indices.map { shade(it) } + c.textSecondary.copy(alpha = 0.35f)
    val week = parts(weeks.takeLast(1))
    val all = parts(weeks)
    // A week without training has nothing to say of its own.
    val both = week.sum() > 0
    val ofWeek = Shares.percents(week)
    val ofAll = Shares.percents(all)
    DetailCard {
        CardHeader(stringResource(R.string.weeks_zones))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (both) ZoneBar(if (running) stringResource(R.string.today_this_week) else dates(weeks.last()), said = false, week, ofWeek, colors)
            ZoneBar(stringResource(R.string.weeks_zones_all, weeks.size), said = !both, all, ofAll, colors)
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            names.indices.filter { ofWeek[it] > 0 || ofAll[it] > 0 }.forEach { i ->
                if (both) {
                    ZoneLine(colors[i], stringResource(names[i]), stringResource(R.string.weeks_zones_row, time(week[i]), ofAll[i], weeks.size), ofWeek[i])
                } else {
                    ZoneLine(colors[i], stringResource(names[i]), time(all[i]), ofAll[i])
                }
            }
        }
        Explain(stringResource(R.string.weeks_how_zones), stringResource(R.string.weeks_how_split), stringResource(R.string.weeks_how_percent))
    }
}

private val ZONE_NAMES = listOf(R.string.workouts_zone_1, R.string.workouts_zone_2, R.string.workouts_zone_3, R.string.workouts_zone_4, R.string.workouts_zone_5)

/** The seconds of [weeks] below the zones, in each of them, and without a heart rate. */
private fun parts(weeks: List<TrainingWeeks.Week>): List<Int> =
    listOf(weeks.sumOf { it.below }) + ZONE_NAMES.indices.map { i -> weeks.sumOf { it.zoneSeconds[i] } } + weeks.sumOf { it.unread }

/** Time in a zone that may be too short for a minute, and still a part of the whole. */
@Composable
private fun time(seconds: Int): String = if (seconds in 1 until 60) stringResource(R.string.bed_under_a_minute) else hm(seconds / 60)

/** The parts that come to at least one in a hundred, side by side. The [name] is [said] too where the lines under the bar don't say what they are of. */
@Composable
private fun ZoneBar(name: String, said: Boolean, seconds: List<Int>, percents: List<Int>, colors: List<Color>) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(name, if (said) Modifier else Modifier.forTheEye(), style = Omb.text.meta, color = Omb.colors.textSecondary)
    ShareBar(seconds.mapIndexed { i, s -> (if (percents[i] > 0) s.toFloat() else 0f) to colors[i] }, height = 14.dp, gap = 2.dp, roundEach = false)
}

/** "Zone 1", "10 min · 2% over the 12 weeks" and, at the end, "25%". */
@Composable
private fun ZoneLine(color: Color, name: String, about: String, percent: Int) =
    Row(Modifier.fillMaxWidth().saidAsOne(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Swatch(color)
        TextWithSide(
            Modifier.weight(1f), below = 0.dp,
            side = { Text(stringResource(R.string.workouts_zone_percent, percent), style = Omb.text.figureS.copy(fontSize = 18.sp), color = Omb.colors.text) },
        ) {
            Column {
                WholeText(name, style = Omb.text.rowTitle, color = Omb.colors.text)
                WholeText(about, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
        }
    }

/** What the workout [w] brought to its week. */
@Composable
private fun Share(w: HealthStore.Workout, gave: TrainingWeeks.Workout, measure: TrainingWeeks.Measure, onOpen: () -> Unit) {
    val sport = Sports.of(w)
    val value = measure.of(gave)
    val rating = gave.rating?.takeIf { measure == FELT }?.let { stringResource(R.string.weeks_rating, it) }
    FigureRow(
        stringResource(sport.nameRes),
        listOfNotNull(dayName(w.start), hm(w.seconds() / 60).takeIf { measure != MINUTES }, rating).joinToString("\u00A0· "),
        value?.let { told(it, measure) } ?: unknown(measure),
        style = if (value != null) Omb.text.figureS.copy(fontSize = 18.sp) else Omb.text.rowSub,
        color = if (value != null) Omb.colors.text else Omb.colors.textSecondary,
        onClick = onOpen,
        leading = { IconTile(sportIcon(sport)) },
    )
}

// ---------------------------------------------------------------- Words

/** "3 workouts · 2h 49m · 13.7 km": what a week or a month adds up to. */
@Composable
internal fun totalsLine(t: WorkoutLog.Totals, withTime: Boolean): String = listOfNotNull(
    counted(R.plurals.traxk_workouts_count, t.count),
    if (withTime) hm(t.seconds / 60) else null,
    t.meters?.let { stringResource(R.string.workouts_value_km, km(it)) },
    if (withTime) null else t.kcal?.let { stringResource(R.string.workouts_value_kcal, count(it)) },
).joinToString("\u00A0· ")

@Composable
private fun dates(week: TrainingWeeks.Week): String = dateRange(week.window.start, week.window.end)

@Composable
private fun name(measure: TrainingWeeks.Measure): String = stringResource(
    when (measure) {
        EFFORT -> R.string.live_effort
        MINUTES -> R.string.workouts_time
        HARD_MINUTES -> R.string.weeks_hard
        FELT -> R.string.felt_title
    },
)

private val TrainingWeeks.Measure.ofTheHeart get() = this == EFFORT || this == HARD_MINUTES
private val TrainingWeeks.Measure.inPoints get() = this == EFFORT || this == FELT

/** Whether what the [week] came to is known only in part, and so was at least that. */
private fun TrainingWeeks.Measure.isPartOf(week: TrainingWeeks.Week) = of(week) != null && !whole(week)

/** What a week with workouts came to, or that nobody knows. */
@Composable
private fun worth(week: TrainingWeeks.Week, measure: TrainingWeeks.Measure): String = measure.of(week)?.let { told(it, measure) } ?: unknown(measure)

@Composable
private fun unknown(measure: TrainingWeeks.Measure): String = stringResource(if (measure == FELT) R.string.weeks_no_rating else R.string.weeks_no_heart)

/** "218 points" or "55 min". */
@Composable
private fun told(value: Int, measure: TrainingWeeks.Measure): String = if (measure.inPoints) counted(R.plurals.effort_points, value) else hm(value)

/** Where the [week] is against what is [usual], or how many weeks are missing to say it. */
@Composable
private fun verdict(week: TrainingWeeks.Week, running: Boolean, measure: TrainingWeeks.Measure, usual: TrainingWeeks.Usual): String {
    val range = usual.range ?: return counted(if (running) R.plurals.weeks_missing else R.plurals.weeks_were_missing, usual.missing)
    val high = told(range.last, measure)
    val low = if (measure.inPoints) count(range.first) else startOfRange(hm(range.first), high)
    val between = if (range.first == 0) stringResource(R.string.weeks_range_to, high) else stringResource(R.string.weeks_range, low, high)
    val says = when (TrainingWeeks.position(week, running, measure, range)) {
        null -> R.string.weeks_usual
        Position.BELOW -> R.string.weeks_below
        Position.WITHIN -> R.string.weeks_within
        Position.ABOVE -> if (running) R.string.weeks_already_above else R.string.weeks_above
    }
    return stringResource(says, between)
}
