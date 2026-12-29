package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.CompetedLiftStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.protocol.activity.HeavierLoad
import club.touchtech.openmemeband.protocol.activity.LiftTrend
import club.touchtech.openmemeband.protocol.activity.RecordMark
import club.touchtech.openmemeband.protocol.activity.RecordProgress
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthLog.Entry
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Exercise
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Kind
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.chartCard
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.components.standingOut
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.startOfRange
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext

/**
 * What [read] makes of all the sessions written down, made again only as sets come and go or one of the [keys] that it goes by changes; null until it is
 * known. With years of sessions the file takes a while to read, so both are done in one go, off the main thread.
 */
@Composable
internal fun <T : Any> rememberStrengthLog(vararg keys: Any?, read: (List<StrengthLog.Session>) -> T): T? {
    val context = LocalContext.current
    val changes by StrengthLogStore.changes.collectAsStateWithLifecycle()
    return produceState<T?>(null, changes, *keys) { value = withContext(Dispatchers.IO) { read(StrengthLogStore.sessions(context)) } }.value
}

/** The exercises written down; null until they are known. */
@Composable
internal fun rememberExercises(): List<Exercise>? = rememberStrengthLog { StrengthRecords.of(it) }

/** What changed in the exercises of the last weeks, and all of them, from the one done last to the one done longest ago. */
@Composable
internal fun ExercisesScreen() {
    val n = nav
    val exercises = rememberLifted()
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    PushedScreen(stringResource(R.string.lift_exercises), onBack = { n.back() }) {
        if (exercises == null) return@PushedScreen
        if (exercises.isEmpty()) {
            item(key = "empty") { EmptyCard(stringResource(R.string.lift_empty_title), stringResource(R.string.lift_empty)) }
            return@PushedScreen
        }
        if (exercises.any { it.change != null }) item(key = "compared") { LiftTrendsCard(exercises) }
        item(key = "exercises") { RowGroup { exercises.take(shown).forEach { e -> row { ExerciseRow(e.exercise) } } } }
        if (exercises.size > shown) item(key = "more") { PillButton(stringResource(R.string.hcx_more), { shown += PAGE }, Modifier.fillMaxWidth(), style = PillStyle.TONAL) }
    }
}

/** An exercise and its heaviest load, or the most repetitions in a set when it is done with no load. It opens the exercise's page. */
@Composable
internal fun ExerciseRow(e: Exercise) {
    val n = nav
    val r = e.records.first { it.kind == Kind.LOAD || it.kind == Kind.SET_REPS }
    FigureRow(
        e.name, "${dayName(r.standing.start)}\u00A0· ${beat(r)}", told(r.kind, r.standing.value),
        onClick = { n.push(Route.StrengthExercise(e.name)) }, leading = { IconTile(R.drawable.ic_fitness_center) },
    )
}

/** One exercise: how much more is lifted in it than before, how it has gone, its records, where they stand when people compete in it, and its sessions. */
@Composable
internal fun ExerciseScreen(name: String, vm: WorkoutsViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val zone = currentZone()
    val found = rememberLifted(name)
    val e = found?.firstOrNull()?.exercise
    val trend = found?.firstOrNull()?.trend
    val comparing = remember(vm, e, zone) { if (e == null) emptyFlow() else vm.competed(e, zone) }
    val competed by comparing.collectAsStateWithLifecycle(null)
    val goals = rememberRepGoals()
    val goal = goals?.get(StrengthLog.key(name))
    var shown by rememberSaveable { mutableIntStateOf(PAGE) }
    var muscles by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val open = { session: Long -> n.push(Route.StrengthSession(session, alone = true)) }
    PushedScreen(e?.name ?: name, onBack = { n.back() }, subtitle = e?.let { counted(R.plurals.lift_sessions, it.days.size) }) {
        if (found == null) return@PushedScreen
        if (e == null) {
            item(key = "none") { Card { Text(stringResource(R.string.lift_none), style = Omb.text.body, color = Omb.colors.textSecondary) } }
            return@PushedScreen
        }
        val among = competed ?: return@PushedScreen
        if (trend != null && trend.tells) item(key = "compared") { LiftTrendCard(trend) }
        item(key = "progress") { Progress(e, trend, goal, open) }
        item(key = "records-title") { SectionTitle(stringResource(R.string.records_title)) }
        item(key = "records") { RowGroup { e.records.forEach { r -> row { RecordRow(r, e.holder(r.kind), open) } } } }
        val standing = among.result
        if (standing != null) item(key = "competed") { CompetedCard(standing, onProfile = { n.push(Route.SettingsSub(SettingsPage.PROFILE)) }) }
        item(key = "choices") {
            RowGroup {
                if (e.has(Kind.LOAD)) row { RepGoalRow(goal, known = goals != null) { choosing = true } }
                if (among.asked) row { CompetedRow(among) { asking = true } }
                row { ExerciseMusclesRow(e.name) { muscles = true } }
            }
        }
        if (e.lifts.size > 1) item(key = "by-reps") { ByRepetitions(e.lifts) }
        item(key = "how") {
            Explain(
                *listOfNotNull(
                    if (e.has(Kind.ONE_REP_MAX)) stringResource(R.string.lift_how_max) else null,
                    if (e.has(Kind.ONE_REP_MAX)) stringResource(R.string.lift_how_limit) else null,
                    if (e.has(Kind.LOAD)) stringResource(R.string.lift_how_volume) else null,
                    if (e.has(Kind.SET_REPS)) stringResource(R.string.lift_how_body) else null,
                    stringResource(R.string.lift_how_names),
                ).toTypedArray(),
                modifier = Modifier.onPage(),
            )
        }
        item(key = "sessions-title") { SectionTitle(stringResource(R.string.lift_sessions_title)) }
        item(key = "sessions") { RowGroup { e.days.asReversed().take(shown).forEach { d -> row { DayRow(d, e.takenBy(d.session).any { it.before != null }) { open(d.session) } } } } }
        if (e.days.size > shown) item(key = "more") { PillButton(stringResource(R.string.hcx_more), { shown += PAGE }, Modifier.fillMaxWidth(), style = PillStyle.TONAL) }
    }
    if (muscles) ExerciseMusclesSheet(e?.name ?: name) { muscles = false }
    if (choosing) RepGoalSheet(e?.name ?: name, goal) { choosing = false }
    if (asking) CompetedSheet(e?.name ?: name, competed, onDismiss = { asking = false }) { lift ->
        asking = false
        CompetedLiftStore.say(context, e?.name ?: name, lift)
    }
}

/**
 * One point for each session, by its date, and the record of what is being looked at. With a [goal] of repetitions, also whether the load can go up, and
 * while the [trend] has nothing to tell, what it still lacks.
 */
@Composable
private fun Progress(e: Exercise, trend: LiftTrend?, goal: Int?, onOpen: (Long) -> Unit) {
    val c = Omb.colors
    val kinds = CHARTED.filter(e::has)
    var chosen by rememberSaveable { mutableStateOf(kinds.first()) }
    val kind = chosen.takeIf { it in kinds } ?: kinds.first()
    val record = e.records.first { it.kind == kind }
    val each = remember(e, kind) { e.days.mapNotNull { d -> StrengthRecords.best(d.sets, kind)?.let { d.session to it } } }
    val last = each.last()
    val today = currentDate()
    val heavier = remember(e, goal, today) { goal?.let { HeavierLoad.last(e, it, System.currentTimeMillis() / 1000) } }
    Column(
        Modifier.fillMaxWidth().chartCard(OmbShapes.group).clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CardHead(stringResource(R.string.lift_progress), null, R.drawable.ic_nav_trends, c.move)
        if (kinds.size > 1) ChoicePills(kinds.map { it to stringResource(name(it)) }, kind) { chosen = it }
        Column(Modifier.saidAsOne()) {
            Text(told(kind, record.standing.value), style = Omb.text.figureL, color = c.text)
            Text("${dayName(record.standing.start)}\u00A0· ${beat(record)}", style = Omb.text.rowSub, color = c.textSecondary)
            if (last.first != record.standing.start) Text(stringResource(R.string.lift_last, told(kind, last.second.value)), style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (goal != null && heavier != null) HeavierText(heavier, goal)
        if (each.size > 1) {
            // Another measure is another chart, read from its first session.
            key(kind) {
                Sessions(
                    each.map { (session, best) -> RecordMark(best.value, session) }, record.marks.map { it.start }.toSet(), stringResource(name(kind)),
                    tip = { i -> each.getOrNull(i)?.let { (session, best) -> stringResource(R.string.workouts_value_level, dayName(session), reached(kind, best)) } },
                    onOpen = { onOpen(each[it].first) },
                )
            }
            LabelsAlong(listOf(dayName(each.first().first), dayName(last.first)), Omb.text.meta, c.textSecondary)
            val values = each.map { it.second.value }
            if (values.min() < values.max()) {
                val high = told(kind, values.max())
                WholeText(stringResource(R.string.lift_chart, startOfRange(told(kind, values.min()), high), high), style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
        trend?.lacks()?.let { Note(it) }
    }
}

/** The dots are what was done, those of the [records] stronger; the line only helps the eye from one to the next. */
@Composable
private fun Sessions(each: List<RecordMark>, records: Set<Long>, about: String, tip: @Composable (Int) -> String?, onOpen: (Int) -> Unit) {
    val c = Omb.colors
    val begin = each.first().start
    val length = (each.last().start - begin).coerceAtLeast(1L).toFloat()
    val low = each.minOf { it.value }
    val range = each.maxOf { it.value } - low

    fun across(i: Int) = EDGE + (1 - 2 * EDGE) * (each[i].start - begin) / length
    ChartScrub(each.size, about, tip, Modifier.fillMaxWidth(), center = { if (it in each.indices) across(it) else 0f }, guide = c.text, onOpen = onOpen) { picked ->
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val pad = 6.dp.toPx()
            // Every session the same is a line through the middle, not one lying on the floor.
            fun at(i: Int) = Offset(size.width * across(i), size.height - pad - (if (range > 0) (each[i].value - low) / range.toFloat() else 0.5f) * (size.height - 2 * pad))
            for (i in 1..each.lastIndex) drawLine(c.move.copy(alpha = 0.35f), at(i - 1), at(i), 2.dp.toPx(), StrokeCap.Round)
            each.forEachIndexed { i, m ->
                val strong = m.start in records
                drawCircle(c.move.standingOut(strong, i == picked, picked != null), (if (strong || i == picked) 4.5.dp else 3.dp).toPx(), at(i))
            }
        }
    }
}

/** A record of an exercise, with the set that holds it. It opens the session. */
@Composable
private fun RecordRow(r: RecordProgress<Kind>, set: Entry?, onOpen: (Long) -> Unit) {
    // "10 × 55 kg" says what a volume was made of; in "12 reps" it is all said already.
    val made = set?.takeIf { it.kg != null }?.let { setsText(listOf(it)) }
    FigureRow(
        stringResource(name(r.kind)), listOfNotNull(dayName(r.standing.start), made, beat(r)).joinToString("\u00A0· "), told(r.kind, r.standing.value),
        onClick = { onOpen(r.standing.start) },
    )
}

@Composable
private fun ByRepetitions(lifts: List<StrengthRecords.Lift>) = Card {
    CardHead(stringResource(R.string.lift_by_reps), null, R.drawable.ic_fitness_center, Omb.colors.move)
    MeasureGrid(
        lifts.map { Measure(counted(R.plurals.lift_reps, it.reps), kilos(it.kg), dayName(it.session)) },
        maxColumns = lifts.size.coerceIn(1, 3), labelColor = Omb.colors.textSecondary, valueColor = Omb.colors.text, rowGap = 14.dp,
    )
}

@Composable
private fun DayRow(d: StrengthRecords.Day, record: Boolean, onOpen: () -> Unit) = ListRow(
    dayName(d.session), setsText(d.sets), onClick = onOpen, trailing = { Chevron() },
    mark = if (record) ({ Icon(painterResource(R.drawable.ic_trophy), stringResource(R.string.records_mark), Modifier.size(16.dp), tint = Omb.colors.energy) }) else null,
)

// ---------------------------------------------------------------- Words

private fun Exercise.has(kind: Kind) = records.any { it.kind == kind }

internal fun name(kind: Kind): Int = when (kind) {
    Kind.LOAD -> R.string.lift_load
    Kind.ONE_REP_MAX -> R.string.lift_one_rep_max
    Kind.SET_VOLUME -> R.string.lift_set_volume
    Kind.SESSION_VOLUME -> R.string.lift_session_volume
    Kind.SET_REPS -> R.string.lift_set_reps
    Kind.SESSION_REPS -> R.string.lift_session_reps
}

/** "heaviest load, estimated 1RM", to go on in a sentence. */
@Composable
internal fun names(kinds: List<Kind>): String = kinds.map { stringResource(name(it)).replaceFirstChar(Char::lowercase) }.joinToString(", ")

/** The [value] of a record: "72.5 kg", "79 kg" for an estimate, "12 reps". */
@Composable
internal fun told(kind: Kind, value: Int): String = when (kind) {
    Kind.SET_REPS, Kind.SESSION_REPS -> counted(R.plurals.lift_reps, value)
    Kind.ONE_REP_MAX -> kilos((value / 100.0).roundToInt().toDouble())
    else -> kilos(value / 100.0)
}

/** "72.5 kg". */
@Composable
internal fun kilos(kg: Double): String = stringResource(R.string.settings_kg, NumberFormat.getNumberInstance(uiLocale()).apply { maximumFractionDigits = 2 }.format(kg))

/** What a session came to, with the set that did it where that says more: "79 kg · 5 × 70 kg". */
@Composable
private fun reached(kind: Kind, best: StrengthRecords.Best): String {
    val set = best.set?.takeIf { it.kg != null }?.let { setsText(listOf(it)) }
    return if (kind == Kind.LOAD && set != null) set else listOfNotNull(told(kind, best.value), set).joinToString("\u00A0· ")
}

/** What a record was held against. */
@Composable
internal fun beat(r: RecordProgress<Kind>): String = beat(r.before?.let { told(r.kind, it.value) }, r.measured, R.plurals.lift_sessions)

/** What the line can be about. */
private val CHARTED = listOf(Kind.LOAD, Kind.ONE_REP_MAX, Kind.SESSION_VOLUME, Kind.SET_REPS, Kind.SESSION_REPS)

/** The share of the chart's width that is left at each side, for the first and the last dot to be whole. */
private const val EDGE = 0.02f

private const val PAGE = 30
