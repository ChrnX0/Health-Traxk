package club.touchtech.openmemeband.ui.discoveries

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.discovery.DiscoveryReport
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.protocol.discovery.Reading
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.tint

/** Nights drawn for each signal: the ones its usual range is made of. */
private const val NIGHTS_DRAWN = PersonalRange.WINDOW_DAYS

/** With fewer nights than this the drawing still spans two weeks, so three dots don't look like a whole history. */
private const val FEWEST_DRAWN = 14

private fun DiscoveryReport.Usual.position(): PersonalRange.Position? = range?.position(newest.value)

/** Oxygen can't go past 100, whatever the spread says. */
private fun PersonalRange.top(metric: NightMetric): Double = if (metric == NightMetric.SPO2) high.coerceAtMost(100.0) else high

/** The answer first (what last night had out of the ordinary), then every signal with its last two months drawn. */
@Composable
internal fun UsualCard(report: DiscoveryReport, readings: Map<NightMetric, List<Reading>>) {
    val lastNight = report.usual.filter { it.newest.day == report.lastNight && it.range != null }
    val out = lastNight.filter { it.position() != PersonalRange.Position.WITHIN }
    val title = when {
        lastNight.isEmpty() -> stringResource(R.string.disc_usual_title)
        out.isEmpty() -> stringResource(R.string.ux_disc_all_usual)
        else -> stringResource(R.string.ux_disc_some_out, out.size, lastNight.size)
    }
    SettingsCard(title) {
        report.usual.forEach { SignalLine(it, readings[it.metric].orEmpty(), old = it.newest.day != report.lastNight) }
        Explain(stringResource(R.string.disc_usual_intro, PersonalRange.WINDOW_DAYS))
    }
}

@Composable
private fun SignalLine(u: DiscoveryReport.Usual, readings: List<Reading>, old: Boolean) {
    val c = Omb.colors
    val range = u.range
    val name = metricName(u.metric)
    val value = amount(u.metric, u.newest.value)
    val state = if (range == null) {
        stringResource(R.string.disc_usual_missing, PersonalRange.MIN_NIGHTS - u.nightsBefore)
    } else {
        stringResource(
            when (range.position(u.newest.value)) {
                PersonalRange.Position.BELOW -> R.string.ux_disc_below
                PersonalRange.Position.WITHIN -> R.string.ux_disc_within
                PersonalRange.Position.ABOVE -> R.string.ux_disc_above
            },
            amount(u.metric, range.low), amount(u.metric, range.top(u.metric)),
        )
    }
    // A signal the newest night lacks shows an older one, so it carries its own date.
    val said = if (old) stringResource(R.string.disc_dated, dayText(u.newest.day), state) else state
    val outside = range != null && range.position(u.newest.value) != PersonalRange.Position.WITHIN
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(name, Modifier.weight(1f), style = Omb.text.rowTitle, color = c.text)
            Text(value, style = Omb.text.figureS, color = c.text)
        }
        NightDots(u.metric, readings, u.newest, range, "$name: $value. $said", if (outside) c.energy else u.metric.tint())
        Text(said, style = Omb.text.rowSub, color = if (outside) c.energy else c.textSecondary)
    }
}

/** One dot a night, the usual range as a band behind them and the newest night filled in. */
@Composable
private fun NightDots(metric: NightMetric, readings: List<Reading>, newest: Reading, range: PersonalRange?, about: String, ink: Color) {
    val c = Omb.colors
    val byDay = remember(readings, newest) { readings.filter { it.day in newest.day - NIGHTS_DRAWN + 1..newest.day }.associate { it.day to it.value } }
    if (byDay.size < 2) return
    // A short history fills the width instead of huddling at the end of two empty months.
    val first = minOf(byDay.keys.min(), newest.day - FEWEST_DRAWN + 1)
    val nights = (newest.day - first + 1).toInt()
    val low = minOf(byDay.values.min(), range?.low ?: Double.MAX_VALUE)
    val high = maxOf(byDay.values.max(), range?.top(metric) ?: -Double.MAX_VALUE)
    val span = (high - low).takeIf { it > 0 } ?: 1.0
    ChartScrub(
        slots = nights,
        tip = { i -> byDay[first + i]?.let { "${dayText(first + i)} · ${amount(metric, it)}" } },
        modifier = Modifier.fillMaxWidth().height(56.dp).semantics { contentDescription = about },
        guide = c.text,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = 6.dp.toPx()
            fun y(v: Double) = pad + (size.height - 2 * pad) * (1 - ((v - low) / span).toFloat())
            if (range != null) {
                val top = y(range.top(metric))
                drawRoundRect(ink.copy(alpha = 0.12f), Offset(0f, top), Size(size.width, y(range.low) - top), CornerRadius(6.dp.toPx()))
            }
            drawLine(c.textSecondary.copy(alpha = 0.3f), Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
            byDay.forEach { (day, v) ->
                val at = Offset(size.width * (day - first + 0.5f) / nights, y(v))
                val last = day == newest.day
                drawCircle(if (last) ink else ink.copy(alpha = 0.45f), (if (last) 5.dp else 2.dp).toPx(), at)
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(first, newest.day).forEach { Text(dayText(it), style = Omb.text.meta, color = c.textSecondary) }
    }
}

/** What the screen rests on. Last, because it only matters to whoever doubts a result above. */
@Composable
internal fun CoverageNote(report: DiscoveryReport) = SettingsCard(stringResource(R.string.disc_coverage_title, report.nights)) {
    if (report.nights == 0) {
        BodyNote(stringResource(R.string.disc_coverage_empty))
        return@SettingsCard
    }
    val parts = NightMetric.entries.filter { (report.coverage[it] ?: 0) > 0 }.map { stringResource(R.string.disc_coverage_part, metricName(it), report.coverage[it] ?: 0) }
    BodyNote(parts.joinToString(" · "))
}
