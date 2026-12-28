package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.TextButton as MaterialTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/** What a small text button keeps beside its words, and over and under them. */
internal val BUTTON_SIDE = 12.dp
internal val BUTTON_OVER = 6.dp

/**
 * Material's text button, as high as the app's own small one ([PillButton]). Material keeps 48 dp of the page for it, which left a hole over and under one line of
 * text; a finger reaches that far by itself around what is smaller. The ends are those of [OmbShapes.button]: Material's cut the first letters of a label with
 * three lines.
 */
@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
        MaterialTextButton(onClick, modifier.heightIn(min = 36.dp), enabled, shape = OmbShapes.button, contentPadding = PaddingValues(BUTTON_SIDE, BUTTON_OVER), content = content)
    }

/**
 * Text buttons where their words would stand if they were only text: in line with the texts over them, and as near to these as any other. What a small
 * [PillButton] or a [TextButton] keeps around its words goes into the margins. For one by itself, or for the row of several.
 */
fun Modifier.inLine() = intoGaps(BUTTON_SIDE, BUTTON_OVER)

/** What a part to press keeps around its words for the finger, [side] beside them and [height] over and under them, goes into the margins. */
internal fun Modifier.intoGaps(side: Dp, height: Dp) = layout { part, constraints ->
    val beside = side.roundToPx()
    val over = height.roundToPx()
    val placed = part.measure(constraints.offset(2 * beside, 2 * over))
    layout(placed.width - 2 * beside, placed.height - 2 * over) { placed.place(-beside, -over) }
}

/** Material's filled button, with the same ends as [TextButton]. */
@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    MaterialButton(onClick, modifier, enabled, shape = OmbShapes.button, content = content)
