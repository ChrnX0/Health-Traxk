package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.band.is24Hour
import club.touchtech.openmemeband.ui.band.locale
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.ribbon.drawRibbon
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.NIGHT_ORDER
import club.touchtech.openmemeband.ui.today.VitalRow
import club.touchtech.openmemeband.ui.today.formatMinutes
import club.touchtech.openmemeband.ui.today.headlineText
import club.touchtech.openmemeband.ui.today.text
import club.touchtech.openmemeband.ui.today.title
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** The night in a sentence, what it resembles, its ribbon lying down, and its numbers against the usual. */
@Composable
internal fun NightStoryCards(story: NightStory, zone: ZoneId) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Conclusion(story)
        if (story.hasRibbon) NightRibbon(story.ribbon, zone)
        val numbers = story.vitals.filter { it.metric != NightMetric.SLEEP_MINUTES }.sortedBy { NIGHT_ORDER.indexOf(it.metric) }
        if (numbers.isNotEmpty()) RowGroup { numbers.forEach { v -> row { VitalRow(v) } } }
    }
}

@Composable
private fun Conclusion(story: NightStory) {
    val c = Omb.colors
    val ink = c.onPrimaryContainer
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(c.primaryContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(headlineText(story.length, today = false), style = Omb.text.sheetTitle, color = ink)
        if (story.length.value > 0) Text(formatMinutes(story.length.value), style = Omb.text.figureL, color = ink)
        story.length.normal?.let {
            Text(stringResource(R.string.day_normal, "${formatMinutes(it.low.roundToInt())} – ${formatMinutes(it.high.roundToInt())}"), style = Omb.text.body, color = ink)
        }
        story.resembles?.let {
            Text(
                stringResource(R.string.night_resembles, stringResource(diaryFactorLabel(it.factor)), it.hits, it.nights),
                style = Omb.text.rowTitle, color = ink,
            )
            Text(stringResource(R.string.night_resembles_note), style = Omb.text.rowSub, color = ink)
        }
        val odd = story.vitals.filter { it.metric != NightMetric.SLEEP_MINUTES && it.position != null && it.position != PersonalRange.Position.WITHIN }
        odd.forEach { v ->
            Text(
                stringResource(
                    if (v.position == PersonalRange.Position.ABOVE) R.string.day_why_above else R.string.day_why_below,
                    stringResource(v.metric.title), v.metric.text(v.value),
                ),
                style = Omb.text.body, color = ink,
            )
        }
        if (odd.isEmpty() && story.vitals.any { it.metric != NightMetric.SLEEP_MINUTES && it.range != null }) {
            Text(stringResource(R.string.day_why_calm), style = Omb.text.body, color = ink)
        }
    }
}

@Composable
private fun NightRibbon(night: DayRibbon.Day, zone: ZoneId) {
    val c = Omb.colors
    val colors = ribbonColors()
    val about = stringResource(R.string.night_ribbon_about)
    val clock = DateTimeFormatter.ofPattern(if (is24Hour()) "HH:mm" else "h:mm a", locale())
    val span = (night.end - night.start).coerceAtLeast(1L)
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.night_ribbon), style = Omb.text.cardTitle, color = c.text)
        Canvas(Modifier.fillMaxWidth().height(80.dp).semantics { contentDescription = about }) {
            drawRibbon(night, colors, across = true) { size.width * (it - night.start) / span }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            listOf(night.start, night.start + span / 2, night.end).forEach {
                Text(Instant.ofEpochSecond(it).atZone(zone).format(clock), style = Omb.text.meta, color = c.textSecondary)
            }
        }
        Text(about, style = Omb.text.rowSub, color = c.textSecondary)
    }
}
