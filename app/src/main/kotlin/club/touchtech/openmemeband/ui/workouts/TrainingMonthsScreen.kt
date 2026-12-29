package club.touchtech.openmemeband.ui.workouts

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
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
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.WorkoutLog
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.PageCards
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.today.monthFormat
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.LocalDate
import java.time.YearMonth

/** The months of a chart: the one shown, and those before it. */
internal const val MONTHS = 12

/** What the months are told by. */
private enum class Told(@param:StringRes val title: Int) { DISTANCE(R.string.h_distance), TIME(R.string.workouts_time), COUNT(R.string.h_workouts) }

/**
 * What each month of training came to, of one [sport], by its name in `Sports`, or of all, and how high the heart rate of its runs was at the same pace.
 * It opens on the month that holds [day].
 */
@Composable
fun TrainingMonthsScreen(sport: String?, day: LocalDate?, health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val all by health.workouts.collectAsStateWithLifecycle()
    var told by rememberSaveable { mutableStateOf(Told.DISTANCE) }
    val sports = remember(all) { all.orEmpty().groupBy { Sports.of(it).name } }
    // Whoever does one sport alone has no use for a page of all of them.
    val name = sport ?: sports.keys.singleOrNull()
    PeriodPages(Period.MONTH, stringResource(R.string.months_title), opened = day) { first, running, onMonth ->
        val workouts = all?.let { if (name == null) it else sports[name].orEmpty() } ?: return@PeriodPages
        MonthPage(vm, workouts, workouts.firstOrNull()?.takeIf { name != null }?.let(Sports::of), first, running, told, { told = it }, onMonth)
    }
}

/** The month that begins on [first] and those before it, by the [workouts] of one [sport], or of all when it is null. */
@Composable
private fun MonthPage(
    vm: WorkoutsViewModel, workouts: List<HealthStore.Workout>, sport: Sports.Sport?, first: LocalDate, running: Boolean,
    chosen: Told, onTold: (Told) -> Unit, onMonth: (LocalDate) -> Unit,
) {
    val n = nav
    val zone = currentZone()
    val log = remember(workouts, zone) { workouts.log(zone) }
    val months = remember(log, first) { WorkoutLog.months(log, first, MONTHS) }
    val inside = remember(months, workouts) { months.flatMapTo(HashSet()) { it.ids }.let { ids -> workouts.filter { it.start in ids } } }
    val level = sport?.level == true
    // What the workouts before a sync came to stays until the new ones are gone through.
    val pulses = remember(vm, workouts, first, zone) { if (level) vm.heartByMonth(workouts, first, zone) else null }
    val hearts = pulses?.collectAsStateWithLifecycle(null)?.value
    PageCards {
        if (inside.isEmpty()) {
            item(key = "empty") { EmptyCard(stringResource(R.string.months_empty, MONTHS), stringResource(R.string.months_empty_text)) }
            return@PageCards
        }
        // Kilometres of a run and of a ride add up to nobody's distance.
        val ways = if (sport?.distance == true) Told.entries else Told.entries - Told.DISTANCE
        val told = chosen.takeIf { it in ways } ?: Told.TIME
        item(key = "told") { ChoicePills(ways.map { it to stringResource(it.title) }, told, onSelect = onTold) }
        item(key = "total") {
            DetailCard {
                Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    TileTitle(sport?.let { sportIcon(it) } ?: R.drawable.ic_nav_workouts, stringResource(sport?.nameRes ?: R.string.weeks_all), Omb.colors.move, Omb.colors.text)
                    Total(months.last().totals, running, told)
                }
                AgainstBefore(log, months, running, told, onMonth)
            }
        }
        if (hearts != null) item(key = "heart") { HeartByMonthCard(hearts, treadmill = sport?.outdoor == false) }
        if (sport == null) item(key = "sports") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle(stringResource(R.string.months_sports, MONTHS))
                RowGroup {
                    inside.groupBy { Sports.of(it) }.mapValues { (_, those) -> WorkoutLog.total(those.log(zone)) }.entries.sortedByDescending { it.value.seconds }
                        .forEach { (one, total) -> row { SportRow(one, total) { n.push(Route.TrainingMonths(one.name, first)) } } }
                }
            }
        }
    }
}

/** What a month came to, [told] by one measure, and by the others under it. */
@Composable
private fun Total(month: WorkoutLog.Totals, running: Boolean, told: Told) = Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(if (running && month.count == 0) stringResource(R.string.ux_workouts_week_none) else says(month, told), style = Omb.text.figureL, color = Omb.colors.text)
    if (month.count > 0) Text(besides(month, told), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

/** The month before the last of the [months], and what all of them came to. */
@Composable
private fun AgainstBefore(log: List<WorkoutLog.Entry>, months: List<WorkoutLog.Month>, running: Boolean, told: Told, onMonth: (LocalDate) -> Unit) {
    val c = Omb.colors
    val today = currentDate()
    val before = remember(log, months, running, today) {
        // One still under way has had only some of its days.
        if (running) WorkoutLog.sameDaysBefore(log, today) else months[months.lastIndex - 1].let { WorkoutLog.Before(it.month.atEndOfMonth(), it.totals) }
    }
    val sum = remember(log, months) { months.flatMapTo(HashSet()) { it.ids }.let { ids -> WorkoutLog.total(log.filter { it.id in ids }) } }
    Text(
        stringResource(if (before.whole) R.string.months_before else R.string.months_same_day, says(before.totals, told).insideText()),
        style = Omb.text.body, color = c.text,
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PeriodBars(
            values = months.map { if (it.totals.count == 0) 0 else told.of(it.totals) },
            name = stringResource(R.string.months_chart, stringResource(told.title)),
            says = { i -> months.getOrNull(i)?.let { stringResource(R.string.today_sub, shortName(it.month), says(it.totals, told)) } },
            onOpen = { i -> onMonth(months[i].month.atDay(1)) },
        )
        LabelsAlong(listOf(months.first(), months.last()).map { shortName(it.month) }, Omb.text.meta, c.textSecondary)
    }
    Note(stringResource(R.string.months_sum, months.size, totalsLine(sum, withTime = true)))
    Explain(*listOfNotNull(R.string.months_how_running.takeIf { running }, R.string.months_how_same).map { stringResource(it) }.toTypedArray())
}

/** What a sport came to in all the months. */
@Composable
private fun SportRow(sport: Sports.Sport, total: WorkoutLog.Totals, onOpen: () -> Unit) {
    val far = if (sport.distance) worth(total, Told.DISTANCE) else null
    FigureRow(
        stringResource(sport.nameRes),
        listOfNotNull(worth(total, Told.COUNT), worth(total, Told.TIME).takeIf { far != null }).joinToString("\u00A0· "),
        far ?: hm(total.seconds / 60),
        onClick = onOpen,
        leading = { IconTile(sportIcon(sport)) },
    )
}

// ---------------------------------------------------------------- Words

/** "Dez. de 2026", at the ends of an axis and first in what a touched bar tells. */
@Composable
internal fun shortName(month: YearMonth): String = monthFormat(uiLocale(), short = true).format(month).firstInText()

/** What they add up to by this measure; null when nobody knows. */
private fun Told.of(totals: WorkoutLog.Totals): Int? = when (this) {
    Told.DISTANCE -> totals.meters
    Told.TIME -> totals.seconds
    Told.COUNT -> totals.count
}

@Composable
private fun worth(totals: WorkoutLog.Totals, told: Told): String? = told.of(totals)?.let {
    when (told) {
        Told.DISTANCE -> stringResource(R.string.workouts_value_km, km(it))
        Told.TIME -> hm(it / 60)
        Told.COUNT -> counted(R.plurals.traxk_workouts_count, it)
    }
}

/** The same, or in words why there's no number. */
@Composable
private fun says(totals: WorkoutLog.Totals, told: Told): String =
    if (totals.count == 0) stringResource(R.string.weeks_none) else worth(totals, told) ?: stringResource(R.string.months_no_distance)

/** What else they add up to: "3 workouts · 2h 49m · 900 kcal" beside a distance. */
@Composable
private fun besides(totals: WorkoutLog.Totals, told: Told): String {
    val rest = Told.entries.asReversed().filter { it != told }.mapNotNull { worth(totals, it) }
    return (rest + listOfNotNull(totals.kcal?.let { stringResource(R.string.workouts_value_kcal, count(it)) })).joinToString("\u00A0· ")
}
