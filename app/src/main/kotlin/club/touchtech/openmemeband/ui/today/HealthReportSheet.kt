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
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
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
import club.touchtech.openmemeband.health.byDay
import club.touchtech.openmemeband.health.daysShown
import club.touchtech.openmemeband.health.shownDistance
import club.touchtech.openmemeband.health.sleptMinutes
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.Counted
import club.touchtech.openmemeband.health.HealthReportPdf
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.Sports
import club.touchtech.openmemeband.health.alerts
import club.touchtech.openmemeband.protocol.activity.AlertEpisode
import club.touchtech.openmemeband.protocol.activity.BandAlertKind
import club.touchtech.openmemeband.protocol.activity.HealthReportPeriod
import club.touchtech.openmemeband.ui.components.KeepFirst
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.retainScope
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
    val scope = retainScope()
    var days by rememberSaveable { mutableIntStateOf(7) }
    var includeSleep by rememberSaveable { mutableStateOf(true) }
    var includeWorkouts by rememberSaveable { mutableStateOf(true) }
    var includeReadings by rememberSaveable { mutableStateOf(false) }
    var includeNoticed by rememberSaveable { mutableStateOf(false) }
    var includeDiary by rememberSaveable { mutableStateOf(false) }
    var workoutFields by rememberSaveable { mutableStateOf(ReportWorkoutField.entries.toSet()) }
    var readingFields by rememberSaveable { mutableStateOf(ReportReading.entries.toSet()) }
    var noticedKinds by rememberSaveable { mutableStateOf(BandAlertKind.entries.toSet()) }
    var selectingNights by rememberSaveable { mutableStateOf(false) }
    var excludedNights by rememberSaveable { mutableStateOf<Set<LocalDate>>(emptySet()) }
    var note by rememberSaveable { mutableStateOf("") }
    // Kept while the phone turns, and never written to disk: it is the person's health, in words.
    var preview by retain { mutableStateOf<String?>(null) }
    var preparing by retain { mutableStateOf(false) }
    var sharing by retain { mutableStateOf(false) }
    var error by retain { mutableStateOf(false) }
    val words = rememberOccurrenceWords()
    // A part with nothing chosen in it would say of every day that nothing was recorded.
    val withReadings = includeReadings && readingFields.isNotEmpty()
    val withNoticed = includeNoticed && noticedKinds.isNotEmpty()

    /** What the report says of everything there is when it's asked for: a sync can bring more while the choices are made. */
    suspend fun write(): String {
        val today = LocalDate.now()
        val span = days
        val readings = if (withReadings) withContext(Dispatchers.IO) { reportDays(health.store, span, today, health.counted.value) } else null
        val first = today.minusDays(span - 1L)
        val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        val sections = mutableListOf(resources.getString(R.string.phase9_report_title), resources.getString(R.string.phase9_report_range, dateFormat.format(first), dateFormat.format(today)), resources.getString(R.string.phase9_report_limits))
        if (includeSleep) {
            val selected = nights.orEmpty().map { it.session }.byDay(ZoneId.systemDefault()).filter { !it.main.nap }
            val report = HealthReportPeriod.sleep(today, span, selected.map { night ->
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
            val summary = HealthReportPeriod.workouts(today, span, entries)
            sections += "\n" + resources.getString(R.string.phase9_report_workouts)
            sections += resources.getString(R.string.phase9_report_workout_summary, resources.counted(R.plurals.count_workouts_recorded, summary.workouts), resources.counted(R.plurals.count_minutes, summary.totalMinutes.toInt()), resources.counted(R.plurals.count_workouts, summary.withDuration))
            workouts.orEmpty().map { it to it.localDate() }.filter { (_, date) -> date in first..today }.sortedBy { it.first.start }.forEach { (workout, date) ->
                val parts = listOfNotNull(
                    resources.getString(Sports.of(workout).nameRes),
                    workout.durationS?.let { resources.getString(R.string.traxk_report_minutes, it / 60) },
                    workout.shownDistance()?.takeIf { ReportWorkoutField.DISTANCE in workoutFields }
                        ?.let { resources.getString(R.string.traxk_report_km, String.format(locale, "%.2f", it / 1000.0)) },
                    workout.avgHr?.takeIf { it > 0 && ReportWorkoutField.HEART_RATE in workoutFields }
                        ?.let { resources.getString(R.string.traxk_report_avg_hr, it) },
                    workout.maxHr?.takeIf { it > 0 && ReportWorkoutField.HEART_RATE in workoutFields }
                        ?.let { resources.getString(R.string.traxk_report_max_hr, it) },
                    workout.kcal?.takeIf { it > 0 && ReportWorkoutField.CALORIES in workoutFields }
                        ?.let { resources.getString(R.string.today_kcal, it.toString()) },
                )
                sections += resources.getString(R.string.phase9_report_day, dateFormat.format(date), parts.joinToString("\u00A0· "))
            }
            sections += resources.getString(R.string.phase9_report_workout_limit)
        }
        if (readings != null) {
            val fields = ReportReading.entries.filter { it in readingFields }
            sections += "\n" + resources.getString(R.string.traxk_report_readings)
            fields.forEach { field ->
                val recorded = readings.filter { field in it.values }
                // Steps add up through the day, so today's would pull the average down.
                val over = recorded.filter { field != ReportReading.STEPS || it.date != today }.ifEmpty { recorded }
                val values = over.map { it.values.getValue(field) }
                val name = resources.getString(field.label)
                sections += if (values.isEmpty()) {
                    resources.getString(R.string.traxk_report_reading_none, name)
                } else {
                    resources.getString(R.string.traxk_report_reading_average, name, values.average().roundToInt(), values.min(), values.max(), values.size, resources.counted(R.plurals.count_days, span))
                }
                if (over.size < recorded.size) sections += resources.getString(R.string.traxk_report_steps_today)
            }
            readings.forEach { row ->
                val parts = fields.mapNotNull { field -> row.values[field]?.let { "${resources.getString(field.label)} $it" } }
                val text = if (parts.isEmpty()) resources.getString(R.string.traxk_table_nothing) else parts.joinToString("\u00A0· ")
                sections += resources.getString(R.string.phase9_report_day, dateFormat.format(row.date), text)
            }
            sections += resources.getString(R.string.traxk_report_reading_note)
        }
        if (withNoticed) {
            val zone = ZoneId.systemDefault()
            fun day(e: AlertEpisode) = Instant.ofEpochSecond(e.start).atZone(zone).toLocalDate()
            val episodes = withContext(Dispatchers.IO) {
                health.store.alerts(first.atStartOfDay(zone).toEpochSecond(), today.plusDays(1).atStartOfDay(zone).toEpochSecond())
            }.filter { it.kind in noticedKinds }
            sections += "\n" + resources.getString(R.string.occ_report)
            if (episodes.isEmpty()) sections += resources.getString(R.string.occ_report_none)
            episodes.groupBy { it.kind }.toSortedMap().forEach { (kind, all) ->
                val times = resources.counted(R.plurals.alerts_rules_times, all.size)
                val often = resources.getString(R.string.occ_times_in_days, times, resources.counted(R.plurals.count_days, all.distinctBy(::day).size))
                sections += resources.getString(R.string.phase9_report_day, words.kind(kind), listOfNotNull(often, words.furthest(all)).joinToString("\u00A0· "))
            }
            episodes.forEach { e ->
                val parts = listOfNotNull(words.kind(e.kind), words.hoursAndLimit(e), words.furthest(listOf(e)))
                sections += resources.getString(R.string.phase9_report_day, dateFormat.format(day(e)), parts.joinToString("\u00A0· "))
            }
            sections += resources.getString(R.string.occ_report_note)
            if (episodes.any { it.kind == BandAlertKind.IRREGULAR_RHYTHM }) {
                val how = resources.getString(R.string.occ_rhythm_how_check) + " " + resources.getString(R.string.occ_rhythm_how_false)
                sections += resources.getString(R.string.phase9_report_day, resources.getString(R.string.occ_rhythm), how)
            }
        }
        if (includeDiary) {
            sections += "\n" + resources.getString(R.string.traxk_report_diary)
            val diary = SleepDiaryStore.all(context)
            val entries = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }
                .mapNotNull { date -> diary[date.toEpochDay()]?.let { date to it } }.toList()
            if (entries.isEmpty()) sections += resources.getString(R.string.traxk_report_diary_none)
            entries.forEach { (date, entry) ->
                val factors = SleepDiaryStore.Factor.entries.filter { it.key in entry.factors }.map { resources.getString(diaryFactorLabel(it)) }
                val quality = entry.quality?.let { resources.getString(R.string.traxk_report_quality, it) }
                sections += resources.getString(R.string.phase9_report_day, dateFormat.format(date), (listOfNotNull(quality) + factors).joinToString("\u00A0· ").ifEmpty { resources.getString(R.string.traxk_report_no_grade) })
            }
        }
        if (note.isNotBlank()) sections += "\n" + resources.getString(R.string.phase9_report_context_label, note.trim())
        return sections.joinToString("\n")
    }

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
                row { SwitchListRow(stringResource(R.string.occ_report), checked = includeNoticed) { includeNoticed = it } }
                row { SwitchListRow(stringResource(R.string.traxk_report_diary), checked = includeDiary) { includeDiary = it } }
            }
            if (includeSleep && nights != null) {
                PillButton(
                    stringResource(if (selectingNights) R.string.phase9_report_hide_nights else R.string.phase9_report_choose_nights),
                    { selectingNights = !selectingNights }, style = PillStyle.OUTLINED,
                )
                if (selectingNights) {
                    val today = currentDate()
                    val first = today.minusDays(days - 1L)
                    val dates = nights.orEmpty().map { it.session }.byDay(currentZone()).filter { !it.main.nap }.map { it.date }
                        .filter { it in first..today }.sortedDescending()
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
            if (includeNoticed) FieldChips(stringResource(R.string.occ_report), BandAlertKind.entries, noticedKinds, { it.label }) { noticedKinds = it }
            OutlinedTextField(rememberHoistedTextFieldState(note) { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.phase9_report_context)) }, inputTransformation = KeepFirst(500))
            Text(stringResource(R.string.phase9_report_privacy), style = Omb.text.body, color = Omb.colors.textSecondary)
            PillButton(
                stringResource(R.string.phase9_report_review),
                {
                    preparing = true
                    scope.launch {
                        preview = write()
                        preparing = false
                    }
                },
                Modifier.fillMaxWidth(), large = true,
                enabled = !preparing && (includeSleep || includeWorkouts || withReadings || withNoticed || includeDiary) && (!includeSleep || nights != null) && (!includeWorkouts || workouts != null),
            )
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
                        try { HealthReportPdf.share(context.applicationContext, selected) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { error = true }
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

/** The last [days] days, oldest first, with whatever each one has: the numbers its own page shows. */
internal fun reportDays(store: HealthStore, days: Int, today: LocalDate = LocalDate.now(), counted: Counted? = null): List<ReportDay> {
    val first = today.minusDays(days - 1L)
    val shown = store.daysShown(ZoneId.systemDefault(), counted?.let { mapOf(it.date to it) }.orEmpty(), today, first).associateBy { it.date }
    return generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }.map { date ->
        val day = shown[date]
        val values = mapOf(
            ReportReading.RESTING_HR to day?.restingHr,
            ReportReading.SPO2 to day?.avgSpo2,
            ReportReading.STRESS to day?.avgStress,
            ReportReading.STEPS to day?.steps,
        )
        ReportDay(date, values.mapNotNull { (kind, value) -> value?.takeIf { it > 0 }?.let { kind to it } }.toMap())
    }.toList()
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
                    Modifier.heightIn(min = 36.dp).clip(OmbShapes.button)
                        .background(if (on) c.primary else c.surface)
                        .then(if (on) Modifier else Modifier.border(1.dp, c.textSecondary.copy(alpha = 0.4f), OmbShapes.button))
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
