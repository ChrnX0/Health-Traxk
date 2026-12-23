package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.health.aggregate
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.health.summary
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthReportPdf
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.protocol.activity.HealthReportPeriod
import club.touchtech.openmemeband.protocol.activity.DailyTotals
import club.touchtech.openmemeband.protocol.activity.LocalDayWindow
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.settings.ChoicePills
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.trends.diaryFactorLabel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

@Composable
internal fun HealthReportSheet(health: HealthViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    val nights by health.nights.collectAsStateWithLifecycle()
    val workouts by health.workouts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var days by rememberSaveable { mutableIntStateOf(7) }
    var includeSleep by rememberSaveable { mutableStateOf(true) }
    var includeWorkouts by rememberSaveable { mutableStateOf(true) }
    var includeReadings by rememberSaveable { mutableStateOf(false) }
    var includeDiary by rememberSaveable { mutableStateOf(false) }
    var workoutFields by rememberSaveable { mutableStateOf(ReportWorkoutField.entries.toSet()) }
    var readingFields by rememberSaveable { mutableStateOf(ReportReading.entries.toSet()) }
    val readings by produceState<List<ReportDay>?>(null, days, includeReadings) {
        value = null
        if (includeReadings) value = withContext(Dispatchers.IO) { reportDays(health.store, days) }
    }
    val diary = remember(includeDiary) { if (includeDiary) SleepDiaryStore.all(context) else emptyMap() }
    var selectingNights by rememberSaveable { mutableStateOf(false) }
    var excludedNights by rememberSaveable { mutableStateOf<Set<LocalDate>>(emptySet()) }
    var note by rememberSaveable { mutableStateOf("") }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf(false) }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.phase9_report_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        if (preview == null) {
            Text(stringResource(R.string.phase9_report_intro), style = Omb.text.body, color = Omb.colors.textSecondary)
            if ((includeSleep && nights == null) || (includeWorkouts && workouts == null)) Text(stringResource(R.string.phase9_report_loading), style = Omb.text.body, color = Omb.colors.textSecondary)
            ChoicePills(listOf(7, 30).map { it to stringResource(R.string.phase9_report_days, it) }, days) {
                days = it
                excludedNights = emptySet()
            }
            RowGroup {
                row { SwitchListRow(stringResource(R.string.phase9_report_sleep), checked = includeSleep) { includeSleep = it } }
                row { SwitchListRow(stringResource(R.string.phase9_report_workouts), checked = includeWorkouts) { includeWorkouts = it } }
                row { SwitchListRow(stringResource(R.string.traxk_report_readings), checked = includeReadings) { includeReadings = it } }
                row { SwitchListRow(stringResource(R.string.traxk_report_diary), checked = includeDiary) { includeDiary = it } }
            }
            if (includeSleep && nights != null) {
                PillButton(
                    stringResource(if (selectingNights) R.string.phase9_report_hide_nights else R.string.phase9_report_choose_nights),
                    { selectingNights = !selectingNights }, style = PillStyle.OUTLINED,
                )
                if (selectingNights) {
                    val first = LocalDate.now().minusDays(days - 1L)
                    val dates = nights.orEmpty().map { it.session }.filter { !it.nap }.map { sleep ->
                        val zone = if (sleep.tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(sleep.tz) else ZoneId.systemDefault()
                        Instant.ofEpochSecond(sleep.end).atZone(zone).toLocalDate()
                    }.filter { it >= first && it <= LocalDate.now() }.distinct().sortedDescending()
                    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                    if (dates.isEmpty()) {
                        Text(stringResource(R.string.phase9_report_no_nights), style = Omb.text.body, color = Omb.colors.textSecondary)
                    } else {
                        RowGroup {
                            dates.forEach { date ->
                                row {
                                    SwitchListRow(format.format(date), checked = date !in excludedNights) { checked ->
                                        excludedNights = if (checked) excludedNights - date else excludedNights + date
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (includeWorkouts) FieldChips(stringResource(R.string.phase9_report_workouts), ReportWorkoutField.entries, workoutFields, { it.label }) { workoutFields = it }
            if (includeReadings) FieldChips(stringResource(R.string.traxk_report_readings), ReportReading.entries, readingFields, { it.label }) { readingFields = it }
            OutlinedTextField(value = note, onValueChange = { if (it.length <= 500) note = it }, label = { Text(stringResource(R.string.phase9_report_context)) }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.phase9_report_privacy), style = Omb.text.body, color = Omb.colors.textSecondary)
            PillButton(stringResource(R.string.phase9_report_review), {
                val today = LocalDate.now()
                val first = today.minusDays(days - 1L)
                val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                val sections = mutableListOf(resources.getString(R.string.phase9_report_title), resources.getString(R.string.phase9_report_range, dateFormat.format(first), dateFormat.format(today)), resources.getString(R.string.phase9_report_limits))
                if (includeSleep) {
                    val selected = nights.orEmpty().map { it.session }.byDay(ZoneId.systemDefault()).filter { !it.main.nap }
                    val report = HealthReportPeriod.sleep(today, days, selected.map { night ->
                        HealthReportPeriod.Night(night.date, night.sleptMinutes, if (night.main.imported) HealthReportPeriod.Origin.IMPORT else HealthReportPeriod.Origin.BAND)
                    }, excludedNights)
                    sections += "\n" + resources.getString(R.string.phase9_report_sleep)
                    sections += report.averageMinutes?.let { average -> resources.getString(R.string.phase9_report_average, formatMinutes(average), resources.counted(R.plurals.count_nights, report.nightsWithDuration)) }
                        ?: resources.getString(R.string.phase9_report_no_average)
                    val earlier = report.earlier
                    val recent = report.recent
                    if (earlier != null && recent != null) {
                        sections += resources.getString(R.string.phase9_report_trend, formatMinutes(earlier.minutes), resources.counted(R.plurals.count_nights, earlier.nights),
                            formatMinutes(recent.minutes), resources.counted(R.plurals.count_nights, recent.nights))
                    }
                    report.days.forEach { row ->
                        val duration = row.recordedMinutes
                        val value = when {
                            row.omitted -> resources.getString(R.string.phase9_report_omitted)
                            !row.hasNight -> resources.getString(R.string.phase9_report_gap)
                            duration == null -> resources.getString(R.string.phase9_report_no_duration)
                            else -> resources.getString(R.string.phase9_report_duration, formatMinutes(duration))
                        }
                        val rendered = if (row.hasNight) resources.getString(R.string.phase9_report_with_source, value,
                            resources.getString(if (row.origin == HealthReportPeriod.Origin.IMPORT) R.string.phase9_report_source_import else R.string.phase9_report_source_band)) else value
                        sections += resources.getString(R.string.phase9_report_day, dateFormat.format(row.day), rendered)
                    }
                }
                if (includeWorkouts) {
                    val entries = workouts.orEmpty().map { workout ->
                        val zone = if (workout.tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(workout.tz) else ZoneId.systemDefault()
                        val date = Instant.ofEpochSecond(workout.start).atZone(zone).toLocalDate()
                        HealthReportPeriod.Workout(date, workout.durationS)
                    }
                    val summary = HealthReportPeriod.workouts(today, days, entries)
                    sections += "\n" + resources.getString(R.string.phase9_report_workouts)
                    sections += resources.getString(R.string.phase9_report_workout_summary, resources.counted(R.plurals.count_workouts_recorded, summary.workouts), resources.counted(R.plurals.count_minutes, summary.totalMinutes.toInt()), resources.counted(R.plurals.count_workouts, summary.withDuration))
                    workouts.orEmpty().map { it to it.localDate() }.filter { (_, date) -> date in first..today }.sortedBy { it.first.start }.forEach { (workout, date) ->
                        val parts = listOfNotNull(
                            resources.getString(Sports.of(workout).nameRes),
                            workout.durationS?.let { resources.getString(R.string.traxk_report_minutes, it / 60) },
                            workout.distanceM?.takeIf { it > 0 && ReportWorkoutField.DISTANCE in workoutFields }
                                ?.let { resources.getString(R.string.traxk_report_km, String.format(locale, "%.2f", it / 1000.0)) },
                            workout.avgHr?.takeIf { it > 0 && ReportWorkoutField.HEART_RATE in workoutFields }
                                ?.let { resources.getString(R.string.traxk_report_avg_hr, it) },
                            workout.maxHr?.takeIf { it > 0 && ReportWorkoutField.HEART_RATE in workoutFields }
                                ?.let { resources.getString(R.string.traxk_report_max_hr, it) },
                            workout.kcal?.takeIf { it > 0 && ReportWorkoutField.CALORIES in workoutFields }
                                ?.let { resources.getString(R.string.today_kcal, it.toString()) },
                        )
                        sections += resources.getString(R.string.phase9_report_day, dateFormat.format(date), parts.joinToString(" · "))
                    }
                    sections += resources.getString(R.string.phase9_report_workout_limit)
                }
                if (includeReadings) {
                    val rows = readings.orEmpty()
                    val fields = ReportReading.entries.filter { it in readingFields }
                    sections += "\n" + resources.getString(R.string.traxk_report_readings)
                    fields.forEach { field ->
                        val values = rows.mapNotNull { it.values[field] }
                        val name = resources.getString(field.label)
                        sections += if (values.isEmpty()) {
                            resources.getString(R.string.traxk_report_reading_none, name)
                        } else {
                            resources.getString(R.string.traxk_report_reading_average, name, values.average().roundToInt(), values.min(), values.max(), values.size, resources.counted(R.plurals.count_days, days))
                        }
                    }
                    rows.forEach { row ->
                        val parts = fields.mapNotNull { field -> row.values[field]?.let { "${resources.getString(field.label)} $it" } }
                        val text = if (parts.isEmpty()) resources.getString(R.string.traxk_table_nothing) else parts.joinToString(" · ")
                        sections += resources.getString(R.string.phase9_report_day, dateFormat.format(row.date), text)
                    }
                    sections += resources.getString(R.string.traxk_report_reading_note)
                }
                if (includeDiary) {
                    sections += "\n" + resources.getString(R.string.traxk_report_diary)
                    val entries = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }
                        .mapNotNull { date -> diary[date.toEpochDay()]?.let { date to it } }.toList()
                    if (entries.isEmpty()) sections += resources.getString(R.string.traxk_report_diary_none)
                    entries.forEach { (date, entry) ->
                        val factors = SleepDiaryStore.Factor.entries.filter { it.key in entry.factors }.map { resources.getString(diaryFactorLabel(it)) }
                        val quality = entry.quality?.let { resources.getString(R.string.traxk_report_quality, it) }
                        sections += resources.getString(R.string.phase9_report_day, dateFormat.format(date), (listOfNotNull(quality) + factors).joinToString(" · ").ifEmpty { resources.getString(R.string.traxk_report_no_grade) })
                    }
                }
                if (note.isNotBlank()) sections += "\n" + resources.getString(R.string.phase9_report_context_label, note.trim())
                preview = sections.joinToString("\n")
            }, Modifier.fillMaxWidth(), large = true, enabled = (includeSleep || includeWorkouts || includeReadings || includeDiary) && (!includeReadings || readings != null) && (!includeSleep || nights != null) && (!includeWorkouts || workouts != null))
        } else {
            Text(stringResource(R.string.phase9_report_preview), style = Omb.text.cardTitle, color = Omb.colors.text)
            Text(preview.orEmpty(), style = Omb.text.body, color = Omb.colors.text)
            if (error) Text(stringResource(R.string.phase9_report_error), style = Omb.text.body, color = Omb.colors.textSecondary)
            val guardExport = rememberSensitiveExport()
            PillButton(stringResource(R.string.phase9_report_share), {
                val selected = preview
                if (selected != null) guardExport {
                    sharing = true
                    scope.launch {
                        try { HealthReportPdf.share(context, selected) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { error = true }
                        finally { sharing = false }
                    }
                }
            }, Modifier.fillMaxWidth(), large = true, enabled = !sharing)
            PillButton(stringResource(R.string.phase9_report_edit), { preview = null; error = false }, Modifier.fillMaxWidth(), style = PillStyle.OUTLINED, enabled = !sharing)
        }
    }
}

/** What a workout's line may carry besides its date, sport and duration. */
private enum class ReportWorkoutField(val label: Int) {
    DISTANCE(R.string.traxk_field_distance),
    HEART_RATE(R.string.traxk_field_hr_summary),
    CALORIES(R.string.traxk_field_calories),
}

internal enum class ReportReading(val label: Int) {
    RESTING_HR(R.string.trends_resting_hr),
    SPO2(R.string.trends_spo2),
    STRESS(R.string.trends_stress),
    STEPS(R.string.trends_steps),
}

internal class ReportDay(val date: LocalDate, val values: Map<ReportReading, Int>)

/** The last [days] days, oldest first, with whatever each one has. */
internal fun reportDays(store: HealthStore, days: Int): List<ReportDay> {
    val today = LocalDate.now()
    return (days - 1 downTo 0).map { back ->
        val date = today.minusDays(back.toLong())
        val (start, end) = LocalDayWindow.bounds(date, ZoneId.systemDefault())
        val summary = store.summary(date)
        val day = store.aggregate(start, end)
        val steps = DailyTotals.resolve(day.steps, day.activeKcal, day.activeKcalFloor, summary?.toSummaryCounters()).steps
        val values = listOf(
            ReportReading.RESTING_HR to summary?.restingHr,
            ReportReading.SPO2 to (summary?.avgSpo2 ?: day.avgSpo2),
            ReportReading.STRESS to (summary?.avgStress ?: day.avgStress),
            ReportReading.STEPS to steps,
        )
        ReportDay(date, values.mapNotNull { (kind, value) -> value?.takeIf { it > 0 }?.let { kind to it } }.toMap())
    }
}

private fun HealthStore.Workout.localDate(): LocalDate {
    val zone = if (tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(tz) else ZoneId.systemDefault()
    return Instant.ofEpochSecond(start).atZone(zone).toLocalDate()
}

/** What goes into a section's lines: any of [options], or none. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> FieldChips(title: String, options: List<T>, chosen: Set<T>, label: (T) -> Int, onChange: (Set<T>) -> Unit) {
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = Omb.text.rowTitle, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                val on = option in chosen
                Row(
                    Modifier.heightIn(min = 36.dp).clip(CircleShape)
                        .background(if (on) c.primary else c.surface)
                        .then(if (on) Modifier else Modifier.border(1.dp, c.textSecondary.copy(alpha = 0.4f), CircleShape))
                        .toggleable(value = on, role = Role.Checkbox) { onChange(if (on) chosen - option else chosen + option) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (on) Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = c.onPrimary)
                    Text(stringResource(label(option)), style = Omb.text.chip, color = if (on) c.onPrimary else c.text)
                }
            }
        }
    }
}
