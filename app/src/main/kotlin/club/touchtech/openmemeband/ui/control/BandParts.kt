package club.touchtech.openmemeband.ui.control

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.theme.Omb

private class BandPart(val name: Int, val group: ControlGroup, val draw: DrawScope.() -> Unit)

private val GAP = 10.dp
private val SIDE = 2.dp

/** Side by side only while the longest name stays this far from the edges of its card, as words do in every other card. */
private val CLEAR = 16.dp

/** The band seen from three sides. Touching a part opens the settings that act on it. */
@Composable
internal fun BandParts(onPick: (ControlGroup) -> Unit) {
    val c = Omb.colors
    val quiet = c.textSecondary.copy(alpha = 0.35f)
    val parts = listOf(
        BandPart(R.string.control_part_screen, ControlGroup.SCREEN) {
            strap(quiet)
            body(c.text)
            // The clock on it.
            bar(c.surface, 0.36f)
            bar(c.surface, 0.50f)
        },
        BandPart(R.string.control_part_strap, ControlGroup.ALERTS) {
            strap(c.primary)
            body(c.text)
        },
        BandPart(R.string.control_part_sensor, ControlGroup.MEASURES) {
            strap(quiet)
            body(c.text)
            drawCircle(c.onRoseContainer, radius = size.minDimension * 0.13f, center = center)
            drawCircle(c.roseContainer, radius = size.minDimension * 0.06f, center = center)
        },
    )
    val words = parts.flatMap { stringResource(it.name).split(' ') }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (labelWidth(words, Omb.text.rowSub) <= (maxWidth - GAP * (parts.size - 1)) / parts.size - CLEAR * 2) {
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(GAP)) {
                for (part in parts) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight().card { onPick(part.group) }.padding(vertical = 12.dp, horizontal = SIDE),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Canvas(Modifier.size(width = 48.dp, height = 72.dp), part.draw)
                        Text(stringResource(part.name), style = Omb.text.rowSub, color = c.text, textAlign = TextAlign.Center)
                    }
                }
            }
        } else {
            // Text so large that a name would be split: one under the other, each beside a smaller picture.
            Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
                for (part in parts) {
                    Row(
                        Modifier.fillMaxWidth().card { onPick(part.group) }.padding(vertical = 12.dp, horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Canvas(Modifier.size(width = 32.dp, height = 48.dp), part.draw)
                        Text(stringResource(part.name), style = Omb.text.rowSub, color = c.text)
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.card(onClick: () -> Unit): Modifier =
    clip(OmbShapes.group).background(Omb.colors.surfaceContainer).clickable(role = Role.Button, onClick = onClick)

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
