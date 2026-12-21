package club.touchtech.openmemeband.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthReportPdf
import club.touchtech.openmemeband.health.recordedSleepMinutes
import club.touchtech.openmemeband.protocol.activity.HealthReportPeriod
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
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
    var days by remember { mutableIntStateOf(7) }
    var includeSleep by remember { mutableStateOf(true) }
    var includeWorkouts by remember { mutableStateOf(true) }
    var selectingNights by remember { mutableStateOf(false) }
    var excludedNights by remember { mutableStateOf<Set<LocalDate>>(emptySet()) }
    var note by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<String?>(null) }
    var sharing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    OmbSheet(onDismiss) {
        Text(stringResource(R.string.phase9_report_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
        if (preview == null) {
            Text(stringResource(R.string.phase9_report_intro), color = Omb.colors.textSecondary)
            if ((includeSleep && nights == null) || (includeWorkouts && workouts == null)) Text(stringResource(R.string.phase9_report_loading), color = Omb.colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7, 30).forEach { value -> TextButton(modifier = Modifier.semantics { selected = days == value }, onClick = { days = value; excludedNights = emptySet() }) {
                    Text((if (days == value) "✓ " else "") + stringResource(R.string.phase9_report_days, value))
                } }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(value = includeSleep, role = Role.Checkbox, onValueChange = { includeSleep = it })
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = includeSleep, onCheckedChange = null)
                Text(stringResource(R.string.phase9_report_sleep))
            }
            if (includeSleep && nights != null) {
                TextButton(onClick = { selectingNights = !selectingNights }) {
                    Text(stringResource(if (selectingNights) R.string.phase9_report_hide_nights else R.string.phase9_report_choose_nights))
                }
                if (selectingNights) {
                    val first = LocalDate.now().minusDays(days - 1L)
                    val dates = nights.orEmpty().map { it.session }.filter { !it.nap }.map { sleep ->
                        val zone = if (sleep.tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(sleep.tz) else ZoneId.systemDefault()
                        Instant.ofEpochSecond(sleep.end).atZone(zone).toLocalDate()
                    }.filter { it >= first && it <= LocalDate.now() }.distinct().sortedDescending()
                    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                    if (dates.isEmpty()) Text(stringResource(R.string.phase9_report_no_nights), color = Omb.colors.textSecondary)
                    dates.forEach { date ->
                        Row(
                            Modifier.fillMaxWidth().toggleable(value = date !in excludedNights, role = Role.Checkbox, onValueChange = { checked ->
                                excludedNights = if (checked) excludedNights - date else excludedNights + date
                            }).semantics(mergeDescendants = true) {},
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = date !in excludedNights, onCheckedChange = null)
                            Text(format.format(date), color = Omb.colors.text)
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().toggleable(value = includeWorkouts, role = Role.Checkbox, onValueChange = { includeWorkouts = it })
                    .semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = includeWorkouts, onCheckedChange = null)
                Text(stringResource(R.string.phase9_report_workouts))
            }
            OutlinedTextField(value = note, onValueChange = { if (it.length <= 500) note = it }, label = { Text(stringResource(R.string.phase9_report_context)) })
            Text(stringResource(R.string.phase9_report_privacy), color = Omb.colors.textSecondary)
            TextButton(enabled = (includeSleep || includeWorkouts) && (!includeSleep || nights != null) && (!includeWorkouts || workouts != null), onClick = {
                val today = LocalDate.now()
                val first = today.minusDays(days - 1L)
                val dateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                val sections = mutableListOf(resources.getString(R.string.phase9_report_title), resources.getString(R.string.phase9_report_range, dateFormat.format(first), dateFormat.format(today)), resources.getString(R.string.phase9_report_limits))
                if (includeSleep) {
                    val selected = nights.orEmpty().map { it.session }.filter { !it.nap }.map { sleep ->
                        val zone = if (sleep.tz in -64_800..64_800) ZoneOffset.ofTotalSeconds(sleep.tz) else ZoneId.systemDefault()
                        Instant.ofEpochSecond(sleep.end).atZone(zone).toLocalDate() to sleep
                    }
                    val report = HealthReportPeriod.sleep(today, days, selected.map { (day, sleep) ->
                        HealthReportPeriod.Night(day, sleep.recordedSleepMinutes, if (sleep.imported) HealthReportPeriod.Origin.IMPORT else HealthReportPeriod.Origin.BAND)
                    }, excludedNights)
                    sections += "\n" + resources.getString(R.string.phase9_report_sleep)
                    sections += report.averageMinutes?.let { average -> resources.getString(R.string.phase9_report_average, average / 60, average % 60, report.nightsWithDuration) }
                        ?: resources.getString(R.string.phase9_report_no_average)
                    val earlier = report.earlier
                    val recent = report.recent
                    if (earlier != null && recent != null) {
                        sections += resources.getString(R.string.phase9_report_trend, earlier.minutes / 60, earlier.minutes % 60, earlier.nights,
                            recent.minutes / 60, recent.minutes % 60, recent.nights)
                    }
                    report.days.forEach { row ->
                        val duration = row.recordedMinutes
                        val value = when {
                            row.omitted -> resources.getString(R.string.phase9_report_omitted)
                            !row.hasNight -> resources.getString(R.string.phase9_report_gap)
                            duration == null -> resources.getString(R.string.phase9_report_no_duration)
                            else -> resources.getString(R.string.phase9_report_duration, duration / 60, duration % 60)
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
                    sections += resources.getString(R.string.phase9_report_workout_summary, summary.workouts, summary.totalMinutes, summary.withDuration)
                    sections += resources.getString(R.string.phase9_report_workout_limit)
                }
                if (note.isNotBlank()) sections += "\n" + resources.getString(R.string.phase9_report_context_label, note.trim())
                preview = sections.joinToString("\n")
            }) { Text(stringResource(R.string.phase9_report_review)) }
        } else {
            Text(stringResource(R.string.phase9_report_preview), style = Omb.text.cardTitle, color = Omb.colors.text)
            Text(preview.orEmpty(), style = Omb.text.body, color = Omb.colors.text)
            if (error) Text(stringResource(R.string.phase9_report_error), color = Omb.colors.textSecondary)
            Row {
                TextButton(enabled = !sharing, onClick = { preview = null; error = false }) { Text(stringResource(R.string.phase9_report_edit)) }
                val guardExport = rememberSensitiveExport()
                TextButton(enabled = !sharing, onClick = {
                    val selected = preview ?: return@TextButton
                    guardExport {
                        sharing = true
                        scope.launch {
                            try { HealthReportPdf.share(context, selected) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { error = true }
                            finally { sharing = false }
                        }
                    }
                }) { Text(stringResource(R.string.phase9_report_share)) }
            }
        }
    }
}
