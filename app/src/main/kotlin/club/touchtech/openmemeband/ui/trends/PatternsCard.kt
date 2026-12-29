package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.MonthlyPatterns
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.TableRow
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.dayName
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.timeFormat
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

/** Routine changes against the period before and how much was recorded, in one panel (idea 106). */
@Composable
internal fun PatternsCard(p: MonthlyPatterns.Result, days: Int) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.traxk_patterns_title), style = Omb.text.cardTitle, color = c.text, modifier = Modifier.semantics { heading() })
        val none = when {
            p.compared.isEmpty() -> stringResource(R.string.traxk_patterns_thin, days)
            p.changes.isEmpty() -> stringResource(R.string.traxk_patterns_steady, days)
            else -> null
        }
        if (none != null) {
            Text(none, style = Omb.text.rowSub, color = c.textSecondary)
        } else {
            Text(stringResource(R.string.traxk_patterns_against, days), style = Omb.text.rowSub, color = c.textSecondary)
            p.changes.forEach { ChangeLine(it) }
        }
        if (p.off.isNotEmpty()) {
            Text(stringResource(R.string.traxk_patterns_off), style = Omb.text.tileLabel, color = c.text)
            p.off.forEach { ChangeLine(it, R.string.traxk_evidence_work, R.string.traxk_evidence_off) }
        }
        Text(stringResource(R.string.traxk_patterns_coverage), style = Omb.text.tileLabel, color = c.text)
        val parts = p.coverage.filter { it.kind != MonthlyPatterns.Kind.WAKE && it.kind != MonthlyPatterns.Kind.BEDTIME }
            .map { stringResource(R.string.traxk_patterns_days, stringResource(it.kind.label()), it.days, counted(R.plurals.count_days, it.of)) }
        WholeLines(parts.joinToString("\n"), Omb.text.rowSub, c.textSecondary)
        Text(stringResource(R.string.traxk_patterns_note), style = Omb.text.meta, color = c.textSecondary)
        Explain(stringResource(R.string.traxk_patterns_how), stringResource(R.string.stand_how_kinds))
    }
}

@Composable
private fun ChangeLine(change: MonthlyPatterns.Change, before: Int = R.string.traxk_evidence_before, now: Int = R.string.traxk_evidence_now) {
    val kind = change.kind
    val by = when (kind) {
        MonthlyPatterns.Kind.STEPS -> NumberFormat.getIntegerInstance(uiLocale()).format(abs(change.delta))
        MonthlyPatterns.Kind.RESTING_HR -> stringResource(R.string.today_bpm_value, abs(change.delta))
        else -> hm(abs(change.delta))
    }
    val up = change.delta > 0
    val phrase = when (kind) {
        MonthlyPatterns.Kind.BEDTIME, MonthlyPatterns.Kind.WAKE -> if (up) R.string.traxk_patterns_later else R.string.traxk_patterns_earlier
        else -> if (up) R.string.traxk_patterns_more else R.string.traxk_patterns_less
    }
    var open by rememberSaveable(kind, change.before, change.now) { mutableStateOf(false) }
    val action = stringResource(if (open) R.string.traxk_evidence_hide else R.string.traxk_evidence_show)
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = action, role = Role.Button) { open = !open }.saidAsOne()) {
        Text(stringResource(phrase, stringResource(kind.label()), by), style = Omb.text.body, color = Omb.colors.text)
        WholeText(
            stringResource(R.string.traxk_patterns_from_to, written(kind, change.before), written(kind, change.now)),
            style = Omb.text.meta,
            color = Omb.colors.textSecondary,
        )
        Text(action, style = Omb.text.meta, color = Omb.colors.primary)
    }
    if (open) {
        SampleDays(stringResource(before), kind, change.beforeDays)
        SampleDays(stringResource(now), kind, change.nowDays)
    }
}

/** The days a typical value came from, each with its own figure (idea 045). */
@Composable
private fun SampleDays(title: String, kind: MonthlyPatterns.Kind, days: List<MonthlyPatterns.Sample>) {
    val date = ShortDate.WEEKDAY.format(uiLocale())
    val lines = days.sortedByDescending { it.date }.map { "${date.format(LocalDate.ofEpochDay(it.date)).firstInText()}: ${written(kind, it.value)}" }
    Text("$title (${days.size})", style = Omb.text.meta, color = Omb.colors.text)
    WholeLines(lines.joinToString("\n"), Omb.text.meta, Omb.colors.textSecondary)
}

private fun MonthlyPatterns.Kind.label(): Int = when (this) {
    MonthlyPatterns.Kind.STEPS -> R.string.trends_steps
    MonthlyPatterns.Kind.SLEEP -> R.string.traxk_patterns_sleep
    MonthlyPatterns.Kind.BEDTIME -> R.string.traxk_patterns_bedtime
    MonthlyPatterns.Kind.WAKE -> R.string.traxk_patterns_wake
    MonthlyPatterns.Kind.RESTING_HR -> R.string.trends_resting_hr
}

@Composable
private fun written(kind: MonthlyPatterns.Kind, value: Int): String = when (kind) {
    MonthlyPatterns.Kind.STEPS -> NumberFormat.getIntegerInstance(uiLocale()).format(value)
    MonthlyPatterns.Kind.SLEEP -> hm(value)
    MonthlyPatterns.Kind.BEDTIME, MonthlyPatterns.Kind.WAKE ->
        timeFormat().format(LocalTime.of(value / 60, value % 60))
    MonthlyPatterns.Kind.RESTING_HR -> stringResource(R.string.today_bpm_value, value)
}

/** The page's charts, one line per day. */
@Composable
internal fun trendRows(page: TrendPage): List<TableRow> {
    val numbers = NumberFormat.getIntegerInstance(uiLocale())
    val resources = LocalResources.current
    return page.trends.past.mapIndexed { i, d ->
        val parts = listOfNotNull(
            d.sleepMin?.let { R.string.traxk_patterns_sleep to hm(it) },
            page.sleepScores.getOrNull(i)?.let { R.string.traxk_table_sleep_score to it.value.toString() },
            d.steps?.let { R.string.trends_steps to numbers.format(it) },
            d.activeKcal?.let { R.string.today_calories to resources.getString(R.string.today_kcal, numbers.format(it)) },
            d.restingHr?.let { R.string.trends_resting_hr to resources.getString(R.string.today_bpm_value, it) },
            d.avgStress?.let { R.string.trends_stress to it.toString() },
            d.avgSpo2?.let { R.string.today_blood_oxygen to resources.getString(R.string.trends_percent, it) },
            page.training.loadDays.getOrNull(i)?.let { R.string.trends_load_info_title to it.toString() },
            page.training.readiness?.days?.getOrNull(i)?.let { R.string.readiness_title to it.toString() },
            page.training.hrv?.days?.getOrNull(i)?.let { R.string.trends_hrv_title to "$it\u00A0${resources.getString(R.string.trends_hrv_unit)}" },
        )
        TableRow(dayName(d.date), if (parts.isEmpty()) resources.getString(R.string.traxk_table_nothing) else parts.joinToString("\u00A0· ") { (l, v) -> "${resources.getString(l)}:\u00A0$v" })
    }
}
