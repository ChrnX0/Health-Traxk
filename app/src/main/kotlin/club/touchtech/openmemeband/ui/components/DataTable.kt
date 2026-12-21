package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

/** One line of a chart written out: when, and what was recorded then. */
data class TableRow(val label: String, val value: String)

/**
 * A chart as text (idea 077): one line per bar or point, read by TalkBack as one phrase, and free to
 * wrap at any text size. A time with nothing recorded is written as such, never as zero.
 */
@Composable
fun DataTableSheet(title: String, rows: List<TableRow>, onDismiss: () -> Unit) {
    OmbSheet(onDismiss) {
        Text(title, style = Omb.text.sheetTitle, color = Omb.colors.text, modifier = Modifier.semantics { heading() })
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            rows.forEachIndexed { i, row ->
                if (i > 0) HorizontalDivider(color = Omb.colors.textSecondary.copy(alpha = 0.2f))
                Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
                    Text(row.label, style = Omb.text.rowTitle, color = Omb.colors.text)
                    Text(row.value, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                }
            }
        }
    }
}

/** Opens a [DataTableSheet]. */
@Composable
fun TableButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    PillButton(stringResource(R.string.traxk_table_open), onClick, modifier.fillMaxWidth(), style = PillStyle.TONAL)
}
