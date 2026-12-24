package club.touchtech.openmemeband.ui.workouts

import androidx.annotation.PluralsRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RecordsStore
import club.touchtech.openmemeband.health.SportRecords
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.protocol.activity.RecordTaken
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords
import club.touchtech.openmemeband.protocol.activity.WorkoutRecords.Kind
import club.touchtech.openmemeband.protocol.activity.latest
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.Instant
import java.time.ZoneId

/** The records of each sport, and the workouts that the user left out of them. */
internal data class Records(val sports: List<SportRecords>, val leftOut: Set<Long>) {
    /** Those that the workout begun at [start] took. */
    fun takenBy(start: Long): List<RecordTaken<Kind>> = sports.flatMap { it.of.takenBy(start) }

    /** The workouts that hold one which had something to beat, or which others tried to take. */
    fun holders(): Set<Long> = sports.flatMap { it.of.records }.filter { it.measured > 1 }.map { it.standing.start }.toSet()
}

/** The records over [workouts], found again as these or the ones left out change; null until they are known. */
@Composable
internal fun WorkoutsViewModel.rememberRecords(workouts: List<HealthStore.Workout>?): Records? {
    val changes by RecordsStore.changes.collectAsStateWithLifecycle()
    return produceState<Records?>(null, workouts, changes) { if (workouts != null) value = records(workouts) }.value
}

/** The last record to be set, those of each sport, from the one done most to the one done least, and those of the exercises done last. */
@Composable
fun RecordsScreen(health: HealthViewModel = viewModel(), vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val records = vm.rememberRecords(workouts)
    val exercises = rememberExercises()
    val byStart = remember(workouts) { workouts.orEmpty().associateBy { it.start } }
    var showingOut by rememberSaveable { mutableStateOf(false) }
    val open = { start: Long -> n.push(Route.Workout(start)) }
    PushedScreen(stringResource(R.string.records_title), onBack = { n.back() }) {
        if (records == null || exercises == null) return@PushedScreen
        val sports = records.sports.filter { it.of.records.isNotEmpty() }
        if (sports.isEmpty() && exercises.isEmpty()) item(key = "empty") { NoRecords() }
        val ofSport = WorkoutRecords.latest(sports.map { it.of })?.let(byStart::get)
        val ofExercise = exercises.mapNotNull { e -> e.records.latest()?.let { it to e } }.maxByOrNull { it.first }
        if (ofExercise != null && ofExercise.first > (ofSport?.start ?: 0)) {
            val (session, e) = ofExercise
            item(key = "latest") { Latest(session, e.name, { LiftCells(e.takenBy(session), currentZone()) }) { n.push(Route.StrengthExercise(e.name)) } }
        } else if (ofSport != null) {
            item(key = "latest") {
                Latest(ofSport.start, stringResource(Sports.of(ofSport).nameRes), { SportCells(records.takenBy(ofSport.start), currentZone()) }) { open(ofSport.start) }
            }
        }
        sports.forEach { s -> item(key = s.sport.name) { OfSport(s, open) } }
        if (exercises.isNotEmpty()) item(key = "exercises") { OfExercises(exercises) { n.push(Route.StrengthExercises) } }
        val out = records.leftOut.mapNotNull(byStart::get).sortedByDescending { it.start }
        if (out.isNotEmpty()) item(key = "left-out") {
            FoldGroup(stringResource(R.string.records_out_title), counted(R.plurals.traxk_workouts_count, out.size), R.drawable.ic_visibility_off, showingOut, { showingOut = !showingOut }) {
                RowGroup { out.forEach { w -> row { LeftOut(w, onOpen = { open(w.start) }) { vm.setCounted(w.start, true) } } } }
            }
        }
        if (sports.isNotEmpty()) item(key = "how") {
            Explain(
                stringResource(R.string.records_how_same), stringResource(R.string.records_how_impossible), stringResource(R.string.records_how_gps),
                stringResource(R.string.records_how_out),
            )
        }
    }
}

@Composable
private fun NoRecords() = Card {
    CardHead(stringResource(R.string.records_empty_title), null, R.drawable.ic_trophy, Omb.colors.energy)
    Text(stringResource(R.string.records_empty), style = Omb.text.body, color = Omb.colors.textSecondary)
}

/** The last record: when it was set, [what] it is of and the numbers in [cells]. */
@Composable
private fun Latest(at: Long, what: String, cells: @Composable () -> Unit, onOpen: () -> Unit) = Column(
    Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).clickable(onClick = onOpen).padding(18.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
) {
    CardHead(stringResource(R.string.records_latest), dayName(at), R.drawable.ic_trophy, Omb.colors.energy)
    Text(what, style = Omb.text.body, color = Omb.colors.textSecondary)
    cells()
}

@Composable
private fun OfSport(s: SportRecords, onOpen: (Long) -> Unit) = Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Head(stringResource(s.sport.nameRes), counted(R.plurals.traxk_workouts_count, s.of.workouts))
    RowGroup {
        s.of.records.forEach { r ->
            row {
                FigureRow(
                    stringResource(name(r.kind)), "${dayName(r.standing.start)}\u00A0· ${beat(r.before?.let { told(r.kind, it.value) }, r.measured, R.plurals.traxk_workouts_count)}",
                    told(r.kind, r.standing.value),
                    onClick = { onOpen(r.standing.start) }, leading = { IconTile(icon(r.kind)) },
                )
            }
        }
    }
}

/** The exercises of the strength log that were done last, and the way to the others. */
@Composable
private fun OfExercises(exercises: List<StrengthRecords.Exercise>, onAll: () -> Unit) = Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Head(stringResource(R.string.lift_strength), counted(R.plurals.lift_count, exercises.size))
    RowGroup {
        exercises.take(FEW).forEach { e -> row { ExerciseRow(e) } }
        if (exercises.size > FEW) row { NavRow(stringResource(R.string.lift_all), icon = R.drawable.ic_fitness_center, onClick = onAll) }
    }
}

@Composable
private fun Head(title: String, about: String) = Column(Modifier.padding(horizontal = 4.dp)) {
    WholeText(title, style = Omb.text.cardTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
    Text(about, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

@Composable
private fun LeftOut(w: HealthStore.Workout, onOpen: () -> Unit, onCount: () -> Unit) = ListRow(
    stringResource(Sports.of(w).nameRes), "${dayName(w.start)}\u00A0· ${hm(w.seconds() / 60)}", onClick = onOpen,
    trailing = { PillButton(stringResource(R.string.records_count_again), onCount, style = PillStyle.TONAL) },
)

/** The records that a workout took, with the way to take it out of them, or that it was taken out. */
@Composable
internal fun WorkoutRecordsCard(taken: List<RecordTaken<Kind>>, counts: Boolean, zone: ZoneId, onCount: (Boolean) -> Unit) = Card {
    CardHead(stringResource(R.string.records_title), null, R.drawable.ic_trophy, Omb.colors.energy)
    if (counts) {
        SportCells(taken, zone)
    } else {
        Text(stringResource(R.string.records_left_out), style = Omb.text.body, color = Omb.colors.textSecondary)
    }
    PillButton(stringResource(if (counts) R.string.records_leave_out else R.string.records_count_again), { onCount(!counts) }, style = PillStyle.TONAL)
}

@Composable
private fun SportCells(taken: List<RecordTaken<Kind>>, zone: ZoneId) = Cells(taken, R.plurals.traxk_workouts_count, zone, { name(it) }) { kind, value -> told(kind, value) }

@Composable
private fun LiftCells(taken: List<RecordTaken<StrengthRecords.Kind>>, zone: ZoneId) = Cells(taken, R.plurals.lift_sessions, zone, { name(it) }) { kind, value -> told(kind, value) }

/** "Longest distance", "10.1 km" and, under it, "up from 8.2 km · held until Dec 21". */
@Composable
private fun <K> Cells(taken: List<RecordTaken<K>>, @PluralsRes among: Int, zone: ZoneId, name: (K) -> Int, told: @Composable (K, Int) -> String) = MeasureGrid(
    taken.map { t ->
        val until = t.next?.let { stringResource(R.string.records_until, shortDay(it.start, zone)) }
        val beat = beat(t.before?.let { told(t.kind, it.value) }, t.measured, among)
        Measure(stringResource(name(t.kind)), told(t.kind, t.value), listOfNotNull(beat, until).joinToString("\u00A0· "))
    },
    // One alone has the whole line.
    maxColumns = taken.size.coerceIn(1, 3), labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp,
)

// ---------------------------------------------------------------- Words

private fun name(kind: Kind): Int = when (kind) {
    Kind.DISTANCE -> R.string.records_distance
    Kind.DURATION -> R.string.records_duration
    Kind.CLIMB -> R.string.records_climb
}

private fun icon(kind: Kind): Int = when (kind) {
    Kind.DISTANCE -> R.drawable.ic_straighten
    Kind.DURATION -> R.drawable.ic_schedule
    Kind.CLIMB -> R.drawable.ic_terrain
}

/** The [value] of a record as the page of its workout tells it, or in whole minutes. */
@Composable
private fun told(kind: Kind, value: Int): String = when (kind) {
    Kind.DISTANCE -> stringResource(R.string.workouts_value_km, km(value))
    Kind.DURATION -> hm(value / 60)
    Kind.CLIMB -> stringResource(R.string.workouts_value_m, count(value))
}

/** What a record was held against: the one [before] it as the page tells it, or all the [measured] ones [among] which it is the best. */
@Composable
internal fun beat(before: String?, measured: Int, @PluralsRes among: Int): String = when {
    before != null -> stringResource(R.string.records_before, before)
    measured > 1 -> stringResource(R.string.records_best_of, counted(among, measured))
    else -> stringResource(R.string.records_first)
}

/** How many exercises the page has before "See all of them". */
private const val FEW = 6

/** "Dec 21", with the year when it isn't this one. */
@Composable
private fun shortDay(epoch: Long, zone: ZoneId): String {
    val date = Instant.ofEpochSecond(epoch).atZone(zone).toLocalDate()
    return (if (date.year == currentDate().year) ShortDate.DAY else ShortDate.YEAR).format(uiLocale()).format(date)
}
