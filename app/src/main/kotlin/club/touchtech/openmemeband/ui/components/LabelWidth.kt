package club.touchtech.openmemeband.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.theme.Omb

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

/** How tall one line of [style] is, for what stands beside its first line. */
@Composable
internal fun lineHeight(style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(style, density, measurer) { with(density) { measurer.measure("0", style).size.height.toDp() } }
}

/** A [mark] beside the first line of a text in [style], also where the text goes on in a second one. */
@Composable
internal fun OnFirstLine(style: TextStyle, mark: @Composable () -> Unit) = Box(Modifier.height(lineHeight(style)), contentAlignment = Alignment.Center) { mark() }

@Composable
internal fun FirstLineIcon(@DrawableRes icon: Int, tint: Color, style: TextStyle, size: Dp = 18.dp, described: String? = null) =
    OnFirstLine(style) { Icon(painterResource(icon), described, Modifier.requiredSize(size), tint = tint) }

/** The name of a figure or of a card, or a note, with its [icon] and with a mark at its [end]. Both stand on its first line. */
@Composable
internal fun TextWithIcon(
    @DrawableRes icon: Int, tint: Color, text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier, size: Dp = 18.dp, described: String? = null,
    end: (@Composable () -> Unit)? = null,
) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    FirstLineIcon(icon, tint, style, size, described)
    WholeText(text, style, color, Modifier.weight(1f, fill = end != null))
    if (end != null) OnFirstLine(style, end)
}

/** What becomes of what the app is allowed to see. */
@Composable
internal fun PrivacyNote(text: String, modifier: Modifier = Modifier) =
    TextWithIcon(R.drawable.ic_shield, Omb.colors.textSecondary, text, Omb.text.meta.copy(fontWeight = Omb.text.rowSub.fontWeight), Omb.colors.textSecondary, modifier, size = 14.dp)

/** The width of the longest word of [texts], which may go on in the next line but not in the middle of a word. */
@Composable
internal fun wordWidth(texts: List<String>, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(texts, style, density, measurer) {
        with(density) { ((texts.maxOfOrNull { measurer.measure(it, style).multiParagraph.minIntrinsicWidth } ?: 0f) + 1).toDp() }
    }
}

/**
 * Whether each of [figures] is whole in its share of [width], side by side with [gap] between them and [inset] inside each, and each word of
 * their [labels] too. While they are [counting], any digit may come: measured as they are, they would change places back and forth.
 */
@Composable
internal fun fitSideBySide(
    figures: List<String>, style: TextStyle, width: Dp, gap: Dp, inset: Dp = 0.dp, counting: Boolean = false,
    labels: List<String> = emptyList(), labelStyle: TextStyle = Omb.text.meta,
): Boolean {
    val possible = if (counting) figures.flatMap(::anyDigits) else figures
    return maxOf(labelWidth(possible, style), wordWidth(labels, labelStyle)) <= (width - gap * (figures.size - 1)) / figures.size - inset
}

/** [figure] with each digit in all its places, to find the widest that it can become. */
internal fun anyDigits(figure: String): List<String> = (0..9).map { digit -> figure.replace(DIGIT, "$digit") }

private val DIGIT = Regex("\\d")
