package club.touchtech.openmemeband.ui.discoveries

import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.SportZonesStore
import club.touchtech.openmemeband.protocol.discovery.TwoMeasures
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.DataTableSheet
import club.touchtech.openmemeband.ui.components.EvenColumns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.Segmented
import club.touchtech.openmemeband.ui.components.TableButton
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.bubbleReach
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.today.startOfRange
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** What was read so far. A day's numbers go up to [last], yesterday: today is still being counted. The night that ended today is over, so its are here too. */
internal class ExplorerData(
    val last: LocalDate,
    val values: Map<Measure, Map<Long, Double>>,
    /** Those that can't be counted before the user's heart-rate zones are known. */
    val lackZones: Set<Measure> = emptySet(),
    /** Whether the band ever measured light and movement: if not, their numbers aren't there to choose. */
    val hasLight: Boolean = false,
) {
    fun lastOf(m: Measure): LocalDate = if (m.ofNight) last.plusDays(1) else last
}

internal class ExplorerViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store
    private val asked = MutableStateFlow(emptySet<Measure>())
    private var reader: MeasureReader? = null

    /** What [reader] was made from. */
    private var source: List<Any?>? = null

    val data: StateFlow<ExplorerData?> = combine(
        asked, store.changes, SportZonesStore.changes, hub.state.map { it.profile?.maxHeartRate }.distinctUntilChanged(), PhoneDay.current,
    ) { measures, stored, zones, maxHeartRate, _ -> load(measures, stored, zones, maxHeartRate) }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Has [first] and [second] read, unless they already are. */
    fun ask(first: Measure, second: Measure) {
        asked.value = setOf(first, second)
    }

    @Synchronized
    private fun load(measures: Set<Measure>, stored: Long, zones: Long, maxHeartRate: Int?): ExplorerData {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val now = listOf(stored, zones, maxHeartRate, today, zone)
        val current = reader?.takeIf { source == now } ?: MeasureReader(getApplication(), store, maxHeartRate, today, zone).also {
            reader = it
            source = now
        }
        measures.forEach { current[it] }
        return ExplorerData(today.minusDays(1), current.all, measures.filter(current::lacksZones).toSet(), current.hasLight)
    }
}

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
    LaunchedEffect(first, second) { model.ask(first, second) }
    PushedScreen(stringResource(R.string.explore_title), onBack = { navigator.back() }) {
        item(key = "choose") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                EvenColumns(most = 2, gap = 10.dp) {
                    MeasureField(stringResource(R.string.ux_explore_first), first) { picking = 1 }
                    MeasureField(stringResource(R.string.ux_explore_second), second) { picking = 2 }
                }
                Segmented(listOf(0 to stringResource(R.string.explore_same_day), 1 to stringResource(R.string.explore_next_day)), lag, { lag = it })
            }
        }
        val d = data
        if (d == null || first !in d.values || second !in d.values) {
            item(key = "loading") { SettingsCard(null) { BodyNote(stringResource(R.string.day_loading)) } }
            return@PushedScreen
        }
        if (first in d.lackZones || second in d.lackZones) {
            item(key = "zones") {
                SettingsCard(null) {
                    BodyNote(stringResource(R.string.effort_no_zones))
                    PillButton(stringResource(R.string.effort_open_profile), { navigator.push(Route.SettingsSub(SettingsPage.PROFILE)) }, style = PillStyle.TONAL)
                }
            }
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
        MeasureSheet(if (picking == 1) first else second, hasLight = data?.hasLight == true, onDismiss = { picking = 0 }) { picked ->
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

@Composable
private fun MeasureField(label: String, m: Measure, onClick: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.heightIn(min = 72.dp).clip(OmbShapes.tile).background(c.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(16.dp),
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
private fun MeasureSheet(selected: Measure, hasLight: Boolean, onDismiss: () -> Unit, onPick: (Measure) -> Unit) = OmbSheet(onDismiss) {
    Text(stringResource(R.string.ux_explore_pick), style = Omb.text.sheetTitle, color = Omb.colors.text)
    val (ofNight, ofDay) = Measure.entries.filter { hasLight || !it.ofLight }.partition { it.ofNight }
    for ((title, some) in listOf(R.string.explore_of_day to ofDay, R.string.explore_of_night to ofNight)) {
        SectionTitle(stringResource(title))
        RowGroup {
            some.forEach { m ->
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
            *listOfNotNull(
                stringResource(R.string.explore_days_used, counted(R.plurals.count_days, r.days)) + " " + stringResource(R.string.ux_explore_thirds),
                *setOfNotNull(pair.first.note, pair.second.note).map { stringResource(it) }.toTypedArray(),
                stringResource(R.string.explore_when_note),
                stringResource(R.string.explore_caution),
            ).toTypedArray(),
        )
    }
}

/** The second number on the days the first was high, or low. Both bars start at zero, so their lengths compare honestly. */
@Composable
private fun ThirdBar(label: String, value: String, part: Double, ink: Color) = Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), style = Omb.text.rowTitle, color = Omb.colors.text)
        Text(value, style = Omb.text.figureS, color = Omb.colors.text)
    }
    Track(part.toFloat(), Omb.colors.textSecondary.copy(alpha = 0.12f), ink, 10.dp)
}

/** The two lines one above the other, each on its own scale and under its own name, read with one finger. */
@Composable
internal fun PairChart(pair: MeasurePair) {
    val c = Omb.colors
    val language = uiLocale()
    // Over a year the same day and month come twice.
    val format = remember(language, pair.a.size) { (if (pair.a.size > 300) ShortDate.YEAR else ShortDate.DAY).format(language) }
    val name1 = measureName(pair.first)
    val name2 = measureName(pair.second)
    if (!pair.hasLine) {
        LineTitle(pair.first, pair.a)
        LineTitle(pair.second, pair.b)
        BodyNote(stringResource(R.string.explore_one_day))
        return
    }
    ChartScrub(
        slots = pair.a.size,
        name = stringResource(R.string.explore_chart_about, name1, name2),
        tip = { i ->
            val parts = listOfNotNull(pair.a[i]?.let { measureText(pair.first, it) }, pair.b[i]?.let { measureText(pair.second, it) })
            if (parts.isEmpty()) null else "${pair.day(i).format(format)}\u00A0· ${parts.joinToString("\u00A0· ")}"
        },
        // Room for the words over the finger, or they would hide the choice of days. Of the card's own 12 dp they take 8, and 4 stay free.
        modifier = Modifier.fillMaxWidth().padding(top = bubbleReach() - 8.dp),
    ) { picked ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Line(pair.first, pair.a, picked)
            Line(pair.second, pair.b, picked)
        }
    }
    LabelsAlong(listOf(0, pair.a.size / 2, pair.a.lastIndex).map { pair.day(it).format(format) }, Omb.text.meta, c.textSecondary)
}

/** One number's days as a line from its lowest to its highest, under its name: two of them can have the same colour. */
@Composable
private fun Line(measure: Measure, values: List<Double?>, picked: Int?) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val ink = measureInk(measure)
    val guide = Omb.colors.text
    LineTitle(measure, values)
    Canvas(Modifier.fillMaxWidth().height(96.dp)) {
        val pad = 6.dp.toPx()
        val known = values.filterNotNull()
        val low = known.minOrNull() ?: return@Canvas
        val range = known.max() - low
        fun across(i: Int) = size.width * (i + 0.5f) / values.size
        // Every day the same is a line through the middle, not one lying on the floor.
        fun at(i: Int, v: Double) = Offset(across(i), size.height - pad - (if (range > 0) ((v - low) / range).toFloat() else 0.5f) * (size.height - 2 * pad))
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
        if (picked != null) drawLine(guide, Offset(across(picked), 0f), Offset(across(picked), size.height), 1.5.dp.toPx())
    }
}

@Composable
private fun LineTitle(measure: Measure, values: List<Double?>) {
    val known = values.filterNotNull()
    val range = if (known.isEmpty()) {
        stringResource(R.string.trends_no_data)
    } else {
        val low = measureText(measure, known.min())
        val high = measureText(measure, known.max())
        // Two readings that round to the same are one value to whoever reads them.
        if (low == high) high else "${startOfRange(low, high)}\u00A0–\u00A0$high"
    }
    LegendItem(measureInk(measure), "${measureName(measure)}: $range", line = true)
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
