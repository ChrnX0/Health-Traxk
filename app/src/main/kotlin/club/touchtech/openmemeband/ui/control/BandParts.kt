package club.touchtech.openmemeband.ui.control

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.theme.Omb

/** The band seen from three sides. Touching a part opens the settings that act on it. */
@Composable
internal fun BandParts(onPick: (ControlGroup) -> Unit) {
    val c = Omb.colors
    val quiet = c.textSecondary.copy(alpha = 0.35f)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Part(R.string.control_part_screen, Modifier.weight(1f), { onPick(ControlGroup.SCREEN) }) {
            strap(quiet)
            body(c.text)
            // The clock on it.
            bar(c.surface, 0.36f)
            bar(c.surface, 0.50f)
        }
        Part(R.string.control_part_strap, Modifier.weight(1f), { onPick(ControlGroup.ALERTS) }) {
            strap(c.primary)
            body(c.text)
        }
        Part(R.string.control_part_sensor, Modifier.weight(1f), { onPick(ControlGroup.MEASURES) }) {
            strap(quiet)
            body(c.text)
            drawCircle(c.onRoseContainer, radius = size.minDimension * 0.13f, center = center)
            drawCircle(c.roseContainer, radius = size.minDimension * 0.06f, center = center)
        }
    }
}

@Composable
private fun Part(label: Int, modifier: Modifier, onClick: () -> Unit, draw: DrawScope.() -> Unit) {
    Column(
        modifier.clip(OmbShapes.group).background(Omb.colors.surfaceContainer).clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Canvas(Modifier.size(width = 48.dp, height = 72.dp), draw)
        Text(stringResource(label), style = Omb.text.rowSub, color = Omb.colors.text, textAlign = TextAlign.Center)
    }
}

private fun DrawScope.strap(color: Color) {
    val w = size.width * 0.5f
    drawRoundRect(color, Offset((size.width - w) / 2, 0f), Size(w, size.height), CornerRadius(w * 0.3f))
}

private fun DrawScope.body(color: Color) {
    val w = size.width * 0.62f
    val h = size.height * 0.62f
    drawRoundRect(color, Offset((size.width - w) / 2, (size.height - h) / 2), Size(w, h), CornerRadius(w * 0.45f))
}

/** A short line at [top] of the height, standing for the digits of the clock. */
private fun DrawScope.bar(color: Color, top: Float) {
    val w = size.width * 0.3f
    val h = size.height * 0.07f
    drawRoundRect(color, Offset((size.width - w) / 2, size.height * top), Size(w, h), CornerRadius(h / 2))
}
