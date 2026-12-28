package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.DayRibbon
import club.touchtech.openmemeband.protocol.discovery.NightStages
import club.touchtech.openmemeband.ui.components.LabelsAlong
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.discoveries.factorName
import club.touchtech.openmemeband.ui.ribbon.drawRibbon
import club.touchtech.openmemeband.ui.ribbon.ribbonColors
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.sleepRange
import club.touchtech.openmemeband.ui.today.stoodOut
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId

/** The night's heart and movement as a ribbon lying down. Nothing when too little was read. */
@Composable
internal fun NightStoryCards(story: NightStory, zone: ZoneId) {
    if (story.hasRibbon) NightRibbon(story.ribbon, zone)
}

/** Under the headline: the usual length, what the night resembles, and what stood out in it and in its [stages]. */
@Composable
internal fun NightWhy(story: NightStory, stages: NightStages?, ink: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        story.length.normal?.let {
            WholeText(stringResource(R.string.day_normal, sleepRange(it)), style = Omb.text.body, color = ink)
        }
        story.resembles?.let {
            Text(
                stringResource(R.string.night_resembles, factorName(it.tag), it.hits, it.nights),
                style = Omb.text.rowTitle, color = ink,
            )
            Text(stringResource(R.string.night_resembles_note), style = Omb.text.rowSub, color = ink)
        }
        val out = stoodOut(story.vitals, stages) ?: return@Column
        if (out.all.size == 1) Text(out.first, style = Omb.text.body, color = ink) else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.day_why_out_many), style = Omb.text.rowTitle, color = ink)
            out.all.forEach { Text(it, style = Omb.text.body, color = ink) }
        }
    }
}

@Composable
private fun NightRibbon(night: DayRibbon.Day, zone: ZoneId) {
    val c = Omb.colors
    val colors = ribbonColors()
    val about = stringResource(R.string.night_ribbon_about)
    val clock = timeFormat()
    val span = (night.end - night.start).coerceAtLeast(1L)
    // Nothing here can be stepped through: a screen reader says what the ribbon shows, once.
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).saidAsOne().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.night_ribbon), style = Omb.text.cardTitle, color = c.text)
        Canvas(Modifier.fillMaxWidth().height(80.dp)) {
            drawRibbon(night, colors, across = true) { size.width * (it - night.start) / span }
        }
        val times = listOf(night.start, night.start + span / 2, night.end).map { Instant.ofEpochSecond(it).atZone(zone).format(clock) }
        LabelsAlong(times, Omb.text.meta, c.textSecondary)
        Text(about, style = Omb.text.rowSub, color = c.textSecondary)
    }
}
