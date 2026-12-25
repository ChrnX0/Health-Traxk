package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.breathingQuality
import club.touchtech.openmemeband.protocol.activity.BreathingStretch
import club.touchtech.openmemeband.protocol.activity.clockMinutes
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.Vital
import club.touchtech.openmemeband.ui.today.noteStyle
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId

/** Breaths a minute over the night, beside what is [usual], and each of the still [stretches] they were counted in. */
@Composable
internal fun NightBreathingCard(night: HealthStore.Breathing, stretches: List<BreathingStretch>, usual: Vital?, session: HealthStore.Sleep, zone: ZoneId) {
    val c = Omb.colors
    val quality = breathingQuality(night)
    val range = usual?.range
    DetailCard {
        val title = stringResource(R.string.truth_breathing)
        val rate = stringResource(R.string.truth_breathing_value, night.average)
        SealedTitle(R.drawable.ic_waves, title, c.sleep, quality)
        Column(Modifier.saidAsOne()) {
            Text(rate, Modifier.semantics { contentDescription = "$title, $rate" }, style = Omb.text.figureL, color = c.text)
            val beside = when {
                range != null -> stringResource(
                    when (range.position(night.average)) {
                        PersonalRange.Position.WITHIN -> R.string.truth_breathing_within
                        PersonalRange.Position.ABOVE -> R.string.truth_breathing_above
                        PersonalRange.Position.BELOW -> R.string.truth_breathing_below
                    },
                    range.low, range.high,
                )
                // Nothing is measured the old way any more, so a usual of such nights would never come.
                usual != null && quality != null -> stringResource(R.string.low_learning, PersonalRange.MIN_NIGHTS)
                else -> null
            }
            beside?.let { WholeText(it, style = noteStyle(), color = c.textSecondary) }
        }
        when {
            quality == null -> Text(stringResource(R.string.truth_breathing_old), style = Omb.text.body, color = c.text)
            night.low < night.high -> Text(stringResource(R.string.truth_breathing_range, night.low, night.high), style = Omb.text.body, color = c.text)
        }
        if (stretches.isNotEmpty()) StretchPlot(night, stretches, session, zone)
        Explain(
            *listOfNotNull(
                if (quality != null) stringResource(R.string.truth_breathing_how) else null,
                if (quality != null) stringResource(R.string.truth_breathing_how_seal) else null,
                if (range != null) stringResource(R.string.truth_breathing_how_usual) else null,
                stringResource(R.string.truth_breathing_how_limits),
            ).toTypedArray(),
        )
    }
}

/** A dash for each stretch, as wide as it lasted and as high as its rate. Where nothing was counted there is nothing. */
@Composable
private fun StretchPlot(night: HealthStore.Breathing, stretches: List<BreathingStretch>, session: HealthStore.Sleep, zone: ZoneId) {
    val c = Omb.colors
    val clock = timeFormat().withZone(zone)
    val low = minOf(night.low, stretches.minOf { it.rate })
    val high = maxOf(night.high, stretches.maxOf { it.rate })
    fun x(time: Long) = ((time - session.start).toFloat() / (session.end - session.start)).coerceIn(0f, 1f)
    // Half a line of text, so that each number stands beside the height it names.
    val rim = with(LocalDensity.current) { Omb.text.meta.fontSize.toDp() } * 0.7f
    val average = c.textSecondary.copy(alpha = 0.7f)
    Text(stringResource(R.string.truth_breathing_series), style = Omb.text.tileLabel, color = c.text)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.height(PLOT_HEIGHT), verticalArrangement = if (low < high) Arrangement.SpaceBetween else Arrangement.Center, horizontalAlignment = Alignment.End) {
            listOf(high, low).distinct().forEach { Text("$it", Modifier.forTheEye(), style = Omb.text.meta, color = c.textSecondary) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ChartScrub(
                slots = stretches.size,
                name = stringResource(R.string.truth_breathing_chart),
                tip = { i ->
                    stretches.getOrNull(i)?.let {
                        stringResource(
                            R.string.sleep_stage_tip, stringResource(R.string.truth_breathing_rate, it.rate), clock.format(Instant.ofEpochSecond(it.start)), clock.format(Instant.ofEpochSecond(it.end)),
                            lengthOf(clockMinutes(it.start, it.end)),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                center = { i -> stretches[i].let { (x(it.start) + x(it.end)) / 2 } },
                slotAt = { f -> stretches.indices.minBy { i -> stretches[i].let { maxOf(x(it.start) - f, f - x(it.end), 0f) } } },
            ) { picked ->
                Canvas(Modifier.fillMaxWidth().height(PLOT_HEIGHT)) {
                    fun y(rate: Double) = if (low == high) size.height / 2 else rim.toPx() + ((high - rate) / (high - low)).toFloat() * (size.height - 2 * rim.toPx())
                    drawLine(average, Offset(0f, y(night.average)), Offset(size.width, y(night.average)), 1.5.dp.toPx())
                    val thick = 5.dp.toPx()
                    stretches.forEachIndexed { i, stretch ->
                        val from = size.width * x(stretch.start)
                        // A little short of its end, or two side by side at one height would read as one.
                        val wide = (size.width * x(stretch.end) - from - 1.dp.toPx()).coerceAtLeast(3.dp.toPx())
                        drawRoundRect(c.sleep.dimmedUnless(i == picked, picked != null), Offset(from, y(stretch.rate.toDouble()) - thick / 2), Size(wide, thick), CornerRadius(thick / 2))
                    }
                }
            }
            TimeAxis(session.start, session.end, zone, clock, Modifier.fillMaxWidth())
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LegendItem(c.sleep, stringResource(R.string.truth_breathing_key))
        LegendItem(average, stringResource(R.string.truth_breathing_key_average), line = true)
    }
}

private val PLOT_HEIGHT = 88.dp
