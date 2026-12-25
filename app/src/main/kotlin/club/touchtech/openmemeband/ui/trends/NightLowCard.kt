package club.touchtech.openmemeband.ui.trends

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.LegendItem
import club.touchtech.openmemeband.ui.today.timeFormat
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt

/** How low the heart went, when, and how that compares with this person's own nights and with the day before. */
@Composable
internal fun NightLowCard(low: NightLow, zone: ZoneId) {
    val c = Omb.colors
    val locale = uiLocale()
    val clock = timeFormat().withZone(zone)
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SealedTitle(R.drawable.ic_monitor_heart, stringResource(R.string.low_title), c.heart, low.quality)
        FlowRow(Modifier.saidAsOne(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sleep_bpm, low.heart.lowest), Modifier.alignByBaseline(), style = Omb.text.figureL, color = c.text)
            Text(stringResource(R.string.low_at, clock.format(Instant.ofEpochSecond(low.heart.lowestAt))), Modifier.alignByBaseline(), style = Omb.text.body, color = c.textSecondary)
        }
        val usual = low.usual
        WholeText(
            when (low.position) {
                null -> stringResource(R.string.low_learning, PersonalRange.MIN_NIGHTS)
                PersonalRange.Position.WITHIN -> stringResource(R.string.low_within, usual!!.low.roundToInt(), usual.high.roundToInt())
                PersonalRange.Position.ABOVE -> stringResource(R.string.low_above, usual!!.low.roundToInt(), usual.high.roundToInt())
                PersonalRange.Position.BELOW -> stringResource(R.string.low_below, usual!!.low.roundToInt(), usual.high.roundToInt())
            },
            style = Omb.text.body, color = c.text,
        )
        NightDots(low.recent, usual?.let { it.low..it.high }, c.heart, R.string.low_bars_spoken)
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

/**
 * One dot a night, the last of [nights] larger, over the [usual] range; nothing when that one stands alone. [spoken] says how far the ones
 * before it went. The scale is the data's own: from zero every night would look alike.
 */
@Composable
internal fun NightDots(nights: List<Int?>, usual: ClosedFloatingPointRange<Double>?, color: Color, @StringRes spoken: Int) {
    val before = nights.dropLast(1).filterNotNull()
    if (before.isEmpty()) return
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val values = nights.filterNotNull().map { it.toDouble() } + listOfNotNull(usual?.start, usual?.endInclusive)
    val bottom = values.min() - 1
    val top = values.max() + 1
    val description = stringResource(spoken, before.min(), before.max())
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = description }) {
            fun y(value: Double) = (size.height * (top - value) / (top - bottom)).toFloat()
            usual?.let {
                drawRoundRect(color.copy(alpha = 0.14f), Offset(0f, y(it.endInclusive)), Size(size.width, y(it.start) - y(it.endInclusive)), CornerRadius(6.dp.toPx()))
            }
            val step = size.width / nights.size
            nights.forEachIndexed { i, value ->
                val x = step * ((if (rtl) nights.lastIndex - i else i) + 0.5f)
                if (value == null) return@forEachIndexed
                val tonight = i == nights.lastIndex
                drawCircle(if (tonight) color else color.copy(alpha = 0.5f), (if (tonight) 6.dp else 4.dp).toPx(), Offset(x, y(value.toDouble())))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LegendItem(color.copy(alpha = 0.5f), stringResource(R.string.low_legend_nights))
            if (usual != null) LegendItem(color.copy(alpha = 0.14f), stringResource(R.string.low_legend_usual))
        }
    }
}
