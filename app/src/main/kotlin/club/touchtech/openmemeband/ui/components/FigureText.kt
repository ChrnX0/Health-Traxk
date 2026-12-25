package club.touchtech.openmemeband.ui.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import club.touchtech.openmemeband.R

/** What is drawn in the place of a figure that isn't there. A screen reader has no word for it: where one can reach it, use [FigureText]. */
internal const val NO_FIGURE = "—"

/** A [figure], or a dash where there is none, which a screen reader says as "no data"; with [told] it says nothing, because the words beside it tell already. */
@Composable
fun FigureText(figure: String?, style: TextStyle, color: Color, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE, told: Boolean = false) {
    val none = stringResource(R.string.no_data)
    val said = when {
        figure != null -> modifier
        told -> modifier.forTheEye()
        else -> modifier.semantics { contentDescription = none }
    }
    Text(figure ?: NO_FIGURE, said, style = style, color = color, maxLines = maxLines)
}
