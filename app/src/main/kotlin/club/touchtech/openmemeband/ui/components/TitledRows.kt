package club.touchtech.openmemeband.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R

/** Of a long list, what is in sight until somebody asks for the others. */
internal const val ROWS_IN_SIGHT = 5

/** A titled list of [all], of which [few] are in sight until somebody asks for the others. [first] and [last] stand above and under them. */
internal fun <T> LazyListScope.titledRows(
    key: String,
    @StringRes title: Int,
    all: List<T>,
    few: List<T> = all.take(ROWS_IN_SIGHT),
    first: (@Composable () -> Unit)? = null,
    last: (@Composable () -> Unit)? = null,
    row: @Composable (Int, T) -> Unit,
) {
    if (all.isEmpty()) return
    item(key = "$key-title") { SectionTitle(stringResource(title)) }
    item(key = key) {
        var open by rememberSaveable { mutableStateOf(false) }
        RowGroup {
            first?.let { row { OneText(it) } }
            (if (open) all else few).forEachIndexed { i, one -> row { OneText { row(i, one) } } }
            if (!open && all.size > few.size) {
                row {
                    Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        PillButton(stringResource(R.string.band_use_more, all.size - few.size), { open = true }, style = PillStyle.TONAL)
                    }
                }
            }
            last?.let { row { Box(Modifier.padding(horizontal = 16.dp)) { it() } } }
        }
    }
}

/** A row that opens nothing: a screen reader says its texts together, and not one by one. */
@Composable
private fun OneText(row: @Composable () -> Unit) = Box(Modifier.semantics(mergeDescendants = true) {}) { row() }
