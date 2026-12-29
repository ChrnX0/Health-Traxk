package club.touchtech.openmemeband.ui.weight

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.HomePressure
import club.touchtech.openmemeband.protocol.activity.ScaleTrend
import club.touchtech.openmemeband.ui.components.BothEnds
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.InfoChip
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.pressure.DOT
import club.touchtech.openmemeband.ui.settings.AppChoice
import club.touchtech.openmemeband.ui.settings.BodyNote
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
import club.touchtech.openmemeband.ui.today.ShareBar
import club.touchtech.openmemeband.ui.today.Swatch
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.shortDate
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.workouts.Measure
import club.touchtech.openmemeband.ui.workouts.MeasureGrid
import java.time.LocalDate
import kotlin.math.abs

/**
 * The weight or, by its [kind], the body fat, of the own scale and of other apps: the last weighing, the trend and how it changed, what the weight is made of and the
 * weighings themselves. One weighing says little, and a change of the trend is told as one only when water, or an error of the scale, can't be all of it. Whether
 * it is good or bad is for the person to say.
 */
@Composable
internal fun ScaleScreen(kind: String, health: HealthViewModel = viewModel()) {
    val navigator = nav
    val others by health.others.collectAsStateWithLifecycle()
    val stored by health.changes.collectAsStateWithLifecycle()
    val zone = currentZone()
    val today = currentDate()
    var reach by rememberSaveable { mutableStateOf(Reach.MONTH) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    val scales by produceState<Scales?>(null, others.version, stored, today, zone) { value = health.scales(kind, today, zone) }
    LaunchedEffect(Unit) { health.readOthers() }
    val apps = scales?.sources.orEmpty()
    val app = chosen?.takeIf { it in apps } ?: apps.firstOrNull()
    val mine = app?.let { scales?.of(it) }
    PushedScreen(externalName(kind), onBack = { navigator.back() }, gap = 0.dp) {
        if (scales == null) return@PushedScreen
        if (app == null || mine == null) {
            card("none") { EmptyCard(stringResource(R.string.omron_user_none), stringResource(R.string.wt_none_from)) }
            card("how") { HowToWeigh() }
            return@PushedScreen
        }
        val seen = mine.seen(reach)
        if (apps.size > 1) card("who") { AppChoice(apps, app) { chosen = it } }
        card("last") {
            SettingsCard(null) {
                val last = mine.rows.first()
                Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(externalText(kind, last.value, null), style = Omb.text.figureM, color = Omb.colors.text)
                    val about = listOfNotNull(otherAppName(last.app), dateText(last, zone, inside = true), notes(mine, 0))
                    Text(about.joinToString(DOT), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                }
            }
        }
        card("reach") { Segmented(Reach.entries.map { it to stringResource(it.label) }, reach, { reach = it }) }
        card("trend") { TrendCard(kind, mine, seen, reach) }
        if (seen.parts != null) card("parts") { PartsCard(seen.parts, seen.partsChange) }
        if (seen.places.isNotEmpty()) {
            card("title") { SectionTitle(stringResource(R.string.hcx_readings)) }
            rowItems(seen.places.take(shown), key = { "weighing-${mine.rows[it].uid}" }, gap = CARD_GAP) { i ->
                val row = mine.rows[i]
                val about = listOfNotNull(if (app == TOGETHER) otherAppName(row.app) else null, notes(mine, i)).joinToString(DOT).ifEmpty { null }
                FigureRow(dateText(row, zone), about, externalText(kind, row.value, null))
            }
            if (seen.places.size > shown) card("more") { PillButton(stringResource(R.string.hcx_more), { shown += PAGE }, Modifier.fillMaxWidth(), style = PillStyle.TONAL) }
        }
        card("how") { HowToWeigh() }
        card("why") {
            val texts = listOfNotNull(
                R.string.wt_calc_trend, R.string.wt_calc_water.takeIf { kind == WEIGHT }, R.string.wt_calc_fat.takeIf { kind == BODY_FAT || seen.parts != null }, R.string.wt_calc_out,
                R.string.wt_calc_scales.takeIf { app == TOGETHER },
            ) + whyApart(app)
            Explain(stringResource(R.string.wt_calc_first, HomePressure.DAY_STARTS.format(timeFormat())), *texts.map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage())
        }
    }
}

/** What else there is to say of the weighing at [place]: its fat, and that the trend goes without it. */
@Composable
private fun notes(mine: ScaleReadings, place: Int): String? = listOfNotNull(
    mine.fatWith(place).takeIf { mine.kind == WEIGHT }?.let { stringResource(R.string.wt_with_fat, externalText(BODY_FAT, it, null)) },
    if (place in mine.leftOut) stringResource(R.string.wt_out) else null,
).joinToString(DOT).ifEmpty { null }

// ---------------------------------------------------------------- The trend

/** Where the trend stands, how it changed over the [reach] and the chart that shows it. */
@Composable
private fun TrendCard(kind: String, mine: ScaleReadings, seen: ScaleReadings.Seen, reach: Reach) {
    if (seen.places.isEmpty()) return EmptyCard(stringResource(R.string.hcx_nothing_here))
    SettingsCard(null) {
        CardHeader(stringResource(R.string.wt_trend))
        val now = seen.now
        if (now != null) {
            if (mine.hasTrend) Change(kind, now, seen) else BodyNote(stringResource(R.string.wt_only_one))
        }
        if (seen.leftOut > 0) BodyNote(counted(R.plurals.wt_left_out, seen.leftOut))
        if (now == null) return@SettingsCard
        val daily = reach.step == 1
        ScaleChart(kind, seen.points, mine.hasTrend, stringResource(if (daily) R.string.wt_each_day else R.string.wt_each_week))
        if (seen.lowest != null && seen.highest != null && seen.days > 1) {
            val ends = listOf(R.string.hcx_lowest to seen.lowest, R.string.hcx_highest to seen.highest)
            MeasureGrid(
                ends.map { (name, of) -> Measure(stringResource(name), told(kind, of.value), dayName(of.day)) },
                2, Omb.colors.textSecondary, Omb.colors.text, rowGap = 12.dp, colGap = 16.dp,
            )
        }
        if (daily) BodyNote(stringResource(R.string.hcx_days_with, seen.days, counted(R.plurals.count_days, reach.count)))
    }
}

/** What the trend is [now] and, once there are two ends to compare, whether it changed by more than it does by itself. */
@Composable
private fun Change(kind: String, now: ScaleTrend.Day, seen: ScaleReadings.Seen) = Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val c = Omb.colors
    val change = seen.change
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(told(kind, now.trend), style = Omb.text.figureL, color = c.text)
        if (change != null) InfoChip(stringResource(if (!seen.changed) R.string.wt_same else if (change.by < 0) R.string.wt_down else R.string.wt_up))
    }
    if (change == null || seen.margin == null) {
        seen.first?.let { BodyNote(stringResource(R.string.wt_no_change_yet, dayName(it.day, inside = true))) }
        return@Column
    }
    val since = shortDate(change.from.day)
    if (change.by == 0.0) {
        Text(stringResource(R.string.wt_no_difference, since), style = Omb.text.body, color = c.text)
        return@Column
    }
    val weight = kind == WEIGHT
    val says = if (weight) {
        val pace = change.pace?.takeIf { seen.changed }?.let { stringResource(if (it.monthly) R.string.wt_a_month else R.string.wt_a_week, told(kind, it.kilos)) }
        listOfNotNull(stringResource(R.string.hcx_change, signed(change.by), since), pace).joinToString(DOT)
    } else {
        stringResource(R.string.wt_from_to, told(kind, change.from.trend), told(kind, now.trend), since)
    }
    Text(says, style = Omb.text.body, color = c.text)
    val margin = if (weight) told(kind, seen.margin) else pluralStringResource(R.plurals.wt_points, seen.margin.toInt(), number(seen.margin, if (seen.margin % 1 == 0.0) 0 else 1))
    val why = when {
        weight -> if (seen.changed) R.string.wt_more_than_water else R.string.wt_may_be_water
        else -> if (seen.changed) R.string.wt_more_than_error else R.string.wt_may_be_error
    }
    BodyNote(stringResource(why, margin))
}

/** A figure that was worked out, to the tenth that the account goes by. */
@Composable
private fun told(kind: String, value: Double): String = externalText(kind, ScaleTrend.tenths(value), null)

@Composable
private fun signed(kilos: Double): String = (if (kilos < 0) "−" else "+") + told(WEIGHT, abs(kilos))

// ---------------------------------------------------------------- Fat and lean mass

/** The two parts of the weight, as a bar and in kilos, and how each [changed][change] where the fat has a trend. */
@Composable
private fun PartsCard(parts: ScaleTrend.Parts, change: ScaleTrend.PartsChange?) = SettingsCard(null) {
    val fat = Omb.colors.primary
    val lean = fat.copy(alpha = 0.3f)
    CardHeader(stringResource(R.string.wt_parts))
    ShareBar(listOf(parts.fat.toFloat() to fat, parts.lean.toFloat() to lean), height = 14.dp, gap = 2.dp, roundEach = false)
    PartLine(fat, stringResource(R.string.wt_fat), parts.fat, parts.percent, change?.since, change?.fat?.takeIf { change.fatChanged })
    PartLine(lean, stringResource(R.string.hcx_k_lean_mass), parts.lean, 100 - parts.percent, change?.since, change?.lean?.takeIf { change.leanChanged })
    BodyNote(stringResource(R.string.wt_lean_is))
    if (change != null) BodyNote(stringResource(R.string.wt_parts_margin, told(WEIGHT, change.fatMargin), told(WEIGHT, change.leanMargin)))
}

/** "Fat", "27.6% of the weight · −2.9 kg since Nov 12" and "22.3 kg", at the end of the row or, with large text, of its first line. */
@Composable
private fun PartLine(color: Color, name: String, kilos: Double, percent: Double, since: LocalDate?, changed: Double?) =
    Row(Modifier.fillMaxWidth().saidAsOne(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Swatch(color)
        val title = @Composable { WholeText(name, style = Omb.text.rowTitle, color = Omb.colors.text) }
        val figure = @Composable { Text(told(WEIGHT, kilos), style = Omb.text.figureS.copy(fontSize = 18.sp), color = Omb.colors.text) }
        TextWithSide(Modifier.weight(1f), below = 0.dp, side = { if (!largeText) figure() }) {
            Column {
                if (largeText) BothEnds(start = title, end = figure) else title()
                val change = since?.let { day ->
                    if (changed != null) stringResource(R.string.hcx_change, signed(changed), shortDate(day)) else stringResource(R.string.wt_same_since, shortDate(day))
                }
                val about = listOfNotNull(stringResource(R.string.wt_share, told(BODY_FAT, percent)), change)
                WholeText(about.joinToString(DOT), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            }
        }
    }

@Composable
private fun HowToWeigh() = Explain(
    stringResource(R.string.wt_how_same), stringResource(R.string.wt_how_wait), stringResource(R.string.wt_how_often), stringResource(R.string.wt_how_implant),
    modifier = Modifier.onPage(), label = stringResource(R.string.wt_how),
)
