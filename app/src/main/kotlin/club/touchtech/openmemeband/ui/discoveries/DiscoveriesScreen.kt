package club.touchtech.openmemeband.ui.discoveries

import android.Manifest
import android.content.res.Resources
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.SentinelMorning
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.words
import club.touchtech.openmemeband.protocol.discovery.ChangeDay
import club.touchtech.openmemeband.protocol.discovery.DiscoveryReport
import club.touchtech.openmemeband.protocol.discovery.NightHistory
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.NightSentinel
import club.touchtech.openmemeband.protocol.discovery.NightSignature
import club.touchtech.openmemeband.protocol.discovery.SleepConstancy
import club.touchtech.openmemeband.ui.components.ChoicePills
import club.touchtech.openmemeband.ui.components.EmptyCard
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.SwitchListRow
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.recordings.nightName
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.Track
import club.touchtech.openmemeband.ui.today.dateRange
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.insideText
import club.touchtech.openmemeband.ui.today.word
import club.touchtech.openmemeband.ui.trends.diaryFactorLabel
import java.text.NumberFormat
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

private const val ALERTS_SHOWN = 5
private const val ALIKE_SHOWN = 3

/** Patterns in the user's own nights. Each card says how many nights it stands on, and says so when it doesn't know. */
@Composable
internal fun DiscoveriesScreen(model: DiscoveriesViewModel = viewModel()) {
    val navigator = nav
    val state by model.state.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.disc_title), onBack = { navigator.back() }) {
        val s = state
        if (s == null) {
            item(key = "loading") { SettingsCard(null) { BodyNote(stringResource(R.string.disc_loading)) } }
            return@PushedScreen
        }
        val report = s.findings.report
        if (report.nights == 0) {
            item(key = "empty") { EmptyCard(stringResource(R.string.disc_empty_title), stringResource(R.string.disc_empty)) }
            return@PushedScreen
        }
        item(key = "usual") { UsualCard(report, s.findings.history) }
        item(key = "sentinel") {
            SentinelCard(report.sentinel, s.saved.reasons, s.findings.history, model::answer) {
                navigator.push(Route.MarkDays(LocalDate.ofEpochDay(it.from), LocalDate.ofEpochDay(it.to)))
            }
        }
        item(key = "changes") { ChangesCard(s.findings.changes) }
        item(key = "constancy") { ConstancyCard(report) }
        item(key = "alike") { AlikeCard(report) { navigator.push(Route.Sleep(LocalDate.ofEpochDay(it))) } }
        item(key = "trial") { TrialCard(s, model) }
        item(key = "coverage") { CoverageNote(report) }
        item(key = "note") { Footnote(stringResource(R.string.disc_footnote)) }
    }
}

// ------------------------------------------------------------------ Words and numbers

@Composable
internal fun metricName(metric: NightMetric, inside: Boolean = false): String = LocalResources.current.metricName(metric, inside)

internal fun Resources.metricName(metric: NightMetric, inside: Boolean = false): String = getString(
    when (metric) {
        NightMetric.RESTING_HR -> R.string.disc_metric_resting
        NightMetric.HRV -> R.string.disc_metric_hrv
        NightMetric.SPO2 -> R.string.disc_metric_spo2
        NightMetric.BREATHING -> R.string.disc_metric_breathing
        NightMetric.SLEEP_MINUTES -> R.string.disc_metric_sleep
    },
).let { if (inside) it.insideText() else it }

/** A value with its unit. [fine] adds a decimal, for averages and differences. */
@Composable
internal fun amount(metric: NightMetric, value: Double, fine: Boolean = false): String = LocalResources.current.amount(metric, value, fine)

internal fun Resources.amount(metric: NightMetric, value: Double, fine: Boolean = false): String {
    val breaths = metric == NightMetric.BREATHING
    val number = NumberFormat.getNumberInstance(configuration.locales[0]).apply {
        minimumFractionDigits = if (breaths) 1 else 0
        maximumFractionDigits = if (fine || breaths) 1 else 0
    }.format(value)
    return when (metric) {
        NightMetric.RESTING_HR -> getString(R.string.disc_unit_bpm, number)
        NightMetric.HRV -> getString(R.string.disc_unit_ms, number)
        NightMetric.SPO2 -> getString(R.string.disc_unit_percent, number)
        NightMetric.BREATHING -> getString(R.string.disc_unit_breaths, number)
        NightMetric.SLEEP_MINUTES -> formatMinutes(value.roundToInt())
    }
}

/** A difference with its sign. */
@Composable
internal fun difference(metric: NightMetric, value: Double): String = (if (value < 0) "−" else "+") + amount(metric, abs(value), fine = true)

/** A night, by the day it ended on. */
@Composable
internal fun dayText(day: Long, inside: Boolean = false): String = dayName(LocalDate.ofEpochDay(day), inside)

/** A night by its own name, where "today" would be read as the coming one. */
@Composable
internal fun nightText(day: Long): String = nightName(LocalDate.ofEpochDay(day - 1))

/** A diary tag's name, or the user's own words, which stay as they were written [inside] a text too. */
@Composable
internal fun factorName(key: String, inside: Boolean = false): String =
    SleepDiaryStore.Factor.entries.firstOrNull { it.key == key }?.let { word(diaryFactorLabel(it), inside) } ?: key.removePrefix(SleepDiaryStore.OWN)

@Composable
internal fun Finding(title: String, sub: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = Omb.text.rowTitle, color = Omb.colors.text)
        if (sub != null) BodyNote(sub)
    }
}

// ------------------------------------------------------------------ Cards

@Composable
private fun SentinelCard(
    result: NightSentinel.Result, answers: Map<Long, Boolean>, history: NightHistory, onAnswer: (Long, Boolean?) -> Unit, onMark: (NightSentinel.Alert) -> Unit,
) =
    SettingsCard(stringResource(R.string.disc_sentinel_title)) {
        var all by rememberSaveable { mutableStateOf(false) }
        val unusual = history.unusual
        // Marking one of its days already told that an alert had a reason.
        val reasons = NightSentinel.reasons(result.alerts, answers, unusual)
        val unmarked = { alert: NightSentinel.Alert -> (alert.from..alert.to).filter { it !in unusual } }
        val asking = { alert: NightSentinel.Alert -> unmarked(alert).size > alert.to - alert.from }
        when {
            result.checked == 0 -> Finding(stringResource(R.string.disc_dont_know), stringResource(R.string.disc_sentinel_missing, NightSentinel.MIN_BEFORE))
            result.alerts.isEmpty() -> Finding(stringResource(R.string.disc_sentinel_none, counted(R.plurals.count_nights_checked, result.checked)))
            else -> Finding(stringResource(R.string.disc_sentinel_count, counted(R.plurals.count_warnings, result.alerts.size), counted(R.plurals.count_nights_checked, result.checked)), stringResource(R.string.ux_disc_reason).takeIf { result.alerts.any(asking) })
        }
        val newestFirst = result.alerts.asReversed()
        newestFirst.take(if (all) newestFirst.size else ALERTS_SHOWN).forEach { alert ->
            val resources = LocalResources.current
            val words = remember(alert, history, resources) { alert.worst.words(resources, history).joinToString("\n") }
            if (alert.from == alert.to) {
                Finding(dayText(alert.from), words)
            } else {
                // The numbers are of one night, so they say which.
                val days = dateRange(LocalDate.ofEpochDay(alert.from), LocalDate.ofEpochDay(alert.to))
                Finding(days, stringResource(R.string.disc_sentinel_worst, dayText(alert.worst.day)) + "\n" + words)
            }
            if (asking(alert)) {
                ChoicePills(
                    listOf(true to stringResource(R.string.disc_sentinel_yes), false to stringResource(R.string.disc_sentinel_no), null to stringResource(R.string.disc_sentinel_unsure)),
                    reasons[alert.from],
                ) { onAnswer(alert.from, it) }
            } else {
                BodyNote(stringResource(R.string.disc_sentinel_marked))
            }
            // Having had a reason doesn't leave its days out of what is usual: marking them does.
            if (reasons[alert.from] == true && unmarked(alert).isNotEmpty()) PillButton(stringResource(R.string.disc_sentinel_mark), { onMark(alert) }, style = PillStyle.TONAL)
        }
        if (!all && newestFirst.size > ALERTS_SHOWN) {
            PillButton(stringResource(R.string.disc_sentinel_all, newestFirst.size), { all = true }, style = PillStyle.TONAL)
        }
        NightSentinel.justified(result.alerts, reasons)?.let {
            BodyNote(stringResource(R.string.disc_sentinel_justified, it.value.roundToInt(), counted(R.plurals.count_answers, it.nights), it.low.roundToInt(), it.high.roundToInt()))
        }
        MorningWarning()
        val how = stringResource(R.string.disc_sentinel_intro)
        if (result.checked > 0) Explain(how, stringResource(R.string.disc_sentinel_limits)) else Explain(how)
    }

/** The switch for the warning on the morning itself. */
@Composable
private fun MorningWarning() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(SentinelMorning.enabled(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    SwitchListRow(stringResource(R.string.sentinel_morning_title), stringResource(R.string.sentinel_morning_sub), on, margin = 0.dp) { value ->
        on = value
        SentinelMorning.setEnabled(context, value)
        if (value && Build.VERSION.SDK_INT >= 33 && !WristClock.allowed(context)) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@Composable
private fun ChangesCard(result: ChangeDay.Result?) = SettingsCard(stringResource(R.string.disc_change_title)) {
    when {
        result == null -> BodyNote(stringResource(R.string.disc_change_loading))
        result.searched.isEmpty() -> Finding(stringResource(R.string.disc_dont_know), stringResource(R.string.disc_change_missing, ChangeDay.MIN_NIGHTS))
        else -> {
            val searched = NightMetric.entries.filter { it in result.searched }.map { metricName(it) }.joinToString(", ")
            if (result.changes.isEmpty()) Finding(stringResource(R.string.disc_change_none))
            result.changes.sortedByDescending { it.day }.forEach { change ->
                val causes = change.suspects.map { it.cause }.distinct()
                val window = if (change.earliest == change.latest) {
                    dayText(change.day)
                } else {
                    stringResource(R.string.disc_change_window, dayText(change.day, inside = true), dayText(change.earliest, inside = true), dayText(change.latest, inside = true))
                }
                val suspects = if (causes.isEmpty()) {
                    listOf(stringResource(R.string.disc_change_no_suspect))
                } else {
                    causes.map {
                        stringResource(if (it == ChangeDay.Cause.SOURCE) R.string.disc_change_source else R.string.disc_change_firmware)
                    }
                }
                Finding(
                    stringResource(
                        R.string.disc_change_line,
                        metricName(change.metric),
                        amount(change.metric, change.before, fine = true),
                        amount(change.metric, change.after, fine = true),
                    ),
                    (listOf(window) + suspects).joinToString("\n"),
                )
            }
            Explain(stringResource(R.string.disc_change_intro, searched, ChangeDay.MIN_SIDE))
        }
    }
}

@Composable
private fun ConstancyCard(report: DiscoveryReport) = SettingsCard(stringResource(R.string.disc_constancy_title)) {
    val now = report.constancy
    if (now == null) {
        Finding(stringResource(R.string.disc_dont_know), stringResource(R.string.disc_constancy_missing, SleepConstancy.MIN_PAIRS))
        return@SettingsCard
    }
    val same = now.samePercent
    Text(stringResource(R.string.disc_constancy_value, same.value.roundToInt()), style = Omb.text.figureM, color = Omb.colors.text)
    Track((same.value / 100).toFloat(), Omb.colors.sleep.copy(alpha = 0.18f), Omb.colors.sleep, 8.dp)
    report.constancyBefore?.samePercent?.let { before ->
        BodyNote(
            stringResource(
                when {
                    !report.constancyMoved -> R.string.disc_constancy_same
                    same.value > before.value -> R.string.disc_constancy_up
                    else -> R.string.disc_constancy_down
                },
                before.value.roundToInt(),
            ),
        )
    }
    Explain(
        stringResource(R.string.disc_constancy_intro),
        stringResource(R.string.disc_constancy_margin, same.low.roundToInt(), same.high.roundToInt(), counted(R.plurals.count_nights, same.nights), now.index.roundToInt()),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlikeCard(report: DiscoveryReport, onNight: (Long) -> Unit) = SettingsCard(stringResource(R.string.disc_alike_title)) {
    val result = report.alike
    if (result == null) {
        Finding(
            stringResource(R.string.disc_dont_know),
            stringResource(R.string.disc_alike_missing, NightSignature.MIN_SIGNALS, NightSignature.MIN_NIGHTS, counted(R.plurals.count_signals, report.lastSignals), counted(R.plurals.count_nights, report.comparable)),
        )
        return@SettingsCard
    }
    BodyNote(stringResource(R.string.disc_alike_intro, nightText(report.lastNight ?: return@SettingsCard), result.nights))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        result.similar.take(ALIKE_SHOWN).forEach { night -> PillButton(dayText(night.day), { onNight(night.day) }, Modifier, style = PillStyle.TONAL) }
    }
    val telling = result.tags.filter { it.standsOut }
    when {
        result.tags.isEmpty() -> Finding(stringResource(R.string.disc_dont_know), stringResource(R.string.disc_alike_no_tags, NightSignature.MIN_NIGHTS, NightSignature.MIN_TAG_NIGHTS))
        telling.isEmpty() -> Finding(stringResource(R.string.disc_dont_know), stringResource(R.string.disc_alike_nothing))
        else -> {
            telling.forEach { tag ->
                Finding(
                    factorName(tag.tag).firstInText(),
                    stringResource(R.string.disc_alike_tag, tag.percent.value.roundToInt(), tag.percent.nights, tag.usualPercent.roundToInt(), tag.usualNights),
                )
            }
            BodyNote(stringResource(R.string.disc_alike_not_cause))
        }
    }
}
