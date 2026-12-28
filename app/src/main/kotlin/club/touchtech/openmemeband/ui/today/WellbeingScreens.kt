package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.DailyMeasures
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.ui.band.ConfirmDialog
import club.touchtech.openmemeband.ui.components.AdaptiveCards
import club.touchtech.openmemeband.ui.components.Cancel
import club.touchtech.openmemeband.ui.components.Chevron
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.SheetHead
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.lists.PickTimeDialog
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.lists.RowIconButton
import club.touchtech.openmemeband.ui.lists.Stepper
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.workouts.dayName
import club.touchtech.openmemeband.ui.workouts.timeOfDay
import club.touchtech.openmemeband.ui.workouts.whenText
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val COMPARE_DAYS = 90L

/** Names offered for one tap, the person's own included. */
private const val OFFERED = 8

private val COMMON_SYMPTOMS = listOf(
    R.string.ux_symptom_head, R.string.ux_symptom_tired, R.string.ux_symptom_nausea, R.string.ux_symptom_dizzy,
    R.string.ux_symptom_muscle, R.string.ux_symptom_stomach, R.string.ux_symptom_cold, R.string.ux_symptom_anxious,
)

private fun newId(): String = UUID.randomUUID().toString()

/** An epoch day's local noon, for [dayName]. */
private fun noonOf(day: Long): Long = LocalDate.ofEpochDay(day).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

private fun dayOf(epoch: Long): Long = Instant.ofEpochSecond(epoch).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

/** Pills numbered 1 to 5; [labels] name the two ends for people who can't see the order. */
@Composable
internal fun ScalePills(title: String, low: String, high: String, value: Int?, ofTitle: Modifier = Modifier, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, ofTitle, style = Omb.text.rowTitle, color = Omb.colors.text)
        ChoicePills((1..5).map { it to if (it == 1) "1\u00A0· $low" else if (it == 5) "5\u00A0· $high" else "$it" }, value ?: 0, onSelect = onPick)
    }
}

// ---------------------------------------------------------------- Symptoms (103)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SymptomsScreen(health: HealthViewModel = viewModel()) {
    val n = nav
    val context = LocalContext.current
    val changed by WellbeingStore.changes.collectAsStateWithLifecycle()
    val stored by health.store.changes.collectAsStateWithLifecycle(0L)
    val all = remember(changed) { WellbeingStore.symptoms(context).sortedByDescending { it.start } }
    val names = remember(all) { all.map { it.name }.distinctBy { it.lowercase() } }
    var editing by rememberSaveable { mutableStateOf<Wellbeing.Symptom?>(null) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = names.firstOrNull { it == chosen } ?: names.firstOrNull()
    val today = currentDate()
    val measures by produceState<DailyMeasures?>(null, stored, today) {
        value = withContext(Dispatchers.IO) {
            DailyMeasures.read(health.store, today.minusDays(COMPARE_DAYS), today, ZoneId.systemDefault())
        }
    }
    PushedScreen(stringResource(R.string.traxk_symptom_title), onBack = { n.back() }) {
        item(key = "now") {
            val start = { name: String -> editing = Wellbeing.Symptom(newId(), name, System.currentTimeMillis() / 1000, 3, null) }
            // The person's own words first: a symptom that came back is one tap away.
            val common = COMMON_SYMPTOMS.map { stringResource(it) }
            val offered = (names + common.filter { c -> names.none { it.equals(c, ignoreCase = true) } }).take(OFFERED)
            SettingsCard(stringResource(if (names.isEmpty()) R.string.ux_symptom_now else R.string.ux_symptom_again)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    offered.forEach { PillButton(it, { start(it) }, style = PillStyle.TONAL) }
                    PillButton(stringResource(R.string.ux_symptom_other), { start("") }, icon = R.drawable.ic_add)
                }
            }
        }
        if (all.isEmpty()) {
            item(key = "why") {
                SettingsCard(stringResource(R.string.ux_symptom_why)) { BodyNote(stringResource(R.string.ux_symptom_why_sub, Wellbeing.MIN_WITH)) }
            }
        }
        val m = measures
        if (shown != null && m != null) {
            item(key = "compare-title") { SectionTitle(stringResource(R.string.traxk_symptom_compare)) }
            if (names.size > 1) item(key = "names") { ChoicePills(names.map { it to it }, shown) { chosen = it } }
            item(key = "compare") {
                val marked = remember(all, shown) { all.filter { it.name.equals(shown, ignoreCase = true) }.map { dayOf(it.start) }.toSet() }
                RowGroup {
                    row { CompareRow(stringResource(R.string.traxk_symptom_sleep), Wellbeing.compare(m.sleepMin, marked)) { formatMinutes(it.roundToInt()) } }
                    row { CompareRow(stringResource(R.string.traxk_symptom_rest), Wellbeing.compare(m.restingHr, marked)) { stringResource(R.string.workouts_value_bpm, it.roundToInt()) } }
                    row { CompareRow(stringResource(R.string.traxk_symptom_workout), Wellbeing.compare(m.workoutMin, marked)) { stringResource(R.string.traxk_plan_min, it.roundToInt()) } }
                }
            }
            item(key = "compare-note") { Footnote(stringResource(R.string.traxk_symptom_compare_note, COMPARE_DAYS.toInt())) }
        }
        if (all.isNotEmpty()) {
            item(key = "list") {
                RowGroup {
                    all.forEach { s ->
                        row {
                            ListRow(
                                title = s.name,
                                subtitle = listOfNotNull(
                                    whenText(s.start),
                                    stringResource(R.string.traxk_symptom_level, s.intensity),
                                    s.minutes?.let { formatMinutes(it) },
                                    s.note.ifBlank { null },
                                ).joinToString("\u00A0· "),
                                onClick = { editing = s },
                                trailing = { Chevron() },
                            )
                        }
                    }
                }
            }
        }
        item(key = "about") { Footnote(stringResource(R.string.traxk_symptom_note)) }
    }
    editing?.let { s ->
        SymptomSheet(
            initial = s,
            names = names,
            isNew = all.none { it.id == s.id },
            onSave = {
                WellbeingStore.save(context, it)
                editing = null
            },
            onDelete = {
                WellbeingStore.deleteSymptom(context, s.id)
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun CompareRow(label: String, c: Wellbeing.Comparison?, format: @Composable (Double) -> String) {
    ListRow(
        title = label,
        subtitle = if (c == null) {
            stringResource(R.string.traxk_symptom_few, Wellbeing.MIN_WITH, Wellbeing.MIN_WITHOUT)
        } else {
            stringResource(
                R.string.traxk_symptom_medians,
                format(c.withMedian), counted(R.plurals.count_days, c.withDays), format(c.withoutMedian), counted(R.plurals.count_days, c.withoutDays),
            )
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SymptomSheet(
    initial: Wellbeing.Symptom,
    names: List<String>,
    isNew: Boolean,
    onSave: (Wellbeing.Symptom) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var s by rememberSaveable { mutableStateOf(initial) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    var pickTime by rememberSaveable { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochSecond(s.start).atZone(zone)
    val minutes = s.minutes ?: 0
    OmbSheet(onDismiss) {
        SheetHead(stringResource(if (isNew) R.string.traxk_symptom_add else R.string.traxk_symptom_edit))
        OmbField(stringResource(R.string.traxk_symptom_name), s.name, { s = s.copy(name = it) }, max = 60)
        val offered = names.filter { !it.equals(s.name.trim(), ignoreCase = true) }.take(6)
        if (isNew && offered.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                offered.forEach { PillButton(it, { s = s.copy(name = it) }, style = PillStyle.TONAL) }
            }
        }
        ScalePills(
            stringResource(R.string.traxk_symptom_intensity), stringResource(R.string.traxk_symptom_slight), stringResource(R.string.traxk_symptom_strong), s.intensity,
        ) { s = s.copy(intensity = it) }
        AdaptiveCards(
            { PickerField(stringResource(R.string.traxk_plan_date), dayName(s.start), R.drawable.ic_calendar_today, { pickDate = true }, it) },
            {
                PickerField(stringResource(R.string.traxk_plan_time), timeOfDay(s.start), R.drawable.ic_schedule, { pickTime = true }, it)
            },
        )
        RowGroup {
            row {
                ListRow(stringResource(R.string.traxk_plan_target_time), trailing = {
                    Stepper(minutes / 15, 0..192, if (minutes == 0) stringResource(R.string.traxk_plan_none) else formatMinutes(minutes)) { v ->
                        s = s.copy(minutes = (v * 15).takeIf { it > 0 })
                    }
                })
            }
        }
        OmbField(stringResource(R.string.traxk_plan_field_note), s.note, { s = s.copy(note = it) }, max = 280, style = Omb.text.body)
        val ahead = s.start > System.currentTimeMillis() / 1000
        if (ahead) BodyNote(stringResource(R.string.traxk_symptom_ahead), error = true)
        SheetFoot(stringResource(R.string.traxk_save), { onSave(s.copy(name = s.name.trim(), note = s.note.trim())) }, enabled = s.name.isNotBlank() && !ahead) {
            if (!isNew) WayOut(stringResource(R.string.traxk_symptom_delete), erases = true, onClick = onDelete)
            Cancel(onDismiss)
        }
    }
    if (pickDate) {
        PickDateDialog(at.toLocalDate(), { s = s.copy(start = it.atTime(at.toLocalTime()).atZone(zone).toEpochSecond()) }, { pickDate = false }, latest = LocalDate.now())
    }
    if (pickTime) {
        PickTimeDialog(
            at.toLocalTime(), android.text.format.DateFormat.is24HourFormat(LocalContext.current),
            { s = s.copy(start = at.toLocalDate().atTime(it).atZone(zone).toEpochSecond()) }, { pickTime = false },
        )
    }
}

// ---------------------------------------------------------------- Tips being tried (044)

/** [suggested] is text brought from an answer, to edit before it is kept. */
@Composable
internal fun TipsScreen(suggested: String = "") {
    val n = nav
    val context = LocalContext.current
    val changed by WellbeingStore.changes.collectAsStateWithLifecycle()
    val tips = remember(changed) { WellbeingStore.tips(context).sortedByDescending { it.since } }
    var text by rememberSaveable { mutableStateOf(suggested) }
    var days by rememberSaveable { mutableIntStateOf(7) }
    val today = currentDate().toEpochDay()
    PushedScreen(stringResource(R.string.traxk_tip_title), onBack = { n.back() }) {
        item(key = "new") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OmbField(stringResource(R.string.traxk_tip_field), text, { text = it }, max = 500, style = Omb.text.body)
                RowGroup {
                    row { ListRow(stringResource(R.string.traxk_tip_after), trailing = { Stepper(days, 1..60, days.toString()) { days = it } }) }
                }
                PillButton(stringResource(R.string.traxk_tip_add), {
                    WellbeingStore.save(context, Wellbeing.Tip(newId(), text.trim(), today, today + days))
                    text = ""
                }, Modifier.fillMaxWidth(), large = true, enabled = text.isNotBlank())
            }
        }
        val open = tips.filter { it.outcome == null }
        if (open.isNotEmpty()) {
            item(key = "open-title") { SectionTitle(stringResource(R.string.traxk_tip_open)) }
            open.forEach { t ->
                item(key = t.id) {
                    if (t.review <= today) {
                        TipReviewCard(t)
                    } else {
                        RowGroup {
                            row { TipRow(t.text, stringResource(R.string.traxk_tip_review_on, dayName(noonOf(t.review), inside = true)), t.id) }
                        }
                    }
                }
            }
        }
        val answered = tips.filter { it.outcome != null }
        if (answered.isNotEmpty()) {
            item(key = "done-title") { SectionTitle(stringResource(R.string.traxk_tip_done)) }
            item(key = "done") {
                RowGroup {
                    answered.forEach { t ->
                        row { TipRow(t.text, listOfNotNull(t.outcome?.let { stringResource(it.label()) }, dayName(noonOf(t.since), inside = true)).joinToString("\u00A0· "), t.id) }
                    }
                }
            }
        }
        item(key = "about") { Footnote(stringResource(R.string.traxk_tip_note)) }
    }
}

@Composable
private fun TipRow(text: String, sub: String, id: String) {
    val context = LocalContext.current
    ListRow(text, sub, trailing = {
        RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.traxk_tip_delete)) { WellbeingStore.deleteTip(context, id) }
    })
}

private fun Wellbeing.Outcome.label(): Int = when (this) {
    Wellbeing.Outcome.HELPED -> R.string.traxk_tip_helped
    Wellbeing.Outcome.NO_CHANGE -> R.string.traxk_tip_no_change
    Wellbeing.Outcome.NOT_PRACTICAL -> R.string.traxk_tip_not_practical
}

/** Asks how a tip went, once its day has come. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TipReviewCard(tip: Wellbeing.Tip) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(Omb.colors.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.traxk_tip_ask), style = Omb.text.cardTitle, color = Omb.colors.text)
        Text(tip.text, style = Omb.text.body, color = Omb.colors.textSecondary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Wellbeing.Outcome.entries.forEach { o ->
                PillButton(stringResource(o.label()), { WellbeingStore.save(context, tip.copy(outcome = o)) }, style = PillStyle.TONAL)
            }
            PillButton(stringResource(R.string.traxk_tip_later), {
                WellbeingStore.save(context, tip.copy(review = LocalDate.now().toEpochDay() + 7))
            }, style = PillStyle.TEXT)
        }
    }
}

// ---------------------------------------------------------------- Goal pauses (104)

@Composable
internal fun GoalPausesScreen() {
    val n = nav
    val context = LocalContext.current
    val changed by WellbeingStore.changes.collectAsStateWithLifecycle()
    val pauses = remember(changed) { WellbeingStore.pauses(context).sortedByDescending { it.from } }
    val today = currentDate().toEpochDay()
    var from by rememberSaveable { mutableStateOf(today) }
    var days by rememberSaveable { mutableIntStateOf(1) }
    var reason by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    PushedScreen(stringResource(R.string.traxk_pause_title), onBack = { n.back() }) {
        item(key = "new") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                PickerField(stringResource(R.string.traxk_pause_from), dayName(noonOf(from)), R.drawable.ic_calendar_today, { picking = true }, Modifier.fillMaxWidth())
                RowGroup {
                    row { ListRow(stringResource(R.string.traxk_pause_days), trailing = { Stepper(days, 1..90, days.toString()) { days = it } }) }
                }
                OmbField(stringResource(R.string.traxk_pause_reason), reason, { reason = it }, max = 80)
                val paused = pauses.any { from >= it.from && from + days - 1 <= it.to }
                if (paused) Text(stringResource(R.string.traxk_pause_already), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                PillButton(stringResource(R.string.traxk_pause_add), {
                    WellbeingStore.save(context, Wellbeing.Pause(newId(), from, from + days - 1, reason.trim()))
                    reason = ""
                }, Modifier.fillMaxWidth(), large = true, enabled = !paused)
            }
        }
        if (pauses.isNotEmpty()) {
            item(key = "list") {
                RowGroup {
                    pauses.forEach { p ->
                        row {
                            ListRow(
                                title = if (p.from == p.to) dayName(noonOf(p.from)) else dateRange(LocalDate.ofEpochDay(p.from), LocalDate.ofEpochDay(p.to)),
                                subtitle = p.reason.ifBlank { null },
                                trailing = {
                                    RowIconButton(R.drawable.ic_delete_outline, stringResource(R.string.traxk_pause_delete)) { deleting = p.id }
                                },
                            )
                        }
                    }
                }
            }
        }
        item(key = "about") { Footnote(stringResource(R.string.traxk_pause_note)) }
    }
    deleting?.let { id ->
        ConfirmDialog(
            question = stringResource(R.string.traxk_pause_delete_q),
            confirm = stringResource(R.string.alarms_delete),
            onConfirm = {
                deleting = null
                WellbeingStore.deletePause(context, id)
            },
            onDismiss = { deleting = null },
        )
    }
    if (picking) PickDateDialog(LocalDate.ofEpochDay(from), { from = it.toEpochDay() }, { picking = false })
}
