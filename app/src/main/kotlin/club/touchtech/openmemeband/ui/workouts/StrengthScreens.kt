package club.touchtech.openmemeband.ui.workouts

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.RestAlert
import club.touchtech.openmemeband.health.RestTimesStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.minutes
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.protocol.activity.ExerciseNames
import club.touchtech.openmemeband.protocol.activity.HeavierLoad
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Kind
import club.touchtech.openmemeband.ui.alerts.HintRow
import club.touchtech.openmemeband.ui.alerts.rememberNoticeAccess
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.NumberField
import club.touchtech.openmemeband.ui.components.OmbDialog
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.Ways
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.rememberMillis
import club.touchtech.openmemeband.ui.components.rowItems
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.Stepper
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.theme.Omb
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun number(v: Double): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(v)

/** [kg] as it is typed: with every decimal, and with no mark between the thousands, which would be read as that of the decimals. */
private fun asTyped(kg: Double): String {
    val plain = BigDecimal.valueOf(kg).stripTrailingZeros().toPlainString()
    return if (DecimalFormatSymbols.getInstance().decimalSeparator == ',') plain.replace('.', ',') else plain
}

/** The set whose sheet is open, as it was when it was opened. */
private class Editing(val exercise: String, val title: String, val set: StrengthLog.Entry) : java.io.Serializable

/** "8 × 60 kg", or "8 × body weight" when no load was written down. */
internal fun Resources.setText(e: StrengthLog.Entry): String {
    val kg = e.kg
    return if (kg == null) getString(R.string.traxk_strength_set_body, e.reps) else getString(R.string.traxk_strength_set, e.reps, number(kg))
}

@Composable
private fun setText(e: StrengthLog.Entry): String = LocalResources.current.setText(e)

/** Idea 063: the strength sessions written down so far, from the last to the first. */
@Composable
internal fun StrengthLogScreen() {
    val n = nav
    val log = rememberStrengthLog { all -> all.sortedByDescending { it.start } to StrengthRecords.of(all).isNotEmpty() }
    val now = rememberMillis(60_000) / 1000
    PushedScreen(stringResource(R.string.traxk_strength_title), onBack = { n.back() }, gap = 0.dp) {
        val (sessions, measured) = log ?: return@PushedScreen
        val going = StrengthLog.underWay(sessions, now)
        if (going != null) card("going") { GoingCard(going) { n.push(Route.StrengthSession(going.start, alone = true)) } }
        card("start") {
            PillButton(
                stringResource(R.string.traxk_strength_start), { n.push(Route.StrengthSession(System.currentTimeMillis() / 1000, alone = going != null)) }, Modifier.fillMaxWidth(),
                style = if (going == null) PillStyle.FILLED else PillStyle.TONAL, large = true, icon = R.drawable.ic_add,
            )
        }
        if (sessions.any { it.work().setCount > 0 }) {
            card("exercises") {
                RowGroup {
                    if (measured) row { NavRow(stringResource(R.string.lift_exercises), stringResource(R.string.lift_page), R.drawable.ic_nav_trends) { n.push(Route.StrengthExercises) } }
                    row { NavRow(stringResource(R.string.muscle_title), stringResource(R.string.muscle_page), R.drawable.ic_accessibility) { n.push(Route.MuscleSets) } }
                }
            }
        }
        rowItems(sessions - setOfNotNull(going), key = { it.id }, gap = CARD_GAP) { s -> SessionRow(s) { n.push(Route.StrengthSession(s.start, alone = true)) } }
        card("note") { Footnote(stringResource(R.string.traxk_strength_note)) }
    }
}

/** The session under way, which most of those who come here are in the middle of. */
@Composable
private fun GoingCard(s: StrengthLog.Session, onContinue: () -> Unit) = Card {
    CardHead(stringResource(R.string.going_title), null, R.drawable.ic_fitness_center, Omb.colors.move)
    Note(contents(s))
    Note(
        listOfNotNull(
            stringResource(R.string.going_since, timeOfDay(s.start)),
            if (s.setCount > 0) stringResource(R.string.going_last, timeOfDay(s.end)) else null,
        ).joinToString("\u00A0· "),
    )
    PillButton(stringResource(R.string.going_continue), onContinue)
}

@Composable
private fun SessionRow(s: StrengthLog.Session, onClick: () -> Unit) = NavRow(whenText(s.start), contents(s), icon = R.drawable.ic_fitness_center, onClick = onClick)

/** What was done in [s], and under it with what: the names of ten exercises take four lines, and what they add up to stood at the end of them. */
@Composable
private fun contents(s: StrengthLog.Session): String {
    val volume = StrengthLog.volumeKg(s.exercises.flatMap { it.sets })
    val sets = s.work().setCount
    val warmUps = s.setCount - sets
    val done = listOfNotNull(
        if (sets > 0 || warmUps == 0) counted(R.plurals.count_sets, sets) else null,
        if (warmUps > 0) counted(R.plurals.oneset_warm_ups, warmUps) else null,
        volume?.let { stringResource(R.string.traxk_strength_volume, number(it)) },
        if (s.estimated) stringResource(R.string.traxk_strength_estimated) else null,
    ).joinToString("\u00A0· ")
    return listOf(done, s.exercises.joinToString(", ") { it.name }).filter { it.isNotEmpty() }.joinToString("\n")
}

/**
 * The session of [start], or the one going on by now, unless it was asked for [alone]. Nothing is stored until its first set; every set is stored at once, and
 * may come from the wrist too. From then on the page goes by the start of the session, which may be another than its own.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StrengthSessionScreen(start: Long, alone: Boolean = false, health: HealthViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val log = rememberStrengthLog { it to StrengthRecords.of(it) }
    val all = log?.first.orEmpty()
    val exercises = log?.second.orEmpty()
    val stored = remember(all) { StrengthLog.ofPage(all, start, System.currentTimeMillis() / 1000, alone) }
    val session = stored ?: StrengthLog.Session(start.toString(), start, emptyList())
    val beside = remember(all, stored) { stored?.let { StrengthLog.beside(all, it) } }
    val workouts by health.workouts.collectAsStateWithLifecycle()
    var exercise by rememberSaveable { mutableStateOf("") }
    // While a name is typed those that go on from it are offered. Once it is chosen, or has a set, it is those that come next.
    var typing by rememberSaveable { mutableStateOf(false) }
    // What was written by hand for the next set. Once that set is added, it is let go as soon as the log tells of it.
    var ownReps by rememberSaveable { mutableStateOf<Int?>(null) }
    var ownLoad by rememberSaveable { mutableStateOf<String?>(null) }
    var ownWarmUp by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var added by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<Editing?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    // When the session begins that this one may be joined with.
    var joining by rememberSaveable { mutableStateOf<Long?>(null) }
    val rests = remember(session) { StrengthLog.rests(session) }
    val resting = isResting(remember(session) { RestTimes.last(session) }?.set?.at)
    val times = rememberRestTimes()
    val alert = context.features.rests
    LifecycleStartEffect(session.start) {
        alert.onPage(session.start)
        onStopOrDispose { alert.offPage(session.start) }
    }
    val changes by health.changes.collectAsStateWithLifecycle()
    val hearts by produceState<Map<Long, Int>>(emptyMap(), session, changes) { value = heartAt(context, session) }
    val chosen = remember(exercises, exercise) { exercises.firstOrNull { it.isCalled(exercise) } }
    val own = remember(all, session, chosen?.name) { ExerciseNames.own(all, session, chosen?.name.orEmpty()) }
    val common = stringArrayResource(R.array.exercise_names).asList()
    val offered = remember(exercise, own, common, typing) { ExerciseNames.offered(exercise, own, common, typing) }
    LaunchedEffect(session) {
        if (added) {
            ownReps = null
            ownLoad = null
            ownWarmUp = null
            added = false
        }
    }
    // The load of another exercise would be a wrong one: where the log has none to start from, there is none.
    val next = remember(all, session, exercise, ownWarmUp) { StrengthLog.next(all, session, exercise, ownWarmUp) }
    val warmUp = ownWarmUp ?: next?.warmUp ?: false
    val reps = ownReps ?: (next ?: session.exercises.flatMap { it.sets }.maxByOrNull { it.at })?.reps ?: 10
    val load = ownLoad ?: next?.kg?.let { asTyped(it) }.orEmpty()
    val previous = remember(all, session, exercise) { StrengthLog.previous(all, exercise, session.start)?.sets.orEmpty().filter { !it.warmUp } }
    val toBeat = remember(chosen) { chosen?.let { it.holder(Kind.LOAD) ?: it.holder(Kind.SET_REPS) } }
    val goal = rememberRepGoals()?.get(StrengthLog.key(exercise))
    // Until the first set that counts: from then on the load of the day is chosen.
    val heavier = remember(chosen, goal, session) {
        if (chosen == null || goal == null || session.work().exercises.any { chosen.isCalled(it.name) }) null else HeavierLoad.last(chosen, goal, session.start)?.takeIf { it.canGoUp }
    }
    // A set noted on the wrist may have come since this was drawn. With no sets left it stays until it is deleted below.
    fun change(change: (StrengthLog.Session) -> StrengthLog.Session) = StrengthLogStore.change(context, session.start, kept = true, change)

    // Which session it is is known once the log was read.
    PushedScreen(stringResource(R.string.traxk_strength_session), onBack = { n.back() }, subtitle = if (log == null) null else whenText(session.start)) {
        if (log == null || times == null) return@PushedScreen
        if (resting) item(key = "rest") { RestTimer(session, times) }
        item(key = "entry") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OmbField(
                    stringResource(R.string.traxk_strength_exercise), exercise,
                    {
                        exercise = it
                        typing = true
                    },
                )
                if (offered.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        offered.forEach { name ->
                            PillButton(
                                name,
                                {
                                    exercise = name
                                    typing = false
                                    focus.clearFocus()
                                },
                                style = PillStyle.TONAL,
                            )
                        }
                    }
                }
                if (previous.isNotEmpty()) {
                    Text(
                        stringResource(R.string.traxk_strength_last, previous.map { setText(it) }.joinToString("\u00A0· ")),
                        Modifier.onPage(),
                        style = Omb.text.rowSub,
                        color = Omb.colors.textSecondary,
                    )
                }
                if (toBeat != null) Text(stringResource(R.string.lift_to_beat, setText(toBeat)), Modifier.onPage(), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                if (goal != null && heavier != null) HeavierText(heavier, goal, Modifier.onPage())
                SetFields(
                    reps,
                    {
                        ownReps = it
                        added = false
                    },
                    warmUp,
                    {
                        ownWarmUp = it
                        added = false
                    },
                    load,
                    {
                        ownLoad = it
                        added = false
                    },
                )
                PillButton(
                    stringResource(R.string.traxk_strength_add),
                    {
                        val entry = StrengthLog.Entry(reps, StrengthLog.parseKg(load), System.currentTimeMillis() / 1000, warmUp = warmUp)
                        val into = StrengthLogStore.change(context, { StrengthLog.ofPhone(it, start, entry.at, alone) }, kept = true) { StrengthLog.add(it, exercise, entry) }
                        alert.follow(into)
                        added = true
                        typing = false
                        // The rest begins to count above the fields, and pushes them down: the keyboard would cover them.
                        focus.clearFocus()
                    },
                    Modifier.fillMaxWidth(),
                    large = true,
                    enabled = exercise.isNotBlank() && isLoad(load),
                )
            }
        }
        session.exercises.forEachIndexed { i, e ->
            val lift = exercises.firstOrNull { it.isCalled(e.name) }
            val took = lift?.takenBySets(session.start).orEmpty()
            item(key = "ex-$i") {
                val volume = StrengthLog.volumeKg(e.sets)
                SectionTitle(listOfNotNull(e.name, volume?.let { stringResource(R.string.traxk_strength_volume, number(it)) }).joinToString("\u00A0· "))
            }
            item(key = "sets-$i") {
                RowGroup {
                    e.sets.forEachIndexed { k, set ->
                        row {
                            // Only the sets that count are numbered.
                            val number = e.sets.take(k + 1).count { !it.warmUp }
                            val title = if (set.warmUp) stringResource(R.string.oneset_warm_up_title, e.name) else stringResource(R.string.oneset_title, number, e.name)
                            ListRow(
                                title = if (set.warmUp) stringResource(R.string.oneset_warm_up_row, setText(set)) else "$number. ${setText(set)}",
                                subtitle = listOfNotNull(
                                    took[set.at]?.let { stringResource(R.string.lift_took, names(it)) },
                                    timeOfDay(set.at),
                                    rests[set.at]?.let { stringResource(R.string.traxk_strength_rested, clock(it)) },
                                    if (set.estimated) {
                                        stringResource(R.string.traxk_strength_estimated)
                                    } else {
                                        hearts[set.at]?.let { stringResource(R.string.workouts_value_bpm, it) } ?: stringResource(R.string.traxk_strength_no_heart)
                                    },
                                ).joinToString("\u00A0· "),
                                mark = if (set.at in took) ({ Icon(painterResource(R.drawable.ic_trophy), null, Modifier.size(16.dp), tint = Omb.colors.energy) }) else null,
                                onClick = { editing = Editing(e.name, title, set) },
                                trailing = { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.oneset_edit), Modifier.size(22.dp), tint = Omb.colors.textSecondary) },
                            )
                        }
                    }
                    if (lift != null) {
                        row {
                            // Those that took all the sets of the session.
                            val whole = lift.takenBy(session.start).filter { it.before != null && lift.holder(it.kind) == null }.map { it.kind }
                            NavRow(
                                stringResource(R.string.lift_page), if (whole.isEmpty()) null else stringResource(R.string.lift_to_beat, names(whole)), R.drawable.ic_nav_trends,
                            ) { n.push(Route.StrengthExercise(e.name)) }
                        }
                    }
                }
            }
        }
        if (resting) item(key = "rest-tell") { RestTelling(times.told) { alert.follow(session.start) } }
        // The band's own recording of the same time, when there is one.
        val same = workouts.orEmpty().filter { session.setCount > 0 && !session.estimated && it.start < session.end && it.end > session.start }
        if (same.isNotEmpty()) {
            item(key = "band-title") { SectionTitle(stringResource(R.string.traxk_strength_recorded)) }
            item(key = "band") {
                RowGroup {
                    same.forEach { w ->
                        row { NavRow(whenText(w.start), clock(w.seconds()), icon = R.drawable.ic_watch) { n.push(Route.Workout(w.start)) } }
                    }
                }
            }
        }
        if (stored != null) {
            item(key = "note") { NoteField(session.note, hurry = joining != null) { StrengthLogStore.note(context, session.id, it) } }
            item(key = "ways") {
                Ways {
                    if (beside != null) WayOut(stringResource(R.string.join_with, timeOfDay(beside.start))) { joining = beside.start }
                    WayOut(stringResource(R.string.traxk_strength_delete), erases = true) { deleting = true }
                }
            }
        }
        if (session.setCount > 0) item(key = "about") { Footnote(stringResource(R.string.traxk_strength_heart_note)) }
    }
    editing?.let { open ->
        // It may have been taken out on the wrist, or its time put right.
        val isHere = session.exercises.any { it.name == open.exercise && open.set in it.sets }
        if (log != null && !isHere) LaunchedEffect(Unit) { editing = null }
        if (isHere) {
            SetSheet(
                open.title, open.set,
                onSave = { new ->
                    change { StrengthLog.replace(it, open.exercise, open.set, new) }
                    editing = null
                },
                onRemove = {
                    change { StrengthLog.remove(it, open.exercise, open.set) }
                    editing = null
                },
                onDismiss = { editing = null },
            )
        }
    }
    joining?.let { other ->
        // It may be gone by now, or be a part of this one already.
        val isHere = all.any { it.id != session.id && it.isOf(other) }
        if (log != null && !isHere) LaunchedEffect(Unit) { joining = null }
        if (isHere) {
            OmbDialog(
                onDismiss = { joining = null },
                title = { Text(stringResource(R.string.join_q)) },
                confirmButton = {
                    PillButton(stringResource(R.string.join_do), {
                        StrengthLogStore.join(context, session.start, other)
                        joining = null
                    }, style = PillStyle.TEXT)
                },
                dismissButton = { PillButton(stringResource(R.string.cancel), { joining = null }, style = PillStyle.TEXT) },
            ) { BodyNote(stringResource(R.string.join_body, timeOfDay(other))) }
        }
    }
    if (deleting) {
        OmbDialog(
            onDismiss = { deleting = false },
            title = { Text(stringResource(R.string.traxk_strength_delete_q)) },
            confirmButton = {
                PillButton(stringResource(R.string.traxk_strength_delete), {
                    StrengthLogStore.delete(context, session.id)
                    n.back()
                }, style = PillStyle.TEXT, content = Omb.colors.onRoseContainer)
            },
            dismissButton = { PillButton(stringResource(R.string.cancel), { deleting = false }, style = PillStyle.TEXT) },
        ) { BodyNote(stringResource(R.string.traxk_strength_delete_body)) }
    }
}

/** What is written down of a set. */
@Composable
private fun SetFields(reps: Int, onReps: (Int) -> Unit, warmUp: Boolean, onWarmUp: (Boolean) -> Unit, load: String, onLoad: (String) -> Unit) {
    RowGroup {
        row { ListRow(stringResource(R.string.traxk_strength_reps), trailing = { Stepper(reps, 1..200, reps.toString(), onReps) }) }
        row { SwitchListRow(stringResource(R.string.oneset_warm_up), if (warmUp) stringResource(R.string.oneset_warm_up_out) else null, warmUp, onChange = onWarmUp) }
    }
    NumberField(
        stringResource(R.string.traxk_strength_load), load, onLoad, max = 7, decimal = true,
        hint = stringResource(R.string.lift_load_empty), error = if (isLoad(load)) null else stringResource(R.string.lift_load_bad),
    )
}

/** Whether [typed] can be the load of a set: nothing at all is the body's own weight. */
private fun isLoad(typed: String): Boolean = typed.isBlank() || StrengthLog.parseKg(typed) != null

/** Puts right a [set] that is written down, or takes it out. Its time stays as it is: the rest and the heart rate go by that. */
@Composable
private fun SetSheet(title: String, set: StrengthLog.Entry, onSave: (StrengthLog.Entry) -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var reps by rememberSaveable { mutableIntStateOf(set.reps) }
    var warmUp by rememberSaveable { mutableStateOf(set.warmUp) }
    var load by rememberSaveable { mutableStateOf(set.kg?.let { asTyped(it) }.orEmpty()) }
    OmbSheet(onDismiss) {
        SheetHead(title)
        SetFields(reps, { reps = it }, warmUp, { warmUp = it }, load) { load = it }
        SheetFoot(stringResource(R.string.traxk_save), { onSave(set.copy(reps = reps, kg = StrengthLog.parseKg(load), warmUp = warmUp)) }, enabled = isLoad(load)) {
            WayOut(stringResource(R.string.traxk_strength_remove_set), erases = true, onClick = onRemove)
            Cancel(onDismiss)
        }
    }
}

/** How long the typing of a note has to rest before it is written down. */
private const val NOTE_REST_MS = 500L

/**
 * The note of a session. It is written down once its typing rests, or when the field goes, and not at each letter: every time, the whole log goes to
 * the file again. What was typed isn't kept beyond that: whoever comes back to the page sees what is stored by then, and so does the page once another note
 * was joined to it. In a [hurry] nothing waits: something is about to be done with what is stored.
 */
@Composable
private fun NoteField(stored: String, hurry: Boolean, onWrite: (String) -> Unit) {
    var typed by remember { mutableStateOf<String?>(null) }
    var waits by remember { mutableStateOf(false) }
    val write by rememberUpdatedState {
        if (waits) onWrite(typed.orEmpty())
        waits = false
    }
    LaunchedEffect(typed, hurry) {
        if (!hurry) delay(NOTE_REST_MS)
        write()
    }
    LaunchedEffect(stored) { if (!waits) typed = null }
    DisposableEffect(Unit) { onDispose { write() } }
    OmbField(stringResource(R.string.traxk_plan_field_note), typed ?: stored, {
        typed = it
        waits = true
    }, breaks = true)
}

/** The rests chosen so far, and whether the end of one is [told]. */
private class RestTimesNow(val choices: List<RestTimes.Choice>, val told: Boolean)

/** Null until they are known. */
@Composable
private fun rememberRestTimes(): RestTimesNow? {
    val context = LocalContext.current
    val changes by RestTimesStore.changes.collectAsStateWithLifecycle()
    return produceState<RestTimesNow?>(null, changes) {
        value = withContext(Dispatchers.IO) { RestTimesNow(RestTimesStore.choices(context), RestTimesStore.tells(context)) }
    }.value
}

/** Whether somebody may still be resting after a set of [at]. */
@Composable
private fun isResting(at: Long?): Boolean {
    fun now() = at != null && System.currentTimeMillis() / 1000 - at <= StrengthLog.MAX_REST_S
    return produceState(now(), at) {
        value = now()
        while (value) {
            delay(5_000)
            value = now()
        }
    }.value
}

/** Time since the last set, counted from the set itself, so leaving the screen doesn't stop it. How long it should be is kept for each exercise. */
@Composable
private fun RestTimer(session: StrengthLog.Session, times: RestTimesNow) {
    val context = LocalContext.current
    val last = remember(session) { RestTimes.last(session) } ?: return
    val since = last.set.at
    val target = RestTimes.after(times.choices, last.exercise, last.set.warmUp)
    val haptics = LocalHapticFeedback.current
    val now by produceState(System.currentTimeMillis() / 1000, since) {
        while (true) {
            value = System.currentTimeMillis() / 1000
            delay(500)
        }
    }
    val elapsed = (now - since).coerceAtLeast(0)
    // Only when the target is crossed while on screen, not on coming back after it.
    var waiting by remember(since, target) { mutableStateOf(elapsed < target) }
    LaunchedEffect(elapsed >= target) {
        if (waiting && elapsed >= target) {
            waiting = false
            if (times.told) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(if (elapsed >= target) R.string.traxk_strength_rest_over else R.string.traxk_strength_rest, clock(elapsed.toInt())),
            Modifier.onPage(),
            style = Omb.text.sheetTitle,
            color = Omb.colors.text,
        )
        ChoicePills((RestTimes.OFFERED + target).distinct().sorted().map { it to clock(it) }, target) {
            RestTimesStore.choose(context, last.exercise, last.set.warmUp, it)
            context.features.rests.follow(session.start)
        }
        WholeText(stringResource(if (last.set.warmUp) R.string.rest_of_warm_up else R.string.rest_of, last.exercise), Omb.text.rowSub, Omb.colors.textSecondary, Modifier.onPage())
    }
}

/** Whether the end of a rest is [told] away from this page, and what studies say of how long one should be. */
@Composable
private fun RestTelling(told: Boolean, onChanged: () -> Unit) {
    val context = LocalContext.current
    val notices = rememberNoticeAccess(RestAlert::allowed)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RowGroup {
            row {
                SwitchListRow(stringResource(R.string.rest_tell), stringResource(R.string.rest_tell_sub), told) {
                    RestTimesStore.setTells(context, it)
                    onChanged()
                    if (it && !notices.given) notices.ask(false)
                }
            }
            if (told && !notices.given) row { HintRow(stringResource(R.string.rest_tell_band_only), stringResource(R.string.alerts_allow)) { notices.ask(true) } }
        }
        Explain(
            stringResource(R.string.rest_how_muscle),
            stringResource(R.string.rest_how_strength),
            stringResource(R.string.rest_how_doubt),
            stringResource(R.string.rest_how_band),
            modifier = Modifier.onPage(),
            label = stringResource(R.string.rest_how),
        )
    }
}

/** The band's heart rate in the minute of each set, or up to three minutes before; a set without one, or whose time is a guess, is left out. */
private suspend fun heartAt(context: android.content.Context, session: StrengthLog.Session): Map<Long, Int> = withContext(Dispatchers.IO) {
    if (session.setCount == 0) return@withContext emptyMap()
    val minutes = context.features.health.store.minutes(session.start - 180, session.end + 1).filter { (it.hr ?: 0) > 0 }
    session.exercises.flatMap { it.sets }.filter { !it.estimated }.mapNotNull { s ->
        minutes.lastOrNull { it.time in s.at - 180..s.at }?.hr?.let { s.at to it }
    }.toMap()
}
