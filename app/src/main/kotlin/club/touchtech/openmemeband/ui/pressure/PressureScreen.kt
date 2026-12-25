package club.touchtech.openmemeband.ui.pressure

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.HomePressure.LeftOut
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.Indicator
import club.touchtech.openmemeband.ui.components.InfoChip
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.StatusBanner
import club.touchtech.openmemeband.ui.components.Tone
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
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
import java.time.ZoneId
import kotlin.math.roundToInt

/** As [ExternalKinds][club.touchtech.openmemeband.health.ExternalKinds] calls it. */
internal const val PRESSURE = "pressure"

/**
 * The blood pressure, of the own monitor and of other apps: the last reading, the average of its week held against the limit of the guidelines, a chart
 * and the readings themselves. A reading alone says little, so what is told of it is only the number, unless it is very high.
 */
@Composable
internal fun PressureScreen(health: HealthViewModel = viewModel()) {
    val navigator = nav
    val others by health.others.collectAsStateWithLifecycle()
    val stored by health.changes.collectAsStateWithLifecycle()
    val zone = currentZone()
    val today = currentDate()
    var reach by rememberSaveable { mutableStateOf(Reach.MONTH) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var reporting by rememberSaveable { mutableStateOf<PressureAsked?>(null) }
    val pressures by produceState<Pressures?>(null, others.version, stored, today, zone) { value = health.pressures(today, zone) }
    LaunchedEffect(Unit) { health.readOthers() }
    val apps = pressures?.sources.orEmpty()
    val app = chosen?.takeIf { it in apps } ?: apps.firstOrNull()
    val mine = remember(pressures, app) { app?.let { pressures?.of(it) } }
    val seen = remember(mine, reach, today) { mine?.seen(reach, today) }
    PushedScreen(externalName(PRESSURE), onBack = { navigator.back() }) {
        if (pressures == null) return@PushedScreen
        if (app == null || mine == null || seen == null) {
            item(key = "none") { SettingsCard(stringResource(R.string.omron_user_none)) {} }
            item(key = "how") { HowToMeasure() }
            return@PushedScreen
        }
        if (apps.size > 1) item(key = "who") { AppChoice(apps, app) { chosen = it } }
        item(key = "last") { LastCard(mine, zone) }
        if (mine.alarming) {
            item(key = "alarm") {
                StatusBanner(Tone.ERROR, Indicator.DOT, stringResource(R.string.bp_alarm), stringResource(R.string.bp_alarm_sub), null, {}, Modifier.saidAsOne())
            }
        }
        item(key = "average") { AverageCard(mine.week) { reporting = PressureAsked(app, mine.week.to) } }
        item(key = "reach") { Segmented(Reach.entries.map { it to stringResource(it.label) }, reach, { reach = it }) }
        item(key = "chart") { ChartCard(seen, reach) }
        if (seen.places.isNotEmpty()) {
            item(key = "title") { SectionTitle(stringResource(R.string.hcx_readings)) }
            item(key = "readings") {
                RowGroup {
                    seen.places.take(shown).forEach { i ->
                        row {
                            val row = mine.rows[i]
                            FigureRow(dateText(row, zone), notes(row, mine.leftOut[i], app == TOGETHER), externalText(PRESSURE, row.value, row.value2), Omb.text.rowTitle)
                        }
                    }
                }
            }
            if (seen.places.size > shown) item(key = "more") { PillButton(stringResource(R.string.hcx_more), { shown += PAGE }) }
        }
        item(key = "how") { HowToMeasure() }
        item(key = "why") {
            val clock = timeFormat()
            val hours = listOf(HomePressure.DAY_STARTS, HomePressure.MORNING_ENDS, HomePressure.EVENING_STARTS).map { it.format(clock) }
            val how = listOf(stringResource(R.string.bp_calc_week, *hours.toTypedArray())) +
                (listOf(R.string.bp_calc_out, R.string.bp_calc_limit, R.string.bp_calc_wrist, R.string.bp_calc_doctor) + whyApart(app)).map { stringResource(it) }
            Explain(*how.toTypedArray(), modifier = Modifier.onPage())
        }
    }
    reporting?.let { HealthReportSheet(health, it) { reporting = null } }
}

/** The last number of all, whoever measured it. */
@Composable
private fun LastCard(mine: PressureReadings, zone: ZoneId) = SettingsCard(null) {
    val last = mine.rows.first()
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(externalText(PRESSURE, last.value, last.value2), style = Omb.text.figureM, color = Omb.colors.text)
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
                    Text(pressureText(all), style = Omb.text.figureL, color = c.text)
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
    if (seen.places.isEmpty()) return SettingsCard(stringResource(R.string.hcx_nothing_here)) {}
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
