package club.touchtech.openmemeband.ui.discoveries

import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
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
import club.touchtech.openmemeband.health.aggregate
import club.touchtech.openmemeband.health.dailySteps
import club.touchtech.openmemeband.health.summary
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.uiLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A daily number the user can hold against another. The night's ones belong to the day it ended on. */
internal enum class Measure(val night: NightMetric? = null) {
    STEPS, STRESS,
    SLEEP(NightMetric.SLEEP_MINUTES), RESTING_HR(NightMetric.RESTING_HR), HRV(NightMetric.HRV),
    BREATHING(NightMetric.BREATHING), SPO2(NightMetric.SPO2),
}

/** A year of each measure by day, up to yesterday: today is still being counted. */
internal class ExplorerData(val last: LocalDate, val values: Map<Measure, Map<Long, Double>>)

internal class ExplorerViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store

    val data: StateFlow<ExplorerData?> = store.changes.map { load() }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun load(): ExplorerData {
        val zone = ZoneId.systemDefault()
        val last = LocalDate.now(zone).minusDays(1)
        val first = last.minusDays(YEAR - 1L)
        val nights = DiscoveryHistory.read(getApplication(), store, first, last, zone).readings
        val from = maxOf(first, store.earliest()?.let { Instant.ofEpochSecond(it).atZone(zone).toLocalDate() } ?: last)
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= last }.toList()
        val windows = days.map { LocalDayWindow.bounds(it, zone) }
        val steps = days.zip(store.dailySteps(windows)).mapNotNull { (d, n) -> n?.takeIf { it > 0 }?.let { d.toEpochDay() to it.toDouble() } }.toMap()
        val stress = days.zip(windows).mapNotNull { (d, w) ->
            val value = store.summary(w.first - SLACK_S, w.first + SLACK_S)?.avgStress ?: store.aggregate(w.first, w.second).avgStress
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

    private companion object {
        const val SLACK_S = 3 * 3600L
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
    PushedScreen(stringResource(R.string.explore_title), onBack = { navigator.back() }) {
        item(key = "choose") {
            SettingsCard(null) {
                val names = Measure.entries.map { it to measureName(it) }
                Text(stringResource(R.string.explore_first), style = Omb.text.rowTitle, color = Omb.colors.text)
                ChoicePills(names, first) { if (it == second) second = first; first = it }
                Text(stringResource(R.string.explore_second), style = Omb.text.rowTitle, color = Omb.colors.text)
                ChoicePills(names, second) { if (it == first) first = second; second = it }
                Text(stringResource(R.string.explore_when), style = Omb.text.rowTitle, color = Omb.colors.text)
                ChoicePills(listOf(0 to stringResource(R.string.explore_same_day), 1 to stringResource(R.string.explore_next_day)), lag) { lag = it }
                BodyNote(stringResource(R.string.explore_when_note))
                ChoicePills(SPANS.map { it to if (it == YEAR) stringResource(R.string.field_year) else stringResource(R.string.explore_days, it) }, span) { span = it }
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
                if (pair.hasAny) {
                    SettingsCard(null) { PairChart(pair) }
                    TableButton({ table = true })
                }
            }
            if (table) DataTableSheet(stringResource(R.string.explore_title), pairRows(pair)) { table = false }
        }
    }
}

/** Two measures lined up: [b] at i is the second one [lag] days after the first one at i. */
internal class MeasurePair(val first: Measure, val second: Measure, val start: LocalDate, val lag: Int, val a: List<Double?>, val b: List<Double?>, val result: TwoMeasures.Result) {
    val hasAny: Boolean get() = a.any { it != null } || b.any { it != null }

    fun day(i: Int): LocalDate = start.plusDays(i.toLong())

    companion object {
        fun of(data: ExplorerData, first: Measure, second: Measure, span: Int, lag: Int): MeasurePair {
            // With the next day asked for, the last first number is the day before the last one read.
            val end = data.last.minusDays(lag.toLong())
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
            val text = if (pair.lag == 0) R.string.explore_split else R.string.explore_split_next
            Text(stringResource(text, a, b, measureText(pair.second, high), measureText(pair.second, low)), style = Omb.text.body, color = Omb.colors.text)
            BodyNote(stringResource(R.string.explore_days_used, r.days))
        }
        BodyNote(stringResource(R.string.explore_caution))
    }
}

/** The two lines one above the other, each on its own scale, read with one finger. */
@Composable
internal fun PairChart(pair: MeasurePair) {
    val c = Omb.colors
    val language = uiLocale()
    val format = remember(language) { DateTimeFormatter.ofPattern("d MMM", language) }
    val name1 = measureName(pair.first)
    val name2 = measureName(pair.second)
    val about = stringResource(R.string.explore_chart_about, name1, name2)
    val ink1 = c.primary
    val ink2 = c.onRoseContainer
    LineTitle(name1, pair.first, pair.a, ink1)
    LineTitle(name2, pair.second, pair.b, ink2)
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
                val range = (known.max() - low).takeIf { it > 0 } ?: 1.0
                fun at(i: Int, v: Double) = Offset(size.width * (i + 0.5f) / values.size, top + half - pad - ((v - low) / range).toFloat() * (half - 2 * pad))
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
    val range = if (known.isEmpty()) stringResource(R.string.trends_no_data) else "${measureText(measure, known.min())} – ${measureText(measure, known.max())}"
    Text("$name: $range", style = Omb.text.rowSub, color = ink)
}

@Composable
private fun pairRows(pair: MeasurePair): List<TableRow> {
    val language = uiLocale()
    val format = remember(language) { DateTimeFormatter.ofPattern("d MMM yyyy", language) }
    val name1 = measureName(pair.first)
    val name2 = measureName(pair.second)
    return pair.a.indices.reversed().filter { pair.a[it] != null || pair.b[it] != null }.map { i ->
        val parts = listOfNotNull(pair.a[i]?.let { "$name1: ${measureText(pair.first, it)}" }, pair.b[i]?.let { "$name2: ${measureText(pair.second, it)}" })
        TableRow(pair.day(i).format(format), parts.joinToString(". "))
    }
}
