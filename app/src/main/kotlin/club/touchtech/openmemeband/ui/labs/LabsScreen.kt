package club.touchtech.openmemeband.ui.labs

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.LabStore
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.Labs
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.FigureRow
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.currentDate
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.time.LocalDate

/** What a sheet of a page is open for: a new result of a day, or one that is there. Kept while the phone turns. */
internal class LabSheetState(val open: Long?, val day: Long, val new: (Long) -> Unit, val change: (Long) -> Unit, val close: () -> Unit)

@Composable
private fun labSheetState(): LabSheetState {
    var open by rememberSaveable { mutableStateOf<Long?>(null) }
    var day by rememberSaveable { mutableLongStateOf(0L) }
    return LabSheetState(open, day, { day = it; open = 0L }, { open = it }, { open = null })
}

@Composable
private fun Sheet(sheet: LabSheetState) {
    sheet.open?.let { LabSheet(it, sheet.day, sheet.close) }
}

@Composable
private fun results(): List<LabResult> {
    val context = LocalContext.current
    val changed by LabStore.changes.collectAsStateWithLifecycle()
    return remember(changed) { LabStore.all(context) }
}

/** The blood and urine tests: each collection, and each test over time. */
@Composable
internal fun LabsScreen() {
    val navigator = nav
    val all = results()
    val sheet = labSheetState()
    val today = currentDate().toEpochDay()
    PushedScreen(stringResource(R.string.labs_title), onBack = { navigator.back() }) {
        item(key = "add") { PillButton(stringResource(R.string.labs_add), { sheet.new(today) }, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_add) }
        if (all.isEmpty()) {
            item(key = "empty") { EmptyCard(stringResource(R.string.labs_empty), stringResource(R.string.labs_empty_sub)) }
        } else {
            val days = all.groupBy { it.day }.toSortedMap(reverseOrder())
            item(key = "days-title") { SectionTitle(stringResource(R.string.labs_collections)) }
            item(key = "days") {
                RowGroup {
                    days.forEach { (day, of) ->
                        row { NavRow(dayName(LocalDate.ofEpochDay(day)), summary(of)) { navigator.push(Route.LabDay(day)) } }
                    }
                }
            }
            item(key = "series-title") { SectionTitle(stringResource(R.string.labs_each)) }
            item(key = "series") {
                RowGroup {
                    Labs.series(all).forEach { series ->
                        val last = series.last()
                        row { Result(last, labName(last), listOfNotNull(dayName(LocalDate.ofEpochDay(last.day)), labPlace(last))) { navigator.push(Route.LabSeries(last.series)) } }
                    }
                }
            }
        }
        item(key = "note") { BodyNote(stringResource(R.string.labs_note), Modifier.onPage()) }
    }
    Sheet(sheet)
}

@Composable
private fun summary(results: List<LabResult>): String {
    val outside = results.count { it.place.outside }
    val count = counted(R.plurals.count_lab_results, results.size)
    return if (outside == 0) count else listOf(count, counted(R.plurals.count_lab_outside, outside)).joinToString(", ")
}

/** A result in a list: the figure takes the amber of "take care" outside the range, which the words under the name say too. */
@Composable
private fun Result(result: LabResult, title: String, under: List<String>, onClick: () -> Unit) {
    // A long unit beside the number would be torn in two with large letters: it goes under the name then.
    val long = result.unit.length > LONG_UNIT
    FigureRow(
        title, (if (long) listOf(result.unit) + under else under).joinToString("\u00A0· "), if (long) labValue(result, uiLocale()) else labMeasure(result),
        color = if (result.place.outside) Omb.colors.energy else Omb.colors.text, onClick = onClick,
    )
}

/** "milhões/mm³" still stands beside its number. */
private const val LONG_UNIT = 11

/** All results of one collection, in the order in which they were noted. */
@Composable
internal fun LabDayScreen(day: Long) {
    val navigator = nav
    val all = results().filter { it.day == day }
    val sheet = labSheetState()
    PushedScreen(dayName(LocalDate.ofEpochDay(day)), onBack = { navigator.back() }) {
        item(key = "add") { PillButton(stringResource(R.string.labs_add), { sheet.new(day) }, Modifier.fillMaxWidth(), large = true, icon = R.drawable.ic_add) }
        if (all.isEmpty()) item(key = "empty") { EmptyCard(stringResource(R.string.labs_empty_day)) }
        else item(key = "results") {
            RowGroup {
                all.forEach { one -> row { Result(one, labName(one), listOfNotNull(labPlace(one), labRange(one)).ifEmpty { listOf(stringResource(R.string.labs_no_range)) }) { sheet.change(one.id) } } }
            }
        }
    }
    Sheet(sheet)
}

/** One test in one unit over time. */
@Composable
internal fun LabSeriesScreen(series: String) {
    val navigator = nav
    val all = results()
    val of = all.filter { it.series == series }.sortedBy { it.day }
    val sheet = labSheetState()
    val title = of.lastOrNull()?.let { labName(it) } ?: stringResource(R.string.labs_title)
    PushedScreen(title, onBack = { navigator.back() }) {
        if (of.size > 1) item(key = "chart") { LabChart(title, of) }
        if (of.isEmpty()) item(key = "empty") { EmptyCard(stringResource(R.string.labs_empty_day)) }
        else item(key = "results") {
            RowGroup {
                of.asReversed().forEach { one ->
                    row { Result(one, dayName(LocalDate.ofEpochDay(one.day)), listOfNotNull(labPlace(one), labRange(one)).ifEmpty { listOf(stringResource(R.string.labs_no_range)) }) { sheet.change(one.id) } }
                }
            }
        }
    }
    Sheet(sheet)
}
