package club.touchtech.openmemeband.ui.settings

import android.app.Application
import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthConnectExport
import club.touchtech.openmemeband.health.HealthConnectSources
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SportCodes
import club.touchtech.openmemeband.health.TrackImport
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.data.SessionOverlap
import club.touchtech.openmemeband.protocol.data.SourceComparison
import club.touchtech.openmemeband.protocol.fit.TrackActivity
import club.touchtech.openmemeband.protocol.fit.TrackFileException
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.lists.PickDateDialog
import club.touchtech.openmemeband.ui.lists.PickerField
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------ Workouts from other apps' files (071)

/** Holds the picked files' activities between the preview and the import. */
class TrackImportViewModel(application: Application) : AndroidViewModel(application) {
    data class State(
        val running: Boolean = false,
        val report: TrackImport.Report? = null,
        /** Starts of the activities that would be written. */
        val chosen: Set<Long> = emptySet(),
        val imported: Int? = null,
        val failed: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun read(uris: List<Uri>) = work {
        val report = TrackImport.read(getApplication(), HealthStore.get(getApplication()), uris)
        State(
            report = report,
            chosen = report.found.filter { it.match == SessionOverlap.Match.NEW }.mapTo(HashSet()) { it.activity.start },
        )
    }

    fun toggle(activity: TrackActivity) {
        val s = _state.value
        val on = activity.start in s.chosen
        _state.value = s.copy(chosen = if (on) s.chosen - activity.start else s.chosen + activity.start)
    }

    fun save() {
        val s = _state.value
        val chosen = s.report?.found?.filter { it.match == SessionOverlap.Match.NEW && it.activity.start in s.chosen }?.map { it.activity }.orEmpty()
        if (chosen.isEmpty()) return
        work { State(imported = TrackImport.save(HealthStore.get(getApplication()), chosen)) }
    }

    fun cancel() {
        _state.value = State()
    }

    private fun work(block: () -> State) {
        if (_state.value.running) return
        _state.value = _state.value.copy(running = true, failed = false, imported = null)
        viewModelScope.launch(Dispatchers.IO) {
            _state.value = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Track import failed (${e.javaClass.simpleName})")
                State(failed = true)
            }
        }
    }
}

@Composable
internal fun ImportTracksPage(vm: TrackImportViewModel = viewModel()) {
    val navigator = nav
    val state by vm.state.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.read(uris)
    }
    val report = state.report
    PushedScreen(stringResource(R.string.traxk_tracks_title), onBack = { navigator.back() }) {
        item {
            SettingsCard(null) {
                BodyNote(stringResource(R.string.traxk_tracks_body))
                state.imported?.let { Text(stringResource(R.string.traxk_tracks_done, it), style = Omb.text.rowTitle, color = Omb.colors.text) }
                if (state.failed) BodyNote(stringResource(R.string.traxk_import_failed), error = true)
                if (state.running) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Omb.colors.primary, trackColor = Omb.colors.surface)
                } else {
                    // Few phones know these files' types, so every file is offered and the content decides.
                    PillButton(
                        stringResource(R.string.traxk_tracks_choose),
                        { launcher.launch(arrayOf("*/*")) },
                        Modifier.fillMaxWidth(),
                        style = if (report == null) PillStyle.FILLED else PillStyle.TONAL,
                        large = true,
                    )
                }
            }
        }
        if (report != null && !state.running) {
            report.refused.forEach { (reason, count) -> item(key = "refused-$reason") { Footnote(stringResource(refusal(reason), count)) } }
            if (report.empty > 0) item(key = "empty") { Footnote(stringResource(R.string.traxk_tracks_empty, report.empty)) }
            if (report.found.isNotEmpty()) {
                item(key = "found") {
                    RowGroup {
                        report.found.take(SHOWN).forEach { f ->
                            row { FoundRow(f, f.match == SessionOverlap.Match.NEW && f.activity.start in state.chosen) { vm.toggle(f.activity) } }
                        }
                    }
                }
                if (report.found.size > SHOWN) item(key = "more") { Footnote(stringResource(R.string.traxk_tracks_more, report.found.size - SHOWN)) }
                item(key = "save") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            stringResource(R.string.traxk_tracks_import, state.chosen.size),
                            vm::save,
                            Modifier.fillMaxWidth(),
                            enabled = state.chosen.isNotEmpty(),
                            large = true,
                        )
                        PillButton(stringResource(R.string.cancel), vm::cancel, Modifier.fillMaxWidth(), style = PillStyle.TEXT)
                    }
                }
            }
        }
        item { Footnote(stringResource(R.string.traxk_tracks_note)) }
    }
}

private const val SHOWN = 200

@StringRes
private fun refusal(reason: TrackFileException.Reason): Int = when (reason) {
    TrackFileException.Reason.UNKNOWN_FORMAT -> R.string.traxk_tracks_unknown
    TrackFileException.Reason.DAMAGED -> R.string.traxk_tracks_damaged
    TrackFileException.Reason.TOO_LARGE -> R.string.traxk_tracks_large
    TrackFileException.Reason.NO_TIMES -> R.string.traxk_tracks_untimed
}

@Composable
private fun FoundRow(found: TrackImport.Found, chosen: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val a = found.activity
    val locale = LocalConfiguration.current.locales[0]
    val name = SportCodes.byCode(a.sport.bandCode)?.nameRes ?: R.string.workouts_live_workout
    val parts = listOfNotNull(
        dateTime(context, a.start * 1000),
        stringResource(R.string.traxk_tracks_minutes, ((a.end - a.start) / 60.0).roundToInt()),
        a.distanceM?.let { stringResource(R.string.traxk_tracks_km, NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }.format(it / 1000.0)) },
        if (a.hasRoute) stringResource(R.string.traxk_tracks_with_route) else null,
        when (found.match) {
            SessionOverlap.Match.NEW -> null
            SessionOverlap.Match.SAME -> stringResource(R.string.traxk_tracks_same)
            SessionOverlap.Match.OVERLAPS -> stringResource(R.string.traxk_tracks_overlaps)
        },
    )
    val new = found.match == SessionOverlap.Match.NEW
    ListRow(
        stringResource(name),
        parts.joinToString(" · "),
        enabled = new,
        onClick = if (new) onToggle else null,
        trailing = { Checkbox(checked = chosen, onCheckedChange = null, enabled = new) },
    )
}

// ------------------------------------------------------------------ Comparing sources (017)

@Composable
internal fun CompareSourcesPage() {
    val navigator = nav
    val context = LocalContext.current
    val tick = rememberSettingsResumeTick()
    val hc = context.features.health.healthConnect
    val reader = remember { HealthConnectSources(context.applicationContext, HealthStore.get(context)) }
    val available = remember(tick) { hc.availability() == HealthConnectExport.Availability.AVAILABLE }
    var asked by remember { mutableStateOf(0) }
    val granted by produceState(emptySet<String>(), tick, asked) { value = hc.granted() }
    val launcher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { asked++ }
    var measure by remember { mutableStateOf(HealthConnectSources.Measure.STEPS) }
    var date by remember { mutableStateOf(LocalDate.now().minusDays(1)) }
    var picking by remember { mutableStateOf(false) }
    val allowed = measure.permission in granted
    var failed by remember { mutableStateOf(false) }
    val day by produceState<HealthConnectSources.Day?>(null, measure, date, allowed) {
        value = null
        failed = false
        if (!allowed) return@produceState
        value = try {
            withContext(Dispatchers.IO) { reader.day(measure, date) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogBook.w("Comparing sources failed (${e.javaClass.simpleName})")
            failed = true
            null
        }
    }
    var first by remember { mutableStateOf(HealthConnectSources.OWN) }
    var second by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(day) {
        val sources = day?.sources ?: return@LaunchedEffect
        if (first !in sources) first = HealthConnectSources.OWN
        if (second !in sources || second == first) second = sources.firstOrNull { it != first }
    }

    PushedScreen(stringResource(R.string.traxk_sources_title), onBack = { navigator.back() }) {
        item { Footnote(stringResource(R.string.traxk_sources_body)) }
        if (!available) {
            item { Footnote(stringResource(R.string.h_hc_missing)) }
            return@PushedScreen
        }
        item {
            ChoicePills(HealthConnectSources.Measure.entries.map { it to stringResource(measureName(it)) }, measure) { measure = it }
        }
        if (!allowed) {
            item {
                SettingsCard(null) {
                    BodyNote(stringResource(R.string.traxk_sources_permission))
                    PillButton(stringResource(R.string.settings_perm_hc_allow), { launcher.launch(setOf(measure.permission)) }, Modifier.fillMaxWidth())
                }
            }
            return@PushedScreen
        }
        item {
            PickerField(
                stringResource(R.string.traxk_sources_day),
                date.format(DateTimeFormatter.ofPattern("d MMM yyyy", LocalConfiguration.current.locales[0])),
                R.drawable.ic_calendar_today,
                { picking = true },
                Modifier.fillMaxWidth(),
            )
        }
        val d = day
        if (d == null) {
            item { Footnote(stringResource(if (failed) R.string.traxk_sources_failed else R.string.set_reading)) }
            return@PushedScreen
        }
        if (d.sources.size < 2) {
            item { Footnote(stringResource(R.string.traxk_sources_only_own)) }
            return@PushedScreen
        }
        item {
            SettingsCard(stringResource(R.string.traxk_sources_first)) {
                ChoicePills(d.sources.filter { it != second }.map { it to sourceName(it) }, first) { first = it }
            }
        }
        item {
            SettingsCard(stringResource(R.string.traxk_sources_second)) {
                ChoicePills(d.sources.filter { it != first }.map { it to sourceName(it) }, second) { second = it }
            }
        }
        val other = second ?: return@PushedScreen
        val result = d.compare(first, other)
        item { ComparisonCard(d.measure, result, sourceName(first), sourceName(other)) }
        item {
            RowGroup {
                result.hours.filter { it.first != null || it.second != null }.forEach { hour ->
                    row { ListRow(hourName(hour.start), "${sourceName(first)}: ${amount(d.measure, hour.first)} · ${sourceName(other)}: ${amount(d.measure, hour.second)}") }
                }
            }
        }
    }
    if (picking) {
        val today = LocalDate.now()
        PickDateDialog(date, { date = it }, { picking = false }, earliest = today.minusDays(29), latest = today)
    }
}

@Composable
private fun ComparisonCard(measure: HealthConnectSources.Measure, result: SourceComparison.Result, first: String, second: String) {
    SettingsCard(stringResource(R.string.traxk_sources_result)) {
        if (result.both > 0) {
            Text(
                "$first: ${amount(measure, result.firstShared)} · $second: ${amount(measure, result.secondShared)}",
                style = Omb.text.rowTitle,
                color = Omb.colors.text,
            )
            result.differencePercent?.let {
                val locale = LocalConfiguration.current.locales[0]
                val percent = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }.format(it)
                BodyNote(stringResource(R.string.traxk_sources_difference, second, if (it > 0) "+$percent" else percent, first))
            }
        } else {
            BodyNote(stringResource(R.string.traxk_sources_nothing_shared))
        }
        BodyNote(stringResource(R.string.traxk_sources_cover, result.both, first, result.onlyFirst, second, result.onlySecond))
        BodyNote(stringResource(R.string.traxk_sources_neither_right))
    }
}

@StringRes
private fun measureName(measure: HealthConnectSources.Measure): Int = when (measure) {
    HealthConnectSources.Measure.STEPS -> R.string.traxk_hc_type_steps
    HealthConnectSources.Measure.HEART_RATE -> R.string.traxk_hc_type_hr
    HealthConnectSources.Measure.SLEEP -> R.string.traxk_hc_type_sleep
}

@Composable
private fun amount(measure: HealthConnectSources.Measure, value: Double?): String {
    if (value == null) return stringResource(R.string.traxk_sources_none)
    val number = NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(value.roundToInt())
    return when (measure) {
        HealthConnectSources.Measure.STEPS -> number
        HealthConnectSources.Measure.HEART_RATE -> stringResource(R.string.traxk_sources_bpm, number)
        HealthConnectSources.Measure.SLEEP -> stringResource(R.string.traxk_sources_min, number)
    }
}

@Composable
private fun sourceName(source: String): String {
    val context = LocalContext.current
    return if (source == HealthConnectSources.OWN) {
        stringResource(R.string.app_name)
    } else {
        remember(source) {
            runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(source, 0)).toString() } }.getOrDefault(source)
        }
    }
}

@Composable
private fun hourName(start: Long): String {
    val context = LocalContext.current
    return DateFormat.getTimeFormat(context).format(java.util.Date.from(Instant.ofEpochSecond(start)))
}

// ------------------------------------------------------------------ Repeated workouts (067)

/** Leaves out of Health Connect a workout another app already has there. Off by default. */
@Composable
internal fun SkipSharedRow(status: HealthConnectExport.Status) {
    val context = LocalContext.current
    val hc = context.features.health.healthConnect
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(hc.skipShared) }
    val leftOut = remember(status, on) { hc.leftOut.size }
    val launcher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) {
        scope.launch {
            on = HealthConnectSources.WORKOUT_PERMISSION in hc.granted()
            hc.skipShared = on
        }
    }
    SettingsSwitchRow(
        stringResource(R.string.traxk_shared_title),
        if (on && leftOut > 0) pluralStringResource(R.plurals.traxk_shared_left_out, leftOut, leftOut) else stringResource(R.string.traxk_shared_sub),
        checked = on,
        icon = R.drawable.ic_content_copy,
    ) { wanted ->
        if (!wanted) {
            on = false
            hc.skipShared = false
        } else {
            scope.launch {
                if (HealthConnectSources.WORKOUT_PERMISSION in hc.granted()) {
                    on = true
                    hc.skipShared = true
                } else {
                    launcher.launch(HealthConnectSources.WORKOUT_PERMISSIONS)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ Cycle history from another app (102)

/** Asks for the one permission it needs, reads the finished periods and hands them over; null when it couldn't. */
@Composable
internal fun CycleImportButton(onFound: (List<Period>?) -> Unit) {
    val context = LocalContext.current
    val hc = context.features.health.healthConnect
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    if (remember { hc.availability() } != HealthConnectExport.Availability.AVAILABLE) return
    fun read() {
        scope.launch {
            busy = true
            val found = try {
                if (HealthConnectSources.CYCLE_PERMISSION !in hc.granted()) {
                    null
                } else {
                    withContext(Dispatchers.IO) { HealthConnectSources(context.applicationContext, HealthStore.get(context)).periods(ZoneId.systemDefault()) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogBook.w("Cycle import failed (${e.javaClass.simpleName})")
                null
            } finally {
                busy = false
            }
            onFound(found)
        }
    }
    val launcher = rememberLauncherForActivityResult(HealthConnectExport.permissionContract()) { read() }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PillButton(
            stringResource(R.string.traxk_cycle_import),
            { scope.launch { if (HealthConnectSources.CYCLE_PERMISSION in hc.granted()) read() else launcher.launch(HealthConnectSources.CYCLE_PERMISSIONS) } },
            style = PillStyle.TONAL,
            enabled = !busy,
        )
        Footnote(stringResource(R.string.traxk_cycle_import_note))
    }
}
