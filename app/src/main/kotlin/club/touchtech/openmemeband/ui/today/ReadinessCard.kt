package club.touchtech.openmemeband.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ReadinessDay
import club.touchtech.openmemeband.protocol.activity.DayKind
import club.touchtech.openmemeband.protocol.activity.FitnessFatigue
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.onDays
import club.touchtech.openmemeband.ui.discoveries.amount
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType
import club.touchtech.openmemeband.ui.trends.LEVEL_HEIGHT
import club.touchtech.openmemeband.ui.trends.MetricInfo
import club.touchtech.openmemeband.ui.trends.MetricInfoDialog
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.trends.TopWithLevel

/**
 * The morning's readiness: score, level, the reason it isn't higher, and what each input was ([ReadinessParts]).
 * Until it is known what HRV is usual, a line saying how far that has got. The caller
 * hides it when there's no HRV at all ([ReadinessDay.hasHrv]).
 */
@Composable
fun ReadinessCard(r: ReadinessDay) {
    val c = Omb.colors
    val score = r.score
    val title = stringResource(R.string.readiness_title)
    var showInfo by rememberSaveable { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.tile).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TopWithLevel(title, { showInfo = true }, { score?.let { ReadinessLevelChip(it.level) } }) {
            TileTitle(R.drawable.ic_self_improvement, title, c.primary, c.text)
            if (score != null) Text(score.value.toString(), style = OmbType.figureXL, color = c.text)
        }
        if (score == null) {
            val text = if (r.hrvUsual == null) {
                // Last night counts towards what the next one is measured against.
                val nights = r.hrvNights + if (r.hrvMs != null) 1 else 0
                pluralStringResource(R.plurals.readiness_pending, nights, nights, PersonalRange.MIN_NIGHTS)
            } else {
                stringResource(R.string.readiness_no_hrv)
            }
            Text(text, style = Omb.text.body, color = c.textSecondary)
        } else {
            Text(readinessReason(r), style = Omb.text.body, color = c.text)
            if (r.hrvNights < Readiness.SETTLED_NIGHTS) {
                val few = pluralStringResource(R.plurals.readiness_few_nights, r.hrvNights, r.hrvNights, Readiness.SETTLED_NIGHTS)
                Text(few, style = Omb.text.rowSub, color = c.textSecondary)
            }
            ReadinessParts(score) { measured(r, it) }
            ReadinessFeedbackRow(r.date, score)
        }
    }
    if (showInfo) MetricInfoDialog(MetricInfo.READINESS) { showInfo = false }
}

/** What an input was this morning, beside what is usual for it. Null for a recovery that is over. */
@Composable
private fun measured(r: ReadinessDay, factor: Readiness.Factor): String? = when (factor) {
    Readiness.Factor.HRV -> besideUsual(NightMetric.HRV, r.hrvMs, r.hrvUsual)
    Readiness.Factor.SLEEP -> besideUsual(NightMetric.SLEEP_MINUTES, r.sleepMinutes?.toDouble(), r.sleepUsual)
    Readiness.Factor.RESTING_HR -> besideUsual(NightMetric.RESTING_HR, r.restingHr?.toDouble(), r.restingUsual)
    Readiness.Factor.LOAD -> r.formZone?.let { stringResource(R.string.ready_form, stringResource(formZoneLabel(it))) }
        ?: r.recoveryHours?.let(Readiness::recoveryShown)?.let { stringResource(R.string.ready_recovery_left, it) }
}

/** "6h 40m · seu normal 7h 00m a 7h 50m em dias de trabalho". */
@Composable
private fun besideUsual(metric: NightMetric, value: Double?, usual: PersonalRange?): String? {
    if (value == null || usual == null) return null
    return stringResource(R.string.ready_measured, amount(metric, value), onDays(rangeText(amount(metric, usual.low), amount(metric, usual.high)), usual.of))
}

@StringRes
private fun formZoneLabel(zone: FitnessFatigue.Zone): Int = when (zone) {
    FitnessFatigue.Zone.FRESH_DETRAINING -> R.string.trends_form_very_fresh
    FitnessFatigue.Zone.FRESH -> R.string.trends_form_fresh
    FitnessFatigue.Zone.NEUTRAL -> R.string.trends_form_neutral
    FitnessFatigue.Zone.BUILDING -> R.string.trends_form_building
    FitnessFatigue.Zone.OVERREACHING -> R.string.trends_form_overreaching
}

/** The one-line reason: what pulled the score down most, or that nothing did. */
@Composable
internal fun readinessReason(r: ReadinessDay): String = stringResource(
    when (r.score?.reason) {
        Readiness.Factor.HRV -> R.string.readiness_reason_hrv
        Readiness.Factor.SLEEP -> when (r.sleepUsual?.of) {
            null -> R.string.readiness_reason_sleep
            DayKind.WORK -> R.string.readiness_reason_sleep_work
            DayKind.OFF -> R.string.readiness_reason_sleep_off
        }
        Readiness.Factor.RESTING_HR -> R.string.readiness_reason_resting_hr
        Readiness.Factor.LOAD -> R.string.readiness_reason_load
        null -> R.string.readiness_reason_none
    },
)

/** A level's colour for charts: primary when high, faded when typical, warm neutral when lower. */
@Composable
internal fun readinessColor(level: Readiness.Level): Color {
    val c = Omb.colors
    return when (level) {
        Readiness.Level.READY -> c.primary
        Readiness.Level.STEADY -> c.primary.copy(alpha = 0.55f)
        Readiness.Level.TAKE_IT_EASY -> c.onSunContainer.copy(alpha = 0.7f)
    }
}

/** "High" / "Typical" / "Lower" as a calm pill, in mint, primary or sun. */
@Composable
internal fun ReadinessLevelChip(level: Readiness.Level) {
    val c = Omb.colors
    val (label, container, content) = when (level) {
        Readiness.Level.READY -> Triple(R.string.readiness_ready, c.mintContainer, c.onMintContainer)
        Readiness.Level.STEADY -> Triple(R.string.readiness_steady, c.primaryContainer, c.onPrimaryContainer)
        Readiness.Level.TAKE_IT_EASY -> Triple(R.string.readiness_take_it_easy, c.sunContainer, c.onSunContainer)
    }
    Box(Modifier.heightIn(min = LEVEL_HEIGHT).clip(OmbShapes.label).background(container).padding(horizontal = 10.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(label), style = Omb.text.meta.copy(fontWeight = FontWeight.ExtraBold), color = content)
    }
}
