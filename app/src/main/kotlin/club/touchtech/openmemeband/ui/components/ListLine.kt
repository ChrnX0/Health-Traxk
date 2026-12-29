package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.ui.theme.Omb

/** One of a list: a dot beside its first line, and the other lines under its first word. A screen reader says the words alone. */
@Composable
internal fun ListLine(text: String) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    val dot = with(LocalDensity.current) { 5.sp.toDp() }
    OnFirstLine(Omb.text.body) { Box(Modifier.size(dot).background(Omb.colors.textSecondary, CircleShape)) }
    WholeText(text, Omb.text.body, Omb.colors.text)
}
