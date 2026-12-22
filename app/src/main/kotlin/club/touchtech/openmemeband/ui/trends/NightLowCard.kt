package club.touchtech.openmemeband.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.NightLow
import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.QualityMark
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.LegendItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** How low the heart went, when, and how that compares with this person's own nights and with the day before. */
@Composable
internal fun NightLowCard(low: NightLow, zone: ZoneId) {
    val c = Omb.colors
    val locale = uiLocale()
    val clock = remember(locale, zone) { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).withZone(zone) }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { TileTitle(R.drawable.ic_monitor_heart, stringResource(R.string.low_title), c.heart, c.text) }
            QualityMark(low.quality)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sleep_bpm, low.heart.lowest), Modifier.alignByBaseline(), style = Omb.text.figureL, color = c.text)
            Text(stringResource(R.string.low_at, clock.format(Instant.ofEpochSecond(low.heart.lowestAt))), Modifier.alignByBaseline(), style = Omb.text.body, color = c.textSecondary)
        }
        val usual = low.usual
        Text(
            when (low.position) {
                null -> stringResource(R.string.low_learning, PersonalRange.MIN_NIGHTS)
                PersonalRange.Position.WITHIN -> stringResource(R.string.low_within, usual!!.low.roundToInt(), usual.high.roundToInt())
                PersonalRange.Position.ABOVE -> stringResource(R.string.low_above, usual!!.low.roundToInt(), usual.high.roundToInt())
                PersonalRange.Position.BELOW -> stringResource(R.string.low_below, usual!!.low.roundToInt(), usual.high.roundToInt())
            },
            style = Omb.text.body, color = c.text,
        )
        if (low.recent.count { it != null } > 1) LowDots(low)
        val drop = low.heart.dropPercent?.roundToInt()
        Text(
            when {
                drop == null -> stringResource(R.string.low_no_day)
                drop > 0 -> stringResource(R.string.low_drop, drop)
                else -> stringResource(R.string.low_no_drop)
            },
            style = Omb.text.rowSub, color = c.textSecondary,
        )
        Explain(stringResource(R.string.low_how), stringResource(R.string.low_how_usual), stringResource(R.string.low_how_limits))
    }
}

/** One dot a night, this one last and larger, over the usual range. The scale is the data's own: from zero every night would look alike. */
@Composable
private fun LowDots(low: NightLow) {
    val c = Omb.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val before = low.recent.dropLast(1).filterNotNull()
    val values = low.recent.filterNotNull().map { it.toDouble() } + listOfNotNull(low.usual?.low, low.usual?.high)
    val bottom = values.min() - 1
    val top = values.max() + 1
    val spoken = stringResource(R.string.low_bars_spoken, before.min(), before.max())
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = spoken }) {
            fun y(bpm: Double) = (size.height * (top - bpm) / (top - bottom)).toFloat()
            low.usual?.let {
                drawRoundRect(c.heart.copy(alpha = 0.14f), Offset(0f, y(it.high)), Size(size.width, y(it.low) - y(it.high)), CornerRadius(6.dp.toPx()))
            }
            val step = size.width / low.recent.size
            low.recent.forEachIndexed { i, bpm ->
                val x = step * ((if (rtl) low.recent.lastIndex - i else i) + 0.5f)
                if (bpm == null) return@forEachIndexed
                val tonight = i == low.recent.lastIndex
                drawCircle(if (tonight) c.heart else c.heart.copy(alpha = 0.5f), (if (tonight) 6.dp else 4.dp).toPx(), Offset(x, y(bpm.toDouble())))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LegendItem(c.heart.copy(alpha = 0.5f), stringResource(R.string.low_legend_nights))
            if (low.usual != null) LegendItem(c.heart.copy(alpha = 0.14f), stringResource(R.string.low_legend_usual))
        }
    }
}
