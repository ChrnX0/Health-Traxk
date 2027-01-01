package club.touchtech.openmemeband.ui.ribbon

import android.app.Application
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.halfHours
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.unusualDays
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.activity.RibbonField
import club.touchtech.openmemeband.ui.band.is24Hour
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.axisHours
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.monthFormat
import club.touchtech.openmemeband.ui.today.ShortDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal enum class FieldSpan(val label: Int) {
    WEEK(R.string.field_week), MONTH(R.string.field_month), YEAR(R.string.field_year);

    /** The stretch [back] of them before the one that ends on [today]. */
    fun window(today: LocalDate, back: Int): ClosedRange<LocalDate> = when (this) {
        WEEK -> today.minusWeeks(back.toLong()).let { it.minusDays(6)..it }
        MONTH -> today.minusDays(30L * back).let { it.minusDays(29)..it }
        YEAR -> today.minusYears(back.toLong()).let { it.minusYears(1).plusDays(1)..it }
    }

    companion object {
        /** The shortest one with everything since [first] in it: two days of history in a year are two hairlines. */
        fun holding(first: LocalDate?, today: LocalDate): FieldSpan =
            entries.firstOrNull { first == null || first >= it.window(today, 0).start } ?: YEAR
    }
}

internal class RibbonFieldViewModel(application: Application) : AndroidViewModel(application) {
    private val store = application.features.health.store
    private val pages = object : LinkedHashMap<ClosedRange<LocalDate>, StateFlow<List<RibbonField.Column>?>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ClosedRange<LocalDate>, StateFlow<List<RibbonField.Column>?>>?) = size > 6
    }

    fun days(window: ClosedRange<LocalDate>): StateFlow<List<RibbonField.Column>?> = synchronized(pages) {
        pages.getOrPut(window) {
            // A day marked as unusual changes what is usual, and with it the colours.
            combine(store.changes, SleepDiaryStore.changes, LifeModeStore.changes) { _, _, _ -> }.map { load(window) }
                .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
        }
    }

    /** Where the screen opens; null until the history was looked at. */
    val opening: StateFlow<FieldSpan?> = flow {
        val first = store.earliest()?.let { Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).toLocalDate() }
        emit(FieldSpan.holding(first, LocalDate.now()))
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.Lazily, null)

    private fun load(window: ClosedRange<LocalDate>): List<RibbonField.Column> {
        val zone = ZoneId.systemDefault()
        // The weeks before belong to the normal too, or a single week would be measured against itself.
        val from = window.start.minusDays(RibbonSource.HISTORY_DAYS).atStartOfDay(zone).toEpochSecond()
        val to = window.endInclusive.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val readings = store.halfHours(from, to).map { (at, hr, steps) -> DayRibbon.Reading(at, hr, steps, null) }
        val nights = store.sleeps(from, to).map { DayRibbon.Night(it.start, it.end, it.nap, emptyList()) }
        val workouts = RibbonSource.workouts(store, from, to)
        return RibbonField.build(window.start, window.endInclusive, readings, nights, workouts, zone, unusualDays(getApplication()))
    }
}

/** A week, a month or a year of ribbons side by side; a day opens in Today. */
@Composable
internal fun RibbonFieldScreen(model: RibbonFieldViewModel = viewModel(), health: HealthViewModel = viewModel()) {
    val navigator = nav
    val today by health.today.collectAsStateWithLifecycle()
    val opening by model.opening.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableStateOf<FieldSpan?>(null) }
    val span = chosen ?: opening
    var back by rememberSaveable { mutableIntStateOf(0) }
    if (span == null) {
        PushedScreen(stringResource(R.string.field_title), onBack = { navigator.back() }) {
            item(key = "loading") { SettingsCard(null) { BodyNote(stringResource(R.string.day_loading)) } }
        }
        return
    }
    val window = remember(span, back, today) { span.window(today, back) }
    val columns by remember(model, window) { model.days(window) }.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.field_title), onBack = { navigator.back() }) {
        item(key = "span") {
            ChoicePills(FieldSpan.entries.map { it to stringResource(it.label) }, span) {
                chosen = it
                back = 0
            }
        }
        item(key = "field") {
            SettingsCard(null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { back++ }) {
                        Icon(painterResource(R.drawable.ic_chevron_left), stringResource(R.string.trends_prev_period), tint = Omb.colors.text)
                    }
                    WholeText(dateRange(window.start, window.endInclusive), Omb.text.rowTitle, Omb.colors.text, Modifier.weight(1f), TextAlign.Center)
                    IconButton(onClick = { back-- }, enabled = back > 0) {
                        Icon(
                            painterResource(R.drawable.ic_chevron_right), stringResource(R.string.trends_next_period),
                            tint = Omb.colors.text.copy(alpha = if (back > 0) 1f else 0.38f),
                        )
                    }
                }
                val shown = columns
                when {
                    shown == null -> BodyNote(stringResource(R.string.day_loading))
                    shown.all { it.hoursRead == 0.0 } -> BodyNote(stringResource(R.string.field_empty))
                    else -> {
                        Field(shown) { day ->
                            health.showDay(day)
                            navigator.select(Tab.TODAY)
                        }
                        BodyNote(stringResource(R.string.field_hint))
                    }
                }
            }
        }
        item(key = "legend") {
            SettingsCard(stringResource(R.string.ribbon_legend_title)) {
                RibbonLegend(R.string.field_legend_shape)
                Explain(stringResource(R.string.field_normal_how, RibbonSource.HISTORY_DAYS.toInt() / 7))
            }
        }
    }
}

/** One column a day, midnight at the top. */
@Composable
internal fun Field(columns: List<RibbonField.Column>, onOpen: (LocalDate) -> Unit) {
    val c = Omb.colors
    val colors = ribbonColors()
    val language = locale()
    val dayFormat = remember(language) { ShortDate.WEEKDAY.format(language) }
    val hours = listOf(0, 6, 12, 18, 24)
    val marks = if (is24Hour()) hours.map { "$it\u00A0h" } else axisHours()
    val gutter = labelWidth(marks, Omb.text.meta) + 6.dp
    val height = 340.dp
    val line = with(LocalDensity.current) { Omb.text.meta.fontSize.toDp() } * 1.4f
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(gutter).height(height)) {
                hours.forEachIndexed { i, h ->
                    // The first and last stay inside the picture.
                    val top = when (h) { 0 -> 0.dp; 24 -> height - line; else -> height * (h / 24f) - line / 2 }
                    Text(marks[i], Modifier.forTheEye().padding(top = top), style = Omb.text.meta, color = c.textSecondary, maxLines = 1)
                }
            }
            ChartScrub(
                slots = columns.size,
                name = stringResource(R.string.field_about),
                tip = { i -> columns[i].takeIf { it.hoursRead > 0 }?.let { tip(it, dayFormat, language) } },
                modifier = Modifier.weight(1f).height(height),
                guide = c.text,
                onOpen = { onOpen(columns[it].date) },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    hours.forEach { h ->
                        val y = size.height * h / 24f
                        drawLine(c.textSecondary.copy(alpha = 0.2f), Offset(0f, y), Offset(size.width, y), 1f)
                    }
                    val wide = size.width / columns.size
                    val tall = size.height / RibbonField.CELLS
                    columns.forEachIndexed { i, column ->
                        column.cells.forEachIndexed { j, cell ->
                            if (cell != null) {
                                // From this far a ribbon a pixel or two wide has no shape: only colour is left.
                                val part = if (wide < 6.dp.toPx()) 1f else 0.3f + 0.6f * cell.movement.toFloat()
                                val color = colors.of(cell.pulse).copy(alpha = if (cell.asleep) ASLEEP_ALPHA else 1f)
                                drawRect(color, Offset(wide * (i + (1 - part) / 2), tall * j), Size(wide * part, tall))
                            }
                        }
                    }
                }
            }
        }
        val markFormat = remember(language, columns.size) { if (columns.size > 60) monthFormat(language, short = true) else ShortDate.DAY.format(language) }
        val dates = listOf(columns.first(), columns[columns.size / 2], columns.last()).map { it.date.format(markFormat).firstInText() }
        LabelsAlong(dates, Omb.text.meta, c.textSecondary, Modifier.padding(start = gutter))
    }
}

private const val ASLEEP_ALPHA = 0.6f

@Composable
private fun tip(column: RibbonField.Column, format: DateTimeFormatter, language: Locale): String {
    fun hours(value: Double) = if (value % 1.0 == 0.0) "%.0f".format(language, value) else "%.1f".format(language, value)
    val apart = column.apart
    val told = when {
        apart == null -> stringResource(R.string.field_tip_hours, hours(column.hoursRead))
        apart > 0 -> stringResource(R.string.field_tip_above, hours(apart))
        apart < 0 -> stringResource(R.string.field_tip_below, hours(-apart))
        else -> stringResource(R.string.field_tip_read, hours(column.hoursRead))
    }
    return "${column.date.format(format).firstInText()}\u00A0· $told"
}
