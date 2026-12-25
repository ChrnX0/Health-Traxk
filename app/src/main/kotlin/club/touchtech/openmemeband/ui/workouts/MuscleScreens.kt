package club.touchtech.openmemeband.ui.workouts

import android.icu.text.ListFormatter
import android.icu.text.PluralRules
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExerciseMusclesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles
import club.touchtech.openmemeband.protocol.activity.ExerciseMuscles.Trained
import club.touchtech.openmemeband.protocol.activity.Muscle
import club.touchtech.openmemeband.protocol.activity.MuscleSets
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Columns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PageCards
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.NumberFormat
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The weeks in the chart of a muscle, the one looked at last. */
private const val CHARTED_WEEKS = 12

/** The sets that the marks are at, in halves. */
private const val MARK = 2 * MuscleSets.MORE_GROWTH

/** Every week since the first set was written down, found again as sets come and go and as an exercise is said to train something else; null until known. */
@Composable
private fun rememberMuscleWeeks(): List<MuscleSets.Week>? {
    val context = LocalContext.current
    val today = currentDate()
    val zone = currentZone()
    val firstDay = remember { Period.firstDayOfWeek() }
    val written by StrengthLogStore.changes.collectAsStateWithLifecycle()
    val said by ExerciseMusclesStore.changes.collectAsStateWithLifecycle()
    return produceState<List<MuscleSets.Week>?>(null, written, said, today, zone) {
        value = withContext(Dispatchers.IO) {
            val chosen = ExerciseMusclesStore.chosen(context)
            MuscleSets.weeks(StrengthLogStore.sessions(context), today, firstDay, zone) { name -> chosen[StrengthLog.key(name)] ?: ExerciseMuscles.of(name) }
        }
    }.value
}

// ---------------------------------------------------------------- Page

/** How many sets each muscle had in a week, from the strength log. */
@Composable
internal fun MuscleSetsScreen() {
    val n = nav
    val weeks = rememberMuscleWeeks()
    // With the week it was opened from.
    var muscle by rememberSaveable { mutableStateOf<Pair<Muscle, LocalDate>?>(null) }
    var exercise by rememberSaveable { mutableStateOf<String?>(null) }
    PeriodPages(Period.WEEK, stringResource(R.string.muscle_title)) { first, running, _ ->
        PageCards { if (weeks != null) week(weeks, first, running, onMuscle = { muscle = it to first }, onExercise = { exercise = it }) }
    }
    if (weeks != null) muscle?.let { (of, first) ->
        MuscleSheet(of, weeks, first, onExercise = {
            muscle = null
            n.push(Route.StrengthExercise(it))
        }, onDismiss = { muscle = null })
    }
    exercise?.let { ExerciseMusclesSheet(it) { exercise = null } }
}

private fun LazyListScope.week(weeks: List<MuscleSets.Week>, first: LocalDate, running: Boolean, onMuscle: (Muscle) -> Unit, onExercise: (String) -> Unit) {
    if (weeks.all { it.sets == 0 }) {
        item(key = "empty") { DetailCard { Text(stringResource(R.string.muscle_empty), style = Omb.text.cardTitle, color = Omb.colors.text) } }
        return
    }
    val week = weeks.firstOrNull { it.window.start == first }?.takeIf { it.sets > 0 }
    item(key = "total") { Total(week, running) }
    if (week != null) {
        if (week.unknown.isNotEmpty()) item(key = "unknown") { Unknown(week.unknown, onExercise) }
        // While nobody knows what an exercise trains, nobody can say which muscles had nothing.
        val muscles = Muscle.entries.filter { week.of(it) != null || (it.asked && week.unknown.isEmpty()) }
        if (muscles.isNotEmpty()) item(key = "muscles") { Muscles(week, muscles, onMuscle) }
    }
    item(key = "how") {
        val notes = listOf(R.string.muscle_how_count, R.string.muscle_how_mark, R.string.muscle_how_names, R.string.muscle_how_limits)
        Explain(*notes.map { stringResource(it) }.toTypedArray(), modifier = Modifier.onPage())
    }
}

/** All the sets of the week, and which muscles had none of them. */
@Composable
private fun Total(week: MuscleSets.Week?, running: Boolean) = DetailCard {
    val c = Omb.colors
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(if (week == null) stringResource(R.string.muscle_none_week) else sets(2 * week.sets), style = Omb.text.figureL, color = c.text)
        if (week != null) Text(counted(R.plurals.lift_sessions, week.sessions), style = Omb.text.rowSub, color = c.textSecondary)
    }
    if (week != null && week.unknown.isEmpty() && week.got.isNotEmpty() && week.none.isNotEmpty()) {
        Text(stringResource(if (running) R.string.muscle_missing_yet else R.string.muscle_missing, names(week.none)), style = Omb.text.body, color = c.text)
    }
}

/** The exercises whose sets are left out until somebody says what they train. */
@Composable
private fun Unknown(exercises: List<MuscleSets.Part>, onOpen: (String) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SectionTitle(stringResource(R.string.muscle_unknown_title))
    RowGroup {
        exercises.forEach { e ->
            row {
                FigureRow(
                    e.exercise, stringResource(R.string.muscle_unknown_row), sets(2 * e.sets), style = Omb.text.figureS.copy(fontSize = 18.sp),
                    onClick = { onOpen(e.exercise) }, leading = { IconTile(R.drawable.ic_help_outline) },
                )
            }
        }
    }
}

@Composable
private fun Muscles(week: MuscleSets.Week, muscles: List<Muscle>, onOpen: (Muscle) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val top = maxOf(week.got.maxOfOrNull { it.halves } ?: 0, MARK)
    RowGroup { muscles.forEach { m -> row { MuscleRow(m, week.of(m), top) { onOpen(m) } } } }
    Row(Modifier.onPage(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(2.dp).height(14.dp).background(Omb.colors.text))
        Text(stringResource(R.string.muscle_mark, sets(MARK)), style = noteStyle(), color = Omb.colors.textSecondary)
    }
}

/** What a [muscle] had, on a line that is [top] halves long and has a mark at the ten sets. It opens where they came from. */
@Composable
private fun MuscleRow(muscle: Muscle, got: MuscleSets.Got?, top: Int, onOpen: () -> Unit) = Column(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    val c = Omb.colors
    TextWithSide(
        Modifier.fillMaxWidth(),
        side = {
            if (got != null) Text(sets(got.halves), style = Omb.text.figureS.copy(fontSize = 18.sp), color = c.text)
            else Text(stringResource(R.string.muscle_none), style = Omb.text.rowSub, color = c.textSecondary)
        },
    ) {
        Column {
            WholeText(stringResource(name(muscle)), style = Omb.text.rowTitle, color = c.text)
            if (got != null) {
                Text(if (got.main.isEmpty()) stringResource(R.string.muscle_only_helps) else counted(R.plurals.muscle_days, got.days), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(14.dp), contentAlignment = Alignment.CenterStart) {
        Track((got?.halves ?: 0) / top.toFloat(), c.move.copy(alpha = 0.18f), c.move, 8.dp)
        Box(Modifier.fillMaxWidth(MARK / top.toFloat()).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
            Box(Modifier.width(2.dp).fillMaxHeight().background(c.text))
        }
    }
}

// ---------------------------------------------------------------- One muscle

/** What a [muscle] had in the week that begins on [first], from which exercises, and in the weeks before it. */
@Composable
private fun MuscleSheet(muscle: Muscle, weeks: List<MuscleSets.Week>, first: LocalDate, onExercise: (String) -> Unit, onDismiss: () -> Unit) = OmbSheet(onDismiss) {
    val c = Omb.colors
    // A place for each week, empty for those before anything was written down.
    val charted = List(CHARTED_WEEKS) { i -> first.minusWeeks(CHARTED_WEEKS - 1L - i) }.map { day -> weeks.firstOrNull { it.window.start == day } }
    val got = charted.last()?.of(muscle)
    val none = if (first == weeks.last().window.start) R.string.muscle_none_this else R.string.muscle_none_that
    Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        WholeText(stringResource(name(muscle)), style = Omb.text.sheetTitle, color = c.text, modifier = Modifier.semantics { heading() })
        Text(dateRange(first, Period.WEEK.endOf(first)), style = Omb.text.rowSub, color = c.textSecondary)
        Text(got?.let { sets(it.halves) } ?: stringResource(none), Modifier.padding(top = 12.dp), style = Omb.text.figureL, color = c.text)
    }
    if (charted.count { it?.of(muscle) != null } > 1) MuscleWeeks(muscle, charted, first)
    if (got != null) RowGroup {
        got.main.forEach { row { Gave(it, whole = true, onExercise) } }
        got.help.forEach { row { Gave(it, whole = false, onExercise) } }
    }
}

/** The sets of an exercise that went to a muscle. */
@Composable
private fun Gave(part: MuscleSets.Part, whole: Boolean, onOpen: (String) -> Unit) = FigureRow(
    part.exercise, if (whole) null else stringResource(R.string.muscle_half), sets(2 * part.sets), style = Omb.text.figureS.copy(fontSize = 18.sp), onClick = { onOpen(part.exercise) },
)

@Composable
private fun MuscleWeeks(muscle: Muscle, weeks: List<MuscleSets.Week?>, first: LocalDate) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    val c = Omb.colors
    val top = maxOf(weeks.maxOf { it?.of(muscle)?.halves ?: 0 }, MARK).toFloat()
    ChartScrub(
        slots = weeks.size,
        name = stringResource(R.string.muscle_chart, stringResource(name(muscle))),
        tip = { i ->
            weeks.getOrNull(i)?.let { week ->
                stringResource(R.string.today_sub, dateRange(week.window.start, week.window.end), week.of(muscle)?.let { sets(it.halves) } ?: stringResource(R.string.muscle_none))
            }
        },
        modifier = Modifier.fillMaxWidth(),
        mirrorInRtl = true,
    ) { picked ->
        Columns(weeks.size, 110.dp, 5.dp, line = MARK / top) { i ->
            val halves = weeks[i]?.let { it.of(muscle)?.halves ?: 0 } ?: return@Columns emptyList()
            val color = when {
                halves == 0 -> c.textSecondary.copy(alpha = 0.3f)
                i == weeks.lastIndex -> c.move
                else -> c.move.copy(alpha = 0.45f)
            }
            listOf(halves / top to color.dimmedUnless(i == picked, picked != null))
        }
    }
    LabelsAlong(listOf(first.minusWeeks(CHARTED_WEEKS - 1L), first).map { ShortDate.DAY.format(uiLocale()).format(it) }, Omb.text.meta, c.textSecondary)
    LegendItem(c.textSecondary, stringResource(R.string.muscle_line, sets(MARK)), line = true)
}

// ---------------------------------------------------------------- One exercise

/** What an exercise is taken to train; [said] when it was the person who said so. */
private data class MusclesTaken(val trained: Trained?, val said: Boolean)

/** What the exercise called [name] is taken to train, read again when that changes; null until it's known. */
@Composable
private fun rememberMusclesTaken(name: String): MusclesTaken? {
    val context = LocalContext.current
    val changes by ExerciseMusclesStore.changes.collectAsStateWithLifecycle()
    return produceState<MusclesTaken?>(null, name, changes) {
        value = withContext(Dispatchers.IO) {
            val chosen = ExerciseMusclesStore.chosen(context)[StrengthLog.key(name)]
            MusclesTaken(chosen ?: ExerciseMuscles.of(name), said = chosen != null)
        }
    }.value
}

/** The muscles of the exercise called [name], and the way to change them. */
@Composable
internal fun ExerciseMusclesRow(name: String, onOpen: () -> Unit) {
    val taken = rememberMusclesTaken(name)
    RowGroup {
        row {
            NavRow(
                stringResource(R.string.muscle_row),
                // The line keeps its place until it is known.
                taken?.let { t -> t.trained?.let { told(it).replaceFirstChar(Char::uppercase) } ?: stringResource(R.string.muscle_trained_unknown) } ?: " ",
                R.drawable.ic_accessibility, onClick = onOpen,
            )
        }
    }
}

/** Says which muscles the exercise called [name] trains. What is tapped holds from then on, in every week. */
@Composable
internal fun ExerciseMusclesSheet(name: String, onDismiss: () -> Unit) {
    val taken = rememberMusclesTaken(name) ?: return
    val context = LocalContext.current
    OmbSheet(onDismiss) {
        val c = Omb.colors
        val fromName = remember(name) { ExerciseMuscles.of(name) }
        val wouldBe = fromName?.let { stringResource(R.string.muscle_would_be, told(it)) }
        val none = listOfNotNull(stringResource(R.string.muscle_counts_none), wouldBe).joinToString(" ")
        // What was said stays true once the person has said more.
        val untouched = stringResource(if (fromName != null) R.string.muscle_from_name else R.string.muscle_not_known)
        WholeText(name, style = Omb.text.sheetTitle, color = c.text, modifier = Modifier.semantics { heading() })
        val says = when {
            taken.said && taken.trained == NOTHING -> none
            taken.said && wouldBe != null -> wouldBe
            else -> untouched
        }
        // Room for the longest of them, or the chips would move under the finger as one takes the place of another.
        Box {
            listOfNotNull(none, wouldBe, untouched).forEach { Text(it, Modifier.alpha(0f).clearAndSetSemantics {}, style = Omb.text.body) }
            Text(says, style = Omb.text.body, color = c.textSecondary)
        }
        val trained = taken.trained ?: NOTHING
        Choice(R.string.muscle_main, R.string.muscle_main_note, trained.main) { m -> ExerciseMusclesStore.change(context, name) { it.toggled(m, helps = false) } }
        Choice(R.string.muscle_help, R.string.muscle_help_note, trained.help) { m -> ExerciseMusclesStore.change(context, name) { it.toggled(m, helps = true) } }
        if (taken.said) {
            PillButton(stringResource(R.string.muscle_undo), { ExerciseMusclesStore.undo(context, name) }, style = PillStyle.TEXT)
        } else {
            PillButton(stringResource(R.string.muscle_none_of_them), { ExerciseMusclesStore.change(context, name) { NOTHING } }, style = PillStyle.TEXT)
        }
    }
}

private val NOTHING = Trained(emptySet())

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choice(@StringRes title: Int, @StringRes note: Int, chosen: Set<Muscle>, onToggle: (Muscle) -> Unit) = Column {
    WholeText(stringResource(title), style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
    Text(stringResource(note), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Muscle.entries.forEach { m -> FilterChip(selected = m in chosen, onClick = { onToggle(m) }, label = { Text(stringResource(name(m))) }) }
    }
}

// ---------------------------------------------------------------- Words

@StringRes
private fun name(muscle: Muscle): Int = when (muscle) {
    Muscle.CHEST -> R.string.muscle_chest
    Muscle.BACK -> R.string.muscle_back
    Muscle.SHOULDERS -> R.string.muscle_shoulders
    Muscle.BICEPS -> R.string.muscle_biceps
    Muscle.TRICEPS -> R.string.muscle_triceps
    Muscle.ABS -> R.string.muscle_abs
    Muscle.GLUTES -> R.string.muscle_glutes
    Muscle.QUADS -> R.string.muscle_quads
    Muscle.HAMSTRINGS -> R.string.muscle_hamstrings
    Muscle.CALVES -> R.string.muscle_calves
    Muscle.FOREARMS -> R.string.muscle_forearms
    Muscle.LOWER_BACK -> R.string.muscle_lower_back
    Muscle.ADDUCTORS -> R.string.muscle_adductors
    Muscle.TRAPS -> R.string.muscle_traps
}

/** "back, biceps and glutes", to go on in a sentence. */
@Composable
private fun names(muscles: List<Muscle>): String = ListFormatter.getInstance(uiLocale()).format(muscles.map { stringResource(name(it)).replaceFirstChar(Char::lowercase) })

/** "chest, helped by shoulders and triceps", to go on in a sentence. */
@Composable
private fun told(trained: Trained): String {
    val main = trained.main.sorted()
    val help = trained.help.sorted()
    return when {
        main.isEmpty() && help.isEmpty() -> stringResource(R.string.muscle_trained_none)
        main.isEmpty() -> stringResource(R.string.muscle_trained_help, names(help))
        help.isEmpty() -> names(main)
        else -> stringResource(R.string.muscle_trained_by, names(main), names(help))
    }
}

/** "2.5 sets", of sets counted in [halves]. */
@Composable
private fun sets(halves: Int): String {
    val locale = uiLocale()
    val n = halves / 2.0
    // Whether one and a half is singular is up to the language.
    val one = halves > 0 && PluralRules.forLocale(locale).select(n) == PluralRules.KEYWORD_ONE
    return pluralStringResource(R.plurals.muscle_sets, if (one) 1 else 2, NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(n))
}
