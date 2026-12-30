package club.touchtech.openmemeband.ui.trends

import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonSkippableComposable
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
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.NightHabits
import club.touchtech.openmemeband.health.SleepDiaryStore.Factor
import club.touchtech.openmemeband.protocol.activity.SleepDays
import club.touchtech.openmemeband.protocol.discovery.Habits
import club.touchtech.openmemeband.protocol.discovery.Habits.Answer
import club.touchtech.openmemeband.protocol.discovery.Habits.Measure
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.discoveries.CHOOSABLE
import club.touchtech.openmemeband.ui.discoveries.factorName
import club.touchtech.openmemeband.ui.health.title
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.formatInt
import club.touchtech.openmemeband.ui.today.monthName
import club.touchtech.openmemeband.ui.today.rangeText
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.today.word
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MOST_OTHERS = 4
private const val NEAREST_MONTHS = 3
private const val DAY_MINUTES = 24 * 60

/**
 * What the last four weeks have more or less of than the four before them (idea 027). [everyNight] counts those marked as unusual too, and [onEveryNight] turns
 * that around; without it there are none.
 */
@Composable
internal fun FourWeeksCard(found: Habits.Found, everyNight: Boolean, onEveryNight: (() -> Unit)?) {
    ComparedCard(R.string.traxk_sleep_cmp_title) {
        PeriodsCompared(found, Periods.WEEKS)
        if (onEveryNight != null) {
            TextButton(onClick = onEveryNight, Modifier.inLine()) {
                Text(stringResource(if (everyNight) R.string.traxk_sleep_cmp_exclude_atypical else R.string.traxk_sleep_cmp_include_atypical))
            }
        }
        HowCompared(Periods.WEEKS)
    }
}

/** Of what the last four weeks changed, only when one went to bed and how much that varied: what a reminder of it could have changed. */
@Composable
internal fun BedtimeCard(found: Habits.Found) {
    val bedtime = found.copy(differences = found.differences.filter { it.measure == Measure.BEDTIME || it.measure == Measure.BEDTIME_OFF }, others = emptyList())
    ComparedCard(R.string.traxk_sleep_cmp_title) {
        PeriodsCompared(bedtime, Periods.WEEKS)
        if (bedtime.told.isNotEmpty()) Text(stringResource(R.string.phase9_routine_caveat), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    }
}

/**
 * The months that a [month] of sleep can be held against, by all the [days] there are: the three nearest before it with nights enough, and the same one of the
 * year before, for what goes by the season. The [unusual] days don't count.
 */
internal fun monthsBefore(month: YearMonth, days: List<SleepDays.Day<HealthStore.Sleep>>, unusual: Set<Long>): List<YearMonth> {
    val nights = days.filter { !it.main.nap && it.date.toEpochDay() !in unusual }.groupingBy { YearMonth.from(it.date) }.eachCount()
    val enough = nights.filterValues { it >= Habits.MIN_OF_PERIOD }.keys
    return (enough.filter { it < month }.sortedDescending().take(NEAREST_MONTHS) + month.minusYears(1)).filter { it in enough }.distinct()
}

/**
 * What a [month] has more or less of than [other], the one chosen of the [others] it can be held against. [found] says of which of them it is: until the chosen
 * one is read, that is the one before it.
 */
@Composable
internal fun OtherMonthCard(month: YearMonth, others: List<YearMonth>, other: YearMonth, found: Pair<YearMonth, Habits.Found>?, onChoose: (YearMonth) -> Unit) {
    ComparedCard(R.string.traxk_sleep_month_title) {
        if (others.size > 1) ChoicePills(others.map { it to it.named(inside = false) }, other, onSelect = onChoose)
        found?.let { (before, what) -> PeriodsCompared(what, Periods.MONTHS, month.named(inside = true), before.named(inside = true)) }
        HowCompared(Periods.MONTHS)
    }
}

/** With its year where that isn't this one. */
@Composable
private fun YearMonth.named(inside: Boolean): String = monthName(atDay(1), inside, year = year != currentDate().year)

/** The nights with each habit beside those without it: what differs, how surely, and what else could explain it (ideas 038, 039 & 040). [slept] is by the day. */
@Composable
internal fun HabitsCard(found: Map<String, Habits.Found>, slept: Map<Long, Int?>, onDiscoveries: () -> Unit) {
    val c = Omb.colors
    // One that no night had has nothing to hold against the others. What somebody took the trouble to write down is ahead of what was known without that.
    val (differ, others) = remember(found) {
        val (some, none) = found.entries.filter { it.value.with.isNotEmpty() }.partition { it.value.told.isNotEmpty() }
        some.sortedByDescending { it.value.weight }.map { it.key } to
            none.sortedWith(compareBy({ it.key in NightHabits.AUTOMATIC }, { -it.value.with.size })).map { it.key }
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
        if ((differ + others).all { it in NightHabits.AUTOMATIC || it == NightHabits.RESTED }) Text(stringResource(R.string.traxk_exp_diary), style = Omb.text.rowSub, color = c.textSecondary)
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

/** What [found] tells of two periods, in the [words] for them. The [names] that each has of its own go where the words have a place for them. */
@Composable
@NonSkippableComposable
private fun PeriodsCompared(found: Habits.Found, words: Periods, vararg names: String) {
    val c = Omb.colors
    val nights = listOf(found.with, found.without).map { counted(R.plurals.count_nights, it.size) }
    Text(stringResource(words.counts, nights[0], nights[1], *names), style = Omb.text.rowSub, color = c.textSecondary)
    when {
        minOf(found.with.size, found.without.size) < Habits.MIN_OF_PERIOD -> {
            val needed = counted(R.plurals.count_nights, Habits.MIN_OF_PERIOD)
            Text(stringResource(R.string.traxk_sleep_cmp_need_more, needed), style = Omb.text.rowSub, color = c.textSecondary)
        }
        found.differences.isEmpty() -> Text(stringResource(R.string.traxk_sleep_cmp_other_days), style = Omb.text.rowSub, color = c.textSecondary)
        else -> Differences(found, words.pair, words.none, R.string.traxk_sleep_cmp_unknown, *names)
    }
    // When they began is one of the numbers compared.
    val others = found.others.filterNot { it.habit == NightHabits.LATE_BED }
    if (found.told.isNotEmpty()) Others(R.string.traxk_sleep_cmp_confounders, words.other, others, *names)
}

@Composable
private fun HowCompared(words: Periods) = Explain(
    stringResource(words.how), stringResource(R.string.traxk_sleep_cmp_how_off),
    stringResource(R.string.traxk_exp_how_stages), stringResource(R.string.traxk_exp_how_sure), leastToNotice(),
)

/** From how much on a difference counts, with the numbers that the accounts go by. */
@Composable
internal fun leastToNotice(): String = stringResource(
    R.string.traxk_exp_how_much, NightMetric.SLEEP_MINUTES.noticeable.amount.roundToInt(),
    NightMetric.RESTING_HR.noticeable.amount.roundToInt(), (NightMetric.HRV.noticeable.amount * 100).roundToInt(),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HabitChips(@StringRes title: Int?, habits: List<String>, shown: String, onChoose: (String) -> Unit) {
    if (habits.isEmpty()) return
    if (title != null) Text(stringResource(title), style = Omb.text.tileLabel, color = Omb.colors.text)
    ChoicePills(habits.map { it to habitName(it) }, shown, onSelect = onChoose)
}

@Composable
private fun HabitNights(habit: String, found: Habits.Found, slept: Map<Long, Int?>, onDiscoveries: () -> Unit) {
    val c = Omb.colors
    val words = WORDS[habit] ?: Words(how = listOf(R.string.traxk_exp_how_diary))
    val groups = words.groups
    val nights = listOf(found.with, found.without).map { counted(R.plurals.count_nights, it.size) }
    Text(stringResource(groups.counts, nights[0], nights[1]), style = Omb.text.rowSub, color = c.textSecondary)
    found.amounts?.let { (more, less) -> amounts(habit, more.roundToInt(), less.roundToInt()) }?.let { Text(it, style = Omb.text.rowSub, color = c.textSecondary) }
    if (found.differences.isEmpty()) {
        val needed = listOf(Habits.MIN_NIGHTS, Habits.MIN_WITHOUT).map { counted(R.plurals.count_nights, it) }
        Text(stringResource(groups.needed, needed[0], needed[1]), style = Omb.text.rowSub, color = c.textSecondary)
    } else {
        Differences(found, groups.pair, R.string.traxk_exp_none, R.string.traxk_exp_unknown)
    }
    if (found.told.isNotEmpty()) {
        val others = found.others.filterNot { habit in MOVING && it.habit in MOVING }
        if (others.isEmpty()) Text(stringResource(R.string.traxk_exp_cause), style = Omb.text.rowSub, color = c.text)
        Others(R.string.traxk_exp_confounders, groups.other, others)
        if (CHOOSABLE.any { it.key == habit }) {
            Text(stringResource(R.string.traxk_exp_try), style = Omb.text.rowSub, color = c.text)
            TextButton(onClick = onDiscoveries, Modifier.inLine()) { Text(stringResource(R.string.traxk_exp_try_open)) }
        }
    }
    if (words.source != null) Text(stringResource(words.source), style = Omb.text.meta, color = c.textSecondary)
    var open by rememberSaveable(habit) { mutableStateOf(false) }
    TextButton(onClick = { open = !open }, Modifier.inLine()) {
        Text(stringResource(if (open) R.string.traxk_evidence_hide_nights else R.string.traxk_evidence_show_nights))
    }
    if (open) {
        UsedNights(stringResource(groups.first), found.with, slept)
        UsedNights(stringResource(groups.second), found.without, slept)
    }
    val how = words.how + listOf(R.string.traxk_exp_how_kind, R.string.traxk_exp_how_stages, R.string.traxk_exp_how_sure)
    Explain(*(how.map { stringResource(it) } + leastToNotice()).toTypedArray())
}

/** How many steps are many of them, and when is late. */
@Composable
private fun amounts(habit: String, more: Int, less: Int): String? = when (habit) {
    NightHabits.STEPS -> stringResource(R.string.traxk_exp_amount_steps, formatInt(more), formatInt(less))
    NightHabits.LATE_BED -> stringResource(R.string.traxk_exp_amount_bed, moment(Measure.BEDTIME, more), moment(Measure.BEDTIME, less))
    else -> null
}

/** What is told, or that there is [none] of it, and then what is alike and what the nights can't tell. [pair] says what each side had, by the [names] of the two. */
@Composable
@NonSkippableComposable
private fun Differences(found: Habits.Found, @StringRes pair: Int, @StringRes none: Int, @StringRes unknown: Int, vararg names: String) {
    if (found.told.isEmpty()) Text(stringResource(none), style = Omb.text.body, color = Omb.colors.text)
    found.told.forEach { ToldDifference(it, pair, *names) }
    Measures(R.string.traxk_exp_alike, found, Answer.ALIKE)
    Measures(unknown, found, Answer.UNKNOWN)
}

/** What else sets the two sides apart, each on a [line] of its own under [title], by the [names] of the two. */
@Composable
@NonSkippableComposable
private fun Others(@StringRes title: Int, @StringRes line: Int, others: List<Habits.Other>, vararg names: String) {
    if (others.isEmpty()) return
    Text(stringResource(title), style = Omb.text.rowSub, color = Omb.colors.text)
    others.take(MOST_OTHERS).forEach {
        val shares = listOf(it.with, it.without).map { share -> (share * 100).roundToInt() }
        Text(stringResource(line, habitName(it.habit).firstInText(), shares[0], shares[1], *names), style = Omb.text.meta, color = Omb.colors.textSecondary)
    }
}

/** "Tempo de sono: 40 min a menos", with what each side had, and between what the difference should be. The numbers written add up. */
@Composable
@NonSkippableComposable
private fun ToldDifference(difference: Habits.Difference, @StringRes pair: Int, vararg names: String) {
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
        val sides = stringResource(pair, moment(measure, with), moment(measure, with - by), *names)
        val margin = stringResource(R.string.traxk_exp_margin, rangeText(written(measure, least), written(measure, most)))
        WholeText("$sides $margin", style = Omb.text.meta, color = Omb.colors.textSecondary)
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

/** What is said of two periods: the nights of each, what each had, the [other] things that were in so many of them, that [none] differ, and [how] they are compared. */
private enum class Periods(@StringRes val counts: Int, @StringRes val pair: Int, @StringRes val other: Int, @StringRes val none: Int, @StringRes val how: Int) {
    WEEKS(
        R.string.traxk_sleep_cmp_counts, R.string.traxk_sleep_cmp_pair, R.string.traxk_sleep_cmp_confounder, R.string.traxk_sleep_cmp_none,
        R.string.traxk_sleep_cmp_how_kind,
    ),

    /** Each by its name. */
    MONTHS(
        R.string.traxk_sleep_month_counts, R.string.traxk_sleep_month_pair, R.string.traxk_sleep_month_other, R.string.traxk_sleep_month_none,
        R.string.traxk_sleep_month_how_kind,
    ),
}

/** What the two groups of nights are called: one [first], the other [second]. */
private enum class Groups(
    @StringRes val counts: Int, @StringRes val needed: Int, @StringRes val pair: Int, @StringRes val other: Int, @StringRes val first: Int, @StringRes val second: Int,
) {
    WITH(
        R.string.traxk_exp_counts, R.string.traxk_exp_need_more, R.string.traxk_exp_pair, R.string.traxk_exp_confounder,
        R.string.traxk_exp_nights_with, R.string.traxk_exp_nights_without,
    ),
    MORE(
        R.string.traxk_exp_counts_more, R.string.traxk_exp_need_more_groups, R.string.traxk_exp_pair_more, R.string.traxk_exp_confounder_more,
        R.string.traxk_exp_nights_more, R.string.traxk_exp_nights_less,
    ),
    LATER(
        R.string.traxk_exp_counts_later, R.string.traxk_exp_need_more_groups, R.string.traxk_exp_pair_later, R.string.traxk_exp_confounder_later,
        R.string.traxk_exp_nights_later, R.string.traxk_exp_nights_earlier,
    ),
    RESTED(
        R.string.traxk_exp_counts_rested, R.string.traxk_exp_need_more_groups, R.string.traxk_exp_pair_rested, R.string.traxk_exp_confounder_rested,
        R.string.traxk_exp_nights_rested, R.string.traxk_exp_nights_tired,
    ),
}

/** What is said of a habit: its [name], if the diary has none for it, the [source] of what is known of it and [how] its nights are told apart. */
private class Words(@StringRes val name: Int? = null, val groups: Groups = Groups.WITH, @StringRes val source: Int? = null, val how: List<Int> = emptyList())

/** Of those that the app knows of by itself. The others are the diary's. */
private val WORDS = mapOf(
    NightHabits.TRAINED to Words(R.string.traxk_exp_trained, source = R.string.traxk_exp_automatic),
    NightHabits.WALKED to Words(R.string.traxk_exp_walked, source = R.string.traxk_exp_automatic),
    Factor.LATE_WORKOUT.key to Words(source = R.string.traxk_exp_late_workout_note),
    Factor.NAP.key to Words(source = R.string.traxk_exp_nap_note),
    NightHabits.STEPS to Words(R.string.traxk_exp_steps, Groups.MORE, how = listOf(R.string.traxk_exp_how_thirds, R.string.traxk_exp_how_steps)),
    NightHabits.STRESS to Words(R.string.traxk_exp_stress, Groups.MORE, how = listOf(R.string.traxk_exp_how_thirds, R.string.traxk_exp_how_stress)),
    NightHabits.LATE_BED to Words(R.string.traxk_exp_late_bed, Groups.LATER, how = listOf(R.string.traxk_exp_how_thirds)),
    NightHabits.CPAP to Words(R.string.traxk_exp_cpap, source = R.string.traxk_exp_cpap_note),
    NightHabits.ALARM to Words(R.string.traxk_exp_alarm, source = R.string.traxk_exp_alarm_note),
    NightHabits.REMINDER to Words(R.string.traxk_exp_reminder, source = R.string.traxk_exp_reminder_note),
    NightHabits.LATE_MEAL to Words(R.string.intake_late_meal, source = R.string.intake_late_meal_note),
    NightHabits.RESTED to Words(R.string.traxk_exp_rested, Groups.RESTED, source = R.string.traxk_exp_rested_note),
)

/** Nearly one thing: a run is a workout and has many steps. Any of them always goes along with the others, and explains none. */
private val MOVING = setOf(NightHabits.TRAINED, NightHabits.WALKED, Factor.LATE_WORKOUT.key, NightHabits.STEPS)

@Composable
private fun habitName(habit: String): String = WORDS[habit]?.name?.let { stringResource(it) } ?: factorName(habit)

@StringRes
private fun Measure.label(): Int = when (this) {
    Measure.SLEEP_MINUTES -> R.string.traxk_guide_duration
    Measure.DEEP -> R.string.day_stage_deep
    Measure.REM -> R.string.day_stage_rem
    Measure.AWAKE -> R.string.day_stage_awake
    Measure.BEDTIME -> R.string.traxk_patterns_bedtime
    Measure.BEDTIME_OFF -> R.string.traxk_sleep_cmp_off
    Measure.RESTING_HR -> NightMetric.RESTING_HR.title
    Measure.HRV -> NightMetric.HRV.title
    Measure.SPO2 -> NightMetric.SPO2.title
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
