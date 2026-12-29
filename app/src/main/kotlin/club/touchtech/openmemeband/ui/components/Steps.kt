package club.touchtech.openmemeband.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.ui.theme.Omb

/** The [steps] in the order that they are done. */
@Composable
internal fun Steps(steps: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    steps.forEachIndexed { i, step ->
        Row(Modifier.saidAsOne(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("${i + 1}", Modifier.widthIn(min = 16.dp).alignByBaseline(), style = Omb.text.figureS, color = Omb.colors.primary)
            Text(step, Modifier.weight(1f).alignByBaseline(), style = Omb.text.body, color = Omb.colors.text)
        }
    }
}
