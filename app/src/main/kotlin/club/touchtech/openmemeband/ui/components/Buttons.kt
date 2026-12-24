package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.TextButton as MaterialTextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Material's text button with the ends of [OmbShapes.button]: its own cut the first letters of a label with three lines. */
@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    MaterialTextButton(onClick, modifier, enabled, shape = OmbShapes.button, content = content)

/** Material's filled button, with the same ends as [TextButton]. */
@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    MaterialButton(onClick, modifier, enabled, shape = OmbShapes.button, content = content)
