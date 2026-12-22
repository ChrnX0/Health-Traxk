package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.SleepAdjustmentsStore
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.protocol.activity.MorningSummary
import club.touchtech.openmemeband.protocol.activity.RoutineExperiment
import club.touchtech.openmemeband.protocol.activity.SleepConfidence
import club.touchtech.openmemeband.protocol.activity.SleepInterruptions
import club.touchtech.openmemeband.protocol.activity.SleepPeriodComparison
import club.touchtech.openmemeband.protocol.activity.SleepRegularity
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.SleepStageHeartRate
import club.touchtech.openmemeband.protocol.activity.Spo2Histogram
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.theme.Omb
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Idea 020: Coverage/confidence summary for one sleep night. */
@Composable
internal fun SleepConfidenceCard(confidence: SleepConfidence) {
    val c = Omb.colors
    val headline = when (confidence.level) {
        SleepConfidence.Level.HIGH -> stringResource(R.string.traxk_sleep_conf_high, confidence.coveragePercent)
        SleepConfidence.Level.MEDIUM -> stringResource(R.string.traxk_sleep_conf_medium, confidence.coveragePercent)
        SleepConfidence.Level.LOW -> stringResource(R.string.traxk_sleep_conf_low, confidence.coveragePercent)
        SleepConfidence.Level.NONE -> stringResource(R.string.traxk_sleep_conf_none)
    }
    val cardA11y = "$headline. " + if (confidence.gapCount > 0) {
        stringResource(R.string.traxk_sleep_conf_gaps, confidence.gapCount, confidence.missingMinutes)
    } else ""
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp)
            .semantics(mergeDescendants = true) { contentDescription = cardA11y },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.traxk_sleep_conf_title), style = Omb.text.cardTitle, color = c.text)
        Text(headline, style = Omb.text.body, color = if (confidence.level == SleepConfidence.Level.LOW) c.error else c.text)
        if (confidence.gapCount > 0) {
            Text(
                stringResource(R.string.traxk_sleep_conf_gaps, confidence.gapCount, confidence.missingMinutes),
                style = Omb.text.rowSub, color = c.textSecondary,
            )
        }
        if (confidence.heartRateSamples > 0 || confidence.spo2Samples > 0) {
            Text(
                stringResource(R.string.traxk_sleep_conf_vitals, confidence.heartRateSamples, confidence.spo2Samples),
                style = Omb.text.meta, color = c.textSecondary,
            )
        }
        Text(stringResource(R.string.traxk_sleep_conf_origin_note), style = Omb.text.meta, color = c.textSecondary)
    }
}

/** Ideas 037 & 045: Local deterministic morning summary with expandable numeric evidence. */
@Composable
internal fun MorningSummaryCard(observations: List<MorningSummary.Observation>) {
    if (observations.isEmpty()) return
    val c = Omb.colors
    var showEvidence by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_morning_title), style = Omb.text.cardTitle, color = c.text)
        observations.forEach { obs ->
            Text("• ${morningObservationText(obs)}", style = Omb.text.body, color = c.text)
            if (showEvidence) {
                morningEvidenceText(obs)?.let { Text(it, style = Omb.text.meta, color = c.textSecondary) }
            }
        }
        Text(stringResource(R.string.traxk_morning_local_note), style = Omb.text.meta, color = c.textSecondary)
        TextButton(onClick = { showEvidence = !showEvidence }) {
            Text(stringResource(if (showEvidence) R.string.traxk_morning_hide_evidence else R.string.traxk_morning_evidence))
        }
    }
}

@Composable
private fun morningObservationText(obs: MorningSummary.Observation): String = when (obs.kind) {
    MorningSummary.Kind.SLEEP_SHORT -> stringResource(R.string.traxk_morning_sleep_short, hm(obs.primaryMinutes), hm(obs.referenceMinutes))
    MorningSummary.Kind.SLEEP_LONG -> stringResource(R.string.traxk_morning_sleep_long, hm(obs.primaryMinutes), hm(obs.referenceMinutes))
    MorningSummary.Kind.SLEEP_ON_TARGET -> stringResource(R.string.traxk_morning_sleep_on_target, hm(obs.referenceMinutes))
    MorningSummary.Kind.SLEEP_MISSING -> stringResource(R.string.traxk_morning_sleep_missing)
    MorningSummary.Kind.BEDTIME_LATE -> stringResource(R.string.traxk_morning_bedtime_late, hm(obs.primaryMinutes))
    MorningSummary.Kind.BEDTIME_EARLY -> stringResource(R.string.traxk_morning_bedtime_early, hm(obs.primaryMinutes))
    MorningSummary.Kind.BEDTIME_CLOSE -> stringResource(R.string.traxk_morning_bedtime_close)
    MorningSummary.Kind.COVERAGE_LOW -> stringResource(R.string.traxk_morning_coverage_low, obs.coveragePercent, obs.gapCount)
    MorningSummary.Kind.COVERAGE_GOOD -> stringResource(R.string.traxk_morning_coverage_good, obs.coveragePercent, obs.gapCount)
}

/** The numbers behind an observation; null when there was nothing to measure. */
@Composable
private fun morningEvidenceText(obs: MorningSummary.Observation): String? = when (obs.kind) {
    MorningSummary.Kind.SLEEP_SHORT, MorningSummary.Kind.SLEEP_LONG, MorningSummary.Kind.SLEEP_ON_TARGET ->
        stringResource(R.string.traxk_morning_evidence_sleep, hm(obs.measuredMinutes), hm(obs.referenceMinutes), obs.sampleCount)
    MorningSummary.Kind.BEDTIME_LATE, MorningSummary.Kind.BEDTIME_EARLY, MorningSummary.Kind.BEDTIME_CLOSE -> {
        val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(uiLocale())
        fun time(minute: Int) = clock.format(LocalTime.ofSecondOfDay(minute * 60L))
        stringResource(R.string.traxk_morning_evidence_bedtime, time(obs.measuredMinutes), time(obs.referenceMinutes), obs.sampleCount)
    }
    MorningSummary.Kind.COVERAGE_LOW, MorningSummary.Kind.COVERAGE_GOOD ->
        stringResource(R.string.traxk_morning_evidence_coverage, obs.coveragePercent, obs.missingMinutes)
    MorningSummary.Kind.SLEEP_MISSING -> null
}

/** Idea 023: Quick 10-second morning diary card. */
@Composable
internal fun SleepDiaryCard(epochDay: Long, entry: SleepDiaryStore.Entry?, onEdit: () -> Unit) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_diary_title), style = Omb.text.cardTitle, color = c.text)
        if (entry != null) {
            Text(stringResource(R.string.traxk_diary_summary, entry.quality, entry.energy), style = Omb.text.body, color = c.text)
            if (entry.factors.isNotEmpty()) {
                val labels = entry.factors.mapNotNull { key ->
                    SleepDiaryStore.Factor.entries.firstOrNull { it.key == key }
                }.map { stringResource(diaryFactorLabel(it)) }
                if (labels.isNotEmpty()) {
                    Text(labels.joinToString(" · "), style = Omb.text.rowSub, color = c.textSecondary)
                }
            }
            if (entry.note.isNotBlank()) {
                Text(entry.note, style = Omb.text.rowSub, color = c.textSecondary)
            }
        }
        TextButton(onClick = onEdit) {
            Text(stringResource(if (entry == null) R.string.traxk_diary_open else R.string.traxk_diary_edit))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepDiarySheet(
    epochDay: Long,
    existing: SleepDiaryStore.Entry?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var quality by remember(epochDay) { mutableIntStateOf(existing?.quality ?: 3) }
    var energy by remember(epochDay) { mutableIntStateOf(existing?.energy ?: 3) }
    var factors by remember(epochDay) { mutableStateOf(existing?.factors ?: emptySet()) }
    var note by remember(epochDay) { mutableStateOf(existing?.note ?: "") }

    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.traxk_diary_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.traxk_diary_quality), style = Omb.text.rowTitle, color = Omb.colors.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { value ->
                    FilterChip(
                        selected = quality == value,
                        onClick = { quality = value },
                        label = { Text("$value/5") },
                    )
                }
            }
            Text(stringResource(R.string.traxk_diary_energy), style = Omb.text.rowTitle, color = Omb.colors.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { value ->
                    FilterChip(
                        selected = energy == value,
                        onClick = { energy = value },
                        label = { Text("$value/5") },
                    )
                }
            }
            Text(stringResource(R.string.traxk_diary_factors), style = Omb.text.rowTitle, color = Omb.colors.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SleepDiaryStore.Factor.entries.forEach { factor ->
                    val selected = factor.key in factors
                    FilterChip(
                        selected = selected,
                        onClick = {
                            factors = if (selected) factors - factor.key else factors + factor.key
                        },
                        label = { Text(stringResource(diaryFactorLabel(factor))) },
                    )
                }
            }
            OutlinedTextField(
                value = note,
                onValueChange = { if (it.length <= 280) note = it },
                label = { Text(stringResource(R.string.traxk_diary_note)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3,
            )
            PillButton(
                text = stringResource(R.string.traxk_diary_save),
                onClick = {
                    SleepDiaryStore.save(context, epochDay, SleepDiaryStore.Entry(quality, energy, factors, note))
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                large = true,
            )
            if (existing != null) {
                PillButton(
                    text = stringResource(R.string.traxk_diary_clear),
                    onClick = {
                        SleepDiaryStore.delete(context, epochDay)
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    style = PillStyle.TEXT,
                )
            }
        }
    }
}

internal fun diaryFactorLabel(factor: SleepDiaryStore.Factor): Int = when (factor) {
    SleepDiaryStore.Factor.CAFFEINE -> R.string.traxk_diary_factor_caffeine
    SleepDiaryStore.Factor.LATE_WORKOUT -> R.string.traxk_diary_factor_workout
    SleepDiaryStore.Factor.STRESS -> R.string.traxk_diary_factor_stress
    SleepDiaryStore.Factor.SCREEN -> R.string.traxk_diary_factor_screen
    SleepDiaryStore.Factor.TRAVEL -> R.string.traxk_diary_factor_travel
    SleepDiaryStore.Factor.ILLNESS -> R.string.traxk_diary_factor_illness
    SleepDiaryStore.Factor.SHIFT_WORK -> R.string.traxk_diary_factor_shift_work
    SleepDiaryStore.Factor.ATYPICAL -> R.string.traxk_diary_factor_atypical
    SleepDiaryStore.Factor.ALCOHOL -> R.string.traxk_diary_factor_alcohol
    SleepDiaryStore.Factor.NOISE -> R.string.traxk_diary_factor_noise
    SleepDiaryStore.Factor.NAP -> R.string.traxk_diary_factor_nap
}

/** Idea 022: Reversible manual adjustment sheet for a sleep session's start/end times. */
@Composable
internal fun SleepAdjustSheet(
    session: HealthStore.Sleep,
    existing: SleepAdjustmentsStore.Adjustment?,
    displayZone: java.time.ZoneId? = null,
    onChanged: () -> Unit = {},
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val locale = uiLocale()
    val zone = displayZone ?: run {
        val currentOffset = java.time.ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(session.start)).totalSeconds
        ZoneOffset.ofTotalSeconds(
            club.touchtech.openmemeband.protocol.activity.TimelineZone.resolve(session.tz, currentOffset)
                .effectiveOffsetSeconds(club.touchtech.openmemeband.protocol.activity.TimelineZone.Mode.ORIGIN),
        )
    }
    val clockFmt = remember(locale) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale) }
    var startTs by remember(session.start) { mutableStateOf(existing?.start ?: session.start) }
    var endTs by remember(session.start) { mutableStateOf(existing?.end ?: session.end) }
    val valid = endTs - startTs >= 15 * 60L

    fun fmt(epochSec: Long) = clockFmt.format(Instant.ofEpochSecond(epochSec).atZone(zone).toLocalTime())

    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.traxk_adjust_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.traxk_adjust_body), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            Text(
                stringResource(R.string.traxk_adjust_original, fmt(session.start), fmt(session.end)),
                style = Omb.text.meta, color = Omb.colors.textSecondary,
            )
            AdjustTimeRow(
                label = stringResource(R.string.traxk_adjust_start),
                value = fmt(startTs),
                onMinus = { startTs -= 5 * 60L },
                onPlus = { startTs += 5 * 60L },
            )
            AdjustTimeRow(
                label = stringResource(R.string.traxk_adjust_end),
                value = fmt(endTs),
                onMinus = { endTs -= 5 * 60L },
                onPlus = { endTs += 5 * 60L },
            )
            if (!valid) {
                Text(stringResource(R.string.traxk_adjust_invalid), style = Omb.text.meta, color = Omb.colors.error)
            }
            PillButton(
                text = stringResource(R.string.traxk_adjust_save),
                onClick = {
                    if (SleepAdjustmentsStore.save(context, session.start, startTs, endTs)) {
                        onChanged()
                        onDismiss()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = valid,
                large = true,
            )
            if (existing != null) {
                PillButton(
                    text = stringResource(R.string.traxk_adjust_restore),
                    onClick = {
                        SleepAdjustmentsStore.remove(context, session.start)
                        onChanged()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    style = PillStyle.TEXT,
                )
            }
        }
    }
}

/** Idea 014: says what a recorded session really was. The band's record is kept, so it can be taken back. */
@Composable
internal fun SleepMarkSheet(session: HealthStore.Sleep, whenText: String, onPick: (SleepMarks.Kind?) -> Unit, onDismiss: () -> Unit) {
    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.traxk_mark_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(whenText, style = Omb.text.rowTitle, color = Omb.colors.text)
            Text(stringResource(R.string.traxk_mark_body), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            listOf(
                SleepMarks.Kind.NIGHT to R.string.traxk_mark_night,
                SleepMarks.Kind.NAP to R.string.traxk_mark_nap,
                SleepMarks.Kind.HIDDEN to R.string.traxk_mark_hidden,
            ).forEach { (kind, label) ->
                PillButton(
                    stringResource(label),
                    {
                        onPick(kind)
                        onDismiss()
                    },
                    Modifier.fillMaxWidth(),
                    style = if (session.mark == kind) PillStyle.FILLED else PillStyle.TONAL,
                )
            }
            if (session.mark != null) {
                PillButton(
                    stringResource(R.string.traxk_mark_clear),
                    {
                        onPick(null)
                        onDismiss()
                    },
                    Modifier.fillMaxWidth(),
                    style = PillStyle.TEXT,
                )
            }
        }
    }
}

/** Sessions hidden with [SleepMarkSheet], each with a way back. */
@Composable
internal fun HiddenSleepsSheet(hidden: List<HealthStore.Sleep>, whenText: (HealthStore.Sleep) -> String, onRestore: (HealthStore.Sleep) -> Unit, onDismiss: () -> Unit) {
    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.traxk_mark_hidden_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.traxk_mark_hidden_body), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            hidden.forEach { session ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(whenText(session), style = Omb.text.rowTitle, color = Omb.colors.text, modifier = Modifier.weight(1f))
                    PillButton(stringResource(R.string.traxk_mark_restore), { onRestore(session) }, style = PillStyle.TONAL)
                }
            }
        }
    }
}

@Composable
private fun AdjustTimeRow(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(label, style = Omb.text.rowTitle, color = Omb.colors.text)
            Text(value, style = Omb.text.figureM, color = Omb.colors.text)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("-5m", onMinus, style = PillStyle.TONAL)
            PillButton("+5m", onPlus, style = PillStyle.TONAL)
        }
    }
}

/** Idea 031: Median heart rate per sleep stage with explicit sample counts. */
@Composable
internal fun SleepStageHeartRateCard(stats: List<SleepStageHeartRate.StageStat>) {
    if (stats.isEmpty()) return
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_stage_hr_title), style = Omb.text.cardTitle, color = c.text)
        stats.forEach { stat ->
            val label = stringResource(
                when (stat.stage) {
                    SleepStage.DEEP -> R.string.traxk_stage_deep
                    SleepStage.LIGHT -> R.string.traxk_stage_light
                    SleepStage.REM -> R.string.traxk_stage_rem
                    SleepStage.AWAKE -> R.string.traxk_stage_awake
                    SleepStage.SLEEPING, SleepStage.OUT_OF_BED -> R.string.traxk_stage_sleeping
                },
            )
            Text(
                stringResource(R.string.traxk_stage_hr_row, label, stat.medianBpm, stat.sampleCount),
                style = Omb.text.body,
                color = c.text,
            )
        }
        Text(stringResource(R.string.traxk_stage_hr_note), style = Omb.text.meta, color = c.textSecondary)
    }
}

/** Idea 024: Weekday vs weekend bedtime, wake time, and midpoint shift. */
@Composable
internal fun SleepRegularityCard(regularity: SleepRegularity) {
    val c = Omb.colors
    val locale = uiLocale()
    val clockFmt = remember(locale) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale) }
    fun fmt(minute: Int) = clockFmt.format(LocalTime.ofSecondOfDay(minute * 60L))

    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_reg_title), style = Omb.text.cardTitle, color = c.text)
        if (regularity.weekdayBedtimeMinute != null && regularity.weekdayWakeMinute != null) {
            Text(
                stringResource(
                    R.string.traxk_reg_row,
                    stringResource(R.string.traxk_reg_weekdays),
                    fmt(regularity.weekdayBedtimeMinute!!),
                    fmt(regularity.weekdayWakeMinute!!),
                    regularity.weekdayCount,
                ),
                style = Omb.text.body,
                color = c.text,
            )
        }
        if (regularity.weekendBedtimeMinute != null && regularity.weekendWakeMinute != null) {
            Text(
                stringResource(
                    R.string.traxk_reg_row,
                    stringResource(R.string.traxk_reg_weekends),
                    fmt(regularity.weekendBedtimeMinute!!),
                    fmt(regularity.weekendWakeMinute!!),
                    regularity.weekendCount,
                ),
                style = Omb.text.body,
                color = c.text,
            )
        }
        val shift = regularity.midpointShiftMinutes
        if (shift != null) {
            Text(stringResource(R.string.traxk_reg_shift, hm(shift)), style = Omb.text.rowSub, color = c.textSecondary)
        } else {
            Text(stringResource(R.string.traxk_reg_need_more), style = Omb.text.rowSub, color = c.textSecondary)
        }
    }
}

/** Idea 027: 4-week vs previous 4-week comparison across duration, regularity, and diary quality. */
@Composable
internal fun SleepPeriodComparisonCard(
    comparison: SleepPeriodComparison,
    excludeAtypical: Boolean = false,
    onToggleExcludeAtypical: (() -> Unit)? = null,
) {
    val c = Omb.colors
    val locale = uiLocale()
    val curMed = comparison.current.medianMinutes?.let { hm(it) } ?: "—"
    val prevMed = comparison.previous.medianMinutes?.let { hm(it) } ?: "—"
    val summaryText = stringResource(
        R.string.traxk_sleep_cmp_summary,
        curMed,
        comparison.current.nights,
        prevMed,
        comparison.previous.nights,
    )
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp)
            .semantics(mergeDescendants = false) { contentDescription = summaryText },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_sleep_cmp_title), style = Omb.text.cardTitle, color = c.text)
        Text(summaryText, style = Omb.text.rowSub, color = c.textSecondary)
        val durDelta = comparison.durationDeltaMinutes
        if (durDelta != null) {
            val formatted = when {
                durDelta > 0 -> "+${hm(durDelta)}"
                durDelta < 0 -> "−${hm(abs(durDelta))}"
                else -> "0m"
            }
            Text(stringResource(R.string.traxk_sleep_cmp_duration, formatted), style = Omb.text.body, color = c.text)
        }
        val curDev = comparison.current.bedtimeDeviationMinutes
        val prevDev = comparison.previous.bedtimeDeviationMinutes
        if (curDev != null && prevDev != null) {
            Text(
                stringResource(R.string.traxk_sleep_cmp_regularity, hm(curDev), hm(prevDev)),
                style = Omb.text.body,
                color = c.text,
            )
        }
        val qualDelta = comparison.qualityDelta
        if (qualDelta != null) {
            val formatted = String.format(locale, "%+.1f/5", qualDelta)
            Text(stringResource(R.string.traxk_sleep_cmp_quality, formatted), style = Omb.text.body, color = c.text)
        }
        if (durDelta == null && qualDelta == null) {
            Text(stringResource(R.string.traxk_sleep_cmp_need_more), style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (onToggleExcludeAtypical != null) {
            TextButton(onClick = onToggleExcludeAtypical) {
                Text(
                    stringResource(
                        if (excludeAtypical) R.string.traxk_sleep_cmp_include_atypical
                        else R.string.traxk_sleep_cmp_exclude_atypical,
                    ),
                )
            }
        }
    }
}

/** Idea 026: Separates awakenings, off-wrist segments, and missing-sample gaps. */
@Composable
internal fun SleepInterruptionsCard(interruptions: SleepInterruptions, offWrist: List<WearLog.Span>, zone: ZoneId) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.traxk_interruptions_title), style = Omb.text.cardTitle, color = c.text)
        if (interruptions.awakeCount > 0) {
            Text(
                stringResource(R.string.traxk_interruptions_awake, interruptions.awakeCount, interruptions.awakeMinutes),
                style = Omb.text.body,
                color = c.text,
            )
        }
        if (interruptions.offWristCount > 0) {
            Text(
                stringResource(R.string.traxk_interruptions_off_wrist, interruptions.offWristCount, interruptions.offWristMinutes),
                style = Omb.text.body,
                color = c.text,
            )
        }
        if (offWrist.isNotEmpty()) {
            val locale = uiLocale()
            val times = offWrist.joinToString(", ") { "${clock(it.start, locale, zone)}–${clock(it.end, locale, zone)}" }
            Text(stringResource(R.string.traxk_interruptions_worn, times), style = Omb.text.body, color = c.text)
        }
        if (interruptions.gapCount > 0) {
            Text(
                stringResource(R.string.traxk_interruptions_gaps, interruptions.gapCount, interruptions.gapMinutes),
                style = Omb.text.body,
                color = c.textSecondary,
            )
        }
        Text(stringResource(R.string.traxk_interruptions_note), style = Omb.text.meta, color = c.textSecondary)
    }
}

/** Ideas 030 & 077: Overnight SpO₂ histogram with accessible TalkBack summary. */
@Composable
internal fun Spo2HistogramCard(histogram: Spo2Histogram) {
    val c = Omb.colors
    val summary = stringResource(
        R.string.traxk_spo2_hist_summary,
        histogram.min,
        histogram.median,
        histogram.coveragePercent,
        histogram.sampleCount,
    )
    val buckets = listOf(
        Triple(stringResource(R.string.traxk_spo2_hist_lt90), histogram.below90, c.error),
        Triple(stringResource(R.string.traxk_spo2_hist_90_94), histogram.band90to94, c.onSunContainer),
        Triple(stringResource(R.string.traxk_spo2_hist_95_97), histogram.band95to97, c.primary),
        Triple(stringResource(R.string.traxk_spo2_hist_98_100), histogram.band98to100, c.onMintContainer),
    )
    val total = histogram.sampleCount.coerceAtLeast(1)
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp)
            .semantics(mergeDescendants = true) { contentDescription = summary },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.traxk_spo2_hist_title), style = Omb.text.cardTitle, color = c.text)
        Text(summary, style = Omb.text.rowSub, color = c.textSecondary)
        buckets.forEach { (label, count, color) ->
            val pct = (count * 100f / total)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.fillMaxWidth(0.24f), style = Omb.text.meta, color = c.text)
                Box(Modifier.weight(1f).height(10.dp).clip(CircleShape).background(c.surface)) {
                    if (count > 0) {
                        Box(Modifier.fillMaxWidth((count.toFloat() / total).coerceIn(0.03f, 1f)).height(10.dp).clip(CircleShape).background(color))
                    }
                }
                Text(
                    stringResource(R.string.traxk_spo2_hist_bucket_count, count, pct.toInt()),
                    style = Omb.text.meta,
                    color = c.textSecondary,
                )
            }
        }
    }
}

/** Ideas 038, 039 & 040: Local factor comparison (with vs without) with evidence strength. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FactorComparisonCard(nights: List<RoutineExperiment.NightRow>) {
    val c = Omb.colors
    val locale = uiLocale()
    var selectedKey by remember { mutableStateOf(SleepDiaryStore.Factor.CAFFEINE.key) }
    val automatic = selectedKey in AUTOMATIC_FACTORS
    // A night with an empty diary doesn't say there was no coffee; workouts are recorded either way.
    val used = remember(selectedKey, nights) { nights.filter { it.logged || automatic } }
    val experiment = remember(selectedKey, used) { RoutineExperiment.evaluate(selectedKey, used) }
    var showNights by remember(selectedKey) { mutableStateOf(false) }
    val strengthLabel = stringResource(
        when (experiment.strength) {
            RoutineExperiment.Strength.INSUFFICIENT -> R.string.traxk_exp_strength_low
            RoutineExperiment.Strength.PRELIMINARY -> R.string.traxk_exp_strength_prelim
            RoutineExperiment.Strength.MODERATE -> R.string.traxk_exp_strength_mod
        },
    )
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.traxk_exp_title), style = Omb.text.cardTitle, color = c.text)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            (SleepDiaryStore.Factor.entries.map { it.key } + AUTOMATIC_FACTORS).forEach { key ->
                FilterChip(selected = selectedKey == key, onClick = { selectedKey = key }, label = { Text(factorName(key)) })
            }
        }
        Text(
            stringResource(R.string.traxk_exp_counts, experiment.withCount, experiment.withoutCount, strengthLabel),
            style = Omb.text.rowSub,
            color = c.textSecondary,
        )
        val withDur = experiment.withMedianMinutes?.let { hm(it) } ?: "—"
        val withoutDur = experiment.withoutMedianMinutes?.let { hm(it) } ?: "—"
        if (experiment.durationDeltaMinutes != null) {
            val delta = experiment.durationDeltaMinutes!!
            val deltaText = when {
                delta > 0 -> "+${hm(delta)}"
                delta < 0 -> "−${hm(abs(delta))}"
                else -> "0m"
            }
            Text(
                stringResource(R.string.traxk_exp_duration, withDur, withoutDur, deltaText),
                style = Omb.text.body,
                color = c.text,
            )
        }
        if (experiment.qualityDelta != null) {
            val qualText = String.format(locale, "%+.1f/5", experiment.qualityDelta)
            Text(stringResource(R.string.traxk_exp_quality, qualText), style = Omb.text.body, color = c.text)
        }
        if (experiment.strength == RoutineExperiment.Strength.INSUFFICIENT) {
            Text(stringResource(R.string.traxk_exp_need_more), style = Omb.text.meta, color = c.textSecondary)
        }
        val withSpread = experiment.withSpreadMinutes
        val withoutSpread = experiment.withoutSpreadMinutes
        if (withSpread != null && withoutSpread != null) {
            Text(stringResource(R.string.traxk_exp_spread, hm(withSpread), hm(withoutSpread)), style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (experiment.withinVariation) {
            Text(stringResource(R.string.traxk_exp_within), style = Omb.text.rowSub, color = c.text)
        }
        // A walk is itself a workout, so one always "explains" the other.
        val confounders = experiment.confounders.filter { !(automatic && it.key in AUTOMATIC_FACTORS) }
        if (confounders.isNotEmpty()) {
            Text(stringResource(R.string.traxk_exp_confounders), style = Omb.text.rowSub, color = c.text)
            confounders.take(4).forEach { other ->
                Text(
                    stringResource(R.string.traxk_exp_confounder, factorName(other.key), (other.withShare * 100).roundToInt(), (other.withoutShare * 100).roundToInt()),
                    style = Omb.text.meta,
                    color = c.textSecondary,
                )
            }
        }
        if (automatic) Text(stringResource(R.string.traxk_exp_automatic), style = Omb.text.meta, color = c.textSecondary)
        if (experiment.withDays.isNotEmpty() || experiment.withoutDays.isNotEmpty()) {
            TextButton(onClick = { showNights = !showNights }) {
                Text(stringResource(if (showNights) R.string.traxk_evidence_hide_nights else R.string.traxk_evidence_show_nights))
            }
            if (showNights) {
                val minutes = used.associate { it.day to it.recordedMinutes }
                ExperimentNights(stringResource(R.string.traxk_exp_nights_with), experiment.withDays, minutes)
                ExperimentNights(stringResource(R.string.traxk_exp_nights_without), experiment.withoutDays, minutes)
            }
        }
    }
}

/** What the workouts already say, with no diary needed (idea 038). */
internal const val FACTOR_TRAINED = "auto_workout"
internal const val FACTOR_WALKED = "auto_walk"
private val AUTOMATIC_FACTORS = listOf(FACTOR_TRAINED, FACTOR_WALKED)

/** [key] null stands for weekends, as in [RoutineExperiment.Confounder]. */
@Composable
private fun factorName(key: String?): String = when (key) {
    null -> stringResource(R.string.traxk_exp_weekend)
    FACTOR_TRAINED -> stringResource(R.string.traxk_exp_trained)
    FACTOR_WALKED -> stringResource(R.string.traxk_exp_walked)
    else -> SleepDiaryStore.Factor.entries.firstOrNull { it.key == key }?.let { stringResource(diaryFactorLabel(it)) } ?: key
}

@Composable
private fun ExperimentNights(title: String, days: List<Long>, minutes: Map<Long?, Int?>) {
    val date = DateTimeFormatter.ofPattern("EEE d MMM", uiLocale())
    val lines = days.map { day -> "${date.format(LocalDate.ofEpochDay(day))}: ${minutes[day]?.let { hm(it) } ?: "—"}" }
    Text("$title (${days.size})", style = Omb.text.meta, color = Omb.colors.text)
    if (lines.isNotEmpty()) Text(lines.joinToString("\n"), style = Omb.text.meta, color = Omb.colors.textSecondary)
}
