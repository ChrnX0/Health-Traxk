package club.touchtech.openmemeband.ui.workouts

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.TrainingPlanStore
import club.touchtech.openmemeband.health.seconds
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.IconTile
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.lists.PickTimeDialog
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.lists.Stepper
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.trends.hm
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

private fun startOf(day: Long): Long = LocalDate.ofEpochDay(day).atStartOfDay(ZoneId.systemDefault()).toEpochSecond()

private fun recorded(w: HealthStore.Workout): TrainingPlan.Recorded {
    val at = Instant.ofEpochSecond(w.start).atZone(ZoneId.systemDefault())
    return TrainingPlan.Recorded(w.start, at.toLocalDate().toEpochDay(), at.hour * 60 + at.minute, Sports.of(w).code, w.seconds(), w.shownDistance())
}

/** "45m · 5.0 km", leaving out what isn't there. */
@Composable
private fun amount(minutes: Int?, metres: Int?): String? = listOfNotNull(
    minutes?.let { hm(it) },
    metres?.let { stringResource(R.string.workouts_value_km, km(it)) },
).joinToString("\u00A0· ").ifEmpty { null }

/** Ideas 059 and 060: a week of planned sessions next to what was recorded, with the user's own goals. */
@Composable
internal fun TrainingCalendarScreen(health: HealthViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val changed by TrainingPlanStore.changes.collectAsStateWithLifecycle()
    val sessions = remember(changed) { TrainingPlanStore.sessions(context) }
    val goals = remember(changed) { TrainingPlanStore.goals(context) }
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val zone = currentZone()
    val done = remember(workouts, zone) { workouts.orEmpty().map(::recorded) }
    val matched = remember(sessions, done) { TrainingPlan.match(sessions, done) }
    val today = currentDate().toEpochDay()
    var weekStart by rememberSaveable { mutableLongStateOf(TrainingPlan.weekStart(today, Period.firstDayOfWeek())) }
    val week = remember(weekStart, today, sessions, done) { TrainingPlan.week(weekStart, today, sessions, done) }
    var editing by rememberSaveable { mutableStateOf<TrainingPlan.Session?>(null) }
    var editingGoals by rememberSaveable { mutableStateOf(false) }

    fun blank(day: Long) = TrainingPlan.Session(UUID.randomUUID().toString(), day, null, done.firstOrNull()?.sport?.takeIf { it != 0 } ?: 1, 30, null)

    PushedScreen(stringResource(R.string.traxk_plan_title), onBack = { n.back() }) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RowIconButton(R.drawable.ic_chevron_left, stringResource(R.string.traxk_plan_prev)) { weekStart -= 7 }
                val dates = dateRange(LocalDate.ofEpochDay(weekStart), LocalDate.ofEpochDay(weekStart + 6))
                WholeText(
                    if (today in weekStart..weekStart + 6) stringResource(R.string.today_sub, stringResource(R.string.today_this_week), dates) else dates,
                    style = Omb.text.rowTitle,
                    color = Omb.colors.text,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
                RowIconButton(R.drawable.ic_chevron_right, stringResource(R.string.traxk_plan_next)) { weekStart += 7 }
            }
        }
        item {
            RowGroup {
                row {
                    val usual = week.usualMinutes
                    ListRow(
                        title = stringResource(R.string.traxk_plan_volume, hm(week.recordedMinutes)),
                        subtitle = listOfNotNull(
                            // Apart from the time above: a workout outside the plan isn't the plan done.
                            if (week.planned > 0) pluralStringResource(R.plurals.traxk_plan_done_of, week.planned, week.plannedDone, week.planned, hm(week.plannedMinutes)) else null,
                            goals.weeklyMinutes?.let { stringResource(R.string.traxk_plan_goal_min, hm(it)) },
                            usual?.let { stringResource(R.string.traxk_plan_usual, hm(it)) },
                        ).joinToString("\n").ifEmpty { null },
                    )
                }
                if (weekStart <= today) {
                    row {
                        ListRow(
                            title = stringResource(R.string.traxk_plan_rest, week.restDays),
                            subtitle = goals.restDays?.let { stringResource(R.string.traxk_plan_goal_rest, it) },
                        )
                    }
                }
                row { NavRow(stringResource(R.string.traxk_plan_goals)) { editingGoals = true } }
            }
        }
        item {
            PillButton(
                stringResource(R.string.traxk_plan_add),
                { editing = blank(if (today in weekStart..weekStart + 6) today else weekStart) },
                Modifier.fillMaxWidth(),
                large = true,
                icon = R.drawable.ic_add,
            )
        }
        for (day in weekStart..weekStart + 6) {
            val planned = sessions.filter { it.day == day }.sortedBy { it.minuteOfDay ?: -1 }
            val used = matched.values.map { it.start }.toSet()
            val extra = done.filter { it.day == day && it.start !in used }.sortedBy { it.start }
            if (planned.isEmpty() && extra.isEmpty()) continue
            item(key = "day-$day") { SectionTitle(dayName(startOf(day))) }
            item(key = "rows-$day") {
                RowGroup {
                    planned.forEach { s -> row { PlannedRow(s, matched[s.id], today) { editing = s } } }
                    extra.forEach { w ->
                        row {
                            ListRow(
                                title = sportName(w.sport),
                                subtitle = listOfNotNull(timeOfDay(w.start), amount(w.seconds / 60, w.distanceM), stringResource(R.string.traxk_plan_unplanned)).joinToString("\u00A0· "),
                                onClick = { n.push(Route.Workout(w.start)) },
                                leading = SportCodes.byCode(w.sport)?.let { { IconTile(sportIcon(it)) } },
                            )
                        }
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_plan_note)) }
    }

    editing?.let { s ->
        SessionSheet(
            initial = s,
            isNew = sessions.none { it.id == s.id },
            recent = remember(done) { done.map { it.sport }.filter { it != 0 }.distinct() },
            nearby = done.filter { it.day in s.day - 1..s.day + 1 },
            matched = matched[s.id],
            onSave = { all ->
                TrainingPlanStore.save(context, all)
                editing = null
            },
            onDelete = {
                TrainingPlanStore.delete(context, s.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
    if (editingGoals) {
        GoalsSheet(goals, onSave = {
            TrainingPlanStore.setGoals(context, it)
            editingGoals = false
        }, onDismiss = { editingGoals = false })
    }
}

@Composable
private fun PlannedRow(s: TrainingPlan.Session, w: TrainingPlan.Recorded?, today: Long, onClick: () -> Unit) {
    val at = s.minuteOfDay
    val state = when {
        s.status == TrainingPlan.Status.SKIPPED -> stringResource(R.string.traxk_plan_skipped)
        w != null -> stringResource(R.string.traxk_plan_recorded, amount(w.seconds / 60, w.distanceM).orEmpty())
        s.status == TrainingPlan.Status.DONE -> stringResource(R.string.traxk_plan_done_marked)
        s.day < today -> stringResource(R.string.traxk_plan_missed)
        else -> null
    }
    val plan = listOfNotNull(at?.let { timeOfDay(startOf(s.day) + it * 60L) }, amount(s.minutes, s.distanceM)).joinToString("\u00A0· ").ifEmpty { null }
    ListRow(
        title = sportName(s.sport),
        subtitle = listOfNotNull(plan, state, s.note.ifBlank { null }).joinToString("\n").ifEmpty { null },
        onClick = onClick,
        leading = {
            val icon = if (w != null || s.status == TrainingPlan.Status.DONE) R.drawable.ic_check else SportCodes.byCode(s.sport)?.let { sportIcon(it) }
            IconTile(icon ?: R.drawable.ic_event_note)
        },
    )
}

@Composable
private fun SessionSheet(
    initial: TrainingPlan.Session,
    isNew: Boolean,
    recent: List<Int>,
    nearby: List<TrainingPlan.Recorded>,
    matched: TrainingPlan.Recorded?,
    onSave: (List<TrainingPlan.Session>) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    var s by rememberSaveable { mutableStateOf(initial) }
    var weeks by rememberSaveable { mutableIntStateOf(1) }
    var pickSport by rememberSaveable { mutableStateOf(false) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    val at = s.minuteOfDay
    val minutes = s.minutes ?: 0
    val metres = s.distanceM ?: 0
    OmbSheet(onDismiss) {
        Text(stringResource(if (isNew) R.string.traxk_plan_add else R.string.traxk_plan_edit), style = Omb.text.sheetTitle, color = Omb.colors.text)
        PickerField(stringResource(R.string.traxk_plan_sport), sportName(s.sport), SportCodes.byCode(s.sport)?.let { sportIcon(it) } ?: R.drawable.ic_nav_workouts, { pickSport = true }, Modifier.fillMaxWidth())
        AdaptiveCards(
            { PickerField(stringResource(R.string.traxk_plan_date), dayName(startOf(s.day)), R.drawable.ic_calendar_today, { pickDate = true }, it) },
            {
                PickerField(
                    stringResource(R.string.traxk_plan_time),
                    at?.let { timeOfDay(startOf(s.day) + it * 60L) } ?: stringResource(R.string.traxk_plan_any_time),
                    R.drawable.ic_schedule,
                    { pickTime = true },
                    it,
                )
            },
        )
        if (at != null) PillButton(stringResource(R.string.traxk_plan_clear_time), { s = s.copy(minuteOfDay = null) }, Modifier.inLine(), style = PillStyle.TEXT)
        RowGroup {
            row {
                ListRow(stringResource(R.string.traxk_plan_target_time), trailing = {
                    val label = if (minutes == 0) stringResource(R.string.traxk_plan_none) else hm(minutes)
                    Stepper(minutes / 5, 0..72, label) { v -> s = s.copy(minutes = (v * 5).takeIf { it > 0 }) }
                })
            }
            row {
                ListRow(stringResource(R.string.traxk_plan_target_distance), trailing = {
                    val label = if (metres == 0) stringResource(R.string.traxk_plan_none) else stringResource(R.string.workouts_value_km, km(metres))
                    Stepper(metres / 500, 0..400, label) { v -> s = s.copy(distanceM = (v * 500).takeIf { it > 0 }) }
                })
            }
            if (isNew) {
                row {
                    ListRow(stringResource(R.string.traxk_plan_repeat), stringResource(R.string.traxk_plan_repeat_sub), trailing = {
                        Stepper(weeks, 1..26, weeks.toString()) { weeks = it }
                    })
                }
            }
        }
        OmbField(stringResource(R.string.traxk_plan_field_note), s.note, { s = s.copy(note = it) }, style = Omb.text.body)
        if (!isNew) {
            ChoicePills(
                listOf(
                    TrainingPlan.Status.OPEN to stringResource(R.string.traxk_plan_status_open),
                    TrainingPlan.Status.DONE to stringResource(R.string.traxk_plan_status_done),
                    TrainingPlan.Status.SKIPPED to stringResource(R.string.traxk_plan_status_skipped),
                ),
                s.status,
            ) { s = s.copy(status = it, workout = s.workout.takeIf { _ -> it != TrainingPlan.Status.SKIPPED }) }
            if (nearby.isNotEmpty() && s.status != TrainingPlan.Status.SKIPPED) {
                SectionTitle(stringResource(R.string.traxk_plan_link))
                val current = s.workout ?: matched?.start
                RowGroup {
                    nearby.sortedBy { it.start }.forEach { w ->
                        row {
                            ListRow(
                                title = sportName(w.sport),
                                subtitle = listOfNotNull(whenText(w.start), amount(w.seconds / 60, w.distanceM)).joinToString("\u00A0· "),
                                onClick = { s = s.copy(workout = w.start, status = TrainingPlan.Status.DONE) },
                                trailing = if (w.start == current) {
                                    { IconTile(R.drawable.ic_check, size = 32.dp) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                stringResource(R.string.traxk_save),
                { onSave(if (isNew) TrainingPlan.repeated(s, weeks) { UUID.randomUUID().toString() } else listOf(s)) },
                Modifier.fillMaxWidth(),
                large = true,
            )
            if (!isNew) PillButton(stringResource(R.string.traxk_plan_delete), onDelete, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
        }
    }
    if (pickSport) {
        SportPickerSheet(recent, s.sport, onPick = {
            s = s.copy(sport = it)
            pickSport = false
        }, onDismiss = { pickSport = false })
    }
    if (pickDate) PickDateDialog(LocalDate.ofEpochDay(s.day), onPick = { s = s.copy(day = it.toEpochDay()) }, onDismiss = { pickDate = false })
    if (pickTime) {
        PickTimeDialog(
            LocalTime.of((at ?: 1080) / 60, (at ?: 1080) % 60),
            is24,
            onPick = { s = s.copy(minuteOfDay = it.hour * 60 + it.minute) },
            onDismiss = { pickTime = false },
        )
    }
}

@Composable
private fun GoalsSheet(goals: TrainingPlan.Goals, onSave: (TrainingPlan.Goals) -> Unit, onDismiss: () -> Unit) {
    var minutes by rememberSaveable { mutableIntStateOf(goals.weeklyMinutes ?: 0) }
    // One more than the days, so that "no goal" and "0 rest days" stay apart.
    var rest by rememberSaveable { mutableIntStateOf(goals.restDays?.plus(1) ?: 0) }
    val none = stringResource(R.string.traxk_plan_none)
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.traxk_plan_goals), style = Omb.text.sheetTitle, color = Omb.colors.text)
        RowGroup {
            row {
                ListRow(stringResource(R.string.traxk_plan_goal_week), trailing = {
                    Stepper(minutes / 10, 0..200, if (minutes == 0) none else hm(minutes)) { minutes = it * 10 }
                })
            }
            row {
                ListRow(stringResource(R.string.traxk_plan_goal_rest_days), trailing = {
                    Stepper(rest, 0..8, if (rest == 0) none else (rest - 1).toString()) { rest = it }
                })
            }
        }
        PillButton(
            stringResource(R.string.traxk_save),
            { onSave(TrainingPlan.Goals(minutes.takeIf { it > 0 }, if (rest == 0) null else rest - 1)) },
            Modifier.fillMaxWidth(),
            large = true,
        )
    }
}
