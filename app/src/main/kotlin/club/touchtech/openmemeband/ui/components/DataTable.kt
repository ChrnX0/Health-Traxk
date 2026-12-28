package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
        SheetHead(title)
        RowGroup {
            rows.forEach { line ->
                row {
                    Column(Modifier.fillMaxWidth().saidAsOne().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        WholeText(line.label, style = Omb.text.rowTitle, color = Omb.colors.text)
                        WholeText(line.value, style = Omb.text.rowSub, color = Omb.colors.textSecondary)
                    }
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
