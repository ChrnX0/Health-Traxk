package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.ui.theme.Omb

/**
 * How much of what a number speaks for was measured: three bars, filled by the grade, and with [label] the word.
 * The same mark beside every metric, so a weak one is never read as a sure one. It judges the data, not the person.
 */
@Composable
internal fun QualityMark(quality: MetricQuality, modifier: Modifier = Modifier, label: Boolean = true) {
    val c = Omb.colors
    val (bars, word) = when (quality.grade) {
        MetricQuality.Grade.GOOD -> 3 to R.string.metric_quality_good
        MetricQuality.Grade.FAIR -> 2 to R.string.metric_quality_fair
        MetricQuality.Grade.WEAK -> 1 to R.string.metric_quality_weak
        MetricQuality.Grade.NOT_ENOUGH -> 0 to R.string.metric_quality_none
    }
    val spoken = stringResource(R.string.metric_quality_spoken, stringResource(word), quality.coveragePercent)
    Row(
        modifier.clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Canvas(Modifier.size(14.dp, 12.dp)) {
            val wide = 3.5.dp.toPx()
            val gap = (size.width - wide * 3) / 2
            repeat(3) { i ->
                val tall = size.height * (i + 1.5f) / 3.5f
                drawRoundRect(
                    if (i < bars) c.text else c.textSecondary.copy(alpha = 0.3f),
                    Offset(i * (wide + gap), size.height - tall), Size(wide, tall), CornerRadius(wide / 3),
                )
            }
        }
        if (label) Text(stringResource(word), style = Omb.text.meta, color = c.textSecondary, maxLines = 1)
    }
}
