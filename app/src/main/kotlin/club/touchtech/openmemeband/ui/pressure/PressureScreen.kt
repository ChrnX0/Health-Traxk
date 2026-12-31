package club.touchtech.openmemeband.ui.pressure

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.PressureReminder
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.source
import club.touchtech.openmemeband.omron.comesByItself
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.HomePressure.LeftOut
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.alerts.rememberNoticeAccess
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.FitText
import club.touchtech.openmemeband.ui.components.InfoChip
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.omron.inShort
import club.touchtech.openmemeband.ui.settings.AppChoice
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.Figures
import club.touchtech.openmemeband.ui.settings.PAGE
import club.touchtech.openmemeband.ui.settings.Reach
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.settings.TOGETHER
import club.touchtech.openmemeband.ui.settings.dateText
import club.touchtech.openmemeband.ui.settings.externalName
import club.touchtech.openmemeband.ui.settings.externalText
import club.touchtech.openmemeband.ui.settings.number
import club.touchtech.openmemeband.ui.settings.otherAppName
import club.touchtech.openmemeband.ui.settings.whyApart
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.CardHeader
import club.touchtech.openmemeband.ui.today.HealthReportSheet
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.workouts.Measure
import club.touchtech.openmemeband.ui.workouts.MeasureGrid
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** As [ExternalKinds][club.touchtech.openmemeband.health.ExternalKinds] calls it. */
internal const val PRESSURE = "pressure"

/**
 * The blood pressure, of the own monitor and of other apps: the last reading, the average of its week held against the limit of the guidelines, a chart
 * and the readings themselves. A reading alone says little, so what is told of it is only the number, unless it is very high.
 */
@Composable
internal fun PressureScreen(health: HealthViewModel = viewModel(), offerWeek: Boolean = false) {
    val navigator = nav
    val others by health.others.collectAsStateWithLifecycle()
    val stored by health.changes.collectAsStateWithLifecycle()
    val zone = currentZone()
    val today = currentDate()
    var reach by rememberSaveable { mutableStateOf(Reach.MONTH) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var reporting by rememberSaveable { mutableStateOf<PressureAsked?>(null) }
    var choosing by rememberSaveable { mutableStateOf<Choosing?>(null) }
    val pressures by produceState<Pressures?>(null, others.version, stored, today, zone) { value = health.pressures(today, zone) }
    LaunchedEffect(Unit) { health.readOthers() }
    val features = LocalContext.current.features
    val begun by features.pressureWeek.week.collectAsStateWithLifecycle()
    val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(rememberMillis(60_000)), zone)
    val looked = rememberWeek(features.pressureWeek, begun, others.version, stored, now)
    val notices = rememberNoticeAccess { PressureReminder.allowed(it) }
    val monitor by features.health.omron.getValue(OmronModel.PRESSURE).state.collectAsStateWithLifecycle()
    val watch by features.health.omronWatch.getValue(OmronModel.PRESSURE).state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    val apps = pressures?.sources.orEmpty()
    val app = chosen?.takeIf { it in apps } ?: apps.firstOrNull()
    val mine = app?.let { pressures?.of(it) }
    val week = looked?.week
    var toTop by remember { mutableStateOf(false) }
    // Who came to set up a week finds its choice open, once: the offer itself may be the last card, under all the readings.
    var offered by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(looked != null) {
        if (!offerWeek || offered || looked == null) return@LaunchedEffect
        offered = true
        if (week == null) choosing = Choosing.NEW
    }
    LaunchedEffect(toTop, week != null) {
        if (!toTop || week == null) return@LaunchedEffect
        list.animateScrollToItem(0)
        toTop = false
    }
    fun keep(chosen: Week?) {
        // It is the first card of the page, and what begins it may be the last.
        toTop = chosen != null
        choosing = null
        features.pressureWeek.keep(chosen)
        if (chosen?.reminds == true && !notices.given) notices.ask(false)
    }
    val weekCard: LazyListScope.() -> Unit = {
        if (week != null) card("week") {
            val steps = WeekSteps(
                change = { choosing = Choosing.CHANGE }, another = { choosing = Choosing.NEW }, monitor = { navigator.push(Route.Omron(OmronModel.PRESSURE)) }, keep = { keep(it) },
            )
            val how = when {
                monitor.comesByItself(watch) -> Monitor.ALONE
                monitor.paired -> Monitor.READ
                apps.all { it == OmronModel.PRESSURE.source } -> Monitor.PAIR
                else -> Monitor.NOT_NEEDED
            }
            WeekCard(week, now, how, notices, steps)
        }
    }
    val offer: LazyListScope.() -> Unit = { if (week == null) card("offer") { WeekOffer { choosing = Choosing.NEW } } }
    PushedScreen(externalName(PRESSURE), onBack = { navigator.back() }, state = list, gap = 0.dp) {
        if (pressures == null || looked == null) return@PushedScreen
        if (app == null || mine == null) {
            weekCard()
            if (week == null) card("none") { EmptyCard(stringResource(R.string.omron_user_none), stringResource(R.string.bp_none_from)) }
            offer()
            card("how") { HowToMeasure() }
            return@PushedScreen
        }
        val seen = mine.seen(reach)
        if (!mine.alarming) weekCard()
        if (apps.size > 1) card("who") { AppChoice(apps, app) { chosen = it } }
        card("last") { LastCard(mine, zone) }
        if (mine.alarming) {
            card("alarm") {
                StatusBanner(Tone.ERROR, Indicator.ATTENTION, stringResource(R.string.bp_alarm), stringResource(R.string.bp_alarm_sub), null, {}, Modifier.saidAsOne())
            }
            weekCard()
        }
        card("average") { AverageCard(mine.week) { reporting = PressureAsked(app, mine.week.to) } }
        if (!mine.week.enough) offer()
        card("reach") { Segmented(Reach.entries.map { it to stringResource(it.label) }, reach, { reach = it }) }
        card("chart") { ChartCard(seen, reach) }
        if (seen.places.isNotEmpty()) {
            card("title") { SectionTitle(stringResource(R.string.hcx_readings)) }
            rowItems(seen.places.take(shown), key = { "reading-${mine.rows[it].uid}" }, gap = CARD_GAP) { i ->
                val row = mine.rows[i]
                FigureRow(dateText(row, zone), notes(row, mine.leftOut[i], app == TOGETHER), externalText(PRESSURE, row.value, row.value2))
            }
            if (seen.places.size > shown) card("more") { PillButton(stringResource(R.string.hcx_more), { shown += PAGE }, Modifier.fillMaxWidth(), style = PillStyle.TONAL) }
        }
        if (mine.week.enough) offer()
        card("how") { HowToMeasure() }
        card("why") {
            val clock = timeFormat()
            val hours = listOf(HomePressure.DAY_STARTS, HomePressure.MORNING_ENDS, HomePressure.EVENING_STARTS).map { it.format(clock) }
            val how = listOf(stringResource(R.string.bp_calc_week, *hours.toTypedArray())) +
                (listOf(R.string.bp_calc_out, R.string.bp_calc_limit, R.string.bp_calc_wrist, R.string.bp_calc_doctor) + whyApart(app)).map { stringResource(it) }
            Explain(*how.toTypedArray(), modifier = Modifier.onPage())
        }
    }
    reporting?.let { HealthReportSheet(health, it) { reporting = null } }
    // Once the page has looked: before that a week under way would be chosen as a new one.
    choosing?.takeIf { looked != null }?.let { which ->
        WeekSheet(week.takeIf { which == Choosing.CHANGE }, begun, now, notices, onKeep = { keep(it) }, onDismiss = { choosing = null })
    }
}

/** Whether the sheet of the week changes the one under way or begins another. */
private enum class Choosing { NEW, CHANGE }

/** What the page found when it looked for a [week] of measurements: there may be none. */
private class Looked(val week: WeekSoFar?)

/** The week that was [begun], by [now] and with all that was measured in it, or null before the page has looked. One of long ago is none. */
@Composable
private fun rememberWeek(reminder: PressureReminder, begun: Week?, others: Long, stored: Long, now: LocalDateTime): Looked? {
    val looked by produceState<Looked?>(null, begun, others, stored, now) {
        val progress = begun?.let { withContext(Dispatchers.IO) { reminder.progress(it.plan, now) } }
        value = Looked(if (begun == null || progress == null || progress.gone) null else WeekSoFar(begun, progress))
    }
    return looked
}

/** The last number of all, whoever measured it. */
@Composable
private fun LastCard(mine: PressureReadings, zone: ZoneId) = SettingsCard(null) {
    val last = mine.rows.first()
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FitText(externalText(PRESSURE, last.value, last.value2), Omb.text.figureM, Omb.colors.text)
        val about = listOfNotNull(otherAppName(last.app), dateText(last, zone, inside = true), notes(last, mine.leftOut.first(), named = false))
        Text(about.joinToString(DOT), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

/** What else there is to say of a reading, and why the average goes without it, if it does. */
@Composable
private fun notes(row: ExternalRow, out: LeftOut?, named: Boolean): String? = buildList {
    if (named) add(otherAppName(row.app))
    row.value3?.let { add(stringResource(R.string.bp_pulse, it.roundToInt())) }
    row.inShort.forEach { add(stringResource(it)) }
    if (out == LeftOut.UNLIKELY) add(stringResource(R.string.bp_unlikely))
    if (out != null) add(stringResource(R.string.bp_out))
}.joinToString(DOT).ifEmpty { null }

/** Between two things said of the same, the first held to the dot when the line breaks. */
internal const val DOT = "\u00A0· "

@Composable
private fun pressureText(average: HomePressure.Average): String = externalText(PRESSURE, average.systolic.toDouble(), average.diastolic.toDouble())

/** The average of the week that ends with the last reading and, once there is enough for one, what the guidelines say of it. */
@Composable
private fun AverageCard(week: HomePressure.Period, onReport: () -> Unit) = SettingsCard(null) {
    val c = Omb.colors
    val all = week.all
    CardHeader(stringResource(R.string.bp_average), dateRange(week.from, week.to))
    when {
        all == null -> BodyNote(stringResource(R.string.bp_none_counts))
        all.readings == 1 -> BodyNote(stringResource(R.string.bp_only_one))
        else -> {
            Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    // One line that shrinks: at the largest text the two pressures were torn in the middle.
                    FitText(pressureText(all), Omb.text.figureL, c.text)
                    if (week.enough) {
                        InfoChip(
                            stringResource(if (all.high) R.string.bp_high else R.string.bp_normal),
                            container = if (all.high) c.sunContainer else c.mintContainer, content = if (all.high) c.onSunContainer else c.onMintContainer,
                        )
                    }
                }
                Text(
                    stringResource(R.string.occ_times_in_days, counted(R.plurals.count_measured, all.readings), counted(R.plurals.count_days, week.days)),
                    style = Omb.text.body, color = c.text,
                )
                val says = when {
                    week.enough && all.high -> R.string.bp_high_sub
                    week.enough -> R.string.bp_normal_sub
                    all.high -> R.string.bp_so_far_high
                    else -> R.string.bp_so_far_normal
                }
                BodyNote(stringResource(says))
            }
            if (!week.enough) {
                if (all.readings < week.needed) SoFar(R.string.bp_measured, all.readings, week.needed)
                if (week.wholeDays < HomePressure.DAYS) SoFar(R.string.bp_whole_days, week.wholeDays, HomePressure.DAYS)
            }
            val parts = listOf(R.string.bp_morning to week.morning, R.string.bp_evening to week.evening).mapNotNull { (name, of) ->
                of?.let { Measure(stringResource(name), pressureText(it), counted(R.plurals.count_measured, it.readings)) }
            }
            val pulse = all.pulse?.let { Measure(stringResource(R.string.omron_pulse), stringResource(R.string.today_bpm_value, it)) }
            MeasureGrid(parts + listOfNotNull(pulse), 3, c.textSecondary, c.text, rowGap = 12.dp, colGap = 16.dp)
        }
    }
    week.leftOut[LeftOut.BADLY_TAKEN]?.let { BodyNote(counted(R.plurals.bp_out_badly, it)) }
    week.leftOut[LeftOut.UNLIKELY]?.let { BodyNote(counted(R.plurals.bp_out_unlikely, it)) }
    PillButton(stringResource(R.string.bp_report), onReport, style = PillStyle.TONAL, icon = R.drawable.ic_ios_share)
}

/** How many there are of what an average needs. */
@Composable
private fun SoFar(name: Int, there: Int, needed: Int) = BothEnds(
    Modifier.saidAsOne(),
    start = { Text(stringResource(name), style = Omb.text.body, color = Omb.colors.text) },
    end = { Text(stringResource(R.string.bp_so_far, there, needed), style = Omb.text.rowTitle, color = Omb.colors.text) },
)

/** The averages of each day, or in a year of each week, and what the readings behind them say together. */
@Composable
private fun ChartCard(seen: PressureReadings.Seen, reach: Reach) {
    if (seen.places.isEmpty()) return EmptyCard(stringResource(R.string.hcx_nothing_here))
    SettingsCard(null) {
        val average = seen.average
        if (average == null) {
            BodyNote(stringResource(R.string.bp_none_counts))
            return@SettingsCard
        }
        CardHeader(stringResource(if (reach.step == 1) R.string.bp_by_day else R.string.bp_by_week))
        PressureChart(seen.points)
        BodyNote(stringResource(R.string.bp_limits))
        if (average.readings > 1) {
            Figures(
                stringResource(R.string.hcx_average) to pressureText(average),
                stringResource(R.string.bp_first) to span(seen.systolic),
                stringResource(R.string.bp_second) to span(seen.diastolic),
            )
        }
        if (reach.step == 1) BodyNote(stringResource(R.string.hcx_days_with, seen.days, counted(R.plurals.count_days, reach.count)))
    }
}

@Composable
private fun span(of: ClosedRange<Double>): String = rangeText(number(of.start, 0), number(of.endInclusive, 0))

@Composable
private fun HowToMeasure() = Explain(
    stringResource(R.string.bp_how_days), stringResource(R.string.bp_how_before), stringResource(R.string.bp_how_rest), stringResource(R.string.bp_how_sit),
    stringResource(R.string.bp_how_arm), modifier = Modifier.onPage(), label = stringResource(R.string.bp_how),
)
