package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.TextButton as MaterialTextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset

/** Material's text button with the ends of [OmbShapes.button]: its own cut the first letters of a label with three lines. */
@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    MaterialTextButton(onClick, modifier, enabled, shape = OmbShapes.button, content = content)

/**
 * Text buttons in line with the texts over them. Material keeps 12 dp beside the words of a [TextButton]; here they go into the margin of the card, on both sides.
 * For one by itself, or for the row of several.
 */
fun Modifier.inLine() = layout { button, constraints ->
    val beside = 12.dp.roundToPx()
    val placed = button.measure(constraints.offset(horizontal = 2 * beside))
    layout(placed.width - 2 * beside, placed.height) { placed.place(-beside, 0) }
}

/** Material's filled button, with the same ends as [TextButton]. */
@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    MaterialButton(onClick, modifier, enabled, shape = OmbShapes.button, content = content)
