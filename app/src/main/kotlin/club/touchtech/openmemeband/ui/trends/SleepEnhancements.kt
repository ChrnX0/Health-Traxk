package club.touchtech.openmemeband.ui.trends

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.WearLogStore
import club.touchtech.openmemeband.health.nearest
import club.touchtech.openmemeband.health.offWrist
import club.touchtech.openmemeband.health.words
import club.touchtech.openmemeband.protocol.activity.SleepMarks
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.protocol.activity.MorningSummary
import club.touchtech.openmemeband.protocol.activity.RoutineExperiment
import club.touchtech.openmemeband.protocol.activity.SleepInterruptions
import club.touchtech.openmemeband.protocol.activity.SleepPeriodComparison
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.ui.band.is24Hour
import club.touchtech.openmemeband.ui.components.KeepFirst
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.TextButton
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeLines
import club.touchtech.openmemeband.ui.components.beforeDays
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.inLine
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.health.SleepNight
import club.touchtech.openmemeband.ui.lists.PickTimeDialog
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.ShortDate
import club.touchtech.openmemeband.ui.today.firstInText
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/** Ideas 037 & 045: Local deterministic morning summary with expandable numeric evidence. */
@Composable
internal fun MorningSummaryCard(observations: List<MorningSummary.Observation>) {
    if (observations.isEmpty()) return
    val c = Omb.colors
    var showEvidence by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_morning_title), style = Omb.text.cardTitle, color = c.text)
        observations.forEach { obs ->
            Text("• ${obs.words(LocalResources.current)}", style = Omb.text.body, color = c.text)
            if (showEvidence) {
                morningEvidenceText(obs)?.let { Text(it, style = Omb.text.meta, color = c.textSecondary) }
            }
        }
        Text(stringResource(R.string.traxk_morning_local_note), style = Omb.text.meta, color = c.textSecondary)
        TextButton(onClick = { showEvidence = !showEvidence }, Modifier.inLine()) {
            Text(stringResource(if (showEvidence) R.string.traxk_morning_hide_evidence else R.string.traxk_morning_evidence))
        }
    }
}

/** The numbers behind an observation; null when there was nothing to measure. */
@Composable
private fun morningEvidenceText(obs: MorningSummary.Observation): String? = when (obs.kind) {
    MorningSummary.Kind.SLEEP_SHORT, MorningSummary.Kind.SLEEP_LONG, MorningSummary.Kind.SLEEP_ON_TARGET ->
        stringResource(
            R.string.traxk_morning_evidence_sleep,
            hm(obs.measuredMinutes), onDays(hm(obs.referenceMinutes), obs.usualOf), counted(R.plurals.count_nights, obs.sampleCount),
        )
    MorningSummary.Kind.BEDTIME_LATE, MorningSummary.Kind.BEDTIME_EARLY, MorningSummary.Kind.BEDTIME_CLOSE -> {
        val clock = timeFormat()
        fun time(minute: Int) = clock.format(LocalTime.ofSecondOfDay(minute * 60L))
        stringResource(
            R.string.traxk_morning_evidence_bedtime,
            time(obs.measuredMinutes), beforeDays(time(obs.referenceMinutes), obs.usualOf), counted(R.plurals.count_nights, obs.sampleCount),
        )
    }
    MorningSummary.Kind.COVERAGE_LOW, MorningSummary.Kind.COVERAGE_GOOD ->
        stringResource(R.string.traxk_morning_evidence_coverage, obs.coveragePercent, obs.missingMinutes)
    MorningSummary.Kind.SLEEP_MEASURED, MorningSummary.Kind.SLEEP_MISSING -> null
}

/** "Quality 4/5 · Energy 3/5", with only what was answered; null when neither was. */
@Composable
internal fun diaryGrades(entry: SleepDiaryStore.Entry): String? = listOfNotNull(
    entry.quality?.let { stringResource(R.string.traxk_diary_quality_grade, it) },
    entry.energy?.let { stringResource(R.string.traxk_diary_energy_grade, it) },
).takeIf { it.isNotEmpty() }?.joinToString("\u00A0· ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepDiarySheet(
    epochDay: Long,
    existing: SleepDiaryStore.Entry?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var quality by rememberSaveable(epochDay) { mutableStateOf(existing?.quality) }
    var energy by rememberSaveable(epochDay) { mutableStateOf(existing?.energy) }
    var factors by rememberSaveable(epochDay) { mutableStateOf(existing?.factors ?: emptySet()) }
    var note by rememberSaveable(epochDay) { mutableStateOf(existing?.note ?: "") }

    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.traxk_diary_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.traxk_diary_quality), style = Omb.text.rowTitle, color = Omb.colors.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { value ->
                    FilterChip(
                        selected = quality == value,
                        onClick = { quality = value.takeIf { quality != value } },
                        label = { Text("$value/5") },
                    )
                }
            }
            Text(stringResource(R.string.traxk_diary_energy), style = Omb.text.rowTitle, color = Omb.colors.text)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..5).forEach { value ->
                    FilterChip(
                        selected = energy == value,
                        onClick = { energy = value.takeIf { energy != value } },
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
                rememberHoistedTextFieldState(note) { note = it },
                label = { Text(stringResource(R.string.traxk_diary_note)) },
                inputTransformation = KeepFirst(280),
                modifier = Modifier.fillMaxWidth(),
            )
            PillButton(
                text = stringResource(R.string.traxk_diary_save),
                onClick = {
                    SleepDiaryStore.save(context, epochDay, SleepDiaryStore.Entry(quality, energy, factors, note))
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = existing != null || !SleepDiaryStore.Entry(quality, energy, factors, note).isEmpty,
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

/** Idea 022: gives a sleep the start and the end the user remembers. The band's record is kept, so it can be taken back. */
@Composable
internal fun SleepAdjustSheet(session: HealthStore.Sleep, zone: ZoneId, onSave: (start: Long, end: Long) -> Unit, onDismiss: () -> Unit) {
    val clockFmt = timeFormat()
    var startTs by rememberSaveable(session.recordedStart) { mutableStateOf(session.start) }
    var endTs by rememberSaveable(session.recordedStart) { mutableStateOf(session.end) }
    val valid = endTs - startTs >= 15 * 60L

    fun fmt(epochSec: Long) = clockFmt.format(Instant.ofEpochSecond(epochSec).atZone(zone).toLocalTime())

    OmbSheet(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.traxk_adjust_title), style = Omb.text.sheetTitle, color = Omb.colors.text)
            Text(stringResource(R.string.traxk_adjust_body), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
            Text(
                stringResource(R.string.traxk_adjust_original, fmt(session.recordedStart), fmt(session.recordedEnd)),
                style = Omb.text.meta, color = Omb.colors.textSecondary,
            )
            AdjustTimeRow(
                label = stringResource(R.string.traxk_adjust_start),
                value = fmt(startTs),
                time = Instant.ofEpochSecond(startTs).atZone(zone).toLocalTime(),
                onPick = { startTs = nearest(startTs, it, zone) },
                onMinus = { startTs -= ADJUST_STEP * 60L },
                onPlus = { startTs += ADJUST_STEP * 60L },
            )
            AdjustTimeRow(
                label = stringResource(R.string.traxk_adjust_end),
                value = fmt(endTs),
                time = Instant.ofEpochSecond(endTs).atZone(zone).toLocalTime(),
                onPick = { endTs = nearest(endTs, it, zone) },
                onMinus = { endTs -= ADJUST_STEP * 60L },
                onPlus = { endTs += ADJUST_STEP * 60L },
            )
            if (!valid) {
                Text(stringResource(R.string.traxk_adjust_invalid), style = Omb.text.meta, color = Omb.colors.error)
            }
            PillButton(
                text = stringResource(R.string.traxk_adjust_save),
                onClick = {
                    onSave(startTs, endTs)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = valid,
                large = true,
            )
            if (session.recorded != null) {
                PillButton(
                    text = stringResource(R.string.traxk_adjust_restore),
                    onClick = {
                        onSave(session.recordedStart, session.recordedEnd)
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
                TextWithSide(
                    Modifier.fillMaxWidth(), gap = 8.dp,
                    side = { PillButton(stringResource(R.string.traxk_mark_restore), { onRestore(session) }, style = PillStyle.TONAL) },
                ) {
                    Text(whenText(session), style = Omb.text.rowTitle, color = Omb.colors.text)
                }
            }
        }
    }
}

/** Minutes one tap moves the start or the end of a night. */
private const val ADJUST_STEP = 5

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AdjustTimeRow(label: String, value: String, time: LocalTime, onPick: (LocalTime) -> Unit, onMinus: () -> Unit, onPlus: () -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    // With large text the buttons go under the time instead of breaking in two.
    FlowRow(
        Modifier.fillMaxWidth(),
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.traxk_adjust_pick)) { picking = true }
                .padding(vertical = 4.dp),
        ) {
            Text(label, style = Omb.text.rowTitle, color = Omb.colors.text)
            Text(value, style = Omb.text.figureM, color = Omb.colors.primary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.traxk_adjust_minus, ADJUST_STEP), onMinus, style = PillStyle.OUTLINED)
            PillButton(stringResource(R.string.traxk_adjust_plus, ADJUST_STEP), onPlus, style = PillStyle.OUTLINED)
        }
    }
    if (picking) PickTimeDialog(time, is24Hour(), onPick) { picking = false }
}

/** Idea 027: 4-week vs previous 4-week comparison across duration, regularity, and diary quality. */
@Composable
internal fun SleepPeriodComparisonCard(
    comparison: SleepPeriodComparison,
    excludeAtypical: Boolean = false,
    onToggleExcludeAtypical: (() -> Unit)? = null,
) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.traxk_sleep_cmp_title), style = Omb.text.cardTitle, color = c.text)
        PeriodLine(comparison.current, R.string.traxk_sleep_cmp_now, R.string.traxk_sleep_cmp_now_few)
        PeriodLine(comparison.previous, R.string.traxk_sleep_cmp_before, R.string.traxk_sleep_cmp_before_few)
        val durDelta = comparison.durationDeltaMinutes
        if (durDelta != null) {
            val phrase = phraseOf(durDelta.compareTo(0), R.string.traxk_patterns_more, R.string.traxk_patterns_less, R.string.traxk_patterns_same)
            Text(stringResource(phrase, stringResource(R.string.traxk_guide_duration), hm(abs(durDelta))), style = Omb.text.body, color = c.text)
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
            val phrase = phraseOf(tenths(qualDelta), R.string.traxk_patterns_more, R.string.traxk_patterns_less, R.string.traxk_patterns_same)
            Text(stringResource(phrase, stringResource(R.string.traxk_sleep_rating), points(qualDelta)), style = Omb.text.body, color = c.text)
        }
        if (durDelta == null && qualDelta == null) {
            Text(stringResource(R.string.traxk_sleep_cmp_need_more), style = Omb.text.rowSub, color = c.textSecondary)
        }
        if (onToggleExcludeAtypical != null) {
            TextButton(onClick = onToggleExcludeAtypical, Modifier.inLine()) {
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

/** How long the nights of [period] usually were, or how [few] there are to tell. */
@Composable
private fun PeriodLine(period: SleepPeriodComparison.Stats, usual: Int, few: Int) {
    val nights = counted(R.plurals.count_nights, period.nights)
    val said = period.medianMinutes?.let { stringResource(usual, hm(it), nights) } ?: stringResource(few, nights)
    Text(said, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
}

/** The phrase for a difference of which only the sign counts here. */
private fun phraseOf(difference: Int, more: Int, less: Int, same: Int) = if (difference > 0) more else if (difference < 0) less else same

/** A difference between two ratings as it is shown, so that 0.04 is "the same" and not "0.0 more". */
private fun tenths(difference: Double) = (difference * 10).roundToInt()

@Composable
private fun points(difference: Double) = String.format(uiLocale(), "%.1f", abs(tenths(difference)) / 10.0)

/** The [times] off the wrist in a night: the ones that the band [noted] by itself, or those that it told while the phone was near. */
internal class OffWrist(val times: List<WearLog.Span> = emptyList(), val noted: Boolean = false)

/** For [night], whose longest stretch is kept under [sleep]. */
internal fun timesOffWrist(context: Context, store: HealthStore, sleep: Long, night: SleepNight): OffWrist {
    val (from, to) = night.session.start to night.session.end
    val asleep = night.stages.filter { it.stage != SleepStage.AWAKE && it.stage != SleepStage.OUT_OF_BED }.map { WearLog.Span(it.start, it.end) }
    val noted = store.offWrist(sleep, from, to, asleep)
    return if (noted.isNotEmpty()) OffWrist(noted, noted = true) else OffWrist(WearLogStore.offWrist(context, from, to))
}

/** Idea 026: Separates awakenings, off-wrist segments, and missing-sample gaps. */
@Composable
internal fun SleepInterruptionsCard(interruptions: SleepInterruptions, offWrist: OffWrist, zone: ZoneId) {
    val c = Omb.colors
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.traxk_interruptions_title), style = Omb.text.cardTitle, color = c.text)
        if (interruptions.awakeCount > 0) {
            Text(
                stringResource(R.string.traxk_interruptions_awake, interruptions.awakeCount, hm(interruptions.awakeMinutes)),
                style = Omb.text.body,
                color = c.text,
            )
        }
        if (interruptions.offWristCount > 0) {
            Text(
                stringResource(R.string.traxk_interruptions_off_wrist, interruptions.offWristCount, hm(interruptions.offWristMinutes)),
                style = Omb.text.body,
                color = c.text,
            )
        }
        if (offWrist.times.isNotEmpty()) {
            val times = offWrist.times.map { stringResource(R.string.today_time_range, clock(it.start, zone), clock(it.end, zone)) }.joinToString(", ")
            Text(stringResource(if (offWrist.noted) R.string.traxk_interruptions_noted else R.string.traxk_interruptions_worn, times), style = Omb.text.body, color = c.text)
        }
        if (interruptions.gapCount > 0) {
            Text(
                stringResource(R.string.traxk_interruptions_gaps, interruptions.gapCount, hm(interruptions.gapMinutes)),
                style = Omb.text.body,
                color = c.textSecondary,
            )
        }
        if (interruptions.awakeCount + interruptions.offWristCount + interruptions.gapCount == 0 && offWrist.times.isEmpty()) {
            Text(stringResource(R.string.traxk_interruptions_none), style = Omb.text.body, color = c.text)
        }
        Text(stringResource(R.string.traxk_interruptions_note), style = Omb.text.meta, color = c.textSecondary)
    }
}

/** Ideas 038, 039 & 040: Local factor comparison (with vs without) with evidence strength. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FactorComparisonCard(nights: List<RoutineExperiment.NightRow>) {
    val c = Omb.colors
    var selectedKey by rememberSaveable { mutableStateOf(SleepDiaryStore.Factor.CAFFEINE.key) }
    val automatic = selectedKey in AUTOMATIC_FACTORS
    // A night with an empty diary doesn't say there was no coffee; workouts are recorded either way.
    val used = remember(selectedKey, nights) { nights.filter { it.logged || automatic } }
    val experiment = remember(selectedKey, used) { RoutineExperiment.evaluate(selectedKey, used) }
    var showNights by rememberSaveable(selectedKey) { mutableStateOf(false) }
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
            stringResource(
                R.string.traxk_exp_counts, counted(R.plurals.count_nights, experiment.withCount), counted(R.plurals.count_nights, experiment.withoutCount), strengthLabel,
            ),
            style = Omb.text.rowSub,
            color = c.textSecondary,
        )
        val withDur = experiment.withMedianMinutes
        val withoutDur = experiment.withoutMedianMinutes
        val durDelta = experiment.durationDeltaMinutes
        if (withDur != null && withoutDur != null && durDelta != null) {
            val phrase = phraseOf(durDelta.compareTo(0), R.string.traxk_exp_more, R.string.traxk_exp_less, R.string.traxk_exp_same)
            Text(
                stringResource(R.string.traxk_exp_duration, hm(withDur), hm(withoutDur), stringResource(phrase, hm(abs(durDelta)))),
                style = Omb.text.body,
                color = c.text,
            )
        }
        experiment.qualityDelta?.let { delta ->
            val by = tenths(delta)
            val said = if (by == 0) stringResource(R.string.traxk_exp_quality_same) else {
                stringResource(R.string.traxk_exp_quality, stringResource(phraseOf(by, R.string.traxk_exp_more, R.string.traxk_exp_less, R.string.traxk_exp_same), points(delta)))
            }
            Text(said, style = Omb.text.body, color = c.text)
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
            TextButton(onClick = { showNights = !showNights }, Modifier.inLine()) {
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

/** [key] null stands for the days off, as in [RoutineExperiment.Confounder]. */
@Composable
private fun factorName(key: String?): String = when (key) {
    null -> stringResource(R.string.traxk_exp_off)
    FACTOR_TRAINED -> stringResource(R.string.traxk_exp_trained)
    FACTOR_WALKED -> stringResource(R.string.traxk_exp_walked)
    else -> SleepDiaryStore.Factor.entries.firstOrNull { it.key == key }?.let { stringResource(diaryFactorLabel(it)) } ?: key
}

@Composable
private fun ExperimentNights(title: String, days: List<Long>, minutes: Map<Long?, Int?>) {
    val date = ShortDate.WEEKDAY.format(uiLocale())
    val none = stringResource(R.string.no_data)
    val lines = days.map { day -> "${date.format(LocalDate.ofEpochDay(day)).firstInText()}: ${minutes[day]?.let { hm(it) } ?: none}" }
    Text("$title (${days.size})", style = Omb.text.meta, color = Omb.colors.text)
    if (lines.isNotEmpty()) WholeLines(lines.joinToString("\n"), Omb.text.meta, Omb.colors.textSecondary)
}
