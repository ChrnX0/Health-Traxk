package club.touchtech.openmemeband.ui.discoveries

import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.DiscoveryHistory
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.aggregate
import club.touchtech.openmemeband.health.dailySteps
import club.touchtech.openmemeband.health.summary
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.today.tint
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** A daily number the user can hold against another. The night's ones belong to the day it ended on. */
internal enum class Measure(val night: NightMetric? = null) {
    STEPS, STRESS,
    SLEEP(NightMetric.SLEEP_MINUTES), RESTING_HR(NightMetric.RESTING_HR), HRV(NightMetric.HRV),
    BREATHING(NightMetric.BREATHING), SPO2(NightMetric.SPO2),
}

/**
 * A year of each measure by day. Steps and stress go up to [last], yesterday: today is still being counted. The
 * night that ended today is over, so what it measured is here too.
 */
internal class ExplorerData(val last: LocalDate, val values: Map<Measure, Map<Long, Double>>) {
    fun lastOf(m: Measure): LocalDate = if (m.night == null) last else last.plusDays(1)
}

internal class ExplorerViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store

    val data: StateFlow<ExplorerData?> = combine(store.changes, PhoneDay.current) { _, _ -> load() }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun load(): ExplorerData {
        val zone = ZoneId.systemDefault()
        val last = LocalDate.now(zone).minusDays(1)
        val first = last.minusDays(YEAR - 1L)
        val nights = DiscoveryHistory.read(getApplication(), store, first, last.plusDays(1), zone).readings
        val from = maxOf(first, store.earliest()?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() } ?: last)
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= last }.toList()
        val windows = days.map { LocalDayWindow.bounds(it, zone) }
        val steps = days.zip(store.dailySteps(days, zone)).mapNotNull { (d, n) -> n?.takeIf { it > 0 }?.let { d.toEpochDay() to it.toDouble() } }.toMap()
        val stress = days.zip(windows).mapNotNull { (d, w) ->
            val value = store.summary(d)?.avgStress ?: store.aggregate(w.first, w.second).avgStress
            value?.takeIf { it > 0 }?.let { d.toEpochDay() to it.toDouble() }
        }.toMap()
        return ExplorerData(
            last,
            Measure.entries.associateWith { m ->
                when (m) {
                    Measure.STEPS -> steps
                    Measure.STRESS -> stress
                    else -> nights[m.night].orEmpty().associate { it.day to it.value }
                }
            },
        )
    }
}

private const val YEAR = 365
private val SPANS = listOf(30, 90, YEAR)

/** Any two of the user's numbers over the same days, and whether they go together more than chance would have it. */
@Composable
internal fun ExplorerScreen(model: ExplorerViewModel = viewModel()) {
    val navigator = nav
    val data by model.data.collectAsStateWithLifecycle()
    var first by rememberSaveable { mutableStateOf(Measure.STEPS) }
    var second by rememberSaveable { mutableStateOf(Measure.SLEEP) }
    var span by rememberSaveable { mutableIntStateOf(90) }
    var lag by rememberSaveable { mutableIntStateOf(1) }
    var table by rememberSaveable { mutableStateOf(false) }
    // Which of the two numbers is being chosen; 0 for none.
    var picking by rememberSaveable { mutableIntStateOf(0) }
    PushedScreen(stringResource(R.string.explore_title), onBack = { navigator.back() }) {
        item(key = "choose") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AdaptiveCards(
                    { MeasureField(stringResource(R.string.ux_explore_first), first, it) { picking = 1 } },
                    { MeasureField(stringResource(R.string.ux_explore_second), second, it) { picking = 2 } },
                )
                Segmented(listOf(0 to stringResource(R.string.explore_same_day), 1 to stringResource(R.string.explore_next_day)), lag, { lag = it })
            }
        }
        val d = data
        if (d == null) {
            item(key = "loading") { SettingsCard(null) { BodyNote(stringResource(R.string.day_loading)) } }
            return@PushedScreen
        }
        item(key = "answer") {
            val pair = remember(d, first, second, span, lag) { MeasurePair.of(d, first, second, span, lag) }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Answer(pair)
                SettingsCard(null) {
                    // Always here: with nothing in this window, a longer one can still have readings.
                    Segmented(SPANS.map { it to if (it == YEAR) stringResource(R.string.field_year) else stringResource(R.string.explore_days, it) }, span, { span = it })
                    if (pair.hasAny) PairChart(pair) else BodyNote(stringResource(R.string.trends_no_data))
                }
                if (pair.hasAny) TableButton({ table = true })
            }
            if (table) DataTableSheet(stringResource(R.string.explore_title), pairRows(pair)) { table = false }
        }
    }
    if (picking != 0) {
        MeasureSheet(if (picking == 1) first else second, onDismiss = { picking = 0 }) { picked ->
            // Choosing the one the other side has swaps them: a number against itself says nothing.
            if (picking == 1) {
                if (picked == second) second = first
                first = picked
            } else {
                if (picked == first) first = second
                second = picked
            }
            picking = 0
        }
    }
}

private fun measureIcon(m: Measure): Int = when (m) {
    Measure.STEPS -> R.drawable.ic_directions_walk
    Measure.STRESS -> R.drawable.ic_self_improvement
    Measure.SLEEP -> R.drawable.ic_bedtime
    Measure.RESTING_HR -> R.drawable.ic_favorite
    Measure.HRV -> R.drawable.ic_monitor_heart
    Measure.BREATHING -> R.drawable.ic_waves
    Measure.SPO2 -> R.drawable.ic_water_drop
}

@Composable
private fun measureInk(m: Measure): Color = when (m) {
    Measure.STEPS -> Omb.colors.water
    Measure.STRESS -> Omb.colors.energy
    else -> m.night!!.tint()
}

@Composable
private fun MeasureField(label: String, m: Measure, modifier: Modifier, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        modifier.heightIn(min = 72.dp).clip(OmbShapes.tile).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(painterResource(measureIcon(m)), null, Modifier.size(22.dp), tint = measureInk(m))
        Column(Modifier.weight(1f)) {
            Text(label, style = Omb.text.meta, color = c.textSecondary)
            Text(measureName(m), style = Omb.text.rowTitle, color = c.text)
        }
        Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(20.dp), tint = c.textSecondary)
    }
}

@Composable
private fun MeasureSheet(selected: Measure, onDismiss: () -> Unit, onPick: (Measure) -> Unit) = OmbSheet(onDismiss) {
    Text(stringResource(R.string.ux_explore_pick), style = Omb.text.sheetTitle, color = Omb.colors.text)
    RowGroup {
        Measure.entries.forEach { m ->
            row {
                ListRow(
                    title = measureName(m),
                    modifier = Modifier.selectable(selected = m == selected, role = Role.RadioButton) { onPick(m) },
                    leading = { Icon(painterResource(measureIcon(m)), null, Modifier.size(22.dp), tint = measureInk(m)) },
                    trailing = { if (m == selected) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = Omb.colors.primary) },
                )
            }
        }
    }
}

/** Two measures lined up: [b] at i is the second one [lag] days after the first one at i. */
internal class MeasurePair(val first: Measure, val second: Measure, val start: LocalDate, val lag: Int, val a: List<Double?>, val b: List<Double?>, val result: TwoMeasures.Result) {
    val hasAny: Boolean get() = a.any { it != null } || b.any { it != null }

    /** One reading is a dot, not a line: there is something to draw from the second on. */
    val hasLine: Boolean get() = maxOf(a.count { it != null }, b.count { it != null }) > 1

    fun day(i: Int): LocalDate = start.plusDays(i.toLong())

    companion object {
        fun of(data: ExplorerData, first: Measure, second: Measure, span: Int, lag: Int): MeasurePair {
            // The last day both numbers can have: with the next day asked for, the second one's last is a day later.
            val end = minOf(data.lastOf(first), data.lastOf(second).minusDays(lag.toLong()))
            val start = end.minusDays(span - 1L)
            val days = start.toEpochDay()..end.toEpochDay()
            val a = data.values.getValue(first).filterKeys { it in days }
            val b = data.values.getValue(second)
            return MeasurePair(first, second, start, lag, days.map { a[it] }, days.map { b[it + lag] }, TwoMeasures.compare(a, b, lag))
        }
    }
}

@Composable
private fun measureName(m: Measure): String = when (m) {
    Measure.STEPS -> stringResource(R.string.h_steps)
    Measure.STRESS -> stringResource(R.string.explore_stress)
    else -> metricName(m.night!!)
}

@Composable
private fun measureText(m: Measure, value: Double): String =
    m.night?.let { amount(it, value) } ?: NumberFormat.getNumberInstance(uiLocale()).apply { maximumFractionDigits = 0 }.format(value)

@Composable
internal fun Answer(pair: MeasurePair) {
    val r = pair.result
    val a = measureName(pair.first)
    val b = measureName(pair.second)
    SettingsCard(
        stringResource(
            when (r.kind) {
                TwoMeasures.Kind.TOO_FEW -> R.string.explore_too_few
                TwoMeasures.Kind.NONE -> R.string.explore_none
                TwoMeasures.Kind.TOGETHER -> R.string.explore_together
                TwoMeasures.Kind.OPPOSITE -> R.string.explore_opposite
            },
        ),
    ) {
        val high = r.whenHigh
        val low = r.whenLow
        if (high == null || low == null) {
            Text(stringResource(R.string.explore_too_few_why, TwoMeasures.MIN_DAYS, r.days), style = Omb.text.body, color = Omb.colors.text)
        } else {
            val ink = measureInk(pair.second)
            val top = maxOf(high, low)
            Text(stringResource(if (pair.lag == 0) R.string.ux_explore_average else R.string.ux_explore_average_next, b), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            ThirdBar(stringResource(R.string.ux_explore_high, a), measureText(pair.second, high), high / top, ink)
            ThirdBar(stringResource(R.string.ux_explore_low, a), measureText(pair.second, low), low / top, ink.copy(alpha = 0.5f))
        }
        Explain(
            stringResource(R.string.explore_days_used, counted(R.plurals.count_days, r.days)) + " " + stringResource(R.string.ux_explore_thirds),
            stringResource(R.string.explore_when_note),
            stringResource(R.string.explore_caution),
        )
    }
}

/** The second number on the days the first was high, or low. Both bars start at zero, so their lengths compare honestly. */
@Composable
private fun ThirdBar(label: String, value: String, part: Double, ink: Color) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = Omb.text.rowTitle, color = Omb.colors.text)
        Text(value, style = Omb.text.figureS, color = Omb.colors.text)
    }
    Track(part.toFloat(), Omb.colors.textSecondary.copy(alpha = 0.12f), ink, 10.dp)
}

/** The two lines one above the other, each on its own scale, read with one finger. */
@Composable
internal fun PairChart(pair: MeasurePair) {
    val c = Omb.colors
    val language = uiLocale()
    // Over a year the same day and month come twice.
    val format = remember(language, pair.a.size) { DateTimeFormatter.ofPattern(if (pair.a.size > 300) "d MMM yy" else "d MMM", language) }
    val name1 = measureName(pair.first)
    val name2 = measureName(pair.second)
    val about = stringResource(R.string.explore_chart_about, name1, name2)
    val ink1 = measureInk(pair.first)
    val ink2 = measureInk(pair.second)
    LineTitle(name1, pair.first, pair.a, ink1)
    LineTitle(name2, pair.second, pair.b, ink2)
    if (!pair.hasLine) {
        BodyNote(stringResource(R.string.explore_one_day))
        return
    }
    ChartScrub(
        slots = pair.a.size,
        tip = { i ->
            val parts = listOfNotNull(pair.a[i]?.let { measureText(pair.first, it) }, pair.b[i]?.let { measureText(pair.second, it) })
            if (parts.isEmpty()) null else "${pair.day(i).format(format)} · ${parts.joinToString(" · ")}"
        },
        modifier = Modifier.fillMaxWidth().height(220.dp).semantics { contentDescription = about },
        guide = c.text,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val half = size.height / 2
            val pad = 8.dp.toPx()
            listOf(Triple(pair.a, ink1, 0f), Triple(pair.b, ink2, half)).forEach { (values, ink, top) ->
                val known = values.filterNotNull()
                if (known.isEmpty()) return@forEach
                val low = known.min()
                val range = known.max() - low
                // Every day the same is a line through the middle, not one lying on the floor.
                fun share(v: Double) = if (range > 0) ((v - low) / range).toFloat() else 0.5f
                fun at(i: Int, v: Double) = Offset(size.width * (i + 0.5f) / values.size, top + half - pad - share(v) * (half - 2 * pad))
                values.forEachIndexed { i, v ->
                    if (v == null) return@forEachIndexed
                    val next = values.getOrNull(i + 1)
                    // A day without a reading is a gap in the line.
                    if (next != null) {
                        drawLine(ink, at(i, v), at(i + 1, next), 2.dp.toPx(), StrokeCap.Round)
                    } else if (values.getOrNull(i - 1) == null) {
                        drawCircle(ink, 2.dp.toPx(), at(i, v))
                    }
                }
            }
            drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, half), Offset(size.width, half), 1f)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(0, pair.a.size / 2, pair.a.lastIndex).forEach { Text(pair.day(it).format(format), style = Omb.text.meta, color = c.textSecondary) }
    }
}

@Composable
private fun LineTitle(name: String, measure: Measure, values: List<Double?>, ink: Color) {
    val known = values.filterNotNull()
    val range = if (known.isEmpty()) {
        stringResource(R.string.trends_no_data)
    } else {
        // Two readings that round to the same are one value to whoever reads them.
        listOf(measureText(measure, known.min()), measureText(measure, known.max())).distinct().joinToString(" – ")
    }
    Text("$name: $range", style = Omb.text.rowSub, color = ink)
}

@Composable
private fun pairRows(pair: MeasurePair): List<TableRow> {
    val language = uiLocale()
    val format = remember(language) { ShortDate.YEAR.format(language) }
    val name1 = measureName(pair.first)
    val name2 = measureName(pair.second)
    val short = remember(language) { ShortDate.DAY.format(language) }
    // The second number belongs to another day than the line's own.
    val later = List(pair.b.size) { i -> if (pair.lag == 0) name2 else stringResource(R.string.explore_on_day, name2, pair.day(i + pair.lag).format(short)) }
    return pair.a.indices.reversed().filter { pair.a[it] != null || pair.b[it] != null }.map { i ->
        val parts = listOfNotNull(pair.a[i]?.let { "$name1: ${measureText(pair.first, it)}" }, pair.b[i]?.let { "${later[i]}: ${measureText(pair.second, it)}" })
        TableRow(pair.day(i).format(format), parts.joinToString(". "))
    }
}
