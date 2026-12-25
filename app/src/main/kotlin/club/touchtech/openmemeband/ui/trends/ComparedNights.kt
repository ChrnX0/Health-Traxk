package club.touchtech.openmemeband.ui.trends

import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.NightHabits
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.Habits.Measure
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.discoveries.CHOOSABLE
import club.touchtech.openmemeband.ui.discoveries.factorName
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.today.word
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MOST_OTHERS = 4
private const val DAY_MINUTES = 24 * 60

/**
 * What the last four weeks have more or less of than the four before them (idea 027). [everyNight] counts those marked as unusual too, and [onEveryNight] turns
 * that around; without it there are none.
 */
@Composable
internal fun FourWeeksCard(found: Habits.Found, everyNight: Boolean, onEveryNight: (() -> Unit)?) {
    val c = Omb.colors
    ComparedCard(R.string.traxk_sleep_cmp_title) {
        val nights = listOf(found.with, found.without).map { counted(R.plurals.count_nights, it.size) }
        Text(stringResource(R.string.traxk_sleep_cmp_counts, nights[0], nights[1]), style = Omb.text.rowSub, color = c.textSecondary)
        when {
            minOf(found.with.size, found.without.size) < Habits.MIN_OF_PERIOD -> {
                val needed = counted(R.plurals.count_nights, Habits.MIN_OF_PERIOD)
                Text(stringResource(R.string.traxk_sleep_cmp_need_more, needed), style = Omb.text.rowSub, color = c.textSecondary)
            }
            found.differences.isEmpty() -> Text(stringResource(R.string.traxk_sleep_cmp_other_days), style = Omb.text.rowSub, color = c.textSecondary)
            else -> Differences(found, R.string.traxk_sleep_cmp_pair, R.string.traxk_sleep_cmp_none, R.string.traxk_sleep_cmp_unknown)
        }
        if (found.told.isNotEmpty()) Others(R.string.traxk_sleep_cmp_confounders, R.string.traxk_sleep_cmp_confounder, found.others)
        if (onEveryNight != null) {
            TextButton(onClick = onEveryNight, Modifier.inLine()) {
                Text(stringResource(if (everyNight) R.string.traxk_sleep_cmp_exclude_atypical else R.string.traxk_sleep_cmp_include_atypical))
            }
        }
        Explain(
            stringResource(R.string.traxk_sleep_cmp_how_kind), stringResource(R.string.traxk_sleep_cmp_how_off),
            stringResource(R.string.traxk_exp_how_stages), stringResource(R.string.traxk_exp_how_sure),
        )
    }
}

/** The nights with each habit beside those without it: what differs, how surely, and what else could explain it (ideas 038, 039 & 040). [slept] is by the day. */
@Composable
internal fun HabitsCard(found: Map<String, Habits.Found>, slept: Map<Long, Int?>, onDiscoveries: () -> Unit) {
    val c = Omb.colors
    // One that nobody marked has nothing to hold against the other nights.
    val (differ, others) = remember(found) {
        val (some, none) = found.entries.filter { it.value.with.isNotEmpty() }.partition { it.value.told.isNotEmpty() }
        some.sortedByDescending { it.value.weight }.map { it.key } to none.sortedByDescending { it.value.with.size }.map { it.key }
    }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = (differ + others).let { all -> chosen.takeIf { it in all } ?: all.firstOrNull() }
    ComparedCard(R.string.traxk_exp_title) {
        if (shown == null) {
            Text(stringResource(R.string.traxk_exp_unmarked), style = Omb.text.rowSub, color = c.textSecondary)
        } else {
            val apart = differ.isNotEmpty() && others.isNotEmpty()
            HabitChips(R.string.traxk_exp_differs.takeIf { apart }, differ, shown) { chosen = it }
            HabitChips(R.string.traxk_exp_differs_not.takeIf { apart }, others, shown) { chosen = it }
            HabitNights(shown, found.getValue(shown), slept, onDiscoveries)
        }
    }
}

@Composable
private fun ComparedCard(@StringRes title: Int, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(title), style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
        content()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HabitChips(@StringRes title: Int?, habits: List<String>, shown: String, onChoose: (String) -> Unit) {
    if (habits.isEmpty()) return
    if (title != null) Text(stringResource(title), style = Omb.text.tileLabel, color = Omb.colors.text)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        habits.forEach { FilterChip(selected = it == shown, onClick = { onChoose(it) }, label = { Text(habitName(it)) }) }
    }
}

@Composable
private fun HabitNights(habit: String, found: Habits.Found, slept: Map<Long, Int?>, onDiscoveries: () -> Unit) {
    val c = Omb.colors
    val nights = listOf(found.with, found.without).map { counted(R.plurals.count_nights, it.size) }
    Text(stringResource(R.string.traxk_exp_counts, nights[0], nights[1]), style = Omb.text.rowSub, color = c.textSecondary)
    if (found.differences.isEmpty()) {
        val needed = listOf(Habits.MIN_NIGHTS, Habits.MIN_WITHOUT).map { counted(R.plurals.count_nights, it) }
        Text(stringResource(R.string.traxk_exp_need_more, needed[0], needed[1]), style = Omb.text.rowSub, color = c.textSecondary)
    } else {
        Differences(found, R.string.traxk_exp_pair, R.string.traxk_exp_none, R.string.traxk_exp_unknown)
    }
    val automatic = habit in NightHabits.AUTOMATIC
    if (found.told.isNotEmpty()) {
        // A walk is itself a workout, so one always "explains" the other.
        val others = found.others.filterNot { automatic && it.habit in NightHabits.AUTOMATIC }
        if (others.isEmpty()) Text(stringResource(R.string.traxk_exp_cause), style = Omb.text.rowSub, color = c.text)
        Others(R.string.traxk_exp_confounders, R.string.traxk_exp_confounder, others)
        if (CHOOSABLE.any { it.key == habit }) {
            Text(stringResource(R.string.traxk_exp_try), style = Omb.text.rowSub, color = c.text)
            TextButton(onClick = onDiscoveries, Modifier.inLine()) { Text(stringResource(R.string.traxk_exp_try_open)) }
        }
    }
    if (automatic) Text(stringResource(R.string.traxk_exp_automatic), style = Omb.text.meta, color = c.textSecondary)
    var open by rememberSaveable(habit) { mutableStateOf(false) }
    TextButton(onClick = { open = !open }, Modifier.inLine()) {
        Text(stringResource(if (open) R.string.traxk_evidence_hide_nights else R.string.traxk_evidence_show_nights))
    }
    if (open) {
        UsedNights(stringResource(R.string.traxk_exp_nights_with), found.with, slept)
        UsedNights(stringResource(R.string.traxk_exp_nights_without), found.without, slept)
    }
    Explain(stringResource(R.string.traxk_exp_how_kind), stringResource(R.string.traxk_exp_how_stages), stringResource(R.string.traxk_exp_how_sure))
}

/** What is told, or that there is [none] of it, and then what is alike and what the nights can't tell. [pair] says what each side had. */
@Composable
private fun Differences(found: Habits.Found, @StringRes pair: Int, @StringRes none: Int, @StringRes unknown: Int) {
    if (found.told.isEmpty()) Text(stringResource(none), style = Omb.text.body, color = Omb.colors.text)
    found.told.forEach { ToldDifference(it, pair) }
    Measures(R.string.traxk_exp_alike, found, Answer.ALIKE)
    Measures(unknown, found, Answer.UNKNOWN)
}

/** What else sets the two sides apart, each on a [line] of its own under [title]. */
@Composable
private fun Others(@StringRes title: Int, @StringRes line: Int, others: List<Habits.Other>) {
    if (others.isEmpty()) return
    Text(stringResource(title), style = Omb.text.rowSub, color = Omb.colors.text)
    others.take(MOST_OTHERS).forEach {
        val shares = listOf(it.with, it.without).map { share -> (share * 100).roundToInt() }
        Text(stringResource(line, habitName(it.habit), shares[0], shares[1]), style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

/** "Tempo de sono: 40 min a menos", with what each side had, and between what the difference should be. The numbers written add up. */
@Composable
private fun ToldDifference(difference: Habits.Difference, @StringRes pair: Int) {
    val measure = difference.measure
    val by = measure.inUnits(difference.by.value)
    val with = measure.inUnits(difference.with)
    val phrase = when {
        measure == Measure.BEDTIME -> if (by > 0) R.string.traxk_patterns_later else R.string.traxk_patterns_earlier
        by > 0 -> R.string.traxk_patterns_more
        else -> R.string.traxk_patterns_less
    }
    // One that is told isn't zero, so neither is what it is written to be at the least.
    val (least, most) = listOf(difference.by.low, difference.by.high).map { abs(measure.inUnits(it)).coerceAtLeast(1) }.sorted()
    Column(Modifier.fillMaxWidth().saidAsOne()) {
        Text(stringResource(phrase, stringResource(measure.label()), written(measure, abs(by))), style = Omb.text.body, color = Omb.colors.text)
        val sides = stringResource(pair, moment(measure, with), moment(measure, with - by))
        val margin = stringResource(R.string.traxk_exp_margin, rangeText(written(measure, least), written(measure, most)))
        Text("$sides $margin", style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

/** What had this [answer], in one sentence. */
@Composable
private fun Measures(@StringRes sentence: Int, found: Habits.Found, answer: Answer) {
    val names = found.differences.filter { it.answer == answer }.map { word(it.measure.label(), inside = true) }
    if (names.isNotEmpty()) Text(stringResource(sentence, ListFormatter.getInstance(uiLocale()).format(names)), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

@Composable
private fun UsedNights(title: String, days: List<Long>, slept: Map<Long, Int?>) {
    val date = ShortDate.WEEKDAY.format(uiLocale())
    val none = stringResource(R.string.no_data)
    val lines = days.map { day -> "${date.format(LocalDate.ofEpochDay(day)).firstInText()}: ${slept[day]?.let { hm(it) } ?: none}" }
    Text("$title (${days.size})", style = Omb.text.meta, color = Omb.colors.text)
    if (lines.isNotEmpty()) WholeLines(lines.joinToString("\n"), Omb.text.meta, Omb.colors.textSecondary)
}

@Composable
private fun habitName(habit: String): String = when (habit) {
    NightHabits.TRAINED -> stringResource(R.string.traxk_exp_trained)
    NightHabits.WALKED -> stringResource(R.string.traxk_exp_walked)
    else -> factorName(habit)
}

@StringRes
private fun Measure.label(): Int = when (this) {
    Measure.SLEEP_MINUTES -> R.string.traxk_guide_duration
    Measure.DEEP -> R.string.day_stage_deep
    Measure.REM -> R.string.day_stage_rem
    Measure.AWAKE -> R.string.day_stage_awake
    Measure.BEDTIME -> R.string.traxk_patterns_bedtime
    Measure.BEDTIME_OFF -> R.string.traxk_sleep_cmp_off
    Measure.RESTING_HR -> R.string.ux_vital_resting
    Measure.HRV -> R.string.ux_vital_hrv
    Measure.SPO2 -> R.string.ux_vital_oxygen
    Measure.RATING -> R.string.traxk_sleep_rating
    Measure.ENERGY -> R.string.traxk_diary_energy
}

/** The user's own marks are written in tenths, and all else in whole numbers. */
private val Measure.inTenths get() = this == Measure.RATING || this == Measure.ENERGY

private fun Measure.inUnits(value: Double): Int = (if (inTenths) value * 10 else value).roundToInt()

/** So many of the [units] of [measure]. */
@Composable
private fun written(measure: Measure, units: Int): String = when (measure) {
    Measure.RATING, Measure.ENERGY -> String.format(uiLocale(), "%.1f", units / 10.0)
    Measure.RESTING_HR -> stringResource(R.string.today_bpm_value, units)
    Measure.HRV -> stringResource(R.string.disc_unit_ms, "$units")
    Measure.SPO2 -> stringResource(R.string.disc_unit_percent, "$units")
    Measure.SLEEP_MINUTES, Measure.DEEP, Measure.REM, Measure.AWAKE, Measure.BEDTIME, Measure.BEDTIME_OFF -> hm(units)
}

/** The same for what a night had, which can be a time of the day. */
@Composable
private fun moment(measure: Measure, units: Int): String =
    if (measure == Measure.BEDTIME) timeFormat().format(LocalTime.MIN.plusMinutes(units.mod(DAY_MINUTES).toLong())) else written(measure, units)
