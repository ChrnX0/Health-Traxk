package club.touchtech.openmemeband.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.Extreme
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.theme.OmbType

/**
 * The day's highest and lowest heart rate, each with what [moment] says of when it was. With [marks], the colour of the
 * chart's line, each one carries the symbol it has on the chart.
 */
@Composable
internal fun HighestAndLowest(highest: Extreme?, lowest: Extreme?, marks: Color?, moment: @Composable (Extreme) -> String) {
    val each: @Composable (Modifier) -> Unit = { modifier ->
        if (highest != null) ExtremeColumn(R.string.dayx_highest, highest, marks, filled = true, moment(highest), modifier)
        if (lowest != null) ExtremeColumn(R.string.dayx_lowest, lowest, marks, filled = false, moment(lowest), modifier)
    }
    if (largeText) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { each(Modifier.fillMaxWidth()) }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { each(Modifier.weight(1f)) }
    }
}

@Composable
private fun ExtremeColumn(@StringRes label: Int, extreme: Extreme, mark: Color?, filled: Boolean, moment: String, modifier: Modifier) {
    val c = Omb.colors
    Column(modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (mark != null) Canvas(Modifier.size(9.dp)) { drawDayMark(center, mark, c.surfaceContainer, filled) }
            Text(stringResource(label), style = noteStyle(), color = c.textSecondary)
        }
        Text(stringResource(R.string.today_bpm_value, extreme.value), style = OmbType.figureM, color = c.text)
        Text(moment, style = Omb.text.rowSub, color = c.textSecondary)
    }
}

/** Instead of a chart, on a day whose readings never reached the app: only the band's own summary of it did. */
@Composable
internal fun SummaryOnlyCard(more: @Composable () -> Unit = {}) {
    DetailCard {
        Text(stringResource(R.string.dayx_summary_title), style = Omb.text.cardTitle, color = Omb.colors.text)
        Text(stringResource(R.string.dayx_summary_body), style = Omb.text.rowSub, color = Omb.colors.textSecondary)
        more()
    }
}
