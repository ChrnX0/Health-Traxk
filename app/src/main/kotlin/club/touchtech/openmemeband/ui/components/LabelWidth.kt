package club.touchtech.openmemeband.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * How wide the longest of [labels] is in [style], for a column of names or numbers beside a chart.
 * Measured rather than given in sp: Android enlarges big sizes less than small text, so a width of
 * 64.sp grows less than the words inside it and cuts them.
 */
@Composable
internal fun labelWidth(labels: List<String>, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(labels, style, density, measurer) {
        // One pixel more, so rounding never wraps the last letter.
        with(density) { ((labels.maxOfOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width } ?: 0) + 1).toDp() }
    }
}

/**
 * Whether each of [figures] is whole in its share of [width], side by side with [gap] between them and [inset] inside each. While they
 * are [counting], any digit may come: measured as they are, they would change places back and forth.
 */
@Composable
internal fun fitSideBySide(figures: List<String>, style: TextStyle, width: Dp, gap: Dp, inset: Dp = 0.dp, counting: Boolean = false): Boolean {
    val possible = if (counting) (0..9).flatMap { digit -> figures.map { it.replace(DIGIT, "$digit") } } else figures
    return labelWidth(possible, style) <= (width - gap * (figures.size - 1)) / figures.size - inset
}

private val DIGIT = Regex("\\d")
