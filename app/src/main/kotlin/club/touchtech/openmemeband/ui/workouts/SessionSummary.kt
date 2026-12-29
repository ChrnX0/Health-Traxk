package club.touchtech.openmemeband.ui.workouts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.activity.StrengthSummary
import club.touchtech.openmemeband.ui.components.counted
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.formatMinutes
import kotlin.math.roundToInt
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.band.locale
import java.text.NumberFormat

/** What a session that is over adds up to, on top of its sets. */
@Composable
internal fun SessionSummary(summary: StrengthSummary) {
    val c = Omb.colors
    val number = NumberFormat.getNumberInstance(locale()).apply { maximumFractionDigits = 2 }
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.group).background(c.surfaceContainer).saidAsOne().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.summary_title), style = Omb.text.cardTitle, color = c.text)
        Text(
            listOfNotNull(
                counted(R.plurals.count_sets, summary.sets),
                summary.volumeKg?.let { stringResource(R.string.traxk_strength_volume, number.format(it)) },
            ).joinToString("\u00A0· "),
            style = Omb.text.body, color = c.text,
        )
        summary.seconds?.let { Text(stringResource(R.string.summary_time, formatMinutes((it / 60.0).roundToInt())), style = Omb.text.rowSub, color = c.textSecondary) }
        summary.records.forEach { (exercise, took) ->
            Text(stringResource(R.string.summary_record, exercise, names(took)), style = Omb.text.rowSub, color = c.text)
        }
        summary.kg?.let { Text(stringResource(R.string.summary_kg, number.format(it.before), number.format(it.now)), style = Omb.text.rowSub, color = c.textSecondary) }
        summary.reps?.let { Text(stringResource(R.string.summary_reps, number.format(it.before), number.format(it.now)), style = Omb.text.rowSub, color = c.textSecondary) }
    }
}
