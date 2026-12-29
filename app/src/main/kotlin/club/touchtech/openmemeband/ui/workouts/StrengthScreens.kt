package club.touchtech.openmemeband.ui.workouts

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.rememberCoroutineScope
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
import club.touchtech.openmemeband.health.recorded
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.health.setHearts
import club.touchtech.openmemeband.protocol.activity.ExerciseNames
import club.touchtech.openmemeband.protocol.activity.HeavierLoad
import club.touchtech.openmemeband.protocol.activity.RestTimes
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.StrengthRecords
import club.touchtech.openmemeband.protocol.activity.StrengthRecords.Kind
import club.touchtech.openmemeband.protocol.activity.StrengthSummary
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
import club.touchtech.openmemeband.ui.theme.LocalReduceMotion
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.firstInText
import java.math.BigDecimal
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun number(v: Double): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(v)

/** [kg] as it is typed: with every decimal, and with no mark between the thousands, which would be read as that of the decimals. */
private fun asTyped(kg: Double): String {
    val plain = BigDecimal.valueOf(kg).stripTrailingZeros().toPlainString()
    return if (DecimalFormatSymbols.getInstance().decimalSeparator == ',') plain.replace('.', ',') else plain
}

/** The set whose sheet is open, as it was when it was opened. */
private class Editing(val exercise: String, val title: String, val set: StrengthLog.Entry) : java.io.Serializable

/** What was put in by hand for the next set. Null is what the log has for it. */
private data class Typed(
    val exercise: String? = null,
    /** While a name is typed those that go on from it are offered. Once it is chosen, or has a set, it is those that come next. */
    val typing: Boolean = false,
    val reps: Int? = null,
    val load: String? = null,
    val warmUp: Boolean? = null,
    /** How many alike, in a session that is over. */
    val sets: Int? = null,
) : java.io.Serializable

/** The sets that one tap wrote down in a session that is over, by their times, and whether it began with them. One more tap takes them back. */
private class Written(val at: List<Long>, val first: Boolean) : java.io.Serializable

/** Where the fields of the next set stand. */
private enum class Fields {
    /** Over the sets: somebody who trains comes for them. */
    ON_TOP,

    /** Under the sets, behind a button: of a session that is over, what was done comes first. */
    BEHIND,

    /** There, once that was tapped. */
    BELOW,
}

/** The key of the card with those fields. */
private const val ENTRY = "entry"

/** How many alike one tap writes down. */
private val AT_ONCE = 1..20

/** "8 × 60 kg", or "8 × body weight" when no load was written down. */
internal fun Resources.setText(e: StrengthLog.Entry): String {
    val kg = e.kg
    return if (kg == null) getString(R.string.traxk_strength_set_body, e.reps) else getString(R.string.traxk_strength_set, e.reps, number(kg))
}

@Composable
private fun setText(e: StrengthLog.Entry): String = LocalResources.current.setText(e)

/** Idea 063: the strength sessions written down so far, from the last to the first, and the last workouts that have none yet. */
@Composable
internal fun StrengthLogScreen(health: HealthViewModel = viewModel()) {
    val n = nav
    val log = rememberStrengthLog { it to StrengthRecords.of(it).isNotEmpty() }
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val recorded = remember(workouts) { workouts?.map { it.recorded() } }
    val since = currentDate().minusDays(StrengthLog.ASK_DAYS).atStartOfDay(currentZone()).toEpochSecond()
    val lines = remember(log, workouts, since) { log?.let { (sessions) -> workouts?.let { logLines(sessions, it, since) } } }
    val training = rememberTraining(health)
    val tellsItsEnd = rememberTellsItsEnd(health)
    val endSession = rememberSessionEnd()
    val now = rememberMillis(60_000) / 1000
    PushedScreen(stringResource(R.string.traxk_strength_title), onBack = { n.back() }, gap = 0.dp) {
        val (sessions, measured) = log ?: return@PushedScreen
        if (lines == null || recorded == null) return@PushedScreen
        val latest = StrengthLog.underWay(sessions, now)
        val going = latest?.takeIf { !StrengthLog.isOver(it, it.start, now, recorded, training) }
        if (going != null) card("going") {
            GoingCard(going, onEnd = if (tellsItsEnd || going.setCount == 0) null else ({ endSession(going.start, going.start) })) {
                n.push(Route.StrengthSession(going.start, alone = true))
            }
        }
        card("start") {
            PillButton(
                stringResource(R.string.traxk_strength_start),
                {
                    val at = System.currentTimeMillis() / 1000
                    n.push(Route.StrengthSession(at, alone = StrengthLog.ofPage(sessions, at, at) != null))
                },
                Modifier.fillMaxWidth(), style = if (going == null) PillStyle.FILLED else PillStyle.TONAL, large = true, icon = R.drawable.ic_add,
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
        rowItems(lines.filter { it.key != going?.id }, key = { it.key }, gap = CARD_GAP) { line ->
            val open = { n.push(Route.StrengthSession(line.start, alone = true)) }
            when (line) {
                is LogLine.Of -> SessionRow(line.session, open)
                is LogLine.Unwritten -> UnwrittenRow(line.workout, open)
            }
        }
        card("note") { Footnote(stringResource(R.string.traxk_strength_note)) }
    }
}

/** The session under way, which most of those who come here are in the middle of. One that ends by itself, with its workout, has no [onEnd]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoingCard(s: StrengthLog.Session, onEnd: (() -> Unit)?, onContinue: () -> Unit) = Card {
    CardHead(stringResource(R.string.going_title), null, R.drawable.ic_fitness_center, Omb.colors.move)
    Note(contents(s))
    Note(
        listOfNotNull(
            stringResource(R.string.going_since, timeOfDay(s.start)),
            if (s.setCount > 0) stringResource(R.string.going_last, timeOfDay(s.end)) else null,
        ).joinToString("\u00A0· "),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton(stringResource(R.string.going_continue), onContinue)
        if (onEnd != null) PillButton(stringResource(R.string.going_end), onEnd, style = PillStyle.TONAL)
    }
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
 *
 * What is written down once the session is over was done before that, and nobody knows when. So it stands at the end of it without a time: no rest begins with
 * it, and the session doesn't go on.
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
    var typed by rememberSaveable { mutableStateOf(Typed()) }
    // Once the set is added, what was put in for it is let go as soon as the log tells of it.
    var added by rememberSaveable { mutableStateOf(false) }
    var written by rememberSaveable { mutableStateOf<Written?>(null) }
    var editing by rememberSaveable { mutableStateOf<Editing?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    // When the session begins that this one may be joined with.
    var joining by rememberSaveable { mutableStateOf<Long?>(null) }
    val recorded = remember(workouts) { workouts?.map { it.recorded() } }
    val training = rememberTraining(health)
    val tellsItsEnd = rememberTellsItsEnd(health)
    val endSession = rememberSessionEnd()
    // When somebody said that they go on, though the workout of the last set has ended.
    var goesOn by rememberSaveable { mutableStateOf<Long?>(null) }
    fun isOver(at: Long) = StrengthLog.isOver(stored, start, at, recorded.orEmpty(), training, goesOn)
    val now = rememberMillis(60_000) / 1000
    val over = remember(stored, recorded, training, goesOn, now) { isOver(now) }
    val rests = remember(session) { StrengthLog.rests(session) }
    val summary = remember(all, session, exercises) { StrengthSummary.of(session, all, exercises) }
    val resting = isResting(remember(session) { RestTimes.last(session) }?.set?.at) && !over
    val times = rememberRestTimes()
    val alert = context.features.rests
    LifecycleStartEffect(session.start) {
        alert.onPage(session.start)
        onStopOrDispose { alert.offPage(session.start) }
    }
    val changes by health.changes.collectAsStateWithLifecycle()
    val hearts by produceState<Map<Long, Int>?>(null, session, changes) { value = withContext(Dispatchers.IO) { context.features.health.store.setHearts(session) } }
    // What is done now only who trains knows. Of a session that is over it is what that still lacks of the one before that it goes on like, or its last one again.
    val lacking = remember(all, session, over) {
        if (!over || session.setCount == 0) "" else ExerciseNames.next(all, session) ?: session.exercises.maxByOrNull { e -> e.sets.maxOfOrNull { it.at } ?: 0 }?.name.orEmpty()
    }
    val exercise = typed.exercise ?: lacking
    val chosen = remember(exercises, exercise) { exercises.firstOrNull { it.isCalled(exercise) } }
    val own = remember(all, session, chosen?.name) { ExerciseNames.own(all, session, chosen?.name.orEmpty()) }
    val common = stringArrayResource(R.array.exercise_names).asList()
    val offered = remember(exercise, own, common, typed.typing) { ExerciseNames.offered(exercise, own, common, typed.typing) }
    LaunchedEffect(session) {
        if (added) {
            // One exercise after the other is written down of a session that is over, and the next one is known.
            typed = Typed(typed.exercise.takeIf { !session.closed })
            added = false
        }
    }
    // The load of another exercise would be a wrong one: where the log has none to start from, there is none.
    val next = remember(all, session, exercise, typed.warmUp) { StrengthLog.next(all, session, exercise, typed.warmUp) }
    val warmUp = typed.warmUp ?: next?.warmUp ?: false
    val reps = typed.reps ?: (next ?: session.exercises.flatMap { it.sets }.maxByOrNull { it.at })?.reps ?: 10
    val load = typed.load ?: next?.kg?.let { asTyped(it) }.orEmpty()
    val alike = remember(all, session, exercise, typed.warmUp) { StrengthLog.alike(all, session, exercise, typed.warmUp) }
    val sets = if (over) typed.sets ?: alike.coerceIn(AT_ONCE) else 1
    val previous = remember(all, session, exercise) { StrengthLog.previous(all, exercise, session.start)?.sets.orEmpty().filter { !it.warmUp } }
    val toBeat = remember(chosen) { chosen?.let { it.holder(Kind.LOAD) ?: it.holder(Kind.SET_REPS) } }
    val goal = rememberRepGoals()?.get(StrengthLog.key(exercise))
    // Until the first set that counts: from then on the load of the day is chosen.
    val heavier = remember(chosen, goal, session) {
        if (chosen == null || goal == null || session.work().exercises.any { chosen.isCalled(it.name) }) null else HeavierLoad.last(chosen, goal, session.start)?.takeIf { it.canGoUp }
    }
    // The recordings of the same time, of the band or of the app, when there are some.
    val same = remember(workouts, session) {
        workouts.orEmpty().filter { session.setCount > 0 && !session.estimated && it.start <= session.end && it.recorded().until >= session.start }
    }

    // Which session it is, and whether it is over, is known once the log and the workouts were read. The fields stay where they are when its workout ends, for
    // somebody may be typing, and are back over the sets when it goes on after all.
    val known = log != null && times != null && recorded != null
    val place = if (known) rememberSaveable { mutableStateOf(if (over && session.setCount > 0) Fields.BEHIND else Fields.ON_TOP) } else null
    val state = rememberLazyListState()
    LaunchedEffect(over, known) {
        if (over || place == null) return@LaunchedEffect
        // Whoever was writing down under the sets goes along with them.
        if (place.value == Fields.BELOW) state.requestScrollToItem(0)
        place.value = Fields.ON_TOP
    }
    // Whoever ended it by hand is done with them, on whichever page that was, unless they said since, on this one, that they go on.
    val done = session.ended && (session.doneAt ?: 0) > (goesOn ?: 0)
    // Asked by the list itself as it is made: a scroll to what a tap just put there finds it then, also where the phone moves nothing.
    fun fieldsAt() = place?.value.let { if (it == Fields.ON_TOP && done) Fields.BEHIND else it }
    val scope = rememberCoroutineScope()
    val still = LocalReduceMotion.current
    val above = 2 * session.exercises.size + (if (resting) 1 else 0) + if (over && summary != null) 1 else 0
    // The sets grow above the fields: whoever writes down one after the other finds the button where it was.
    DisposableEffect(session) {
        if (added && place?.value == Fields.BELOW) state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == ENTRY }?.let { state.requestScrollToItem(above, -it.offset) }
        onDispose {}
    }

    // A set noted on the wrist may have come since this was drawn. With no sets left it stays until it is deleted below.
    fun change(change: (StrengthLog.Session) -> StrengthLog.Session) {
        StrengthLogStore.change(context, session.start, kept = true, change)
        written = null
    }

    fun type(new: Typed) {
        typed = new
        added = false
        written = null
    }

    fun add() {
        // The first tap is told of only once the log was read again. One more by then would write all of them down twice.
        if (over && added) return
        val set = StrengthLog.Entry(reps, StrengthLog.parseKg(load), System.currentTimeMillis() / 1000, warmUp = warmUp)
        // What the page says holds. It looks at the clock once a minute, so by now it may be over too.
        if (over || isOver(set.at)) {
            // The first of a session stands in the middle of its workout: another record of that one may take its place, and begin at another time.
            val around = recorded.orEmpty().firstOrNull { session.start in it.start..it.end }?.let { (it.start + it.end) / 2 } ?: session.start
            var at = emptyList<Long>()
            StrengthLogStore.change(context, { StrengthLog.ofPhone(it, start, set.at, alone, over = true) }, kept = true) { before ->
                StrengthLog.addLater(before, exercise, set, around, sets).also { at = it.times() - before.times().toSet() }
            }
            written = Written(at, first = stored == null)
            if (place?.value == Fields.BEHIND) place.value = Fields.BELOW
        } else {
            alert.follow(StrengthLogStore.change(context, { StrengthLog.ofPhone(it, start, set.at, alone) }, kept = true) { StrengthLog.add(it, exercise, set) })
        }
        added = true
        typed = typed.copy(typing = false)
        // The rest begins to count above the fields, and pushes them down: the keyboard would cover them.
        focus.clearFocus()
    }

    fun goOn() {
        goesOn = maxOf(System.currentTimeMillis() / 1000, session.end)
        // What was about to be written down is what is done next, but one set at a time.
        type(typed.copy(exercise = exercise, sets = null))
        place?.value = Fields.ON_TOP
        state.requestScrollToItem(0)
        if (stored != null) resumeSession(context, session.start)
    }

    fun end() {
        if (!endSession(session.start, start)) return
        // What was typed stays, for whoever takes it back. The page begins with what was done.
        written = null
        focus.clearFocus()
        place?.value = Fields.BEHIND
        state.requestScrollToItem(0)
    }

    val fields: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (over) {
                val mayGoOn = remember(stored, recorded, now) { StrengthLog.mayGoOn(stored, start, now, recorded.orEmpty()) }
                OverNote(stringResource(if (session.setCount == 0) R.string.later_over else R.string.later_end), if (mayGoOn) ({ goOn() }) else null)
            }
            // What was put in for the set that was just added isn't of another exercise.
            OmbField(stringResource(R.string.traxk_strength_exercise), exercise, { type((if (added) Typed() else typed).copy(exercise = it, typing = true)) })
            if (offered.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    offered.forEach { name ->
                        PillButton(
                            name,
                            {
                                type((if (added) Typed() else typed).copy(exercise = name, typing = false))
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
            // What there is to go for, for as long as there is something to go for.
            if (!over) {
                if (toBeat != null) Text(stringResource(R.string.lift_to_beat, setText(toBeat)), Modifier.onPage(), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                if (goal != null && heavier != null) HeavierText(heavier, goal, Modifier.onPage())
            }
            SetFields(
                reps, { type(typed.copy(reps = it)) }, warmUp, { type(typed.copy(warmUp = it)) }, load, { type(typed.copy(load = it)) },
                sets = if (over) sets else null, onSets = { type(typed.copy(sets = it)) },
            )
            PillButton(
                if (sets == 1) stringResource(R.string.traxk_strength_add) else counted(R.plurals.later_add, sets), { add() }, Modifier.fillMaxWidth(),
                large = true, enabled = exercise.isNotBlank() && isLoad(load),
            )
            // For as long as they stand there as they were written.
            written?.let { run ->
                val its = session.exercises.firstOrNull { e -> e.sets.map { it.at }.containsAll(run.at) } ?: return@let
                WrittenLine(its.name, run.at.size) {
                    val set = its.sets.first { it.at in run.at }
                    StrengthLogStore.change(context, session.start, kept = !run.first) { StrengthLog.without(it, run.at) }
                    type(Typed(its.name, reps = set.reps, load = set.kg?.let { asTyped(it) }.orEmpty(), warmUp = set.warmUp, sets = run.at.size))
                }
            }
        }
    }

    PushedScreen(
        stringResource(R.string.traxk_strength_session), onBack = { n.back() }, subtitle = if (log == null) null else whenText(session.start), state = state,
        actions = { if (known && !over && session.setCount > 0 && !tellsItsEnd) PillButton(stringResource(R.string.going_end), { end() }, style = PillStyle.TONAL) },
    ) {
        val fieldsAt = fieldsAt()
        if (log == null || times == null || fieldsAt == null) return@PushedScreen
        // One card, wherever it stands: from two places in the code it would be two, and moving it would take the field away from whoever is typing.
        fun entry() = item(key = ENTRY) { fields() }
        if (resting) item(key = "rest") { RestTimer(session, times) }
        if (fieldsAt == Fields.ON_TOP) entry()
        if (over && fieldsAt != Fields.ON_TOP) summary?.let { item(key = "summary") { SessionSummary(it) } }
        // Where all were written down later, that is told once, at the end of the page.
        val allLater = session.entries().all { it.later }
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
                                    if (!set.later) timeOfDay(set.at) else if (allLater) null else stringResource(R.string.later_row),
                                    rests[set.at]?.let { stringResource(R.string.traxk_strength_rested, clock(it)) },
                                    if (set.estimated) stringResource(R.string.traxk_strength_estimated) else hearts?.get(set.at)?.let { stringResource(R.string.seth_up_to, it) },
                                ).joinToString("\u00A0· ").firstInText().ifEmpty { null },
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
        if (fieldsAt == Fields.BEHIND && session.setCount > 0) {
            item(key = "more") {
                PillButton(
                    stringResource(R.string.later_more),
                    {
                        // Only the exercise of the last set stands there, for the next one: now it is the one that the session lacks.
                        if (typed == Typed(typed.exercise)) typed = Typed()
                        place?.value = Fields.BELOW
                        scope.launch { if (still) state.scrollToItem(above) else state.animateScrollToItem(above) }
                    },
                    Modifier.fillMaxWidth(), style = PillStyle.TONAL, icon = R.drawable.ic_add,
                )
            }
        } else if (fieldsAt != Fields.ON_TOP) {
            entry()
        }
        if (resting) item(key = "rest-tell") { RestTelling(times.told) { alert.follow(session.start) } }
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
        if (!hearts.isNullOrEmpty()) {
            item(key = "hearts") {
                Explain(
                    stringResource(R.string.seth_how_top), stringResource(R.string.seth_how_wrist), stringResource(R.string.seth_how_none),
                    modifier = Modifier.onPage(), label = stringResource(R.string.seth_how),
                )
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
        if (session.setCount > 0) {
            val later = if (session.entries().any { it.later }) R.string.later_why else null
            // Where a heart rate would come from is told once it is known that no set has one.
            val missing = when {
                allLater || session.estimated || hearts?.isEmpty() != true -> null
                same.isEmpty() -> R.string.seth_none_recorded
                else -> R.string.seth_none_read
            }
            item(key = "about") { Footnote(listOfNotNull(R.string.seth_correct, later, missing).map { stringResource(it) }.joinToString(" ")) }
        }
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

private fun StrengthLog.Session.entries() = exercises.flatMap { it.sets }

private fun StrengthLog.Session.times() = entries().map { it.at }

/** What is written down of a set, or of as many alike as [sets]. */
@Composable
private fun SetFields(
    reps: Int, onReps: (Int) -> Unit, warmUp: Boolean, onWarmUp: (Boolean) -> Unit, load: String, onLoad: (String) -> Unit, sets: Int? = null, onSets: (Int) -> Unit = {},
) {
    RowGroup {
        if (sets != null) row { ListRow(stringResource(R.string.later_count), trailing = { Stepper(sets, AT_ONCE, counted(R.plurals.count_sets, sets), onSets) }) }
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
        SetFields(reps, { reps = it }, warmUp, { warmUp = it }, load, { load = it })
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
    val since = last.set.restFrom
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
